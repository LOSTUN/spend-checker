package com.spendchecker.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/*
 * One accent (deep teal, matching the app icon) on neutral surfaces. Categories and payment modes
 * are told apart by icon and label, not by colour; the only other colour is green for money in.
 * "Tertiary" is deliberately the same teal family, so nothing orange or purple sneaks in.
 * Contrast of every text colour on its background is at least 4.5:1 in both themes.
 */
private val Light = lightColorScheme(
    primary = Color(0xFF0F5C4D), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE2), onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4A635C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8DF), onSecondaryContainer = Color(0xFF06201A),
    tertiary = Color(0xFF0F5C4D), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCDEBE2), onTertiaryContainer = Color(0xFF00201A),
    background = Color(0xFFF6FAF8), onBackground = Color(0xFF171D1B),
    surface = Color(0xFFF6FAF8), onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFDBE5E0), onSurfaceVariant = Color(0xFF3F4945),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F5F2),
    surfaceContainer = Color(0xFFEAEFEC), surfaceContainerHigh = Color(0xFFE4E9E6),
    surfaceContainerHighest = Color(0xFFDEE4E1),
    outline = Color(0xFF6F7975), outlineVariant = Color(0xFFBFC9C4),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8AD5C2), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF005143), onPrimaryContainer = Color(0xFFA6F2DE),
    secondary = Color(0xFFB1CCC3), onSecondary = Color(0xFF1C352F),
    secondaryContainer = Color(0xFF334B44), onSecondaryContainer = Color(0xFFCCE8DF),
    tertiary = Color(0xFF8AD5C2), onTertiary = Color(0xFF00382D),
    tertiaryContainer = Color(0xFF005143), onTertiaryContainer = Color(0xFFA6F2DE),
    background = Color(0xFF0E1513), onBackground = Color(0xFFDEE4E1),
    surface = Color(0xFF0E1513), onSurface = Color(0xFFDEE4E1),
    surfaceVariant = Color(0xFF3F4945), onSurfaceVariant = Color(0xFFBFC9C4),
    // Cards use surfaceContainerLowest; in dark it sits a step above the background so cards still read as cards.
    surfaceContainerLowest = Color(0xFF1A2120), surfaceContainerLow = Color(0xFF171D1B),
    surfaceContainer = Color(0xFF1B211F), surfaceContainerHigh = Color(0xFF252B29),
    surfaceContainerHighest = Color(0xFF303634),
    outline = Color(0xFF89938F), outlineVariant = Color(0xFF3F4945),
)

@Composable
fun SpendTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

/** Money in is the one place green appears; money out uses the normal text colour. */
object MoneyColors {
    val moneyIn: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFF7FD99A) else Color(0xFF1B7F3B)
}

/** Shared spacing so every tab lines up: 8 between related things, 16 for screen edges, 24 between sections. */
object Spacing {
    val small = 8.dp
    val medium = 16.dp
    val large = 24.dp
}

/**
 * Tonal steps of the accent for parts of one whole (the "Spent via" bar): same hue, falling strength,
 * so the split reads without adding colours.
 */
@Composable
fun accentStep(i: Int): Color {
    val c = MaterialTheme.colorScheme
    val steps = floatArrayOf(1f, 0.7f, 0.45f, 0.28f)
    return lerp(c.surfaceContainerHigh, c.primary, steps[i.coerceAtMost(steps.size - 1)])
}
