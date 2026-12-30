package dev.yomochi.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.icu.text.RuleBasedCollator
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Browses the local network for Kobos advertising `_yomochi._tcp` and keeps
 * their details (battery, storage…) up to date. Remembers Kobos it has seen,
 * so they're there right away next time, before they're found again.
 *
 * Everything here runs on the main thread.
 */
class KoboFinder(private val context: Context, private val scope: CoroutineScope) {
    var kobos by mutableStateOf(emptyList<Kobo>())
        private set
    val info = mutableStateMapOf<String, KoboInfo>()
    /** Kobos that didn't answer, e.g. asleep. */
    val unreachable = mutableStateListOf<String>()
    var permissionDenied by mutableStateOf(false)
    /** Goes up when a link code is added, changed or removed. */
    private var links by mutableStateOf(0)

    private val refreshes = HashMap<String, Job>()
    private val nsd by lazy { context.getSystemService(NsdManager::class.java) }
    private var discovery: Discovery? = null
    private var users = 0
    /** One at a time: older Androids refuse to look up two services at once. */
    private val resolving = Mutex()
    private val lookedUp = HashMap<String, Long>()

    init {
        val known = Store.kobos
        kobos = known.map { it.kobo }
        known.forEach { if (it.info != null) info[it.kobo.id] = it.info }
    }

    private fun remember() {
        Store.kobos = kobos.map { KnownKobo(it, info[it.id]) }
    }

    /** Forgets a Kobo that's no longer around. It comes back if it's found again. */
    fun forget(kobo: Kobo) {
        kobos = kobos.filter { it.id != kobo.id }
        info.remove(kobo.id)
        unreachable.remove(kobo.id)
        Secrets.savePIN(null, kobo.id)
        Secrets.saveLink(null, kobo.id)
        links++
        Store.saveSentBooks(emptyList(), kobo.id)
        remember()
    }

    /** Adds a Kobo by its link code. Returns the one that already has it, if any. */
    fun add(link: LinkCode, name: String): Kobo {
        kobos.find { Secrets.link(it.id) == link }?.let { return it }
        val kobo = Kobo(id = "link:${link.box}", model = name, linkOnly = true)
        Secrets.saveLink(link, kobo.id)
        links++
        insert(kobo)
        return kobo
    }

    fun addSample(): Kobo {
        val sample = Kobo(id = SampleKobo.ID, model = SampleKobo.ID, address = SampleKobo.ADDRESS)
        if (kobos.none { it.isSample }) insert(sample)
        scope.launch { refresh(sample) }
        return sample
    }

    private fun insert(kobo: Kobo) {
        kobos = (kobos.filter { it.id != kobo.id } + kobo).sortedWith { a, b -> naturalOrder.compare(a.id, b.id) }
        remember()
    }

    /** Keeps a Kobo's link code up to date with the Kobo itself, and replaces
     *  an entry that was added by that code. */
    fun updateLink(link: LinkCode?, kobo: Kobo) {
        if (Secrets.link(kobo.id) != link) {
            Secrets.saveLink(link, kobo.id)
            links++
        }
        val other = kobos.find { link != null && it.linkOnly && it.id == "link:${link.box}" } ?: return
        Store.saveSentBooks(Store.sentBooks(kobo.id) + Store.sentBooks(other.id), kobo.id)
        forget(other)
    }

    /** The Kobo's mailbox, if it can be sent books from anywhere. */
    fun mailbox(kobo: Kobo): Mailbox? {
        links // so that views follow changes
        return Secrets.link(kobo.id)?.let { Mailbox(it) }
    }

    /** The mailbox, if that's the way to reach the Kobo now: it's asleep, or
     *  it isn't on this Wi‑Fi. */
    suspend fun mailboxIfAway(kobo: Kobo): Mailbox? {
        val mailbox = mailbox(kobo) ?: return null
        if (kobo.linkOnly) return mailbox
        refresh(kobo)
        return if (isAsleep(kobo)) mailbox else null
    }

    fun isAsleep(kobo: Kobo) = kobo.id in unreachable

    /** The name set in Settings, or the model. */
    fun name(kobo: Kobo): String {
        val info = info[kobo.id]
        return info?.displayName?.ifEmpty { null } ?: info?.model ?: kobo.model
    }

    fun client(kobo: Kobo): KoboClient? {
        val now = kobos.find { it.id == kobo.id } ?: kobo
        if (now.linkOnly || now.address == null) return null
        return KoboClient(now.id, now.address, Secrets.pin(now.id))
    }

    /** Since Android 17, looking around the network needs a permission. */
    fun hasPermission() = Build.VERSION.SDK_INT < 37 ||
        context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    /** Looks for Kobos while a screen that needs them is showing. */
    suspend fun search() {
        users++
        try {
            start()
            // Kobos we know: try them where they were last time.
            refreshAll()
            watchSleeping()
        } finally {
            if (--users == 0) stop()
        }
    }

