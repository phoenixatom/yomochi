package dev.yomochi.app

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A screen of sections with a plain bar on top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SectionScreen(
    title: String,
    close: () -> Unit,
    actions: @Composable () -> Unit = {},
    navigationIcon: @Composable () -> Unit = { BackButton(close) },
    content: @Composable () -> Unit,
) {
    val scrolling = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scrolling.nestedScrollConnection),
        topBar = {
            TopAppBar(
                { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = navigationIcon, actions = { actions() },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrolling,
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) { content() }
    }
}

private fun date(time: Instant) = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(time.atZone(ZoneId.systemDefault()))
private fun dateAndTime(time: Instant) =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(time.atZone(ZoneId.systemDefault()))

/** Everything the Kobo knows about one book, with its highlights and notes. */
@Composable
fun BookScreen(model: HomeModel, route: BookRoute, close: () -> Unit) {
    val kobo = model.finder.kobos.find { it.id == route.kobo }
    val client = kobo?.let(model.finder::client)
    // What's already known from the list; the rest is loaded.
    val known = model.store.snapshots[route.kobo]?.summary?.find(route.id)
    var detail by remember { mutableStateOf<BookDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(client) {
        if (client == null) {
            if (detail == null) error = "Couldn’t reach this Kobo."
            return@LaunchedEffect
        }
        val key = "book:${route.id}"
        if (detail == null) detail = withContext(Dispatchers.IO) { DiskCache.value(key, client.koboID) }
        try {
            val loaded = client.book(route.id)
            detail = loaded
            error = null
            withContext(Dispatchers.IO) { DiskCache.saveValue(loaded, key, client.koboID) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // What was there last time is still worth showing.
            if (detail == null) error = e.explanation
        }
    }
    val context = LocalContext.current
    val shown = detail
    SectionScreen(
        shown?.book?.title ?: route.title, close,
        actions = {
            if (shown != null && shown.highlights.isNotEmpty()) IconButton({
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, shown.book.title).putExtra(Intent.EXTRA_TEXT, shown.export())
                context.startActivity(Intent.createChooser(send, null))
            }) { SymbolIcon(R.drawable.ic_share, "Share Highlights") }
        },
    ) {
        val book = shown?.book ?: known
        if (book != null) {
            BookHeader(client, book)
            ProgressSection(book)
        }
        when {
            shown != null -> {
                if (!shown.book.description.isNullOrEmpty()) AboutSection(shown.book.description)
                DetailsSection(shown.book)
                HighlightsSection(shown.highlights)
            }
            error != null -> EmptyState(R.drawable.ic_menu_book, "Couldn’t Load Book", error!!)
            else -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun BookHeader(client: KoboClient?, book: ReadingBook) = Section {
    Cell(padding = PaddingValues(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CoverImage(client, book.id.takeIf { book.cover }, 90.dp)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleLarge)
                if (!book.author.isNullOrEmpty()) Text(book.author, color = MaterialTheme.colorScheme.onSurfaceVariant)
                book.seriesLabel?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun ProgressSection(book: ReadingBook) = Section("Reading") {
    Cell {
        BookProgress(book)
        Text(
            when (book.status) { 2 -> "Finished"; 0 -> "Not started"; else -> "${book.progress}% read" },
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if ((book.secondsRead ?: 0) > 0) ValueCell("Time Reading", readingTime(book.secondsRead!!))
    if ((book.secondsLeft ?: 0) > 0) ValueCell("Time Left", readingTime(book.secondsLeft!!))
    book.lastReadDate?.let { ValueCell("Last Read", dateAndTime(it)) }
    book.finishedDate?.let { ValueCell("Finished", date(it)) }
    if ((book.timesStarted ?: 0) > 1) ValueCell("Times Started", "${book.timesStarted}")
}

@Composable
private fun AboutSection(text: String) = Section("About") {
    var isExpanded by rememberSaveable { mutableStateOf(false) }
    Cell {
        Text(text, maxLines = if (isExpanded) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis)
        if (!isExpanded && text.length > 300) TextButton({ isExpanded = true }, contentPadding = PaddingValues(0.dp)) { Text("More") }
    }
}

@Composable
private fun DetailsSection(book: ReadingBook) {
    val rows = listOf(
        "Pages" to (book.pages?.takeIf { it > 0 }?.toString().orEmpty()),
        "Words" to (book.words?.takeIf { it > 0 }?.let { NumberFormat.getInstance().format(it) }.orEmpty()),
        "Publisher" to book.publisher.orEmpty(),
        "ISBN" to book.isbn.orEmpty(),
    ).filter { it.second.isNotEmpty() }
    if (rows.isNotEmpty()) Section("Details") { for ((label, value) in rows) ValueCell(label, value) }
}

@Composable
private fun HighlightsSection(highlights: List<Highlight>) = Section(if (highlights.isEmpty()) "Highlights" else "Highlights (${highlights.size})") {
    if (highlights.isEmpty()) Cell {
        Text("Highlights and notes you make on the Kobo appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    highlights.forEachIndexed { index, highlight ->
        // Show where we are only when it changes, like a running header.
        HighlightRow(highlight, highlight.positionLabel.takeIf { index == 0 || highlights[index - 1].positionLabel != it })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HighlightRow(highlight: Highlight, position: String?) {
    var isMenuOpen by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Cell(Modifier.combinedClickable(onLongClickLabel = "Copy", onLongClick = { isMenuOpen = true }, onClick = {})) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (position != null) Text(
                position, Modifier.semantics { contentDescription = "$position through the book" },
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!highlight.text.isNullOrEmpty()) Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.fillMaxHeight().width(3.dp).background(highlightYellow, CircleShape))
                Text(highlight.text, Modifier.padding(start = 10.dp))
            }
            if (!highlight.note.isNullOrEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SymbolIcon(R.drawable.ic_sticky_note_2, "Note", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                Text(highlight.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(isMenuOpen, { isMenuOpen = false }) {
            DropdownMenuItem(
                { Text("Copy") },
                onClick = {
                    isMenuOpen = false
                    val text = listOfNotNull(highlight.text, highlight.note).filter { it.isNotEmpty() }.joinToString("\n\n")
                    scope.launch { clipboard.setClipEntry(ClipData.newPlainText("Highlight", text).toClipEntry()) }
                },
                leadingIcon = { SymbolIcon(R.drawable.ic_content_copy) },
            )
        }
    }
}

private val highlightYellow = Color(0xFFF2C230)

/** Reading totals for one Kobo. */
@Composable
fun StatsScreen(model: HomeModel, koboID: String, openBook: (String, String) -> Unit, close: () -> Unit) {
    val kobo = model.finder.kobos.find { it.id == koboID }
    val summary = model.store.snapshots[koboID]?.summary
    val client = kobo?.let(model.finder::client)
    SectionScreen("Reading Stats", close) {
        if (summary == null) return@SectionScreen
        Section(footer = "From ${kobo?.let(model::name) ?: "your Kobo"}’s own reading records.") {
            ValueCell("Time Reading", readingTime(summary.stats.secondsRead))
            ValueCell("Finished", "${summary.stats.finished}")
            ValueCell("Reading", "${summary.stats.reading}")
            ValueCell("Not Started", "${summary.stats.notStarted}")
        }
        if (summary.byTime.isNotEmpty()) Section("Most Time Spent") {
            for (book in summary.byTime) StatsBook(client, book, readingTime(book.secondsRead ?: 0), openBook)
        }
        if (summary.finished.isNotEmpty()) Section("Finished") {
            for (book in summary.finished) StatsBook(client, book, book.finishedDate?.let(::date).orEmpty(), openBook)
        }
    }
}

@Composable
private fun StatsBook(client: KoboClient?, book: ReadingBook, detail: String, openBook: (String, String) -> Unit) = Cell(onClick = { openBook(book.id, book.title) }) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CoverImage(client, book.id.takeIf { book.cover }, 30.dp)
        TitleAndAuthor(book.title, book.author, Modifier.weight(1f))
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
