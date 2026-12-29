// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.layout

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.ime.CURRENCY_ALTERNATES
import com.uncoalesced.stickykeys.keyboardcore.ime.withLocalCurrency
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Verifies all 6 built-in OEM keyboard layout presets: metadata, validator compliance,
 * row weight balance, unique key IDs, authentic OEM keycap conventions, locale currency
 * substitution, description JSON persistence, and preset deletion protection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OemLayoutPresetsTest {
    private val presets = LayoutManager.buildPresetLayouts()

    private fun presetById(id: String): KeyboardLayoutConfig = presets.first { it.id == id }

    private fun findKey(
        rows: List<List<KeyDefinition>>,
        output: String,
    ): KeyDefinition? = rows.flatten().firstOrNull { it.output == output }

    @Test
    fun `all six built-in presets exist in order with expected ids names and descriptions`() {
        val expected =
            listOf(
                LayoutManager.DEFAULT_LAYOUT_ID to "FluxBoard",
                LayoutManager.ANDROID_PIXEL_LAYOUT_ID to "Android / Pixel",
                LayoutManager.SAMSUNG_LAYOUT_ID to "Samsung",
                LayoutManager.REDMI_LAYOUT_ID to "Redmi",
                LayoutManager.OPPO_LAYOUT_ID to "Oppo",
                LayoutManager.APPLE_LAYOUT_ID to "Apple",
            )

        assertEquals(6, presets.size)
        assertEquals(expected, presets.map { it.id to it.name })
        assertEquals(LayoutManager.BUILT_IN_PRESET_IDS, presets.map { it.id }.toSet())
        presets.forEach { preset ->
            assertTrue(
                "Preset ${preset.id} must have a non-empty description",
                preset.description.isNotBlank(),
            )
        }
    }

    @Test
    fun `all six presets pass LayoutValidator`() {
        presets.forEach { preset ->
            val result = LayoutValidator.validate(preset)
            assertEquals(
                "Preset ${preset.id} failed validation: $result",
                LayoutValidationResult.Valid,
                result,
            )
        }
    }

    @Test
    fun `every row on every OEM preset page and FluxBoard letters sums to 10 weight units`() {
        val pageNames = listOf("Letters", "Symbols 1", "Symbols 2")
        presets.forEach { preset ->
            preset.pages().forEachIndexed { pageIdx, rows ->
                // Existing FluxBoard symbol pages are pinned verbatim by SymbolPageLayoutTest
                // (primary row 3 = 11.0, shifted row 2 = 9.0), so assert their exact totals.
                val expectedTotals =
                    if (preset.id == LayoutManager.DEFAULT_LAYOUT_ID && pageIdx == 1) {
                        listOf(10.0f, 10.0f, 11.0f, 10.0f)
                    } else if (preset.id == LayoutManager.DEFAULT_LAYOUT_ID && pageIdx == 2) {
                        listOf(10.0f, 9.0f, 10.0f, 10.0f)
                    } else {
                        List(rows.size) { 10.0f }
                    }
                rows.forEachIndexed { rowIdx, row ->
                    val total = row.sumOf { it.weight.toDouble() }.toFloat()
                    assertEquals(
                        "${preset.id} ${pageNames[pageIdx]} row ${rowIdx + 1} weight sum",
                        expectedTotals[rowIdx],
                        total,
                        0.05f,
                    )
                }
            }
        }
    }

    @Test
    fun `every key id is unique within each page across all six presets`() {
        val pageNames = listOf("Letters", "Symbols 1", "Symbols 2")
        presets.forEach { preset ->
            preset.pages().forEachIndexed { pageIdx, rows ->
                val ids = rows.flatten().map { it.id }
                val duplicates = ids.groupBy { it }.filter { it.value.size > 1 }.keys
                assertTrue(
                    "${preset.id} ${pageNames[pageIdx]} has duplicate IDs: $duplicates",
                    duplicates.isEmpty(),
                )
            }
        }
    }

    @Test
    fun `apple preset omits comma and period on alpha row and uses iOS symbol layers`() {
        val apple = presetById(LayoutManager.APPLE_LAYOUT_ID)
        val alphaOutputs =
            apple.rows
                .flatten()
                .map { it.output }
                .toSet()

        assertFalse("Apple alpha row must not contain comma", "," in alphaOutputs)
        assertFalse("Apple alpha row must not contain period", "." in alphaOutputs)
        assertTrue(
            "Apple letter keys should be hint-free",
            apple.rows
                .take(3)
                .flatten()
                .all { it.hint == null },
        )
        assertEquals("123", findKey(apple.rows, "SYMBOLS")?.displayLabel)
        assertEquals("#+=", findKey(apple.symbolRows, "SYMBOLS_SHIFT")?.displayLabel)
        assertEquals("123", findKey(apple.symbolShiftedRows, "SYMBOLS_SHIFT")?.displayLabel)
    }

    @Test
    fun `samsung preset uses One UI symbol labels and wider spacebar`() {
        val samsung = presetById(LayoutManager.SAMSUNG_LAYOUT_ID)

        assertEquals("!#1", findKey(samsung.rows, "SYMBOLS")?.displayLabel)
        assertEquals("1/2", findKey(samsung.symbolRows, "SYMBOLS_SHIFT")?.displayLabel)
        assertEquals("2/2", findKey(samsung.symbolShiftedRows, "SYMBOLS_SHIFT")?.displayLabel)
        assertEquals(4.25f, findKey(samsung.rows, "SPACE")!!.weight, 0.001f)
    }

    @Test
    fun `android pixel preset uses Gboard symbol labels and digit hints`() {
        val pixel = presetById(LayoutManager.ANDROID_PIXEL_LAYOUT_ID)

        assertEquals("?123", findKey(pixel.rows, "SYMBOLS")?.displayLabel)
        assertEquals("=\\<", findKey(pixel.symbolRows, "SYMBOLS_SHIFT")?.displayLabel)
        assertEquals("?123", findKey(pixel.symbolShiftedRows, "SYMBOLS_SHIFT")?.displayLabel)
        val topHints = pixel.rows[0].map { it.hint }
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), topHints)
    }

    @Test
    fun `redmi and oppo presets carry expected action row labels and order`() {
        val redmi = presetById(LayoutManager.REDMI_LAYOUT_ID)
        val oppo = presetById(LayoutManager.OPPO_LAYOUT_ID)

        assertEquals("?123", findKey(redmi.rows, "SYMBOLS")?.displayLabel)
        assertEquals(
            listOf("SYMBOLS", "EMOJI", ",", "SPACE", ".", "ENTER"),
            redmi.rows.last().map { it.output },
        )
        assertEquals("?123", findKey(oppo.rows, "SYMBOLS")?.displayLabel)
        assertEquals(
            listOf("SYMBOLS", ",", "SPACE", ".", "EMOJI", "ENTER"),
            oppo.rows.last().map { it.output },
        )
    }

    @Test
    fun `withLocalCurrency swaps dollar key cleanly on all six presets`() {
        val symbols = listOf("\u00A3", "\u20AC", "\u20B9")
        presets.forEach { preset ->
            val dollarKey = findKey(preset.symbolRows, "$")
            assertNotNull("${preset.id} symbolRows must contain $ key", dollarKey)
            assertEquals(CURRENCY_ALTERNATES, dollarKey!!.alternates)

            symbols.forEach { localSymbol ->
                val swapped = withLocalCurrency(preset.symbolRows, localSymbol)
                val localKey = findKey(swapped, localSymbol)
                assertNotNull(
                    "${preset.id} should swap $ to $localSymbol",
                    localKey,
                )
                assertNull(
                    "${preset.id} should replace the shipped $ face with $localSymbol",
                    swapped.flatten().firstOrNull {
                        it.id == dollarKey.id && it.output == "$"
                    },
                )
                val alternates = localKey!!.alternates!!
                assertEquals(localSymbol, alternates[localKey.alternatesDefaultIndex])
                assertTrue("$" in alternates)
            }
        }
    }

    @Test
    fun `description persists across json round trip and defaults empty for legacy json`() {
        val withDesc = presetById(LayoutManager.APPLE_LAYOUT_ID)
        val json = withDesc.toJson()
        assertTrue(json.has("description"))
        assertEquals(
            withDesc.description,
            KeyboardLayoutConfig.fromJson(json.toString()).description,
        )

        val withoutDesc = withDesc.copy(description = "")
        val emptyJson = withoutDesc.toJson()
        assertFalse(emptyJson.has("description"))
        assertEquals("", KeyboardLayoutConfig.fromJson(emptyJson.toString()).description)
    }

    @Test
    fun `layoutManager seeds all presets protects deletion and falls back to default`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            File(context.filesDir, "layouts").deleteRecursively()
            val prefs = KeyboardPreferences(context)
            prefs.setActiveLayoutId("custom_missing_id")

            val manager =
                LayoutManager(context, prefs).also { mgr ->
                    withTimeout(5_000L) {
                        mgr.availableLayouts.first { it.isNotEmpty() }
                    }
                }

            val loadedIds = manager.availableLayouts.value.map { it.id }
            assertEquals(LayoutManager.BUILT_IN_PRESET_IDS, loadedIds.toSet())

            withTimeout(5_000L) {
                manager.activeLayout.first { it.id == LayoutManager.DEFAULT_LAYOUT_ID }
            }
            assertEquals("FluxBoard", manager.activeLayout.value.name)
            assertEquals(LayoutManager.DEFAULT_LAYOUT_ID, prefs.activeLayoutId.value)

            LayoutManager.BUILT_IN_PRESET_IDS.forEach { presetId ->
                manager.deleteCustomLayout(presetId)
            }
            manager.deleteCustomLayout("preset_future_guard")

            assertEquals(
                LayoutManager.BUILT_IN_PRESET_IDS,
                manager.availableLayouts.value
                    .map { it.id }
                    .toSet(),
            )
        }
}