    /** Returns once the Kobo answers. */
    suspend fun waitUntilAwake(kobo: Kobo) {
        while (true) {
            refresh(kobo)
            if (!isAsleep(kobo)) return
            delay(2000)
        }
    }

    /** While the app is open, notices sleeping Kobos waking up. */
    private suspend fun watchSleeping(): Nothing {
        while (true) {
            delay(3000)
            coroutineScope { kobos.filter(::isAsleep).forEach { launch { refresh(it) } } }
        }
    }

    suspend fun refreshAll() = coroutineScope { kobos.forEach { launch { refresh(it) } } }

    /** Asks a Kobo for its details. Calls while one is running share it. */
    suspend fun refresh(kobo: Kobo) {
        if (kobo.linkOnly) return
        val running = refreshes[kobo.id]?.takeIf { it.isActive } ?: scope.launch { fetchInfo(kobo.id) }.also { refreshes[kobo.id] = it }
        running.join()
    }

    private suspend fun fetchInfo(id: String) {
        val kobo = kobos.find { it.id == id } ?: return
        try {
            val new = client(kobo)?.info() ?: throw IOException("no address")
            // A remembered address can belong to another Kobo by now.
            if (new.name.replace('.', '-') != id) throw IOException("another Kobo")
            if (kobos.none { it.id == id }) return // forgotten meanwhile
            if (info[id] != new) {
                info[id] = new
                remember()
            }
            unreachable.remove(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (kobos.any { it.id == id } && id !in unreachable) unreachable.add(id)
            // It may have a new address.
            discovery?.services?.get(id)?.let { lookUp(it) }
        }
    }

    // Discovery

    private inner class Discovery : NsdManager.DiscoveryListener {
        val services = HashMap<String, NsdServiceInfo>()

        override fun onServiceFound(service: NsdServiceInfo) = onMain {
            services[service.serviceName] = service
            lookedUp.remove(service.serviceName)
            lookUp(service)
        }

        // Known Kobos stay when they're not announced: they're usually asleep.
        override fun onServiceLost(service: NsdServiceInfo) = onMain { services.remove(service.serviceName) }

        override fun onStartDiscoveryFailed(type: String, error: Int) = onMain {
            discovery = null
            delay(2000)
            start()
        }

        override fun onStopDiscoveryFailed(type: String, error: Int) {}
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}

        private fun onMain(work: suspend () -> Unit) {
            scope.launch { if (discovery === this@Discovery) work() }
        }
    }

    private fun start() {
        permissionDenied = !hasPermission()
        if (discovery != null || users == 0 || permissionDenied) return
        val new = Discovery()
        discovery = new
        nsd.discoverServices("_yomochi._tcp", NsdManager.PROTOCOL_DNS_SD, new)
    }

    private fun stop() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
    }

    /** After the permission was given or refused. */
    suspend fun permissionChanged() {
        start()
        refreshAll()
    }

    /** Finds out where a Kobo is, now and then while it doesn't answer. */
    private fun lookUp(service: NsdServiceInfo) {
        val now = System.currentTimeMillis()
        if (now - (lookedUp[service.serviceName] ?: 0) < 10_000) return
        lookedUp[service.serviceName] = now
        scope.launch {
            val found = resolving.withLock { withTimeoutOrNull(10_000) { resolve(service) } } ?: return@launch
            val previous = kobos.find { it.id == found.id }
            if (previous != found) insert(found)
            if (previous?.address != found.address || isAsleep(found) || info[found.id] == null) refresh(found)
        }
    }

    @Suppress("DEPRECATION") // The replacement needs Android 14.
    private suspend fun resolve(service: NsdServiceInfo): Kobo? = suspendCancellableCoroutine { continuation ->
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onResolveFailed(service: NsdServiceInfo, error: Int) = finish(null)

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                fun text(key: String) = resolved.attributes[key]?.decodeToString()?.ifEmpty { null }
                val ip = text("ip") ?: addresses(resolved).firstOrNull { it is Inet4Address }?.hostAddress
                val port = text("port") ?: resolved.port.toString()
                val name = service.serviceName
                finish(Kobo(name, text("model") ?: name, ip?.let { "http://$it:$port" }))
            }

            private fun finish(kobo: Kobo?) {
                if (continuation.isActive) continuation.resume(kobo)
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun addresses(service: NsdServiceInfo) =
        if (Build.VERSION.SDK_INT >= 34) service.hostAddresses else listOfNotNull(service.host)

    companion object {
        /** "Kobo 2" before "Kobo 10", ignoring case. */
        val naturalOrder: Comparator<String> by lazy {
            val collator = android.icu.text.Collator.getInstance()
            (collator as? RuleBasedCollator)?.numericCollation = true
            Comparator { a, b -> collator.compare(a, b) }
        }
    }
}
