package dev.yomochi.app

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

class YomochiApp : Application() {
    /** Shared by the app and the share sheet. */
    lateinit var finder: KoboFinder
        private set
    val home by lazy { HomeModel(finder, scope) }

    override fun onCreate() {
        super.onCreate()
        app = this
        Http.sample = SampleKobo(this)
        finder = KoboFinder(this, scope)
        scope.launch(Dispatchers.IO) { clean() }
    }

    /** Encrypted copies and shared files left behind if the app was killed. */
    private fun clean() {
        val old = System.currentTimeMillis() - 86_400_000
        temporaryFolder.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
    }

    val temporaryFolder get() = cacheDir.resolve("sending").apply { mkdirs() }

    companion object {
        lateinit var app: YomochiApp
            private set

        /** For work that outlives a screen. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}

/** What the app remembers, apart from secrets and what it can ask again. */
object Store {
    private val prefs by lazy { YomochiApp.app.getSharedPreferences("yomochi", Context.MODE_PRIVATE) }

    var kobos: List<KnownKobo>
        get() = decode("knownKobos") ?: emptyList()
        set(value) = prefs.edit { putString("knownKobos", json.encodeToString(value)) }

    var selectedKobo: String?
        get() = prefs.getString("selectedKobo", null)
        set(value) = prefs.edit { putString("selectedKobo", value) }

    /** The Kobo last chosen in the share sheet. */
    var lastKobo: String?
        get() = prefs.getString("lastKobo", null)
        set(value) = prefs.edit { putString("lastKobo", value) }

    var librarySort: String?
        get() = prefs.getString("librarySort", null)
        set(value) = prefs.edit { putString("librarySort", value) }

    /**
     * Books sent from anywhere that a Kobo hasn't collected, by name: the
     * mailbox itself doesn't know what they're called.
     */
    fun sentBooks(koboID: String): List<SentBook> = decode("sent:$koboID") ?: emptyList()

    fun saveSentBooks(books: List<SentBook>, koboID: String) = prefs.edit {
        if (books.isEmpty()) remove("sent:$koboID") else putString("sent:$koboID", json.encodeToString(books))
    }

    private inline fun <reified T> decode(key: String): T? =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }
}

@Serializable data class KnownKobo(val kobo: Kobo, val info: KoboInfo? = null)
@Serializable data class SentBook(val id: String, val name: String)
