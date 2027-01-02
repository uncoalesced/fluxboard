// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.layout

import android.content.Context
import android.util.Log
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.writeFileAtomically
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardLayouts
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LayoutManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val keyboardPreferences: KeyboardPreferences,
    ) {
        private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val customLayoutsDir = File(context.filesDir, "layouts")

        private val _availableLayouts = MutableStateFlow<List<KeyboardLayoutConfig>>(emptyList())
        val availableLayouts: StateFlow<List<KeyboardLayoutConfig>> =
            _availableLayouts
                .asStateFlow()

        private val _activeLayout = MutableStateFlow(buildDefaultLayout())
        val activeLayout: StateFlow<KeyboardLayoutConfig> = _activeLayout.asStateFlow()

        private val catalogMutex = Mutex()

        @Volatile
        private var catalogLoaded = false

        init {
            coroutineScope.launch {
                loadActiveLayoutOnly(keyboardPreferences.activeLayoutId.value)
            }
            coroutineScope.launch {
                _availableLayouts.subscriptionCount.filter { it > 0 }.first()
                ensureCatalogLoaded()
            }

            keyboardPreferences.activeLayoutId
                .onEach { layoutId ->
                    val layouts = _availableLayouts.value
                    if (layouts.isNotEmpty()) {
                        applyResolution(layouts, layoutId)
                    } else {
                        loadActiveLayoutOnly(layoutId)
                    }
                }.launchIn(coroutineScope)

            _availableLayouts
                .onEach { layouts ->
                    applyResolution(layouts, keyboardPreferences.activeLayoutId.value)
                }.launchIn(coroutineScope)
        }

        /** Idempotently loads all built-in OEM presets and custom layout files for editor UI. */
        suspend fun ensureCatalogLoaded() {
            if (catalogLoaded) return
            catalogMutex.withLock {
                if (catalogLoaded) return
                loadLayouts()
                catalogLoaded = true
            }
        }

        private suspend fun loadActiveLayoutOnly(activeId: String) {
            val resolved =
                withContext(Dispatchers.IO) {
                    val customFile = File(customLayoutsDir, "$activeId.json")
                    if (customFile.exists()) {
                        val parsed =
                            runCatching { KeyboardLayoutConfig.fromJson(customFile.readText()) }
                                .getOrNull()
                        if (parsed != null &&
                            LayoutValidator.validate(parsed) is LayoutValidationResult.Valid
                        ) {
                            return@withContext parsed
                        }
                    }
                    when (activeId) {
                        DEFAULT_LAYOUT_ID -> buildDefaultLayout()
                        else -> buildPresetLayouts().firstOrNull { it.id == activeId }
                    }
                }
            if (resolved != null) {
                if (keyboardPreferences.activeLayoutId.value == activeId) {
                    _activeLayout.value = resolved
                }
            } else {
                ensureCatalogLoaded()
            }
        }

        /**
         * Publishes the active layout, and never leaves a dangling id in place.
         *
         * Both observers used to be `if (layout != null) set it`, which is the exact shape
         * `ThemeManager.resolveActive` was fixed for: an `active_layout_id` that matches nothing
         * was silently ignored, so the stored pointer stayed broken and every launch
         * rediscovered it. It did not blank the keyboard the way the theme version did -- the
         * value left in place is the built-in default rather than null -- but the preference is
         * never repaired, so the user's chosen layout stays silently un-applied forever and
         * nothing says why. See [resolveLayout] for the decision itself.
         */
        private fun applyResolution(
            layouts: List<KeyboardLayoutConfig>,
            requestedId: String,
        ) {
            val resolution = resolveLayout(layouts, requestedId) ?: return
            _activeLayout.value = resolution.layout
            resolution.repairedId?.let { keyboardPreferences.setActiveLayoutId(it) }
        }

        private suspend fun loadLayouts() {
            val layouts = mutableListOf<KeyboardLayoutConfig>()

            // Built-in presets seeded before custom disk files so user overrides win.
            layouts.addAll(buildPresetLayouts())

            withContext(Dispatchers.IO) {
                if (!customLayoutsDir.exists()) {
                    customLayoutsDir.mkdirs()
                }
                // Custom layouts from filesDir
                val files = customLayoutsDir.listFiles() ?: emptyArray()
                for (file in files) {
                    if (!file.name.endsWith(".json")) continue
                    val parsed =
                        try {
                            KeyboardLayoutConfig.fromJson(file.readText())
                        } catch (e: Exception) {
                            Log.w("LayoutManager", "Failed to parse custom layout ${file.name}", e)
                            null
                        }
                    // Quarantined rather than left in place, for the same reason ThemeManager
                    // quarantines unparseable themes: a file that fails to parse will not start
                    // parsing later, so leaving it means re-reading, re-throwing and re-skipping
                    // it on every single load while the active-layout preference may still point
                    // at the id it was supposed to supply. The bytes are kept, not deleted.
                    //
                    // A layout that parses but cannot be typed on is quarantined too.
                    // saveCustomLayout validates before writing, so an invalid file on disk was
                    // either written by an older build or edited by hand -- and one missing
                    // SPACE or SYMBOLS key is enough to strand the user with no way back from
                    // the keyboard itself, which is precisely what LayoutValidator exists to
                    // prevent at the other end.
                    val usable =
                        parsed != null &&
                            LayoutValidator.validate(parsed) is LayoutValidationResult.Valid
                    if (usable) {
                        // Replaces an entry already claiming this id rather than joining it.
                        // The built-in goes into the list first and the asset presets after,
                        // so a custom file carrying a shipped id -- which is what a restored
                        // backup or a device migration hands over -- used to sit behind the
                        // shipped copy, and resolveLayout takes the first match. The user's
                        // file was read, parsed, validated and then never used, with the save
                        // itself having succeeded and nothing reporting a problem.
                        val existing = layouts.indexOfFirst { it.id == parsed!!.id }
                        if (existing >= 0) {
                            layouts[existing] = parsed!!
                        } else {
                            layouts.add(parsed!!)
                        }
                    } else {
                        runCatching {
                            file.renameTo(File(customLayoutsDir, "${file.name}.corrupt"))
                        }
                    }
                }
            }

            applyResolution(layouts, keyboardPreferences.activeLayoutId.value)
            _availableLayouts.value = layouts
        }

        private val saveLock = Any()

        /** Save a custom layout after validation. Returns the validation result. */
        suspend fun saveCustomLayout(config: KeyboardLayoutConfig): LayoutValidationResult {
            val result = LayoutValidator.validate(config)
            if (result is LayoutValidationResult.Valid) {
                withContext(Dispatchers.IO) {
                    if (!customLayoutsDir.exists()) {
                        customLayoutsDir.mkdirs()
                    }
                    val file = File(customLayoutsDir, "${config.id}.json")
                    // Atomic for the same reason as ThemeManager.saveCustomTheme.
                    synchronized(saveLock) {
                        writeFileAtomically(file, config.toJson().toString(2).toByteArray())
                    }
                    val current = _availableLayouts.value
                    val existing = current.indexOfFirst { it.id == config.id }
                    _availableLayouts.value =
                        if (existing >= 0) {
                            current.toMutableList().also { it[existing] = config }
                        } else {
                            current + config
                        }
                    keyboardPreferences.setActiveLayoutId(config.id)
                }
            }
            return result
        }

        suspend fun deleteCustomLayout(layoutId: String) {
            if (layoutId in BUILT_IN_PRESET_IDS || layoutId.startsWith("preset_")) return
            withContext(Dispatchers.IO) {
                val file = File(customLayoutsDir, "$layoutId.json")
                if (file.exists()) {
                    file.delete()
                    if (keyboardPreferences.activeLayoutId.value == layoutId) {
                        keyboardPreferences.setActiveLayoutId(DEFAULT_LAYOUT_ID)
                    }
                    _availableLayouts.value =
                        _availableLayouts.value.filterNot { it.id == layoutId }
                }
            }
        }

        /**
         * Discards every custom layout and returns to the shipped QWERTY.
         *
         * Half of the user-facing recovery path for a keyboard that has rendered itself
         * unusable. It deliberately deletes rather than quarantines: the user asked for a
         * clean slate, and leaving files behind that a later load might resurrect would defeat
         * the point. Quarantined `.corrupt` files go too, since they are the most likely thing
         * to have caused the state being escaped from.
         */
        suspend fun resetToDefaults() {
            withContext(Dispatchers.IO) {
                customLayoutsDir.listFiles()?.forEach { runCatching { it.delete() } }
                keyboardPreferences.setActiveLayoutId(DEFAULT_LAYOUT_ID)
                loadLayouts()
            }
        }

        companion object {
            const val DEFAULT_LAYOUT_ID = "preset_qwerty"
            const val ANDROID_PIXEL_LAYOUT_ID = "preset_android_pixel"
            const val SAMSUNG_LAYOUT_ID = "preset_samsung"
            const val OPPO_LAYOUT_ID = "preset_oppo"
            const val APPLE_LAYOUT_ID = "preset_apple"

            val BUILT_IN_PRESET_IDS: Set<String> =
                setOf(
                    DEFAULT_LAYOUT_ID,
                    ANDROID_PIXEL_LAYOUT_ID,
                    SAMSUNG_LAYOUT_ID,
                    OPPO_LAYOUT_ID,
                    APPLE_LAYOUT_ID,
                )

            /**
             * The built-in default layout, lower case and without the digit row.
             *
             * Case and the digit row are both applied at render time, not baked in here:
             * this config is what gets persisted and diffed against custom layouts, and a
             * saved copy carrying a transient view state would make the number-row toggle
             * silently rewrite the user's layout file.
             */
            fun buildDefaultLayout(): KeyboardLayoutConfig =
                KeyboardLayoutConfig(
                    id = DEFAULT_LAYOUT_ID,
                    name = "FluxBoard",
                    rows = KeyboardLayouts.letterRows(upper = false, showNumberRow = false),
                    description =
                        "Default FluxBoard QWERTY with corner symbol hints and balanced " +
                            "action row.",
                    styleProfile = LayoutStyleProfile.Default,
                )

            /** All built-in OEM-style keyboard layout presets in display order. */
            fun buildPresetLayouts(): List<KeyboardLayoutConfig> =
                listOf(
                    buildDefaultLayout(),
                    KeyboardLayoutConfig(
                        id = ANDROID_PIXEL_LAYOUT_ID,
                        name = "Android / Pixel",
                        rows = KeyboardLayouts.androidPixelLetterRows,
                        symbolRows = KeyboardLayouts.androidPixelSymbolRows,
                        symbolShiftedRows = KeyboardLayouts.androidPixelSymbolShiftedRows,
                        description =
                            "AOSP and Pixel-style QWERTY with 1-0 top-right hints, pill " +
                                "Enter, and ?123 layers.",
                        styleProfile =
                            LayoutStyleProfile(
                                hintPlacement = HintPlacement.TOP_END,
                                verticalGapScale = 1.2f,
                                cornerRadiusOverrideDp = 6.5f,
                                enterCornerRadiusDp = 24f,
                                accentEnterKey = true,
                            ),
                    ),
                    KeyboardLayoutConfig(
                        id = SAMSUNG_LAYOUT_ID,
                        name = "Samsung",
                        rows = KeyboardLayouts.samsungLetterRows,
                        symbolRows = KeyboardLayouts.samsungSymbolRows,
                        symbolShiftedRows = KeyboardLayouts.samsungSymbolShiftedRows,
                        description =
                            "One UI 5-key bottom row with !#1 symbols, alternate hints, " +
                                "and wide spacebar.",
                        styleProfile =
                            LayoutStyleProfile(
                                hintPlacement = HintPlacement.TOP_END,
                                horizontalGapScale = 0.9f,
                                verticalGapScale = 1.05f,
                                cornerRadiusOverrideDp = 7.5f,
                                showSpacebarLabel = true,
                            ),
                    ),
                    KeyboardLayoutConfig(
                        id = OPPO_LAYOUT_ID,
                        name = "Oppo",
                        rows = KeyboardLayouts.oppoLetterRows,
                        symbolRows = KeyboardLayouts.oppoSymbolRows,
                        symbolShiftedRows = KeyboardLayouts.oppoSymbolShiftedRows,
                        description =
                            "ColorOS-style QWERTY with centered hints, borderless side " +
                                "modifiers, and accent squircle Enter.",
                        styleProfile =
                            LayoutStyleProfile(
                                hintPlacement = HintPlacement.TOP_CENTER,
                                horizontalGapScale = 0.85f,
                                verticalGapScale = 1.15f,
                                cornerRadiusOverrideDp = 9.5f,
                                enterCornerRadiusDp = 14f,
                                borderlessSideModifiers = true,
                                accentEnterKey = true,
                            ),
                    ),
                    KeyboardLayoutConfig(
                        id = APPLE_LAYOUT_ID,
                        name = "Apple",
                        rows = KeyboardLayouts.appleLetterRows,
                        symbolRows = KeyboardLayouts.appleSymbolRows,
                        symbolShiftedRows = KeyboardLayouts.appleSymbolShiftedRows,
                        description =
                            "iOS-style hint-free QWERTY with crisp bottom lip, clean " +
                                "spacebar, and 123/#+= layers.",
                        styleProfile =
                            LayoutStyleProfile(
                                hintPlacement = HintPlacement.NONE,
                                horizontalGapScale = 1.35f,
                                verticalGapScale = 1.55f,
                                cornerRadiusOverrideDp = 5.5f,
                                bottomEdgeLip = true,
                                showSpacebarLabel = true,
                            ),
                    ),
                )
        }
    }

