package dev.yomochi.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/** A file someone picked or shared, to send to a Kobo. */
class Outgoing(val name: String, val size: Long, val open: () -> InputStream) {
    fun temporary(): File = File.createTempFile("book", null, YomochiApp.app.temporaryFolder)

    companion object {
        /** Null if the file can't be read. */
        suspend fun from(context: Context, uri: Uri): Outgoing? = withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                var name: String? = null
                var size: Long? = null
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst()) {
                        name = it.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { i -> i >= 0 }?.let(it::getString)
                        size = it.getColumnIndex(OpenableColumns.SIZE).takeIf { i -> i >= 0 && !it.isNull(i) }?.let(it::getLong)
                    }
                }
                val fileName = fileName(name ?: uri.lastPathSegment ?: "Book", resolver.getType(uri))
                val open = { resolver.openInputStream(uri) ?: throw IOException("can't open the file") }
                // The Kobo needs to know the size first, and some apps get it wrong.
                val real = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1
                val known = if (real >= 0) real else size?.takeIf { it > 0 }
                if (real >= 0 && known != null) return@runCatching Outgoing(fileName, known, open)
                val copy = File.createTempFile("book", null, YomochiApp.app.temporaryFolder)
                open().use { input -> copy.outputStream().use { input.copyTo(it) } }
                Outgoing(fileName, copy.length(), copy::inputStream)
            }.getOrNull()
        }

        /** Some apps leave out the extension, which the Kobo goes by. */
        private fun fileName(name: String, type: String?): String {
            val file = name.substringAfterLast('/')
            if (file.substringAfterLast('.', "").length in 2..5) return file
            val extension = if (type == "application/epub+zip") "epub" else MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
            return if (extension == null || extension == "bin") file else "$file.$extension"
        }
    }
}

/** The Kobo adding the sent books to its library. */
enum class Import { RUNNING, FINISHED, STARTED, UNAVAILABLE }

/**
 * Uploads files to a Kobo and tracks their progress. Two at a time: while
 * the Kobo converts one book, the next is already on its way.
 */
class TransferQueue {
    data class Item(
        val name: String,
        val progress: Double = 0.0,
        val state: State = State.Waiting,
        /** What the Kobo did, e.g. "Converted to KEPUB · Details fixed". */
        val note: String? = null,
        val id: String = UUID.randomUUID().toString(),
    )

    sealed interface State {
        data object Waiting : State
        data object Sending : State
        data object Processing : State
        data object Sent : State
        data object Skipped : State
        /** In the mailbox, for the Kobo to collect. */
        data object Mailed : State
        data class Failed(val message: String) : State
    }

    var items by mutableStateOf(emptyList<Item>())
        private set
    var isRunning by mutableStateOf(false)
        private set
    var importing by mutableStateOf<Import?>(null)
        private set
    /** Set when the Kobo asked for a PIN; the caller should ask and retry. */
    var needsPIN by mutableStateOf(false)
        private set
    /** Tells sends apart, so one that was cancelled can't end the next. */
    private var current = 0

    val failures get() = items.mapNotNull { (it.state as? State.Failed)?.message }

    /** Whether the books went to a mailbox instead of the Kobo itself. */
    val isMailed get() = items.any { it.state == State.Mailed }

    /** Lists the files as waiting, before the Kobo is ready for them. */
    fun prepare(files: List<Outgoing>) {
        current++
        items = files.map { Item(it.name) }
        importing = null
        needsPIN = false
        isRunning = true
    }

    /** Runs a send, and lets it go on for a while when the app is left. */
    private suspend fun running(files: List<Outgoing>, work: suspend (List<Pair<Outgoing, String>>) -> Unit) {
        prepare(files)
        val run = current
        SendingService.begin()
        try {
            work(files.zip(items.map { it.id }))
        } finally {
            if (run == current) isRunning = false
            SendingService.end()
        }
    }

    suspend fun send(files: List<Outgoing>, client: KoboClient) = running(files) { queue ->
        coroutineScope {
            val slots = Semaphore(2)
            for ((file, id) in queue) {
                slots.acquire()
                if (needsPIN) break
                launch {
                    try {
                        send(file, id, client)
                    } finally {
                        slots.release()
                    }
                }
            }
        }
        if (items.any { it.state == State.Sent }) {
            importing = Import.RUNNING
            importing = client.rescan()
        }
    }

    /** Leaves files in a Kobo's mailbox. It collects them when it's online. */
    suspend fun send(files: List<Outgoing>, mailbox: Mailbox, koboID: String) = running(files) { queue ->
        for ((file, id) in queue) {
            update(id) { it.copy(state = State.Sending) }
            attempt(id) {
                val sent = mailbox.send(file, progress(id))
                Store.saveSentBooks(Store.sentBooks(koboID) + SentBook(sent, file.name), koboID)
                update(id) { it.copy(progress = 1.0, state = State.Mailed) }
            }
        }
    }

    private suspend fun send(file: Outgoing, id: String, client: KoboClient) {
        update(id) { it.copy(state = State.Sending) }
        attempt(id) {
            val result = client.upload(file, progress(id))
            update(id) {
                it.copy(name = result.name, progress = 1.0, state = if (result.skipped == true) State.Skipped else State.Sent, note = result.note)
            }
        }
    }

    private suspend fun attempt(id: String, work: suspend () -> Unit) = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is KoboError && e.needsPIN) needsPIN = true
        update(id) { it.copy(state = State.Failed(e.explanation)) }
    }

    private fun update(id: String, change: (Item) -> Item) {
        items = items.map { if (it.id == id) change(it) else it }
    }

    private fun progress(id: String): (Double) -> Unit {
        var told = 0.0
        return { fraction ->
            if (fraction >= 1 || fraction - told >= 0.01) {
                told = fraction
                YomochiApp.scope.launch(Dispatchers.Main) {
                    update(id) {
                        when {
                            it.state != State.Sending -> it
                            // Everything's sent; the Kobo is converting or looking up details.
                            fraction >= 1 -> it.copy(progress = 1.0, state = State.Processing)
                            else -> it.copy(progress = fraction)
                        }
                    }
                }
            }
        }
    }

    fun clear() {
        current++
        items = emptyList()
        importing = null
        isRunning = false
    }
}
