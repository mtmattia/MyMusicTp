package com.cappielloantonio.tempo.service.auto

import com.cappielloantonio.tempo.subsonic.models.Line
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerseSplitterTest {
    private fun line(startMs: Int, text: String) = Line().apply { start = startMs; value = text }

    @Test
    fun shortLineStaysWhole() {
        assertEquals(
                listOf(Verse(1_000, "Ciao a tutti"), Verse(4_000, "Secondo verso")),
                VerseSplitter.split(listOf(line(1_000, " Ciao  a tutti "), line(4_000, "Secondo verso"))).take(2)
        )
    }

    @Test
    fun eightSecondLineIsSplitInTime() {
        val text = "uno due tre quattro cinque sei sette otto"
        val verses = VerseSplitter.split(listOf(line(10_000, text), line(18_000, "fine"))).takeWhile { it.startMs < 18_000 }

        assertTrue(verses.size >= 2)
        assertEquals(10_000, verses.first().startMs)
        assertTrue(verses[1].startMs in 13_000..15_000)
        assertEquals(text, verses.joinToString(" ") { it.text })
    }

    @Test
    fun fastLineIsNotSplitTooMuch() {
        val verses = VerseSplitter.split(listOf(line(0, "parola ".repeat(20)), line(2_000, "fine")))
        assertEquals(2_000, verses[1].startMs)
    }

    @Test
    fun instrumentalShowsOnlyTheArtist() {
        val verses = VerseSplitter.split(listOf(line(0, "Prima del solo"), line(60_000, "Dopo"), line(63_000, "♪")))
        assertEquals("Prima del solo", VerseSplitter.verseAt(verses, 5_000))
        assertEquals("", VerseSplitter.verseAt(verses, 30_000))
        assertEquals("Dopo", VerseSplitter.verseAt(verses, 60_000))
        assertEquals("", VerseSplitter.verseAt(verses, 63_000))
    }

    @Test
    fun linesWithoutTextFromTheServerDoNotCrash() {
        val json = """[{"start":0,"value":"Prima"},{"start":3000},{"start":5000,"value":null},{"start":8000,"value":"Dopo"}]"""
        val verses = VerseSplitter.split(Gson().fromJson(json, Array<Line>::class.java).toList())
        assertEquals("Prima", VerseSplitter.verseAt(verses, 1_000))
        assertEquals("", VerseSplitter.verseAt(verses, 6_000))
        assertEquals("Dopo", VerseSplitter.verseAt(verses, 8_000))
    }

    @Test
    fun nothingBeforeTheFirstLine() {
        val verses = VerseSplitter.split(listOf(line(5_000, "Inizio")))
        assertEquals("", VerseSplitter.verseAt(verses, 4_999))
        assertEquals("Inizio", VerseSplitter.verseAt(verses, 5_000))
    }

    @Test
    fun textWithoutSpacesIsSplitToo() {
        val text = "あ".repeat(40)
        val verses = VerseSplitter.split(listOf(line(0, text), line(8_000, "fine"))).takeWhile { it.startMs < 8_000 }
        assertTrue(verses.size >= 2)
        assertEquals(text, verses.joinToString("") { it.text })
    }
}
