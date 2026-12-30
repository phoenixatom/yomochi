package dev.yomochi.app

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the home screen and the screens it opens work with. Lives as long as
 *  the app, so a send goes on when its screen is closed. */
class HomeModel(val finder: KoboFinder, private val scope: CoroutineScope) {
    val transfers = TransferQueue()
    val store = HomeStore(scope)

    private var selectedID by mutableStateOf(Store.selectedKobo)
    val selected: Kobo? get() = finder.kobos.find { it.id == selectedID } ?: finder.kobos.firstOrNull()

    var alert by mutableStateOf<String?>(null)
    /** The Kobo that asked for a PIN, and the files to send once it's entered. */
    var pinPrompt by mutableStateOf<Kobo?>(null)
    private var pendingFiles = emptyList<Outgoing>()
    var showsSettings = false
    var isReloading by mutableStateOf(false)
        private set
    private var sending: Job? = null

    fun select(kobo: Kobo) {
        selectedID = kobo.id
        Store.selectedKobo = kobo.id
    }

    fun name(kobo: Kobo) = finder.name(kobo)

    /** The Kobo's name, plus the end of its serial if two share a name. */
    fun switcherName(kobo: Kobo): String {
        val title = name(kobo)
        val serial = finder.info[kobo.id]?.serial.orEmpty()
        return if (serial.isNotEmpty() && finder.kobos.count { name(it) == title } > 1) "$title $serial" else title
    }

    fun add(link: LinkCode, name: String) = select(finder.add(link, name))
    fun addSample() = select(finder.addSample())

    fun forget(kobo: Kobo) {
        store.forget(kobo.id)
        finder.forget(kobo)
    }

    /** Loads when a Kobo is selected, wakes up, or the app comes back, and
     *  then follows its mailbox while it's on screen. */
    suspend fun follow(kobo: Kobo) {
        store.restore(kobo.id)
        loadBooks()
        while (coroutineContext.isActive) {
            checkMailbox(kobo)
            // An awake Kobo is probably collecting them right now.
            do delay(if (finder.isAsleep(kobo) || kobo.linkOnly) 20_000 else 4_000) while (store.waiting[kobo.id].isNullOrEmpty())
        }
    }

    /** Looks at what's still waiting; books that were collected are in the library now. */
    private suspend fun checkMailbox(kobo: Kobo) {
        val mailbox = finder.mailbox(kobo) ?: return
        if (store.loadWaiting(mailbox, kobo.id) && !finder.isAsleep(kobo)) loadBooks(afterChange = true)
    }

    suspend fun reload() {
        isReloading = true
        try {
            finder.refreshAll()
            loadBooks()
            selected?.let { checkMailbox(it) }
        } finally {
            isReloading = false
        }
    }

    fun startReload() = scope.launch { reload() }

    private var settings: SettingsModel? = null

    /** The settings screen and Details Sources share one. */
    fun settings(koboID: String): SettingsModel =
        settings?.takeIf { it.koboID == koboID } ?: SettingsModel(this, koboID, scope).also { settings = it }

    fun settingsClosed() {
        settings = null
        scope.launch { loadBooks(afterChange = true) }
    }

    private suspend fun loadBooks(afterChange: Boolean = false) {
        val kobo = selected ?: return
        val client = finder.client(kobo) ?: return
        if (finder.isAsleep(kobo)) return
        store.load(client, afterChange)
        // An error means its software doesn't have it yet, or it needs the PIN.
        quietly { client.remote() }?.let { finder.updateLink(it.link, kobo) }
        if (store.problems[kobo.id] == HomeStore.Problem.NeedsPIN && !showsSettings) pinPrompt = kobo
    }

    /** Checks a PIN against the Kobo; on success remembers it, reloads, and
     *  resumes a send that was waiting for it. Returns an error message. */
    suspend fun unlock(kobo: Kobo, pin: String): String? {
        checkPIN(finder, kobo, pin)?.let { return it }
        scope.launch {
            loadBooks()
            val files = pendingFiles
            pendingFiles = emptyList()
            if (files.isNotEmpty()) send(files)
        }
        return null
    }

    fun sendUris(uris: List<Uri>) = scope.launch {
        val files = uris.mapNotNull { Outgoing.from(YomochiApp.app, it) }
        if (files.size < uris.size) alert = "Couldn’t open ${if (uris.size == 1) "that file" else "some of the files"}."
        send(files)
    }

    /** Sends files to the selected Kobo. If it can't be reached, they go to its
     *  mailbox, or wait here until it wakes up when it doesn't have one. */
    private fun send(files: List<Outgoing>) {
        val kobo = selected ?: return
        if (files.isEmpty()) return
        transfers.prepare(files)
        sending = scope.launch {
            val mailbox = finder.mailboxIfAway(kobo)
            if (mailbox != null) {
                transfers.send(files, mailbox, kobo.id)
                store.loadWaiting(mailbox, kobo.id)
                if (transfers.failures.isEmpty()) transfers.clear()
                return@launch
            }
            finder.waitUntilAwake(kobo)
            val client = finder.client(kobo) ?: return@launch
            transfers.send(files, client)
            if (transfers.needsPIN) {
                transfers.clear()
                pendingFiles = files
                pinPrompt = kobo
                return@launch
            }
            store.load(client, afterChange = true)
            finder.refresh(kobo)

            // A successful send is confirmed briefly, then gets out of the way.
            // Failures, and books to import by hand, stay until dismissed.
            if (transfers.failures.isNotEmpty() || transfers.importing == Import.UNAVAILABLE) return@launch
            delay(3000)
            transfers.clear()
        }
    }

    fun cancelSending() {
        sending?.cancel()
        transfers.clear()
    }

    /** Hides a book from the reading lists on this Kobo (it isn't deleted;
     *  bring it back in Settings). */
    fun hide(book: ReadingBook, kobo: Kobo) = scope.launch {
        val client = finder.client(kobo) ?: return@launch
        try {
            // From the Kobo itself, so a hide made elsewhere isn't undone.
            val hidden = client.settings().hidden.orEmpty()
            client.setHidden(hidden + book.id)
            store.hide(book, kobo.id)
            store.load(client, afterChange = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            alert = if (finder.isAsleep(kobo)) "${name(kobo)} is asleep. Wake it up to hide books." else e.explanation
        }
    }

    fun delete(book: Book, kobo: Kobo) = scope.launch {
        val client = finder.client(kobo) ?: return@launch
        try {
            client.delete(book.name)
            store.remove(book, kobo.id)
            client.rescan()
            store.load(client, afterChange = true)
            finder.refresh(kobo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            alert = "Couldn’t delete “${book.displayTitle}”. ${e.explanation}"
        }
    }
}

/** Tries a PIN, and remembers it if it's right. Returns an error message. */
suspend fun checkPIN(finder: KoboFinder, kobo: Kobo, pin: String): String? {
    val client = finder.client(kobo) ?: return "Couldn’t reach this Kobo."
    try {
        client.copy(pin = pin).books()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return if (e is KoboError && e.needsPIN) "That PIN isn’t right." else e.explanation
    }
    Secrets.savePIN(pin, kobo.id)
    return null
}

/** Null instead of an error. */
suspend fun <T> quietly(request: suspend () -> T): T? = try {
    request()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
