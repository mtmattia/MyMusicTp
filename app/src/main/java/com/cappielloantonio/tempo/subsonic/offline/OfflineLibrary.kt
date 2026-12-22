package com.cappielloantonio.tempo.subsonic.offline

import com.cappielloantonio.tempo.model.Download
import com.cappielloantonio.tempo.subsonic.models.AlbumID3
import com.cappielloantonio.tempo.subsonic.models.AlbumList2
import com.cappielloantonio.tempo.subsonic.models.AlbumWithSongsID3
import com.cappielloantonio.tempo.subsonic.models.ArtistID3
import com.cappielloantonio.tempo.subsonic.models.ArtistWithAlbumsID3
import com.cappielloantonio.tempo.subsonic.models.ArtistsID3
import com.cappielloantonio.tempo.subsonic.models.Child
import com.cappielloantonio.tempo.subsonic.models.Genre
import com.cappielloantonio.tempo.subsonic.models.Genres
import com.cappielloantonio.tempo.subsonic.models.IndexID3
import com.cappielloantonio.tempo.subsonic.models.Playlist
import com.cappielloantonio.tempo.subsonic.models.PlaylistWithSongs
import com.cappielloantonio.tempo.subsonic.models.Playlists
import com.cappielloantonio.tempo.subsonic.models.SearchResult3
import com.cappielloantonio.tempo.subsonic.models.SimilarSongs
import com.cappielloantonio.tempo.subsonic.models.SimilarSongs2
import com.cappielloantonio.tempo.subsonic.models.Songs
import com.cappielloantonio.tempo.subsonic.models.Starred2
import com.cappielloantonio.tempo.subsonic.models.SubsonicResponse
import com.cappielloantonio.tempo.subsonic.models.TopSongs
import java.text.Normalizer
import java.util.Date
import java.util.Locale

/**
 * Risponde alle richieste Subsonic di sola lettura usando soltanto i brani scaricati.
 * Album, artisti, generi e playlist sono ricavati dai brani, quindi tutto cio' che
 * compare si puo' anche riprodurre.
 */
class OfflineLibrary(private val downloads: List<Download>) {
    /** Le ultime risposte vere del server, se sono ancora nella cache HTTP. */
    interface Cache {
        /** Copia della richiesta in corso. */
        fun current(): SubsonicResponse?
        fun playlist(id: String): SubsonicResponse?
    }

    private val songs: List<Child> = downloads.map(::toChild)
    private val songIds: Set<String> by lazy { songs.mapTo(HashSet()) { it.id } }

    private val albums: List<AlbumWithSongsID3> by lazy {
        songs.filter { !it.albumId.isNullOrEmpty() }.groupBy { it.albumId }.map { (id, tracks) -> toAlbum(id, tracks) }
    }

    private val artists: List<ArtistID3> by lazy {
        songs.filter { !it.artistId.isNullOrEmpty() }.groupBy { it.artistId }.map { (id, tracks) ->
            ArtistID3().also { fillArtist(it, id, tracks) }
        }.sortedBy { normalize(it.name) }
    }

    val isEmpty: Boolean get() = songs.isEmpty()

    /** null = richiesta che i download non possono soddisfare. */
    fun answer(endpoint: String, param: (String) -> String?, cache: Cache): SubsonicResponse? {
        val id = param("id")
        val response = SubsonicResponse().apply { status = "ok"; version = "1.15.0" }

        when (endpoint) {
            "getArtists" -> response.artists = ArtistsID3().apply {
                indices = artists.groupBy { indexName(it.name) }.map { (letter, group) ->
                    IndexID3().apply { name = letter; artists = group }
                }
            }

            "getArtist" -> response.artist = artist(id) ?: return null
            "getAlbum" -> response.album = albums.find { it.id == id } ?: return null
            "getSong" -> response.song = songs.find { it.id == id } ?: return null
            "getGenres" -> response.genres = Genres().apply { genres = genres() }
            "getAlbumList2" -> response.albumList2 = AlbumList2().apply { albums = albumList(param, cache) }

            "getRandomSongs" -> {
                val from = param("fromYear")?.toIntOrNull() ?: Int.MIN_VALUE
                val to = param("toYear")?.toIntOrNull() ?: Int.MAX_VALUE
                response.randomSongs = songsOf(
                    songs.filter { (it.year ?: 0) in from..to }.shuffled().take(int(param, "size", 10))
                )
            }

            "getSongsByGenre" -> response.songsByGenre = songsOf(
                songs.filter { hasGenre(it, param("genre")) }
                    .drop(int(param, "offset", 0)).take(int(param, "count", 10))
            )

            "getStarred2" -> response.starred2 = starred(cache)
            "search3" -> response.searchResult3 = search(param)

            "getTopSongs" -> response.topSongs = TopSongs().apply {
                songs = this@OfflineLibrary.songs.filter { it.artist.equals(param("artist"), true) }
                    .sortedByDescending { it.playCount ?: 0 }.take(int(param, "count", 50))
            }

            "getSimilarSongs" -> response.similarSongs = SimilarSongs().apply { songs = similar(id, int(param, "count", 50)) }
            "getSimilarSongs2" -> response.similarSongs2 = SimilarSongs2().apply { songs = similar(id, int(param, "count", 50)) }
            "getPlaylists" -> response.playlists = Playlists(playlists(cache))
            "getPlaylist" -> response.playlist = playlist(id ?: return null, cache) ?: return null
            else -> return null
        }

        return response
    }

