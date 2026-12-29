package com.paperlens.app.data.pdf

import com.paperlens.app.data.model.IndexedPage
import com.paperlens.app.data.model.IndexedPaper
import com.paperlens.app.data.model.IndexedWord
import com.paperlens.app.data.model.NormalizedRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Matches verbatim (or near-verbatim) AI citation quotes back to exact PDF
 * normalized bounding boxes so we can draw clean highlighter strips over the
 * rendered PDF page.
 */
object HighlightMatcher {

    data class MatchResult(
        val pageIndex: Int, // 0-based resolved page
        val rects: List<NormalizedRect>,
        val score: Float
    )

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val ELLIPSIS_SPLIT_REGEX = Regex("\\.{3}|…")

    fun normalizeToken(input: String): String {
        val clean = PdfTextIndexer.normalizeLigatures(input).lowercase()
        return clean.replace(NON_ALNUM_REGEX, "")
    }

    fun tokenizeQuery(quote: String): List<String> {
        val clean = PdfTextIndexer.normalizeLigatures(quote)
            .replace(Regex("([A-Za-z])-\\s+([a-z])"), "$1$2")
            .lowercase()
        return clean
            .split(NON_ALNUM_REGEX)
            .filter { it.isNotEmpty() }
    }

    /**
     * Locates [quote] inside [paper], preferring [hintedPageOneBased] first and
     * falling back to all pages if the AI cited a slightly shifted page number.
     */
    fun findQuote(
        paper: IndexedPaper,
        quote: String,
        hintedPageOneBased: Int
    ): MatchResult? {
        if (paper.pages.isEmpty() || quote.isBlank()) return null

        val hintedIndex = (hintedPageOneBased - 1).coerceIn(0, paper.pages.lastIndex)
        val segments = quote
            .split(ELLIPSIS_SPLIT_REGEX)
            .map { tokenizeQuery(it) }
            .filter { it.size >= 2 }

        val queryTokens = if (segments.isNotEmpty()) segments else listOf(tokenizeQuery(quote))
            .filter { it.isNotEmpty() }

        if (queryTokens.isEmpty()) return null

        // 1. Check hinted page first
        val hintedPage = paper.pages[hintedIndex]
        val hintedMatch = matchSegmentsOnPage(hintedPage, queryTokens)
        if (hintedMatch != null && hintedMatch.score >= 0.62f) {
            return hintedMatch
        }

        // 2. Scan nearby pages, then all remaining pages
        var best: MatchResult? = hintedMatch
        val orderedIndices = paper.pages.indices
            .filter { it != hintedIndex }
            .sortedBy { abs(it - hintedIndex) }

        for (idx in orderedIndices) {
            val candidate = matchSegmentsOnPage(paper.pages[idx], queryTokens) ?: continue
            if (best == null || candidate.score > best.score + 0.05f) {
                best = candidate
                if (best.score >= 0.96f) break
            }
        }

        return best?.takeIf { it.score >= 0.45f }
    }

    private fun matchSegmentsOnPage(
        page: IndexedPage,
        segments: List<List<String>>
    ): MatchResult? {
        if (page.words.isEmpty()) return null
        val matchedWords = ArrayList<IndexedWord>()
        var weightedScoreSum = 0f
        var totalWeight = 0f

        for (segment in segments) {
            val weight = segment.size.toFloat()
            val segMatch = matchSingleSegmentOnPage(page.words, segment)
            if (segMatch != null) {
                matchedWords.addAll(segMatch.first)
                weightedScoreSum += segMatch.second * weight
            }
            totalWeight += weight
        }

        if (matchedWords.isEmpty() || totalWeight <= 0f) return null
        val mergedRects = mergeWordsIntoLineRects(matchedWords)
        if (mergedRects.isEmpty()) return null

        return MatchResult(
            pageIndex = page.pageIndex,
            rects = mergedRects,
            score = (weightedScoreSum / totalWeight).coerceIn(0f, 1f)
        )
    }

