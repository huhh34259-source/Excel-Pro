package com.example

import com.example.engine.CellValidator
import com.example.engine.FormulaEngine
import com.example.model.CellAddress
import com.example.model.CellData
import com.example.model.CellValidationType
import com.example.model.SheetData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadsheetEngineTest {

    @Test
    fun formulaEngine_evaluatesSumAverageCountAndArithmetic() {
        val sheet = SheetData(
            name = "Calc",
            rows = listOf(
                listOf(CellData("10"), CellData("20"), CellData("30")),
                listOf(CellData("=SUM(A1:C1)", formula = "=SUM(A1:C1)")),
                listOf(CellData("=AVERAGE(A1:C1)", formula = "=AVERAGE(A1:C1)")),
                listOf(CellData("=COUNT(A1:C1)", formula = "=COUNT(A1:C1)")),
                listOf(CellData("=A1*B1", formula = "=A1*B1"))
            ),
            colCount = 3
        )
        assertEquals("60", FormulaEngine.evaluateCell(sheet, 1, 0).displayValue)
        assertEquals("20", FormulaEngine.evaluateCell(sheet, 2, 0).displayValue)
        assertEquals("3", FormulaEngine.evaluateCell(sheet, 3, 0).displayValue)
        assertEquals("200", FormulaEngine.evaluateCell(sheet, 4, 0).displayValue)
    }

    @Test
    fun formulaEngine_handlesCircularReferenceAndShiftsReferences() {
        val sheet = SheetData(
            name = "Loop",
            rows = listOf(
                listOf(CellData("=B1", formula = "=B1"), CellData("=A1", formula = "=A1"))
            ),
            colCount = 2
        )
        assertEquals("#REF!", FormulaEngine.evaluateCell(sheet, 0, 0).displayValue)

        val shifted = FormulaEngine.shiftFormulaReferences(
            formula = "=SUM(B2:B10)",
            rowDelta = 1,
            rowThreshold = 1,
            colDelta = 0,
            colThreshold = Int.MAX_VALUE
        )
        assertEquals("=SUM(B3:B11)", shifted)
    }

    @Test
    fun cellValidator_checksNumberDateAndPasswordHashes() {
        assertTrue(CellValidator.validate("1250.5", CellValidationType.NUMBER))
        assertFalse(CellValidator.validate("abc", CellValidationType.NUMBER))
        assertTrue(CellValidator.validate("2026-11-30", CellValidationType.DATE))
        assertTrue(CellValidator.validate("30/11/2026", CellValidationType.DATE))
        assertFalse(CellValidator.validate("not-a-date", CellValidationType.DATE))
        assertTrue(CellValidator.validate("=SUM(A1:A5)", CellValidationType.NUMBER))

        val excelHash = CellValidator.computeExcelProtectionHash("sheet123")
        assertEquals(4, excelHash.length)
        assertEquals(excelHash, CellValidator.computeExcelProtectionHash("sheet123"))
    }

    @Test
    fun cellAddress_convertsA1RoundTrip() {
        assertEquals("A1", CellAddress(0, 0).toA1())
        assertEquals("Z10", CellAddress(9, 25).toA1())
        assertEquals("AA1", CellAddress(0, 26).toA1())
        assertEquals(CellAddress(9, 25), CellAddress.parseA1("Z10"))
        assertEquals(CellAddress(0, 26), CellAddress.parseA1("AA1"))
    }
}
