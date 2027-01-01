package com.bcam.app

import org.junit.Assert.*
import org.junit.Test

class OverlayChromeColorsTest {
    @Test fun systemRolesAndPanelOpacityAcrossDarkAndLight() {
        val dark = OverlayChromeColors.fromRoles(0xFF202020.toInt(), 0xFF444444.toInt(),
            0xFFB9C2FF.toInt(), 0xFFECECEC.toInt(), 0xFFC5C5C5.toInt(), true)
        val light = OverlayChromeColors.fromRoles(0xFFF2F0F8.toInt(), 0xFF74747A.toInt(),
            0xFF345396.toInt(), 0xFF1B1B20.toInt(), 0xFF43434A.toInt(), false)
        assertEquals(0xF2202020.toInt(), dark.panel)
        assertEquals(0xF2F2F0F8.toInt(), light.panel)
        assertEquals(0xFFB9C2FF.toInt(), dark.action)
        assertEquals(0xFF345396.toInt(), light.action)
        for (palette in listOf(dark, light)) {
            assertTrue(OverlayChromeColors.worstContrast(palette.action,palette.panel) >= 4.5)
            assertTrue(OverlayChromeColors.worstContrast(palette.neutralIcon,palette.panel) >= 4.5)
            for (status in OverlayChromeColors.Status.entries)
                assertTrue(status.name, OverlayChromeColors.worstContrast(palette.status(status),palette.panel) >= 3)
            assertEquals(4,OverlayChromeColors.Status.entries.map(palette::status).distinct().size)
        }
    }
    @Test fun badRoleUsesReadableFallbackWithoutChangingPanel() {
        val p = OverlayChromeColors.fromRoles(0xFF101010.toInt(),0xFF444444.toInt(),
            0xFF151515.toInt(),0xFFF0F0F0.toInt(),0xFF111111.toInt(),true)
        assertEquals(0xFFF0F0F0.toInt(),p.action)
        assertEquals(p.action,p.neutralIcon)
    }
}
