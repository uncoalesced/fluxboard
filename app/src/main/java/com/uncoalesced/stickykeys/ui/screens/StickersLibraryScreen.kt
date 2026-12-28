// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.capture.MediaImageAccess
import com.uncoalesced.stickykeys.capture.ScreenshotHelper
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.stickercore.domain.model.Category
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.ScreenHeading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StickersLibraryScreen(
    viewModel: StickersViewModel = hiltViewModel(),
    onImagePicked: (String) -> Unit = {},
    onVideoPicked: (String) -> Unit = {},
    onStickerClick: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var stickerForMenu by remember { mutableStateOf<Sticker?>(null) }
    var pendingImportUris by remember { mutableStateOf<List<String>>(emptyList()) }
    val isBatchImporting by viewModel.isBatchImporting.collectAsStateWithLifecycle()
    val batchImportFailures by viewModel.batchImportFailures.collectAsStateWithLifecycle()

    val imagePickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10),
        ) { uris ->
            if (uris.isNotEmpty()) {
                pendingImportUris = uris.map { it.toString() }
            }
        }

    val videoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            uri?.let { onVideoPicked(it.toString()) }
        }

    // Set when the screenshot lookup finds nothing, so the failure is visible rather than the
    // button appearing dead. See the dialog at the bottom of this screen.
    var screenshotUnavailable by remember { mutableStateOf(false) }
    // Set when the user declined gallery access, which needs different wording: nothing is
    // broken and there may well be a screenshot there, we just cannot look.
    var screenshotAccessDenied by remember { mutableStateOf(false) }

    val screenshotContext = LocalContext.current
    val screenshotScope = rememberCoroutineScope()

    /** Runs the lookup, assuming access has already been established. */
    fun grabLatestScreenshot() {
        screenshotScope.launch {
            val uri = ScreenshotHelper.getLastScreenshotUri(screenshotContext)
            if (uri != null) onImagePicked(uri.toString()) else screenshotUnavailable = true
        }
    }

    // Requested here, at the button, rather than at first launch -- the app is usable without
    // it and most sessions never touch this feature.
    val screenshotPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { results ->
            // Any grant is enough to query, including the narrower "Select photos" choice on
            // Android 14+. Insisting on the full-library permission would reject exactly the
            // users who made the more privacy-preserving choice.
            if (results.values.any { it }) grabLatestScreenshot() else screenshotAccessDenied = true
        }

    when (val current = state) {
        is StickersUiState.Loading -> LoadingScreen()
        is StickersUiState.Success -> {
            Scaffold(
                containerColor = StickyKeysTheme.colors.background,
                floatingActionButton = {
                    StickerImportActions(
                        onImportVideo = {
                            videoPickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly,
                                ),
                            )
                        },
                        onUseScreenshot = {
                            // Ask only when we cannot already read. Reading MediaStore for
                            // images this app did not create needs READ_MEDIA_IMAGES, and
                            // without it the query returns an empty cursor rather than an
                            // error -- which is why this button used to do nothing at all
                            // on every device running API 33 or newer.
                            if (MediaImageAccess.hasAccess(screenshotContext)) {
                                grabLatestScreenshot()
                            } else {
                                screenshotPermissionLauncher.launch(
                                    MediaImageAccess.requiredPermissions(),
                                )
                            }
                        },
                        onPickImage = {
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        },
                    )
                },
            ) { paddingValues ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                ) {
                    // Smart-cast once rather than re-casting at each use: the repeated
                    // `current.currentTab as TabFilter.CategoryFilter` was both unreadable and
                    // the reason two of these lines could not be wrapped inside the limit.
                    val activeCategoryId =
                        (current.currentTab as? TabFilter.CategoryFilter)?.category?.id

                    // A heading, which this screen was the only dock destination without.
                    // Keyboard settings opens with one and Settings opens with the app's own
                    // name; this one began with a row of category tabs, so nothing on it said
                    // where you were and the tab strip had to carry that job as well as its
                    // own. The count sits beside it because a library is a thing with a size.
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = StickyKeysTheme.spacing.md,
                                    end = StickyKeysTheme.spacing.md,
                                    top = StickyKeysTheme.spacing.md,
                                    bottom = StickyKeysTheme.spacing.sm,
                                ),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // The same heading the Keyboard tab opens with, so moving between
                        // tabs does not change the weight of the first thing read.
                        ScreenHeading(text = stringResource(R.string.text_stickers))
                        if (current.stickers.isNotEmpty()) {
                            Text(
                                text =
                                    pluralStringResource(
                                        R.plurals.sticker_count,
                                        current.stickers.size,
                                        current.stickers.size,
                                    ),
                                style = StickyKeysTheme.typography.labelMedium,
                                color = StickyKeysTheme.colors.onSurfaceVariant,
                            )
                        }
                    }

                    // Category & Filter Tabs
                    ScrollableTabRow(
                        selectedTabIndex =
                            when (current.currentTab) {
                                is TabFilter.All -> 0
                                is TabFilter.Favourites -> 1
                                is TabFilter.CategoryFilter ->
                                    2 +
                                        current.categories.indexOfFirst {
                                            it.id == activeCategoryId
                                        }
                            }.coerceAtLeast(0),
                        edgePadding = StickyKeysTheme.spacing.sm,
                        // On the ground with ink labels. The tab text used to inherit the accent
                        // text tone over a #4B4B4B strip, 3.27, under what a label needs; the
                        // accent stays on the indicator line, which is a fill.
                        containerColor = StickyKeysTheme.colors.background,
                        contentColor = StickyKeysTheme.colors.onBackground,
                    ) {
                        Tab(
                            selected = current.currentTab is TabFilter.All,
                            onClick = { viewModel.selectTab(TabFilter.All) },
                            text = { Text(stringResource(R.string.text_all)) },
                        )
                        Tab(
                            selected = current.currentTab is TabFilter.Favourites,
                            onClick = { viewModel.selectTab(TabFilter.Favourites) },
                            text = { Text(stringResource(R.string.text_favourites)) },
                        )
                        current.categories.forEach { category ->
                            Tab(
                                selected = activeCategoryId == category.id,
                                onClick = {
                                    viewModel.selectTab(
                                        TabFilter.CategoryFilter(category),
                                    )
                                },
                                text = { Text(category.name) },
                            )
                        }
                        IconButton(onClick = { showAddCategoryDialog = true }) {
                            Text(
                                stringResource(R.string.text_),
                                style = StickyKeysTheme.typography.titleMedium,
                            )
                        }
                    }

                    // Stickers Grid
                    if (current.stickers.isEmpty()) {
                        // An empty tab used to be one grey sentence in the middle of a black
                        // screen: "No stickers in this view." It said the same thing whether
                        // the library was empty because the app had just been installed,
                        // because nothing had been favourited yet, or because a category was
                        // new -- three situations with three different next steps, and the
                        // first of those is the first screen a new user ever sees here.
                        EmptyLibraryState(tab = current.currentTab)
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 100.dp),
                            contentPadding = PaddingValues(StickyKeysTheme.spacing.md),
                            horizontalArrangement =
                                Arrangement.spacedBy(
                                    StickyKeysTheme.spacing.sm,
                                ),
                            verticalArrangement =
                                Arrangement.spacedBy(
                                    StickyKeysTheme.spacing.sm,
                                ),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(
                                current.stickers,
                                key = { _, it -> it.id },
                            ) { index, sticker ->
                                StickerGridItem(
                                    sticker = sticker,
                                    positionLabel =
                                        "Sticker ${index + 1} of ${current.stickers.size}",
                                    onStickerClick = { onStickerClick(sticker.id) },
                                    onToggleFavourite = { viewModel.toggleFavourite(sticker.id) },
                                    onLongClick = { stickerForMenu = sticker },
                                )
                            }
                        }
                    }
                }
            }

            // Dialog for adding Category
            if (showAddCategoryDialog) {
                AddCategoryDialog(
                    onDismiss = { showAddCategoryDialog = false },
                    onAddCategory = { name ->
                        viewModel.addCategory(name)
                        showAddCategoryDialog = false
                    },
                )
            }

            // Context Options for Sticker
            // Held in a local: a second tap can land after the first has cleared the state.
            stickerForMenu?.let { menuSticker ->
                StickerContextMenuDialog(
                    sticker = menuSticker,
                    categories = current.categories,
                    onDismiss = { stickerForMenu = null },
                    onAssignCategory = { catId ->
                        viewModel.assignCategory(menuSticker, catId)
                        stickerForMenu = null
                    },
                    onDeleteSticker = {
                        viewModel.deleteSticker(menuSticker.id)
                        stickerForMenu = null
                    },
                )
            }

            // Dialog for choosing Import Mode
            if (pendingImportUris.isNotEmpty()) {
                val context = LocalContext.current
                AlertDialog(
                    onDismissRequest = { pendingImportUris = emptyList() },
                    title = {
                        Text(
                            pluralStringResource(
                                R.plurals.import_images_title,
                                pendingImportUris.size,
                                pendingImportUris.size,
                            ),
                        )
                    },
                    text = {
                        Text(
                            stringResource(
                                R.string.text_choose_how_to_process_your_selected_photos,
                            ),
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val uris = pendingImportUris
                                pendingImportUris = emptyList()
                                viewModel.batchImportStickers(uris, context)
                            },
                        ) {
                            Text(stringResource(R.string.text_auto_segment_batch))
                        }
                    },
                    dismissButton = {
                        OutlinedButton(
                            onClick = {
                                val firstUri = pendingImportUris.first()
                                pendingImportUris = emptyList()
                                onImagePicked(firstUri)
                            },
                        ) {
                            Text(stringResource(R.string.text_custom_edit))
                        }
                    },
                )
            }

            if (batchImportFailures > 0) {
                AlertDialog(
                    onDismissRequest = { viewModel.clearBatchImportFailures() },
                    text = {
                        Text(
                            pluralStringResource(
                                R.plurals.batch_import_failed,
                                batchImportFailures,
                                batchImportFailures,
                            ),
                        )
                    },
                    confirmButton = {
                        Button(onClick = { viewModel.clearBatchImportFailures() }) {
                            Text(stringResource(R.string.text_back))
                        }
                    },
                )
            }

            if (isBatchImporting) {
                AlertDialog(
                    onDismissRequest = {},
                    title = { Text(stringResource(R.string.text_batch_importing)) },
                    text = {
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(
                                    StickyKeysTheme.spacing.md,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator()
                            Text(stringResource(R.string.text_segmenting_saving_stickers))
                        }
                    },
                    confirmButton = {},
                )
            }

            if (screenshotUnavailable) {
                AlertDialog(
                    onDismissRequest = { screenshotUnavailable = false },
                    title = { Text(stringResource(R.string.text_no_screenshot_found)) },
                    text = {
                        // Two ways to reach here now that the permission exists: there really
                        // is no screenshot, or the user granted access to a selection that
                        // does not include one. The second is worth naming, because from the
                        // user's side it looks like the app ignoring a screenshot they can see.
                        Text(
                            if (MediaImageAccess.isPartialAccess(screenshotContext)) {
                                stringResource(R.string.text_no_screenshot_found_partial)
                            } else {
                                stringResource(R.string.text_no_screenshot_found_body)
                            },
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            screenshotUnavailable = false
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        }) { Text(stringResource(R.string.text_choose_an_image)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { screenshotUnavailable = false }) {
                            Text(stringResource(R.string.text_close))
                        }
                    },
                )
            }

            if (screenshotAccessDenied) {
                AlertDialog(
                    onDismissRequest = { screenshotAccessDenied = false },
                    title = { Text(stringResource(R.string.text_gallery_access_needed)) },
                    text = { Text(stringResource(R.string.text_gallery_access_needed_body)) },
                    confirmButton = {
                        // The picker needs no permission at all, so declining gallery access
                        // never leaves the feature unreachable -- it costs one extra tap.
                        TextButton(onClick = {
                            screenshotAccessDenied = false
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        }) { Text(stringResource(R.string.text_choose_an_image)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { screenshotAccessDenied = false }) {
                            Text(stringResource(R.string.text_close))
                        }
                    },
                )
            }
        }
    }
}

