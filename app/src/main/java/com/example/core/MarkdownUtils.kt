package com.example.core

sealed interface MarkdownInlineSegment {
    val text: String

    data class Plain(override val text: String) : MarkdownInlineSegment
    data class Bold(override val text: String) : MarkdownInlineSegment
    data class InlineCode(override val text: String) : MarkdownInlineSegment
}

data class MarkdownLine(
    val headingLevel: Int, // 0 = body, 1..3 = heading
    val segments: List<MarkdownInlineSegment>,
)

object MarkdownUtils {
    private val HEADING_REGEX = Regex("^(#{1,3})\\s+(.+)$")

    fun parseLines(raw: String): List<MarkdownLine> {
        if (raw.isEmpty()) return emptyList()
        return raw.lines().map { line ->
            val trimmedStart = line.trimStart()
            val headingMatch = HEADING_REGEX.matchEntire(trimmedStart)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length.coerceIn(1, 3)
                val body = headingMatch.groupValues[2]
                MarkdownLine(headingLevel = level, segments = parseInlineSegments(body))
            } else {
                MarkdownLine(headingLevel = 0, segments = parseInlineSegments(line))
            }
        }
    }

    fun parseInlineSegments(line: String): List<MarkdownInlineSegment> {
        if (line.isEmpty()) return listOf(MarkdownInlineSegment.Plain(""))
        val result = mutableListOf<MarkdownInlineSegment>()
        val plainBuf = StringBuilder()
        var i = 0

        fun flushPlain() {
            if (plainBuf.isNotEmpty()) {
                result.add(MarkdownInlineSegment.Plain(plainBuf.toString()))
                plainBuf.clear()
            }
        }

        while (i < line.length) {
            if (line[i] == '`') {
                val end = line.indexOf('`', startIndex = i + 1)
                if (end > i + 1) {
                    flushPlain()
                    result.add(MarkdownInlineSegment.InlineCode(line.substring(i + 1, end)))
                    i = end + 1
                    continue
                }
            }
            if (i + 1 < line.length && line[i] == '*' && line[i + 1] == '*') {
                val end = line.indexOf("**", startIndex = i + 2)
                if (end > i + 2) {
                    flushPlain()
                    result.add(MarkdownInlineSegment.Bold(line.substring(i + 2, end)))
                    i = end + 2
                    continue
                }
            }
            plainBuf.append(line[i])
            i++
        }
        flushPlain()
        return if (result.isEmpty()) listOf(MarkdownInlineSegment.Plain(line)) else result
    }
}
