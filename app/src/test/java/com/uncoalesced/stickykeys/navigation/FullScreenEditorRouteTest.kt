// Engineered by uncoalesced
package com.uncoalesced.stickykeys.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenEditorRouteTest {
    @Test
    fun `editor routes hide bottom navigation dock`() {
        val editorRoutes =
            listOf(
                "trim_video/{uri}",
                "trim_video/content%3A%2F%2Fmedia%2F1",
                "studio/{uri}",
                "studio/content%3A%2F%2Fmedia%2F2",
                "studio_edit/{stickerId}",
                "studio_edit/abc-123",
            )
        editorRoutes.forEach { route ->
            assertTrue(
                "Expected full-screen editor route for $route",
                isFullScreenEditorRoute(route),
            )
        }
    }

    @Test
    fun `dock, settings, and removed legacy routes keep bottom navigation dock`() {
        val nonEditorRoutes =
            listOf(
                "stickers",
                "keyboard",
                "settings",
                "voice_settings",
                "theme_editor",
                "keyboard_preview",
                "layout_editor",
                "manage_categories",
                "convert_video/{uri}/{startMs}/{endMs}",
                "edit/{stickerId}",
                "crop/{uri}",
                "cutout/{uri}",
                "erase/{uri}",
                "save/{uri}",
                null,
                "",
                "   ",
            )
        nonEditorRoutes.forEach { route ->
            assertFalse("Expected dock route for $route", isFullScreenEditorRoute(route))
        }
    }
}
