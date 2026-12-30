package dev.yomochi.app

import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

/** A Kobo running the Yomochi agent, found on the local network. */
@Serializable
data class Kobo(
    /** Service name, e.g. "Libra Colour 1A2B". Unique per device. */
    val id: String,
    val model: String,
    /** Where it was last found, e.g. "http://192.168.1.20:80". */
    val address: String? = null,
    /** Added with a link code and never seen on this Wi‑Fi: it can be sent
     *  books, but not looked at. */
    val linkOnly: Boolean = false,
) {
    val isSample get() = id == SampleKobo.ID
}

@Serializable
data class KoboInfo(
    val name: String,
    val model: String,
    val serial: String = "",
    val firmware: String = "",
    val battery: Battery? = null,
    val free: Long = 0,
    val total: Long = 0,
    val books: Int = 0,
    /** Whether this Kobo requires a PIN (null from older agents). */
    val locked: Boolean? = null,
    /** What to call it: the name set in Settings, or the model. */
    val displayName: String? = null,
) {
    @Serializable
    data class Battery(val level: Int, val charging: Boolean = false)
}

/** Per-Kobo settings, stored on the Kobo itself. */
@Serializable
data class KoboSettings(
    /** Custom name; empty means automatic. */
    val name: String? = null,
    /** Library IDs hidden from the app's reading lists. */
    val hidden: List<String>? = null,
    val kepub: Boolean,
    val metadata: Boolean,
    val cleanNames: Boolean,
    /** Where to look up book details, in order. */
    val providers: List<DetailsProvider>,
    /** Whether keys are stored on the Kobo; the keys themselves are never sent back. */
    val googleApiKeySet: Boolean = false,
    val hardcoverTokenSet: Boolean = false,
) {
    /** Only the editable fields are sent back. The hidden list changes through
     *  `setHidden`, so a stale copy here can never undo a hide or unhide. */
    fun edited(): JsonObject = buildJsonObject {
        put("name", name ?: "")
        put("kepub", kepub)
        put("metadata", metadata)
        put("cleanNames", cleanNames)
        putJsonArray("providers") {
            providers.forEach { addJsonObject { put("id", it.id); put("enabled", it.enabled) } }
        }
    }
}

@Serializable
data class DetailsProvider(val id: String, val enabled: Boolean) {
    val name
        get() = when (id) {
            "apple" -> "Apple Books"
            "openlibrary" -> "Open Library"
            "google" -> "Google Books"
            "hardcover" -> "Hardcover"
            else -> id
        }
}

/** What the Kobo did with an uploaded book. */
@Serializable
data class UploadResult(
    val name: String,
    val skipped: Boolean? = null,
    val converted: Boolean? = null,
    val metadata: String? = null,
) {
    val note: String?
        get() = listOfNotNull(
            if (converted == true) "Converted to KEPUB" else null,
            when (metadata) {
                "apple" -> "Details from Apple Books"
                "openlibrary" -> "Details from Open Library"
                "google" -> "Details from Google Books"
                "hardcover" -> "Details from Hardcover"
                "cleaned" -> "Name cleaned up"
                else -> null
            },
        ).joinToString(" · ").ifEmpty { null }
}

@Serializable
data class Book(
    /** Path relative to the Kobo's storage, e.g. "Books/Dune.epub". */
    val name: String,
    val size: Long = 0,
    val mtime: Double = 0.0,
    /** From the Kobo's library database, when available. */
    val title: String? = null,
    val author: String? = null,
    /** False when the file is on the Kobo but not in its library yet; null if unknown. */
    val inLibrary: Boolean? = null,
    val progress: Int? = null,
    /** The Kobo's library ID, for details and cover. */
    val id: String? = null,
    /** Whether the Kobo has a cover for it (null from older agents). */
    val cover: Boolean? = null,
) {
    val displayTitle get() = if (title.isNullOrEmpty()) BookName.title(name) else title

    val details: String
        get() = listOfNotNull(
            author?.ifEmpty { null },
            BookName.format(name),
            if (progress != null && progress > 0) "$progress% read" else fileSize(size),
        ).joinToString(" · ")
}

/** How a book's file name is shown: "Dune.kepub.epub" → "Dune", "KEPUB". */
object BookName {
    private const val KEPUB = ".kepub.epub"

    /** `name` may be a path like "Books/Dune.epub"; only the file name is shown. */
    fun title(name: String): String {
        val file = name.substringAfterLast('/')
        if (file.lowercase().endsWith(KEPUB)) return file.dropLast(KEPUB.length)
        val dot = file.lastIndexOf('.')
        return if (dot > 0) file.take(dot) else file
    }

    fun format(name: String): String =
        if (name.lowercase().endsWith(KEPUB)) "KEPUB"
        else name.substringAfterLast('/').substringAfterLast('.', "").uppercase()

    /** Shown after sending when the Kobo couldn't import by itself. */
    const val IMPORT_HINT = "On your Kobo, open the menu and tap Import new books to add them to your library."

