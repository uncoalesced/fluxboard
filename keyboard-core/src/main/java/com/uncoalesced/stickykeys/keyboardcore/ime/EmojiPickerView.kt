// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.emoji.EMOTICONS
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker

/** Height of the search + category strip along the top of the picker. */
private val TAB_STRIP_HEIGHT = 44.dp

/** Emoji are drawn by the system font, so the cell only needs to be a comfortable target. */
private val EMOJI_CELL = 46.dp

/** Wide enough for the longest kaomoji in [EMOTICONS] at 13sp without clipping it. */
private val EMOTICON_CELL = 112.dp

private val EMOTICON_ROW = 40.dp
private val STICKER_CELL = 72.dp

/** Bottom action bar height balancing compact layout and comfortable thumb targets. */
private val EMOJI_ACTION_BAR_HEIGHT = 50.dp

private val ACTION_KEYCAP_SHAPE = RoundedCornerShape(10.dp)
private val GRID_CONTENT_PADDING = PaddingValues(horizontal = 8.dp, vertical = 6.dp)

/**
 * One picker for stickers and emoji.
 *
 * Emoji are plain Unicode text drawn by the platform's own emoji font -- no artwork is
 * bundled and nothing is downloaded. Only the categorisation is shipped, because Android
 * exposes no API for it; see [com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiRepository].
 *
 * Stickers are the second tab and come from the existing repository, not a second data path.
 * The top strip is dedicated solely to Search + categories; a single ABC return control sits
 * on the bottom-left opposite Backspace.
 */
