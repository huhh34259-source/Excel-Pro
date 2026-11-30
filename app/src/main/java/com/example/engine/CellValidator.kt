package com.example.engine

import com.example.model.CellValidationType
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

object CellValidator {

    private val dateFormats = listOf(
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false },
        SimpleDateFormat("dd/MM/yyyy", Locale.US).apply { isLenient = false },
        SimpleDateFormat("dd-MM-yyyy", Locale.US).apply { isLenient = false },
        SimpleDateFormat("yyyy/MM/dd", Locale.US).apply { isLenient = false }
    )

    fun validate(value: String, type: CellValidationType): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("=")) return true // Formulas allowed in any typed cell
        return when (type) {
            CellValidationType.TEXT -> true
            CellValidationType.NUMBER -> {
                val normalized = trimmed.replace(",", ".")
                normalized.toDoubleOrNull() != null
            }
            CellValidationType.DATE -> {
                dateFormats.any { fmt ->
                    try {
                        fmt.parse(trimmed) != null
                    } catch (_: Exception) {
                        false
                    }
                }
            }
        }
    }

    fun inferValidationType(value: String): CellValidationType {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("=")) return CellValidationType.TEXT
        if (trimmed.toDoubleOrNull() != null) return CellValidationType.NUMBER
        if (dateFormats.any { fmt ->
                try {
                    fmt.parse(trimmed) != null
                } catch (_: Exception) {
                    false
                }
            }
        ) return CellValidationType.DATE
        return CellValidationType.TEXT
    }

    fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Standard OOXML legacy 16-bit XOR password verifier hash used in <sheetProtection password="..."/>.
     */
    fun computeExcelProtectionHash(password: String): String {
        var hash = 0
        val chars = password.toCharArray()
        for (i in chars.indices.reversed()) {
            val ch = chars[i].code
            hash = ((hash shr 14) and 0x01) or ((hash shl 1) and 0x7FFF)
            hash = hash xor ch
        }
        hash = ((hash shr 14) and 0x01) or ((hash shl 1) and 0x7FFF)
        hash = hash xor chars.size
        hash = hash xor 0xCE4B
        return "%04X".format(hash and 0xFFFF)
    }
}
