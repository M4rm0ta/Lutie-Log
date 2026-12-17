package com.example.lutielog.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeControllerTest {
    private val art = ClassicTheme.copy(id = "art.ink", displayName = "蓝墨手记")
    private val themes = listOf(ClassicTheme, art)

    @Test fun missingAndRetiredPreferencesUseTheDefault() {
        for (savedId in listOf(null, "retired")) {
            val controller = StoredThemeController(themes, savedId) { error("Unexpected write") }
            assertSame(ClassicTheme, controller.activeTheme.value)
            assertEquals(themes, controller.availableThemes)
        }
    }

    @Test fun validSelectionIsPersistedOnceAndRestoredById() {
        val writes = mutableListOf<String>()
        val controller = StoredThemeController(themes, null) { writes.add(it) }
        assertTrue(controller.selectTheme(art.id))
        assertTrue(controller.selectTheme(art.id))
        assertSame(art, controller.activeTheme.value)
        assertEquals(listOf(art.id), writes)
        val renamed = art.copy(displayName = "新名字")
        val restored = StoredThemeController(listOf(ClassicTheme, renamed), writes.single()) {}
        assertSame(renamed, restored.activeTheme.value)
    }

    @Test fun unknownSelectionPreservesTheActiveThemeAndPreference() {
        val controller = StoredThemeController(themes, art.id) { error("Unexpected write") }
        assertFalse(controller.selectTheme("unknown"))
        assertSame(art, controller.activeTheme.value)
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateIdsCannotShadowTheDefault() {
        StoredThemeController(listOf(ClassicTheme, ClassicTheme.copy(displayName = "重名")), null) {}
    }

    @Test fun finishAppearanceAndSystemChoiceAreIndependent() {
        val black = art.copy(id = "handset.black", preferredDark = true)
        val silver = art.copy(id = "handset.silver", preferredDark = false)
        val writes = mutableListOf<Boolean>()
        val controller = StoredThemeController(listOf(ClassicTheme, black, silver), black.id,
            saveFollowSystem = { writes.add(it) }, saveId = {})
        assertTrue(black.useDarkColors(systemDark = false, followSystem = controller.followSystem.value))
        assertFalse(silver.useDarkColors(systemDark = true, followSystem = false))
        assertTrue(ClassicTheme.useDarkColors(systemDark = true, followSystem = false))
        controller.setFollowSystem(true)
        controller.setFollowSystem(true)
        controller.selectTheme(silver.id)
        assertTrue(controller.followSystem.value)
        assertTrue(silver.useDarkColors(systemDark = true, followSystem = true))
        assertFalse(black.useDarkColors(systemDark = false, followSystem = true))
        assertEquals(listOf(true), writes)
        val restored = StoredThemeController(listOf(ClassicTheme, black, silver), silver.id,
            followSystemInitially = writes.single(), saveId = {})
        assertTrue(restored.followSystem.value)
        assertSame(silver, restored.activeTheme.value)
    }
}
