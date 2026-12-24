package eu.kanade.presentation.yomikku

import androidx.compose.ui.graphics.Color

/**
 * Isolated design tokens for Yomikku.
 * Keeping custom colors and layout helpers here prevents merge conflicts
 * when Sync Upstream Komikku pulls backend updates.
 */
object YomikkuColors {
    val Background = Color(0xFF0B0E14)
    val Surface = Color(0xFF151A23)
    val Accent = Color(0xFF6366F1)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
}
