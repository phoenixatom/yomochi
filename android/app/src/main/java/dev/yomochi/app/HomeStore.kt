package dev.yomochi.app

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Each Kobo's books and reading, kept apart by Kobo and remembered between
 * launches, so home is never empty while a Kobo wakes up.
 */
class HomeStore(private val scope: CoroutineScope) {
    @Serializable
    data class Snapshot(val books: List<Book>, val summary: ReadingSummary? = null, val updated: Long)

    sealed interface Problem {
        data object NeedsPIN : Problem
        data class Failed(val message: String) : Problem
    }

    val snapshots = mutableStateMapOf<String, Snapshot>()
    val problems = mutableStateMapOf<String, Problem>()
    /** Books in each Kobo's mailbox. */
    val waiting = mutableStateMapOf<String, List<SentBook>>()
    private val loads = HashMap<String, Job>()

    /** Shows what was there last time, until the Kobo answers. */
    suspend fun restore(id: String) {
        if (id in snapshots) return
        val saved = withContext(Dispatchers.IO) { DiskCache.value<Snapshot>(KEY, id) } ?: return
        if (id !in snapshots && id !in problems) snapshots[id] = saved
    }

    /** Loads books and reading. Calls while a load is running share it, unless
     *  something on the Kobo was just changed and it has to be a new one. */
    suspend fun load(client: KoboClient, afterChange: Boolean = false) {
        val id = client.koboID
        loads[id]?.takeIf { it.isActive }?.let {
            it.join()
            if (!afterChange) return
        }
        val load = scope.launch { fetch(client) }
        loads[id] = load
        load.join()
    }

    private suspend fun fetch(client: KoboClient) {
        val id = client.koboID
        try {
            val snapshot = coroutineScope {
                val summary = async { quietly { retrying { client.reading() } } }
                val books = retrying { client.books() }
                Snapshot(books, summary.await(), System.currentTimeMillis())
            }
            snapshots[id] = snapshot
            problems.remove(id)
            withContext(Dispatchers.IO) { DiskCache.saveValue(snapshot, KEY, id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is KoboError && e.needsPIN) {
                snapshots.remove(id)
                withContext(Dispatchers.IO) { DiskCache.removeAll(id) }
                problems[id] = Problem.NeedsPIN
            } else {
                problems[id] = Problem.Failed((e as? KoboError)?.message ?: "Couldn’t load books from this Kobo.")
            }
        }
    }

    /** Asks the mailbox what's still there. Returns true if the Kobo collected
     *  something since last time. */
    suspend fun loadWaiting(mailbox: Mailbox, id: String): Boolean {
        val before = Store.sentBooks(id)
        if (id !in waiting && before.isNotEmpty()) waiting[id] = before
        val items = try {
            mailbox.waiting().map { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        val collected = before.map { it.id }.toSet() - items.toSet()
        // Read again: more may have been sent while the mailbox answered.
        val sent = Store.sentBooks(id).filter { it.id !in collected }
        if (collected.isNotEmpty()) Store.saveSentBooks(sent, id)
        val known = sent.map { it.id }.toSet()
        waiting[id] = sent + items.filter { it !in known }.map { SentBook(it, "") }
        return collected.isNotEmpty()
    }

    fun forget(id: String) {
        waiting.remove(id)
        snapshots.remove(id)
        problems.remove(id)
        scope.launch(Dispatchers.IO) { DiskCache.removeAll(id) }
    }

    /** Takes a book out of the reading lists right away; `load` confirms it. */
    fun hide(book: ReadingBook, id: String) {
        val now = snapshots[id] ?: return
        snapshots[id] = now.copy(summary = now.summary?.hiding(book))
    }

    fun remove(book: Book, id: String) {
        val now = snapshots[id] ?: return
        snapshots[id] = now.copy(books = now.books.filter { it.name != book.name })
    }

    /** Tries again once: right after a restart the Kobo is busy importing
     *  books for a moment, and early requests can fail. */
    private suspend fun <T> retrying(request: suspend () -> T): T = try {
        request()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is KoboError && e.needsPIN) throw e
        delay(1500)
        request()
    }

    private companion object {
        const val KEY = "home"
    }
}
