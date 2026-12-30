package dev.yomochi.app

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class LibrarySort(val label: String) {
    RECENT("Recently Added"), TITLE("Title"), AUTHOR("Author");

    fun sorted(books: List<Book>): List<Book> = when (this) {
        RECENT -> books.sortedByDescending { it.mtime }
        TITLE -> books.sortedWith(compareBy(KoboFinder.naturalOrder) { it.displayTitle })
        AUTHOR -> books.sortedWith(compareBy(KoboFinder.naturalOrder) { it.author.orEmpty() })
    }
}

fun List<Book>.matching(query: String): List<Book> {
    val words = query.trim().folded()
    return if (words.isEmpty()) this else filter { words in it.displayTitle.folded() || words in it.author.orEmpty().folded() }
}

/** Every book on the Kobo: search, open details, swipe or hold to delete. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibraryScreen(model: HomeModel, koboID: String, openBook: (String, String) -> Unit, close: () -> Unit) {
    val kobo = model.finder.kobos.find { it.id == koboID }
    val books = model.store.snapshots[koboID]?.books.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.entries.find { it.name == Store.librarySort } ?: LibrarySort.RECENT) }
    var deleting by remember { mutableStateOf<Book?>(null) }
    val shown = remember(books, query, sort) { sort.sorted(books.matching(query)) }
    val client = kobo?.let(model.finder::client)
    val list = rememberLazyListState()
    LaunchedEffect(sort) { list.scrollToItem(0) }

    Scaffold(
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                TopAppBar(
                    title = { Text("Library") },
                    subtitle = { if (kobo != null) Text(model.name(kobo), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { BackButton(close) },
                    actions = {
                        SortMenu(sort) {
                            sort = it
                            Store.librarySort = it.name
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
                if (books.isNotEmpty()) SearchField(query) { query = it }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        PullToRefreshBox(model.isReloading, { model.startReload() }, Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) {
            LazyColumn(
                Modifier.fillMaxSize(), list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (books.isEmpty()) item {
                    EmptyState(R.drawable.ic_library_books, "No Books", "Books you send will appear here.", Modifier.fillParentMaxSize(.8f))
                } else if (shown.isEmpty()) item {
                    EmptyState(R.drawable.ic_search, "No Results for “${query.trim()}”", "Check the spelling or try a new search.", Modifier.fillMaxWidth())
                }
                itemsIndexed(shown, key = { _, book -> book.name }) { index, book ->
                    LibraryRow(
                        client, book, rowShape(index, shown.size), Modifier.animateItem(),
                        open = if (book.id != null && book.inLibrary == true) ({ openBook(book.id, book.displayTitle) }) else null,
                        delete = { deleting = book },
                    )
                }
                if (books.any { it.inLibrary == false }) item {
                    Text(BookName.IMPORT_HINT, Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    deleting?.let { book ->
        ConfirmDialog(
            "Delete “${book.displayTitle}”?", "It will be removed from ${kobo?.let(model::name) ?: "this Kobo"}. This can’t be undone.", "Delete",
            confirm = { if (kobo != null) model.delete(book, kobo) }, close = { deleting = null },
        )
    }
}

@Composable
private fun SortMenu(sort: LibrarySort, change: (LibrarySort) -> Unit) = Box {
    var isOpen by remember { mutableStateOf(false) }
    IconButton({ isOpen = true }) { SymbolIcon(R.drawable.ic_swap_vert, "Sort") }
    DropdownMenu(isOpen, { isOpen = false }) {
        for (option in LibrarySort.entries) DropdownMenuItem(
            { Text(option.label) },
            onClick = {
                isOpen = false
                change(option)
            },
            trailingIcon = if (option == sort) ({ SymbolIcon(R.drawable.ic_check, "Selected") }) else null,
        )
    }
}

@Composable
private fun SearchField(query: String, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    TextField(
        query, change, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        placeholder = { Text("Search Books") },
        leadingIcon = { SymbolIcon(R.drawable.ic_search) },
        trailingIcon = if (query.isEmpty()) null else ({ IconButton({ change("") }) { SymbolIcon(R.drawable.ic_close, "Clear") } }),
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

@Composable
private fun LibraryRow(client: KoboClient?, book: Book, shape: Shape, modifier: Modifier, open: (() -> Unit)?, delete: () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    var isMenuOpen by remember { mutableStateOf(false) }
    SwipeToDismissBox(
        state,
        backgroundContent = {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp), Alignment.CenterEnd) {
                SymbolIcon(R.drawable.ic_delete, tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
        modifier.clip(shape).semantics { customActions = listOf(CustomAccessibilityAction("Delete") { delete(); true }) },
        enableDismissFromStartToEnd = false,
        onDismiss = {
            // The row stays until it's confirmed.
            if (it == SwipeToDismissBoxValue.EndToStart) delete()
            scope.launch { state.reset() }
        },
    ) {
        Surface(color = MaterialTheme.colorScheme.card, shape = shape) {
            Row(
                Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "Delete", onLongClick = { isMenuOpen = true }, onClick = { open?.invoke() })
                    .padding(16.dp, 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(client, book.id.takeIf { book.cover == true }, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(book.displayTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(book.details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (isLargeText) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (book.inLibrary == false) Text("Not in library yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            DropdownMenu(isMenuOpen, { isMenuOpen = false }) {
                DropdownMenuItem(
                    { Text("Delete") },
                    onClick = {
                        isMenuOpen = false
                        delete()
                    },
                    leadingIcon = { SymbolIcon(R.drawable.ic_delete) },
                )
            }
        }
    }
}
