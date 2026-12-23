package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "voice_profiles")
data class VoiceProfileEntity(
    @PrimaryKey val id: Int = 1,
    val encryptedVectorBlob: String,
    val sampleCount: Int,
    val updatedAtMillis: Long
)

@Entity(tableName = "contact_aliases")
data class ContactAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val encryptedAlias: String,
    val encryptedTargetName: String,
    val encryptedPhoneNumber: String,
    val createdAtMillis: Long
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val encryptedPayload: String,
    val createdAtMillis: Long
)

@Dao
interface NexusVaultDao {
    @Query("SELECT * FROM voice_profiles WHERE id = 1")
    fun observeOwnerProfile(): Flow<VoiceProfileEntity?>

    @Query("SELECT * FROM voice_profiles WHERE id = 1")
    suspend fun getOwnerProfile(): VoiceProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveOwnerProfile(profile: VoiceProfileEntity)

    @Query("DELETE FROM voice_profiles")
    suspend fun deleteOwnerProfile()

    @Query("SELECT * FROM contact_aliases ORDER BY createdAtMillis DESC")
    fun observeContactAliases(): Flow<List<ContactAliasEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContactAlias(alias: ContactAliasEntity)

    @Query("DELETE FROM contact_aliases WHERE id = :id")
    suspend fun deleteContactAlias(id: Long)

    @Query("DELETE FROM contact_aliases")
    suspend fun deleteAllContactAliases()

    @Query("SELECT * FROM audit_logs ORDER BY createdAtMillis DESC LIMIT 40")
    fun observeAuditLogs(): Flow<List<AuditLogEntity>>

    @Insert
    suspend fun insertAuditLog(entry: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAuditLogs()

    @Query("DELETE FROM audit_logs WHERE createdAtMillis < :cutoffMillis")
    suspend fun deleteAuditLogsOlderThan(cutoffMillis: Long)
}

@Database(
    entities = [VoiceProfileEntity::class, ContactAliasEntity::class, AuditLogEntity::class],
    version = 1,
    exportSchema = false
)
abstract class NexusDatabase : RoomDatabase() {
    abstract fun vaultDao(): NexusVaultDao
}
