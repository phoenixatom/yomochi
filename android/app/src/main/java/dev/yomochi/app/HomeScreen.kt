package dev.yomochi.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

private val cardShape = RoundedCornerShape(24.dp)

/** Home: the selected Kobo, what's being read, stats, and the way into the
 *  library. Switch Kobos with the chips, or from the title once they scroll away. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(model: HomeModel, open: (Any) -> Unit) {
    val kobo = model.selected
    val scrolling = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.sendUris(it) }
    Scaffold(
        Modifier.nestedScroll(scrolling.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { HomeBarTitle(model, isCollapsed = scrolling.state.collapsedFraction > .5f) },
                subtitle = { if (kobo != null) StatusLine(model, kobo) },
                actions = {
                    if (kobo != null) IconButton({ open(SettingsRoute(kobo.id)) }) { SymbolIcon(R.drawable.ic_settings, "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrolling,
            )
        },
        floatingActionButton = {
            if (kobo != null && !model.transfers.isRunning) {
                ExtendedFloatingActionButton(
                    onClick = { pick.launch(BookName.types) },
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    SymbolIcon(R.drawable.ic_add)
                    Text("Send Books", Modifier.padding(start = 12.dp))
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (kobo == null) {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { Searching(model, open) }
        } else {
            PullToRefreshBox(model.isReloading, { model.startReload() }, Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 96.dp)
                        .animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { Home(model, kobo, open) }
            }
        }
    }
}

@Composable
private fun HomeBarTitle(model: HomeModel, isCollapsed: Boolean) {
    val kobo = model.selected
    val title = @Composable { Text(kobo?.let(model::name) ?: "Yomochi", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (!isCollapsed || model.finder.kobos.size < 2) return title()
    var isOpen by remember { mutableStateOf(false) }
    Box {
        Surface({ isOpen = true }, color = androidx.compose.ui.graphics.Color.Transparent, shape = RoundedCornerShape(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f, fill = false)) { title() }
                SymbolIcon(R.drawable.ic_arrow_drop_down, "Switch Kobo")
            }
        }
        DropdownMenu(isOpen, { isOpen = false }) {
            for (other in model.finder.kobos) DropdownMenuItem(
                { Text(model.switcherName(other)) },
                onClick = {
                    isOpen = false
                    model.select(other)
                },
                trailingIcon = if (other.id == kobo?.id) ({ SymbolIcon(R.drawable.ic_check, "Selected") }) else null,
            )
        }
    }
}

/** Battery, free space and PIN, each with an icon so it's clear what the
 *  numbers mean. */
@Composable
private fun StatusLine(model: HomeModel, kobo: Kobo) {
    val info = model.finder.info[kobo.id]
    if (kobo.linkOnly || model.finder.isAsleep(kobo) || info == null) {
        val updated = model.store.snapshots[kobo.id]?.updated
        return Text(
            when {
                kobo.linkOnly -> "Not on this Wi‑Fi"
                !model.finder.isAsleep(kobo) -> "Connecting…"
                updated == null -> "Asleep"
                else -> "Asleep · Updated ${ago(updated)}"
            },
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        info.battery?.let {
            val description = "Battery ${it.level}%${if (it.charging) ", charging" else ""}"
            Status(batteryIcon(it), "${it.level}%", Modifier.semantics(mergeDescendants = true) { contentDescription = description })
        }
        Status(R.drawable.ic_hard_drive, "${fileSize(info.free)} free")
        if (info.locked == true) Status(R.drawable.ic_lock, "PIN")
    }
}

@Composable
private fun Status(icon: Int, text: String, modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    SymbolIcon(icon, modifier = Modifier.padding(end = 4.dp).size(16.dp))
    Text(text, maxLines = 1)
}

private fun ago(time: Long): String {
    val now = System.currentTimeMillis()
    return if (now - time < DateUtils.MINUTE_IN_MILLIS) "just now"
    else DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }
}

