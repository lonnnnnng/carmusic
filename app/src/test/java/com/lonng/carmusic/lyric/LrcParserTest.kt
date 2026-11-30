package com.lonng.carmusic.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LrcParserTest {
    @Test
    fun parsesMetadataAndTimedLines() {
        val parsed = LrcParser.parse(
            """
            [ar:Artist]
            [ti:Title]
            [00:01.00]First line
            [00:02.50]Second line
            """.trimIndent(),
        )

        assertEquals("Artist", parsed.metadata["ar"])
        assertEquals("Title", parsed.metadata["ti"])
        assertEquals(2, parsed.lines.size)
        assertEquals(1_000L, parsed.lines[0].timeMs)
        assertEquals("First line", parsed.lines[0].text)
        assertEquals(2_500L, parsed.lines[1].timeMs)
        assertEquals("Second line", parsed.lines[1].text)
    }

    @Test
    fun expandsMultipleTimeTagsOnOneLine() {
        val parsed = LrcParser.parse("[00:01.00][00:02.50]Same line")

        assertEquals(2, parsed.lines.size)
        assertEquals(1_000L, parsed.lines[0].timeMs)
        assertEquals("Same line", parsed.lines[0].text)
        assertEquals(2_500L, parsed.lines[1].timeMs)
        assertEquals("Same line", parsed.lines[1].text)
    }

    @Test
    fun findsCurrentLineAtPlaybackPosition() {
        val parsed = LrcParser.parse(
            """
            [00:01.00]First
            [00:02.00]Second
            """.trimIndent(),
        )

        assertNull(LrcParser.currentLine(parsed, 999L))
        assertEquals("First", LrcParser.currentLine(parsed, 1_000L)?.text)
        assertEquals("First", LrcParser.currentLine(parsed, 1_999L)?.text)
        assertEquals("Second", LrcParser.currentLine(parsed, 2_000L)?.text)
    }

    @Test
    fun appliesGlobalOffsetEvenWhenOffsetAppearsAfterTimedLines() {
        val parsed = LrcParser.parse(
            """
            [00:01.00]Shifted
            [offset:500]
            """.trimIndent(),
        )

        assertEquals("500", parsed.metadata["offset"])
        assertEquals(1_500L, parsed.lines.single().timeMs)
    }
}
