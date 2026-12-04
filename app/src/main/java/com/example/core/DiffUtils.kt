package com.example.core

import com.example.model.DiffLine
import com.example.model.DiffLineType
import kotlin.math.max

object DiffUtils {
    /**
     * Computes a compact line-level diff between [before] and [after] using LCS,
     * keeping context lines around changes for mobile readability.
     */
    fun computeUnifiedDiff(
        before: String,
        after: String,
        contextLines: Int = 2,
        maxLines: Int = 200,
    ): List<DiffLine> {
        val oldLines = if (before.isEmpty()) emptyList() else before.lines()
        val newLines = if (after.isEmpty()) emptyList() else after.lines()

        // Guard against huge files by falling back to bounded preview if > 600 lines
        if (oldLines.size > 600 || newLines.size > 600) {
            val preview = mutableListOf<DiffLine>()
            oldLines.take(30).forEachIndexed { idx, line ->
                preview.add(DiffLine(DiffLineType.REMOVED, idx + 1, line))
            }
            newLines.take(30).forEachIndexed { idx, line ->
                preview.add(DiffLine(DiffLineType.ADDED, idx + 1, line))
            }
            return preview
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }

        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    max(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val raw = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    raw.add(DiffLine(DiffLineType.CONTEXT, j + 1, oldLines[i]))
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    raw.add(DiffLine(DiffLineType.REMOVED, i + 1, oldLines[i]))
                    i++
                }
                else -> {
                    raw.add(DiffLine(DiffLineType.ADDED, j + 1, newLines[j]))
                    j++
                }
            }
        }
        while (i < m) {
            raw.add(DiffLine(DiffLineType.REMOVED, i + 1, oldLines[i]))
            i++
        }
        while (j < n) {
            raw.add(DiffLine(DiffLineType.ADDED, j + 1, newLines[j]))
            j++
        }

        // Filter to changed lines +/- contextLines
        val keep = BooleanArray(raw.size)
        raw.forEachIndexed { idx, line ->
            if (line.type != DiffLineType.CONTEXT) {
                val start = (idx - contextLines).coerceAtLeast(0)
                val end = (idx + contextLines).coerceAtMost(raw.lastIndex)
                for (k in start..end) keep[k] = true
            }
        }

        val filtered = raw.filterIndexed { idx, _ -> keep[idx] }
        return if (filtered.size > maxLines) filtered.take(maxLines) else filtered
    }

    /**
     * Performs a deterministic partial edit (exact substring replacement).
     * Returns null if [searchText] is not found uniquely or is empty.
     */
    fun applyPartialEdit(
        original: String,
        searchText: String,
        replaceText: String,
    ): Result<String> {
        if (searchText.isEmpty()) {
            return Result.failure(IllegalArgumentException("النص المطلوب استبداله فارغ."))
        }
        val firstIdx = original.indexOf(searchText)
        if (firstIdx == -1) {
            return Result.failure(IllegalArgumentException("تعذّر العثور على المقطع المطلوب تعديله داخل الملف."))
        }
        val secondIdx = original.indexOf(searchText, firstIdx + searchText.length)
        if (secondIdx != -1) {
            return Result.failure(IllegalArgumentException("المقطع المطلوب تكرر أكثر من مرة؛ يرجى تحديد سياق أدق."))
        }
        val updated = buildString {
            append(original, 0, firstIdx)
            append(replaceText)
            append(original, firstIdx + searchText.length, original.length)
        }
        return Result.success(updated)
    }
}
