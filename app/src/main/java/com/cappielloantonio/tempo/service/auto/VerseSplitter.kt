package com.cappielloantonio.tempo.service.auto

import com.cappielloantonio.tempo.subsonic.models.Line

/** Testo da mostrare da [startMs] in poi; vuoto = solo il nome dell'artista. */
data class Verse(val startMs: Long, val text: String)

/** Trasforma le righe sincronizzate in versi abbastanza corti da stare accanto all'artista. */
object VerseSplitter {
    private const val MAX_CHARS = 32
    private const val MAX_MS = 4_000L
    private const val MIN_MS = 1_200L

    // Una riga seguita da uno strumentale "dura" fino alla riga dopo, ma non è cantata tutta:
    // la durata cantata si stima dalla lunghezza del testo.
    private const val SUNG_MS_PER_CHAR = 200L
    private const val MIN_SUNG_MS = 3_000L
    private const val LINGER_MS = 4_000L

    private val spaces = Regex("\\s+")
    private val word = Regex("\\S+")

    fun split(lines: List<Line?>): List<Verse> {
        val timed = lines.filterNotNull()
                .mapNotNull { line -> line.start?.let { Verse(it.toLong(), clean(line.value as String?)) } }
                .sortedBy { it.startMs }

        return timed.flatMapIndexed { i, line -> splitLine(line, timed.getOrNull(i + 1)?.startMs) }
    }

    fun verseAt(verses: List<Verse>, positionMs: Long): String =
            verses.lastOrNull { it.startMs <= positionMs }?.text.orEmpty()

    // Gson può lasciare null se il server manda una riga senza testo
    private fun clean(text: String?): String {
        val clean = text.orEmpty().replace(spaces, " ").trim()
        return if (clean.any { it.isLetterOrDigit() }) clean else ""
    }

    private fun splitLine(line: Verse, endMs: Long?): List<Verse> {
        val text = line.text
        if (text.isEmpty()) return listOf(line)

        val estimatedMs = maxOf(MIN_SUNG_MS, text.length * SUNG_MS_PER_CHAR)
        val sungMs = minOf(estimatedMs, endMs?.minus(line.startMs) ?: estimatedMs)

        val wanted = maxOf(ceilDiv(text.length.toLong(), MAX_CHARS.toLong()), ceilDiv(sungMs, MAX_MS))
        val parts = minOf(wanted, sungMs / MIN_MS).coerceAtLeast(1).toInt()

        val verses = tokens(text)
                .groupBy { (it.first + it.last) * parts / (2 * text.length) }
                .values
                .map { group ->
                    val from = group.first().first
                    Verse(line.startMs + sungMs * from / text.length, text.substring(from, group.last().last + 1))
                }

        val clearMs = line.startMs + sungMs + LINGER_MS
        return if (endMs == null || clearMs < endMs) verses + Verse(clearMs, "") else verses
    }

    // Senza spazi (es. giapponese) si può spezzare a ogni carattere.
    private fun tokens(text: String): List<IntRange> =
            if (' ' !in text && text.length > MAX_CHARS) text.indices.map { it..it }
            else word.findAll(text).map { it.range }.toList()

    private fun ceilDiv(a: Long, b: Long) = (a + b - 1) / b
}
