// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant

/**
 * Setup card for the two things a custom IME cannot do for itself: being enabled
 * in system settings, and being selected as the active keyboard. Both steps are
 * re-checked whenever the screen resumes, so the card reflects reality after the
 * user comes back from Settings, and disappears entirely once setup is complete.
 */
@Composable
fun KeyboardSetupCard(
    modifier: Modifier = Modifier,
    showVoiceSetup: Boolean = false,
    onEnableVoiceTyping: () -> Unit = {},
    onSkipVoiceTyping: () -> Unit = {},
    englishVariantOverride: String = EnglishVariant.OVERRIDE_AUTO,
    onSelectEnglishVariant: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var enabled by remember { mutableStateOf(isKeyboardEnabled(context)) }
    var active by remember { mutableStateOf(isKeyboardActive(context)) }

    // Re-check on resume: the user leaves for system settings and comes back.
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    enabled = isKeyboardEnabled(context)
                    active = isKeyboardActive(context)
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (enabled && active && !showVoiceSetup) return

    Card(
        modifier = modifier.fillMaxWidth().padding(bottom = 16.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Finish setting up FluxBoard", style = MaterialTheme.typography.titleMedium)

            if (!enabled) {
                Text(
                    "Step 1: turn FluxBoard on. This opens the system keyboard list -- " +
                        "find FluxBoard and switch it on, then come back here.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open keyboard settings")
                }
            } else {
                Text("Step 1: FluxBoard is enabled.", style = MaterialTheme.typography.bodyMedium)
            }

            Text(
                if (active) {
                    "Step 2: FluxBoard is your active keyboard."
                } else {
                    "Step 2: switch to it. This opens the keyboard picker -- choose FluxBoard."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!active) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            val imm =
                                context.getSystemService(Context.INPUT_METHOD_SERVICE)
                                    as InputMethodManager
                            imm.showInputMethodPicker()
                        },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Choose FluxBoard")
                    }
                }
            }
            if (showVoiceSetup) {
                Text(
                    "Optional: set up 100% offline on-device voice typing (never sends audio off your phone).",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onEnableVoiceTyping,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Set up voice typing",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onSkipVoiceTyping,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Skip for now",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            RegionalEnglishOnboardingSection(
                englishVariantOverride = englishVariantOverride,
                onSelectEnglishVariant = onSelectEnglishVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegionalEnglishOnboardingSection(
    englishVariantOverride: String,
    onSelectEnglishVariant: (String) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val autoDetected =
        remember(configuration) {
            EnglishVariant.resolve(configuration.locales, EnglishVariant.OVERRIDE_AUTO)
        }
    val activeVariant =
        remember(configuration, englishVariantOverride) {
            EnglishVariant.resolve(configuration.locales, englishVariantOverride)
        }
    val isAuto =
        englishVariantOverride.isBlank() ||
            englishVariantOverride.equals(EnglishVariant.OVERRIDE_AUTO, ignoreCase = true)

    val quickOptions =
        listOf(
            EnglishVariant.US to stringResource(R.string.onboarding_region_chip_us),
            EnglishVariant.GB to stringResource(R.string.onboarding_region_chip_uk),
            EnglishVariant.AU to stringResource(R.string.onboarding_region_chip_au),
            EnglishVariant.CA to stringResource(R.string.onboarding_region_chip_ca),
            EnglishVariant.IN to stringResource(R.string.onboarding_region_chip_in),
        )

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.onboarding_region_title),
            style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = isAuto,
                onClick = { onSelectEnglishVariant(EnglishVariant.OVERRIDE_AUTO) },
                label = {
                    Text(
                        stringResource(R.string.onboarding_region_auto),
                        maxLines = 1,
                    )
                },
            )
            quickOptions.forEach { (variant, shortLabel) ->
                val selected =
                    !isAuto &&
                        EnglishVariant.fromTag(englishVariantOverride) == variant
                FilterChip(
                    selected = selected,
                    onClick = { onSelectEnglishVariant(variant.tag) },
                    label = {
                        Text(shortLabel, maxLines = 1)
                    },
                )
            }
        }
        val spellingPreview =
            stringResource(
                if (activeVariant == EnglishVariant.US || activeVariant == EnglishVariant.PH) {
                    R.string.onboarding_region_spelling_us
                } else {
                    R.string.onboarding_region_spelling_intl
                },
            )
        val currencyPreview = displayCurrencyForPreview(activeVariant)
        val datePreview =
            stringResource(
                if (activeVariant.usesDayMonthOrder) {
                    R.string.onboarding_region_date_dm
                } else {
                    R.string.onboarding_region_date_md
                },
            )
        val previewLine =
            stringResource(
                R.string.onboarding_region_preview,
                spellingPreview,
                currencyPreview,
                datePreview,
            )
        val subtitle =
            if (isAuto) {
                val regionCode = autoDetected.locale.country.ifBlank { "US" }
                val autoSummary =
                    stringResource(R.string.onboarding_region_auto_summary, regionCode)
                "$autoSummary · $previewLine"
            } else {
                "${activeVariant.displayName} · $previewLine"
            }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun displayCurrencyForPreview(variant: EnglishVariant): String =
    when (variant) {
        EnglishVariant.AU -> "A$"
        EnglishVariant.CA -> "C$"
        EnglishVariant.NZ -> "NZ$"
        EnglishVariant.SG -> "S$"
        else -> variant.currencySymbol
    }

/** True when this app's IME appears in the system's enabled input-method list. */
internal fun isKeyboardEnabled(context: Context): Boolean {
    val imm =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            ?: return false
    return imm.enabledInputMethodList.any { it.packageName == context.packageName }
}

/** True when this app's IME is the one currently selected system-wide. */
internal fun isKeyboardActive(context: Context): Boolean {
    val current =
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        ) ?: return false
    return current.startsWith(context.packageName)
}
