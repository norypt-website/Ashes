package com.norypt.ashes.ui.screens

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.platform.device.PreflightCheck
import com.norypt.ashes.platform.device.PreflightReport
import com.norypt.ashes.ui.Estimates
import com.norypt.ashes.ui.Screen
import com.norypt.ashes.ui.theme.Ashes

@Composable
fun PreflightScreen(
    screen: Screen.Preflight,
    report: PreflightReport?,
    keepScreenOn: Boolean,
    onKeepScreenOn: (Boolean) -> Unit,
    acknowledged: Boolean,
    onAcknowledge: (Boolean) -> Unit,
    debugCapGib: String?,
    onDebugCap: (String) -> Unit,
    onRecheck: () -> Unit,
    onBack: () -> Unit,
    onStart: () -> Unit,
) {
    val c = Ashes.colors
    val alg = AlgorithmRegistry.byId(screen.algorithmId)
    val canStart = report?.canStart == true && acknowledged

    Page(
        title = "Before we start",
        subtitle = alg.name,
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                Button(
                    onClick = onStart,
                    enabled = canStart,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent, disabledContainerColor = c.surfaceHigh, disabledContentColor = c.mutedDeep),
                ) {
                    Text(
                        when {
                            canStart -> "Start wipe"
                            report == null -> "Checking…"
                            !report.canStart -> "Resolve the checks above"
                            else -> "Confirm the note below to start"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        },
    ) {
        if (report != null) {
            val grid = listOf(
                "Volume" to report.target.label,
                "Free to overwrite" to Bytes.human(report.target.availableBytes),
                "Passes" to alg.passCount.toString(),
                "Verification" to when (screen.verify) {
                    VerifyMode.NONE -> "off"
                    VerifyMode.SAMPLED -> "2 % sample"
                    VerifyMode.FULL -> "every byte"
                },
                "Estimated time" to "≈ " + Bytes.duration(Estimates.etaMillis(report.target.availableBytes, alg.passCount, screen.verify)),
                "Flash wear" to Estimates.wearLabel(alg.passCount),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                grid.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (k, v) -> StatTile(k, v, Modifier.weight(1f)) }
                    }
                }
            }
        }

        SectionLabel("Checks")
        Panel(padding = 0.dp, spacing = 0.dp) {
            if (report == null) {
                Text("Reading battery, temperature and storage…", color = c.muted, modifier = Modifier.padding(16.dp))
            } else {
                report.checks.forEachIndexed { i, check ->
                    if (i > 0) Hairline()
                    CheckRow(check)
                }
            }
        }
        TextButton(onClick = onRecheck) { Text("Check again", color = c.accent) }

        SectionLabel("Options")
        Panel(padding = 0.dp, spacing = 0.dp) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep the screen on", style = MaterialTheme.typography.titleSmall, color = c.text)
                    Note("Recommended for multi-pass runs: Android limits how long background work may run.")
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = keepScreenOn,
                    onCheckedChange = onKeepScreenOn,
                    colors = SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent, uncheckedTrackColor = c.surfaceHigh, uncheckedBorderColor = c.border, uncheckedThumbColor = c.muted),
                )
            }
            Hairline()
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
                Checkbox(
                    checked = acknowledged,
                    onCheckedChange = onAcknowledge,
                    colors = CheckboxDefaults.colors(checkedColor = c.accent, checkmarkColor = c.onAccent, uncheckedColor = c.mutedDeep),
                )
                Column(Modifier.padding(top = 12.dp)) {
                    Text("I understand the phone will be full while this runs", style = MaterialTheme.typography.titleSmall, color = c.text)
                    Note("Android will show a storage warning and may clear other apps' caches. Nothing of yours is deleted, and the space comes back the moment the wipe ends.")
                }
            }
        }

        if (debugCapGib != null) {
            SectionLabel("Developer")
            OutlinedTextField(
                value = debugCapGib,
                onValueChange = onDebugCap,
                label = { Text("Limit fill to (GiB); blank wipes all free space") },
                supportingText = { Text("Debug builds only. A capped run is a partial wipe and is reported as one.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.border, focusedLabelColor = c.accent, unfocusedLabelColor = c.muted, cursorColor = c.accent),
            )
        }
    }
}

@Composable
private fun CheckRow(check: PreflightCheck) {
    val c = Ashes.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        when {
            !check.ok -> IconBadge(Icons.Filled.Close, c.red, c.redDim, size = 32.dp)
            check.blocking -> IconBadge(Icons.Filled.CheckCircle, c.green, c.greenDim, size = 32.dp)
            else -> IconBadge(Icons.Filled.Info, c.accent, c.accentDim, size = 32.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(check.title, style = MaterialTheme.typography.titleSmall, color = if (check.ok) c.text else c.red)
            Note(check.detail)
        }
    }
}
