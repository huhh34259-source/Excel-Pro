package com.example.data

import com.example.model.WorkbookDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object WorkbookSerializer {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    suspend fun saveCompressed(workbook: WorkbookDocument, targetFile: File) =
        withContext(Dispatchers.IO) {
            targetFile.parentFile?.mkdirs()
            val encoded = json.encodeToString(workbook)
            GZIPOutputStream(BufferedOutputStream(FileOutputStream(targetFile))).use { gzos ->
                gzos.write(encoded.toByteArray(Charsets.UTF_8))
            }
        }

    suspend fun loadCompressed(sourceFile: File): WorkbookDocument? =
        withContext(Dispatchers.IO) {
            if (!sourceFile.exists()) return@withContext null
            try {
                val text = GZIPInputStream(BufferedInputStream(FileInputStream(sourceFile))).use { gzis ->
                    gzis.readBytes().toString(Charsets.UTF_8)
                }
                json.decodeFromString<WorkbookDocument>(text)
            } catch (_: Exception) {
                null
            }
        }
}