@Composable
private fun Home(model: HomeModel, kobo: Kobo, open: (Any) -> Unit) {
    val name = model.name(kobo)
    val isAsleep = model.finder.isAsleep(kobo)
    val hasMailbox = model.finder.mailbox(kobo) != null
    if (model.finder.kobos.size > 1) Switcher(model, kobo)
    if (model.transfers.items.isNotEmpty()) {
        TransferCard(model.transfers, asleep = if (isAsleep && !hasMailbox) name else null, cancel = model::cancelSending)
    }
    model.store.waiting[kobo.id]?.takeIf { it.isNotEmpty() }?.let { WaitingCard(it) }

    val snapshot = model.store.snapshots[kobo.id]
    val problem = model.store.problems[kobo.id]
    val space = Modifier.padding(vertical = 28.dp)
    when {
        kobo.linkOnly -> MascotMessage(
            "Send from Anywhere",
            "Books you send wait online, encrypted, until $name is on Wi‑Fi. When you’re both on the same Wi‑Fi, its library and your reading show up here.",
            space, R.drawable.mascot_reading,
        )
        problem == HomeStore.Problem.NeedsPIN ->
            ActionMessage("$name Has a PIN", "Enter it to see and send books.", "Enter PIN") { model.pinPrompt = kobo }
        // While the Kobo sleeps, this is what was there last time.
        snapshot != null && snapshot.books.isEmpty() && snapshot.summary?.reading.isNullOrEmpty() -> {
            if (model.transfers.items.isEmpty() && model.store.waiting[kobo.id].isNullOrEmpty()) MascotMessage(
                "No Books Yet", "Tap Send Books, or share a book to Yomochi from Files, Chrome or any other app.", space,
            )
        }
        snapshot != null -> {
            snapshot.summary?.let { Reading(model, kobo, it, open) }
            LibraryCard(model.finder.client(kobo), snapshot) { open(LibraryRoute(kobo.id)) }
        }
        isAsleep -> MascotMessage(
            "$name Is Asleep",
            if (hasMailbox) "You can send books now. It collects them when it wakes up."
            else "Wake it up and turn on Wi‑Fi to send books and see your reading.",
            space, R.drawable.mascot_asleep, 150.dp,
        )
        problem is HomeStore.Problem.Failed -> ActionMessage("Couldn’t Load Books", problem.message, "Try Again") { model.startReload() }
        else -> Box(Modifier.fillMaxWidth().padding(top = 140.dp), Alignment.Center) { CircularProgressIndicator() }
    }
}

@Composable
private fun ActionMessage(title: String, text: String, button: String, action: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
) {
    MascotMessage(title, text, size = 150.dp)
    OutlinedButton(action) { Text(button) }
}

/** One tap to switch Kobos. The row scrolls when they don't fit. */
@Composable
private fun Switcher(model: HomeModel, selected: Kobo) = Row(
    Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    for (kobo in model.finder.kobos) FilterChip(
        kobo.id == selected.id, { model.select(kobo) }, { Text(model.switcherName(kobo)) },
        leadingIcon = { DeviceGlyph(model.finder.info[kobo.id]?.model ?: kobo.model, height = 20.dp) },
    )
}

