package com.example.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

interface CryptoEngine {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertextBlob: String): String
    fun isHardwareBacked(): Boolean
    fun runSelfTest(): SecuritySelfTestResult
}

data class SecuritySelfTestResult(
    val passed: Boolean,
    val hardwareBacked: Boolean,
    val tamperCheckPassed: Boolean,
    val cipherSuite: String = "AES-256-GCM / NoPadding (128-bit Tag)",
    val details: String
)

/**
 * Hardware-backed Android Keystore AES-256-GCM encryption vault.
 * Keys are generated inside Android's TEE/StrongBox and never leave the secure hardware boundary.
 */
class AndroidKeystoreCryptoEngine(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : CryptoEngine {

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            return existing.secretKey
        }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                builder.setIsStrongBoxBacked(true)
                keyGenerator.init(builder.build())
                return keyGenerator.generateKey()
            } catch (_: Exception) {
                // StrongBox hardware module absent on some devices; fall back to TEE Keystore
                builder.setIsStrongBoxBacked(false)
            }
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    override fun encrypt(plaintext: String): String {
        val key = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))

        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    override fun decrypt(ciphertextBlob: String): String {
        val combined = Base64.decode(ciphertextBlob, Base64.NO_WRAP)
        require(combined.size > 13) { "Invalid encrypted payload" }
        val ivLength = combined[0].toInt() and 0xFF
        require(ivLength in 12..16 && combined.size > 1 + ivLength) { "Corrupted IV header" }

        val iv = combined.copyOfRange(1, 1 + ivLength)
        val cipherBytes = combined.copyOfRange(1 + ivLength, combined.size)

        val key = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_BITS, iv)
        cipher.init(Cipher.DECRYPT_MODE, key, spec)
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    override fun isHardwareBacked(): Boolean {
        return try {
            val key = getOrCreateSecretKey()
            val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
            val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                keyInfo.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                    keyInfo.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
            } else {
                @Suppress("DEPRECATION")
                keyInfo.isInsideSecureHardware
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun runSelfTest(): SecuritySelfTestResult {
        return try {
            val probe = "NEXUS_E2E_PROBE_${System.currentTimeMillis()}"
            val encrypted = encrypt(probe)
            val decrypted = decrypt(encrypted)
            val roundTripOk = decrypted == probe

            // Tamper check: flip 1 bit in ciphertext and verify AEAD tag rejects it
            val raw = Base64.decode(encrypted, Base64.NO_WRAP)
            raw[raw.lastIndex] = (raw.last().toInt() xor 0x01).toByte()
            val tampered = Base64.encodeToString(raw, Base64.NO_WRAP)
            val tamperRejected = try {
                decrypt(tampered)
                false
            } catch (_: AEADBadTagException) {
                true
            } catch (_: Exception) {
                true
            }

            val hw = isHardwareBacked()
            SecuritySelfTestResult(
                passed = roundTripOk && tamperRejected,
                hardwareBacked = hw,
                tamperCheckPassed = tamperRejected,
                details = if (roundTripOk && tamperRejected) {
                    "Round-trip AES-256-GCM verified and AEAD tamper rejection confirmed."
                } else {
                    "Verification check failed."
                }
            )
        } catch (e: Exception) {
            SecuritySelfTestResult(
                passed = false,
                hardwareBacked = false,
                tamperCheckPassed = false,
                details = "Keystore verification error: ${e.localizedMessage ?: "Unknown"}"
            )
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "nexus_master_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
