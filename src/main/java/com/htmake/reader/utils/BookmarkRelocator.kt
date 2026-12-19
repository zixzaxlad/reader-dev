package com.htmake.reader.utils

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.BookHelp
import io.legado.app.model.localBook.LocalBook
import org.jsoup.Jsoup
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Relocates bookmarks and reading progress when a book's chapters or text content
 * have been updated (chapters inserted/deleted/renumbered/merged/split, or text added/deleted
 * before or after the bookmarked passage).
 */
object BookmarkRelocator {

    private val punctuationAndSpaceRegex = Regex("[\\s\\p{P}\\p{S}\\u3000]+")
    private val chapterPrefixPatterns = listOf(
        Regex("^第\\s*[零〇一二三四五六七八九十百千万两0-9]+\\s*[章节回卷节集部话篇折幕]\\s*[:：\\-—.、\\s]*"),
        Regex("^[0-9]+\\s*[.、:：\\-—\\s]+"),
        Regex("^chapter\\s*[0-9]+\\s*[:：\\-—.\\s]*", RegexOption.IGNORE_CASE)
    )

    data class RelocationResult(
        val chapterIndex: Int,
        val chapterName: String,
        val matched: Boolean,
        val score: Double,
        val matchType: String // "content", "title", "clamped"
    )

    data class BookRelocationSummary(
        val totalBookmarks: Int,
        val remappedCount: Int,
        val unmatchedCount: Int,
        val updatedBookmarks: List<Bookmark>
    )

    fun normalizeText(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        return punctuationAndSpaceRegex.replace(text, "").lowercase()
    }

    fun stripChapterNumber(title: String?): String {
        if (title.isNullOrBlank()) return ""
        var s = title.trim()
        for (pattern in chapterPrefixPatterns) {
            val replaced = pattern.replaceFirst(s, "")
            if (replaced.length < s.length) {
                s = replaced.trim()
                break
            }
        }
        return normalizeText(s)
    }

    fun extractParagraphs(bookText: String?): List<String> {
        if (bookText.isNullOrBlank()) return emptyList()
        return bookText
            .replace("\\n", "\n")
            .split(Regex("[\r\n]+"))
            .map { normalizeText(it) }
            .filter { it.isNotEmpty() }
    }

    /**
     * Relocate all bookmarks belonging to a book against its new chapter list.
     */
    fun relocateBookmarks(
        bookmarks: List<Bookmark>,
        newChapters: List<BookChapter>,
        textProvider: (BookChapter) -> String?
    ): BookRelocationSummary {
        if (bookmarks.isEmpty() || newChapters.isEmpty()) {
            return BookRelocationSummary(bookmarks.size, 0, bookmarks.size, bookmarks)
        }
        val normalizedCache = HashMap<Int, String>()
        val getNormalizedChapter: (BookChapter) -> String = { chapter ->
            normalizedCache.getOrPut(chapter.index) {
                val body = textProvider(chapter) ?: ""
                normalizeText(chapter.title + "\n" + body)
            }
        }

        var remapped = 0
        var unmatched = 0
        val updated = bookmarks.map { bm ->
            val res = relocateSingle(
                oldIndex = bm.chapterIndex,
                oldTitle = bm.chapterName,
                anchorText = bm.bookText,
                newChapters = newChapters,
                getNormalizedChapter = getNormalizedChapter
            )
            if (res.matched) {
                remapped++
            } else {
                unmatched++
            }
            bm.copy(
                chapterIndex = res.chapterIndex,
                chapterName = res.chapterName
            )
        }

        return BookRelocationSummary(
            totalBookmarks = bookmarks.size,
            remappedCount = remapped,
            unmatchedCount = unmatched,
            updatedBookmarks = updated
        )
    }

    /**
     * Relocate a single position (bookmark or current reading chapter).
     */
    fun relocatePosition(
        oldIndex: Int,
        oldTitle: String?,
        anchorText: String?,
        newChapters: List<BookChapter>,
        textProvider: (BookChapter) -> String?
    ): RelocationResult {
        if (newChapters.isEmpty()) {
            return RelocationResult(0, oldTitle ?: "", false, 0.0, "clamped")
        }
        val normalizedCache = HashMap<Int, String>()
        val getNormalizedChapter: (BookChapter) -> String = { chapter ->
            normalizedCache.getOrPut(chapter.index) {
                val body = textProvider(chapter) ?: ""
                normalizeText(chapter.title + "\n" + body)
            }
        }
        return relocateSingle(oldIndex, oldTitle, anchorText, newChapters, getNormalizedChapter)
    }