    private fun artist(id: String?): ArtistWithAlbumsID3? {
        val tracks = songs.filter { it.artistId == id }
        if (id.isNullOrEmpty() || tracks.isEmpty()) return null

        val albumIds = tracks.mapTo(HashSet()) { it.albumId }
        return ArtistWithAlbumsID3().also {
            fillArtist(it, id, tracks)
            it.albums = albums.filter { album -> album.id in albumIds }.map(::withoutSongs)
        }
    }

    private fun genres(): List<Genre> =
        songs.filter { !it.genre.isNullOrBlank() }.groupBy { it.genre }.map { (name, tracks) ->
            Genre().apply {
                genre = name
                songCount = tracks.size
                albumCount = tracks.distinctBy { it.albumId }.size
            }
        }

    private fun albumList(param: (String) -> String?, cache: Cache): List<AlbumID3> {
        val sorted: List<AlbumID3> = when (param("type")) {
            "random" -> albums.shuffled()
            "alphabeticalByArtist" -> albums.sortedWith(compareBy({ normalize(it.artist) }, { normalize(it.name) }))
            "alphabeticalByName" -> albums.sortedBy { normalize(it.name) }
            "starred" -> return starred(cache).albums.orEmpty()
            "byGenre" -> albums.filter { it.genre.equals(param("genre"), true) }.sortedBy { normalize(it.name) }

            "byYear" -> {
                val from = int(param, "fromYear", 0)
                val to = int(param, "toYear", 9999)
                val inRange = albums.filter { it.year in minOf(from, to)..maxOf(from, to) }
                if (from <= to) inRange.sortedBy { it.year } else inRange.sortedByDescending { it.year }
            }

            // L'ordine d'ascolto lo conosce solo il server: vale l'ultimo ricevuto
            "recent", "frequent" -> {
                val ids = albums.mapTo(HashSet()) { it.id }
                val known = cache.current()?.albumList2?.albums.orEmpty().filter { it.id in ids }
                if (known.isNotEmpty()) return known
                albums.sortedByDescending { it.playCount ?: 0 }
            }

            else -> albums.sortedByDescending { it.created }
        }

        return sorted.drop(int(param, "offset", 0)).take(int(param, "size", 10)).map(::withoutSongs)
    }

    private fun starred(cache: Cache): Starred2 {
        val known = cache.current()?.starred2
        val albumIds = albums.mapTo(HashSet()) { it.id }
        val artistIds = artists.mapTo(HashSet()) { it.id }

        return Starred2().apply {
            songs = known?.songs?.filter { it.id in songIds }
                ?: this@OfflineLibrary.songs.filter { it.starred != null }
            albums = known?.albums.orEmpty().filter { it.id in albumIds }
            artists = known?.artists.orEmpty().filter { it.id in artistIds }
        }
    }

    private fun search(param: (String) -> String?): SearchResult3 {
        val words = normalize(param("query")).replace("\"", "").split(" ").filter { it.isNotBlank() }
        fun matches(vararg fields: String?): Boolean {
            val text = fields.joinToString(" ") { normalize(it) }
            return words.all { it in text }
        }

        return SearchResult3().apply {
            artists = this@OfflineLibrary.artists.filter { matches(it.name) }
                .drop(int(param, "artistOffset", 0)).take(int(param, "artistCount", 20))
            albums = this@OfflineLibrary.albums.filter { matches(it.name, it.artist) }
                .drop(int(param, "albumOffset", 0)).take(int(param, "albumCount", 20)).map(::withoutSongs)
            songs = this@OfflineLibrary.songs.filter { matches(it.title, it.artist, it.album) }
                .drop(int(param, "songOffset", 0)).take(int(param, "songCount", 20))
        }
    }

    /** L'id puo' essere di un brano, di un album o di un artista. */
    private fun similar(id: String?, count: Int): List<Child> {
        val seeds = songs.filter { it.id == id || it.albumId == id || it.artistId == id }
        val artistIds = seeds.mapNotNullTo(HashSet()) { it.artistId }
        val genres = seeds.mapNotNullTo(HashSet()) { it.genre }
        return songs.filter { it.id != id && (it.artistId in artistIds || it.genre in genres) }.shuffled().take(count)
    }

