package com.example.model

import kotlinx.serialization.Serializable

@Serializable
enum class CellValidationType {
    TEXT,
    NUMBER,
    DATE
}

@Serializable
enum class CellFontFamily {
    SANS,
    SERIF,
    MONO
}

@Serializable
data class CellStyle(
    val bold: Boolean = false,
    val fontFamily: CellFontFamily = CellFontFamily.SANS,
    val fontSizeSp: Int = 13,
    val textColorHex: String? = null,
    val fillColorHex: String? = null
)

@Serializable
data class CellData(
    val rawValue: String = "",
    val formula: String? = null,
    val style: CellStyle = CellStyle(),
    val validationType: CellValidationType = CellValidationType.TEXT,
    val isModified: Boolean = false
) {
    val isFormula: Boolean
        get() = !formula.isNullOrBlank() || rawValue.trim().startsWith("=")

    val effectiveFormula: String?
        get() = when {
            !formula.isNullOrBlank() -> formula
            rawValue.trim().startsWith("=") -> rawValue.trim()
            else -> null
        }
}

@Serializable
data class SheetData(
    val name: String,
    val rows: List<List<CellData>>,
    val colCount: Int = rows.maxOfOrNull { it.size } ?: 6,
    val frozenHeaderRows: Int = 0,
    val isProtected: Boolean = false,
    val passwordHash: String? = null,
    val excelProtectionHash: String? = null
) {
    val rowCount: Int get() = rows.size
}

@Serializable
data class WorkbookDocument(
    val id: String,
    val fileName: String,
    val sourceUri: String? = null,
    val sheets: List<SheetData>,
    val activeSheetIndex: Int = 0,
    val lastModified: Long = System.currentTimeMillis()
) {
    val activeSheet: SheetData
        get() = sheets.getOrElse(activeSheetIndex) { sheets.first() }
}

data class CellAddress(val row: Int, val col: Int) {
    fun toA1(): String = "${colIndexToLetters(col)}${row + 1}"

    companion object {
        fun colIndexToLetters(col: Int): String {
            var index = col
            val sb = StringBuilder()
            while (index >= 0) {
                sb.append(('A'.code + (index % 26)).toChar())
                index = (index / 26) - 1
            }
            return sb.reverse().toString()
        }

        fun lettersToColIndex(letters: String): Int {
            var result = 0
            for (ch in letters.uppercase()) {
                if (ch !in 'A'..'Z') return -1
                result = result * 26 + (ch.code - 'A'.code + 1)
            }
            return result - 1
        }

        fun parseA1(ref: String): CellAddress? {
            val cleaned = ref.trim().replace("$", "")
            val match = Regex("^([A-Za-z]+)([1-9][0-9]*)$").matchEntire(cleaned) ?: return null
            val col = lettersToColIndex(match.groupValues[1])
            val row = match.groupValues[2].toIntOrNull()?.minus(1) ?: return null
            if (col < 0 || row < 0) return null
            return CellAddress(row = row, col = col)
        }
    }
}

enum class SortOrder {
    NONE,
    ASCENDING,
    DESCENDING
}

data class ColumnFilter(
    val colIndex: Int,
    val query: String
)

data class ScannedXlsxFile(
    val uriString: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val sheetCount: Int = 0,
    val rowCountPreview: Int = 0,
    val isCorrupt: Boolean = false,
    val errorReason: String? = null,
    val locationLabel: String = "Device"
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class AppLanguage {
    ID,
    EN
}

enum class CorruptReason {
    NOT_ZIP,
    EMPTY_FILE,
    MISSING_WORKBOOK,
    MALFORMED_XML,
    IO_ERROR
}

class CorruptXlsxException(
    val reason: CorruptReason,
    override val message: String
) : Exception(message)
