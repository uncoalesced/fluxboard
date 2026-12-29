// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.uncoalesced.stickykeys.keyboardcore.ime.oneHandedTrayColor
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch1Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch2Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch3Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch4Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch5Decorations
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeChallengeRegressionTest {
    private val newPresetIds =
        listOf(
            "preset_crimson_obsidian_dark",
            "preset_crimson_obsidian_light",
            "preset_oxblood_charcoal_dark",
            "preset_oxblood_charcoal_light",
            "preset_onyx_minimal_dark",
            "preset_onyx_minimal_light",
            "preset_arachnid_web_dark",
            "preset_arachnid_web_light",
            "preset_indigo_wasd_light",
            "preset_indigo_wasd_dark",
            "preset_frost_white_light",
            "preset_frost_white_dark",
            "preset_tactile_monochrome_dark",
            "preset_tactile_monochrome_light",
            "preset_nocturne_ivory_dark",
            "preset_nocturne_ivory_light",
            "preset_caramel_boba_light",
            "preset_caramel_boba_dark",
            "preset_lemon_crate_dark",
            "preset_lemon_crate_light",
            "preset_walnut_craft_dark",
            "preset_walnut_craft_light",
            "preset_clover_moss_dark",
            "preset_clover_moss_light",
            "preset_prism_neon_dark",
            "preset_prism_neon_light",
            "preset_volt_split_dark",
            "preset_volt_split_light",
            "preset_tangerine_mint_dark",
            "preset_tangerine_mint_light",
            "preset_orchid_glass_dark",
            "preset_orchid_glass_light",
            "preset_kawaii_paw_light",
            "preset_kawaii_paw_dark",
            "preset_monochrome_sunbeam_dark",
            "preset_monochrome_sunbeam_light",
            "preset_cocoa_frost_light",
            "preset_cocoa_frost_dark",
            "preset_watermelon_slice_light",
            "preset_watermelon_slice_dark",
        )

    private fun resolveThemesDir(): File {
        val direct = File("src/main/assets/themes")
        if (direct.isDirectory) return direct
        return File("keyboard-core/src/main/assets/themes")
    }

    private fun composite(
        fg: Color,
        bg: Color,
    ): Color {
        val fa = fg.alpha
        val ba = bg.alpha
        val outA = fa + ba * (1f - fa)
        if (outA <= 0f) return Color.Transparent
        return Color(
            red = (fg.red * fa + bg.red * ba * (1f - fa)) / outA,
            green = (fg.green * fa + bg.green * ba * (1f - fa)) / outA,
            blue = (fg.blue * fa + bg.blue * ba * (1f - fa)) / outA,
            alpha = outA,
        )
    }

    private fun contrastRatio(
        a: Color,
        b: Color,
    ): Float {
        fun channel(v: Float): Float =
            if (v <= 0.03928f) {
                v / 12.92f
            } else {
                ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            }

        fun luminance(c: Color): Float =
            0.2126f * channel(c.red) + 0.7152f * channel(c.green) + 0.0722f * channel(c.blue)
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    private fun loadNewPresets(): List<KeyboardTheme> {
        val dir = resolveThemesDir()
        return newPresetIds.map { id ->
            val file = File(dir, "${id.removePrefix("preset_")}.json")
            KeyboardTheme.fromJson(file.readText())
        }
    }

    @Test
    fun `spacebarGradientEnd preserves accessible contrast with spacebarFg`() {
        for (theme in loadNewPresets()) {
            val endColor = theme.roleColors.spacebarGradientEnd ?: continue
            val fg = theme.roleColors.spacebarFg ?: theme.colors.onSurfaceVariant
            val cr = contrastRatio(fg, endColor)
            assertTrue(
                "${theme.id} spacebarFg/spacebarGradientEnd contrast $cr < 4.5",
                cr >= 4.5f,
            )
        }
    }

    @Test
    fun `toolbarAccent remains distinct from toolbarSurface for media and chevron icons`() {
        for (theme in loadNewPresets()) {
            val toolbarSurface = theme.roleColors.toolbarSurface ?: theme.colors.surface
            val toolbarAccent = theme.roleColors.toolbarAccent ?: theme.colors.primary
            val cr = contrastRatio(toolbarAccent, toolbarSurface)
            assertTrue(
                "${theme.id} toolbarAccent/toolbarSurface icon contrast $cr < 3.0",
                cr >= 3.0f,
            )
        }
    }

    @Test
    fun `borderless presets remain visible in mini keyboard preview cards`() {
        for (theme in loadNewPresets()) {
            if (theme.keyStyle.capStyle != KeyCapStyle.BORDERLESS) continue
            val keyFill = theme.keyStyle.resolveFill(theme.colors.surface)
            val compositedDash = composite(keyFill.copy(alpha = 0.4f), theme.colors.background)
            val cr = contrastRatio(compositedDash, theme.colors.background)
            assertTrue(
                "${theme.id} BORDERLESS preview dash contrast $cr < 1.3",
                cr >= 1.3f,
            )
        }
    }

    @Test
    fun `one handed side gutter maintains readable contrast over tray color`() {
        for (theme in loadNewPresets()) {
            val tray = oneHandedTrayColor(theme.colors.background, theme.isLight)
            val gutterBg =
                composite(theme.colors.surfaceVariant.copy(alpha = 0.85f), tray)
            val cr = contrastRatio(theme.colors.onSurfaceVariant, gutterBg)
            assertTrue(
                "${theme.id} OneHandedSideGutter contrast $cr < 4.5",
                cr >= 4.5f,
            )
        }
    }

    @Test
    fun `all batch decorations survive zero tiny sizes and degenerate grid coordinates`() {
        val decorationIds =
            listOf(
                Batch1Decorations.OXBLOOD_CHARCOAL,
                Batch1Decorations.ONYX_MINIMAL,
                Batch1Decorations.ARACHNID_WEB,
                Batch2Decorations.INDIGO_WASD,
                Batch2Decorations.NOCTURNE_IVORY,
                Batch3Decorations.CARAMEL_BOBA,
                Batch3Decorations.LEMON_CRATE,
                Batch3Decorations.WALNUT_CRAFT,
                Batch3Decorations.CLOVER_MOSS,
                Batch4Decorations.PRISM_NEON,
                Batch4Decorations.VOLT_SPLIT,
                Batch4Decorations.TANGERINE_MINT,
                Batch4Decorations.ORCHID_GLASS,
                Batch5Decorations.KAWAII_PAW,
                Batch5Decorations.MONOCHROME_SUNBEAM,
                Batch5Decorations.COCOA_FROST,
                Batch5Decorations.WATERMELON_SLICE,
            )
        val drawScope = CanvasDrawScope()
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).asImageBitmap()
        val canvas = Canvas(bitmap)
        val sizes = listOf(Size.Zero, Size(1f, 1f), Size(12f, 8f))
        val keys = listOf("q", "w", "SPACE", "ENTER", "SHIFT", "NAV_UP")

        for (id in decorationIds) {
            for (isLight in listOf(false, true)) {
                for (sz in sizes) {
                    drawScope.draw(
                        density = Density(1f),
                        layoutDirection = LayoutDirection.Ltr,
                        canvas = canvas,
                        size = sz,
                    ) {
                        ThemeDecorations.drawPanelBackground(this, id, isLight = isLight)
                    }
                    for (key in keys) {
                        for ((row, rowCount) in listOf(0 to 0, 0 to 1, 4 to 5)) {
                            for ((col, colCount) in listOf(-1 to 0, 0 to 1)) {
                                ThemeDecorations.keyFill(
                                    id,
                                    key,
                                    row,
                                    rowCount,
                                    col,
                                    colCount,
                                    isLight,
                                )
                                ThemeDecorations.keyText(
                                    id,
                                    key,
                                    row,
                                    rowCount,
                                    col,
                                    colCount,
                                    isLight,
                                )
                                ThemeDecorations.keyBorder(
                                    id,
                                    key,
                                    row,
                                    rowCount,
                                    col,
                                    colCount,
                                    isLight,
                                )
                                ThemeDecorations.keyHaze(
                                    id,
                                    key,
                                    row,
                                    rowCount,
                                    col,
                                    colCount,
                                    isLight,
                                )
                                ThemeDecorations.keyGradientBrush(
                                    id,
                                    key,
                                    row,
                                    rowCount,
                                    col,
                                    colCount,
                                    sz,
                                    isLight,
                                )
                                drawScope.draw(
                                    density = Density(1f),
                                    layoutDirection = LayoutDirection.Ltr,
                                    canvas = canvas,
                                    size = sz,
                                ) {
                                    ThemeDecorations.drawKeyOverlay(
                                        scope = this,
                                        decorationId = id,
                                        keyOutput = key,
                                        rowIndex = row,
                                        rowCount = rowCount,
                                        colIndex = col,
                                        colCount = colCount,
                                        cornerPx = 4f,
                                        isPressed = true,
                                        isLight = isLight,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