    private fun matchSingleSegmentOnPage(
        pageWords: List<IndexedWord>,
        query: List<String>
    ): Pair<List<IndexedWord>, Float>? {
        if (query.isEmpty() || pageWords.isEmpty()) return null

        // Build collapsed page tokens where trailing hyphenated words merge with next word
        val pageTokens = pageWords.map { it.normalized }

        // Strategy A: Exact contiguous match
        val exactStart = findExactSubsequence(pageTokens, query)
        if (exactStart >= 0) {
            val end = (exactStart + query.size).coerceAtMost(pageWords.size)
            return pageWords.subList(exactStart, end) to 1.0f
        }

        // Strategy B: Exact match joining single-line hyphen breaks in pageWords
        val hyphenJoined = findHyphenAwareExactMatch(pageWords, query)
        if (hyphenJoined != null) {
            return hyphenJoined to 0.96f
        }

        // Strategy C: Sliding window fuzzy token coverage match
        if (query.size < 2) return null

        val querySet = query.toSet()
        val windowMin = max(2, (query.size * 0.72f).toInt())
        val windowMax = min(pageWords.size, (query.size * 1.45f).toInt() + 2)
        val anchorTokens = query.filter { it.length >= 4 }.toSet().ifEmpty { querySet }

        // Collect candidate start indices where at least one anchor token appears
        val candidateIndices = ArrayList<Int>()
        for (i in pageTokens.indices) {
            if (pageTokens[i] in anchorTokens) {
                candidateIndices.add(i)
            }
        }
        if (candidateIndices.isEmpty()) return null

        var bestStart = -1
        var bestEnd = -1
        var bestScore = 0f

        for (anchorPos in candidateIndices) {
            val lookback = min(anchorPos, max(2, query.size / 3))
            val start = anchorPos - lookback
            val maxEnd = min(pageTokens.size, start + windowMax)
            if (maxEnd - start < windowMin) continue

            // Evaluate best window ending near query.size tokens from start
            val counts = HashMap<String, Int>()
            for (t in query) counts[t] = (counts[t] ?: 0) + 1

            var matchedWeight = 0f
            val totalQueryWeight = query.sumOf { tokenWeight(it).toDouble() }.toFloat().coerceAtLeast(1f)
            var firstHit = -1
            var lastHit = -1

            for (pos in start until maxEnd) {
                val tok = pageTokens[pos]
                val remaining = counts[tok] ?: 0
                if (remaining > 0) {
                    counts[tok] = remaining - 1
                    matchedWeight += tokenWeight(tok)
                    if (firstHit == -1) firstHit = pos
                    lastHit = pos
                } else {
                    // Partial match for hyphen-split tokens (e.g. "optim" + "ization")
                    if (tok.length >= 3 && querySet.any { it.startsWith(tok) || tok.startsWith(it) && it.length >= 4 }) {
                        matchedWeight += tokenWeight(tok) * 0.45f
                        if (firstHit == -1) firstHit = pos
                        lastHit = pos
                    }
                }
            }

            if (firstHit >= 0 && lastHit >= firstHit) {
                val recall = matchedWeight / totalQueryWeight
                val spanLen = (lastHit - firstHit + 1).toFloat()
                val precision = (query.size.toFloat() / max(spanLen, query.size.toFloat()))
                val f1 = if (recall + precision > 0f) 2f * recall * precision / (recall + precision) else 0f
                // Penalize excessively scattered matches
                val compactnessPenalty = if (spanLen > query.size * 1.9f) 0.72f else 1f
                val score = f1 * compactnessPenalty
                if (score > bestScore) {
                    bestScore = score
                    bestStart = firstHit
                    bestEnd = lastHit + 1
                }
            }
        }

        if (bestStart >= 0 && bestEnd > bestStart && bestScore >= 0.45f) {
            return pageWords.subList(bestStart, bestEnd.coerceAtMost(pageWords.size)) to bestScore
        }
        return null
    }

    private fun tokenWeight(token: String): Float {
        return when {
            token.length >= 6 -> 2.0f
            token.length >= 4 -> 1.4f
            token.any { it.isDigit() } -> 1.8f
            else -> 0.7f
        }
    }

    private fun findExactSubsequence(haystack: List<String>, needle: List<String>): Int {
        if (needle.size > haystack.size) return -1
        val lastPossible = haystack.size - needle.size
        outer@ for (i in 0..lastPossible) {
            if (haystack[i] != needle[0]) continue
            for (j in 1 until needle.size) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun findHyphenAwareExactMatch(
        pageWords: List<IndexedWord>,
        query: List<String>
    ): List<IndexedWord>? {
        val collapsedTokens = ArrayList<String>(pageWords.size)
        val wordRanges = ArrayList<IntRange>(pageWords.size)

        var i = 0
        while (i < pageWords.size) {
            val w = pageWords[i]
            val rawEndsWithHyphen = w.raw.endsWith("-") && i + 1 < pageWords.size
            if (rawEndsWithHyphen) {
                val joined = w.normalized + pageWords[i + 1].normalized
                collapsedTokens.add(joined)
                wordRanges.add(i..(i + 1))
                i += 2
            } else {
                collapsedTokens.add(w.normalized)
                wordRanges.add(i..i)
                i += 1
            }
        }

        val start = findExactSubsequence(collapsedTokens, query)
        if (start < 0) return null
        val firstWordIdx = wordRanges[start].first
        val lastWordIdx = wordRanges[(start + query.size - 1).coerceAtMost(wordRanges.lastIndex)].last
        return pageWords.subList(firstWordIdx, (lastWordIdx + 1).coerceAtMost(pageWords.size))
    }

    /**
     * Merges adjacent word bounding boxes lying on the same visual line into
     * smooth highlighter strips.
     */
    fun mergeWordsIntoLineRects(words: List<IndexedWord>): List<NormalizedRect> {
        if (words.isEmpty()) return emptyList()
        val sorted = words
            .map { it.rect }
            .distinct()
            .sortedWith(compareBy<NormalizedRect> { (it.centerY * 60f).toInt() }.thenBy { it.left })

        val merged = ArrayList<NormalizedRect>()
        var current = sorted.first()

        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val minHeight = min(current.height, next.height).coerceAtLeast(0.005f)
            val sameLine = abs(current.centerY - next.centerY) <= minHeight * 0.65f
            val closeHorizontally = next.left - current.right <= 0.048f && next.left >= current.left - 0.02f

            if (sameLine && closeHorizontally) {
                current = NormalizedRect(
                    left = min(current.left, next.left),
                    top = min(current.top, next.top),
                    right = max(current.right, next.right),
                    bottom = max(current.bottom, next.bottom)
                )
            } else {
                merged.add(padRect(current))
                current = next
            }
        }
        merged.add(padRect(current))
        return merged
    }

    private fun padRect(rect: NormalizedRect): NormalizedRect {
        val padX = 0.004f
        val padY = 0.0025f
        return NormalizedRect(
            left = (rect.left - padX).coerceIn(0f, 1f),
            top = (rect.top - padY).coerceIn(0f, 1f),
            right = (rect.right + padX).coerceIn(0f, 1f),
            bottom = (rect.bottom + padY).coerceIn(0f, 1f)
        )
    }
}
