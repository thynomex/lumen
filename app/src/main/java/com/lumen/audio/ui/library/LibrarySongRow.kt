package com.lumen.audio.ui.library

import com.lumen.audio.model.ArtistCredit
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumen.audio.model.SongItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val SINGLE_ROW_SHAPE = RoundedCornerShape(24.dp)
private val TOP_ROW_SHAPE = RoundedCornerShape(24.dp, 24.dp, 4.dp, 4.dp)
private val MIDDLE_ROW_SHAPE = RoundedCornerShape(4.dp)
private val BOTTOM_ROW_SHAPE = RoundedCornerShape(4.dp, 4.dp, 24.dp, 24.dp)

/** Stable value inputs ensure same-ID metadata edits invalidate retained lazy rows. */
@Immutable
internal data class LibrarySongRowMetadata(
    val title: String,
    val artist: String,
    val isExplicit: Boolean,
    val artworkKey: String
)

/** Queue gestures never remove a library song, so idle rows need no dismissal anchors or layout. */
@Composable
internal fun LibrarySongRow(
    song: SongItem,
    metadata: LibrarySongRowMetadata,
    rowIndex: Int,
    isPlaying: Boolean,
    isFavorite: Boolean,
    localIndex: Int,
    localCount: Int,
    actions: LibrarySongActions,
    artworkPlaceholder: Painter
) {
    val first = localIndex == 0
    val last = localIndex == localCount - 1
    val shape = when {
        first && last -> SINGLE_ROW_SHAPE
        first -> TOP_ROW_SHAPE
        last -> BOTTOM_ROW_SHAPE
        else -> MIDDLE_ROW_SHAPE
    }
    val colors = MaterialTheme.colorScheme
    val contentColor = if (isPlaying) colors.onPrimaryContainer else colors.onSurface
    val supportingColor = if (isPlaying) contentColor.copy(alpha = .8f) else colors.onSurfaceVariant
    val accent = if (isPlaying) colors.onPrimaryContainer else colors.primary
    val context = LocalContext.current
    val density = LocalDensity.current
    val artSizePx = with(density) { 54.dp.toPx().roundToInt().coerceAtLeast(1) }
    // SongItem equality is ID-only, so the caller passes stable metadata values for invalidation.
    val artwork = song.getArtworkModel()
    val art = remember(context, metadata.artworkKey, artSizePx) {
        ImageRequest.Builder(context).data(artwork)
            .size(artSizePx)
            .crossfade(false).build()
    }
    var offset by remember { mutableFloatStateOf(0f) }
    // A provider retains the latest object even when its ID-only equality matches old metadata.
    val currentSong by rememberUpdatedState({ song })
    val currentActions by rememberUpdatedState(actions)
    val onClick = remember(actions, rowIndex) { { actions.onClick(rowIndex) } }
    val onLongClick = remember(actions, rowIndex) { { actions.onLongClick(rowIndex) } }
    val threshold = with(density) { 56.dp.toPx() }
    val indication = remember { LibraryRowIndication(shape, contentColor) }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val gestures = remember(threshold, direction) {
        Modifier.pointerInput(threshold, direction) {
            try {
                coroutineScope {
                    var returning: Job? = null
                    var gestureDistance = 0f
                    fun returnToRest() {
                        returning?.cancel()
                        if (offset == 0f) {
                            returning = null
                            return
                        }
                        returning = launch {
                            animate(offset, 0f, animationSpec = tween(120)) { value, _ -> offset = value }
                        }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = {
                            returning?.cancel()
                            gestureDistance = 0f
                            offset = 0f
                        },
                        onDragCancel = { returnToRest() },
                        onDragEnd = {
                            val logicalOffset = gestureDistance * direction
                            if (abs(logicalOffset) >= threshold) {
                                val item = currentSong()
                                val handler = currentActions
                                if (logicalOffset > 0) handler.onQueueNext(item) else handler.onQueue(item)
                            }
                            returnToRest()
                        }
                    ) { change, amount ->
                        change.consume()
                        gestureDistance += amount
                        offset = gestureDistance.coerceIn(-size.width.toFloat(), size.width.toFloat())
                    }
                }
            } finally {
                offset = 0f
            }
        }
    }
    val swiping by remember { derivedStateOf { offset != 0f } }
    val swipingNext by remember(direction) { derivedStateOf { offset * direction > 0f } }
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).then(gestures)) {
        // No background composition, icon, animation or extra measure pass during vertical scroll.
        if (swiping) {
            val next = swipingNext
            Box(
                Modifier.matchParentSize()
                    .background(if (next) colors.primaryContainer else colors.secondaryContainer, shape),
                contentAlignment = if (next) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                Icon(
                    if (next) Icons.Default.SkipNext else Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    tint = if (next) colors.onPrimaryContainer else colors.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
        }
        val translation = if (!swiping) Modifier else Modifier.graphicsLayer {
            translationX = offset
            this.shape = shape
            clip = true
        }
        Row(
            Modifier.fillMaxWidth().then(translation)
                .background(if (isPlaying) colors.primaryContainer else colors.surfaceContainer, shape)
                .then(LibraryRowIndicationElement(indication, shape, contentColor))
                .combinedClickable(interactionSource = null, indication = indication,
                    onClick = onClick, onLongClick = onLongClick)
                .heightIn(min = 74.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    art, contentDescription = "Album Art",
                    placeholder = artworkPlaceholder, error = artworkPlaceholder, fallback = artworkPlaceholder,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop
                )
            }
            Column(Modifier.weight(1f)) {
                Text(metadata.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = contentColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ArtistCredit.display(metadata.artist), style = MaterialTheme.typography.bodyMedium,
                    color = supportingColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (metadata.isExplicit) com.lumen.audio.ui.components.ExplicitBadge()
            if (isFavorite) Icon(Icons.Default.Favorite, "Favorite", Modifier.size(18.dp), tint = accent)
            if (isPlaying) Icon(Icons.Default.PlayArrow, "Now Playing", Modifier.size(22.dp), tint = accent)
            androidx.compose.material3.IconButton(
                onClick = onLongClick,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Default.MoreVert,
                    contentDescription = "More Options",
                    tint = supportingColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** Recycled rows update their outline without restarting the interaction collector. */
private data class LibraryRowIndicationElement(
    val indication: LibraryRowIndication,
    val shape: RoundedCornerShape,
    val color: Color
) : ModifierNodeElement<LibraryRowAppearanceNode>() {
    override fun create() = LibraryRowAppearanceNode(indication).also { update(it) }

    override fun update(node: LibraryRowAppearanceNode) {
        node.indication = indication
        node.indication.shape = shape
        node.indication.color = color
    }

    override fun InspectorInfo.inspectableProperties() { name = "libraryRowIndication" }
}

private class LibraryRowAppearanceNode(var indication: LibraryRowIndication) : Modifier.Node()

/** CombinedClickable still creates its source and collecting draw node only on interaction. */
private class LibraryRowIndication(shape: RoundedCornerShape, color: Color) : IndicationNodeFactory {
    var shape by mutableStateOf(shape)
    var color by mutableStateOf(color)
    override fun create(interactionSource: InteractionSource) = LibraryRowIndicationNode(interactionSource, this)
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

private class LibraryRowIndicationNode(
    private val interactionSource: InteractionSource,
    private val indication: LibraryRowIndication
) : Modifier.Node(), DrawModifierNode {
    private val presses = mutableSetOf<PressInteraction.Press>()
    private var pressAlpha = 0f
    private var focused = false
    private var hovered = false
    private var release: Job? = null

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        release?.cancel()
                        presses.add(interaction)
                        pressAlpha = .12f
                    }
                    is PressInteraction.Release -> releasePress(interaction.press)
                    is PressInteraction.Cancel -> cancelPress(interaction.press)
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                    is HoverInteraction.Enter -> hovered = true
                    is HoverInteraction.Exit -> hovered = false
                }
                invalidateDraw()
            }
        }
    }

    private fun releasePress(press: PressInteraction.Press) {
        if (!presses.remove(press)) return
        if (presses.isEmpty() && pressAlpha != 0f) {
            release?.cancel()
            release = coroutineScope.launch {
                animate(pressAlpha, 0f, animationSpec = tween(120)) { alpha, _ ->
                    pressAlpha = alpha
                    invalidateDraw()
                }
            }
        }
    }

    private fun cancelPress(press: PressInteraction.Press) {
        if (!presses.remove(press)) return
        if (presses.isEmpty()) {
            release?.cancel()
            release = null
            pressAlpha = 0f
        }
    }

    override fun onReset() {
        resetFeedback()
        invalidateDraw()
    }

    override fun onDetach() {
        resetFeedback()
    }

    private fun resetFeedback() {
        release?.cancel()
        release = null
        presses.clear()
        pressAlpha = 0f
        focused = false
        hovered = false
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val alpha = max(pressAlpha, if (focused) .12f else if (hovered) .08f else 0f)
        if (alpha > 0f) {
            drawOutline(indication.shape.createOutline(size, layoutDirection, this), indication.color.copy(alpha = alpha))
        }
    }
}
