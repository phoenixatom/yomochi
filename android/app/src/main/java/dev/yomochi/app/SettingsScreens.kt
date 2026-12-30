package dev.yomochi.app

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

const val PRIVACY_POLICY = "https://yomochi.seastack.mv/privacy"

@Composable
fun SettingsScreen(model: SettingsModel, openSources: () -> Unit, openAdd: () -> Unit, close: () -> Unit) {
    val kobo = model.kobo
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    var pinTitle by remember { mutableStateOf<String?>(null) }
    var isRemovingPIN by remember { mutableStateOf(false) }
    var isForgetting by remember { mutableStateOf(false) }
    var leavesAnyway by remember { mutableStateOf(false) }
    LaunchedEffect(model) { model.load() }

    // Saves a name that's still being typed. If it can't be saved the screen
    // stays, to show why; going back once more leaves anyway.
    fun leave() {
        scope.launch {
            if (leavesAnyway || model.save()) close() else leavesAnyway = true
        }
    }
    BackHandler(enabled = model.hasChanges && !leavesAnyway) { leave() }

    val title = model.name
    SectionScreen(title, close = { if (model.hasChanges) leave() else close() }) {
        if (kobo == null) return@SectionScreen
        val settings = model.settings
        model.error?.let {
            Section {
                Cell {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SymbolIcon(R.drawable.ic_warning, tint = MaterialTheme.colorScheme.error)
                        Text(it)
                    }
                }
            }
        }
        if (settings != null) {
            NameSection(model, settings)
            Section(
                "When Books Arrive",
                "KEPUB is Kobo’s own format: faster page turns and reading stats. Fix Missing Details looks up the title, author and cover when a book’s own details are missing or messy, which sends the title and author to the sources you choose.",
            ) {
                SwitchCell("Convert to KEPUB", settings.kepub) { on -> model.change { it.copy(kepub = on) } }
                SwitchCell("Fix Missing Details", settings.metadata) { on -> model.change { it.copy(metadata = on) } }
                if (settings.metadata) ValueCell("Details Sources", settings.providers.find { it.enabled }?.name ?: "None", openSources)
                SwitchCell("Rename as Author – Title", settings.cleanNames) { on -> model.change { it.copy(cleanNames = on) } }
            }
            if (model.hasRemote && !kobo.isSample) RemoteSection(model)
            if (model.hiddenBooks.isNotEmpty()) HiddenSection(model)
            if (!kobo.isSample) PINSection(model, set = { pinTitle = it }, remove = { isRemovingPIN = true })
        } else if (model.error == null && !kobo.linkOnly) {
            Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
        }
        val link = model.link
        if (settings == null && link != null) {
            Section("Send from Anywhere", "The other settings are kept on the Kobo. They’re here when it’s awake and on the same Wi‑Fi.") { LinkCodeRows(link) }
        }
        if (settings != null || model.error != null || kobo.linkOnly) {
            Section { ButtonCell("Add Another Kobo…", onClick = openAdd) }
            Section { ButtonCell("Forget This Kobo", destructive = true) { isForgetting = true } }
        }
        Section { ButtonCell("Privacy Policy") { links.openUri(PRIVACY_POLICY) } }
    }

    pinTitle?.let {
        PINDialog(it, "4 to 8 digits. Phones and browsers will need it to see or send books.", "Save", submit = model::savePIN, close = { pinTitle = null })
    }
    if (isRemovingPIN) ConfirmDialog(
        "Turn off the PIN?", "Anyone on your Wi‑Fi will be able to see, send and delete books on this Kobo.", "Turn Off PIN",
        confirm = { model.removePIN() }, close = { isRemovingPIN = false },
    )
    if (isForgetting) ConfirmDialog(
        "Forget $title?",
        when {
            kobo?.linkOnly == true -> "To add it again you’ll need its link code."
            kobo?.isSample == true -> "You can add it again when there are no other Kobos."
            else -> "Its books aren’t touched. It comes back when Yomochi finds it on your Wi‑Fi again."
        },
        "Forget",
        confirm = {
            close()
            model.forget()
        },
        close = { isForgetting = false },
    )
}

/** A text field that fills a row. */
@Composable
private fun rowFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.card, unfocusedContainerColor = MaterialTheme.colorScheme.card, errorContainerColor = MaterialTheme.colorScheme.card,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
)

@Composable
private fun NameSection(model: SettingsModel, settings: KoboSettings) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    Section("Name", "Helps tell your Kobos apart, like “Sam’s Libra”. Leave empty to use the model name.") {
        TextField(
            settings.name.orEmpty(), { text -> model.change(save = false) { it.copy(name = text) } }, Modifier.fillMaxWidth(),
            placeholder = { Text(model.model) }, singleLine = true, colors = rowFieldColors(), shape = MaterialTheme.shapes.extraSmall,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                focus.clearFocus()
                scope.launch { model.save() }
            }),
        )
    }
}

