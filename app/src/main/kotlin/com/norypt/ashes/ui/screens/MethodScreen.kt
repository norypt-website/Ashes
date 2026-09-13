package com.norypt.ashes.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.algorithms.PassPattern
import com.norypt.ashes.algorithms.Preset
import com.norypt.ashes.algorithms.VerifyPolicy
import com.norypt.ashes.algorithms.WipeAlgorithm
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.ui.AppViewModel
import com.norypt.ashes.ui.Estimates
import com.norypt.ashes.ui.MethodChoice
import com.norypt.ashes.ui.theme.Ashes

/**
 * Method picker for either job: [bytes] is what will be overwritten per pass (a volume's free
 * space, or the picked files' total), so the time and wear estimates hold for both.
 */
@Composable
fun MethodScreen(subtitle: String, bytes: Long, onBack: () -> Unit, onChoose: (MethodChoice) -> Unit) {
    val c = Ashes.colors
    var selectedId by rememberSaveable { mutableStateOf(Preset.ONE_PASS.algorithmId) }
    var verify by rememberSaveable { mutableStateOf(AppViewModel.defaultVerify(Preset.ONE_PASS.algorithmId)) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val selected = AlgorithmRegistry.byId(selectedId)

    fun select(id: String) {
        selectedId = id
        verify = AppViewModel.defaultVerify(id)
    }

    Page(
        title = "Choose a method",
        subtitle = subtitle,
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(selected.name, style = MaterialTheme.typography.labelLarge, color = c.text, modifier = Modifier.weight(1f))
                    Text(
                        "≈ ${Bytes.duration(Estimates.etaMillis(bytes, selected.passCount, verify))}",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.muted,
                    )
                }
                Button(
                    onClick = { onChoose(MethodChoice(selectedId, verify)) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                ) { Text("Continue", style = MaterialTheme.typography.labelLarge) }
            }
        },
    ) {
        SectionLabel("Quick picks")
        Preset.entries.forEach { preset ->
            val alg = preset.algorithm
            PresetCard(
                title = preset.label,
                subtitle = alg.name,
                tagline = preset.tagline,
                selected = selectedId == alg.id,
                eta = Bytes.duration(Estimates.etaMillis(bytes, alg.passCount, AppViewModel.defaultVerify(alg.id))),
                wear = Estimates.wearLabel(alg.passCount),
                recommended = preset == Preset.ONE_PASS,
                onClick = { select(alg.id) },
            )
        }

        OutlinedButton(
            onClick = { showAll = !showAll },
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, c.border),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.text),
        ) { Text(if (showAll) "Hide the full list" else "All ${AlgorithmRegistry.all.size} standards") }

        if (showAll) {
            Panel(padding = 0.dp, spacing = 0.dp) {
                AlgorithmRegistry.all.forEachIndexed { i, alg ->
                    if (i > 0) Hairline()
                    AlgorithmRow(alg, selectedId == alg.id) { select(alg.id) }
                }
            }
        }

        SectionLabel("Selected")
        Panel(background = c.accentDim, border = c.accentDim) {
            Text(selected.name, style = MaterialTheme.typography.titleMedium, color = c.onAccentDim)
            Text(selected.origin, style = MaterialTheme.typography.bodySmall, color = c.onAccentDim)
            Text(
                "Passes: " + selected.passes.joinToString(" · ") { p ->
                    when (val pat = p.pattern) {
                        is PassPattern.Fixed -> pat.hex
                        is PassPattern.Random -> "random"
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = c.onAccentDim,
            )
            Text(selected.flashNote, style = MaterialTheme.typography.bodySmall, color = c.onAccentDim)
        }

        SectionLabel("Read-back verification")
        val locked = selected.verify == VerifyPolicy.MANDATORY_FINAL
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val options = listOf(VerifyMode.NONE to "Off", VerifyMode.SAMPLED to "2 % sample", VerifyMode.FULL to "Every byte")
            options.forEachIndexed { i, (mode, label) ->
                SegmentedButton(
                    selected = verify == mode,
                    onClick = { verify = mode },
                    enabled = !(locked && mode == VerifyMode.NONE),
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = c.accentDim,
                        activeContentColor = c.onAccentDim,
                        activeBorderColor = c.border,
                        inactiveContainerColor = c.surface,
                        inactiveContentColor = c.text,
                        inactiveBorderColor = c.border,
                        disabledInactiveContentColor = c.mutedDeep,
                        disabledInactiveBorderColor = c.border,
                    ),
                ) { Text(label, style = MaterialTheme.typography.labelMedium) }
            }
        }
        Note(
            when {
                locked -> "This standard requires verification of the final pass; it cannot be turned off."
                selected.verify == VerifyPolicy.NONE -> "This standard specifies no verification. You can still add one."
                else -> "Reads the final pass back and compares it with what was written."
            },
        )
    }
}

@Composable
private fun PresetCard(
    title: String,
    subtitle: String,
    tagline: String,
    selected: Boolean,
    eta: String,
    wear: String,
    recommended: Boolean,
    onClick: () -> Unit,
) {
    val c = Ashes.colors
    Panel(
        modifier = Modifier.clickable(onClick = onClick),
        background = if (selected) c.accentDim else c.surface,
        border = if (selected) c.accent else c.border,
        borderWidth = if (selected) 2.dp else 1.dp,
        padding = 14.dp,
        spacing = 0.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.mutedDeep),
            )
            Column(Modifier.weight(1f).padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, color = c.text)
                    if (recommended) Tag("Recommended", fg = c.onGreenDim, bg = c.greenDim)
                }
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(tagline, style = MaterialTheme.typography.bodySmall, color = c.muted)
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag("≈ $eta", fg = c.muted, bg = if (selected) c.surface else c.surfaceAlt)
                    Tag("wear $wear", fg = c.muted, bg = if (selected) c.surface else c.surfaceAlt)
                }
            }
        }
    }
}

@Composable
private fun AlgorithmRow(alg: WipeAlgorithm, selected: Boolean, onClick: () -> Unit) {
    val c = Ashes.colors
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.mutedDeep))
        Column(Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)) {
            Text(alg.name, style = MaterialTheme.typography.titleSmall, color = c.text)
            Text("${alg.passCount} pass${if (alg.passCount > 1) "es" else ""} · ${alg.origin}", style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        Spacer(Modifier.width(4.dp))
    }
}