/** A rounded card on the background, optionally opening something. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeCard(
    modifier: Modifier = Modifier,
    shape: Shape = cardShape,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.card) {
    val press = if (onClick == null) Modifier
    else Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = longClickLabel)
    Column(press.padding(16.dp), content = content)
}

@Composable
private fun Reading(model: HomeModel, kobo: Kobo, summary: ReadingSummary, open: (Any) -> Unit) {
    val client = model.finder.client(kobo)
    fun openBook(book: ReadingBook) = open(BookRoute(kobo.id, book.id, book.title))
    HomeCard(Modifier.semantics { contentDescription = "Reading Stats" }, onClick = { open(StatsRoute(kobo.id)) }) { StatsStrip(summary.stats) }

    val current = summary.reading.firstOrNull()
        ?: return HomeCard { MascotMessage("Nothing in Progress", "Send a book and it’ll be waiting on your Kobo.", image = R.drawable.mascot_reading, size = 140.dp) }
    Box(Modifier.padding(top = 12.dp)) {
        // The mascot peeks over the card from behind it, if the title leaves room.
        if (!isLargeText) Image(painterResource(R.drawable.mascot), null, Modifier.align(Alignment.TopEnd).padding(end = 20.dp).height(94.dp).offset(y = (-20).dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeTitle("Continue Reading")
            HideMenu({ model.hide(current, kobo) }) { showMenu ->
                ContinueReadingCard(client, current, onClick = { openBook(current) }, onLongClick = showMenu)
            }
        }
    }
    if (summary.reading.size > 1) {
        HomeTitle("Also Reading", Modifier.padding(top = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (book in summary.reading.drop(1)) HideMenu({ model.hide(book, kobo) }) { showMenu ->
                ShelfBook(client, book, onClick = { openBook(book) }, onLongClick = showMenu)
            }
        }
    }
}

/** Holding a book offers to hide it. */
@Composable
private fun HideMenu(hide: () -> Unit, content: @Composable (showMenu: () -> Unit) -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    content { isOpen = true }
    DropdownMenu(isOpen, { isOpen = false }) {
        DropdownMenuItem(
            { Text("Hide from Reading") },
            onClick = {
                isOpen = false
                hide()
            },
            leadingIcon = { SymbolIcon(R.drawable.ic_visibility_off) },
        )
    }
}