    /** What the Kobo can open, for the file picker. Many apps don't know the
     *  book formats, and call them octet-stream. */
    val types = arrayOf(
        "application/epub+zip", "application/kepub+zip", "application/pdf", "text/plain", "text/html", "text/rtf", "application/rtf",
        "image/jpeg", "image/png", "image/gif", "image/bmp", "image/x-ms-bmp", "image/tiff",
        "application/x-mobipocket-ebook", "application/x-cbz", "application/x-cbr",
        "application/vnd.comicbook+zip", "application/vnd.comicbook-rar", "application/octet-stream",
    )
}

/** A book in the Kobo's library, with what the Kobo knows about reading it. */
@Serializable
data class ReadingBook(
    val id: String,
    val title: String,
    val author: String? = null,
    val series: String? = null,
    val seriesNumber: String? = null,
    /** 0 not started, 1 reading, 2 finished. */
    val status: Int = 0,
    val progress: Int = 0,
    val secondsRead: Int? = null,
    val secondsLeft: Int? = null,
    val lastRead: String? = null,
    val finished: String? = null,
    val timesStarted: Int? = null,
    val pages: Int? = null,
    val words: Int? = null,
    val publisher: String? = null,
    val isbn: String? = null,
    val description: String? = null,
    val cover: Boolean = false,
) {
    val lastReadDate get() = koboDate(lastRead)
    val finishedDate get() = koboDate(finished)
    val seriesLabel
        get() = when {
            series.isNullOrEmpty() -> null
            seriesNumber.isNullOrEmpty() -> series
            else -> "$series #$seriesNumber"
        }
}

@Serializable
data class ReadingStats(
    val books: Int = 0,
    val reading: Int = 0,
    val finished: Int = 0,
    val notStarted: Int = 0,
    val secondsRead: Int = 0,
)

@Serializable
data class ReadingSummary(
    val reading: List<ReadingBook> = emptyList(),
    val finished: List<ReadingBook> = emptyList(),
    val byTime: List<ReadingBook> = emptyList(),
    val stats: ReadingStats = ReadingStats(),
    /** Books hidden from the reading lists (null from older agents). */
    val hidden: List<ReadingBook>? = null,
) {
    fun hiding(book: ReadingBook) =
        copy(reading = reading.filter { it.id != book.id }, hidden = hidden.orEmpty() + book)

    fun find(id: String): ReadingBook? = (reading + finished + byTime).firstOrNull { it.id == id }
}

@Serializable
data class Highlight(
    val text: String? = null,
    val note: String? = null,
    val created: String? = null,
    val type: String = "",
    /** Where it is in the book, 0–100 (Kobo has no page numbers for sideloaded books). */
    val position: Double? = null,
) {
    val positionLabel get() = position?.let { "${it.roundToInt()}%" }
}

@Serializable
data class BookDetail(val book: ReadingBook, val highlights: List<Highlight> = emptyList()) {
    /** Highlights as plain text, for sharing. */
    fun export(): String = buildList {
        add(book.title)
        if (!book.author.isNullOrEmpty()) add(book.author)
        add("")
        for (h in highlights) {
            h.positionLabel?.let { add("[$it]") }
            if (!h.text.isNullOrEmpty()) add("“${h.text}”")
            if (!h.note.isNullOrEmpty()) add("Note: ${h.note}")
            add("")
        }
    }.joinToString("\n")
}

/** Sending from anywhere, as the Kobo has it. */
@Serializable
data class Remote(val on: Boolean, val code: String? = null) {
    val link get() = if (on) code?.let(LinkCode::parse) else null
}

@Serializable data class BooksAnswer(val books: List<Book>)
@Serializable data class SettingsAnswer(val settings: KoboSettings)
@Serializable data class RescanAnswer(val ok: Boolean = false, val done: Boolean? = null)
@Serializable data class ErrorAnswer(val error: String)

/** The Kobo stores dates as ISO 8601, sometimes with fractions or no zone. */
fun koboDate(text: String?): Instant? {
    if (text.isNullOrEmpty()) return null
    return runCatching { OffsetDateTime.parse(text).toInstant() }
        .recoverCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC) }
        .getOrNull()
}

/** "24.3 GB", in the units phones use for storage. */
fun fileSize(bytes: Long, locale: Locale = Locale.getDefault()): String {
    var value = bytes.toDouble()
    var unit = 0
    val units = listOf("bytes", "KB", "MB", "GB", "TB")
    while (value >= 999.5 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    val number = NumberFormat.getInstance(locale).apply { maximumFractionDigits = maxOf(0, unit - 1) }.format(value)
    return "$number ${if (bytes == 1L) "byte" else units[unit]}"
}

/** "23 h" or "45 min": short enough for a quarter of a row. */
fun shortTime(seconds: Int): String =
    if (seconds >= 3600) "${(seconds / 3600.0).roundToInt()} h" else "${seconds / 60} min"

/** Without accents and case, for searching. */
fun String.folded(): String =
    java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
