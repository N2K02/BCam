package com.bcam.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guard the mRadio-aligned Settings layout. Home and app functionality stay independent. */
class SettingsConsistencyContractTest {
    @Test fun settingsUsesConsistentRowsAndUpdatePlacement() {
        val relative = "app/src/main/java/com/bcam/app/BCamComposeUi.kt"
        val source = listOf(File(relative), File("../$relative"))
            .firstOrNull { it.isFile }?.readText() ?: error("Missing $relative")
        val menu = source.substringAfter("if (page == BCamPage.SETTINGS) {", "")
        assertTrue("Settings menu section must exist", menu.isNotBlank())
        assertTrue("Settings has general group", menu.contains("N2K02SettingsGroup(title = \"General\")"))
        assertTrue("Settings has aligned navigation rows", menu.contains("N2K02SettingsRow(title = BCamPage.RECORDING.title"))
        assertTrue("Updates must remain available", menu.contains("N2K02SettingsRow(title = \"About & updates\""))
        val divider = menu.indexOf("N2K02SettingsGroup(title = \"App\")")
        val updates = menu.indexOf("N2K02SettingsRow(title = \"About & updates\"")
        assertTrue("App group must contain final About & updates row", divider >= 0 && updates > divider)
        assertTrue(menu.contains("N2K02SettingsToggleRow(title = \"Floating recording controls\""))
        assertTrue(menu.contains("N2K02SettingsGroup(title = \"Video\")"))
        assertTrue(menu.contains("N2K02SettingsGroup(title = \"Smart recording\")"))
        assertTrue(menu.contains("N2K02SettingsGroup(title = \"Audio\")"))
        assertTrue(menu.contains("N2K02SettingsGroup(title = \"File limits\")"))
        assertTrue(menu.contains("N2K02SettingsDivider()"))
        assertTrue(source.contains("onSelect(option); expanded = false"))
    }
}
