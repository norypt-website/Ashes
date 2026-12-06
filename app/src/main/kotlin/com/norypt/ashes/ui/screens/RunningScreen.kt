package com.norypt.ashes.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.norypt.ashes.engine.job.Phase
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.service.WipeState
import com.norypt.ashes.ui.Estimates
import com.norypt.ashes.ui.theme.Ashes

@Composable
fun RunningScreen(state: WipeState.Running, onPause: () -> Unit, onResume: () -> Unit, onCancel: () -> Unit) {
    val c = Ashes.colors
    val p = state.progress
    var confirmCancel by remember { mutableStateOf(false) }
    val releasing = p != null && (p.phase == Phase.RELEASING || p.phase == Phase.DONE)
    val overall = p?.let { Estimates.overallFraction(it, state.spec.verify) } ?: 0f

    Page(
        title = "Wiping ${state.spec.targetLabel}",
        subtitle = state.spec.algorithm.name,
        bottomBar = {
            BottomActionBar {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = { if (p?.paused == true) onResume() else onPause() },
                        enabled = p != null && !releasing && state.pauseReason == null,
                        modifier = Modifier.weight(1f).height(48.dp),
                        border = BorderStroke(1.dp, c.border),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text, disabledContentColor = c.mutedDeep),
                    ) { Text(if (p?.paused == true) "Resume" else "Pause", style = MaterialTheme.typography.labelLarge) }
                    Button(
                        onClick = { confirmCancel = true },
                        enabled = !releasing,
                        colors = ButtonDefaults.buttonColors(containerColor = c.red, contentColor = androidx.compose.ui.graphics.Color.White, disabledContainerColor = c.surfaceHigh, disabledContentColor = c.mutedDeep),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text("Cancel", style = MaterialTheme.typography.labelLarge) }
                }
            }
        },
    ) {
        Panel(spacing = 8.dp) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${(overall * 100).toInt()}", style = MaterialTheme.typography.displayLarge, color = c.accent)
                Text("%", style = MaterialTheme.typography.headlineSmall, color = c.accent, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
                Spacer(Modifier.weight(1f))
                if (p?.paused == true) Tag("Paused", fg = c.onAmberDim, bg = c.amberDim)
            }
            Text(headline(state), style = MaterialTheme.typography.titleMedium, color = c.text)
            BrandProgress(overall)
            if (p != null) {
                Text(phaseText(p), style = MaterialTheme.typography.bodySmall, color = c.muted)
                if (p.detail.isNotEmpty()) Note(p.detail)
            } else {
                Text("Creating the workspace and the progress journal…", style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
        }

        state.pauseReason?.let {
            Panel(background = c.amberDim, border = c.amberDim) { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onAmberDim) }
        }

        if (p != null) {
            SectionLabel("Live")
            val remaining = Estimates.remainingMillis(p, state.spec.verify)?.let { "≈ " + Bytes.duration(it) } ?: "estimating…"
            val tiles = listOf(
                "Speed" to (if (p.bytesPerSecond >= 1024) Bytes.rate(p.bytesPerSecond) else "measuring…"),
                "Remaining" to remaining,
                "This step" to "${Bytes.human(p.passBytesDone)} of ${Bytes.human(p.passBytesTotal)}",
                "Written so far" to Bytes.human(p.totalBytesWritten),
                "Elapsed" to Bytes.duration(p.elapsedMillis),
                "Files in workspace" to p.filesCreated.toString(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tiles.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (k, v) -> StatTile(k, v, Modifier.weight(1f), valueColor = if (k == "Remaining") c.accent else null) }
                    }
                }
            }
        }

        Note("While the wipe runs, Android reports that storage is full. Your files are untouched; the space returns as soon as this finishes or is cancelled.")
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            containerColor = c.surface,
            titleContentColor = c.text,
            textContentColor = c.muted,
            title = { Text("Cancel the wipe?") },
            text = { Text("The passes done so far stay done. The workspace files are deleted and your free space comes back within seconds.") },
            confirmButton = { TextButton(onClick = { confirmCancel = false; onCancel() }) { Text("Cancel wipe", color = c.red) } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Keep going", color = c.accent) } },
        )
    }
}

private fun headline(state: WipeState.Running): String {
    val p = state.progress ?: return "Starting"
    return when (p.phase) {
        Phase.PREPARING -> "Preparing"
        Phase.FILLING -> if (p.passIndex == 1) "Pass 1 of ${p.passCount} · filling free space" else "Pass ${p.passIndex} of ${p.passCount} · topping up"
        Phase.CRUMBS -> "Pass 1 of ${p.passCount} · claiming the last blocks"
        Phase.NAME_SCRUB -> "Pass 1 of ${p.passCount} · scrubbing directory slack"
        Phase.OVERWRITING -> "Pass ${p.passIndex} of ${p.passCount} · overwriting in place"
        Phase.VERIFYING -> "Verifying the final pass"
        Phase.RELEASING -> "Giving the space back"
        Phase.DONE -> "Done"
    }
}

private fun phaseText(p: Progress): String = when (p.phase) {
    Phase.FILLING, Phase.OVERWRITING, Phase.VERIFYING -> "${(p.passFraction * 100).toInt()} % of this step"
    Phase.CRUMBS -> "Small files fill the partial blocks the large files could not reach."
    Phase.NAME_SCRUB -> "Long random names churn the directory so deleted file names are overwritten too."
    Phase.RELEASING -> "Deleting the workspace files through the ownership guard."
    Phase.PREPARING -> "Creating the workspace and the progress journal."
    Phase.DONE -> "Finished."
}
