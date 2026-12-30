package dev.yomochi.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** What the Kobo is doing with books that were just sent. */
@Composable
fun ImportNote(state: Import, modifier: Modifier = Modifier) = Row(
    modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (state == Import.RUNNING) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
    Text(
        when (state) {
            Import.RUNNING -> "Adding to your Kobo’s library…"
            Import.FINISHED -> "Added to your Kobo’s library."
            Import.STARTED -> "Your Kobo is adding them to its library."
            Import.UNAVAILABLE -> BookName.IMPORT_HINT
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One file being sent, as a list row. */
@Composable
fun TransferRow(item: TransferQueue.Item, modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(BookName.title(item.name), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        when (item.state) {
            TransferQueue.State.Waiting -> Text("Waiting", color = quiet)
            TransferQueue.State.Sending -> Text("${(item.progress * 100).toInt()}%", color = quiet)
            TransferQueue.State.Processing -> {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("Processing", color = quiet)
            }
            TransferQueue.State.Sent -> SymbolIcon(R.drawable.ic_check_circle, "Sent", tint = MaterialTheme.colorScheme.primary)
            TransferQueue.State.Mailed -> SymbolIcon(R.drawable.ic_send, "Sent, waiting for the Kobo", tint = MaterialTheme.colorScheme.primary)
            TransferQueue.State.Skipped -> Text("Already on Kobo", color = quiet)
            is TransferQueue.State.Failed -> SymbolIcon(R.drawable.ic_error, "Not sent", tint = MaterialTheme.colorScheme.error)
        }
    }
    if (item.state == TransferQueue.State.Sending || item.state == TransferQueue.State.Waiting) {
        LinearProgressIndicator({ item.progress.toFloat() }, Modifier.fillMaxWidth(), drawStopIndicator = {}, gapSize = 0.dp, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
    }
    val note = (item.state as? TransferQueue.State.Failed)?.message ?: item.note
    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = quiet)
}