private const val THUMBNAIL_CACHE_MAX_BYTES = 10 * 1024 * 1024 // 10 MB

private object StickerThumbnailCache {
    private val cache =
        object : LruCache<String, ImageBitmap>(THUMBNAIL_CACHE_MAX_BYTES) {
            override fun sizeOf(
                key: String,
                value: ImageBitmap,
            ): Int = value.width * value.height * 4
        }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(
        key: String,
        bitmap: ImageBitmap,
    ) {
        cache.put(key, bitmap)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerGridItem(
    sticker: Sticker,
    positionLabel: String,
    onStickerClick: () -> Unit,
    onToggleFavourite: () -> Unit,
    onLongClick: () -> Unit,
) {
    val imageBitmap =
        produceState<ImageBitmap?>(
            initialValue = null,
            sticker.id,
            sticker.thumbnailFile.path,
            sticker.createdAt,
        ) {
            value =
                withContext(Dispatchers.IO) {
                    val file = sticker.thumbnailFile
                    if (!file.exists()) return@withContext null
                    val cacheKey = "${file.absolutePath}:${file.lastModified()}"
                    StickerThumbnailCache.get(cacheKey)?.let { return@withContext it }
                    val decoded =
                        BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
                    decoded.asImageBitmap().also { StickerThumbnailCache.put(cacheKey, it) }
                }
        }.value

    Card(
        modifier =
            Modifier
                .size(100.dp)
                .combinedClickable(
                    onClick = onStickerClick,
                    onLongClick = onLongClick,
                ),
        colors = CardDefaults.cardColors(containerColor = StickyKeysTheme.colors.surfaceVariant),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Every item used to announce the identical string "Sticker", so a screen
            // reader user could not tell one grid cell from the next, nor how far through
            // the grid they were. The favourite state belongs in the same announcement --
            // it is otherwise conveyed only by a star glyph and a colour.
            val favouriteSuffix = if (sticker.isFavourite) ", favourite" else ""
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = positionLabel + favouriteSuffix,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(StickyKeysTheme.spacing.xs),
                )
            } else {
                Text(
                    "Sticker",
                    style = StickyKeysTheme.typography.labelMedium,
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .semantics {
                                contentDescription = positionLabel + favouriteSuffix
                            },
                )
            }

            IconButton(
                onClick = onToggleFavourite,
                modifier =
                    Modifier
                        .size(24.dp)
                        .align(Alignment.TopEnd)
                        .semantics {
                            contentDescription = "Favourite"
                            role = Role.Switch
                            stateDescription = if (sticker.isFavourite) "On" else "Off"
                        },
            ) {
                Text(
                    text = if (sticker.isFavourite) "★" else "☆",
                    color =
                        if (sticker.isFavourite) {
                            StickyKeysTheme.colors.primary
                        } else {
                            StickyKeysTheme.colors.onBackground
                        },
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

@Composable
private fun AddCategoryDialog(
    onDismiss: () -> Unit,
    onAddCategory: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.text_new_category)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.text_category_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onAddCategory(text) },
            ) { Text(stringResource(R.string.text_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.text_cancel)) }
        },
    )
}

