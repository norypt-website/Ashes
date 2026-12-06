package com.norypt.ashes.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import java.text.DateFormat
import java.util.Date
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.norypt.ashes.di.RecoverySummary
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.platform.storage.StorageTarget
import com.norypt.ashes.ui.theme.Ashes

@Composable
fun HomeScreen(
    targets: List<StorageTarget>,
    recovery: RecoverySummary?,
    onDismissRecovery: () -> Unit,
    onWipe: (StorageTarget) -> Unit,
    onPickFiles: () -> Unit,
    onRefresh: () -> Unit,
    refreshing: Boolean = false,
    lastRefreshed: Long? = null,
) {
    val c = Ashes.colors
    Page(title = "Ashes", subtitle = "Free-space shredder. Deleted stays deleted.") {
        if (recovery != null && recovery.worthMentioning) {
            Panel(background = c.accentDim, border = c.accentDim) {
                Text("Cleaned up after an interrupted wipe", style = MaterialTheme.typography.titleSmall, color = c.onAccentDim)
                Text(
                    "${recovery.workspacesCleaned} workspace(s) removed and ${Bytes.human(recovery.bytesFreed)} given back." +
                        if (recovery.problems.isEmpty()) "" else " ${recovery.problems.size} item(s) were left in place because they did not pass the ownership check.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onAccentDim,
                )
                TextButton(onClick = onDismissRecovery, modifier = Modifier.align(Alignment.End)) { Text("OK", color = c.onAccentDim) }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Storage")
            Spacer(Modifier.weight(1f))
            if (lastRefreshed != null) {
                Text(
                    "Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastRefreshed)),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.muted,
                )
            }
            IconButton(onClick = onRefresh, enabled = !refreshing, modifier = Modifier.size(36.dp)) {
                if (refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent, trackColor = c.surfaceHigh)
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = "Re-read storage figures", tint = c.muted, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (targets.isEmpty()) {
            Panel { Text("Looking for storage…", color = c.muted) }
        }
        targets.forEach { t -> VolumeCard(t, onWipe = { onWipe(t) }) }

        SectionLabel("Files")
        Panel {
            Text("Shred specific files", style = MaterialTheme.typography.titleLarge, color = c.text)
            Text(
                "Overwrite, verify and delete files you choose, with the same methods. You pick them in the system file picker; the app never browses your storage on its own.",
                style = MaterialTheme.typography.bodySmall,
                color = c.muted,
            )
            OutlinedButton(
                onClick = onPickFiles,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                border = BorderStroke(1.dp, c.accent),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.accent),
            ) { Text("Choose files to shred", style = MaterialTheme.typography.labelLarge) }
        }

        SectionLabel("Guarantees")
        Panel(spacing = 0.dp, padding = 0.dp) {
            GuaranteeRow(
                Icons.Filled.Lock, c.green, c.greenDim,
                "Never touches your files",
                "It only creates, rewrites and deletes files inside a folder it made itself. Every deletion passes three ownership checks first.",
            )
            Hairline()
            GuaranteeRow(
                Icons.Filled.CheckCircle, c.accent, c.accentDim,
                "Verified overwrite",
                "The final pass is read back and compared with what was written. Random passes are regenerated from the job key, so nothing is stored.",
            )
            Hairline()
            GuaranteeRow(
                Icons.Filled.Info, c.muted, c.surfaceAlt,
                "Honest about limits",
                "Retired flash cells, other apps' caches and cloud copies are beyond any app. For a phone you are giving away, use a factory reset.",
            )
        }

        Spacer(Modifier.height(4.dp))
        Text(
            "No network permission · Open source, GPL-3.0 · Made by Norypt",
            style = MaterialTheme.typography.labelMedium,
            color = c.mutedDeep,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun VolumeCard(t: StorageTarget, onWipe: () -> Unit) {
    val c = Ashes.colors
    Panel {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(t.label, style = MaterialTheme.typography.titleLarge, color = c.text)
            Tag(t.filesystem ?: "unknown fs", fg = c.muted, bg = c.surfaceAlt)
        }
        val fraction = if (t.totalBytes > 0) (t.usedBytes.toFloat() / t.totalBytes) else 0f
        CapacityBar(fraction)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("Used", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text(Bytes.human(t.usedBytes), style = MaterialTheme.typography.titleMedium, color = c.text)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Free to overwrite", style = MaterialTheme.typography.labelMedium, color = c.muted)
                Text(Bytes.human(t.availableBytes), style = MaterialTheme.typography.titleMedium, color = c.accent, fontWeight = FontWeight.Bold)
            }
        }
        Button(
            onClick = onWipe,
            enabled = t.availableBytes > 0,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
        ) {
            Text("Wipe free space", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun GuaranteeRow(icon: ImageVector, tint: Color, bg: Color, title: String, text: String) {
    val c = Ashes.colors
    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
        IconBadge(icon, tint, bg)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.text)
            Spacer(Modifier.height(2.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}
