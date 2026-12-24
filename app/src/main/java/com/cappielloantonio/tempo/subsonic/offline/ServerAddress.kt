package com.cappielloantonio.tempo.subsonic.offline

import com.cappielloantonio.tempo.util.Preferences
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ServerAddress {
    /**
     * Gli indirizzi gia' preparati verso l'altro indirizzo dello stesso server (locale/remoto)
     * passano a quello in uso. Un server diverso non viene toccato: riceverebbe le credenziali.
     */
    @JvmStatic
    fun inUse(url: String): String =
        inUse(url, Preferences.getInUseServerAddress(), listOf(Preferences.getServer(), Preferences.getLocalAddress()))

    internal fun inUse(url: String, inUseAddress: String?, addresses: List<String?>): String {
        val inUse = base(inUseAddress) ?: return url
        val normalized = url.toHttpUrlOrNull()?.toString() ?: return url
        val old = addresses.mapNotNull(::base)
            .filter { normalized.startsWith("$it/rest/") }.maxByOrNull { it.length }
        if (old == null || old == inUse) return url

        return inUse + normalized.removePrefix(old)
    }

    // Passa da HttpUrl per confrontare indirizzi scritti nello stesso modo
    private fun base(address: String?): String? {
        val url: HttpUrl = address?.trim()?.toHttpUrlOrNull() ?: return null
        return url.toString().trimEnd('/')
    }
}
