package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts WHERE id = 'active_draft' LIMIT 1")
    fun observeActiveDraft(): Flow<DraftEntity?>

    @Query("SELECT * FROM drafts WHERE id = 'active_draft' LIMIT 1")
    suspend fun getActiveDraft(): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDraft(draft: DraftEntity)

    @Query("DELETE FROM drafts WHERE id = 'active_draft'")
    suspend fun clearDraft()
}

@Dao
interface VersionBackupDao {
    @Query("SELECT * FROM version_backups ORDER BY createdAt DESC")
    fun observeAllBackups(): Flow<List<VersionBackupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackup(backup: VersionBackupEntity)

    @Query("DELETE FROM version_backups WHERE id = :id")
    suspend fun deleteBackupById(id: String)

    @Query("SELECT * FROM version_backups WHERE id = :id LIMIT 1")
    suspend fun getBackupById(id: String): VersionBackupEntity?
}

@Dao
interface RecentFileDao {
    @Query("SELECT * FROM recent_files ORDER BY lastOpened DESC")
    fun observeRecentFiles(): Flow<List<RecentFileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecentFile(file: RecentFileEntity)
}
