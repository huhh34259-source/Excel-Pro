package com.example.engine

import android.util.Xml
import com.example.model.CellAddress
import com.example.model.CellData
import com.example.model.CellFontFamily
import com.example.model.CellStyle
import com.example.model.CellValidationType
import com.example.model.CorruptReason
import com.example.model.CorruptXlsxException
import com.example.model.SheetData
import com.example.model.WorkbookDocument
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class XlsxInspectionResult(
    val sheetCount: Int,
    val firstSheetRows: Int,
    val isCorrupt: Boolean,
    val reason: CorruptReason? = null
)

object XlsxEngine {

    private data class FontDef(
        val bold: Boolean = false,
        val name: String? = null,
        val sizeSp: Int = 13,
        val colorHex: String? = null
    )

    private data class StyleDef(
        val numFmtId: Int = 0,
        val fontId: Int = 0,
        val fillId: Int = 0
    )

    private data class SheetRef(
        val name: String,
        val relId: String
    )

    private val excelDateFormatIds = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 45, 46, 47)

    fun inspectXlsx(inputStream: InputStream): XlsxInspectionResult {
        return try {
            val entries = readZipEntries(inputStream)
            val workbookBytes = findEntry(entries, "xl/workbook.xml")
                ?: return XlsxInspectionResult(0, 0, true, CorruptReason.MISSING_WORKBOOK)
            val sheets = parseWorkbookRefs(workbookBytes)
            if (sheets.isEmpty()) {
                return XlsxInspectionResult(0, 0, true, CorruptReason.MISSING_WORKBOOK)
            }
            val relsBytes = findEntry(entries, "xl/_rels/workbook.xml.rels")
            val relMap = relsBytes?.let { parseWorkbookRels(it) } ?: emptyMap()
            val firstTarget = relMap[sheets.first().relId] ?: "worksheets/sheet1.xml"
            val firstPath = normalizeXlPath(firstTarget)
            val firstSheetBytes = findEntry(entries, firstPath)
                ?: return XlsxInspectionResult(sheets.size, 0, true, CorruptReason.MISSING_WORKBOOK)
            val rowCount = countRowsQuick(firstSheetBytes)
            XlsxInspectionResult(
                sheetCount = sheets.size,
                firstSheetRows = rowCount,
                isCorrupt = false
            )
        } catch (e: CorruptXlsxException) {
            XlsxInspectionResult(0, 0, true, e.reason)
        } catch (_: Exception) {
            XlsxInspectionResult(0, 0, true, CorruptReason.IO_ERROR)
        }
    }

    @Throws(CorruptXlsxException::class)
    fun readWorkbook(
        inputStream: InputStream,
        fileName: String,
        sourceUri: String?
    ): WorkbookDocument {
        val entries = readZipEntries(inputStream)

        val workbookBytes = findEntry(entries, "xl/workbook.xml")
            ?: throw CorruptXlsxException(
                CorruptReason.MISSING_WORKBOOK,
                "Missing xl/workbook.xml inside archive"
            )

        val sheetRefs = try {
            parseWorkbookRefs(workbookBytes)
        } catch (e: XmlPullParserException) {
            throw CorruptXlsxException(CorruptReason.MALFORMED_XML, e.message ?: "Malformed workbook.xml")
        }

        if (sheetRefs.isEmpty()) {
            throw CorruptXlsxException(CorruptReason.MISSING_WORKBOOK, "No sheets found in workbook.xml")
        }

        val relsMap = findEntry(entries, "xl/_rels/workbook.xml.rels")?.let {
            try {
                parseWorkbookRels(it)
            } catch (e: XmlPullParserException) {
                throw CorruptXlsxException(CorruptReason.MALFORMED_XML, e.message ?: "Malformed workbook.xml.rels")
            }
        } ?: emptyMap()

        val sharedStrings = findEntry(entries, "xl/sharedStrings.xml")?.let {
            try {
                parseSharedStrings(it)
            } catch (e: XmlPullParserException) {
                throw CorruptXlsxException(CorruptReason.MALFORMED_XML, e.message ?: "Malformed sharedStrings.xml")
            }
        } ?: emptyList()

        val (styles, fonts, fills, customDateIds) = findEntry(entries, "xl/styles.xml")?.let {
            try {
                parseStyles(it)
            } catch (e: XmlPullParserException) {
                throw CorruptXlsxException(CorruptReason.MALFORMED_XML, e.message ?: "Malformed styles.xml")
            }
        } ?: ParsedStyles(emptyList(), emptyList(), emptyList(), emptySet())

        val parsedSheets = mutableListOf<SheetData>()
        for ((index, ref) in sheetRefs.withIndex()) {
            val target = relsMap[ref.relId] ?: "worksheets/sheet${index + 1}.xml"
            val path = normalizeXlPath(target)
            val sheetBytes = findEntry(entries, path)
                ?: throw CorruptXlsxException(
                    CorruptReason.MISSING_WORKBOOK,
                    "Missing worksheet $path"
                )
            val sheet = try {
                parseWorksheet(
                    name = ref.name,
                    bytes = sheetBytes,
                    sharedStrings = sharedStrings,
                    styles = styles,
                    fonts = fonts,
                    fills = fills,
                    dateFmtIds = excelDateFormatIds + customDateIds
                )
            } catch (e: XmlPullParserException) {
                throw CorruptXlsxException(
                    CorruptReason.MALFORMED_XML,
                    "Malformed XML in ${ref.name}: ${e.message}"
                )
            }
            parsedSheets.add(sheet)
        }

        return WorkbookDocument(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            sourceUri = sourceUri,
            sheets = parsedSheets,
            activeSheetIndex = 0,
            lastModified = System.currentTimeMillis()
        )
    }

    fun writeWorkbook(workbook: WorkbookDocument, outputStream: OutputStream) {
        val sharedStringsMap = LinkedHashMap<String, Int>()
        val sharedStringsList = ArrayList<String>()

        fun internString(text: String): Int {
            return sharedStringsMap.getOrPut(text) {
                val idx = sharedStringsList.size
                sharedStringsList.add(text)
                idx
            }
        }

        // Collect unique styles
        val fonts = mutableListOf(FontDef(bold = false, name = "Calibri", sizeSp = 13, colorHex = null))
        val fontMap = HashMap<FontDef, Int>().apply { put(fonts[0], 0) }

        val fills = mutableListOf<String?>(null, null) // 0=none, 1=gray125 per OOXML spec
        val fillMap = HashMap<String?, Int>().apply { put(null, 0) }

        val cellXfs = mutableListOf(StyleDef(0, 0, 0))
        val xfMap = HashMap<StyleDef, Int>().apply { put(cellXfs[0], 0) }

        fun styleIndexFor(style: CellStyle, validationType: CellValidationType): Int {
            val fontName = when (style.fontFamily) {
                CellFontFamily.SANS -> "Calibri"
                CellFontFamily.SERIF -> "Georgia"
                CellFontFamily.MONO -> "Consolas"
            }
            val fontDef = FontDef(
                bold = style.bold,
                name = fontName,
                sizeSp = style.fontSizeSp,
                colorHex = style.textColorHex
            )
            val fontId = fontMap.getOrPut(fontDef) {
                fonts.add(fontDef)
                fonts.lastIndex
            }
            val fillId = if (style.fillColorHex != null) {
                fillMap.getOrPut(style.fillColorHex) {
                    fills.add(style.fillColorHex)
                    fills.lastIndex
                }
            } else 0
            val numFmtId = if (validationType == CellValidationType.DATE) 14 else 0
            val xf = StyleDef(numFmtId = numFmtId, fontId = fontId, fillId = fillId)
            return xfMap.getOrPut(xf) {
                cellXfs.add(xf)
                cellXfs.lastIndex
            }
        }

        // Pre-intern strings & styles across sheets
        val sheetStyleIndices = ArrayList<Array<IntArray>>(workbook.sheets.size)
        for (sheet in workbook.sheets) {
            val rowsArr = Array(sheet.rows.size) { r ->
                val row = sheet.rows[r]
                IntArray(row.size) { c ->
                    val cell = row[c]
                    if (!cell.isFormula && cell.rawValue.isNotEmpty() &&
                        cell.rawValue.trim().toDoubleOrNull() == null
                    ) {
                        internString(cell.rawValue)
                    }
                    styleIndexFor(cell.style, cell.validationType)
                }
            }
            sheetStyleIndices.add(rowsArr)
        }

        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            // 1. [Content_Types].xml
            writeZipEntry(zos, "[Content_Types].xml") { out ->
                val s = Xml.newSerializer()
                s.setOutput(out, "UTF-8")
                s.startDocument("UTF-8", true)
                s.startTag(null, "Types")
                s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/package/2006/content-types")
                addDefaultType(s, "rels", "application/vnd.openxmlformats-package.relationships+xml")
                addDefaultType(s, "xml", "application/xml")
                addOverrideType(s, "/xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml")
                addOverrideType(s, "/xl/styles.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml")
                addOverrideType(s, "/xl/sharedStrings.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml")
                for (i in workbook.sheets.indices) {
                    addOverrideType(s, "/xl/worksheets/sheet${i + 1}.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml")
                }
                s.endTag(null, "Types")
                s.endDocument()
            }

            // 2. _rels/.rels
            writeZipEntry(zos, "_rels/.rels") { out ->
                val s = Xml.newSerializer()
                s.setOutput(out, "UTF-8")
                s.startDocument("UTF-8", true)
                s.startTag(null, "Relationships")
                s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/package/2006/relationships")
                s.startTag(null, "Relationship")
                s.attribute(null, "Id", "rId1")
                s.attribute(null, "Type", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument")
                s.attribute(null, "Target", "xl/workbook.xml")
                s.endTag(null, "Relationship")
                s.endTag(null, "Relationships")
                s.endDocument()
            }

            // 3. xl/workbook.xml
            writeZipEntry(zos, "xl/workbook.xml") { out ->
                val s = Xml.newSerializer()
                s.setOutput(out, "UTF-8")
                s.startDocument("UTF-8", true)
                s.startTag(null, "workbook")
                s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/spreadsheetml/2006/main")
                s.attribute(null, "xmlns:r", "http://schemas.openxmlformats.org/officeDocument/2006/relationships")
                s.startTag(null, "sheets")
                workbook.sheets.forEachIndexed { idx, sheet ->
                    s.startTag(null, "sheet")
                    s.attribute(null, "name", sheet.name)
                    s.attribute(null, "sheetId", (idx + 1).toString())
                    s.attribute(null, "r:id", "rId${idx + 1}")
                    s.endTag(null, "sheet")
                }
                s.endTag(null, "sheets")
                s.endTag(null, "workbook")
                s.endDocument()
            }

            // 4. xl/_rels/workbook.xml.rels
            writeZipEntry(zos, "xl/_rels/workbook.xml.rels") { out ->
                val s = Xml.newSerializer()
                s.setOutput(out, "UTF-8")
                s.startDocument("UTF-8", true)
                s.startTag(null, "Relationships")
                s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/package/2006/relationships")
                workbook.sheets.forEachIndexed { idx, _ ->
                    s.startTag(null, "Relationship")
                    s.attribute(null, "Id", "rId${idx + 1}")
                    s.attribute(null, "Type", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet")
                    s.attribute(null, "Target", "worksheets/sheet${idx + 1}.xml")
                    s.endTag(null, "Relationship")
                }
                val stylesRelId = workbook.sheets.size + 1
                s.startTag(null, "Relationship")
                s.attribute(null, "Id", "rId$stylesRelId")
                s.attribute(null, "Type", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles")
                s.attribute(null, "Target", "styles.xml")
                s.endTag(null, "Relationship")

                val ssRelId = workbook.sheets.size + 2
                s.startTag(null, "Relationship")
                s.attribute(null, "Id", "rId$ssRelId")
                s.attribute(null, "Type", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings")
                s.attribute(null, "Target", "sharedStrings.xml")
                s.endTag(null, "Relationship")

                s.endTag(null, "Relationships")
                s.endDocument()
            }

            // 5. xl/sharedStrings.xml
            writeZipEntry(zos, "xl/sharedStrings.xml") { out ->
                val s = Xml.newSerializer()
                s.setOutput(out, "UTF-8")
                s.startDocument("UTF-8", true)
                s.startTag(null, "sst")
                s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/spreadsheetml/2006/main")
                s.attribute(null, "count", sharedStringsList.size.toString())
                s.attribute(null, "uniqueCount", sharedStringsList.size.toString())
                for (str in sharedStringsList) {
                    s.startTag(null, "si")
                    s.startTag(null, "t")
                    if (str.startsWith(" ") || str.endsWith(" ")) {
                        s.attribute(null, "xml:space", "preserve")
                    }
                    s.text(str)
                    s.endTag(null, "t")
                    s.endTag(null, "si")
                }
                s.endTag(null, "sst")
                s.endDocument()
            }

            // 6. xl/styles.xml
            writeZipEntry(zos, "xl/styles.xml") { out ->
                val s = Xml.newSerializer()
                s.setOutput(out, "UTF-8")
                s.startDocument("UTF-8", true)
                s.startTag(null, "styleSheet")
                s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/spreadsheetml/2006/main")

                s.startTag(null, "fonts")
                s.attribute(null, "count", fonts.size.toString())
                for (f in fonts) {
                    s.startTag(null, "font")
                    if (f.bold) {
                        s.startTag(null, "b")
                        s.endTag(null, "b")
                    }
                    s.startTag(null, "sz")
                    s.attribute(null, "val", f.sizeSp.toString())
                    s.endTag(null, "sz")
                    if (!f.colorHex.isNullOrBlank()) {
                        s.startTag(null, "color")
                        s.attribute(null, "rgb", f.colorHex)
                        s.endTag(null, "color")
                    }
                    s.startTag(null, "name")
                    s.attribute(null, "val", f.name ?: "Calibri")
                    s.endTag(null, "name")
                    s.endTag(null, "font")
                }
                s.endTag(null, "fonts")

                s.startTag(null, "fills")
                s.attribute(null, "count", fills.size.toString())
                fills.forEachIndexed { idx, colorHex ->
                    s.startTag(null, "fill")
                    s.startTag(null, "patternFill")
                    when {
                        idx == 0 -> s.attribute(null, "patternType", "none")
                        idx == 1 && colorHex == null -> s.attribute(null, "patternType", "gray125")
                        else -> {
                            s.attribute(null, "patternType", "solid")
                            if (colorHex != null) {
                                s.startTag(null, "fgColor")
                                s.attribute(null, "rgb", colorHex)
                                s.endTag(null, "fgColor")
                            }
                        }
                    }
                    s.endTag(null, "patternFill")
                    s.endTag(null, "fill")
                }
                s.endTag(null, "fills")

                s.startTag(null, "borders")
                s.attribute(null, "count", "1")
                s.startTag(null, "border")
                s.startTag(null, "left"); s.endTag(null, "left")
                s.startTag(null, "right"); s.endTag(null, "right")
                s.startTag(null, "top"); s.endTag(null, "top")
                s.startTag(null, "bottom"); s.endTag(null, "bottom")
                s.startTag(null, "diagonal"); s.endTag(null, "diagonal")
                s.endTag(null, "border")
                s.endTag(null, "borders")

                s.startTag(null, "cellStyleXfs")
                s.attribute(null, "count", "1")
                s.startTag(null, "xf")
                s.attribute(null, "numFmtId", "0")
                s.attribute(null, "fontId", "0")
                s.attribute(null, "fillId", "0")
                s.attribute(null, "borderId", "0")
                s.endTag(null, "xf")
                s.endTag(null, "cellStyleXfs")

                s.startTag(null, "cellXfs")
                s.attribute(null, "count", cellXfs.size.toString())
                for (xf in cellXfs) {
                    s.startTag(null, "xf")
                    s.attribute(null, "numFmtId", xf.numFmtId.toString())
                    s.attribute(null, "fontId", xf.fontId.toString())
                    s.attribute(null, "fillId", xf.fillId.toString())
                    s.attribute(null, "borderId", "0")
                    s.attribute(null, "xfId", "0")
                    if (xf.fontId > 0) s.attribute(null, "applyFont", "1")
                    if (xf.fillId > 0) s.attribute(null, "applyFill", "1")
                    if (xf.numFmtId > 0) s.attribute(null, "applyNumberFormat", "1")
                    s.endTag(null, "xf")
                }
                s.endTag(null, "cellXfs")
                s.endTag(null, "styleSheet")
                s.endDocument()
            }

            // 7. xl/worksheets/sheet{i}.xml
            workbook.sheets.forEachIndexed { sheetIdx, sheet ->
                val styleIndices = sheetStyleIndices[sheetIdx]
                writeZipEntry(zos, "xl/worksheets/sheet${sheetIdx + 1}.xml") { out ->
                    val s = Xml.newSerializer()
                    s.setOutput(out, "UTF-8")
                    s.startDocument("UTF-8", true)
                    s.startTag(null, "worksheet")
                    s.attribute(null, "xmlns", "http://schemas.openxmlformats.org/spreadsheetml/2006/main")

                    if (sheet.frozenHeaderRows > 0) {
                        s.startTag(null, "sheetViews")
                        s.startTag(null, "sheetView")
                        s.attribute(null, "workbookViewId", "0")
                        s.startTag(null, "pane")
                        s.attribute(null, "ySplit", sheet.frozenHeaderRows.toString())
                        s.attribute(null, "topLeftCell", "A${sheet.frozenHeaderRows + 1}")
                        s.attribute(null, "activePane", "bottomLeft")
                        s.attribute(null, "state", "frozen")
                        s.endTag(null, "pane")
                        s.endTag(null, "sheetView")
                        s.endTag(null, "sheetViews")
                    }

                    s.startTag(null, "sheetData")
                    sheet.rows.forEachIndexed { rIdx, rowCells ->
                        val hasContent = rowCells.any { it.rawValue.isNotEmpty() || it.isFormula || styleIndices[rIdx].getOrElse(0) { 0 } != 0 }
                        if (hasContent || rowCells.any { it.style != CellStyle() }) {
                            s.startTag(null, "row")
                            s.attribute(null, "r", (rIdx + 1).toString())
                            rowCells.forEachIndexed { cIdx, cell ->
                                val sIdx = styleIndices[rIdx][cIdx]
                                val isStyled = sIdx != 0
                                if (cell.rawValue.isNotEmpty() || cell.isFormula || isStyled) {
                                    val ref = "${CellAddress.colIndexToLetters(cIdx)}${rIdx + 1}"
                                    s.startTag(null, "c")
                                    s.attribute(null, "r", ref)
                                    if (isStyled) s.attribute(null, "s", sIdx.toString())

                                    val formula = cell.effectiveFormula
                                    if (formula != null) {
                                        val eval = FormulaEngine.evaluateCell(sheet, rIdx, cIdx)
                                        if (eval.isError) {
                                            s.attribute(null, "t", "str")
                                        }
                                        s.startTag(null, "f")
                                        s.text(formula.removePrefix("="))
                                        s.endTag(null, "f")
                                        s.startTag(null, "v")
                                        s.text(eval.displayValue)
                                        s.endTag(null, "v")
                                    } else if (cell.rawValue.isNotEmpty()) {
                                        val num = cell.rawValue.trim().toDoubleOrNull()
                                        if (num != null && cell.validationType != CellValidationType.TEXT && !cell.rawValue.startsWith("0") || (num != null && cell.rawValue.trim() == "0")) {
                                            s.startTag(null, "v")
                                            s.text(cell.rawValue.trim())
                                            s.endTag(null, "v")
                                        } else if (num != null && cell.validationType == CellValidationType.NUMBER) {
                                            s.startTag(null, "v")
                                            s.text(cell.rawValue.trim())
                                            s.endTag(null, "v")
                                        } else {
                                            val ssIdx = sharedStringsMap[cell.rawValue]
                                            if (ssIdx != null) {
                                                s.attribute(null, "t", "s")
                                                s.startTag(null, "v")
                                                s.text(ssIdx.toString())
                                                s.endTag(null, "v")
                                            } else {
                                                s.attribute(null, "t", "inlineStr")
                                                s.startTag(null, "is")
                                                s.startTag(null, "t")
                                                s.text(cell.rawValue)
                                                s.endTag(null, "t")
                                                s.endTag(null, "is")
                                            }
                                        }
                                    }
                                    s.endTag(null, "c")
                                }
                            }
                            s.endTag(null, "row")
                        }
                    }
                    s.endTag(null, "sheetData")

                    if (sheet.isProtected) {
                        s.startTag(null, "sheetProtection")
                        sheet.excelProtectionHash?.let { hash ->
                            s.attribute(null, "password", hash)
                        }
                        s.attribute(null, "sheet", "1")
                        s.attribute(null, "objects", "1")
                        s.attribute(null, "scenarios", "1")
                        s.endTag(null, "sheetProtection")
                    }

                    s.endTag(null, "worksheet")
                    s.endDocument()
                }
            }
        }
    }

    private fun writeZipEntry(
        zos: ZipOutputStream,
        entryName: String,
        writer: (OutputStream) -> Unit
    ) {
        zos.putNextEntry(ZipEntry(entryName))
        val baos = ByteArrayOutputStream()
        writer(baos)
        zos.write(baos.toByteArray())
        zos.closeEntry()
    }

    private fun addDefaultType(s: org.xmlpull.v1.XmlSerializer, ext: String, type: String) {
        s.startTag(null, "Default")
        s.attribute(null, "Extension", ext)
        s.attribute(null, "ContentType", type)
        s.endTag(null, "Default")
    }

    private fun addOverrideType(s: org.xmlpull.v1.XmlSerializer, partName: String, type: String) {
        s.startTag(null, "Override")
        s.attribute(null, "PartName", partName)
        s.attribute(null, "ContentType", type)
        s.endTag(null, "Override")
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val allBytes = try {
            inputStream.readBytes()
        } catch (e: Exception) {
            throw CorruptXlsxException(CorruptReason.IO_ERROR, e.message ?: "Stream read failure")
        }

        if (allBytes.isEmpty()) {
            throw CorruptXlsxException(CorruptReason.EMPTY_FILE, "File is 0 bytes")
        }

        if (allBytes.size < 4 ||
            allBytes[0] != 0x50.toByte() ||
            allBytes[1] != 0x4B.toByte()
        ) {
            throw CorruptXlsxException(CorruptReason.NOT_ZIP, "Missing PK ZIP signature")
        }

        val entries = LinkedHashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(allBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val normalized = entry.name.trimStart('/')
                        entries[normalized] = zis.readBytes()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: ZipException) {
            throw CorruptXlsxException(CorruptReason.NOT_ZIP, e.message ?: "Corrupt ZIP container")
        } catch (e: Exception) {
            throw CorruptXlsxException(CorruptReason.IO_ERROR, e.message ?: "ZIP decompression error")
        }

        if (entries.isEmpty()) {
            throw CorruptXlsxException(CorruptReason.NOT_ZIP, "ZIP archive contains no entries")
        }
        return entries
    }

    private fun findEntry(entries: Map<String, ByteArray>, path: String): ByteArray? {
        return entries[path] ?: entries.entries.firstOrNull {
            it.key.equals(path, ignoreCase = true)
        }?.value
    }

    private fun normalizeXlPath(target: String): String {
        val cleaned = target.trimStart('/')
        return if (cleaned.startsWith("xl/", ignoreCase = true)) cleaned else "xl/$cleaned"
    }

    private fun parseWorkbookRefs(bytes: ByteArray): List<SheetRef> {
        val list = mutableListOf<SheetRef>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("sheet", ignoreCase = true)) {
                val name = parser.getAttributeValue(null, "name") ?: "Sheet${list.size + 1}"
                val relId = parser.getAttributeValue(null, "r:id")
                    ?: parser.getAttributeValue(null, "id")
                    ?: "rId${list.size + 1}"
                list.add(SheetRef(name, relId))
            }
            event = parser.next()
        }
        return list
    }

    private fun parseWorkbookRels(bytes: ByteArray): Map<String, String> {
        val map = HashMap<String, String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("Relationship", ignoreCase = true)) {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")
                if (id != null && target != null) {
                    map[id] = target
                }
            }
            event = parser.next()
        }
        return map
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val list = ArrayList<String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var event = parser.eventType
        var inSi = false
        val sb = StringBuilder()
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "si" -> {
                            inSi = true
                            sb.setLength(0)
                        }
                        "t" -> if (inSi) {
                            sb.append(parser.nextText())
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "si" && inSi) {
                        list.add(sb.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return list
    }

    private data class ParsedStyles(
        val xfs: List<StyleDef>,
        val fonts: List<FontDef>,
        val fills: List<String?>,
        val customDateIds: Set<Int>
    )

    private fun parseStyles(bytes: ByteArray): ParsedStyles {
        val fonts = ArrayList<FontDef>()
        val fills = ArrayList<String?>()
        val xfs = ArrayList<StyleDef>()
        val customDateIds = HashSet<Int>()

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")

        var inFonts = false
        var inFills = false
        var inCellXfs = false

        var curBold = false
        var curFontName: String? = null
        var curFontSize = 13
        var curFontColor: String? = null
        var inFont = false

        var curFillColor: String? = null
        var inFill = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "numFmt" -> {
                            val id = parser.getAttributeValue(null, "numFmtId")?.toIntOrNull()
                            val code = parser.getAttributeValue(null, "formatCode")?.lowercase() ?: ""
                            if (id != null && (code.contains("yy") || code.contains("mm") || code.contains("dd"))) {
                                customDateIds.add(id)
                            }
                        }
                        "fonts" -> inFonts = true
                        "font" -> if (inFonts) {
                            inFont = true
                            curBold = false
                            curFontName = null
                            curFontSize = 13
                            curFontColor = null
                        }
                        "b" -> if (inFont) curBold = parser.getAttributeValue(null, "val") != "0"
                        "sz" -> if (inFont) {
                            curFontSize = parser.getAttributeValue(null, "val")?.toDoubleOrNull()?.toInt()?.coerceIn(10, 24) ?: 13
                        }
                        "name" -> if (inFont) curFontName = parser.getAttributeValue(null, "val")
                        "color" -> if (inFont) {
                            curFontColor = normalizeRgbHex(parser.getAttributeValue(null, "rgb"))
                        }
                        "fills" -> inFills = true
                        "fill" -> if (inFills) {
                            inFill = true
                            curFillColor = null
                        }
                        "fgColor" -> if (inFill) {
                            curFillColor = normalizeRgbHex(parser.getAttributeValue(null, "rgb"))
                        }
                        "cellXfs" -> inCellXfs = true
                        "xf" -> if (inCellXfs) {
                            val numFmtId = parser.getAttributeValue(null, "numFmtId")?.toIntOrNull() ?: 0
                            val fontId = parser.getAttributeValue(null, "fontId")?.toIntOrNull() ?: 0
                            val fillId = parser.getAttributeValue(null, "fillId")?.toIntOrNull() ?: 0
                            xfs.add(StyleDef(numFmtId, fontId, fillId))
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "fonts" -> inFonts = false
                        "font" -> if (inFont) {
                            fonts.add(FontDef(curBold, curFontName, curFontSize, curFontColor))
                            inFont = false
                        }
                        "fills" -> inFills = false
                        "fill" -> if (inFill) {
                            fills.add(curFillColor)
                            inFill = false
                        }
                        "cellXfs" -> inCellXfs = false
                    }
                }
            }
            event = parser.next()
        }
        return ParsedStyles(xfs, fonts, fills, customDateIds)
    }

    private fun normalizeRgbHex(rgb: String?): String? {
        if (rgb.isNullOrBlank()) return null
        val clean = rgb.trim().uppercase()
        return when (clean.length) {
            8 -> clean
            6 -> "FF$clean"
            else -> null
        }
    }

    private fun countRowsQuick(bytes: ByteArray): Int {
        var count = 0
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "row") {
                count++
            }
            event = parser.next()
        }
        return count
    }

    private fun parseWorksheet(
        name: String,
        bytes: ByteArray,
        sharedStrings: List<String>,
        styles: List<StyleDef>,
        fonts: List<FontDef>,
        fills: List<String?>,
        dateFmtIds: Set<Int>
    ): SheetData {
        val rowsMap = LinkedHashMap<Int, MutableMap<Int, CellData>>()
        var maxRow = -1
        var maxCol = -1
        var frozenHeaderRows = 0
        var isProtected = false
        var excelProtectionHash: String? = null

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")

        var currentRowIdx = -1
        var currentColIdx = -1
        var currentCellType: String? = null
        var currentStyleIdx = 0
        var currentFormula: String? = null
        var currentValue: String? = null
        var inCell = false
        var inInlineStr = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "pane" -> {
                            val state = parser.getAttributeValue(null, "state")
                            val ySplit = parser.getAttributeValue(null, "ySplit")?.toDoubleOrNull()?.toInt() ?: 0
                            if (state == "frozen" && ySplit > 0) {
                                frozenHeaderRows = ySplit
                            }
                        }
                        "sheetProtection" -> {
                            val sheetFlag = parser.getAttributeValue(null, "sheet")
                            val pwd = parser.getAttributeValue(null, "password")
                            if (sheetFlag == "1" || !pwd.isNullOrBlank()) {
                                isProtected = true
                                excelProtectionHash = pwd
                            }
                        }
                        "row" -> {
                            val rAttr = parser.getAttributeValue(null, "r")?.toIntOrNull()
                            currentRowIdx = if (rAttr != null) rAttr - 1 else currentRowIdx + 1
                            currentColIdx = -1
                            if (currentRowIdx > maxRow) maxRow = currentRowIdx
                        }
                        "c" -> {
                            inCell = true
                            val ref = parser.getAttributeValue(null, "r")
                            val parsedAddr = ref?.let { CellAddress.parseA1(it) }
                            if (parsedAddr != null) {
                                currentRowIdx = parsedAddr.row
                                currentColIdx = parsedAddr.col
                            } else {
                                currentColIdx++
                            }
                            if (currentRowIdx > maxRow) maxRow = currentRowIdx
                            if (currentColIdx > maxCol) maxCol = currentColIdx
                            currentCellType = parser.getAttributeValue(null, "t")
                            currentStyleIdx = parser.getAttributeValue(null, "s")?.toIntOrNull() ?: 0
                            currentFormula = null
                            currentValue = null
                        }
                        "f" -> if (inCell) {
                            currentFormula = "=" + parser.nextText().trim()
                        }
                        "v" -> if (inCell) {
                            currentValue = parser.nextText()
                        }
                        "is" -> if (inCell) {
                            inInlineStr = true
                        }
                        "t" -> if (inCell && inInlineStr) {
                            currentValue = (currentValue ?: "") + parser.nextText()
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "is" -> inInlineStr = false
                        "c" -> if (inCell && currentRowIdx >= 0 && currentColIdx >= 0) {
                            val styleDef = styles.getOrNull(currentStyleIdx)
                            val fontDef = styleDef?.let { fonts.getOrNull(it.fontId) }
                            val fillHex = styleDef?.let { fills.getOrNull(it.fillId) }
                            val isDateFmt = styleDef != null && styleDef.numFmtId in dateFmtIds

                            val resolvedText = resolveCellValue(
                                type = currentCellType,
                                rawV = currentValue,
                                sharedStrings = sharedStrings,
                                isDateFmt = isDateFmt
                            )

                            val cellStyle = CellStyle(
                                bold = fontDef?.bold ?: false,
                                fontFamily = mapFontFamily(fontDef?.name),
                                fontSizeSp = fontDef?.sizeSp ?: 13,
                                textColorHex = fontDef?.colorHex,
                                fillColorHex = fillHex
                            )

                            val validationType = when {
                                isDateFmt && resolvedText.isNotBlank() -> CellValidationType.DATE
                                currentCellType == null && currentFormula == null && resolvedText.toDoubleOrNull() != null -> CellValidationType.NUMBER
                                else -> CellValidator.inferValidationType(resolvedText)
                            }

                            val cellData = CellData(
                                rawValue = if (currentFormula != null) currentFormula!! else resolvedText,
                                formula = currentFormula,
                                style = cellStyle,
                                validationType = validationType,
                                isModified = false
                            )
                            rowsMap.getOrPut(currentRowIdx) { HashMap() }[currentColIdx] = cellData
                            inCell = false
                        }
                    }
                }
            }
            event = parser.next()
        }

        val finalRowCount = maxOf(maxRow + 1, 1)
        val finalColCount = maxOf(maxCol + 1, 4)

        val denseRows = ArrayList<List<CellData>>(finalRowCount)
        for (r in 0 until finalRowCount) {
            val rowSparse = rowsMap[r]
            val rowList = ArrayList<CellData>(finalColCount)
            for (c in 0 until finalColCount) {
                rowList.add(rowSparse?.get(c) ?: CellData())
            }
            denseRows.add(rowList)
        }

        return SheetData(
            name = name,
            rows = denseRows,
            colCount = finalColCount,
            frozenHeaderRows = frozenHeaderRows,
            isProtected = isProtected,
            passwordHash = null,
            excelProtectionHash = excelProtectionHash
        )
    }

    private fun resolveCellValue(
        type: String?,
        rawV: String?,
        sharedStrings: List<String>,
        isDateFmt: Boolean
    ): String {
        if (rawV == null) return ""
        return when (type) {
            "s" -> {
                val idx = rawV.trim().toIntOrNull()
                if (idx != null) sharedStrings.getOrElse(idx) { "" } else ""
            }
            "b" -> if (rawV.trim() == "1") "TRUE" else "FALSE"
            "inlineStr", "str", "e" -> rawV
            else -> {
                val num = rawV.trim().toDoubleOrNull()
                if (num != null && isDateFmt && num > 1.0 && num < 2958466.0) {
                    excelSerialToDateString(num)
                } else if (num != null && rawV.endsWith(".0")) {
                    rawV.removeSuffix(".0")
                } else {
                    rawV
                }
            }
        }
    }

    private fun excelSerialToDateString(serial: Double): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US)
        cal.set(1899, Calendar.DECEMBER, 30, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_YEAR, serial.toInt())
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(cal.time)
    }

    private fun mapFontFamily(name: String?): CellFontFamily {
        val lower = name?.lowercase() ?: return CellFontFamily.SANS
        return when {
            lower.contains("mono") || lower.contains("consolas") || lower.contains("courier") -> CellFontFamily.MONO
            lower.contains("georgia") || lower.contains("times") || lower.contains("serif") -> CellFontFamily.SERIF
            else -> CellFontFamily.SANS
        }
    }
}