    private fun relocateSingle(
        oldIndex: Int,
        oldTitle: String?,
        anchorText: String?,
        newChapters: List<BookChapter>,
        getNormalizedChapter: (BookChapter) -> String
    ): RelocationResult {
        val normParagraphs = extractParagraphs(anchorText)
        val normFull = normParagraphs.joinToString("")
        val normOldTitle = normalizeText(oldTitle)
        val oldSubtitle = stripChapterNumber(oldTitle)

        // Stage 1: Build priority candidates (exact title, matching subtitle, nearby window)
        val checkedIndices = HashSet<Int>()
        val priorityIndices = ArrayList<Int>()

        fun addCandidate(idx: Int) {
            if (idx in newChapters.indices && checkedIndices.add(idx)) {
                priorityIndices.add(idx)
            }
        }

        // Exact title matches sorted by distance to oldIndex
        if (normOldTitle.isNotEmpty()) {
            newChapters.indices
                .filter { normalizeText(newChapters[it].title) == normOldTitle }
                .sortedBy { abs(it - oldIndex) }
                .forEach { addCandidate(it) }
        }

        // Same stripped subtitle (handles chapter renumbering like 第10章 标题 -> 第12章 标题)
        if (oldSubtitle.length >= 2) {
            newChapters.indices
                .filter { stripChapterNumber(newChapters[it].title) == oldSubtitle }
                .sortedBy { abs(it - oldIndex) }
                .forEach { addCandidate(it) }
        }

        // Expanding window around oldIndex (±25)
        addCandidate(oldIndex)
        for (delta in 1..25) {
            addCandidate(oldIndex + delta)
            addCandidate(oldIndex - delta)
        }

        var bestChapterIdx = -1
        var bestContentScore = 0.0
        var bestCombinedScore = 0.0

        fun evaluateChapter(idx: Int) {
            val chapter = newChapters[idx]
            val normChapter = getNormalizedChapter(chapter)
            val contentScore = scoreChapterContent(normChapter, normParagraphs, normFull)
            if (contentScore > 0.0) {
                val tieBreaker = computeTieBreaker(idx, chapter.title, oldIndex, normOldTitle, oldSubtitle)
                val combined = contentScore + tieBreaker
                if (combined > bestCombinedScore) {
                    bestCombinedScore = combined
                    bestContentScore = contentScore
                    bestChapterIdx = idx
                }
            }
        }

        if (normParagraphs.isNotEmpty()) {
            // Check priority candidates first
            for (idx in priorityIndices) {
                evaluateChapter(idx)
            }

            // If we don't have a high-confidence match yet, scan all remaining chapters
            // (handles large shifts > 25 chapters AND renumbered/renamed/merged chapters)
            if (bestContentScore < 0.92) {
                for (idx in newChapters.indices) {
                    if (!checkedIndices.contains(idx)) {
                        evaluateChapter(idx)
                    }
                }
            }

            if (bestChapterIdx >= 0 && bestContentScore >= 0.45) {
                val matched = newChapters[bestChapterIdx]
                return RelocationResult(
                    chapterIndex = matched.index,
                    chapterName = matched.title,
                    matched = true,
                    score = bestContentScore,
                    matchType = "content"
                )
            }
        }

        // Stage 2: Title / subtitle fallback (e.g. CBZ comic, empty bookText, or passage completely deleted)
        val titleResult = matchByTitle(oldIndex, normOldTitle, oldSubtitle, newChapters)
        if (titleResult != null) {
            return titleResult
        }

        // Stage 3: Clamped fallback
        val clampedIdx = oldIndex.coerceIn(0, newChapters.size - 1)
        val fallbackChapter = newChapters[clampedIdx]
        return RelocationResult(
            chapterIndex = fallbackChapter.index,
            chapterName = fallbackChapter.title,
            matched = false,
            score = 0.0,
            matchType = "clamped"
        )
    }

