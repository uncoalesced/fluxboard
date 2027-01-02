// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.ime.AnimatedStickerImage
import com.uncoalesced.stickykeys.keyboardcore.ime.StickerThumbnailCache
import com.uncoalesced.stickykeys.keyboardcore.ime.isAnimatedImage
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.stickercore.domain.model.Category
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.editor.StickerGallerySaver
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.ScreenHeading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import com.uncoalesced.stickykeys.keyboardcore.R as KbR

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
    var animatedStickerForPreview by remember { mutableStateOf<Sticker?>(null) }

    val imagePickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) {
                onImagePicked(uri.toString())
            }
        }

    val videoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            uri?.let { onVideoPicked(it.toString()) }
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
                        val favSelected = current.currentTab is TabFilter.Favourites
                        Tab(
                            selected = favSelected,
                            onClick = { viewModel.selectTab(TabFilter.Favourites) },
                            text = {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter =
                                            painterResource(
                                                if (favSelected) {
                                                    KbR.drawable.ic_heart_filled
                                                } else {
                                                    KbR.drawable.ic_heart_outline
                                                },
                                            ),
                                        contentDescription = null,
                                        tint =
                                            if (favSelected) {
                                                StickyKeysTheme.colors.primary
                                            } else {
                                                StickyKeysTheme.colors.onSurfaceVariant
                                            },
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(stringResource(R.string.text_favourites))
                                }
                            },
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
                            contentPadding =
                                PaddingValues(
                                    start = StickyKeysTheme.spacing.md,
                                    end = StickyKeysTheme.spacing.md,
                                    top = StickyKeysTheme.spacing.md,
                                    bottom = 96.dp,
                                ),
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
                                    onAnimatedStickerClick = {
                                        animatedStickerForPreview = sticker
                                    },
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

            // Animated GIF Preview & Manage Dialog (never routes to static StickerStudioScreen)
            animatedStickerForPreview?.let { previewTarget ->
                val liveSticker =
                    current.stickers.find { it.id == previewTarget.id } ?: previewTarget
                AnimatedGifPreviewDialog(
                    sticker = liveSticker,
                    categories = current.categories,
                    onDismiss = { animatedStickerForPreview = null },
                    onToggleFavourite = { viewModel.toggleFavourite(liveSticker.id) },
                    onAssignCategory = { catId ->
                        viewModel.assignCategory(liveSticker, catId)
                    },
                    onDeleteSticker = {
                        viewModel.deleteSticker(liveSticker.id)
                        animatedStickerForPreview = null
                    },
                )
            }
        }
    }
}

private data class AnimatedStickerInfo(
    val isAnimated: Boolean = false,
    val hasMediaFile: Boolean = false,
)

