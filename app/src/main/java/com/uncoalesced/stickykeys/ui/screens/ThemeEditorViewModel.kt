// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyRoleColors
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysColors
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import com.uncoalesced.stickykeys.keyboardcore.theme.TypeScale
import com.uncoalesced.stickykeys.keyboardcore.theme.darkStickyKeysColors
import com.uncoalesced.stickykeys.keyboardcore.theme.lightStickyKeysColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class ThemeEditorViewModel
    @Inject
    constructor(
        private val themeManager: ThemeManager,
        private val keyboardPreferences: KeyboardPreferences,
    ) : ViewModel() {
        val availableThemes =
            themeManager.availableThemes.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                emptyList(),
            )
        val activeTheme =
            themeManager.activeTheme.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                null,
            )

        private val _draftTheme = MutableStateFlow<KeyboardTheme?>(null)
        val draftTheme: StateFlow<KeyboardTheme?> = _draftTheme.asStateFlow()

        private var sessionForkId: String? = null
        private var sessionForkSourceId: String? = null
        private var baselineTheme: KeyboardTheme? = null
        private var persistJob: Job? = null
        private var pendingPersistTheme: KeyboardTheme? = null

        fun setActiveTheme(themeId: String) {
            sessionForkId = null
            sessionForkSourceId = null
            viewModelScope.launch {
                keyboardPreferences.setActiveThemeId(themeId)
            }
        }

        fun beginEditing(theme: KeyboardTheme? = activeTheme.value) {
            val base = theme ?: return
            baselineTheme = base
            if (base.id.startsWith("preset_")) {
                if (sessionForkSourceId != base.id || sessionForkId == null) {
                    sessionForkSourceId = base.id
                    sessionForkId =
                        "custom_${base.id.removePrefix("preset_")}_${System.currentTimeMillis()}"
                }
                _draftTheme.value =
                    base.copy(
                        id = sessionForkId!!,
                        name = "Custom ${base.name}",
                        category = "Custom",
                    )
            } else {
                sessionForkId = base.id
                sessionForkSourceId = base.id
                _draftTheme.value = base
            }
        }

        fun createNewCustomTheme(
            isLight: Boolean = false,
            onReady: () -> Unit = {},
        ) {
            val id = "custom_${System.currentTimeMillis()}"
            val colors = if (isLight) lightStickyKeysColors() else darkStickyKeysColors()
            val fresh =
                KeyboardTheme(
                    id = id,
                    name = if (isLight) "My Light Theme" else "My Dark Theme",
                    isLight = isLight,
                    colors = colors,
                    typeScale = TypeScale.MEDIUM,
                    category = "Custom",
                )
            sessionForkId = id
            sessionForkSourceId = id
            baselineTheme = fresh
            _draftTheme.value = fresh
            viewModelScope.launch {
                themeManager.saveCustomTheme(fresh)
                onReady()
            }
        }

        fun duplicateTheme(
            source: KeyboardTheme,
            onReady: () -> Unit = {},
        ) {
            val id = "custom_${System.currentTimeMillis()}"
            val copy =
                source.copy(
                    id = id,
                    name = "${source.name} Copy",
                    category = "Custom",
                )
            sessionForkId = id
            sessionForkSourceId = id
            baselineTheme = copy
            _draftTheme.value = copy
            viewModelScope.launch {
                themeManager.saveCustomTheme(copy)
                onReady()
            }
        }

        fun saveTheme(theme: KeyboardTheme) {
            viewModelScope.launch {
                themeManager.saveCustomTheme(theme)
            }
        }

        fun updateActiveThemeBackgroundImage(
            uri: Uri,
            context: Context,
        ) {
            val current = _draftTheme.value ?: activeTheme.value ?: return
            val targetId = resolveTargetCustomId(current)
            val appContext = context.applicationContext
            viewModelScope.launch {
                val updated =
                    withContext(Dispatchers.IO) {
                        try {
                            appContext.contentResolver.openInputStream(uri)?.use { inputStream ->
                                val imagePath =
                                    themeManager.saveThemeBackgroundImage(inputStream, targetId)
                                val next =
                                    current.copy(
                                        id = targetId,
                                        name =
                                            if (current.id.startsWith("preset_")) {
                                                "Custom ${current.name}"
                                            } else {
                                                current.name
                                            },
                                        category = "Custom",
                                        backgroundImagePath = imagePath,
                                    )
                                themeManager.saveCustomTheme(next)
                                next
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(
                                "ThemeEditorViewModel",
                                "Failed to import background image (${e.javaClass.simpleName})",
                            )
                            null
                        }
                    }
                if (updated != null) {
                    _draftTheme.value = updated
                }
            }
        }

        fun updateActiveThemeOverlayOpacity(opacity: Float) =
            mutateDraft { it.copy(imageOverlayOpacity = opacity.coerceIn(0f, 1f)) }

        /** Per-key styling edits all route through here, keeping instant live preview + debounced save. */
        fun updateKeyStyle(transform: (KeyStyle) -> KeyStyle) =
            mutateDraft { it.copy(keyStyle = transform(it.keyStyle)) }

        fun updateCoreColors(transform: (StickyKeysColors) -> StickyKeysColors) =
            mutateDraft { it.copy(colors = transform(it.colors)) }

        fun updateRoleColors(transform: (KeyRoleColors) -> KeyRoleColors) =
            mutateDraft { it.copy(roleColors = transform(it.roleColors)) }

        fun updateBackgroundGradient(
            colors: List<Color>,
            angleDegrees: Float,
        ) = mutateDraft {
            it.copy(
                backgroundGradientColors = colors,
                backgroundGradientAngle = angleDegrees,
            )
        }

        fun updateDraftName(name: String) = mutateDraft { it.copy(name = name) }

        fun updateDraftTypeScale(scale: TypeScale) = mutateDraft { it.copy(typeScale = scale) }

        fun updateDraftIsLight(isLight: Boolean) =
            mutateDraft {
                it.copy(
                    isLight = isLight,
                    colors = it.colors.copy(isLight = isLight),
                )
            }

        fun resetDraftToBaseline() {
            val base = baselineTheme ?: return
            val currentId = _draftTheme.value?.id ?: return
            val restored =
                if (currentId.startsWith("custom_")) {
                    base.copy(id = currentId, category = "Custom")
                } else {
                    base
                }
            _draftTheme.value = restored
            schedulePersist(restored)
        }

        fun removeActiveThemeBackgroundImage() {
            mutateDraft { it.copy(backgroundImagePath = null) }
        }

        fun deleteCustomTheme(themeId: String) {
            if (_draftTheme.value?.id == themeId) {
                _draftTheme.value = null
            }
            viewModelScope.launch {
                themeManager.deleteCustomTheme(themeId)
            }
        }

        private fun mutateDraft(transform: (KeyboardTheme) -> KeyboardTheme) {
            val seed = _draftTheme.value ?: activeTheme.value ?: return
            val forked =
                if (seed.id.startsWith("preset_")) {
                    val customId = resolveTargetCustomId(seed)
                    seed.copy(
                        id = customId,
                        name = "Custom ${seed.name}",
                        category = "Custom",
                    )
                } else {
                    seed
                }
            val updated = transform(forked)
            _draftTheme.value = updated
            schedulePersist(updated)
        }

        private fun resolveTargetCustomId(theme: KeyboardTheme): String {
            if (!theme.id.startsWith("preset_")) return theme.id
            if (sessionForkSourceId == theme.id && sessionForkId != null) {
                return sessionForkId!!
            }
            val generated = "custom_${UUID.randomUUID()}"
            sessionForkSourceId = theme.id
            sessionForkId = generated
            return generated
        }

        private fun schedulePersist(theme: KeyboardTheme) {
            pendingPersistTheme = theme
            persistJob?.cancel()
            persistJob =
                viewModelScope.launch {
                    delay(150L)
                    pendingPersistTheme = null
                    themeManager.saveCustomTheme(theme)
                }
        }

        override fun onCleared() {
            persistJob?.cancel()
            pendingPersistTheme?.let { theme ->
                pendingPersistTheme = null
                themeManager.saveCustomThemeAsync(theme)
            }
            super.onCleared()
        }
    }