/** The book being read right now, big. */
@Composable
private fun ContinueReadingCard(client: KoboClient?, book: ReadingBook, onClick: () -> Unit, onLongClick: () -> Unit) =
    HomeCard(onClick = onClick, onLongClick = onLongClick, longClickLabel = "Hide from Reading") {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CoverImage(client, book.id.takeIf { book.cover }, 92.dp, elevation = 6.dp)
            Column(Modifier.weight(1f).heightIn(min = 138.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!book.author.isNullOrEmpty()) {
                    Text(book.author, Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f).heightIn(min = 12.dp))
                BookProgress(book, Modifier.padding(top = 12.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)) { append("${book.progress}%") }
                        if (book.secondsLeft != null && book.secondsLeft > 0) append(" · ${readingTime(book.secondsLeft)} left")
                    },
                    Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

@Composable
fun BookProgress(book: ReadingBook, modifier: Modifier = Modifier) =
    LinearProgressIndicator({ book.progress / 100f }, modifier.fillMaxWidth(), drawStopIndicator = {}, gapSize = 0.dp, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)

/** Another book in progress, on the shelf. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfBook(client: KoboClient?, book: ReadingBook, onClick: () -> Unit, onLongClick: () -> Unit) = Column(
    Modifier.clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Hide from Reading")
        .padding(4.dp).width(88.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    CoverImage(client, book.id.takeIf { book.cover }, 88.dp, elevation = 4.dp)
    Text(book.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    BookProgress(book)
}

/** Entry to the full library: a few covers fanned out, and the count. */
@Composable
private fun LibraryCard(client: KoboClient?, snapshot: HomeStore.Snapshot, onClick: () -> Unit) {
    // Recently read first.
    val covers = snapshot.summary?.run { (reading + finished + byTime).filter { it.cover }.distinctBy { it.id }.take(3) }.orEmpty()
    val missing = snapshot.books.count { it.inLibrary == false }
    HomeCard(Modifier.padding(top = if (snapshot.summary == null) 0.dp else 12.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.padding(end = 16.dp)) {
                covers.forEachIndexed { index, book ->
                    CoverImage(client, book.id, 40.dp, Modifier.padding(start = 18.dp * index).zIndex(-index.toFloat()), elevation = 2.dp)
                }
                if (covers.isEmpty()) Box(Modifier.size(40.dp, 60.dp), Alignment.Center) { SymbolIcon(R.drawable.ic_library_books) }
            }
            Column(Modifier.weight(1f)) {
                Text("Library", style = MaterialTheme.typography.titleMedium)
                Text(count(snapshot.books.size, "book"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (missing > 0) Text("$missing not in library yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
            }
            SymbolIcon(R.drawable.ic_chevron_right, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

fun count(n: Int, thing: String) = if (n == 1) "1 $thing" else "$n ${thing}s"

/** Reading totals in one compact row: time read, finished, reading, to read. */
@Composable
private fun StatsStrip(stats: ReadingStats) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val figures = listOf(
        shortTime(stats.secondsRead) to "Read", "${stats.finished}" to "Finished", "${stats.reading}" to "Reading", "${stats.notStarted}" to "To Read",
    )
    for (row in figures.chunked(if (isLargeText) 2 else 4)) Row(Modifier.fillMaxWidth()) {
        for ((value, label) in row) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, textAlign = TextAlign.Center)
        }
    }
}

/** Progress of books being sent, at the top of the home screen. [asleep] is
 *  the Kobo's name while it's asleep; books wait for it. */
@Composable
private fun TransferCard(queue: TransferQueue, asleep: String?, cancel: () -> Unit) = HomeCard {
    val title = when {
        !queue.isRunning -> if (queue.failures.isEmpty()) "Sent" else "Couldn’t Send"
        queue.importing == Import.RUNNING -> "Sent"
        asleep != null -> "Waiting for $asleep"
        else -> "Sending"
    }
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (queue.isRunning && queue.importing == null) TextButton(cancel) { Text("Cancel") }
        else if (!queue.isRunning && (queue.failures.isNotEmpty() || queue.importing == Import.UNAVAILABLE)) TextButton(queue::clear) { Text("Dismiss") }
    }
    if (queue.isRunning && asleep != null) {
        Text("Wake it up and your books will be sent.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    for (item in queue.items) TransferRow(item, Modifier.padding(top = 12.dp))
    queue.importing?.let { ImportNote(it, Modifier.padding(top = 12.dp)) }
}

/** Books in the mailbox that the Kobo hasn't collected yet. */
@Composable
private fun WaitingCard(books: List<SentBook>) = HomeCard {
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${count(books.size, "Book")} Waiting", style = MaterialTheme.typography.titleMedium)
        for (book in books.take(5)) {
            if (book.name.isEmpty()) Text("Sent from another device", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Text(BookName.title(book.name), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        if (books.size > 5) Text("and ${books.size - 5} more", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Your Kobo collects them when its Wi‑Fi is on. To get them right away, tap Get sent books in its menu.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ColumnScope.Searching(model: HomeModel, open: (Any) -> Unit) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    if (model.finder.permissionDenied) {
        MascotMessage("Local Network Access Is Off", "Yomochi needs local network access to find your Kobo.")
        Spacer(Modifier.height(20.dp))
        OutlinedButton({
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }) { Text("Open Settings") }
        TextButton({ links.openUri(PRIVACY_POLICY) }, Modifier.padding(top = 6.dp)) { Text("Privacy Policy") }
        return
    }
    MascotMessage("Looking for Your Kobo", "Make sure it’s awake and on the same Wi‑Fi as this phone.", image = R.drawable.mascot_reading, size = 200.dp, bounce = true)
    Spacer(Modifier.height(28.dp))
    Button({ links.openUri("https://yomochi.seastack.mv/install") }) { Text("Install Yomochi on a Kobo") }
    OutlinedButton({ open(AddRoute) }, Modifier.padding(top = 6.dp)) { Text("Add by Link Code…") }
    OutlinedButton(model::addSample, Modifier.padding(top = 6.dp)) { Text("Try a Sample Kobo") }
    TextButton({ links.openUri(PRIVACY_POLICY) }, Modifier.padding(top = 6.dp)) { Text("Privacy Policy") }
}