@Composable
private fun StickerContextMenuDialog(
    sticker: Sticker,
    categories: List<Category>,
    onDismiss: () -> Unit,
    onAssignCategory: (String?) -> Unit,
    onDeleteSticker: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.text_sticker_options)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.xs)) {
                Text(
                    stringResource(R.string.text_assign_category),
                    style = StickyKeysTheme.typography.bodyMedium,
                )
                TextButton(onClick = { onAssignCategory(null) }) {
                    Text(
                        if (sticker.categoryId ==
                            null
                        ) {
                            "• None (Unassigned)"
                        } else {
                            "None (Unassigned)"
                        },
                    )
                }
                categories.forEach { cat ->
                    TextButton(onClick = { onAssignCategory(cat.id) }) {
                        Text(if (sticker.categoryId == cat.id) "• ${cat.name}" else cat.name)
                    }
                }
                HorizontalDivider()
                TextButton(onClick = onDeleteSticker) {
                    Text(
                        stringResource(R.string.text_delete_sticker),
                        color = StickyKeysTheme.colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.text_close)) }
        },
    )
}

/**
 * What an empty tab says, which depends on why it is empty.
 *
 * There used to be one line for all three cases: "No stickers in this view." That is the
 * first screen a new install shows on this tab, and it read as a dead end rather than as a
 * library waiting to be filled. The three situations have three different next steps, and
 * only one of them is "you have not made anything yet".
 *
 * No illustration, deliberately. The app ships no artwork of its own beyond the launcher
 * mark, and inventing a spot drawing here would be a design decision taken in passing.
 */