private val AnimatedStickerInfoCache =
    java.util.concurrent.ConcurrentHashMap<String, AnimatedStickerInfo>()

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerGridItem(
    sticker: Sticker,
    positionLabel: String,
    onStickerClick: () -> Unit,
    onToggleFavourite: () -> Unit,
    onLongClick: () -> Unit,
    onAnimatedStickerClick: (() -> Unit)? = null,
) {
    val cacheKey =
        remember(sticker.id, sticker.createdAt, sticker.thumbnailFile.path) {
            "${sticker.id}:${sticker.createdAt}:${sticker.thumbnailFile.path}"
        }
    val isGifMime = sticker.mimeType == "image/gif"
    val animatedInfoKey =
        remember(sticker.id, sticker.mimeType, sticker.file.path, sticker.createdAt) {
            "${sticker.id}:${sticker.mimeType}:${sticker.file.path}:${sticker.createdAt}"
        }
    val cachedAnimatedInfo = remember(animatedInfoKey) { AnimatedStickerInfoCache[animatedInfoKey] }
    val animatedInfo by
        produceState(
            initialValue =
                cachedAnimatedInfo
                    ?: AnimatedStickerInfo(isAnimated = isGifMime, hasMediaFile = false),
            key1 = animatedInfoKey,
        ) {
            if (cachedAnimatedInfo != null) {
                value = cachedAnimatedInfo
                return@produceState
            }
            value =
                withContext(Dispatchers.IO) {
                    val isAnim = isGifMime || isAnimatedImage(sticker.file)
                    val hasFile = sticker.file.exists() || sticker.thumbnailFile.exists()
                    AnimatedStickerInfo(isAnimated = isAnim, hasMediaFile = hasFile).also {
                        if (AnimatedStickerInfoCache.size >= 512) {
                            AnimatedStickerInfoCache.clear()
                        }
                        AnimatedStickerInfoCache[animatedInfoKey] = it
                    }
                }
        }

    val cached = remember(cacheKey) { StickerThumbnailCache.get(cacheKey) }
    val imageBitmap =
        if (animatedInfo.isAnimated) {
            null
        } else if (cached != null) {
            cached
        } else {
            val loaded by produceState<ImageBitmap?>(initialValue = null, key1 = cacheKey) {
                value =
                    withContext(Dispatchers.IO) {
                        val file = sticker.thumbnailFile
                        if (!file.exists()) return@withContext null
                        BitmapFactory
                            .decodeFile(file.absolutePath)
                            ?.asImageBitmap()
                            ?.also { StickerThumbnailCache.put(cacheKey, it) }
                    }
            }
            loaded
        }

    Card(
        modifier =
            Modifier
                .size(100.dp)
                .combinedClickable(
                    onClick = {
                        if (animatedInfo.isAnimated && onAnimatedStickerClick != null) {
                            onAnimatedStickerClick()
                        } else {
                            onStickerClick()
                        }
                    },
                    onLongClick = onLongClick,
                ),
        colors = CardDefaults.cardColors(containerColor = StickyKeysTheme.colors.surfaceVariant),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Every item used to announce the identical string "Sticker", so a screen
            // reader user could not tell one grid cell from the next, nor how far through
            // the grid they were. The favourite state belongs in the same announcement --
            // it is otherwise conveyed only by a heart icon and a colour.
            val favouriteSuffix = if (sticker.isFavourite) ", favourite" else ""
            if (animatedInfo.isAnimated && animatedInfo.hasMediaFile) {
                AnimatedStickerImage(
                    stickerFile = sticker.file,
                    thumbnailFile = sticker.thumbnailFile,
                    cacheKey = cacheKey,
                    isAnimated = true,
                    contentDescription = positionLabel + favouriteSuffix,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(StickyKeysTheme.spacing.xs),
                    maxTargetPx = 160,
                )
            } else if (imageBitmap != null) {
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
                    if (animatedInfo.isAnimated) "GIF" else "Sticker",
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
                        .size(48.dp)
                        .align(Alignment.TopEnd)
                        .semantics {
                            contentDescription = "Favourite"
                            role = Role.Switch
                            stateDescription = if (sticker.isFavourite) "On" else "Off"
                        },
            ) {
                Icon(
                    painter =
                        painterResource(
                            if (sticker.isFavourite) {
                                KbR.drawable.ic_heart_filled
                            } else {
                                KbR.drawable.ic_heart_outline
                            },
                        ),
                    contentDescription = null,
                    tint =
                        if (sticker.isFavourite) {
                            StickyKeysTheme.colors.primary
                        } else {
                            StickyKeysTheme.colors.onBackground
                        },
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AnimatedGifPreviewDialog(
    sticker: Sticker,
    categories: List<Category>,
    onDismiss: () -> Unit,
    onToggleFavourite: () -> Unit,
    onAssignCategory: (String?) -> Unit,
    onDeleteSticker: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSavingToGallery by remember { mutableStateOf(false) }

    val mediaInfo by
        produceState(
            initialValue = Pair(0L, sticker.mimeType.equals("image/webp", ignoreCase = true)),
            key1 = sticker.file.path,
            key2 = sticker.createdAt,
        ) {
            value =
                withContext(Dispatchers.IO) {
                    val size = sticker.file.length()
                    val isWebp =
                        if (sticker.mimeType.equals("image/webp", ignoreCase = true)) {
                            true
                        } else {
                            runCatching {
                                sticker.file.inputStream().use { stream ->
                                    val header = ByteArray(12)
                                    val read = stream.read(header)
                                    read >= 12 &&
                                        header[0] == 'R'.code.toByte() &&
                                        header[1] == 'I'.code.toByte() &&
                                        header[2] == 'F'.code.toByte() &&
                                        header[3] == 'F'.code.toByte() &&
                                        header[8] == 'W'.code.toByte() &&
                                        header[9] == 'E'.code.toByte() &&
                                        header[10] == 'B'.code.toByte() &&
                                        header[11] == 'P'.code.toByte()
                                }
                            }.getOrDefault(false)
                        }
                    size to isWebp
                }
        }
    val fileSizeBytes = mediaInfo.first
    val isWebp = mediaInfo.second
    val formatLabel = if (isWebp) "WebP" else "GIF"
    val exportMimeType = if (isWebp) "image/webp" else "image/gif"
    val exportExtension = if (isWebp) "webp" else "gif"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StickyKeysTheme.colors.surface,
        title = {
            Text(
                text = "$formatLabel Preview",
                style = StickyKeysTheme.typography.titleMedium,
                color = StickyKeysTheme.colors.onSurface,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.sm),
            ) {
                AnimatedStickerImage(
                    stickerFile = sticker.file,
                    thumbnailFile = sticker.thumbnailFile,
                    cacheKey = "${sticker.id}:${sticker.createdAt}:dialog",
                    isAnimated = true,
                    contentDescription = "Animated $formatLabel preview",
                    modifier =
                        Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(StickyKeysTheme.colors.surfaceVariant),
                    maxTargetPx = 480,
                )

                Text(
                    text = "${formatGifSize(fileSizeBytes)} · $formatLabel",
                    fontFamily = FluxMono,
                    fontSize = 12.sp,
                    color = StickyKeysTheme.colors.onSurfaceVariant,
                )

                Button(
                    onClick = {
                        if (isSavingToGallery) return@Button
                        isSavingToGallery = true
                        scope.launch {
                            val result =
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val bytes = sticker.file.readBytes()
                                        StickerGallerySaver
                                            .saveToGallery(
                                                context = context,
                                                bytes = bytes,
                                                mimeType = exportMimeType,
                                                extension = exportExtension,
                                            ).getOrThrow()
                                    }
                                }
                            isSavingToGallery = false
                            val message =
                                if (result.isSuccess) {
                                    "Saved $formatLabel to Pictures/FluxBoard"
                                } else {
                                    "Could not save $formatLabel to Gallery"
                                }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isSavingToGallery,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = StickyKeysTheme.colors.primary,
                            contentColor = StickyKeysTheme.colors.onPrimary,
                        ),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                ) {
                    Text(if (isSavingToGallery) "Saving..." else "Save to Gallery")
                }

                OutlinedButton(
                    onClick = onToggleFavourite,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                ) {
                    Icon(
                        painter =
                            painterResource(
                                if (sticker.isFavourite) {
                                    KbR.drawable.ic_heart_filled
                                } else {
                                    KbR.drawable.ic_heart_outline
                                },
                            ),
                        contentDescription = null,
                        tint =
                            if (sticker.isFavourite) {
                                StickyKeysTheme.colors.primary
                            } else {
                                StickyKeysTheme.colors.onSurface
                            },
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (sticker.isFavourite) {
                            "Remove from Favourites"
                        } else {
                            "Add to Favourites"
                        },
                    )
                }

                if (categories.isNotEmpty()) {
                    HorizontalDivider(color = StickyKeysTheme.colors.outline)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.text_assign_category),
                            style = StickyKeysTheme.typography.bodyMedium,
                            color = StickyKeysTheme.colors.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { onAssignCategory(null) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                if (sticker.categoryId == null) {
                                    "• None (Unassigned)"
                                } else {
                                    "None (Unassigned)"
                                },
                            )
                        }
                        categories.forEach { cat ->
                            TextButton(
                                onClick = { onAssignCategory(cat.id) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    if (sticker.categoryId == cat.id) {
                                        "• ${cat.name}"
                                    } else {
                                        cat.name
                                    },
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = StickyKeysTheme.colors.outline)

                TextButton(
                    onClick = onDeleteSticker,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.text_delete),
                        color = StickyKeysTheme.colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.text_close))
            }
        },
    )
}

private fun formatGifSize(bytes: Long): String =
    when {
        bytes <= 0L -> "0 KB"
        bytes < 1024L * 1024L -> {
            val kb = bytes / 1024.0
            String.format(Locale.US, "%.0f KB", kb)
        }
        else -> {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(Locale.US, "%.1f MB", mb)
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
    onPickImage: () -> Unit,
) {
    val gifDescription = "Import GIF or video"
    Row(
        horizontalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExtendedFloatingActionButton(
            onClick = onImportVideo,
            modifier =
                Modifier.semantics { contentDescription = gifDescription },
            containerColor = StickyKeysTheme.colors.surfaceVariant,
            contentColor = StickyKeysTheme.colors.onSurface,
        ) {
            Text(
                text = "GIF",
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