/**
 * Which layout to publish, and the id the stored preference should be repaired to.
 *
 * [repairedId] is null when the request resolved cleanly, so the caller writes to
 * SharedPreferences only when something actually needs correcting rather than on every
 * emission.
 */
internal data class LayoutResolution(
    val layout: KeyboardLayoutConfig,
    val repairedId: String?,
)

/**
 * Picks the active layout, falling back rather than ignoring an id that matches nothing.
 *
 * Pure and separate from [LayoutManager] for the same reason `KeyboardTheme.sanitized()` is
 * pure: this is a persisted-state recovery path, so the interesting cases are the ones that
 * only arise from state already on disk, and those are close to impossible to stage against a
 * live manager holding real files and a real SharedPreferences.
 *
 * Returns null when nothing has loaded yet, which is not a failure -- the availableLayouts
 * observer runs again as soon as there is something to resolve against.
 */
internal fun resolveLayout(
    available: List<KeyboardLayoutConfig>,
    requestedId: String,
): LayoutResolution? {
    if (available.isEmpty()) return null

    available.find { it.id == requestedId }?.let { return LayoutResolution(it, null) }

    // The built-in is preferred over "whatever is first" because it is the one layout that
    // cannot itself be missing or malformed -- loadLayouts adds it before touching the disk.
    val replacement =
        available.find { it.id == LayoutManager.DEFAULT_LAYOUT_ID }
            ?: available.first()
    return LayoutResolution(replacement, replacement.id)
}