@Composable
internal fun EmojiPickerView(
    viewModel: EmojiPickerViewModel,
    fileManager: com.uncoalesced.stickykeys.stickercore.data.file.StickerFileManager,
    onEmojiClick: (String) -> Unit,
    /**
     * Committed as plain text and not recorded anywhere, which is what separates it from
     * [onEmojiClick]: an emoticon is characters the keyboard could already type, so there is
     * nothing about it for the Recent grid to be a shortcut to.
     */
    onEmoticonClick: (String) -> Unit,
    onStickerClick: (Sticker) -> Unit,
    onBackToKeyboard: () -> Unit,
    onBackspace: () -> Unit,
    onOpenSearch: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val groups by viewModel.emojiGroups.collectAsState()
    val stickers by viewModel.stickers.collectAsState()
    val selectedTab by viewModel.selectedTab.collectAsState()
    val recent by viewModel.recentEmoji.collectAsState()
    // Remembered instances, not fresh ones per recomposition: the gesture machine
    // writes into them and a reallocated holder loses the press mid-gesture.
    val emojiBackspacePressed = remember { mutableStateOf(false) }
    val emojiBackspaceAlternates = remember { KeyAlternatesState() }

    val toolbarBg = StickyKeysTheme.roleColors.toolbarSurface ?: StickyKeysTheme.colors.surface

    // Recent leads, because that is where the emoji key lands and it is what a user reaching
    // for the picker mid-message almost always wants. Stickers follows, then the emoji groups
    // in the order emoji-test.txt lists them, which is the order every other picker uses.
    val tabLabels =
        remember(groups) {
            listOf(RECENT_TAB_LABEL, STICKERS_TAB, EMOTICONS_TAB_LABEL) + groups.map { it.name }
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(StickyKeysTheme.colors.background),
    ) {
        // Top strip: leading Search pill + vertical divider + full-width category strip.
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(TAB_STRIP_HEIGHT)
                    .background(toolbarBg)
                    .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(36.dp)
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .background(StickyKeysTheme.colors.surfaceVariant)
                        .clickable(role = Role.Button, onClick = onOpenSearch)
                        .semantics { contentDescription = "Search emoji" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_key_search),
                    contentDescription = null,
                    tint = StickyKeysTheme.colors.onSurface,
                    modifier = Modifier.size(18.dp),
                )
            }

            Box(
                modifier =
                    Modifier
                        .padding(horizontal = 6.dp)
                        .width(1.dp)
                        .height(22.dp)
                        .background(StickyKeysTheme.colors.outline.copy(alpha = 0.25f)),
            )

            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(tabLabels.size) { index ->
                    val label = tabLabels[index]
                    val selected = index == selectedTab
                    val iconRes = categoryIconFor(label)
                    val chipModifier =
                        if (iconRes != null) {
                            Modifier.size(34.dp)
                        } else {
                            Modifier
                                .height(34.dp)
                                .widthIn(min = 34.dp)
                                .padding(horizontal = 8.dp)
                        }
                    Box(
                        modifier =
                            chipModifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) {
                                        StickyKeysTheme.colors.primary
                                    } else {
                                        Color.Transparent
                                    },
                                    RoundedCornerShape(10.dp),
                                ).clickable { viewModel.selectTab(index) }
                                .semantics {
                                    role = Role.Tab
                                    contentDescription = label
                                    stateDescription =
                                        if (selected) "Selected" else "Not selected"
                                },
                        contentAlignment = Alignment.Center,
                    ) {
                        val contentTint =
                            if (selected) {
                                StickyKeysTheme.colors.onPrimary
                            } else {
                                StickyKeysTheme.colors.onSurfaceVariant
                            }
                        if (iconRes != null) {
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = null,
                                tint = contentTint,
                                modifier = Modifier.size(20.dp),
                            )
                        } else if (label == EMOTICONS_TAB_LABEL) {
                            Text(
                                text = "^_^",
                                maxLines = 1,
                                color = contentTint,
                                style = StickyKeysTheme.typography.labelMedium,
                            )
                        } else {
                            Text(
                                text = label,
                                maxLines = 1,
                                color = contentTint,
                                style = StickyKeysTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }

        // Subtle hairline between top strip and scrollable grid.
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(StickyKeysTheme.colors.outline.copy(alpha = 0.14f)),
        )

        if (selectedTab == EmojiPickerViewModel.RECENT_TAB) {
            if (recent.isEmpty()) {
                PickerEmptyState(
                    iconRes = R.drawable.ic_emoji_category_recent,
                    label = "Emoji you use will show up here",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(EMOJI_CELL),
                    contentPadding = GRID_CONTENT_PADDING,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) {
                    items(items = recent, key = { it }) { glyph ->
                        Box(
                            modifier =
                                Modifier
                                    .aspectRatio(1f)
                                    .clip(StickyKeysTheme.shapes.medium)
                                    .clickable(role = Role.Button) { onEmojiClick(glyph) }
                                    .semantics { contentDescription = "Recently used $glyph" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = glyph, fontSize = 24.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        } else if (selectedTab == EmojiPickerViewModel.EMOTICONS_TAB) {
            // Wider cells than the emoji grid and not square: an emoticon is a short string
            // rather than one glyph, so a square cell sized for a single character would clip
            // every kaomoji in the list. Nothing here is recorded into Recent -- that grid is
            // the emoji the user sent, and mixing text into it would make the emoji key land
            // on a mixture of the two.
            LazyVerticalGrid(
                columns = GridCells.Adaptive(EMOTICON_CELL),
                contentPadding = GRID_CONTENT_PADDING,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                items(items = EMOTICONS, key = { it }) { emoticon ->
                    Box(
                        modifier =
                            Modifier
                                .height(EMOTICON_ROW)
                                .clip(StickyKeysTheme.shapes.medium)
                                .clickable(role = Role.Button) { onEmoticonClick(emoticon) }
                                .semantics { contentDescription = "Emoticon $emoticon" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emoticon,
                            fontSize = 13.sp,
                            maxLines = 1,
                            color = StickyKeysTheme.colors.onSurface,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else if (selectedTab == EmojiPickerViewModel.STICKERS_TAB_INDEX) {
            StickerTabGrid(
                stickers = stickers,
                fileManager = fileManager,
                onStickerClick = onStickerClick,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            val group = groups.getOrNull(selectedTab - EmojiPickerViewModel.FIRST_EMOJI_TAB)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(EMOJI_CELL),
                contentPadding = GRID_CONTENT_PADDING,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                items(
                    items = group?.emoji.orEmpty(),
                    key = { it.glyph },
                ) { emoji ->
                    Box(
                        modifier =
                            Modifier
                                .aspectRatio(1f)
                                .clip(StickyKeysTheme.shapes.medium)
                                .clickable(role = Role.Button) { onEmojiClick(emoji.glyph) }
                                .semantics { contentDescription = emoji.name },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emoji.glyph,
                            fontSize = 24.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        // Top hairline divider for the bottom action bar.
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(StickyKeysTheme.colors.outline.copy(alpha = 0.18f)),
        )

        // Bottom action bar: single ABC return keycap on the left, active category label in the
        // center, and hold-to-repeat Backspace keycap on the right.
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(EMOJI_ACTION_BAR_HEIGHT)
                    .background(toolbarBg)
                    .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier =
                    Modifier
                        .widthIn(min = 56.dp)
                        .height(38.dp)
                        .minimumInteractiveComponentSize()
                        .clip(ACTION_KEYCAP_SHAPE)
                        .background(
                            StickyKeysTheme.colors.surfaceVariant,
                            ACTION_KEYCAP_SHAPE,
                        ).clickable(role = Role.Button, onClick = onBackToKeyboard)
                        .padding(horizontal = 12.dp)
                        .semantics { contentDescription = "Back to keyboard" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = ABC_TAB,
                    maxLines = 1,
                    color = StickyKeysTheme.colors.onSurfaceVariant,
                    style = StickyKeysTheme.typography.labelLarge,
                )
            }

            Text(
                text = tabLabels.getOrNull(selectedTab).orEmpty(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = StickyKeysTheme.colors.onSurfaceVariant.copy(alpha = 0.72f),
                style = StickyKeysTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
            )

            Box(
                modifier =
                    Modifier
                        .size(width = 52.dp, height = 38.dp)
                        .minimumInteractiveComponentSize()
                        .clip(ACTION_KEYCAP_SHAPE)
                        .background(
                            StickyKeysTheme.colors.surfaceVariant,
                            ACTION_KEYCAP_SHAPE,
                        ).keyGestures(
                            keyOutput = "DEL",
                            longPress = LongPress.Repeat,
                            alternates = emojiBackspaceAlternates,
                            cellWidthPx = 1f,
                            keyBounds = { Rect.Zero },
                            onCommit = { onBackspace() },
                            pressed = emojiBackspacePressed,
                        ).semantics {
                            role = Role.Button
                            contentDescription = "Backspace"
                            onClick(label = "Delete") {
                                onBackspace()
                                true
                            }
                        },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_key_backspace),
                    contentDescription = null,
                    tint = StickyKeysTheme.colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PickerEmptyState(
    iconRes: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = StickyKeysTheme.colors.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(28.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = label,
                color = StickyKeysTheme.colors.onSurfaceVariant,
                style = StickyKeysTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private const val STICKERS_TAB = "Stickers"

private fun categoryIconFor(label: String): Int? =
    when (label) {
        RECENT_TAB_LABEL -> R.drawable.ic_emoji_category_recent
        STICKERS_TAB -> R.drawable.ic_emoji_category_stickers
        "Smileys & Emotion" -> R.drawable.ic_emoji_category_smileys
        "People & Body" -> R.drawable.ic_emoji_category_people
        "Animals & Nature" -> R.drawable.ic_emoji_category_nature
        "Food & Drink" -> R.drawable.ic_emoji_category_food
        "Travel & Places" -> R.drawable.ic_emoji_category_travel
        "Activities" -> R.drawable.ic_emoji_category_activities
        "Objects" -> R.drawable.ic_emoji_category_objects
        "Symbols" -> R.drawable.ic_emoji_category_symbols
        "Flags" -> R.drawable.ic_emoji_category_flags
        else -> null
    }

/** The first tab, and where the emoji key lands. */
private const val RECENT_TAB_LABEL = "Recent"

// The tab holds text emoticons, and the label deliberately does not say so: "Emojis" is
// what the tester asked for it to read, matching the keyboard he compared it against.
// The constant and the data keep the accurate name so the code still describes itself.
private const val EMOTICONS_TAB_LABEL = "Emojis"

/** The universal label for "back to the letters", on every keyboard that has this panel. */
private const val ABC_TAB = "ABC"

@Composable
private fun StickerTabGrid(
    stickers: List<Sticker>,
    fileManager: com.uncoalesced.stickykeys.stickercore.data.file.StickerFileManager,
    onStickerClick: (Sticker) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (stickers.isEmpty()) {
        PickerEmptyState(
            iconRes = R.drawable.ic_emoji_category_stickers,
            label = "No stickers yet",
            modifier = modifier,
        )
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(STICKER_CELL),
        contentPadding = GRID_CONTENT_PADDING,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        itemsIndexed(items = stickers, key = { _, s -> s.id }) { index, sticker ->
            Box(contentAlignment = Alignment.Center) {
                // The existing thumbnail composable, not a second decoder. It already does the
                // off-main-thread decode keyed on sticker id.
                StickerThumbnail(
                    sticker = sticker,
                    fileManager = fileManager,
                    // A raw UUID is not a description. Favourites lead this grid, so whether an
                    // item is one is the only thing about its position worth announcing.
                    contentDescription =
                        if (sticker.isFavourite) {
                            "Favourite sticker ${index + 1} of ${stickers.size}"
                        } else {
                            "Sticker ${index + 1} of ${stickers.size}"
                        },
                    onClick = { onStickerClick(sticker) },
                )
                if (sticker.isFavourite) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(StickyKeysTheme.colors.surface.copy(alpha = 0.85f))
                                .padding(3.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_heart_filled),
                            contentDescription = null,
                            tint = StickyKeysTheme.colors.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}
