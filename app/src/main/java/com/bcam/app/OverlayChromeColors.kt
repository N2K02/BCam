package com.bcam.app

import kotlin.math.pow

/** Only the floating control panel, not captured media or the launcher.
 * The role values are supplied by the shared platform palette. */
internal data class OverlayChromeColors(
    val panel: Int,
    val outline: Int,
    val action: Int,
    val neutralIcon: Int,
    val dark: Boolean,
) {
    companion object {
        const val PANEL_ALPHA = 0xF2

        fun fromRoles(surface: Int, outline: Int, primary: Int, onSurface: Int,
                      onSurfaceVariant: Int, dark: Boolean): OverlayChromeColors {
            val panel = withAlpha(surface, PANEL_ALPHA)
            return OverlayChromeColors(panel, outline,
                readable(primary, onSurface, panel), readable(onSurfaceVariant, onSurface, panel), dark)
        }

        private fun withAlpha(color: Int, alpha: Int) = (color and 0xFFFFFF) or (alpha shl 24)
        private fun channel(color: Int, shift: Int) = (color ushr shift) and 255
        private fun luminance(color: Int): Double {
            fun linear(c: Int): Double {
                val scaled = c / 255.0
                return if (scaled <= 0.04045) scaled / 12.92 else ((scaled + 0.055) / 1.055).pow(2.4)
            }
            return .2126 * linear(channel(color, 16)) + .7152 * linear(channel(color, 8)) +
                .0722 * linear(channel(color, 0))
        }
        private fun composite(panel: Int, backdrop: Int): Int {
            val a = channel(panel, 24)
            fun channelOver(shift: Int) =
                (channel(panel, shift) * a + channel(backdrop, shift) * (255 - a) + 127) / 255
            return (0xFF shl 24) or (channelOver(16) shl 16) or (channelOver(8) shl 8) or channelOver(0)
        }
        private fun contrast(a: Int, b: Int): Double {
            val x = luminance(a); val y = luminance(b)
            return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
        }
        internal fun worstContrast(ink: Int, panel: Int): Double = minOf(
            contrast(ink, composite(panel, 0xFF000000.toInt())),
            contrast(ink, composite(panel, 0xFFFFFFFF.toInt())),
        )
        private fun readable(ink: Int, fallback: Int, panel: Int): Int =
            if (worstContrast(ink, panel) >= 4.5) ink
            else if (worstContrast(fallback, panel) >= 4.5) fallback
            else listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()).maxBy { worstContrast(it, panel) }
    }

    /** Preserve recording red, pause amber, preparing blue, saving green. */
    fun status(kind: Status): Int {
        val color = when (kind) {
            Status.RECORDING -> if (dark) 0xFFFF0000 else 0xFFB3261E
            Status.PAUSED -> if (dark) 0xFFFF9800 else 0xFF965000
            Status.PREPARING -> if (dark) 0xFF2196F3 else 0xFF1565C0
            Status.SAVING -> if (dark) 0xFF4CAF50 else 0xFF267238
        }
        return color.toInt()
    }

    enum class Status { RECORDING, PAUSED, PREPARING, SAVING }
}
