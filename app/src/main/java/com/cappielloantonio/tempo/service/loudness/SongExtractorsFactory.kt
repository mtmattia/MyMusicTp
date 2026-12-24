package com.cappielloantonio.tempo.service.loudness

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput

/**
 * Scrive l'id del brano nei metadati del formato audio: è l'unico dato che arriva fino
 * all'uscita audio, che così sa con precisione dove finisce un brano e inizia il successivo.
 * Intanto salva il volume del brano, se il file lo riporta nei tag ReplayGain.
 */
@UnstableApi
class SongExtractorsFactory(private val songId: String? = null) : ExtractorsFactory {
    private val extractors = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = wrap(extractors.createExtractors(), songId)

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            wrap(extractors.createExtractors(uri, responseHeaders), songId ?: songIdOf(uri))

    private fun wrap(extractors: Array<Extractor>, id: String?): Array<Extractor> =
            if (id == null) extractors else Array(extractors.size) { SongExtractor(extractors[it], id) }

    private class SongExtractor(private val extractor: Extractor, private val songId: String) : Extractor by extractor {
        override fun init(output: ExtractorOutput) = extractor.init(SongOutput(output, songId))

        // I metodi con corpo predefinito in Java non vengono delegati da "by".
        override fun getUnderlyingImplementation(): Extractor = extractor.underlyingImplementation

        override fun getSniffFailureDetails() = extractor.sniffFailureDetails
    }

    private class SongOutput(private val output: ExtractorOutput, private val songId: String) : ExtractorOutput by output {
        private val tracks = HashMap<Int, TrackOutput>()

        override fun track(id: Int, type: Int): TrackOutput {
            val track = output.track(id, type)
            return if (type == C.TRACK_TYPE_AUDIO) tracks.getOrPut(id) { SongTrack(track, songId) } else track
        }
    }

    private class SongTrack(track: TrackOutput, private val songId: String) : ForwardingTrackOutput(track) {
        override fun format(format: Format) {
            LoudnessTags.lufs(format.metadata)?.let { LoudnessStore.put(songId, it) }
            val entry = LoudnessTags.songIdEntry(songId)
            val metadata = format.metadata?.copyWithAppendedEntries(entry) ?: Metadata(entry)
            super.format(format.buildUpon().setMetadata(metadata).build())
        }
    }

    companion object {
        /** Id del brano negli indirizzi stream e download del server; null per le radio. */
        fun songIdOf(uri: Uri): String? = if (uri.isHierarchical) uri.getQueryParameter("id") else null
    }
}
