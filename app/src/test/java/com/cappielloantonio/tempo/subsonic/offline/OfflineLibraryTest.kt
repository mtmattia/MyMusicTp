package com.cappielloantonio.tempo.subsonic.offline

import com.cappielloantonio.tempo.model.Download
import com.cappielloantonio.tempo.subsonic.base.ApiResponse
import com.cappielloantonio.tempo.subsonic.models.SubsonicResponse
import com.google.gson.GsonBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class OfflineLibraryTest {
    private val gson = GsonBuilder().setDateFormat("yyyy-MM-dd'T'HH:mm:ss").create()

    private val library = OfflineLibrary(
        listOf(
            song("1", "Perché no", "al1", "ar1", "Battisti", 1978, 2),
            song("2", "Una donna", "al1", "ar1", "Battisti", 1978, 1),
            song("3", "One", "al2", "ar2", "Metallica", 1988, 1).apply {
                playlistId = "p1"
                playlistName = "Rock"
            }
        )
    )

    private fun song(id: String, name: String, albumId: String, artistId: String, artist: String, year: Int, track: Int) =
        Download(id).apply {
            title = name
            this.albumId = albumId
            album = "Album $albumId"
            this.artistId = artistId
            this.artist = artist
            this.year = year
            this.track = track
            genre = if (artistId == "ar2") "Metal; Rock" else "Pop"
            coverArtId = "cover$id"
            duration = 100
        }

    private fun cache(current: String? = null, playlists: Map<String, String> = emptyMap()) = object : OfflineLibrary.Cache {
        override fun current() = current?.let(::parse)
        override fun playlist(id: String) = playlists[id]?.let(::parse)
    }

    private fun parse(json: String): SubsonicResponse =
        gson.fromJson("{\"subsonic-response\":$json}", ApiResponse::class.java).subsonicResponse

    /** Passa dal JSON, come fa l'app con le risposte vere. */
    private fun ask(endpoint: String, vararg params: Pair<String, String>, cache: OfflineLibrary.Cache = cache()): SubsonicResponse? {
        val answer = library.answer(endpoint, params.toMap()::get, cache) ?: return null
        return gson.fromJson(gson.toJson(ApiResponse().apply { subsonicResponse = answer }), ApiResponse::class.java).subsonicResponse
    }

    @Test
    fun albumsAndArtistsComeFromSongs() {
        val albums = ask("getAlbumList2", "type" to "alphabeticalByName", "size" to "500", "offset" to "0")!!.albumList2!!.albums!!
        assertEquals(listOf("al1", "al2"), albums.map { it.id })
        assertEquals(2, albums[0].songCount)
        assertEquals("Battisti", albums[0].artist)

        assertEquals(listOf("2", "1"), ask("getAlbum", "id" to "al1")!!.album!!.songs!!.map { it.id })
        assertEquals(listOf("B", "M"), ask("getArtists")!!.artists!!.indices!!.map { it.name })
        assertEquals(listOf("al2"), ask("getArtist", "id" to "ar2")!!.artist!!.albums!!.map { it.id })
        assertEquals(Date(0), albums[0].created)
    }

    @Test
    fun pagesEnd() {
        assertTrue(ask("getAlbumList2", "type" to "newest", "size" to "500", "offset" to "500")!!.albumList2!!.albums!!.isEmpty())
    }

    @Test
    fun yearsGoBothWays() {
        fun first(from: String, to: String) =
            ask("getAlbumList2", "type" to "byYear", "size" to "1", "fromYear" to from, "toYear" to to)!!.albumList2!!.albums!![0].year
        assertEquals(1978, first("1900", "2026"))
        assertEquals(1988, first("2026", "1900"))
    }

    @Test
    fun searchIgnoresAccentsAndCase() {
        val result = ask("search3", "query" to "perche BATTISTI")!!.searchResult3!!
        assertEquals(listOf("1"), result.songs!!.map { it.id })
        assertTrue(result.albums!!.isEmpty())
    }

    @Test
    fun genreMatchesOneOfMany() {
        assertEquals(listOf("3"), ask("getSongsByGenre", "genre" to "rock", "count" to "10")!!.songsByGenre!!.songs!!.map { it.id })
    }

    @Test
    fun playlistsKeepOnlyDownloadedSongs() {
        val cache = cache(
            """{"playlists":{"playlist":[{"id":"p2","name":"Mista","songCount":3},{"id":"p3","name":"Vuota","songCount":1}]}}""",
            mapOf(
                "p2" to """{"playlist":{"id":"p2","name":"Mista","entry":[{"id":"9"},{"id":"3"},{"id":"1"}]}}""",
                "p3" to """{"playlist":{"id":"p3","entry":[{"id":"9"}]}}"""
            )
        )
        val playlists = ask("getPlaylists", cache = cache)!!.playlists!!.playlists!!
        assertEquals(listOf("p2" to 2, "p1" to 1), playlists.map { it.id to it.songCount })

        val songs = ask("getPlaylist", "id" to "p2", cache = cache)!!.playlist!!
        assertEquals("Mista", songs.name)
        assertEquals(listOf("3", "1"), songs.entries!!.map { it.id })
        assertNull(ask("getPlaylist", "id" to "p3", cache = cache))
    }

    @Test
    fun starredKeepsServerListFiltered() {
        val cache = cache("""{"starred2":{"song":[{"id":"9"},{"id":"2"}],"album":[{"id":"al2"},{"id":"al9"}]}}""")
        val starred = ask("getStarred2", cache = cache)!!.starred2!!
        assertEquals(listOf("2"), starred.songs!!.map { it.id })
        assertEquals(listOf("al2"), starred.albums!!.map { it.id })
    }

    @Test
    fun unknownContentIsLeftToTheCache() {
        assertNull(ask("getAlbum", "id" to "al9"))
        assertNull(ask("getLyrics"))
        assertNotNull(ask("getSong", "id" to "3")!!.song)
    }
}
