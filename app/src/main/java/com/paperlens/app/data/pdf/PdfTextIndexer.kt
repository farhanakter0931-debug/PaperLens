package com.paperlens.app.data.pdf

import com.paperlens.app.data.model.IndexedPage
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.IndexedWord
import com.paperlens.app.data.model.NormalizedRect
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts text AND word-level normalized bounding boxes per page from a PDF
 * using PdfBox-Android so AI citations can be highlighted accurately on top of
 * android.graphics.pdf.PdfRenderer bitmaps.
 */
object PdfTextIndexer {

    suspend fun indexPdf(paperId: String, pdfFile: File): IndexedPaper = withContext(Dispatchers.IO) {
        PDDocument.load(pdfFile).use { document ->
            val pages = ArrayList<IndexedPage>(document.numberOfPages)
            for (i in 0 until document.numberOfPages) {
                val pdPage = document.getPage(i)
                val collector = PageWordCollector(pdPage)
                collector.sortByPosition = false // preserves academic 2-column reading order
                collector.startPage = i + 1
                collector.endPage = i + 1
                val extractedText = try {
                    collector.getText(document) ?: ""
                } catch (_: IOException) {
                    ""
                }
                val cleanText = cleanLigaturesAndSpacing(extractedText)
                val words = collector.finalizeWords()
                pages.add(
                    IndexedPage(
                        pageIndex = i,
                        text = cleanText,
                        words = words
                    )
                )
            }
            IndexedPaper(paperId = paperId, pages = pages)
        }
    }

    /**
     * Heuristic title guess from page 1 text when PDF metadata title is missing.
     */
    fun guessTitle(indexedPaper: IndexedPaper, fallbackFileName: String): String {
        val firstPage = indexedPaper.pages.firstOrNull() ?: return cleanFileName(fallbackFileName)
        val lines = firstPage.text
            .lineSequence()
            .map { it.trim() }
            .filter { it.length in 10..180 }
            .filterNot { line ->
                val lower = line.lowercase()
                lower.startsWith("arxiv:") ||
                    lower.startsWith("http") ||
                    lower.startsWith("proceedings of") ||
                    lower.startsWith("published ") ||
                    lower.startsWith("copyright") ||
                    lower.startsWith("doi:") ||
                    lower.contains("@") ||
                    line.all { it.isDigit() || it.isWhitespace() || it == '.' || it == '-' }
            }
            .take(3)
            .toList()

        return if (lines.isNotEmpty()) {
            val candidate = lines.first()
            if (candidate.length > 110) candidate.take(107) + "..." else candidate
        } else {
            cleanFileName(fallbackFileName)
        }
    }

    private fun cleanFileName(name: String): String {
        return name
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Untitled Research Paper" }
    }

    fun normalizeLigatures(input: String): String {
        return input
            .replace("\uFB00", "ff")
            .replace("\uFB01", "fi")
            .replace("\uFB02", "fl")
            .replace("\uFB03", "ffi")
            .replace("\uFB04", "ffl")
            .replace("\uFB05", "st")
            .replace("\uFB06", "st")
            .replace('\u00A0', ' ')
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2013', '-')
            .replace('\u2014', '-')
            .replace('\u2212', '-')
    }

    private fun cleanLigaturesAndSpacing(raw: String): String {
        return normalizeLigatures(raw)
            // Join line-break hyphenations like "archi-\ntecture" -> "architecture"
            .replace(Regex("([A-Za-z])-\\s*\\r?\\n\\s*([a-z])"), "$1$2")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private class PageWordCollector(pdPage: PDPage) : PDFTextStripper() {

        private val pageWidth: Float
        private val pageHeight: Float
        private val words = ArrayList<IndexedWord>()

        private val currentChars = StringBuilder()
        private var minLeft = Float.MAX_VALUE
        private var minTop = Float.MAX_VALUE
        private var maxRight = -Float.MAX_VALUE
        private var maxBottom = -Float.MAX_VALUE
        private var lastRight = Float.NaN
        private var lastBaselineY = Float.NaN
        private var lastHeight = 0f

        init {
            val box = pdPage.cropBox ?: pdPage.mediaBox
            val rotation = ((pdPage.rotation % 360) + 360) % 360
            pageWidth = (if (rotation == 90 || rotation == 270) box.height else box.width)
                .coerceAtLeast(1f)
            pageHeight = (if (rotation == 90 || rotation == 270) box.width else box.height)
                .coerceAtLeast(1f)
        }

        @Throws(IOException::class)
        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            if (textPositions.isNullOrEmpty()) return
            for (pos in textPositions) {
                val glyph = pos.unicode ?: continue
                if (glyph.isEmpty()) continue
                val expanded = normalizeLigatures(glyph)
                val x = pos.xDirAdj
                val yBaseline = pos.yDirAdj
                val w = pos.widthDirAdj.coerceAtLeast(0.5f)
                val h = pos.heightDir.coerceAtLeast(4f)
                val top = yBaseline - h * 1.05f
                val bottom = yBaseline + h * 0.25f
                val right = x + w

                if (expanded.all { it.isWhitespace() }) {
                    flushWord()
                    continue
                }

                // Start a new word if there is a significant gap or line jump
                if (currentChars.isNotEmpty() && !lastRight.isNaN()) {
                    val lineChanged = kotlin.math.abs(yBaseline - lastBaselineY) > max(h, lastHeight) * 0.55f
                    val gap = x - lastRight
                    val wordBreakGap = gap > max(h, lastHeight) * 0.28f || gap < -max(h, lastHeight) * 0.6f
                    if (lineChanged || wordBreakGap) {
                        flushWord()
                    }
                }

                currentChars.append(expanded)
                minLeft = min(minLeft, x)
                minTop = min(minTop, top)
                maxRight = max(maxRight, right)
                maxBottom = max(maxBottom, bottom)
                lastRight = right
                lastBaselineY = yBaseline
                lastHeight = h
            }
            // Flush between PDFTextStripper string chunks when line ends
            flushWord()
        }

        private fun flushWord() {
            if (currentChars.isEmpty()) return
            val raw = currentChars.toString().trim()
            currentChars.setLength(0)
            if (raw.isEmpty() || minLeft >= maxRight || minTop >= maxBottom) {
                resetBounds()
                return
            }
            val normalized = HighlightMatcher.normalizeToken(raw)
            if (normalized.isNotEmpty()) {
                val rect = NormalizedRect(
                    left = (minLeft / pageWidth).coerceIn(0f, 1f),
                    top = (minTop / pageHeight).coerceIn(0f, 1f),
                    right = (maxRight / pageWidth).coerceIn(0f, 1f),
                    bottom = (maxBottom / pageHeight).coerceIn(0f, 1f)
                )
                if (rect.width > 0.001f && rect.height > 0.001f) {
                    words.add(IndexedWord(raw = raw, normalized = normalized, rect = rect))
                }
            }
            resetBounds()
        }

        private fun resetBounds() {
            minLeft = Float.MAX_VALUE
            minTop = Float.MAX_VALUE
            maxRight = -Float.MAX_VALUE
            maxBottom = -Float.MAX_VALUE
            lastRight = Float.NaN
            lastBaselineY = Float.NaN
            lastHeight = 0f
        }

        fun finalizeWords(): List<IndexedWord> {
            flushWord()
            return words
        }
    }
}
