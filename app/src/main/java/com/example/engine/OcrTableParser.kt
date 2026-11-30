package com.example.engine

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.abs

object OcrTableParser {

    private data class OcrWordSegment(
        val text: String,
        val box: Rect
    )

    /**
     * Converts ML Kit Text recognition result into a clean 2D table of strings
     * by clustering horizontal row bands (Y-axis) and vertical column centers (X-axis).
     */
    fun parseToTable(visionText: Text): List<List<String>> {
        val segments = mutableListOf<OcrWordSegment>()

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val lineText = line.text.trim()
                if (lineText.isEmpty()) continue

                // If line contains multiple space-separated columns (wide gaps between elements),
                // split at large horizontal gaps among elements so table columns stay separated.
                val elements = line.elements.filter { it.boundingBox != null && it.text.isNotBlank() }
                if (elements.size > 1) {
                    val avgCharWidth = (box.width().toFloat() / lineText.length.coerceAtLeast(1)).coerceAtLeast(6f)
                    val splitThreshold = avgCharWidth * 2.2f

                    var currentText = StringBuilder(elements[0].text)
                    var currentRect = Rect(elements[0].boundingBox!!)

                    for (i in 1 until elements.size) {
                        val el = elements[i]
                        val elBox = el.boundingBox!!
                        val gap = elBox.left - currentRect.right
                        if (gap > splitThreshold) {
                            segments.add(OcrWordSegment(currentText.toString().trim(), Rect(currentRect)))
                            currentText = StringBuilder(el.text)
                            currentRect = Rect(elBox)
                        } else {
                            currentText.append(" ").append(el.text)
                            currentRect.union(elBox)
                        }
                    }
                    if (currentText.isNotBlank()) {
                        segments.add(OcrWordSegment(currentText.toString().trim(), currentRect))
                    }
                } else {
                    segments.add(OcrWordSegment(lineText, box))
                }
            }
        }

        if (segments.isEmpty()) return emptyList()

        // Step 1: Cluster into rows by Y-center
        val sortedByY = segments.sortedBy { it.box.centerY() }
        val rowGroups = mutableListOf<MutableList<OcrWordSegment>>()

        for (seg in sortedByY) {
            val segHeight = seg.box.height().coerceAtLeast(12)
            val targetRow = rowGroups.lastOrNull()?.let { lastRow ->
                val avgY = lastRow.map { it.box.centerY() }.average()
                val avgH = lastRow.map { it.box.height().coerceAtLeast(12) }.average()
                val tolerance = maxOf(segHeight, avgH.toInt()) * 0.6
                if (abs(seg.box.centerY() - avgY) <= tolerance) lastRow else null
            }
            if (targetRow != null) {
                targetRow.add(seg)
            } else {
                rowGroups.add(mutableListOf(seg))
            }
        }

        // Step 2: Determine column anchor X positions across the document
        val allLefts = segments.sortedBy { it.box.left }
        val colAnchors = mutableListOf<Int>()
        val avgWidth = segments.map { it.box.width() }.average().toInt().coerceAtLeast(40)
        val colMergeTolerance = (avgWidth * 0.55).toInt().coerceIn(28, 120)

        for (seg in allLefts) {
            val anchorIndex = colAnchors.indexOfFirst { anchor ->
                abs(seg.box.left - anchor) <= colMergeTolerance
            }
            if (anchorIndex == -1) {
                colAnchors.add(seg.box.left)
            }
        }
        colAnchors.sort()

        if (colAnchors.isEmpty()) return emptyList()

        // Step 3: Map each row's segments into columns
        val rawTable = rowGroups.map { rowSegs ->
            val cols = MutableList(colAnchors.size) { "" }
            val sortedRow = rowSegs.sortedBy { it.box.left }
            for (seg in sortedRow) {
                var bestCol = 0
                var bestDist = Int.MAX_VALUE
                for (cIdx in colAnchors.indices) {
                    val dist = abs(seg.box.left - colAnchors[cIdx])
                    if (dist < bestDist) {
                        bestDist = dist
                        bestCol = cIdx
                    }
                }
                cols[bestCol] = if (cols[bestCol].isEmpty()) {
                    seg.text
                } else {
                    "${cols[bestCol]} ${seg.text}"
                }
            }
            cols
        }

        // Remove completely empty columns
        val nonEmptyColIndices = colAnchors.indices.filter { c ->
            rawTable.any { row -> row[c].isNotBlank() }
        }
        if (nonEmptyColIndices.isEmpty()) return emptyList()

        return rawTable.map { row ->
            nonEmptyColIndices.map { c -> row[c] }
        }
    }
}
