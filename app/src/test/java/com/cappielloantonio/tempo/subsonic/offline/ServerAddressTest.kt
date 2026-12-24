package com.cappielloantonio.tempo.subsonic.offline

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerAddressTest {
    private val remote = "https://musica.example.com"
    private val local = "http://192.168.1.10:4533/"

    private fun inUse(url: String, address: String) = ServerAddress.inUse(url, address, listOf(remote, local))

    @Test
    fun movesToTheAddressInUse() {
        assertEquals("$remote/rest/stream?id=1", inUse("http://192.168.1.10:4533/rest/stream?id=1", remote))
        assertEquals("http://192.168.1.10:4533/rest/stream?id=1", inUse("$remote/rest/stream?id=1", local))
    }

    @Test
    fun leavesOtherUrlsAlone() {
        assertEquals("$remote/rest/stream?id=1", inUse("$remote/rest/stream?id=1", remote))
        assertEquals("https://radio.example.org/live", inUse("https://radio.example.org/live", remote))
    }
}
