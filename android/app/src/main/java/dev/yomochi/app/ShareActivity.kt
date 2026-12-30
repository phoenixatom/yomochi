package dev.yomochi.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "Yomochi" in the share sheet: pick a Kobo, and the shared files are sent to it. */
class ShareActivity : ComponentActivity() {
    private val model: ShareModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!model.isStarted) model.start(uris(intent))
        model.finish = ::finishAndRemoveTask
        setContent {
            YomochiTheme {
                FindKobos(model.finder)
                ShareScreen(model)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        SendingService.leaving()
    }

    private fun uris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
    }.filter { it.scheme == "content" } // never files of our own, by path
}

/** Kept while the phone is turned, so a send goes on. */
class ShareModel : ViewModel() {
    val finder = YomochiApp.app.finder
    var isStarted = false
        private set

    sealed interface Phase {
        data object Choosing : Phase
        data object Sending : Phase
        data object Done : Phase
        data class Failed(val message: String) : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Choosing)
        private set
    var files by mutableStateOf(emptyList<Outgoing>())
        private set
    var target by mutableStateOf<Kobo?>(null)
        private set
    /** Set when a Kobo asked for a PIN; the view shows a dialog. */
    var pinPrompt by mutableStateOf<Kobo?>(null)
    val transfers = TransferQueue()
    var finish: () -> Unit = {}
    private val last = Store.lastKobo
    private var sending: Job? = null

    /** Kobos to offer, the one used last time first. */
    val kobos get() = finder.kobos.filter { !it.isSample }.sortedBy { it.id != last }

    fun start(uris: List<Uri>) {
        isStarted = true
        YomochiApp.scope.launch {
            files = uris.mapNotNull { Outgoing.from(YomochiApp.app, it) }
            if (files.isEmpty()) phase = Phase.Failed("There’s nothing here Yomochi can send.")
        }
    }

    fun send(kobo: Kobo) {
        if (phase != Phase.Choosing) return
        target = kobo
        phase = Phase.Sending
        Store.lastKobo = kobo.id
        sending = YomochiApp.scope.launch {
            val mailbox = finder.mailboxIfAway(kobo)
            val client = finder.client(kobo)
            when {
                mailbox != null -> transfers.send(files, mailbox, kobo.id)
                client != null -> transfers.send(files, client)
                else -> {
                    phase = Phase.Failed("Couldn’t reach ${finder.name(kobo)}.")
                    return@launch
                }
            }
            if (transfers.needsPIN) {
                phase = Phase.Choosing
                pinPrompt = kobo
                return@launch
            }
            val failure = transfers.failures.firstOrNull()
            if (failure != null) {
                phase = Phase.Failed(failure)
                return@launch
            }
            phase = Phase.Done
            // Leave time to read the import hint when the Kobo can't import by itself.
            delay(if (transfers.importing == Import.UNAVAILABLE || transfers.isMailed) 4000 else 1000)
            finish()
        }
    }

    /** Checks the PIN; on success remembers it and sends. Returns an error message. */
    suspend fun unlock(kobo: Kobo, pin: String): String? {
        checkPIN(finder, kobo, pin)?.let { return it }
        send(kobo)
        return null
    }

    override fun onCleared() {
        sending?.cancel()
    }
}

@Composable
private fun ShareScreen(model: ShareModel) {
    val phase = model.phase
    val transfers = model.transfers
    val canCancel = phase == ShareModel.Phase.Choosing || (phase == ShareModel.Phase.Sending && transfers.importing == null)
    val isDone = phase is ShareModel.Phase.Failed || transfers.importing != null || phase == ShareModel.Phase.Done
    SectionScreen(
        "Send to Kobo", model.finish,
        // The books are there; no need to wait for the import.
        actions = { if (isDone) TextButton(model.finish) { Text("Done") } },
        navigationIcon = { if (canCancel) IconButton(model.finish) { SymbolIcon(R.drawable.ic_close, "Cancel") } },
    ) {
        when (phase) {
            ShareModel.Phase.Choosing -> Choices(model)
            ShareModel.Phase.Sending, ShareModel.Phase.Done -> SendingSection(model)
            is ShareModel.Phase.Failed -> {
                Section {
                    Cell {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SymbolIcon(R.drawable.ic_warning, tint = MaterialTheme.colorScheme.error)
                            Text(phase.message)
                        }
                    }
                }
                if (transfers.items.isNotEmpty()) SendingSection(model)
            }
        }
    }
    model.pinPrompt?.let { kobo ->
        PINDialog(
            "Enter PIN", "${model.finder.name(kobo)} has a PIN. You can see it under Yomochi status in the Kobo’s menu.", "Send",
            submit = { model.unlock(kobo, it) }, close = { model.pinPrompt = null },
        )
    }
}

@Composable
private fun Choices(model: ShareModel) {
    val finder = model.finder
    if (model.kobos.isEmpty()) return EmptyState(
        R.drawable.ic_wifi_find, "Looking for Kobos",
        if (finder.permissionDenied) "Yomochi needs local network access to find your Kobo." else "Make sure your Kobo is awake and on the same Wi‑Fi network.",
        Modifier.padding(top = 120.dp),
    )
    Section(if (model.files.size == 1) model.files[0].name else count(model.files.size, "file")) {
        for (kobo in model.kobos) Cell(onClick = { model.send(kobo) }, enabled = model.files.isNotEmpty()) {
            KoboRow(kobo, finder.info[kobo.id], isReachable = !finder.isAsleep(kobo), hasMailbox = finder.mailbox(kobo) != null, name = finder.name(kobo))
        }
    }
}

@Composable
private fun SendingSection(model: ShareModel) {
    val transfers = model.transfers
    val name = model.target?.let(model.finder::name).orEmpty()
    Section(
        if (model.phase == ShareModel.Phase.Done) "Sent to $name" else "Sending to $name",
        if (transfers.importing == null && transfers.isMailed) "Your Kobo collects them when its Wi‑Fi is on." else null,
    ) {
        for (item in transfers.items) Cell { TransferRow(item) }
        transfers.importing?.let { Cell { ImportNote(it) } }
    }
}

/** A Kobo with its details, as a list row. */
@Composable
private fun KoboRow(kobo: Kobo, info: KoboInfo?, isReachable: Boolean, hasMailbox: Boolean, name: String) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodyMedium
    DeviceGlyph(info?.model ?: kobo.model)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, Modifier.weight(1f, fill = false))
            if (!info?.serial.isNullOrEmpty()) Text(info.serial, style = MaterialTheme.typography.bodySmall, color = quiet)
            if (info?.locked == true) SymbolIcon(R.drawable.ic_lock, "PIN protected", Modifier.size(16.dp), quiet)
        }
        when {
            hasMailbox && (!isReachable || kobo.linkOnly) -> Text("Collects books when its Wi‑Fi is on", style = small, color = quiet)
            !isReachable -> Text("Not responding. It may be asleep.", style = small, color = quiet)
            info == null -> Text("Connecting…", style = small, color = quiet)
            else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                info.battery?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SymbolIcon(batteryIcon(it), "Battery", Modifier.size(16.dp), quiet)
                        Text("${it.level}%", style = small, color = quiet)
                    }
                }
                Text("${fileSize(info.free)} free", style = small, color = quiet)
                Text(count(info.books, "book"), style = small, color = quiet)
            }
        }
    }
}
