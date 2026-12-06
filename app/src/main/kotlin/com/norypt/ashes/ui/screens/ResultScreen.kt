package com.norypt.ashes.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.norypt.ashes.engine.job.OutcomeStatus
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.job.WipeOutcome
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.service.JobSpec
import com.norypt.ashes.ui.theme.Ashes

@Composable
fun ResultScreen(spec: JobSpec, outcome: WipeOutcome?, error: String?, onDone: () -> Unit) {
    val c = Ashes.colors
    val status = outcome?.status
    val title = when (status) {
        OutcomeStatus.COMPLETED -> "Free space wiped"
        OutcomeStatus.COMPLETED_WITH_WARNINGS -> "Wiped, with notes"
        OutcomeStatus.CANCELLED -> "Cancelled, space given back"
        OutcomeStatus.FAILED, null -> "The wipe did not complete"
    }

    Page(
        title = title,
        subtitle = "${spec.targetLabel} · ${spec.algorithm.name}",
        bottomBar = {
            BottomActionBar {
                Button(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                ) { Text("Done", style = MaterialTheme.typography.labelLarge) }
            }
        },
    ) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (status) {
                    OutcomeStatus.COMPLETED -> IconBadge(Icons.Filled.CheckCircle, c.green, c.greenDim, size = 44.dp)
                    OutcomeStatus.COMPLETED_WITH_WARNINGS -> IconBadge(Icons.Filled.Warning, c.amber, c.amberDim, size = 44.dp)
                    OutcomeStatus.CANCELLED -> IconBadge(Icons.Filled.Info, c.muted, c.surfaceAlt, size = 44.dp)
                    OutcomeStatus.FAILED, null -> IconBadge(Icons.Filled.Close, c.red, c.redDim, size = 44.dp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when (status) {
                            OutcomeStatus.COMPLETED ->
                                if (outcome.verify != null) "Every free block an app can reach was overwritten and verified."
                                else "Every free block an app can reach was overwritten."
                            OutcomeStatus.COMPLETED_WITH_WARNINGS -> "Finished. Read the notes below before relying on this run."
                            OutcomeStatus.CANCELLED -> "Stopped on request. The passes done so far stay done."
                            OutcomeStatus.FAILED, null -> "Something went wrong; the workspace was released."
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text,
                    )
                    if (error != null) Note(error, color = c.red)
                    outcome?.error?.let { Note(it, color = c.red) }
                }
            }
        }

        if (outcome != null) {
            SectionLabel("Summary")
            Panel(spacing = 8.dp) {
                KeyValue(
                    "Free space claimed",
                    if (outcome.freeSpaceFullyClaimed) "all of it" else "partial (${outcome.fillStop.name.lowercase().replace('_', ' ')})",
                    emphasize = true,
                    valueColor = if (outcome.freeSpaceFullyClaimed) c.green else c.onAmberDim,
                )
                KeyValue("Filled", "${Bytes.human(outcome.bytesFilled)} in ${outcome.fillFiles} files")
                KeyValue("Crumbs", "${outcome.crumbFiles} small files, ${Bytes.human(outcome.crumbBytes)}")
                if (outcome.settleBytes > 0) KeyValue("Freed during the fill, then claimed", Bytes.human(outcome.settleBytes))
                if (outcome.reservedBytesUnreachable > 0) {
                    KeyValue("Reserved for the system (unreachable)", Bytes.human(outcome.reservedBytesUnreachable), valueColor = c.onAmberDim)
                }
                KeyValue("Names scrubbed", outcome.nameScrubFiles.toString())
                KeyValue("Passes completed", "${outcome.passes.size} of ${outcome.passCount}")
                KeyValue("Total written", Bytes.human(outcome.totalBytesWritten))
                KeyValue("Duration", Bytes.duration(outcome.durationMillis))
                if (outcome.durationMillis > 0) KeyValue("Average speed", Bytes.rate(outcome.totalBytesWritten * 1000.0 / outcome.durationMillis))
                val v = outcome.verify
                KeyValue(
                    "Verification",
                    when {
                        v == null -> if (spec.verify == VerifyMode.NONE) "off" else "not reached"
                        v.passed -> "passed · ${Bytes.human(v.bytesCompared)} compared"
                        else -> "FAILED · ${v.mismatchedBytes} bytes differ in ${v.filesWithMismatch} file(s)"
                    },
                    emphasize = true,
                    valueColor = when {
                        v == null -> c.muted
                        v.passed -> c.green
                        else -> c.red
                    },
                )
            }

            if (outcome.passes.isNotEmpty()) {
                SectionLabel("Passes")
                Panel(spacing = 8.dp) {
                    outcome.passes.forEach { ps ->
                        KeyValue(
                            "Pass ${ps.index} · ${ps.patternLabel}",
                            "${Bytes.human(ps.bytesWritten)} in ${Bytes.duration(ps.durationMillis)}" + if (ps.topUpFiles > 0) " (+${ps.topUpFiles} top-up)" else "",
                        )
                    }
                }
            }

            if (outcome.warnings.isNotEmpty()) {
                SectionLabel("Notes")
                Panel(background = c.amberDim, border = c.amberDim, spacing = 8.dp) {
                    outcome.warnings.forEach { Bullet(it, color = c.onAmberDim) }
                }
            }
        }

        SectionLabel("What happens next")
        Panel(spacing = 8.dp) {
            Bullet("Android trims freed blocks during idle maintenance, usually overnight while charging. Leave the phone plugged in tonight so the flash controller can physically erase them.")
            if (outcome != null && outcome.reservedBytesUnreachable > 0) {
                Bullet("${Bytes.human(outcome.reservedBytesUnreachable)} of free space is reserved by Android for system processes. No app can write there, so a deleted file whose blocks happened to fall in that reserve is not covered by this wipe.")
            }
            Bullet("Copies held by other apps, cloud backups and the flash controller's retired cells are outside what any app can reach. For a phone you are giving away, a factory reset destroys the encryption keys and with them everything.")
        }
    }
}