    internal fun scoreChapterContent(
        normChapter: String,
        normParagraphs: List<String>,
        normFull: String
    ): Double {
        if (normChapter.isEmpty() || normParagraphs.isEmpty()) return 0.0

        // Fast exact match of entire normalized bookmark text
        if (normFull.length >= 6 && normChapter.contains(normFull)) {
            return 1.0
        }

        val scores = DoubleArray(normParagraphs.size)
        val positions = IntArray(normParagraphs.size) { -1 }

        for (j in normParagraphs.indices) {
            val pj = normParagraphs[j]
            val (s, pos) = matchParagraph(normChapter, pj)
            scores[j] = s
            positions[j] = pos
        }

        if (normParagraphs.size == 1) {
            return scores[0]
        }

        // Weighted average across all recorded paragraphs
        var totalWeight = 0.0
        var weightedSum = 0.0
        for (j in normParagraphs.indices) {
            val len = normParagraphs[j].length
            val baseWeight = min(40, max(4, len)).toDouble()
            val w = if (j == 0 && len >= 6) baseWeight * 1.5 else baseWeight
            totalWeight += w
            weightedSum += w * scores[j]
        }
        var score = if (totalWeight > 0.0) weightedSum / totalWeight else 0.0

        // Case A: First paragraph (the exact bookmarked paragraph) strongly matches,
        // even if paragraphs after it were inserted/deleted/edited.
        val p0 = normParagraphs[0]
        val restScores = (1 until normParagraphs.size).map { scores[it] }
        val restAvg = if (restScores.isNotEmpty()) restScores.average() else 0.0
        if (p0.length >= 10 && scores[0] >= 0.80) {
            val anchorFloor = 0.78 * scores[0] + 0.22 * restAvg
            score = max(score, anchorFloor)
        }

        // Case B: First paragraph was deleted or was an old renumbered chapter title,
        // while subsequent paragraphs in bookText strongly match!
        val restTotalLen = (1 until normParagraphs.size).sumOf { normParagraphs[it].length }
        if (restTotalLen >= 12) {
            var restW = 0.0
            var restSum = 0.0
            for (j in 1 until normParagraphs.size) {
                val w = min(40, max(4, normParagraphs[j].length)).toDouble()
                restW += w
                restSum += w * scores[j]
            }
            val restWeightedAvg = if (restW > 0.0) restSum / restW else 0.0
            if (restWeightedAvg >= 0.80) {
                val tailFloor = 0.75 * restWeightedAvg + 0.25 * scores[0]
                score = max(score, tailFloor)
            }
        }

        // Case C: At least one long, distinctive paragraph (>= 15 chars) survived nearly verbatim
        // even though surrounding paragraphs in the snippet were rewritten/deleted
        var bestLongParaScore = 0.0
        for (j in normParagraphs.indices) {
            if (normParagraphs[j].length >= 15 && scores[j] >= 0.90) {
                if (scores[j] > bestLongParaScore) {
                    bestLongParaScore = scores[j]
                }
            }
        }
        if (bestLongParaScore >= 0.90) {
            val singleLongFloor = 0.55 * bestLongParaScore + 0.45 * score
            score = max(score, singleLongFloor)
        }

        // Proximity & order bonus when multiple paragraphs appear near each other in order
        val matchedPositions = positions.filter { it >= 0 }
        if (matchedPositions.size >= 2) {
            var orderedNearPairs = 0
            var totalPairs = 0
            for (a in 0 until matchedPositions.size - 1) {
                totalPairs++
                val diff = matchedPositions[a + 1] - matchedPositions[a]
                if (diff in 0..800) {
                    orderedNearPairs++
                }
            }
            if (totalPairs > 0 && orderedNearPairs > 0) {
                score = min(1.0, score + 0.08 * (orderedNearPairs.toDouble() / totalPairs))
            }
        }

        return score.coerceIn(0.0, 1.0)
    }

