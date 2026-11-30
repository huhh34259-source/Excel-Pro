package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey val id: String = "active_draft",
    val fileName: String,
    val sourceUri: String?,
    val payloadPath: String,
    val sheetCount: Int,
    val totalRows: Int,
    val savedAt: Long
)

@Entity(tableName = "version_backups")
data class VersionBackupEntity(
    @PrimaryKey val id: String,
    val workbookId: String,
    val fileName: String,
    val label: String,
    val payloadPath: String,
    val sheetCount: Int,
    val totalRows: Int,
    val modifiedCells: Int,
    val createdAt: Long
)

@Entity(tableName = "recent_files")
data class RecentFileEntity(
    @PrimaryKey val uriString: String,
    val name: String,
    val sizeBytes: Long,
    val lastOpened: Long,
    val sheetCount: Int,
    val rowCountPreview: Int,
    val isCorrupt: Boolean,
    val errorReason: String?
)
