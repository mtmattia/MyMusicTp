package com.cappielloantonio.tempo.subsonic.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.cappielloantonio.tempo.App
import com.cappielloantonio.tempo.database.AppDatabase
import com.cappielloantonio.tempo.subsonic.base.ApiResponse
import com.cappielloantonio.tempo.subsonic.models.SubsonicResponse
import com.cappielloantonio.tempo.util.Preferences
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Quando il server non risponde (o manca la rete) la risposta arriva dal telefono: prima dai
 * brani scaricati, poi dalla cache HTTP. Cosi' Home, Libreria, ricerca e Android Auto continuano
 * a funzionare senza sapere di essere offline.
 */
class OfflineInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val endpoint = chain.request().url.pathSegments.last().removeSuffix(".view")

        // Il ping serve proprio a sapere se il server c'e': mai dalla cache
        if (endpoint == "ping") {
            return ping(chain, chain.request())
        }

        val readOnly = endpoint.startsWith("get") || endpoint.startsWith("search")
        var request = onAddressInUse(chain.request())

        if (!hasNetwork() || (readOnly && !ServerStatus.shouldTry())) {
            return fromDownloads(chain, request, endpoint) ?: chain.proceed(cacheOnly(request))
        }

        // Con una libreria sul telefono non ha senso aspettare a lungo una connessione
        var network = if (readOnly) chain.withConnectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS) else chain
        val patient = network
        // Primo tentativo breve: se il server tace, un ping dice se e' lento o bloccato
        if (readOnly) network = network.withReadTimeout(PING_TIMEOUT_S, TimeUnit.SECONDS)

        var failure: IOException = try {
            return onAnswer(network.proceed(request), chain, endpoint)
        } catch (e: IOException) {
            e
        }
        if (chain.call().isCanceled()) throw failure

        // Nel frattempo l'app puo' essere passata dall'indirizzo locale a quello remoto
        val moved = onAddressInUse(request)
        if (moved.url != request.url) {
            request = moved
            try {
                return onAnswer(patient.proceed(request), chain, endpoint)
            } catch (e: IOException) {
                if (chain.call().isCanceled()) throw e
                if (isConnectionFailure(e)) ServerStatus.markUnreachable()
            }
        } else if (isConnectionFailure(failure)) {
            ServerStatus.markUnreachable()
        } else if (failure is SocketTimeoutException && !ServerStatus.isUnreachable()) {
            if (!answersPing(chain, request)) {
                ServerStatus.markUnreachable()
            } else if (readOnly) {
                // Solo lento: si riprova aspettando il tempo normale
                try {
                    return onAnswer(patient.proceed(request), chain, endpoint)
                } catch (e: IOException) {
                    if (chain.call().isCanceled()) throw e
                    failure = e
                }
            }
        }

        if (!readOnly) throw failure
        return fromPhone(chain, request, endpoint) ?: throw failure
    }

    private fun ping(chain: Interceptor.Chain, request: Request): Response = chain
        .withConnectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .withReadTimeout(PING_TIMEOUT_S, TimeUnit.SECONDS)
        .proceed(request.newBuilder().cacheControl(CacheControl.FORCE_NETWORK).build())
        .also { if (!isServerDown(it)) ServerStatus.markReachable() }

    /** Distingue una richiesta lenta da un server bloccato, che accetta la connessione e poi tace. */
    private fun answersPing(chain: Interceptor.Chain, request: Request): Boolean {
        val url = request.url.newBuilder().setPathSegment(request.url.pathSize - 1, "ping").build()
        return try {
            ping(chain, request.newBuilder().url(url).build()).use { !isServerDown(it) }
        } catch (e: IOException) {
            false
        }
    }

    /** Un proxy davanti al server spento risponde comunque, con un errore 5xx. */
    private fun onAnswer(response: Response, chain: Interceptor.Chain, endpoint: String): Response {
        if (!isServerDown(response)) {
            if (response.networkResponse != null) ServerStatus.markReachable()
            return response
        }

        ServerStatus.markUnreachable()
        if (!endpoint.startsWith("get") && !endpoint.startsWith("search")) return response

        val request = response.request
        val error = response.newBuilder().body("".toResponseBody(null)).build()
        response.close()
        return fromPhone(chain, request, endpoint) ?: error
    }

    private fun fromPhone(chain: Interceptor.Chain, request: Request, endpoint: String): Response? {
        fromDownloads(chain, request, endpoint)?.let { return it }

        val cached = chain.proceed(cacheOnly(request))
        if (cached.code != NOT_IN_CACHE) return cached
        cached.close()
        return null
    }

    private fun fromDownloads(chain: Interceptor.Chain, request: Request, endpoint: String): Response? {
        if (endpoint !in FROM_DOWNLOADS) return null

        val library = OfflineLibrary(AppDatabase.getInstance().downloadDao().completed)
        if (library.isEmpty) return null

        val answer = library.answer(endpoint, request.url::queryParameter, object : OfflineLibrary.Cache {
            override fun current() = readCache(chain, request)

            override fun playlist(id: String): SubsonicResponse? {
                val url = request.url.newBuilder()
                    .setPathSegment(request.url.pathSize - 1, "getPlaylist")
                    .removeAllQueryParameters("id")
                    .addQueryParameter("id", id)
                    .build()
                return readCache(chain, request.newBuilder().url(url).build())
            }
        }) ?: return null

        val body = gson.toJson(ApiResponse().apply { subsonicResponse = answer })
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("Offline")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    private fun readCache(chain: Interceptor.Chain, request: Request): SubsonicResponse? =
        chain.proceed(cacheOnly(request)).use { response ->
            if (!response.isSuccessful) return null
            try {
                gson.fromJson(response.body?.string(), ApiResponse::class.java)?.subsonicResponse
            } catch (e: RuntimeException) {
                null
            }
        }

    private fun cacheOnly(request: Request): Request = request.newBuilder()
        .header("Cache-Control", "public, only-if-cached, max-stale=" + 60 * 60 * 24 * 30)
        .removeHeader("Pragma")
        .build()

    /**
     * Le richieste gia' in coda verso l'altro indirizzo dello stesso server (locale/remoto)
     * vanno a quello in uso. Un server diverso non viene toccato: riceverebbe le credenziali.
     */
    private fun onAddressInUse(request: Request): Request {
        val inUse = base(Preferences.getInUseServerAddress()) ?: return request
        val url = request.url.toString()
        val old = listOfNotNull(base(Preferences.getServer()), base(Preferences.getLocalAddress()))
            .filter { url.startsWith("$it/rest/") }.maxByOrNull { it.length }
        if (old == null || old == inUse) return request

        return request.newBuilder().url(inUse + url.removePrefix(old)).build()
    }

    // Passa da HttpUrl per confrontare indirizzi scritti nello stesso modo di request.url
    private fun base(address: String?): String? {
        val url: HttpUrl = address?.trim()?.toHttpUrlOrNull() ?: return null
        return url.toString().trimEnd('/')
    }

    private fun isServerDown(response: Response) = response.code in 502..504 || response.code in 520..530

    private fun isConnectionFailure(e: IOException) =
        e is ConnectException || e is UnknownHostException || e is NoRouteToHostException || e is SSLException
                || (e is SocketTimeoutException && e.message.orEmpty().contains("connect"))

    // Basta INTERNET: VALIDATED manca per qualche secondo a ogni cambio rete e sempre
    // su reti solo locali o VPN, dove pero' il server si raggiunge.
    private fun hasNetwork(): Boolean {
        val manager = App.getContext().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val capabilities = manager?.activeNetwork?.let(manager::getNetworkCapabilities)
        return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    companion object {
        private const val NOT_IN_CACHE = 504
        private const val CONNECT_TIMEOUT_S = 5
        private const val PING_TIMEOUT_S = 8

        // Stesso formato data di RetrofitClient, che rilegge queste risposte
        private val gson: Gson = GsonBuilder().setDateFormat("yyyy-MM-dd'T'HH:mm:ss").create()

        private val FROM_DOWNLOADS = setOf(
            "getArtists", "getArtist", "getAlbum", "getSong", "getGenres", "getAlbumList2",
            "getRandomSongs", "getSongsByGenre", "getStarred2", "search3", "getTopSongs",
            "getSimilarSongs", "getSimilarSongs2", "getPlaylists", "getPlaylist"
        )
    }
}