    private fun playlists(cache: Cache): List<Playlist> {
        val known = cache.current()?.playlists?.playlists.orEmpty()
        val knownIds = known.mapTo(HashSet()) { it.id }
        val fromDownloads = downloads.filter { !it.playlistId.isNullOrEmpty() && it.playlistId !in knownIds }
            .distinctBy { it.playlistId }
            .map { Playlist(it.playlistId!!).apply { name = it.playlistName } }

        return (known + fromDownloads).mapNotNull { playlist ->
            val entries = playlistSongs(playlist.id, cache)
            if (entries.isEmpty()) return@mapNotNull null
            playlist.apply {
                songCount = entries.size
                duration = entries.sumOf { (it.duration ?: 0).toLong() }
                if (coverArtId == null) coverArtId = entries.first().coverArtId
            }
        }
    }

    private fun playlist(id: String, cache: Cache): PlaylistWithSongs? {
        val songs = playlistSongs(id, cache)
        if (songs.isEmpty()) return null

        return PlaylistWithSongs(id).apply {
            name = downloads.find { it.playlistId == id }?.playlistName ?: cache.playlist(id)?.playlist?.name
            songCount = songs.size
            duration = songs.sumOf { (it.duration ?: 0).toLong() }
            coverArtId = songs.first().coverArtId
            entries = songs
        }
    }

    // Un download ricorda una sola playlist e non l'ordine: la copia del server, se c'e', e' migliore
    private fun playlistSongs(id: String, cache: Cache): List<Child> {
        val known = cache.playlist(id)?.playlist?.entries.orEmpty().filter { it.id in songIds }
        if (known.isNotEmpty()) return known

        val ids = downloads.filter { it.playlistId == id }.mapTo(HashSet()) { it.id }
        return songs.filter { it.id in ids }
    }

    private fun toAlbum(id: String?, tracks: List<Child>): AlbumWithSongsID3 {
        val sorted = tracks.sortedWith(compareBy({ it.discNumber ?: 0 }, { it.track ?: 0 }))
        val first = sorted.first()
        // L'artista dell'album non e' salvato: vale quello con piu' brani
        val main = tracks.groupBy { it.artistId }.maxByOrNull { it.value.size }?.value?.first() ?: first

        return AlbumWithSongsID3().apply {
            this.id = id
            name = first.album.orEmpty()
            artist = main.artist.orEmpty()
            artistId = main.artistId
            coverArtId = first.coverArtId
            songCount = tracks.size
            duration = tracks.sumOf { it.duration ?: 0 }
            playCount = tracks.sumOf { it.playCount ?: 0L }
            // Mai null: l'app ordina gli album per questa data
            created = tracks.mapNotNull { it.created }.maxOrNull() ?: Date(0)
            year = tracks.firstNotNullOfOrNull { it.year } ?: 0
            genre = tracks.firstNotNullOfOrNull { it.genre }
            songs = sorted
        }
    }

    private fun withoutSongs(album: AlbumID3): AlbumID3 = AlbumID3().apply {
        id = album.id
        name = album.name
        artist = album.artist
        artistId = album.artistId
        coverArtId = album.coverArtId
        songCount = album.songCount
        duration = album.duration
        playCount = album.playCount
        created = album.created
        year = album.year
        genre = album.genre
    }

    private fun fillArtist(artist: ArtistID3, id: String?, tracks: List<Child>) {
        artist.id = id
        artist.name = tracks.first().artist.orEmpty()
        artist.coverArtId = tracks.firstNotNullOfOrNull { it.coverArtId }
        artist.albumCount = tracks.distinctBy { it.albumId }.size
    }

    private fun songsOf(list: List<Child>) = Songs().apply { songs = list }

    private fun hasGenre(song: Child, genre: String?): Boolean {
        val own = song.genre ?: return false
        return own.equals(genre, true) || own.split(';', '/', ',').any { it.trim().equals(genre, true) }
    }

    private fun int(param: (String) -> String?, name: String, default: Int) = param(name)?.toIntOrNull() ?: default

    private fun indexName(name: String?): String {
        val first = normalize(name).firstOrNull() ?: return "#"
        return if (first.isLetter()) first.uppercase() else "#"
    }

    private fun normalize(text: String?): String =
        Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(Locale.ROOT)

    companion object {
        private val ACCENTS = Regex("\\p{Mn}+")

        // Gson non sa scrivere Download: ridefinisce il campo "id" di Child
        private fun toChild(d: Download) = Child(
            id = d.id, parentId = d.parentId, isDir = d.isDir, title = d.title, album = d.album,
            artist = d.artist, track = d.track, year = d.year, genre = d.genre, coverArtId = d.coverArtId,
            size = d.size, contentType = d.contentType, suffix = d.suffix,
            transcodedContentType = d.transcodedContentType, transcodedSuffix = d.transcodedSuffix,
            duration = d.duration, bitrate = d.bitrate, path = d.path, isVideo = d.isVideo,
            userRating = d.userRating, averageRating = d.averageRating, playCount = d.playCount,
            discNumber = d.discNumber, created = d.created, starred = d.starred, albumId = d.albumId,
            artistId = d.artistId, type = d.type, bookmarkPosition = d.bookmarkPosition,
            originalWidth = d.originalWidth, originalHeight = d.originalHeight
        )
    }
}
