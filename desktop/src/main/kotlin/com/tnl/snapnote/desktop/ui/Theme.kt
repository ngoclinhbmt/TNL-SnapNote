package com.tnl.snapnote.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.BasicStroke
import java.awt.RenderingHints
import java.awt.image.BufferedImage

object C {
    val Brand = Color(0xFF0F5C63)
    val BrandSoft = Color(0xFFE6EFEF)
    val Red = Color(0xFFD92D20)
    val RedSoft = Color(0xFFFDECEA)
    val Bg = Color(0xFFF6F5F2)
    val Ink = Color(0xFF1C2430)
    val Muted = Color(0xFF4A5565)
    val Line = Color(0xFFE3E0D9)
    val Sep = Color(0xFFEEECE7)
    val Warn = Color(0xFFA13F06)
    val WarnBar = Color(0xFFB54708)
    val Desk = Color(0xFFE7E5E0)
}

@Composable
fun TnlTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = C.Brand, onPrimary = Color.White,
            primaryContainer = C.BrandSoft, onPrimaryContainer = Color(0xFF0A4247),
            secondary = C.Red, onSecondary = Color.White,
            background = C.Bg, onBackground = C.Ink,
            surface = Color.White, onSurface = C.Ink, onSurfaceVariant = C.Muted,
            outline = Color(0xFFDAD7D0), outlineVariant = C.Line, error = C.Red,
        ),
        content = content,
    )
}

/** Biểu tượng app vẽ bằng code (khay hệ thống + cửa sổ). */
object AppIcon {
    val awt: BufferedImage by lazy {
        val s = 64
        val img = BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = java.awt.Color(0x0F, 0x5C, 0x63)
        g.fillRoundRect(0, 0, s, s, 16, 16)
        g.color = java.awt.Color.WHITE
        g.fillRoundRect(14, 10, 36, 44, 6, 6)
        g.color = java.awt.Color(0xD9, 0x2D, 0x20)
        g.stroke = BasicStroke(3.5f)
        g.drawOval(19, 20, 26, 14)
        g.color = java.awt.Color(0x0F, 0x5C, 0x63)
        g.fillRect(20, 40, 22, 3)
        g.fillRect(20, 46, 14, 3)
        g.dispose()
        img
    }
    val bitmap: ImageBitmap by lazy { awt.toComposeImageBitmap() }
}
