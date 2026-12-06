package com.norypt.ashes.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.shred.ShredPhase
import com.norypt.ashes.engine.shred.ShredResult
import com.norypt.ashes.engine.shred.ShredStatus
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.platform.shred.DocumentInfo
import com.norypt.ashes.service.ShredSpec
import com.norypt.ashes.service.WipeState
import com.norypt.ashes.ui.Estimates
import com.norypt.ashes.ui.theme.Ashes

// ── 1. The picked files ────────────────────────────────────────────────────────────────────

@Composable
fun ShredFilesScreen(
    files: List<DocumentInfo>,
    onRemove: (Uri) -> Unit,
    onAddMore: () -> Unit,
    onBack: () -> Unit,
    onContinue: () -> Unit,
) {
    val c = Ashes.colors
    val ready = files.filter { it.shreddable }
    val total = ready.sumOf { it.sizeBytes.coerceAtLeast(0) }

    Page(
        title = "Shred files",
        subtitle = "${ready.size} of ${files.size} file(s) can be shredded · ${Bytes.human(total)}",
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                Button(
                    onClick = onContinue,
                    enabled = ready.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent, disabledContainerColor = c.surfaceHigh, disabledContentColor = c.mutedDeep),
                ) { Text("Choose a method", style = MaterialTheme.typography.labelLarge) }
            }
        },
    ) {
        SectionLabel("Selected files")
        Panel(padding = 0.dp, spacing = 0.dp) {
            files.forEachIndexed { i, f ->
                if (i > 0) Hairline()
                FileRow(f, onRemove = { onRemove(f.uri) })
            }
        }
        OutlinedButton(
            onClick = onAddMore,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, c.border),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text),
        ) { Text("Add more files") }
        Note("Files are opened through the system file picker's own provider, overwritten in place, renamed twice, emptied and deleted. Cloud documents with no local bytes cannot be shredded here.")
    }
}

@Composable
private fun FileRow(f: DocumentInfo, onRemove: () -> Unit) {
    val c = Ashes.colors
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(f.name, style = MaterialTheme.typography.titleSmall, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (f.sizeBytes >= 0) Bytes.human(f.sizeBytes) else "size unknown", style = MaterialTheme.typography.bodySmall, color = c.muted)
                if (f.shreddable) Tag("ready", fg = c.onGreenDim, bg = c.greenDim) else Tag("cannot shred", fg = c.onRedDim, bg = c.redDim)
            }
            f.problem?.let { Note(it, color = c.onRedDim) }
        }
        TextButton(onClick = onRemove) { Text("Remove", color = c.muted) }
    }
}

// ── 2. The irreversible step ───────────────────────────────────────────────────────────────

@Composable
fun ShredConfirmScreen(
    files: List<DocumentInfo>,
    algorithmId: String,
    verify: VerifyMode,
    recommendFreeSpacePass: Boolean,
    onBack: () -> Unit,
    onStart: () -> Unit,
) {
    val c = Ashes.colors
    val alg = AlgorithmRegistry.byId(algorithmId)
    val total = files.sumOf { it.sizeBytes.coerceAtLeast(0) }
    var typed by rememberSaveable { mutableStateOf("") }
    val confirmed = typed.trim() == files.size.toString()

    Page(
        title = "Shred permanently?",
        subtitle = alg.name,
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                Button(
                    onClick = onStart,
                    enabled = confirmed && files.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.red, contentColor = Color.White, disabledContainerColor = c.surfaceHigh, disabledContentColor = c.mutedDeep),
                ) { Text("Shred ${files.size} file${if (files.size == 1) "" else "s"} permanently", style = MaterialTheme.typography.labelLarge) }
            }
        },
    ) {
        Panel(background = c.redDim, border = c.redDim) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Filled.Warning, c.red, c.surface, size = 36.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    "This cannot be undone. The files are overwritten before they are deleted; nothing on this device will be able to recover them.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onRedDim,
                )
            }
        }

        val grid = listOf(
            "Files" to files.size.toString(),
            "Total size" to Bytes.human(total),
            "Passes" to alg.passCount.toString(),
            "Verification" to when (verify) {
                VerifyMode.NONE -> "off"
                VerifyMode.SAMPLED -> "2 % sample"
                VerifyMode.FULL -> "every byte"
            },
            "Estimated time" to "≈ " + Bytes.duration(Estimates.etaMillis(total, alg.passCount, verify)),
            "Flash wear" to Estimates.wearLabel(alg.passCount),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            grid.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (k, v) -> StatTile(k, v, Modifier.weight(1f)) }
                }
            }
        }

        SectionLabel("Files")
        Panel(padding = 0.dp, spacing = 0.dp) {
            files.forEachIndexed { i, f ->
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(f.name, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(12.dp))
                    Text(Bytes.human(f.sizeBytes.coerceAtLeast(0)), style = MaterialTheme.typography.bodyMedium, color = c.muted)
                }
            }
        }

        if (recommendFreeSpacePass) {
            Panel(background = c.amberDim, border = c.amberDim) {
                Text("Copy-on-write volume", style = MaterialTheme.typography.titleSmall, color = c.onAmberDim)
                Text(
                    "This phone's storage is F2FS, which may write the new bytes to fresh blocks instead of the file's old ones. Run a 1-pass free-space wipe afterwards to cover them; the result screen offers it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onAmberDim,
                )
            }
        }

        SectionLabel("Confirmation")
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            label = { Text("Type ${files.size} to confirm") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.red, unfocusedBorderColor = c.border, focusedLabelColor = c.red, unfocusedLabelColor = c.muted, cursorColor = c.red),
        )
    }
}

