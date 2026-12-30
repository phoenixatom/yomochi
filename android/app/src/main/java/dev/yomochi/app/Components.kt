package dev.yomochi.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val screenPadding = 16.dp

/** Whether text is set so large that things side by side need more room. */
val isLargeText: Boolean @Composable get() = LocalDensity.current.fontScale > 1.3f

/** The gap between rows that belong together. */
private val rowGap = 2.dp

@Composable
fun SymbolIcon(@DrawableRes icon: Int, description: String? = null, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), description, modifier, tint)

@Composable
fun BackButton(onClick: () -> Unit) = IconButton(onClick) { SymbolIcon(R.drawable.ic_arrow_back, "Back") }

/** Rows that belong together: rounded as a group, with a title above and a
 *  note below, like in the phone's own Settings. */
@Composable
fun Section(title: String? = null, footer: String? = null, footerColor: Color = MaterialTheme.colorScheme.onSurfaceVariant, rows: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = screenPadding)) {
        if (title != null) SectionTitle(title)
        Column(Modifier.clip(RoundedCornerShape(20.dp)), verticalArrangement = Arrangement.spacedBy(rowGap), content = rows)
        if (footer != null) {
            Text(
                footer, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = footerColor,
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

/** The shape of one row in a long list, so the list is rounded as a whole. */
fun rowShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) 20.dp else 4.dp
    val bottom = if (index == count - 1) 20.dp else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** A row in a section. */
@Composable
fun Cell(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    padding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val inside: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(padding), verticalArrangement = Arrangement.Center, content = content)
    }
    val color = MaterialTheme.colorScheme.card
    val shape = RoundedCornerShape(4.dp)
    if (onClick == null) Surface(modifier, shape = shape, color = color, content = inside)
    else Surface(onClick, modifier, enabled = enabled, shape = shape, color = color, content = inside)
}