@Composable
private fun EmptyLibraryState(tab: TabFilter) {
    val headline =
        when (tab) {
            is TabFilter.All -> stringResource(R.string.text_library_empty_title)
            is TabFilter.Favourites -> stringResource(R.string.text_favourites_empty_title)
            is TabFilter.CategoryFilter ->
                stringResource(R.string.text_category_empty_title, tab.category.name)
        }
    val body =
        when (tab) {
            is TabFilter.All -> stringResource(R.string.text_library_empty_body)
            is TabFilter.Favourites -> stringResource(R.string.text_favourites_empty_body)
            is TabFilter.CategoryFilter -> stringResource(R.string.text_category_empty_body)
        }

    Box(
        modifier = Modifier.fillMaxSize().padding(StickyKeysTheme.spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.sm),
        ) {
            Text(
                text = headline,
                style = StickyKeysTheme.typography.titleMedium,
                color = StickyKeysTheme.colors.onBackground,
                textAlign = TextAlign.Center,
            )
            Text(
                text = body,
                style = StickyKeysTheme.typography.bodyMedium,
                // Dimmer than the headline so the two read as one block rather than as two
                // competing sentences.
                color = StickyKeysTheme.colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * The buttons that start a new sticker. Scaffold places this slot against the end margin without
 * limiting its width, so a row wider than the space left runs off the start of the screen, which
 * is what clipped the first button. Filling the width less twice that margin keeps it on screen.
 */
@Composable
internal fun StickerImportActions(
    onImportVideo: () -> Unit,
    onUseScreenshot: () -> Unit,
    onPickImage: () -> Unit,
) {
    val videoDescription = stringResource(R.string.desc_import_video)
    val screenshotDescription = stringResource(R.string.desc_import_screenshot)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExtendedFloatingActionButton(
            onClick = onImportVideo,
            modifier =
                Modifier
                    .weight(1f)
                    .semantics { contentDescription = videoDescription },
            containerColor = StickyKeysTheme.colors.surfaceVariant,
            contentColor = StickyKeysTheme.colors.onBackground,
        ) {
            Text(
                stringResource(R.string.text_import_video),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        ExtendedFloatingActionButton(
            onClick = onUseScreenshot,
            modifier =
                Modifier
                    .weight(1f)
                    .semantics { contentDescription = screenshotDescription },
            containerColor = StickyKeysTheme.colors.secondary,
            contentColor = StickyKeysTheme.colors.onSecondary,
        ) {
            Text(
                stringResource(R.string.text_extract_screenshot),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        FloatingActionButton(
            onClick = onPickImage,
            containerColor = StickyKeysTheme.colors.primary,
            contentColor = StickyKeysTheme.colors.onPrimary,
        ) {
            Text(stringResource(R.string.text_))
        }
    }
}
