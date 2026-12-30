package dev.yomochi.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.RawRes
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.blackholeSink
import okio.buffer

/**
 * A pretend Kobo that lives in the app, to look around without one.
 * It answers the same requests as a real Kobo; nothing leaves the phone.
 */
class SampleKobo(private val context: Context) : Interceptor {
    private class Title(
        val title: String,
        val author: String,
        /** Covers by Standard Ebooks, in the public domain (CC0). */
        @param:RawRes val cover: Int? = null,
        val status: Int = 0,
        val progress: Int = 0,
        val read: Int = 0,
        val left: Int = 0,
    ) {
        val file = "Books/$author - $title.kepub.epub"
        val id = "file:///mnt/onboard/$file"
    }

    /** Changes last until the app quits. */
    private var hidden = emptyList<String>()
    private var settings: JsonObject = json.decodeFromString(
        """{"name": "", "kepub": true, "metadata": true, "cleanNames": true, "googleApiKeySet": false, "hardcoverTokenSet": false,
            "providers": [{"id": "apple", "enabled": true}, {"id": "openlibrary", "enabled": true},
                          {"id": "google", "enabled": true}, {"id": "hardcover", "enabled": false}]}""",
    )
    private val books = mutableListOf(
        Title("Pride and Prejudice", "Jane Austen", R.raw.sample_pride, status = 1, progress = 64, read = 21_600, left = 12_240),
        Title("Moby-Dick", "Herman Melville", R.raw.sample_moby, status = 1, progress = 18, read = 9_900, left = 52_000),
        Title("Frankenstein", "Mary Shelley", R.raw.sample_frankenstein, status = 1, progress = 41, read = 8_200, left = 11_800),
        Title("Jane Eyre", "Charlotte Brontë", R.raw.sample_eyre, status = 2, progress = 100, read = 48_300),
        Title("The Time Machine", "H. G. Wells", R.raw.sample_time, status = 2, progress = 100, read = 9_800),
        Title("Dracula", "Bram Stoker", R.raw.sample_dracula, status = 2, progress = 100, read = 39_400),
        Title("Little Women", "Louisa May Alcott", R.raw.sample_women),
        Title("The Secret Garden", "Frances Hodgson Burnett", R.raw.sample_garden),
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != HOST) return chain.proceed(request)
        val (status, type, body) = synchronized(this) { answer(request) }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("")
            .body(body.toResponseBody(type.toMediaType())).build()
    }

    private fun json(status: Int = 200, build: JsonObjectBuilder.() -> Unit) =
        Triple(status, "application/json", buildJsonObject(build).toString().toByteArray())

    private fun answer(request: Request): Triple<Int, String, ByteArray> {
        val method = request.method
        val path = request.url.pathSegments
        val asked = request.url.queryParameter("id")
        return when (path.getOrNull(1)) {
            "info" -> json {
                put("name", ID); put("model", ID)
                put("battery", buildJsonObject { put("level", 82); put("charging", false) })
                put("free", 24_300_000_000); put("total", 29_800_000_000); put("books", books.size); put("locked", false)
                put("displayName", settings["name"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null } ?: ID)
            }
            "books" -> when (method) {
                "PUT" -> {
                    // Reading it is what moves the progress along.
                    blackholeSink().buffer().use { request.body?.writeTo(it) }
                    val name = path.last()
                    if (books.none { it.title == BookName.title(name) }) books.add(0, Title(BookName.title(name), ""))
                    json { put("name", name); put("converted", name.endsWith(".epub")) }
                }
                "DELETE" -> {
                    books.removeAll { it.file == path.last() }
                    json { put("deleted", path.last()) }
                }
                else -> json {
                    put("books", buildJsonArray {
                        books.forEachIndexed { index, book ->
                            add(buildJsonObject {
                                put("name", book.file); put("size", 640_000 + index * 91_000); put("mtime", 1_790_000_000 - index * 86_400)
                                put("title", book.title); put("author", book.author); put("inLibrary", true); put("id", book.id)
                                put("progress", book.progress); put("cover", true)
                            })
                        }
                    })
                }
            }
            "reading" -> json {
                put("reading", list(books.filter { it.status == 1 && it.id !in hidden }))
                put("finished", list(books.filter { it.status == 2 }))
                put("byTime", list(books.filter { it.read > 0 }.sortedByDescending { it.read }))
                put("hidden", list(books.filter { it.id in hidden }))
                put("stats", buildJsonObject {
                    put("books", books.size); put("reading", books.count { it.status == 1 }); put("finished", books.count { it.status == 2 })
                    put("notStarted", books.count { it.status == 0 }); put("secondsRead", books.sumOf { it.read })
                })
            }
            "book" -> {
                val book = books.find { it.id == asked } ?: return json(404) { put("error", "no such book") }
                json {
                    put("book", reading(book))
                    put("highlights", buildJsonArray {
                        if (book.title == "Pride and Prejudice") {
                            add(highlight("I declare after all there is no enjoyment like reading!", 15.2, "2026-10-01"))
                            add(highlight("Till this moment I never knew myself.", 57.8, "2026-10-04"))
                        }
                    })
                }
            }
            "cover" -> {
                val book = books.find { it.id == asked } ?: return json(404) { put("error", "no cover") }
                Triple(200, "image/jpeg", cover(book))
            }
            "settings" -> {
                if (method == "PUT") {
                    val changes = json.decodeFromString<JsonObject>(Buffer().also { request.body?.writeTo(it) }.readUtf8())
                    changes["hidden"]?.let { ids -> hidden = ids.jsonArray.map { it.jsonPrimitive.content } }
                    settings = JsonObject(settings + changes.filterKeys { it != "hidden" })
                }
                json {
                    put("settings", JsonObject(settings + ("hidden" to JsonArray(hidden.map { kotlinx.serialization.json.JsonPrimitive(it) }))))
                    put("pin", false)
                }
            }
            "remote" -> json { put("on", false) }
            "rescan" -> json { put("ok", true); put("done", true); put("method", "sample") }
            else -> json(400) { put("error", "The sample Kobo can’t do that.") }
        }
    }

    private fun highlight(text: String, position: Double, created: String) = buildJsonObject {
        put("type", "highlight"); put("text", text); put("position", position); put("created", created)
    }

    private fun list(books: List<Title>): JsonElement = JsonArray(books.map(::reading))

    private fun reading(book: Title) = buildJsonObject {
        put("id", book.id); put("title", book.title); put("author", book.author); put("status", book.status); put("progress", book.progress)
        put("secondsRead", book.read); put("secondsLeft", book.left); put("cover", true)
        put("lastRead", if (book.status > 0) "2026-10-08T19:51:21Z" else "")
        put("finished", if (book.status == 2) "2026-09-20T20:10:00Z" else "")
    }

    private fun cover(book: Title): ByteArray {
        if (book.cover != null) return context.resources.openRawResource(book.cover).use { it.readBytes() }
        val bitmap = createBitmap(360, 540)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF555555.toInt())
        canvas.drawRect(22f, 22f, 338f, 518f, Paint().apply { style = Paint.Style.STROKE; color = 0x59FFFFFF })
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 40f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.translate(40f, 140f)
        StaticLayout.Builder.obtain(book.title, 0, book.title.length, paint, 280)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(6).build().draw(canvas)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    companion object {
        const val ID = "Sample Kobo"
        const val HOST = "sample.yomochi.invalid"
        const val ADDRESS = "http://$HOST"
    }
}
