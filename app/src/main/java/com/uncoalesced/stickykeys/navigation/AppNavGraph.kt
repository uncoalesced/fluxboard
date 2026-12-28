// Engineered by uncoalesced
package com.uncoalesced.stickykeys.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.DOCK_COLLAPSED_WEIGHT
import com.uncoalesced.stickykeys.keyboardcore.theme.DOCK_EXPANDED_WEIGHT
import com.uncoalesced.stickykeys.keyboardcore.theme.DOCK_EXPAND_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.MotionEaseOut
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_COLOR_ANIM_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.SCREEN_FADE_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.motionMs
import com.uncoalesced.stickykeys.ui.components.KeyboardTestOverlay
import com.uncoalesced.stickykeys.ui.components.TestKeyboardFab
import com.uncoalesced.stickykeys.ui.components.shouldShowTestKeyboardFab
import com.uncoalesced.stickykeys.ui.screens.AppSettingsScreen
import com.uncoalesced.stickykeys.ui.screens.KeyboardSettingsScreen
import com.uncoalesced.stickykeys.ui.screens.StickersLibraryScreen
import kotlin.math.abs

/** One bottom-bar destination. */
private data class NavEntry(
    val route: String,
    val title: String,
    val icon: ImageVector,
)

@Composable
fun AppNavGraph(
    initialImageUri: String? = null,
    initialRoute: String? = null,
    onInitialRouteHandled: () -> Unit = {},
    onInitialImageHandled: () -> Unit = {},
) {
    val navController = rememberNavController()

    // Every create and edit flow ends here. A share or a screenshot can open the flow from any
    // tab, so "stickers" may not be on the back stack at all; popping to it then did nothing and
    // left Cancel and Save looking dead.
    val backToStickers: () -> Unit =
        remember(navController) {
            {
                if (!navController.popBackStack(TopLevelDestinations.STICKERS, false)) {
                    navController.navigate(TopLevelDestinations.STICKERS) {
                        popUpTo(navController.graph.findStartDestination().id)
                        launchSingleTop = true
                    }
                }
            }
        }

    // Navigation already Uri.decodes path arguments, so routes are built with Uri.encode and
    // read back as they arrive. A second, manual decode broke URIs that carry %3A or %2F.
    LaunchedEffect(initialImageUri) {
        if (!initialImageUri.isNullOrEmpty()) {
            navController.navigate("studio/${Uri.encode(initialImageUri)}")
            onInitialImageHandled()
        }
    }

    // The keyboard's settings shortcut lands here. Navigated like a dock tap rather than pushed
    // on top of the stack, so pressing back from it leaves the app instead of returning to the
    // Stickers screen the user never asked for -- and so a second use of the shortcut while the
    // tab is already open is a no-op rather than a second copy of it.
    LaunchedEffect(initialRoute) {
        val route = initialRoute ?: return@LaunchedEffect
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        onInitialRouteHandled()
    }

    // The icons used to be Text(title.first()), so "Stickers" and "Settings" both rendered a
    // bare "S" and the bar carried no usable signal at all. All three are now outlined at the
    // same 2dp weight; the filled brand mark beside two outlined glyphs read as a different
    // icon set.
    //
    // Three tabs, not four. Transfer was the fourth and is now a section at the foot of
    // Settings rather than a screen of its own: it is something you do about once, when
    // moving to a new phone, and it held a quarter of the dock permanently for that.
    val titles =
        mapOf(
            TopLevelDestinations.STICKERS to "Stickers",
            TopLevelDestinations.KEYBOARD to "Keyboard",
            TopLevelDestinations.SETTINGS to "Settings",
        )
    val stickersIcon = ImageVector.vectorResource(R.drawable.ic_nav_stickers)
    val keyboardIcon = ImageVector.vectorResource(R.drawable.ic_nav_keyboard)
    val icons =
        mapOf(
            TopLevelDestinations.STICKERS to stickersIcon,
            TopLevelDestinations.KEYBOARD to keyboardIcon,
            TopLevelDestinations.SETTINGS to Icons.Outlined.Settings,
        )
    val screens =
        TopLevelDestinations.dockOrder.map { route ->
            NavEntry(route, titles.getValue(route), icons.getValue(route))
        }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route
    val showTestFab = shouldShowTestKeyboardFab(currentRoute)
    var showKeyboardTestOverlay by remember { mutableStateOf(false) }
    var testKeyboardText by remember { mutableStateOf(TextFieldValue("")) }

    val imeInsets = WindowInsets.ime
    val density = LocalDensity.current
    val isImeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }

    LaunchedEffect(showTestFab) {
        if (!showTestFab && showKeyboardTestOverlay) {
            showKeyboardTestOverlay = false
        }
    }

    /** Switches dock tabs, shared by a dock tap and a swipe so the two cannot diverge. */
    val goToDockRoute: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Which top-level screen is showing, if any. A detail route pushed on top of a tab is
    // deliberately not top-level: swiping out of the crop or edit screen would discard work
    // in progress, so the gesture is off there.
    val currentTopLevel =
        TopLevelDestinations.dockOrder.firstOrNull { route ->
            currentDestination?.hierarchy?.any { it.route == route } == true
        }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                // Only the rendering changed. The navigate/popUpTo/restoreState block below is the
                // same one NavigationBarItem was given, because the navigation was never the
                // problem -- four Material items in a fixed bar were.
                PillDock(
                    entries = screens,
                    isSelected = { route ->
                        currentDestination?.hierarchy?.any { it.route == route } == true
                    },
                    onSelect = goToDockRoute,
                )
            },
        ) { innerPadding ->
            val screenFadeMs = motionMs(SCREEN_FADE_MS)
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        // Padding alone is half the job. `Scaffold` hands its content the insets
                        // it wants applied but does not mark them as spent, so a screen that
                        // nests its own `Scaffold` or `TopAppBar` -- twelve of them do, every
                        // detail route in the app -- reads the full status bar height again and
                        // adds a second copy of it inside an area that has already been padded
                        // for it. The result is a header roughly a status bar taller than it
                        // was drawn to be. Consuming here fixes every one of them at the shared
                        // boundary instead of per screen.
                        .consumeWindowInsets(innerPadding)
                        // The content area shrinks above the keyboard instead of the whole window
                        // panning up under the status bar. With the search field now below the
                        // typing stats it sits low enough for the IME to cover it, and a pan
                        // pushed the screen's heading off the top. Paired with adjustResize in
                        // the manifest; what the dock already reserved is subtracted, so the
                        // padding is only the part of the IME above the dock.
                        .imePadding(),
            ) {
                NavHost(
                    navController = navController,
                    // A short crossfade in place of the library's 700ms default, and no slide: the
                    // dock order is not a spatial order a slide would be honest about, and a fade
                    // cannot move anything under the user's thumb. Zero under reduced motion.
                    enterTransition = { fadeIn(tween(screenFadeMs, easing = MotionEaseOut)) },
                    exitTransition = { fadeOut(tween(screenFadeMs, easing = MotionEaseOut)) },
                    popEnterTransition = { fadeIn(tween(screenFadeMs, easing = MotionEaseOut)) },
                    popExitTransition = { fadeOut(tween(screenFadeMs, easing = MotionEaseOut)) },
                    // The keyboard, not the sticker library. The keyboard is the app's flagship and
                    // the reason almost every launch happens -- landing on Stickers meant the
                    // common case cost a tap and the first screen described the smaller half of
                    // the app.
                    //
                    // This is also the back-stack root every dock tap pops to, so it decides where
                    // the system back button lands, not merely what is drawn first.
                    startDestination = TopLevelDestinations.START,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .dockSwipe(
                                enabled = currentTopLevel != null,
                                key = currentTopLevel ?: "",
                                onSwipe = { direction ->
                                    TopLevelDestinations
                                        .swipeTarget(currentTopLevel, direction)
                                        ?.let(goToDockRoute)
                                },
                            ),
                ) {
                    composable(TopLevelDestinations.STICKERS) {
                        StickersLibraryScreen(
                            onImagePicked = { uri ->
                                val encodedUri = Uri.encode(uri)
                                navController.navigate("studio/$encodedUri")
                            },
                            onVideoPicked = { uri ->
                                val encodedUri = Uri.encode(uri)
                                navController.navigate("trim_video/$encodedUri")
                            },
                            onStickerClick = { stickerId ->
                                navController.navigate("studio_edit/$stickerId")
                            },
                        )
                    }
                    composable(TopLevelDestinations.KEYBOARD) {
                        KeyboardSettingsScreen(
                            onNavigateToThemeEditor = { navController.navigate("theme_editor") },
                            onNavigateToLayoutEditor = { navController.navigate("layout_editor") },
                            onNavigateToVoiceSettings = {
                                navController.navigate("voice_settings")
                            },
                        )
                    }

                    composable("voice_settings") {
                        com.uncoalesced.stickykeys.ui.screens.VoiceSettingsScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable("theme_editor") {
                        com.uncoalesced.stickykeys.ui.screens.ThemeEditorScreen(
                            onNavigateBack = { navController.popBackStack() },
                            onOpenPreview = { navController.navigate("keyboard_preview") },
                        )
                    }

                    composable("keyboard_preview") {
                        com.uncoalesced.stickykeys.ui.screens.KeyboardPreviewScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable("layout_editor") {
                        com.uncoalesced.stickykeys.ui.screens.LayoutEditorScreen(
                            onNavigateBack = { navController.popBackStack() },
                        )
                    }

                    // No "transfer" route any more. The pairing controls are a section of Settings,
                    // so the graph's top level is exactly the three dock screens.
                    composable(TopLevelDestinations.SETTINGS) {
                        AppSettingsScreen(
                            onNavigateToManageCategories = {
                                navController.navigate("manage_categories")
                            },
                        )
                    }

                    composable("manage_categories") {
                        com.uncoalesced.stickykeys.ui.screens.ManageCategoriesScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    // Video Trim & Convert Flow
                    composable("trim_video/{uri}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.video.VideoTrimScreen(
                            videoUriString = uri,
                            onTrimComplete = { videoUri, startMs, endMs ->
                                val encodedUri = Uri.encode(videoUri)
                                navController.navigate("convert_video/$encodedUri/$startMs/$endMs")
                            },
                            onCancel = backToStickers,
                        )
                    }

                    composable("convert_video/{uri}/{startMs}/{endMs}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        val startMs =
                            backStackEntry.arguments?.getString("startMs")?.toLongOrNull() ?: 0L
                        val endMs =
                            backStackEntry.arguments?.getString("endMs")?.toLongOrNull() ?: 5000L

                        com.uncoalesced.stickykeys.ui.screens.video.VideoConvertScreen(
                            videoUriString = uri,
                            startMs = startMs,
                            endMs = endMs,
                            onConversionComplete = backToStickers,
                            onCancel = backToStickers,
                        )
                    }

                    // Unified Mini Sticker Editor (single screen with optional tool tabs)
                    composable("studio/{uri}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.studio.StickerStudioScreen(
                            sourceUriString = uri,
                            onComplete = backToStickers,
                            onCancel = backToStickers,
                        )
                    }

                    composable("studio_edit/{stickerId}") { backStackEntry ->
                        val stickerId = backStackEntry.arguments?.getString("stickerId") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.studio.StickerStudioScreen(
                            stickerId = stickerId,
                            onComplete = backToStickers,
                            onCancel = backToStickers,
                        )
                    }

                    // Legacy Edit Flow (retained for direct deep-link safety)
                    composable("edit/{stickerId}") { backStackEntry ->
                        val stickerId = backStackEntry.arguments?.getString("stickerId") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.edit.EditStickerScreen(
                            stickerId = stickerId,
                            onComplete = backToStickers,
                            onCancel = backToStickers,
                        )
                    }

                    // Creation flow
                    composable("crop/{uri}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.creation.CropScreen(
                            uriString = uri,
                            onCropComplete = { croppedUri ->
                                val encodedUri = Uri.encode(croppedUri)
                                navController.navigate("cutout/$encodedUri")
                            },
                            onCancel = backToStickers,
                        )
                    }

                    composable("cutout/{uri}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.creation.CutoutScreen(
                            uriString = uri,
                            onUseSticker = { cutoutUri ->
                                val encodedUri = Uri.encode(cutoutUri)
                                navController.navigate("save/$encodedUri")
                            },
                            onRefineEdges = { cutoutUri ->
                                val encodedUri = Uri.encode(cutoutUri)
                                navController.navigate("erase/$encodedUri")
                            },
                            onSkipToEraser = { croppedUri ->
                                val encodedUri = Uri.encode(croppedUri)
                                navController.navigate("erase/$encodedUri")
                            },
                            onCancel = backToStickers,
                        )
                    }

                    composable("erase/{uri}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.creation.EraseScreen(
                            uriString = uri,
                            onEraseComplete = { erasedUri ->
                                val encodedUri = Uri.encode(erasedUri)
                                navController.navigate("save/$encodedUri")
                            },
                            onCancel = backToStickers,
                        )
                    }

                    composable("save/{uri}") { backStackEntry ->
                        val uri = backStackEntry.arguments?.getString("uri") ?: ""
                        com.uncoalesced.stickykeys.ui.screens.creation.SaveStickerScreen(
                            uriString = uri,
                            onSaveComplete = backToStickers,
                            onCancel = backToStickers,
                        )
                    }
                }

                TestKeyboardFab(
                    visible = showTestFab && !showKeyboardTestOverlay && !isImeVisible,
                    onClick = { showKeyboardTestOverlay = true },
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = 16.dp),
                )
            }
        }

        KeyboardTestOverlay(
            visible = showKeyboardTestOverlay,
            value = testKeyboardText,
            onValueChange = { testKeyboardText = it },
            onDismiss = {
                testKeyboardText = TextFieldValue("")
                showKeyboardTestOverlay = false
            },
        )
    }
}

