package com.tnl.snapnote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object TnlColors {
    val Brand = Color(0xFF0F5C63)
    val BrandSoft = Color(0xFFE6EFEF)
    val Red = Color(0xFFD92D20)
    val RedSoft = Color(0xFFFDECEA)
    val Bg = Color(0xFFF6F5F2)
    val Ink = Color(0xFF1C2430)
    val Muted = Color(0xFF4A5565)
    val Line = Color(0xFFE3E0D9)
    val Warn = Color(0xFFA13F06)
    val WarnBar = Color(0xFFB54708)
}

@Composable
fun TnlTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = TnlColors.Brand,
            onPrimary = Color.White,
            primaryContainer = TnlColors.BrandSoft,
            onPrimaryContainer = Color(0xFF0A4247),
            secondary = TnlColors.Red,
            onSecondary = Color.White,
            background = TnlColors.Bg,
            onBackground = TnlColors.Ink,
            surface = Color.White,
            onSurface = TnlColors.Ink,
            onSurfaceVariant = TnlColors.Muted,
            outline = Color(0xFFDAD7D0),
            outlineVariant = TnlColors.Line,
            error = TnlColors.Red,
        ),
        content = content,
    )
}