    internal fun matchParagraph(normChapter: String, normPara: String): Pair<Double, Int> {
        if (normPara.isEmpty() || normChapter.isEmpty()) return Pair(0.0, -1)

        // Exact substring match
        val exactIdx = normChapter.indexOf(normPara)
        if (exactIdx >= 0) {
            return Pair(1.0, exactIdx)
        }

        // Partial/fuzzy match for edited or truncated paragraphs (length >= 8)
        if (normPara.length < 8) {
            return Pair(0.0, -1)
        }

        val chunkLen = min(10, max(4, normPara.length / 4))
        val step = max(2, chunkLen / 2)
        val chunks = ArrayList<String>()
        var offset = 0
        while (offset + chunkLen <= normPara.length && chunks.size < 18) {
            chunks.add(normPara.substring(offset, offset + chunkLen))
            offset += step
        }
        if (chunks.isEmpty()) return Pair(0.0, -1)

        // Collect hit positions in normChapter
        val hitPositions = ArrayList<Int>()
        for (chunk in chunks) {
            val pos = normChapter.indexOf(chunk)
            if (pos >= 0) {
                hitPositions.add(pos)
            }
        }

        val hitRatio = hitPositions.size.toDouble() / chunks.size
        if (hitRatio < 0.30) {
            return Pair(0.0, -1)
        }

        // Find densest cluster of hits within window size = normPara.length * 2
        hitPositions.sort()
        val windowSpan = max(normPara.length * 2, 80)
        var bestClusterStart = hitPositions[0]
        var bestClusterCount = 0
        var right = 0
        for (left in hitPositions.indices) {
            while (right < hitPositions.size && hitPositions[right] - hitPositions[left] <= windowSpan) {
                right++
            }
            val count = right - left
            if (count > bestClusterCount) {
                bestClusterCount = count
                bestClusterStart = hitPositions[left]
            }
        }

        val clusterRatio = bestClusterCount.toDouble() / chunks.size
        if (clusterRatio < 0.30) {
            return Pair(0.0, -1)
        }

        val extractStart = max(0, bestClusterStart - normPara.length / 2)
        val extractEnd = min(normChapter.length, bestClusterStart + normPara.length + normPara.length / 2)
        val windowText = normChapter.substring(extractStart, extractEnd)

        val dice = bigramDiceCoefficient(normPara, windowText)
        val combined = min(0.95, 0.55 * clusterRatio + 0.45 * dice)
        return Pair(combined, bestClusterStart)
    }

    private fun bigramDiceCoefficient(query: String, window: String): Double {
        if (query.length < 2 || window.length < 2) return 0.0
        val queryBigrams = HashMap<String, Int>()
        for (i in 0 until query.length - 1) {
            val bg = query.substring(i, i + 2)
            queryBigrams[bg] = (queryBigrams[bg] ?: 0) + 1
        }
        val windowBigrams = HashMap<String, Int>()
        for (i in 0 until window.length - 1) {
            val bg = window.substring(i, i + 2)
            windowBigrams[bg] = (windowBigrams[bg] ?: 0) + 1
        }
        var overlap = 0
        for ((bg, qCount) in queryBigrams) {
            val wCount = windowBigrams[bg] ?: 0
            if (wCount > 0) {
                overlap += min(qCount, wCount)
            }
        }
        val queryTotal = query.length - 1
        // Recall-oriented containment: window is larger than query, so measure how much of query is covered
        return if (queryTotal > 0) overlap.toDouble() / queryTotal else 0.0
    }

    private fun computeTieBreaker(
        newIndex: Int,
        newTitle: String,
        oldIndex: Int,
        normOldTitle: String,
        oldSubtitle: String
    ): Double {
        var bonus = 0.0
        val normNewTitle = normalizeText(newTitle)
        if (normOldTitle.isNotEmpty() && normNewTitle == normOldTitle) {
            bonus += 0.03
        } else if (oldSubtitle.length >= 2 && stripChapterNumber(newTitle) == oldSubtitle) {
            bonus += 0.025
        } else if (normOldTitle.isNotEmpty() && normNewTitle.isNotEmpty()) {
            bonus += 0.015 * editSimilarity(normOldTitle, normNewTitle)
        }
        bonus += 0.015 / (1.0 + abs(newIndex - oldIndex) / 10.0)
        return bonus
    }