/**
 * The bottom dock: icon-only pills at rest, the active one expanding to show its name.
 *
 * Three destinations, not the five the reference image happened to draw. The reference is
 * generic placeholder content and its icon count is not a requirement; inventing a fifth
 * screen to match it would be building the app around a mockup.
 *
 * The selected item is the accent as a fill, with a black label: 5.18 against Watermelon,
 * where Porcelain would manage 4.03 and pass only as large text. Corners are the brand's 10dp
 * rather than a full pill, matching every card in the app.
 */
@Composable
private fun PillDock(
    entries: List<NavEntry>,
    isSelected: (String) -> Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(StickyKeysTheme.colors.background)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        entries.forEach { entry ->
            val selected = isSelected(entry.route)
            val weight by animateFloatAsState(
                targetValue = if (selected) DOCK_EXPANDED_WEIGHT else DOCK_COLLAPSED_WEIGHT,
                animationSpec = tween(motionMs(DOCK_EXPAND_MS), easing = MotionEaseOut),
                label = "dock-weight",
            )
            val fill by animateColorAsState(
                targetValue =
                    if (selected) StickyKeysTheme.colors.primary else Color.Transparent,
                animationSpec = tween(motionMs(PRESS_COLOR_ANIM_MS)),
                label = "dock-fill",
            )
            Row(
                modifier =
                    Modifier
                        .weight(weight)
                        .height(DOCK_ITEM_HEIGHT)
                        .background(fill, StickyKeysTheme.shapes.medium)
                        .clickable(
                            role = Role.Tab,
                            onClick = { onSelect(entry.route) },
                        ).padding(horizontal = 12.dp)
                        .semantics {
                            contentDescription = entry.title
                            stateDescription = if (selected) "Selected" else "Not selected"
                        },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = entry.icon,
                    // The label carries the name when it is shown, and the row's own semantics
                    // carry it when it is not, so announcing it here would double it up.
                    contentDescription = null,
                    tint =
                        if (selected) {
                            StickyKeysTheme.colors.onPrimary
                        } else {
                            StickyKeysTheme.colors.onBackground.copy(alpha = DOCK_INACTIVE_ALPHA)
                        },
                    modifier = Modifier.size(22.dp),
                )
                // Same length and curve as the pill's width change, so the label arrives with
                // the space it needs instead of a default spring racing the tween beside it.
                val labelMs = motionMs(DOCK_EXPAND_MS)
                AnimatedVisibility(
                    visible = selected,
                    enter =
                        fadeIn(tween(labelMs, easing = MotionEaseOut)) +
                            expandHorizontally(tween(labelMs, easing = MotionEaseOut)),
                    exit =
                        fadeOut(tween(labelMs, easing = MotionEaseOut)) +
                            shrinkHorizontally(tween(labelMs, easing = MotionEaseOut)),
                ) {
                    Text(
                        text = entry.title,
                        color = StickyKeysTheme.colors.onPrimary,
                        maxLines = 1,
                        style = StickyKeysTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

/** Tall enough to clear the 48dp touch guideline once the row's own padding is counted. */
private val DOCK_ITEM_HEIGHT = 44.dp

/** Matches the corner-hint dimming already used on the keyboard rather than a new value. */
private const val DOCK_INACTIVE_ALPHA = 0.6f

/**
 * A horizontal fling that moves between the dock's own destinations.
 *
 * Deliberately a gesture over the existing [NavHost] rather than a `HorizontalPager` holding
 * the three screens. A pager would track the finger, which is nicer, but the three dock
 * destinations are also the pager's only legal pages -- every other route is pushed on top of
 * one of them -- so it would mean lifting them out of the graph and losing the `saveState` /
 * `restoreState` behaviour that keeps each tab's scroll position across a switch. That is a
 * large change to the navigation of the whole app in exchange for a nicer transition.
 *
 * ponytail: no live tracking, the page changes on lift. Move to HorizontalPager if the
 * three dock screens ever stop being the only top-level routes.
 *
 * Children see the pointer first, so a horizontal drag a slider or a scrolling row has already
 * claimed is consumed before this ever sees it -- which is what stops the Height and Key Size
 * sliders on the Keyboard tab from flicking the user to another page.
 *
 * @param onSwipe called with -1 to go left (towards the first tab) or +1 to go right.
 */
private fun Modifier.dockSwipe(
    enabled: Boolean,
    key: Any,
    onSwipe: (Int) -> Unit,
): Modifier =
    if (!enabled) {
        this
    } else {
        this.pointerInput(key) {
            // A quarter of the width, so a deliberate sweep moves and a stray thumb does not.
            val threshold = size.width / 4f
            var travelled = 0f
            detectHorizontalDragGestures(
                onDragStart = { travelled = 0f },
                onDragCancel = { travelled = 0f },
                onDragEnd = {
                    if (abs(travelled) >= threshold) {
                        onSwipe(if (travelled < 0f) 1 else -1)
                    }
                },
            ) { change, dragAmount ->
                travelled += dragAmount
                change.consume()
            }
        }
    }
