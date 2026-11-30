package com.example.engine

import com.example.model.CellAddress
import com.example.model.CellData
import com.example.model.SheetData
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max
import kotlin.math.min

data class FormulaResult(
    val displayValue: String,
    val numericValue: Double? = null,
    val isError: Boolean = false
)

object FormulaEngine {

    fun evaluateCell(
        sheet: SheetData,
        row: Int,
        col: Int,
        visited: MutableSet<Pair<Int, Int>> = mutableSetOf()
    ): FormulaResult {
        val cell = sheet.rows.getOrNull(row)?.getOrNull(col) ?: return FormulaResult("")
        val formula = cell.effectiveFormula ?: return FormulaResult(
            displayValue = cell.rawValue,
            numericValue = cell.rawValue.trim().replace(",", ".").toDoubleOrNull()
        )
        val coord = row to col
        if (coord in visited) {
            return FormulaResult("#REF!", isError = true)
        }
        visited.add(coord)
        val result = evaluateFormulaString(sheet, formula, visited)
        visited.remove(coord)
        return result
    }

    fun evaluateFormulaString(
        sheet: SheetData,
        formulaRaw: String,
        visited: MutableSet<Pair<Int, Int>> = mutableSetOf()
    ): FormulaResult {
        val expr = formulaRaw.trim().removePrefix("=").trim()
        if (expr.isEmpty()) return FormulaResult("")

        val funcMatch = Regex("^([A-Za-z]+)\\((.*)\\)$").matchEntire(expr)
        if (funcMatch != null) {
            val funcName = funcMatch.groupValues[1].uppercase()
            val argsRaw = funcMatch.groupValues[2]
            val values = collectNumericArguments(sheet, argsRaw, visited)
                ?: return FormulaResult("#REF!", isError = true)

            return when (funcName) {
                "SUM" -> {
                    val sum = values.sum()
                    FormulaResult(formatNumber(sum), sum)
                }
                "AVERAGE", "AVG" -> {
                    if (values.isEmpty()) {
                        FormulaResult("#DIV/0!", isError = true)
                    } else {
                        val avg = values.sum() / values.size
                        FormulaResult(formatNumber(avg), avg)
                    }
                }
                "COUNT" -> {
                    val cnt = values.size.toDouble()
                    FormulaResult(values.size.toString(), cnt)
                }
                else -> FormulaResult("#NAME?", isError = true)
            }
        }

        // Simple single cell reference like =A1
        val singleRef = CellAddress.parseA1(expr)
        if (singleRef != null) {
            return evaluateCell(sheet, singleRef.row, singleRef.col, visited)
        }

        // Basic arithmetic A1+B1 or 10+20
        val addMatch = Regex("^([A-Za-z0-9.]+)\\s*([+\\-*/])\\s*([A-Za-z0-9.]+)$").matchEntire(expr)
        if (addMatch != null) {
            val left = resolveOperand(sheet, addMatch.groupValues[1], visited)
            val op = addMatch.groupValues[2]
            val right = resolveOperand(sheet, addMatch.groupValues[3], visited)
            if (left == null || right == null) return FormulaResult("#VALUE!", isError = true)
            val res = when (op) {
                "+" -> left + right
                "-" -> left - right
                "*" -> left * right
                "/" -> if (right == 0.0) return FormulaResult("#DIV/0!", isError = true) else left / right
                else -> return FormulaResult("#ERR!", isError = true)
            }
            return FormulaResult(formatNumber(res), res)
        }

        return FormulaResult("#ERR!", isError = true)
    }

    private fun resolveOperand(
        sheet: SheetData,
        token: String,
        visited: MutableSet<Pair<Int, Int>>
    ): Double? {
        token.toDoubleOrNull()?.let { return it }
        val ref = CellAddress.parseA1(token) ?: return null
        val eval = evaluateCell(sheet, ref.row, ref.col, visited)
        return if (eval.isError) null else eval.numericValue
    }

    private fun collectNumericArguments(
        sheet: SheetData,
        argsRaw: String,
        visited: MutableSet<Pair<Int, Int>>
    ): List<Double>? {
        if (argsRaw.isBlank()) return emptyList()
        val numbers = ArrayList<Double>()
        val tokens = argsRaw.split(",")
        for (tokenRaw in tokens) {
            val token = tokenRaw.trim()
            if (token.isEmpty()) continue
            if (token.contains(":")) {
                val parts = token.split(":")
                if (parts.size != 2) return null
                val start = CellAddress.parseA1(parts[0]) ?: return null
                val end = CellAddress.parseA1(parts[1]) ?: return null
                val rMin = min(start.row, end.row)
                val rMax = min(max(start.row, end.row), sheet.rows.lastIndex)
                val cMin = min(start.col, end.col)
                val cMax = max(start.col, end.col)
                for (r in rMin..rMax) {
                    val rowCells = sheet.rows.getOrNull(r) ?: continue
                    val cappedCMax = min(cMax, rowCells.lastIndex)
                    for (c in cMin..cappedCMax) {
                        val cell = rowCells[c]
                        val coord = r to c
                        if (coord in visited) return null
                        if (cell.isFormula) {
                            val evaluated = evaluateCell(sheet, r, c, visited)
                            if (evaluated.isError) return null
                            evaluated.numericValue?.let { numbers.add(it) }
                        } else {
                            cell.rawValue.trim().replace(",", ".").toDoubleOrNull()?.let {
                                numbers.add(it)
                            }
                        }
                    }
                }
            } else {
                val directNum = token.replace(",", ".").toDoubleOrNull()
                if (directNum != null) {
                    numbers.add(directNum)
                } else {
                    val addr = CellAddress.parseA1(token) ?: return null
                    if ((addr.row to addr.col) in visited) return null
                    val evaluated = evaluateCell(sheet, addr.row, addr.col, visited)
                    if (evaluated.isError) return null
                    evaluated.numericValue?.let { numbers.add(it) }
                }
            }
        }
        return numbers
    }

    fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "#NUM!"
        val bd = BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros()
        return bd.toPlainString()
    }

    /**
     * Shifts A1 cell references in a formula when rows/columns are inserted or deleted.
     */
    fun shiftFormulaReferences(
        formula: String,
        rowDelta: Int,
        rowThreshold: Int,
        colDelta: Int,
        colThreshold: Int
    ): String {
        val regex = Regex("([A-Za-z]+)([1-9][0-9]*)")
        return regex.replace(formula) { match ->
            val colLetters = match.groupValues[1]
            val rowNum = match.groupValues[2].toIntOrNull() ?: return@replace match.value
            val colIdx = CellAddress.lettersToColIndex(colLetters)
            val rowIdx = rowNum - 1
            if (colIdx < 0 || rowIdx < 0) return@replace match.value

            val newRow = if (rowIdx >= rowThreshold) max(0, rowIdx + rowDelta) else rowIdx
            val newCol = if (colIdx >= colThreshold) max(0, colIdx + colDelta) else colIdx
            "${CellAddress.colIndexToLetters(newCol)}${newRow + 1}"
        }
    }

    fun displayTextForCell(sheet: SheetData, row: Int, col: Int, cell: CellData): String {
        return if (cell.isFormula) {
            evaluateCell(sheet, row, col).displayValue
        } else {
            cell.rawValue
        }
    }
}