// ── 3. Running ─────────────────────────────────────────────────────────────────────────────

@Composable
fun ShredRunningScreen(state: WipeState.Shredding, onCancel: () -> Unit) {
    val c = Ashes.colors
    val p = state.progress
    var confirmCancel by remember { mutableStateOf(false) }
    val total = state.spec.uris.size
    val done = state.done.size
    val fileFraction = if (p != null && p.bytesTotal > 0) (p.bytesDone.toFloat() / p.bytesTotal).coerceIn(0f, 1f) else 0f

    Page(
        title = "Shredding files",
        subtitle = "$done of $total done · ${state.spec.algorithm.name}",
        bottomBar = {
            BottomActionBar {
                Button(
                    onClick = { confirmCancel = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.red, contentColor = Color.White),
                ) { Text("Cancel", style = MaterialTheme.typography.labelLarge) }
            }
        },
    ) {
        Panel(spacing = 8.dp) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${(fileFraction * 100).toInt()}", style = MaterialTheme.typography.displayLarge, color = c.accent)
                Text("%", style = MaterialTheme.typography.headlineSmall, color = c.accent, modifier = Modifier.padding(bottom = 10.dp, start = 2.dp))
            }
            Text(p?.name ?: "Preparing…", style = MaterialTheme.typography.titleMedium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BrandProgress(fileFraction)
            state.pauseReason?.let { Note(it, color = c.onAmberDim) }
            Text(
                when (p?.phase) {
                    null -> "Opening the first file"
                    ShredPhase.OVERWRITING -> "Pass ${p.passIndex} of ${p.passCount} · ${Bytes.human(p.bytesDone)} of ${Bytes.human(p.bytesTotal)}"
                    ShredPhase.VERIFYING -> "Verifying the final pass"
                    ShredPhase.SCRUBBING -> "Emptying and renaming"
                    ShredPhase.DELETING -> "Deleting"
                    ShredPhase.DONE -> "Done"
                },
                style = MaterialTheme.typography.bodySmall,
                color = c.muted,
            )
        }

        SectionLabel("Files")
        Panel(padding = 0.dp, spacing = 0.dp) {
            state.spec.names.forEachIndexed { i, name ->
                if (i > 0) Hairline()
                val result = state.done.getOrNull(i)
                val current = result == null && i == done
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(12.dp))
                    when {
                        result != null -> StatusTag(result.status)
                        current -> Tag("in progress", fg = c.onAccentDim, bg = c.accentDim)
                        else -> Tag("waiting", fg = c.muted, bg = c.surfaceAlt)
                    }
                }
            }
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            containerColor = c.surface,
            titleContentColor = c.text,
            textContentColor = c.muted,
            title = { Text("Cancel shredding?") },
            text = { Text("Files already shredded stay shredded. The file in progress is left in place, partly overwritten; the rest are untouched.") },
            confirmButton = { TextButton(onClick = { confirmCancel = false; onCancel() }) { Text("Cancel shredding", color = c.red) } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Keep going", color = c.accent) } },
        )
    }
}

