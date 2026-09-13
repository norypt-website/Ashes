package com.norypt.ashes.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.norypt.ashes.BuildConfig
import com.norypt.ashes.R
import com.norypt.ashes.ui.theme.Ashes

/**
 * Page shell: the navy brand band (shield, wordmark, screen title), a scrolling column on the
 * page ground, and an optional pinned action bar. Every screen is built from this.
 */
@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Ashes.colors
    Scaffold(
        containerColor = c.bg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { BrandBand(title, subtitle, onBack) },
        bottomBar = { bottomBar?.invoke() },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .then(if (bottomBar == null) Modifier.navigationBarsPadding() else Modifier)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun BrandBand(title: String, subtitle: String?, onBack: (() -> Unit)?) {
    val c = Ashes.colors
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.band)
            .statusBarsPadding()
            .padding(start = if (onBack != null) 4.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.onBand) }
            }
            Image(painterResource(R.drawable.norypt_shield), contentDescription = "Norypt", modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text("Norypt", color = c.onBand, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.4.sp)
            Spacer(Modifier.weight(1f))
            Text("Ashes ${BuildConfig.VERSION_NAME}", color = c.onBandMuted, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.padding(start = if (onBack != null) 12.dp else 0.dp)) {
            Text(title, color = c.onBand, style = MaterialTheme.typography.headlineMedium)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = c.onBandMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Pinned bottom bar: surface, top hairline, safe-area padding. */
@Composable
fun BottomActionBar(content: @Composable ColumnScope.() -> Unit) {
    val c = Ashes.colors
    val line = c.border
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.surface)
            .drawBehind { drawLine(line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = Ashes.colors.muted,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

/** A card: 12 dp radius, hairline border, 16 dp padding. Tint and border are overridable. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    background: Color = Ashes.colors.surface,
    border: Color = Ashes.colors.border,
    borderWidth: Dp = 1.dp,
    padding: Dp = 16.dp,
    spacing: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .border(borderWidth, border, shape)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

@Composable
fun Hairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ashes.colors.border))
}

@Composable
fun KeyValue(key: String, value: String, emphasize: Boolean = false, valueColor: Color? = null) {
    val c = Ashes.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = c.muted, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasize) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor ?: c.text,
            modifier = Modifier.weight(1.3f),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
fun Note(text: String, color: Color = Ashes.colors.muted) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

@Composable
fun Tag(text: String, fg: Color, bg: Color) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(text, color = fg, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun IconBadge(icon: ImageVector, tint: Color, bg: Color, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

/** Label over value, on the alt surface; used in grids of live figures. */
@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    val c = Ashes.colors
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(c.surfaceAlt).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.muted)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = valueColor ?: c.text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun CapacityBar(fraction: Float, modifier: Modifier = Modifier) {
    val c = Ashes.colors
    Row(modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.surfaceHigh)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(c.accent))
    }
}

@Composable
fun BrandProgress(fraction: Float, modifier: Modifier = Modifier, color: Color = Ashes.colors.accent) {
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) },
        modifier = modifier.fillMaxWidth().height(8.dp),
        color = color,
        trackColor = Ashes.colors.surfaceHigh,
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable
fun Bullet(text: String, color: Color = Ashes.colors.text) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 8.dp, end = 10.dp).size(6.dp).clip(CircleShape).background(Ashes.colors.accent))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}
