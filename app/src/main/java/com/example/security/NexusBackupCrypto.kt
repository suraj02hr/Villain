package com.example.security

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM, zero-dependency AES-256-GCM + PBKDF2WithHmacSHA256 encrypted backup codec.
 *
 * Security guarantees:
 * - Random 16-byte salt and random 12-byte GCM IV on every export.
 * - 100,000 PBKDF2-HMAC-SHA256 iterations to resist offline password guessing.
 * - Authenticated 128-bit GCM tag so tampered files or wrong passwords fail immediately.
 * - Never includes biometric voiceprints or Android Keystore hardware keys.
 */
object NexusBackupCrypto {
    private const val MAGIC_HEADER = "NXBKP1"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 100_000
    const val MIN_PASSWORD_LENGTH = 6

    fun encrypt(plaintext: String, password: String): Result<String> = runCatching {
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "Password must be at least $MIN_PASSWORD_LENGTH characters."
        }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val key = deriveKey(password.toCharArray(), salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val encoder = Base64.getEncoder()
        listOf(
            MAGIC_HEADER,
            PBKDF2_ITERATIONS.toString(),
            encoder.encodeToString(salt),
            encoder.encodeToString(iv),
            encoder.encodeToString(ciphertext)
        ).joinToString(":")
    }

    fun decrypt(encodedBlob: String, password: String): Result<String> = runCatching {
        val parts = encodedBlob.trim().split(":")
        require(parts.size == 5 && parts[0] == MAGIC_HEADER) {
            "Invalid or unsupported Nexus backup file."
        }
        val iterations = parts[1].toIntOrNull()?.coerceIn(10_000, 500_000)
            ?: throw IllegalArgumentException("Corrupt backup header.")
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(parts[2])
        val iv = decoder.decode(parts[3])
        val ciphertext = decoder.decode(parts[4])

        val key = deriveKey(password.toCharArray(), salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintext = cipher.doFinal(ciphertext)
        String(plaintext, Charsets.UTF_8)
    }

    private fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS
    ): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val bytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * Pure-Kotlin serializer for portable non-biometric Nexus backup payloads.
 */
data class NexusBackupPayload(
    val wakeWord: String,
    val speechLanguageCode: String,
    val strictOnDeviceOnly: Boolean,
    val autoSendMessagesEnabled: Boolean,
    val floatingMicSizeDp: Int,
    val floatingMicIdleOpacity: Float,
    val floatingMicAutoEdgeSnap: Boolean,
    val pinnedFavorites: List<String>,
    val customRoutinesRaw: String,
    val aliases: List<Triple<String, String, String>> // alias, targetName, phoneNumber
) {
    fun encode(): String {
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\n", "\\n")
            .replace("|", "\\p")
        val lines = mutableListOf<String>()
        lines += "VERSION=1"
        lines += "WAKE=${esc(wakeWord)}"
        lines += "LANG=${esc(speechLanguageCode)}"
        lines += "ON_DEVICE=$strictOnDeviceOnly"
        lines += "AUTO_SEND=$autoSendMessagesEnabled"
        lines += "MIC_SIZE=${floatingMicSizeDp.coerceIn(44, 72)}"
        lines += "MIC_OPACITY=${floatingMicIdleOpacity.coerceIn(0.25f, 1.0f)}"
        lines += "MIC_SNAP=$floatingMicAutoEdgeSnap"
        pinnedFavorites.forEach { fav ->
            val clean = fav.trim()
            if (clean.isNotEmpty()) lines += "FAV=${esc(clean)}"
        }
        if (customRoutinesRaw.isNotBlank()) {
            lines += "ROUTINES=${esc(customRoutinesRaw)}"
        }
        aliases.forEach { (alias, target, phone) ->
            lines += "ALIAS=${esc(alias)}|${esc(target)}|${esc(phone)}"
        }
        return lines.joinToString("\n")
    }

    companion object {
        private fun unesc(s: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        '\\' -> sb.append('\\')
                        'n' -> sb.append('\n')
                        'p' -> sb.append('|')
                        else -> sb.append(s[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }

        fun decode(raw: String): Result<NexusBackupPayload> = runCatching {
            var wakeWord = "Nexus"
            var lang = "AUTO"
            var strictOnDevice = false
            var autoSend = true
            var micSize = 48
            var micOpacity = 0.58f
            var micSnap = true
            val favs = mutableListOf<String>()
            var routinesRaw = ""
            val aliases = mutableListOf<Triple<String, String, String>>()
            var seenVersion = false

            raw.lineSequence().forEach { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) return@forEach
                val key = line.substring(0, idx)
                val value = line.substring(idx + 1)
                when (key) {
                    "VERSION" -> seenVersion = (value.trim() == "1")
                    "WAKE" -> wakeWord = unesc(value).ifBlank { "Nexus" }
                    "LANG" -> lang = unesc(value).ifBlank { "AUTO" }
                    "ON_DEVICE" -> strictOnDevice = value.toBooleanStrictOrNull() ?: false
                    "AUTO_SEND" -> autoSend = value.toBooleanStrictOrNull() ?: true
                    "MIC_SIZE" -> micSize = (value.toIntOrNull() ?: 48).coerceIn(44, 72)
                    "MIC_OPACITY" -> micOpacity = (value.toFloatOrNull() ?: 0.58f).coerceIn(0.25f, 1.0f)
                    "MIC_SNAP" -> micSnap = value.toBooleanStrictOrNull() ?: true
                    "FAV" -> unesc(value).trim().takeIf { it.isNotEmpty() }?.let(favs::add)
                    "ROUTINES" -> routinesRaw = unesc(value)
                    "ALIAS" -> {
                        // Split only on unescaped '|'
                        val fields = splitUnescapedPipe(value)
                        if (fields.size >= 3) {
                            aliases += Triple(unesc(fields[0]), unesc(fields[1]), unesc(fields[2]))
                        }
                    }
                }
            }
            require(seenVersion) { "Unrecognized backup payload format." }
            NexusBackupPayload(
                wakeWord = wakeWord,
                speechLanguageCode = lang,
                strictOnDeviceOnly = strictOnDevice,
                autoSendMessagesEnabled = autoSend,
                floatingMicSizeDp = micSize,
                floatingMicIdleOpacity = micOpacity,
                floatingMicAutoEdgeSnap = micSnap,
                pinnedFavorites = favs.distinctBy { it.lowercase() }.take(12),
                customRoutinesRaw = routinesRaw,
                aliases = aliases
            )
        }

        private fun splitUnescapedPipe(s: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    cur.append(c).append(s[i + 1])
                    i += 2
                } else if (c == '|') {
                    out += cur.toString()
                    cur.clear()
                    i++
                } else {
                    cur.append(c)
                    i++
                }
            }
            out += cur.toString()
            return out
        }
    }
}
