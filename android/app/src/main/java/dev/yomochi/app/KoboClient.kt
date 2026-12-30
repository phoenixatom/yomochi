package dev.yomochi.app

import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

class KoboError(
    override val message: String,
    /** The Kobo has a PIN and the one sent was missing or wrong. */
    val needsPIN: Boolean = false,
) : Exception(message)

/** What to tell people when a request fails. */
val Throwable.explanation: String
    get() = when (this) {
        is KoboError -> message
        is SocketTimeoutException -> "It took too long to answer."
        is ConnectException, is NoRouteToHostException, is UnknownHostException -> "Couldn’t connect. Check your Wi‑Fi."
        is IOException -> "The connection was lost."
        else -> "Something went wrong."
    }

object Http {
    /** Answers for the sample Kobo; set when the app starts. */
    @Volatile var sample: Interceptor? = null

    private val base = OkHttpClient.Builder()
        .addInterceptor(LocalOnly)
        .addInterceptor { chain -> sample?.intercept(chain) ?: chain.proceed(chain.request()) }
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private fun patient(seconds: Long, connect: Long = 12) = base.newBuilder()
        .connectTimeout(connect, TimeUnit.SECONDS)
        .readTimeout(seconds, TimeUnit.SECONDS)
        .writeTimeout(seconds, TimeUnit.SECONDS)
        .build()

    val kobo = base
    /** Also how we tell whether the Kobo is awake, so it doesn't wait long. */
    val quick = patient(5, connect = 5)
    /** Converting and looking up details happens before the Kobo answers. */
    val upload = patient(120)
    val rescan = patient(40)
    val server = patient(30)

    suspend fun bytes(request: Request, client: OkHttpClient = kobo): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.use { it.body.bytes() }
                    check(response.code, body)
                    continuation.resume(body)
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                }
            }
        })
    }

    suspend fun text(request: Request, client: OkHttpClient = kobo) = bytes(request, client).decodeToString()

    fun check(status: Int, body: ByteArray) {
        if (status < 300) return
        val message = runCatching { json.decodeFromString<ErrorAnswer>(body.decodeToString()).error }.getOrNull()
        throw KoboError(message ?: "The Kobo returned an error ($status).", needsPIN = status == 401)
    }
}

/** Unencrypted requests are only for Kobos nearby, never the internet. */
object LocalOnly : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!url.isHttps && !allows(url.host)) throw KoboError("This address isn’t on your network.").asIO()
        return chain.proceed(chain.request())
    }

    fun allows(host: String): Boolean {
        if (host == SampleKobo.HOST) return true
        val parts = host.split('.').map { it.toIntOrNull() ?: return false }
        if (parts.size != 4) return false
        return when (parts[0]) {
            10, 127 -> true
            172 -> parts[1] in 16..31
            192 -> parts[1] == 168
            169 -> parts[1] == 254
            100 -> parts[1] in 64..127
            else -> false
        }
    }

    private fun Exception.asIO() = IOException(message, this)
}

/** A file as a request body, telling how much of it is sent. */
class FileBody(private val size: Long, private val open: () -> InputStream, private val progress: (Double) -> Unit) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = size

    override fun writeTo(sink: BufferedSink) {
        val buffer = ByteArray(32 * 1024)
        var sent = 0L
        open().use { input ->
            while (sent < size) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), size - sent).toInt())
                if (n < 0) throw IOException("The file got shorter.")
                sink.write(buffer, 0, n)
                sent += n
                progress(sent.toDouble() / size)
            }
        }
        if (size == 0L) progress(1.0)
    }
}

/** Talks to the agent's HTTP API. */
data class KoboClient(
    val koboID: String,
    val base: String,
    /** Sent with every request when the Kobo has a PIN. */
    val pin: String? = null,
) {
    suspend fun info(): KoboInfo = get("api/info", client = Http.quick)
    suspend fun books(): List<Book> = get<BooksAnswer>("api/books").books
    suspend fun reading(): ReadingSummary = get("api/reading")
    suspend fun book(id: String): BookDetail = get("api/book", "id" to id)
    suspend fun settings(): KoboSettings = get<SettingsAnswer>("api/settings").settings

    suspend fun cover(id: String, small: Boolean): ByteArray =
        Http.bytes(request(url("api/cover", "id" to id, *(if (small) arrayOf("size" to "small") else emptyArray()))).build())

    /** Uploads a file. The Kobo may convert and rename it, per its settings. */
    suspend fun upload(file: Outgoing, progress: (Double) -> Unit): UploadResult =
        json.decodeFromString(Http.text(request(bookURL(file.name)).put(FileBody(file.size, file.open, progress)).build(), Http.upload))

    suspend fun delete(name: String) {
        Http.text(request(bookURL(name)).delete().build())
    }

    /** Asks the Kobo to import new books, and waits for it to finish if the
     *  Kobo can tell. */
    suspend fun rescan(): Import {
        val answer = try {
            json.decodeFromString<RescanAnswer>(Http.text(request(url("api/rescan")).post(ByteArray(0).toRequestBody()).build(), Http.rescan))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return Import.UNAVAILABLE
        }
        return if (!answer.ok) Import.UNAVAILABLE else if (answer.done == true) Import.FINISHED else Import.STARTED
    }

    suspend fun save(settings: KoboSettings) = send("api/settings", settings.edited())

    /** Replaces the list of books hidden from the reading lists. */
    suspend fun setHidden(ids: List<String>) =
        send("api/settings", buildJsonObject { putJsonArray("hidden") { ids.forEach { add(it) } } })

    /** Stores (or with "" removes) a secret setting: "googleApiKey" or "hardcoverToken". */
    suspend fun setSecret(field: String, value: String) = send("api/settings", buildJsonObject { put(field, value) })

    /** Sets or changes the PIN. Requests must already carry the current PIN, if any. */
    suspend fun setPIN(pin: String) = send("api/pin", buildJsonObject { put("pin", pin) })

    suspend fun removePIN() {
        Http.text(request(url("api/pin")).delete().build())
    }

    /** Throws if the Kobo's software is too old to know. */
    suspend fun remote(): Remote = get("api/remote")

    suspend fun setRemote(on: Boolean): Remote = request(url("api/remote"))
        .let { if (on) it.put(ByteArray(0).toRequestBody()) else it.delete() }
        .let { json.decodeFromString(Http.text(it.build())) }

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, String>, client: OkHttpClient = Http.kobo): T =
        json.decodeFromString(Http.text(request(url(path, *query)).build(), client))

    private suspend fun send(path: String, body: JsonObject) {
        Http.text(request(url(path)).put((body as JsonElement).toString().toRequestBody("application/json".toMediaType())).build())
    }

    private fun url(path: String, vararg query: Pair<String, String>): HttpUrl =
        "$base/$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    fun bookURL(name: String): HttpUrl = "$base/api/books".toHttpUrl().newBuilder().addPathSegment(name).build()

    private fun request(url: HttpUrl) = Request.Builder().url(url).apply { if (pin != null) header("X-Yomochi-PIN", pin) }
}