/** A label and its value. */
@Composable
fun ValueCell(label: String, value: String, onClick: (() -> Unit)? = null) = Cell(onClick = onClick) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Text(value, Modifier.widthIn(max = 200.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        if (onClick != null) SymbolIcon(R.drawable.ic_chevron_right, modifier = Modifier.padding(start = 4.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SwitchCell(label: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) = Cell(
    Modifier.toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Switch(on, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun ButtonCell(label: String, destructive: Boolean = false, onClick: () -> Unit) = Cell(onClick = onClick) {
    Text(label, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

/** A title and author, on one line each. */
@Composable
fun TitleAndAuthor(title: String, author: String?, modifier: Modifier = Modifier) = Column(modifier) {
    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (!author.isNullOrEmpty()) {
        Text(
            author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** For screens with nothing to show. */
@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, message: String, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    SymbolIcon(icon, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

/** The mascot with a short message, for empty and waiting states. */
@Composable
fun MascotMessage(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    @DrawableRes image: Int = R.drawable.mascot,
    size: Dp = 170.dp,
    bounce: Boolean = false,
) = Column(modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    val up = if (bounce) {
        rememberInfiniteTransition().animateFloat(0f, -6f, infiniteRepeatable(tween(1400), RepeatMode.Reverse)).value
    } else {
        0f
    }
    Image(painterResource(image), null, Modifier.height(size).offset(y = up.dp))
    Spacer(Modifier.height(14.dp))
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(6.dp))
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

/**
 * A small line drawing of the e-reader, used like an icon in Kobo rows.
 * Libra-style models get the side bezel with page-turn buttons, so the two
 * kinds are easy to tell apart at a glance.
 */
@Composable
fun DeviceGlyph(model: String, modifier: Modifier = Modifier, height: Dp = 38.dp, color: Color = LocalContentColor.current) {
    val hasButtons = listOf("Libra", "Forma", "Sage").any { model.contains(it, ignoreCase = true) }
    Canvas(modifier.size(height * (if (hasButtons) 31f else 27f) / 38f, height)) {
        val u = size.height / 38
        drawRoundRect(color, Offset(.75f * u, .75f * u), Size(size.width - 1.5f * u, size.height - 1.5f * u), CornerRadius(4.5f * u), Stroke(1.5f * u), alpha = .8f)
        drawRoundRect(
            color, Offset(4f * u, 4.5f * u), Size(size.width - (if (hasButtons) 13.5f else 8f) * u, size.height - 9 * u), CornerRadius(1.5f * u), alpha = .25f,
        )
        if (hasButtons) for (y in listOf(12.5f, 20.5f)) {
            drawRoundRect(color, Offset(size.width - 6.5f * u, y * u), Size(1.7f * u, 5.5f * u), CornerRadius(u), alpha = .8f)
        }
    }
}

@DrawableRes
fun batteryIcon(battery: KoboInfo.Battery) = when {
    battery.charging -> R.drawable.ic_battery_charging_full
    battery.level >= 88 -> R.drawable.ic_battery_full
    battery.level >= 63 -> R.drawable.ic_battery_5_bar
    battery.level >= 38 -> R.drawable.ic_battery_3_bar
    battery.level >= 13 -> R.drawable.ic_battery_2_bar
    else -> R.drawable.ic_battery_0_bar
}

/** "7 hr, 30 min" */
fun readingTime(seconds: Int): String {
    if (seconds < 60) return "Under a minute"
    val total = (seconds + 30) / 60
    val hours = total / 60
    val minutes = total % 60
    val parts = listOfNotNull(
        if (hours > 0) Measure(hours, MeasureUnit.HOUR) else null,
        if (minutes > 0) Measure(minutes, MeasureUnit.MINUTE) else null,
    )
    return MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.toTypedArray())
}

/** A book cover from the Kobo's own cover cache, with a plain placeholder.
 *  [bookID] is null if there's no cover: only the placeholder is shown. */
@Composable
fun CoverImage(client: KoboClient?, bookID: String?, width: Dp, modifier: Modifier = Modifier, elevation: Dp = 0.dp) {
    // Up to this width the Kobo's thumbnail is sharp enough.
    val small = width <= 48.dp
    // Already loaded: show it in the first frame, without a flash.
    var image by remember(client?.koboID, bookID) {
        mutableStateOf(if (client != null && bookID != null) CoverCache.memory(bookID, client.koboID, small) else null)
    }
    LaunchedEffect(client?.koboID, client?.base, bookID) {
        if (client != null && bookID != null) CoverCache.load(bookID, client, small) { image = it }
    }
    val shape = RoundedCornerShape(if (width > 60.dp) 6.dp else 3.dp)
    Box(
        modifier.size(width, width * 1.5f).shadow(elevation, shape).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap == null) SymbolIcon(R.drawable.ic_menu_book, modifier = Modifier.size(width / 2.5f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        else Image(remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Covers in memory and on disk, per Kobo. */
object CoverCache {
    private val shared = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun key(id: String, small: Boolean) = (if (small) "cover-small:" else "cover:") + id

    fun memory(id: String, koboID: String, small: Boolean): Bitmap? = shared["$koboID|${key(id, small)}"]

    /** Shows the remembered cover if there is one, then a new one from the
     *  Kobo if it's missing or more than a day old. */
    suspend fun load(id: String, client: KoboClient, small: Boolean, show: (Bitmap) -> Unit) {
        val key = key(id, small)
        val memoryKey = "${client.koboID}|$key"
        shared[memoryKey]?.let { return show(it) }

        suspend fun decode(data: ByteArray?): Bitmap? = withContext(Dispatchers.Default) {
            data?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }?.also {
            shared.put(memoryKey, it)
            show(it)
        }
        val saved = decode(withContext(Dispatchers.IO) { DiskCache.bytes(key, client.koboID) })
        if (saved != null && DiskCache.age(key, client.koboID) < 86_400_000) return
        val new = quietly { client.cover(id, small) }
        if (decode(new) != null) withContext(Dispatchers.IO) { DiskCache.save(new!!, key, client.koboID) }
    }
}

/** For titles over the cards on the home screen. */
@Composable
fun HomeTitle(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.fillMaxWidth().semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
)
