// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import android.content.Context
import android.util.Log
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.writeFileAtomically
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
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
class ThemeManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val keyboardPreferences: KeyboardPreferences,
    ) {
        private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val _availableThemes = MutableStateFlow<List<KeyboardTheme>>(emptyList())
        val availableThemes: StateFlow<List<KeyboardTheme>> = _availableThemes.asStateFlow()

        private val _activeTheme = MutableStateFlow<KeyboardTheme?>(null)
        val activeTheme: StateFlow<KeyboardTheme?> = _activeTheme.asStateFlow()

        private val customThemesDir = File(context.filesDir, "themes")
        private val backgroundsDir = File(context.filesDir, "theme_backgrounds")
        private val catalogMutex = Mutex()

        @Volatile
        private var catalogLoaded = false

        init {
            // Fast IME-only boot: parse ONLY the active theme JSON so typing starts immediately
            // without parsing 70+ unused gallery presets. Full catalog loads on demand the first
            // time any gallery/editor subscribes to [availableThemes] or mutates themes.
            coroutineScope.launch {
                loadActiveThemeOnly(keyboardPreferences.activeThemeId.value)
            }
            coroutineScope.launch {
                _availableThemes.subscriptionCount.filter { it > 0 }.first()
                ensureCatalogLoaded()
            }

            // Observe preference changes to update the active theme flow
            keyboardPreferences.activeThemeId
                .onEach { themeId ->
                    val themes = _availableThemes.value
                    if (themes.isNotEmpty()) {
                        resolveActive(themes, themeId)
                    } else {
                        loadActiveThemeOnly(themeId)
                    }
                }.launchIn(coroutineScope)

            _availableThemes
                .onEach { themes ->
                    resolveActive(themes, keyboardPreferences.activeThemeId.value)
                }.launchIn(coroutineScope)
        }

        /** Idempotently loads all built-in preset JSONs and custom themes for gallery/editor UI. */
        suspend fun ensureCatalogLoaded() {
            if (catalogLoaded) return
            catalogMutex.withLock {
                if (catalogLoaded) return
                loadThemes()
                catalogLoaded = true
            }
        }

        private suspend fun loadActiveThemeOnly(activeId: String) {
            val loaded =
                withContext(Dispatchers.IO) {
                    if (!customThemesDir.exists()) customThemesDir.mkdirs()
                    if (!backgroundsDir.exists()) backgroundsDir.mkdirs()
                    loadSingleTheme(activeId)
                }
            if (loaded != null) {
                if (keyboardPreferences.activeThemeId.value == activeId) {
                    _activeTheme.value = loaded.sanitized()
                }
            } else {
                // Active theme id is dangling or missing from fast-path: fall back to full load
                // so resolveActive can pick and repair the preference.
                ensureCatalogLoaded()
            }
        }

        private fun loadSingleTheme(themeId: String): KeyboardTheme? {
            if (themeId.startsWith("preset_")) {
                val candidateAsset = "${themeId.removePrefix("preset_")}.json"
                return runCatching {
                    val jsonStr =
                        context.assets
                            .open("themes/$candidateAsset")
                            .bufferedReader()
                            .use { it.readText() }
                    KeyboardTheme.fromJson(jsonStr).takeIf { it.id == themeId }
                }.getOrNull()
            }
            if (themeId.isNotBlank()) {
                val activeFile = File(customThemesDir, "$themeId.json")
                if (activeFile.exists()) {
                    return runCatching {
                        KeyboardTheme.fromJson(activeFile.readText()).takeIf { it.id == themeId }
                    }.getOrNull()
                }
            }
            return null
        }

        /**
         * Publishes the active theme, and never leaves it unresolved.
         *
         * Both observers used to be `if (theme != null) set it` -- so an active-theme id that
         * matched nothing left the previous value in place, and at startup that value is
         * `null`. The id is held in SharedPreferences and the theme files in `filesDir`, so a
         * pointer to a theme that no longer parses (or was deleted outside the app) survives
         * force-stop, cache clearing and reboot, and is cleared only by uninstalling. Every
         * launch then resolved to nothing.
         *
         * Three things happen here that did not before: an unresolvable id falls back rather
         * than being ignored, the stored preference is repaired so the device does not start
         * from the same broken state again, and whatever is resolved is passed through
         * [KeyboardTheme.sanitized] so a theme that loads but paints an unreadable keyboard
         * cannot reach the renderer either.
         */
        private fun resolveActive(
            themes: List<KeyboardTheme>,
            themeId: String,
        ) {
            if (themes.isEmpty()) return // nothing loaded yet; the availableThemes observer retries

            val requested = themes.find { it.id == themeId }
            if (requested != null) {
                _activeTheme.value = requested.sanitized()
                return
            }

            val replacement =
                themes.find { it.id == KeyboardTheme.FALLBACK_DARK_ID }
                    ?: themes.firstOrNull()
                    ?: KeyboardTheme.fallback()
            _activeTheme.value = replacement.sanitized()

            // Repair the stored pointer, so the next launch starts from a valid id instead of
            // rediscovering the same dangling one.
            if (replacement.id != themeId) {
                keyboardPreferences.setActiveThemeId(replacement.id)
            }
        }

        private suspend fun loadThemes() {
            val themes = mutableListOf<KeyboardTheme>()

            withContext(Dispatchers.IO) {
                if (!customThemesDir.exists()) {
                    customThemesDir.mkdirs()
                }
                if (!backgroundsDir.exists()) {
                    backgroundsDir.mkdirs()
                }
                val activeId = keyboardPreferences.activeThemeId.value
                var loadedActiveTheme: KeyboardTheme? = null
                var loadedActiveAssetName: String? = null

                // Fast path: parse the active theme file first and publish immediately so the
                // IME renders on first frame without waiting for every preset to parse.
                if (activeId.startsWith("preset_")) {
                    val candidateAsset = "${activeId.removePrefix("preset_")}.json"
                    try {
                        val jsonStr =
                            context.assets
                                .open("themes/$candidateAsset")
                                .bufferedReader()
                                .use { it.readText() }
                        val parsed = KeyboardTheme.fromJson(jsonStr)
                        if (parsed.id == activeId) {
                            loadedActiveTheme = parsed
                            loadedActiveAssetName = candidateAsset
                            themes.add(parsed)
                            if (keyboardPreferences.activeThemeId.value == activeId) {
                                _activeTheme.value = parsed.sanitized()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Fast-path preset load missed (${e.javaClass.simpleName})")
                    }
                } else if (activeId.isNotBlank()) {
                    val activeFile = File(customThemesDir, "$activeId.json")
                    if (activeFile.exists()) {
                        try {
                            val parsed = KeyboardTheme.fromJson(activeFile.readText())
                            if (parsed.id == activeId) {
                                loadedActiveTheme = parsed
                                themes.add(parsed)
                                if (keyboardPreferences.activeThemeId.value == activeId) {
                                    _activeTheme.value = parsed.sanitized()
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(
                                TAG,
                                "Fast-path custom theme load failed (${e.javaClass.simpleName})",
                            )
                        }
                    }
                }

                // 1. Load remaining built-ins from assets
                try {
                    val assetNames = context.assets.list("themes") ?: emptyArray()
                    for (assetName in assetNames) {
                        if (assetName.endsWith(".json") && assetName != loadedActiveAssetName) {
                            try {
                                val jsonStr =
                                    context.assets
                                        .open("themes/$assetName")
                                        .bufferedReader()
                                        .use { it.readText() }
                                val parsed = KeyboardTheme.fromJson(jsonStr)
                                if (parsed.id != loadedActiveTheme?.id) {
                                    themes.add(parsed)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(
                                    TAG,
                                    "Failed to parse theme asset (${e.javaClass.simpleName})",
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to list theme assets (${e.javaClass.simpleName})")
                }

                // 2. Load remaining custom themes from filesDir
                val files = customThemesDir.listFiles() ?: emptyArray()
                for (file in files) {
                    if (file.name.endsWith(".json")) {
                        if (loadedActiveTheme != null &&
                            file.name == "${loadedActiveTheme.id}.json"
                        ) {
                            continue
                        }
                        try {
                            val jsonStr = file.readText()
                            themes.add(KeyboardTheme.fromJson(jsonStr))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to parse custom theme (${e.javaClass.simpleName})")
                            // Moved aside rather than left in place. A file that cannot be
                            // parsed will not start parsing later, and leaving it means every
                            // load re-reads it, re-throws, and re-skips -- while the active
                            // theme preference may still point at the id it was supposed to
                            // provide. Renaming breaks that loop and keeps the bytes around
                            // for anyone who wants to look at them.
                            runCatching {
                                file.renameTo(File(customThemesDir, "${file.name}.corrupt"))
                            }
                        }
                    }
                }

                // Never publish an empty list. If the asset presets failed to load -- a
                // packaging fault, or an OEM asset-manager quirk -- the only theme this
                // keyboard would ever see is one it cannot resolve, and it would render
                // whatever null resolves to on every surface.
                if (themes.isEmpty()) {
                    themes.add(KeyboardTheme.fallback())
                }

                _availableThemes.value = themes
            }
        }

        private val saveLock = Any()

        suspend fun saveCustomTheme(theme: KeyboardTheme) {
            withContext(Dispatchers.IO) {
                if (!customThemesDir.exists()) {
                    customThemesDir.mkdirs()
                }
                val file = File(customThemesDir, "${theme.id}.json")
                // Temp file then rename: a kill mid-write used to leave truncated JSON, which
                // the next load quarantined as .corrupt, silently losing the user's theme. The
                // editor saves per slider frame, so writers are serialised for the shared temp.
                synchronized(saveLock) {
                    writeFileAtomically(file, theme.toJson().toString(2).toByteArray())
                }

                // Update in-memory list directly instead of re-parsing every preset JSON asset.
                val current = _availableThemes.value
                val idx = current.indexOfFirst { it.id == theme.id }
                _availableThemes.value =
                    if (idx >= 0) {
                        current.toMutableList().also { it[idx] = theme }
                    } else {
                        current + theme
                    }

                // Set as active
                keyboardPreferences.setActiveThemeId(theme.id)
            }
        }

        /** Fire-and-forget save on ThemeManager's own scope (survives ViewModel teardown). */
        fun saveCustomThemeAsync(theme: KeyboardTheme) {
            coroutineScope.launch {
                saveCustomTheme(theme)
            }
        }

        suspend fun deleteCustomTheme(themeId: String) {
            withContext(Dispatchers.IO) {
                if (themeId.startsWith("preset_")) return@withContext // Prevent deleting presets

                val file = File(customThemesDir, "$themeId.json")
                if (file.exists()) {
                    file.delete()

                    val bgFile = File(backgroundsDir, "$themeId.png")
                    if (bgFile.exists()) {
                        bgFile.delete()
                    }

                    // If it was active, fallback to default_dark
                    if (keyboardPreferences.activeThemeId.value == themeId) {
                        keyboardPreferences.setActiveThemeId("preset_default_dark")
                    }
                    _availableThemes.value = _availableThemes.value.filterNot { it.id == themeId }
                }
            }
        }

        /**
         * Discards every custom theme and background and returns to the shipped dark preset.
         *
         * The other half of the recovery path from a keyboard that renders itself unusable.
         * [resolveActive] and [KeyboardTheme.sanitized] are both defences against *reaching*
         * that state; this is the way out once a device is already in it, and it deliberately
         * does not depend on knowing which theme was at fault -- the whole reason the
         * blank-canvas report was filed as unrecoverable is that the bad state outlives
         * force-stop, cache clearing and reboot, so there was nothing the user could do
         * short of uninstalling.
         *
         * Deletes rather than quarantines. `.corrupt` files go too: they are the single most
         * likely cause of the state being escaped from, and leaving them lets a later load
         * find them again.
         */
        suspend fun resetToDefaults() {
            withContext(Dispatchers.IO) {
                customThemesDir.listFiles()?.forEach { runCatching { it.delete() } }
                backgroundsDir.listFiles()?.forEach { runCatching { it.delete() } }
                keyboardPreferences.setActiveThemeId(KeyboardTheme.FALLBACK_DARK_ID)
                loadThemes()
            }
        }

        suspend fun saveThemeBackgroundImage(
            inputStream: java.io.InputStream,
            themeId: String,
        ): String =
            withContext(Dispatchers.IO) {
                if (!backgroundsDir.exists()) {
                    backgroundsDir.mkdirs()
                }
                val bgFile = File(backgroundsDir, "$themeId.png")
                bgFile.outputStream().use { output ->
                    inputStream.copyTo(output)
                }
                bgFile.absolutePath
            }

        private companion object {
            const val TAG = "ThemeManager"
        }
    }