@Composable
private fun StatusTag(status: ShredStatus) {
    val c = Ashes.colors
    when (status) {
        ShredStatus.SHREDDED -> Tag("shredded", fg = c.onGreenDim, bg = c.greenDim)
        ShredStatus.SHREDDED_WITH_NOTES -> Tag("shredded · notes", fg = c.onAmberDim, bg = c.amberDim)
        ShredStatus.FAILED -> Tag("failed", fg = c.onRedDim, bg = c.redDim)
        ShredStatus.CANCELLED -> Tag("cancelled", fg = c.onAmberDim, bg = c.amberDim)
        ShredStatus.SKIPPED -> Tag("skipped", fg = c.muted, bg = c.surfaceAlt)
    }
}

// ── 4. Result ──────────────────────────────────────────────────────────────────────────────

@Composable
fun ShredResultScreen(spec: ShredSpec, results: List<ShredResult>, onDone: () -> Unit, onWipeFreeSpace: () -> Unit) {
    val c = Ashes.colors
    val shredded = results.count { it.status == ShredStatus.SHREDDED || it.status == ShredStatus.SHREDDED_WITH_NOTES }
    val failed = results.count { it.status == ShredStatus.FAILED }
    val cancelled = results.any { it.status == ShredStatus.CANCELLED || it.status == ShredStatus.SKIPPED }
    val bytes = results.filter { it.deleted }.sumOf { it.bytes }
    val title = when {
        cancelled -> "Cancelled"
        failed == 0 && shredded == results.size -> "Files shredded"
        else -> "Finished with problems"
    }

    Page(
        title = title,
        subtitle = "$shredded of ${results.size} shredded · ${spec.algorithm.name}",
        bottomBar = {
            BottomActionBar {
                if (spec.recommendFreeSpacePass && shredded > 0) {
                    Button(
                        onClick = onWipeFreeSpace,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    ) { Text("Wipe free space now", style = MaterialTheme.typography.labelLarge) }
                    OutlinedButton(
                        onClick = onDone,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        border = BorderStroke(1.dp, c.border),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text),
                    ) { Text("Done", style = MaterialTheme.typography.labelLarge) }
                } else {
                    Button(
                        onClick = onDone,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    ) { Text("Done", style = MaterialTheme.typography.labelLarge) }
                }
            }
        },
    ) {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    cancelled -> IconBadge(Icons.Filled.Info, c.muted, c.surfaceAlt, size = 44.dp)
                    failed > 0 -> IconBadge(Icons.Filled.Close, c.red, c.redDim, size = 44.dp)
                    results.any { it.status == ShredStatus.SHREDDED_WITH_NOTES } -> IconBadge(Icons.Filled.Warning, c.amber, c.amberDim, size = 44.dp)
                    else -> IconBadge(Icons.Filled.CheckCircle, c.green, c.greenDim, size = 44.dp)
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    when {
                        cancelled -> "Stopped on request. Files already shredded stay shredded."
                        failed > 0 -> "$failed file(s) could not be shredded. Each one says why below."
                        else -> "${Bytes.human(bytes)} overwritten with ${spec.algorithm.passCount} pass${if (spec.algorithm.passCount == 1) "" else "es"}, then deleted."
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = c.text,
                )
            }
        }

        if (spec.recommendFreeSpacePass && shredded > 0) {
            Panel(background = c.amberDim, border = c.amberDim) {
                Text("One more step on this phone", style = MaterialTheme.typography.titleSmall, color = c.onAmberDim)
                Text(
                    "The storage is copy-on-write (F2FS): the old blocks of these files may still hold their last contents. A 1-pass free-space wipe covers them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onAmberDim,
                )
            }
        }

        SectionLabel("Files")
        Panel(padding = 0.dp, spacing = 0.dp) {
            results.forEachIndexed { i, r ->
                if (i > 0) Hairline()
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name, style = MaterialTheme.typography.titleSmall, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(12.dp))
                        StatusTag(r.status)
                    }
                    Text(
                        "${Bytes.human(r.bytes)} · ${r.passesDone} of ${r.passCount} passes" +
                            (r.verify?.let { " · verify " + if (it.passed) "passed" else "FAILED" } ?: "") +
                            (if (r.renamed) " · renamed" else "") + (if (r.truncated) " · emptied" else "") + (if (r.deleted) " · deleted" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted,
                    )
                    r.error?.let { Note(it, color = c.onRedDim) }
                    r.notes.forEach { Note(it, color = c.onAmberDim) }
                }
            }
        }
    }
}
