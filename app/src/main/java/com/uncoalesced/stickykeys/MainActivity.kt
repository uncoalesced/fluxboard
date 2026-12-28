// Engineered by uncoalesced
package com.uncoalesced.stickykeys

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.uncoalesced.stickykeys.data.local.AppPreferences
import com.uncoalesced.stickykeys.data.local.ThemeMode
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.haptics.ProvideHapticIndication
import com.uncoalesced.stickykeys.keyboardcore.ime.EXTRA_INITIAL_ROUTE
import com.uncoalesced.stickykeys.keyboardcore.theme.LocalAnimatorScale
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.rememberSystemAnimatorScale
import com.uncoalesced.stickykeys.navigation.AppNavGraph
import com.uncoalesced.stickykeys.stickercore.capture.ScreenshotObserver
import com.uncoalesced.stickykeys.ui.components.purgeEditCache
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @javax.inject.Inject
    lateinit var appPreferences: AppPreferences

    @javax.inject.Inject
    lateinit var hapticsManager: HapticsManager

    private var sharedImageUri by mutableStateOf<String?>(null)

    /**
     * A route the keyboard asked us to open on, consumed once.
     *
     * Nulled by the nav graph after it navigates, so a configuration change does not send the
     * user back to the Keyboard tab every time they rotate the phone.
     */
    private var initialRoute by mutableStateOf<String?>(null)
    private var screenshotObserver: ScreenshotObserver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation) still holds the launch intent; reading it again would
        // push a second crop screen over whatever the user had reached since.
        if (savedInstanceState == null) {
            handleIntent(intent)
            lifecycleScope.launch(Dispatchers.IO) { purgeEditCache(cacheDir) }
        }

        // Phase 9 primary path: a screenshot taken while this activity exists
        // (foreground or backgrounded) lands directly in the creation flow.
        val observer = ScreenshotObserver(applicationContext)
        screenshotObserver = observer
        observer.start()
        lifecycleScope.launch {
            observer.screenshots.collect { uri ->
                sharedImageUri = uri.toString()
            }
        }

        setContent {
            // The app used to call StickyKeysTheme with its default darkTheme = true, so the
            // light palette was unreachable no matter what the user or the OS wanted.
            val themeMode by appPreferences.themeMode.collectAsStateWithLifecycle()
            val darkTheme =
                when (themeMode) {
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                }
            // Status and navigation bar icons follow the app's theme rather than the
            // system's. On the Porcelain ground the system's white icons were invisible
            // whenever the app was set to light while the phone was dark.
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            StickyKeysTheme(darkTheme = darkTheme) {
                // Every button in the app gets the same press haptic as a key, driven by the
                // same enable switch and strength slider. Installed once here rather than at
                // ninety call sites, so screens added later inherit it.
                ProvideHapticIndication(hapticsManager) {
                    // The system animator scale, read once for the whole app, so every
                    // transition can drop to zero when the user has turned animations off.
                    CompositionLocalProvider(
                        LocalAnimatorScale provides rememberSystemAnimatorScale(),
                    ) {
                        AppNavGraph(
                            initialImageUri = sharedImageUri,
                            initialRoute = initialRoute,
                            onInitialRouteHandled = { initialRoute = null },
                            onInitialImageHandled = { sharedImageUri = null },
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        screenshotObserver?.stop()
        screenshotObserver = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            // content:// only. A file:// URI would be opened with this app's own permissions,
            // letting another app make it display files from its private storage.
            if (uri?.scheme == ContentResolver.SCHEME_CONTENT) sharedImageUri = uri.toString()
        }
        // Also read on onNewIntent, not only on first launch: the app is usually already in the
        // back stack by the time someone reaches for the keyboard's settings shortcut, so the
        // launcher intent is delivered here rather than to a fresh onCreate.
        intent?.getStringExtra(EXTRA_INITIAL_ROUTE)?.let { initialRoute = it }
    }
}