/** Turns sending from anywhere on or off for a Kobo, and shows its code. */
@Composable
private fun RemoteSection(model: SettingsModel) {
    val link = model.link
    Section(
        footer = if (link == null) "Send books when you’re not on the same Wi‑Fi. They’re encrypted on this phone and wait online until your Kobo’s Wi‑Fi is on, for up to 7 days."
        else "Anyone with this code can send books to this Kobo and open the ones that are waiting. Turning this off makes the code stop working.",
    ) {
        SwitchCell("Send from Anywhere", link != null, enabled = !model.isRemoteBusy) { model.setRemote(it) }
        if (link != null) LinkCodeRows(link)
    }
}

/** The code itself, and ways to pass it on. */
@Composable
private fun LinkCodeRows(link: LinkCode) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }
    Cell {
        SelectionContainer {
            BasicText(
                link.formatted, Modifier.semantics { contentDescription = "Link code ${link.value.toList().joinToString(" ")}" },
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace, color = LocalContentColor.current),
                maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = MaterialTheme.typography.bodyLarge.fontSize),
            )
        }
    }
    ButtonCell(if (isCopied) "Copied" else "Copy Code") {
        scope.launch {
            // Marked as sensitive, so Android doesn't show it on screen.
            val clip = ClipData.newPlainText("Link code", link.formatted)
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            clipboard.setClipEntry(clip.toClipEntry())
            isCopied = true
        }
    }
    ButtonCell("Share a Page to Send Books") {
        // The part after # stays in the browser; the server never sees it.
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://yomochi.seastack.mv/send#${link.formatted}")
        context.startActivity(Intent.createChooser(send, null))
    }
}

@Composable
private fun HiddenSection(model: SettingsModel) = Section("Hidden from Reading", "These books aren’t shown in Continue Reading. They’re still on the Kobo.") {
    for (book in model.hiddenBooks) Cell {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TitleAndAuthor(book.title, book.author, Modifier.weight(1f))
            FilledTonalButton({ model.unhide(book) }) { Text("Show") }
        }
    }
}

@Composable
private fun PINSection(model: SettingsModel, set: (title: String) -> Unit, remove: () -> Unit) = Section(
    "PIN",
    if (model.hasPIN) "If you forget the PIN, open Yomochi status in the Kobo’s menu to see it, or tap Yomochi remove PIN."
    else "Optional. Without a PIN, anyone on your Wi‑Fi can see, send and delete books on this Kobo.",
) {
    if (model.hasPIN) {
        ButtonCell("Change PIN…") { set("Change PIN") }
        ButtonCell("Turn Off PIN", destructive = true, onClick = remove)
    } else {
        ButtonCell("Set PIN…") { set("Set PIN") }
    }
}

/** Order and switch the services used to look up missing book details, and
 *  add the keys some of them need. */
@Composable
fun SourcesScreen(model: SettingsModel, close: () -> Unit) {
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(model) { if (model.settings == null) model.load() }
    val settings = model.settings
    SectionScreen("Details Sources", close) {
        if (settings == null) return@SectionScreen
        model.error?.let { Section { Cell { Text(it, color = MaterialTheme.colorScheme.error) } } }
        Section("Order", "Drag to change the order. The first source that finds the book is used.") { Providers(model, settings) }
        Section(
            "Keys",
            "Keys are stored on the Kobo and never shown again. A Google key comes from Google Cloud (Books API); a Hardcover token is under Settings › API on hardcover.app.",
        ) {
            ValueCell("Google Books API Key", if (settings.googleApiKeySet) "Added" else "Not Added") { editing = "googleApiKey" to "Google Books API Key" }
            ValueCell("Hardcover Token", if (settings.hardcoverTokenSet) "Added" else "Not Added") { editing = "hardcoverToken" to "Hardcover Token" }
        }
    }
    editing?.let { (field, title) ->
        SecretDialog(
            title, "Paste here", null, "Save", isNumber = false, isValid = { it.isNotBlank() }, submit = { model.setSecret(field, it.trim()) },
            remove = if (field == "googleApiKey") settings?.googleApiKeySet == true else settings?.hardcoverTokenSet == true, close = { editing = null },
        )
    }
}

