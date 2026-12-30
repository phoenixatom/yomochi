package dev.yomochi.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Settings for one Kobo. They're stored on the Kobo, so they apply to
 * books sent from the app, the share sheet and the browser alike.
 */
class SettingsModel(private val home: HomeModel, val koboID: String, private val scope: CoroutineScope) {
    private val finder = home.finder
    val kobo get() = finder.kobos.find { it.id == koboID }
    /** What it's called now, and what it would be called without a name. */
    val name get() = kobo?.let(finder::name) ?: "Kobo"
    val model get() = finder.info[koboID]?.model ?: kobo?.model ?: "Kobo"

    var settings by mutableStateOf<KoboSettings?>(null)
        private set
    /** The settings as they are on the Kobo. */
    private var saved by mutableStateOf<KoboSettings?>(null)
    var hiddenBooks by mutableStateOf(emptyList<ReadingBook>())
        private set
    var hasPIN by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var link by mutableStateOf<LinkCode?>(null)
        private set
    /** Whether the Kobo's software knows about sending from anywhere. */
    var hasRemote by mutableStateOf(false)
        private set
    var isRemoteBusy by mutableStateOf(false)
        private set
    /** One change at a time, so they arrive in the order they were made. */
    private val saving = Mutex()

    val hasChanges get() = settings != saved

    private fun client() = kobo?.let(finder::client)

    /** Runs something that can fail; the message ends up in [error]. */
    private suspend fun attempt(prefix: String = "", work: suspend (KoboClient) -> Unit): Boolean {
        try {
            val client = client() ?: throw KoboError("Couldn’t reach this Kobo.")
            work(client)
            error = null
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = prefix + e.explanation
            return false
        }
    }

    suspend fun load() {
        val kobo = kobo ?: return
        link = Secrets.link(koboID)
        if (kobo.linkOnly || hasChanges) return
        attempt { client ->
            settings = client.settings()
            saved = settings
            hasPIN = finder.info[koboID]?.locked == true
            coroutineScope {
                val hidden = async { quietly { client.reading() }?.hidden.orEmpty() }
                quietly { client.remote() }?.let {
                    hasRemote = true
                    link = it.link
                    finder.updateLink(link, kobo)
                }
                hiddenBooks = hidden.await()
            }
        }
    }

    /** Changes something, and saves it right away unless it's still being typed. */
    fun change(save: Boolean = true, edit: (KoboSettings) -> KoboSettings) {
        settings = settings?.let(edit)
        if (save) scope.launch { save() }
    }

    /** Returns false if there were changes that couldn't be saved. */
    suspend fun save(): Boolean = saving.withLock {
        val changed = settings?.takeIf { it != saved } ?: return true
        attempt("Couldn’t save. ") {
            it.save(changed)
            val rename = changed.name != saved?.name
            saved = changed
            if (rename) kobo?.let { kobo -> scope.launch { finder.refresh(kobo) } }
        }
    }

    fun setRemote(on: Boolean) = scope.launch {
        isRemoteBusy = true
        attempt { client ->
            link = client.setRemote(on).link
            kobo?.let { finder.updateLink(link, it) }
        }
        isRemoteBusy = false
    }

    fun unhide(book: ReadingBook) = scope.launch {
        val remaining = hiddenBooks.filter { it.id != book.id }
        attempt {
            it.setHidden(remaining.map { it.id })
            hiddenBooks = remaining
        }
    }

    /** Stores a key or token on the Kobo. Returns an error message, or null. */
    suspend fun setSecret(field: String, value: String): String? = failure { client ->
        client.setSecret(field, value)
        val new = client.settings()
        settings = settings?.copy(googleApiKeySet = new.googleApiKeySet, hardcoverTokenSet = new.hardcoverTokenSet, providers = new.providers)
        saved = new
    }

    suspend fun savePIN(pin: String): String? = failure { client ->
        client.setPIN(pin)
        Secrets.savePIN(pin, koboID)
        hasPIN = true
        kobo?.let { finder.refresh(it) }
    }

    fun removePIN() = scope.launch {
        attempt { client ->
            client.removePIN()
            Secrets.savePIN(null, koboID)
            hasPIN = false
            kobo?.let { finder.refresh(it) }
        }
    }

    private suspend fun failure(work: suspend (KoboClient) -> Unit): String? = try {
        work(client() ?: throw KoboError("Couldn’t reach this Kobo."))
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.explanation
    }

    fun forget() {
        kobo?.let(home::forget)
    }
}