    private fun matchByTitle(
        oldIndex: Int,
        normOldTitle: String,
        oldSubtitle: String,
        newChapters: List<BookChapter>
    ): RelocationResult? {
        if (normOldTitle.isEmpty()) return null

        // 1. Exact normalized title match (closest to oldIndex)
        val exactMatch = newChapters
            .filter { normalizeText(it.title) == normOldTitle }
            .minByOrNull { abs(it.index - oldIndex) }
        if (exactMatch != null) {
            return RelocationResult(exactMatch.index, exactMatch.title, true, 1.0, "title")
        }

        // 2. Same stripped subtitle (length >= 2)
        if (oldSubtitle.length >= 2) {
            val subtitleMatch = newChapters
                .filter { stripChapterNumber(it.title) == oldSubtitle }
                .minByOrNull { abs(it.index - oldIndex) }
            if (subtitleMatch != null) {
                return RelocationResult(subtitleMatch.index, subtitleMatch.title, true, 0.9, "title")
            }
        }

        // 3. Fuzzy title similarity >= 0.70
        var bestChapter: BookChapter? = null
        var bestScore = 0.0
        for (ch in newChapters) {
            val sim = max(
                editSimilarity(normOldTitle, normalizeText(ch.title)),
                if (oldSubtitle.length >= 2) editSimilarity(oldSubtitle, stripChapterNumber(ch.title)) else 0.0
            )
            val combined = sim + 0.02 / (1.0 + abs(ch.index - oldIndex) / 10.0)
            if (sim >= 0.70 && combined > bestScore) {
                bestScore = combined
                bestChapter = ch
            }
        }
        if (bestChapter != null) {
            return RelocationResult(bestChapter.index, bestChapter.title, true, bestScore.coerceAtMost(1.0), "title")
        }
        return null
    }

    internal fun editSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val maxLen = max(a.length, b.length)
        if (maxLen > 120) {
            return bigramDiceCoefficient(a, b)
        }
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return 1.0 - prev[b.length].toDouble() / maxLen
    }

    /**
     * Builds a fast chapter text reader for a Book (supports TXT via memory/RandomAccessFile,
     * EPUB via extracted HTML / EpubFile, UMD via LocalBook, and cached web books).
     */
    fun createTextProvider(book: Book, workRoot: String): (BookChapter) -> String? {
        if (!book.isLocalBook()) {
            return { chapter ->
                try {
                    BookHelp.getContent(book, chapter)
                } catch (e: Exception) {
                    null
                }
            }
        }

        if (book.isCbz()) {
            return { null }
        }

        if (book.isLocalTxt()) {
            val localFile = book.getLocalFile()
            if (!localFile.exists()) return { null }
            val charset = book.fileCharset()
            // Read up to 40MB into memory once for ultra-fast multi-chapter scan
            val bytes: ByteArray? = if (localFile.length() <= 40L * 1024L * 1024L) {
                try {
                    localFile.readBytes()
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            return { chapter ->
                try {
                    val start = chapter.start ?: 0L
                    val end = chapter.end ?: 0L
                    val count = (end - start).toInt()
                    if (count <= 0) {
                        ""
                    } else if (bytes != null) {
                        val safeStart = start.toInt().coerceIn(0, bytes.size)
                        val safeLen = min(count, bytes.size - safeStart)
                        if (safeLen > 0) String(bytes, safeStart, safeLen, charset) else ""
                    } else {
                        RandomAccessFile(localFile, "r").use { raf ->
                            raf.seek(start)
                            val buf = ByteArray(count)
                            val read = raf.read(buf)
                            if (read > 0) String(buf, 0, read, charset) else ""
                        }
                    }
                } catch (e: Exception) {
                    null
                }
            }
        }

        if (book.isEpub()) {
            val epubRootDir = try {
                book.getEpubRootDir()
            } catch (e: Exception) {
                ""
            }
            val extractBase = File(workRoot, book.bookUrl + File.separator + "index")
            return { chapter ->
                try {
                    val href = chapter.url.substringBefore("#")
                    val chapterFile = if (epubRootDir.isEmpty()) {
                        File(extractBase, href)
                    } else {
                        File(File(extractBase, epubRootDir), href)
                    }
                    if (chapterFile.exists() && chapterFile.isFile) {
                        Jsoup.parse(chapterFile, "UTF-8").body()?.text() ?: ""
                    } else {
                        LocalBook.getContent(book, chapter)?.let { Jsoup.parse(it).text() }
                    }
                } catch (e: Exception) {
                    try {
                        LocalBook.getContent(book, chapter)
                    } catch (e2: Exception) {
                        null
                    }
                }
            }
        }

        return { chapter ->
            try {
                LocalBook.getContent(book, chapter)
            } catch (e: Exception) {
                null
            }
        }
    }
}