@Composable
private fun Providers(model: SettingsModel, settings: KoboSettings) {
    val providers = settings.providers
    var dragged by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(1) }
    val current by rememberUpdatedState(providers)

    fun move(id: String, by: Int, save: Boolean) {
        val from = current.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in current.indices) return
        model.change(save) { it.copy(providers = it.providers.toMutableList().apply { add(to, removeAt(from)) }) }
    }

    providers.forEachIndexed { index, provider ->
        key(provider.id) {
            val needsToken = provider.id == "hardcover" && !settings.hardcoverTokenSet
            Cell(
                Modifier.onSizeChanged { height = it.height }
                    .zIndex(if (dragged == provider.id) 1f else 0f)
                    .offset { IntOffset(0, if (dragged == provider.id) offset.roundToInt() else 0) }
                    .semantics {
                        customActions = listOfNotNull(
                            if (index > 0) CustomAccessibilityAction("Move up") { move(provider.id, -1, true); true } else null,
                            if (index < providers.lastIndex) CustomAccessibilityAction("Move down") { move(provider.id, 1, true); true } else null,
                        )
                    },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SymbolIcon(
                        R.drawable.ic_drag_handle, null,
                        Modifier.pointerInput(provider.id) {
                            detectDragGestures(
                                onDragStart = {
                                    dragged = provider.id
                                    offset = 0f
                                },
                                onDragEnd = {
                                    dragged = null
                                    model.change { it }
                                },
                                onDragCancel = {
                                    dragged = null
                                    model.change { it }
                                },
                            ) { change, amount ->
                                change.consume()
                                offset += amount.y
                                val at = current.indexOfFirst { it.id == provider.id }
                                if (offset > height / 2 && at < current.lastIndex) {
                                    move(provider.id, 1, false)
                                    offset -= height
                                } else if (offset < -height / 2 && at > 0) {
                                    move(provider.id, -1, false)
                                    offset += height
                                }
                            }
                        }.padding(vertical = 12.dp),
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(provider.name)
                        Text(detail(provider, settings), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        provider.enabled, { on -> model.change { it.copy(providers = it.providers.map { p -> if (p.id == provider.id) p.copy(enabled = on) else p }) } },
                        Modifier.semantics { contentDescription = provider.name }, enabled = !needsToken,
                    )
                }
            }
        }
    }
}

private fun detail(provider: DetailsProvider, settings: KoboSettings) = when (provider.id) {
    "apple" -> "Best for recent and translated books"
    "openlibrary" -> "Open data; good for classics"
    "google" -> if (settings.googleApiKeySet) "Using your API key" else "Unreliable without an API key"
    "hardcover" -> if (settings.hardcoverTokenSet) "Using your token" else "Needs a token"
    else -> ""
}

/** Adds a Kobo by its link code, for when it isn't on this Wi‑Fi. */
@Composable
fun AddKoboScreen(close: () -> Unit, add: (LinkCode, String) -> Unit) {
    val code = rememberTextFieldState()
    var name by rememberSaveable { mutableStateOf("") }
    val link = LinkCode.parse(code.text.toString())
    val hasTypo = link == null && code.text.length >= LinkCode.LENGTH
    val focus = remember { FocusRequester() }
    fun finish() {
        if (link != null) add(link, name.trim().ifEmpty { "Kobo" })
    }
    SectionScreen(
        "Add a Kobo", close,
        actions = { TextButton(::finish, enabled = link != null) { Text("Add") } },
        navigationIcon = { IconButton(close) { SymbolIcon(R.drawable.ic_close, "Cancel") } },
    ) {
        Section(
            "Link Code",
            if (hasTypo) "That code has a typo somewhere. Check it against your Kobo."
            else "Tap Yomochi link code in the Kobo’s menu to see it. It’s also in Settings on a phone that’s on the same Wi‑Fi as the Kobo.",
            if (hasTypo) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            TextField(
                code, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Link Code" },
                placeholder = { Text("XXXX-XXXX-XXXX-XXXX-XXXX", fontFamily = FontFamily.Monospace, maxLines = 1) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                lineLimits = TextFieldLineLimits.SingleLine, isError = hasTypo,
                inputTransformation = CodeInput, outputTransformation = CodeGroups, colors = rowFieldColors(), shape = MaterialTheme.shapes.extraSmall,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next,
                ),
            )
        }
        Section("Name") {
            TextField(
                name, { name = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Name" },
                placeholder = { Text("Kobo") }, singleLine = true, colors = rowFieldColors(), shape = MaterialTheme.shapes.extraSmall,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() }),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Keeps only what can be in a link code, as it's written on the Kobo. */
private object CodeInput : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        for (i in length - 1 downTo 0) {
            val typed = charAt(i).toString()
            val kept = LinkCode.characters(typed)
            if (kept != typed) replace(i, i + 1, kept)
        }
        if (length > LinkCode.LENGTH) delete(LinkCode.LENGTH, length)
    }
}

/** Shows a link code in groups of four. */
private object CodeGroups : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        for (i in (length - 1) / 4 downTo 1) insert(i * 4, "-")
    }
}
