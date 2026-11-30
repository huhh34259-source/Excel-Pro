package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.engine.XlsxEngine
import com.example.model.CellData
import com.example.model.CellFontFamily
import com.example.model.CellStyle
import com.example.model.CellValidationType
import com.example.model.CorruptReason
import com.example.model.CorruptXlsxException
import com.example.model.ScannedXlsxFile
import com.example.model.SheetData
import com.example.model.WorkbookDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class StorageRepository(
    private val context: Context,
    private val db: AppDatabase
) {

    suspend fun scanDeviceXlsx(treeUri: Uri? = null): List<ScannedXlsxFile> =
        withContext(Dispatchers.IO) {
            val found = LinkedHashMap<String, ScannedXlsxFile>()

            // 1. Scan SAF folder tree if user selected one
            if (treeUri != null) {
                val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                if (rootDoc != null) {
                    scanDocumentTreeRecursive(rootDoc, found, depth = 0)
                }
            }

            // 2. Scan MediaStore Downloads (Android 10+ scoped storage)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val projection = arrayOf(
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.SIZE,
                    MediaStore.Downloads.DATE_MODIFIED
                )
                val selection = "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
                val selectionArgs = arrayOf("%.xlsx")
                try {
                    context.contentResolver.query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        projection,
                        selection,
                        selectionArgs,
                        "${MediaStore.Downloads.DATE_MODIFIED} DESC"
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                        val modCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(idCol)
                            val name = cursor.getString(nameCol) ?: continue
                            val size = cursor.getLong(sizeCol)
                            val mod = cursor.getLong(modCol) * 1000L
                            val contentUri = ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                id
                            )
                            val inspected = inspectUri(contentUri)
                            val file = ScannedXlsxFile(
                                uriString = contentUri.toString(),
                                name = name,
                                sizeBytes = size,
                                lastModified = mod,
                                sheetCount = inspected.sheetCount,
                                rowCountPreview = inspected.firstSheetRows,
                                isCorrupt = inspected.isCorrupt,
                                errorReason = inspected.reason?.name,
                                locationLabel = "Downloads"
                            )
                            found[file.uriString] = file
                        }
                    }
                } catch (_: Exception) {
                }
            }

            // 3. Scan app-local exported files in filesDir/local_exports
            val localDir = File(context.filesDir, "local_exports")
            localDir.listFiles { f -> f.extension.equals("xlsx", ignoreCase = true) }?.forEach { file ->
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val inspected = file.inputStream().use { XlsxEngine.inspectXlsx(it) }
                val item = ScannedXlsxFile(
                    uriString = uri.toString(),
                    name = file.name,
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                    sheetCount = inspected.sheetCount,
                    rowCountPreview = inspected.firstSheetRows,
                    isCorrupt = inspected.isCorrupt,
                    errorReason = inspected.reason?.name,
                    locationLabel = "App Storage"
                )
                found[item.uriString] = item
            }

            found.values.sortedByDescending { it.lastModified }
        }

    private fun scanDocumentTreeRecursive(
        dir: DocumentFile,
        out: MutableMap<String, ScannedXlsxFile>,
        depth: Int
    ) {
        if (depth > 3) return
        dir.listFiles().forEach { child ->
            if (child.isDirectory) {
                scanDocumentTreeRecursive(child, out, depth + 1)
            } else {
                val name = child.name ?: return@forEach
                if (name.endsWith(".xlsx", ignoreCase = true)) {
                    val inspected = inspectUri(child.uri)
                    val item = ScannedXlsxFile(
                        uriString = child.uri.toString(),
                        name = name,
                        sizeBytes = child.length(),
                        lastModified = child.lastModified(),
                        sheetCount = inspected.sheetCount,
                        rowCountPreview = inspected.firstSheetRows,
                        isCorrupt = inspected.isCorrupt,
                        errorReason = inspected.reason?.name,
                        locationLabel = dir.name ?: "Folder"
                    )
                    out[item.uriString] = item
                }
            }
        }
    }

    private fun inspectUri(uri: Uri) = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            XlsxEngine.inspectXlsx(stream)
        } ?: com.example.engine.XlsxInspectionResult(0, 0, true, CorruptReason.IO_ERROR)
    } catch (_: Exception) {
        com.example.engine.XlsxInspectionResult(0, 0, true, CorruptReason.IO_ERROR)
    }

    suspend fun openXlsxFromUri(uri: Uri): Result<WorkbookDocument> =
        withContext(Dispatchers.IO) {
            try {
                val fileName = resolveFileName(uri)
                val stream = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(
                        CorruptXlsxException(CorruptReason.IO_ERROR, "Cannot open input stream")
                    )
                val doc = stream.use {
                    XlsxEngine.readWorkbook(it, fileName, uri.toString())
                }
                db.recentFileDao().upsertRecentFile(
                    RecentFileEntity(
                        uriString = uri.toString(),
                        name = fileName,
                        sizeBytes = resolveFileSize(uri),
                        lastOpened = System.currentTimeMillis(),
                        sheetCount = doc.sheets.size,
                        rowCountPreview = doc.activeSheet.rowCount,
                        isCorrupt = false,
                        errorReason = null
                    )
                )
                Result.success(doc)
            } catch (e: CorruptXlsxException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(CorruptXlsxException(CorruptReason.IO_ERROR, e.message ?: "Read failed"))
            }
        }

    suspend fun exportToDownloads(workbook: WorkbookDocument, desiredFileName: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                val cleanName = ensureXlsxExtension(desiredFileName)
                val bytes = ByteArrayOutputStream().use { baos ->
                    XlsxEngine.writeWorkbook(workbook, baos)
                    baos.toByteArray()
                }

                // Also keep a copy in app local_exports so it shows up in scanned list
                val localCopy = File(context.filesDir, "local_exports/$cleanName")
                localCopy.parentFile?.mkdirs()
                FileOutputStream(localCopy).use { it.write(bytes) }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
                        put(
                            MediaStore.Downloads.MIME_TYPE,
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        )
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            "${Environment.DIRECTORY_DOWNLOADS}/SheetForge"
                        )
                    }
                    val uri = context.contentResolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: return@withContext Result.failure(IllegalStateException("MediaStore insert failed"))
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                    } ?: return@withContext Result.failure(IllegalStateException("Cannot write output"))
                    Result.success(uri)
                } else {
                    @Suppress("DEPRECATION")
                    val downloadsDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "SheetForge"
                    )
                    downloadsDir.mkdirs()
                    val outFile = File(downloadsDir, cleanName)
                    FileOutputStream(outFile).use { it.write(bytes) }
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        outFile
                    )
                    Result.success(uri)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun prepareShareFileUri(workbook: WorkbookDocument, desiredFileName: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                val cleanName = ensureXlsxExtension(desiredFileName)
                val exportDir = File(context.cacheDir, "exports")
                exportDir.mkdirs()
                val shareFile = File(exportDir, cleanName)
                FileOutputStream(shareFile).use { fos ->
                    XlsxEngine.writeWorkbook(workbook, fos)
                }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    shareFile
                )
                Result.success(uri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun ensureXlsxExtension(name: String): String {
        val trimmed = name.trim().ifEmpty { "SheetForge_Export" }
        return if (trimmed.endsWith(".xlsx", ignoreCase = true)) trimmed else "$trimmed.xlsx"
    }

    private fun resolveFileName(uri: Uri): String {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx) ?: "workbook.xlsx"
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "workbook.xlsx"
    }

    private fun resolveFileSize(uri: Uri): Long {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0) return cursor.getLong(idx)
                }
            }
        }
        return 0L
    }

    // --- Drafts & Version Backups ---

    suspend fun saveDraft(workbook: WorkbookDocument) = withContext(Dispatchers.IO) {
        val draftFile = File(context.filesDir, "drafts/active_draft.json.gz")
        WorkbookSerializer.saveCompressed(workbook, draftFile)
        val totalRows = workbook.sheets.sumOf { it.rowCount }
        db.draftDao().upsertDraft(
            DraftEntity(
                fileName = workbook.fileName,
                sourceUri = workbook.sourceUri,
                payloadPath = draftFile.absolutePath,
                sheetCount = workbook.sheets.size,
                totalRows = totalRows,
                savedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun loadDraft(): WorkbookDocument? = withContext(Dispatchers.IO) {
        val entity = db.draftDao().getActiveDraft() ?: return@withContext null
        WorkbookSerializer.loadCompressed(File(entity.payloadPath))
    }

    suspend fun clearDraft() = withContext(Dispatchers.IO) {
        val entity = db.draftDao().getActiveDraft()
        if (entity != null) {
            File(entity.payloadPath).delete()
        }
        db.draftDao().clearDraft()
    }

    suspend fun createVersionBackup(workbook: WorkbookDocument, label: String): VersionBackupEntity =
        withContext(Dispatchers.IO) {
            val backupId = UUID.randomUUID().toString()
            val file = File(context.filesDir, "versions/$backupId.json.gz")
            WorkbookSerializer.saveCompressed(workbook, file)
            val totalRows = workbook.sheets.sumOf { it.rowCount }
            val modifiedCount = workbook.sheets.sumOf { s ->
                s.rows.sumOf { row -> row.count { it.isModified } }
            }
            val entity = VersionBackupEntity(
                id = backupId,
                workbookId = workbook.id,
                fileName = workbook.fileName,
                label = label,
                payloadPath = file.absolutePath,
                sheetCount = workbook.sheets.size,
                totalRows = totalRows,
                modifiedCells = modifiedCount,
                createdAt = System.currentTimeMillis()
            )
            db.versionBackupDao().insertBackup(entity)
            entity
        }

    suspend fun restoreVersionBackup(backupId: String): WorkbookDocument? =
        withContext(Dispatchers.IO) {
            val entity = db.versionBackupDao().getBackupById(backupId) ?: return@withContext null
            WorkbookSerializer.loadCompressed(File(entity.payloadPath))
        }

    suspend fun deleteVersionBackup(backupId: String) = withContext(Dispatchers.IO) {
        val entity = db.versionBackupDao().getBackupById(backupId)
        if (entity != null) {
            File(entity.payloadPath).delete()
        }
        db.versionBackupDao().deleteBackupById(backupId)
    }

    // --- Workbook Factories ---

    fun createBlankWorkbook(): WorkbookDocument {
        val headers = listOf("Item", "Category", "Date", "Qty", "Price", "Total")
        val headerStyle = CellStyle(
            bold = true,
            fontFamily = CellFontFamily.SANS,
            fontSizeSp = 13,
            textColorHex = "FFFFFFFF",
            fillColorHex = "FF0F766E"
        )
        val rows = MutableList(25) { r ->
            if (r == 0) {
                headers.map { CellData(rawValue = it, style = headerStyle) }
            } else if (r == 1) {
                listOf(
                    CellData("Sample Item", validationType = CellValidationType.TEXT),
                    CellData("Office", validationType = CellValidationType.TEXT),
                    CellData("2026-11-30", validationType = CellValidationType.DATE),
                    CellData("4", validationType = CellValidationType.NUMBER),
                    CellData("25000", validationType = CellValidationType.NUMBER),
                    CellData("=D2*E2", formula = "=D2*E2", validationType = CellValidationType.NUMBER)
                )
            } else {
                List(headers.size) { CellData() }
            }
        }
        val summaryRows = listOf(
            listOf(
                CellData("Metric", style = headerStyle),
                CellData("Formula Result", style = headerStyle)
            ),
            listOf(
                CellData("Total Qty"),
                CellData("=SUM(Sheet1!D2:D25)", formula = "=SUM(D2:D25)")
            ),
            listOf(
                CellData("Count Entries"),
                CellData("=COUNT(D2:D25)", formula = "=COUNT(D2:D25)")
            )
        )
        return WorkbookDocument(
            id = UUID.randomUUID().toString(),
            fileName = "New_Workbook.xlsx",
            sheets = listOf(
                SheetData(name = "Data", rows = rows, colCount = 6, frozenHeaderRows = 1),
                SheetData(name = "Notes", rows = List(10) { List(4) { CellData() } }, colCount = 4)
            )
        )
    }

    suspend fun create12kBenchmarkWorkbook(): WorkbookDocument = withContext(Dispatchers.Default) {
        val headerStyle = CellStyle(
            bold = true,
            fontFamily = CellFontFamily.SANS,
            fontSizeSp = 13,
            textColorHex = "FFFFFFFF",
            fillColorHex = "FF0F766E"
        )
        val headers = listOf("SKU", "Product", "Category", "Date", "Qty", "Unit Price", "Subtotal")
        val categories = listOf("Electronics", "Stationery", "Logistics", "Hardware", "Packaging")
        val rows = ArrayList<List<CellData>>(12001)
        rows.add(headers.map { CellData(rawValue = it, style = headerStyle) })

        for (i in 1..12000) {
            val cat = categories[i % categories.size]
            val qty = ((i * 7) % 45) + 1
            val price = (((i * 13) % 90) + 10) * 1000
            val day = (i % 28) + 1
            val month = (i % 12) + 1
            val dateStr = "2026-%02d-%02d".format(month, day)
            val rowNum = i + 1
            rows.add(
                listOf(
                    CellData("SKU-%05d".format(i), validationType = CellValidationType.TEXT),
                    CellData("$cat Item #$i", validationType = CellValidationType.TEXT),
                    CellData(cat, validationType = CellValidationType.TEXT),
                    CellData(dateStr, validationType = CellValidationType.DATE),
                    CellData(qty.toString(), validationType = CellValidationType.NUMBER),
                    CellData(price.toString(), validationType = CellValidationType.NUMBER),
                    CellData("=E$rowNum*F$rowNum", formula = "=E$rowNum*F$rowNum", validationType = CellValidationType.NUMBER)
                )
            )
        }

        val summarySheet = SheetData(
            name = "Summary",
            rows = listOf(
                listOf(
                    CellData("Summary KPI", style = headerStyle),
                    CellData("Value", style = headerStyle),
                    CellData("Notes", style = headerStyle)
                ),
                listOf(
                    CellData("Total Units (First 500)"),
                    CellData("=SUM(B2:B4)", formula = "=SUM(B2:B4)"),
                    CellData("Editable formula cell")
                ),
                listOf(
                    CellData("Sample Batch 1"),
                    CellData("120"),
                    CellData("Q1")
                ),
                listOf(
                    CellData("Sample Batch 2"),
                    CellData("240"),
                    CellData("Q2")
                ),
                listOf(
                    CellData("Sample Batch 3"),
                    CellData("360"),
                    CellData("Q3")
                ),
                listOf(
                    CellData("Average Batch"),
                    CellData("=AVERAGE(B3:B5)", formula = "=AVERAGE(B3:B5)"),
                    CellData("=AVERAGE")
                ),
                listOf(
                    CellData("Count Batches"),
                    CellData("=COUNT(B3:B5)", formula = "=COUNT(B3:B5)"),
                    CellData("=COUNT")
                )
            ),
            colCount = 3,
            frozenHeaderRows = 1
        )

        WorkbookDocument(
            id = UUID.randomUUID().toString(),
            fileName = "Inventory_12000_Rows.xlsx",
            sheets = listOf(
                SheetData(
                    name = "Transactions",
                    rows = rows,
                    colCount = 7,
                    frozenHeaderRows = 1
                ),
                summarySheet
            )
        )
    }

    fun createWorkbookFromOcrTable(table: List<List<String>>): WorkbookDocument {
        val maxCols = table.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        val headerStyle = CellStyle(
            bold = true,
            fontFamily = CellFontFamily.SANS,
            fontSizeSp = 13,
            textColorHex = "FFFFFFFF",
            fillColorHex = "FF0F766E"
        )
        val rows = table.mapIndexed { rIdx, row ->
            List(maxCols) { cIdx ->
                val raw = row.getOrNull(cIdx) ?: ""
                val inferred = com.example.engine.CellValidator.inferValidationType(raw)
                CellData(
                    rawValue = raw,
                    style = if (rIdx == 0) headerStyle else CellStyle(),
                    validationType = if (rIdx == 0) CellValidationType.TEXT else inferred,
                    isModified = true
                )
            }
        }
        return WorkbookDocument(
            id = UUID.randomUUID().toString(),
            fileName = "OCR_Scan_${System.currentTimeMillis() % 10000}.xlsx",
            sheets = listOf(
                SheetData(
                    name = "OCR_Table",
                    rows = rows,
                    colCount = maxCols,
                    frozenHeaderRows = if (rows.size > 1) 1 else 0
                )
            )
        )
    }
}
