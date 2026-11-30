package com.lonng.carmusic.lyric

import com.lonng.carmusic.model.LyricLine
import com.lonng.carmusic.model.ParsedLyric

object LrcParser {
    private val tagRegex = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val metadataRegex = Regex("""^\[([A-Za-z][A-Za-z0-9_-]*):(.*)]$""")

    fun parse(raw: String): ParsedLyric {
        val metadata = linkedMapOf<String, String>()
        val lines = mutableListOf<LyricLine>()
        val normalizedLines = raw.lineSequence()
            .map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotBlank() }
            .toList()
        var offsetMs = 0L

        normalizedLines.forEach { line ->
            if (tagRegex.containsMatchIn(line)) return@forEach
            val metadataMatch = metadataRegex.matchEntire(line) ?: return@forEach
            val key = metadataMatch.groupValues[1].lowercase()
            val value = metadataMatch.groupValues[2].trim()
            metadata[key] = value
            if (key == "offset") offsetMs = value.toLongOrNull() ?: 0L
        }

        normalizedLines.forEach { line ->
            val matches = tagRegex.findAll(line).toList()
            if (matches.isEmpty()) return@forEach

            val text = tagRegex.replace(line, "").trim()
            if (text.isBlank()) return@forEach
            matches.forEach { match ->
                lines += LyricLine(
                    timeMs = (match.toTimeMs() + offsetMs).coerceAtLeast(0L),
                    text = text,
                )
            }
        }

        return ParsedLyric(
            metadata = metadata,
            lines = lines.sortedWith(compareBy<LyricLine> { it.timeMs }.thenBy { it.text }),
        )
    }

    fun currentLine(
        parsedLyric: ParsedLyric,
        positionMs: Long,
    ): LyricLine? {
        return parsedLyric.lines.lastOrNull { it.timeMs <= positionMs }
    }

    private fun MatchResult.toTimeMs(): Long {
        val minutes = groupValues[1].toLong()
        val seconds = groupValues[2].toLong()
        val fraction = groupValues.getOrNull(3).orEmpty()
        val millis = when (fraction.length) {
            0 -> 0L
            1 -> fraction.toLong() * 100L
            2 -> fraction.toLong() * 10L
            else -> fraction.take(3).toLong()
        }
        return minutes * 60_000L + seconds * 1_000L + millis
    }
}
