// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme

private val SEARCH_RESULTS_STRIP_HEIGHT = 44.dp
private val SEARCH_INPUT_ROW_HEIGHT = 44.dp
private val EMOJI_STRIP_ITEM_SIZE = 40.dp

/**
 * Compact 2-row header rendered above the real [TypingKeyboardView] during
 * [AppMode.EMOJI_SEARCH]:
 * - Top row: `<` back-to-picker button + horizontal live-matched emoji strip.
 * - Second row: pill search indicator (`Q` + active query + clear `X`) + `->` done button.
 *
 * Tapping an emoji inserts it into the host editor while remaining in search mode for
 * effortless multi-emoji selection; `<` returns to [AppMode.EMOJI_PICKER], and `->` (or the
 * keyboard's Enter key) returns to [AppMode.TYPING].
 */
@Composable
internal fun EmojiSearchOverlay(
    viewModel: EmojiPickerViewModel,
    onEmojiSelect: (String) -> Unit,
    onBackToPicker: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val query by viewModel.searchQuery.collectAsState()
    val filtered by viewModel.filteredEmojiGroups.collectAsState()
    val recent by viewModel.recentEmoji.collectAsState()
    val haptics = LocalHapticsManager.current
    val indication = LocalIndication.current

    val stripGlyphs =
        remember(query, filtered, recent) {
            if (query.isBlank()) {
                val defaultGroup =
                    filtered
                        .firstOrNull()
                        ?.emoji
                        .orEmpty()
                        .map { it.glyph }
                (recent + defaultGroup).distinct().take(48)
            } else {
                filtered
                    .firstOrNull()
                    ?.emoji
                    .orEmpty()
                    .map { it.glyph }
            }
        }

    val toolbarBg = StickyKeysTheme.roleColors.toolbarSurface ?: StickyKeysTheme.colors.surface

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(toolbarBg),
    ) {
        // Row 1: Back to Emoji Picker + live emoji results strip
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(SEARCH_RESULTS_STRIP_HEIGHT)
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
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = indication,
                            role = Role.Button,
                            onClick = onBackToPicker,
                        ).semantics { contentDescription = "Back to emoji picker" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_key_arrow_back),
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

            if (stripGlyphs.isEmpty() && query.isNotBlank()) {
                Box(
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = "No matching emoji",
                        color = StickyKeysTheme.colors.onSurfaceVariant,
                        style = StickyKeysTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val listState = rememberLazyListState()
                LaunchedEffect(query, stripGlyphs.firstOrNull()) {
                    if (stripGlyphs.isNotEmpty()) {
                        listState.scrollToItem(0)
                    }
                }
                LazyRow(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(items = stripGlyphs, key = { it }) { glyph ->
                        Box(
                            modifier =
                                Modifier
                                    .size(EMOJI_STRIP_ITEM_SIZE)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = indication,
                                        role = Role.Button,
                                    ) {
                                        haptics?.performKeyPressHaptic()
                                        onEmojiSelect(glyph)
                                    }.semantics { contentDescription = "Insert $glyph" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = glyph,
                                fontSize = 23.sp,
                            )
                        }
                    }
                }
            }
        }

        // Subtle divider separating live results strip from search pill row.
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(StickyKeysTheme.colors.outline.copy(alpha = 0.14f)),
        )

        // Row 2: Pill search input + Done (->) button
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(SEARCH_INPUT_ROW_HEIGHT)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(StickyKeysTheme.colors.surfaceVariant)
                        .border(
                            width = 1.dp,
                            color =
                                if (query.isNotEmpty()) {
                                    StickyKeysTheme.colors.primary.copy(alpha = 0.7f)
                                } else {
                                    StickyKeysTheme.colors.outline.copy(alpha = 0.35f)
                                },
                            shape = CircleShape,
                        ).padding(horizontal = 12.dp)
                        .semantics {
                            contentDescription =
                                if (query.isEmpty()) {
                                    "Search emojis"
                                } else {
                                    "Searching $query"
                                }
                        },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_key_search),
                    contentDescription = null,
                    tint = StickyKeysTheme.colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = query.ifEmpty { "Search emoji..." },
                    color =
                        if (query.isEmpty()) {
                            StickyKeysTheme.colors.onSurfaceVariant
                        } else {
                            StickyKeysTheme.colors.onSurface
                        },
                    style = StickyKeysTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (query.isNotEmpty()) {
                    Box(
                        modifier =
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = indication,
                                    role = Role.Button,
                                ) { viewModel.clearSearch() }
                                .semantics { contentDescription = "Clear emoji search" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_key_search_close),
                            contentDescription = null,
                            tint = StickyKeysTheme.colors.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }

            Box(
                modifier =
                    Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(StickyKeysTheme.colors.primary)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = indication,
                            role = Role.Button,
                            onClick = onDone,
                        ).padding(horizontal = 14.dp)
                        .semantics { contentDescription = "Done searching emoji" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_key_arrow_forward),
                    contentDescription = null,
                    tint = StickyKeysTheme.colors.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(StickyKeysTheme.colors.outline.copy(alpha = 0.18f)),
        )
    }
}
