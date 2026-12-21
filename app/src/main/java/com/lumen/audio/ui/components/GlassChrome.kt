package com.lumen.audio.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.material3.Surface
import com.lumen.audio.util.tvFocusHighlight
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.lumen.audio.R
import com.lumen.audio.ui.theme.GlassQuality
import com.lumen.audio.ui.theme.GlassStyle
import com.lumen.audio.ui.theme.GlassTokens

fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(GlassTokens.CardRadius),
    style: GlassStyle = GlassTokens.Chrome,
    quality: GlassQuality = GlassQuality.Balanced,
    isDark: Boolean = true,
    tint: Color = Color.Transparent
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val contentClip = Path().apply { addOutline(outline) }
    val surface = tint.compositeOver(style.surfaceColor(quality, isDark))
    val highlightAlpha = if (isDark) style.darkHighlightAlpha else style.lightHighlightAlpha
    val highlight = if (quality != GlassQuality.Off && style.borderWidth > 0.dp) {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = highlightAlpha), Color.White.copy(alpha = 0.035f)),
            startY = 0f,
            endY = size.height.coerceAtLeast(1f)
        )
    } else null
    val border = Stroke(style.borderWidth.toPx())
    onDrawWithContent {
        drawOutline(outline, surface)
        clipPath(contentClip) { this@onDrawWithContent.drawContent() }
        if (highlight != null) drawOutline(outline, highlight, style = border)
    }
}

fun shouldBlurGlassBackdrop(apiLevel: Int, quality: GlassQuality, isVisible: Boolean): Boolean =
    apiLevel >= 31 && quality == GlassQuality.LiquidGlass && isVisible

@RequiresApi(Build.VERSION_CODES.S)
private object GlassBlurApi31 {
    @DoNotInline
    fun create(radiusPx: Float) = RenderEffect.createBlurEffect(
        radiusPx, radiusPx, Shader.TileMode.CLAMP
    ).asComposeRenderEffect()
}

@Composable
fun GlassBackdropLayer(
    staticBackdrop: ImageBitmap?,
    modifier: Modifier = Modifier,
    quality: GlassQuality = GlassQuality.Balanced,
    isVisible: Boolean = true,
    isDark: Boolean = isSystemInDarkTheme(),
    shape: Shape = RoundedCornerShape(GlassTokens.CardRadius),
    style: GlassStyle = GlassTokens.Chrome,
    blurRadius: Dp = GlassTokens.BackdropBlurRadius
) {
    if (!isVisible) return
    val radiusPx = with(LocalDensity.current) {
        if (blurRadius.value.isFinite()) {
            blurRadius.coerceIn(0.dp, GlassTokens.MaxBackdropBlurRadius).toPx()
        } else 0f
    }
    val useBlur = shouldBlurGlassBackdrop(Build.VERSION.SDK_INT, quality, isVisible) &&
        staticBackdrop != null && radiusPx > 0f
    val effect = remember(useBlur, radiusPx) {
        if (useBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            GlassBlurApi31.create(radiusPx)
        } else null
    }
    Box(modifier.glassSurface(shape, style, GlassQuality.Off, isDark)) {
        if (effect != null && staticBackdrop != null) {
            Image(
                bitmap = staticBackdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().graphicsLayer { renderEffect = effect }
            )
            Box(Modifier.matchParentSize().background(style.surfaceColor(quality, isDark)))
        }
    }
}

@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassTokens.Chrome,
    quality: GlassQuality = GlassQuality.Balanced,
    isDark: Boolean = isSystemInDarkTheme(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.glassSurface(CircleShape, style, quality, isDark).padding(contentPadding), content = content)
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassTokens.Card,
    quality: GlassQuality = GlassQuality.Balanced,
    isDark: Boolean = isSystemInDarkTheme(),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier.glassSurface(RoundedCornerShape(GlassTokens.CardRadius), style, quality, isDark)
            .padding(contentPadding),
        content = content
    )
}

@Immutable
data class GlassNavDestination(val route: String, val label: String, @param:DrawableRes val iconResId: Int)

object GlassNavigationDefaults {
    fun isFloating(style: String?, glassQuality: String?): Boolean = when (style) {
        "docked" -> false
        "floating" -> true
        else -> glassQuality != "off"
    }

    val destinations: List<GlassNavDestination> = listOf(
        GlassNavDestination("explore", "Explore", R.drawable.ic_explore),
        GlassNavDestination("library", "Library", R.drawable.ic_library_music),
        GlassNavDestination("effects", "Effects", R.drawable.ic_equalizer),
        GlassNavDestination("settings", "Settings", R.drawable.ic_settings)
    )
}

fun resolveGlassNavTranslation(translationY: Float, playerExpansionFraction: Float, slideDistancePx: Float): Float {
    if (!slideDistancePx.isFinite() || slideDistancePx <= 0f) return 0f
    val base = if (translationY.isFinite()) translationY.coerceIn(0f, slideDistancePx) else 0f
    val expansion = if (playerExpansionFraction.isFinite()) playerExpansionFraction.coerceIn(0f, 1f) else 0f
    return (base + slideDistancePx * expansion).coerceAtMost(slideDistancePx)
}

fun resolveGlassNavSlideDistance(requestedPx: Float?, measuredPx: Float): Float = when {
    requestedPx != null && requestedPx.isFinite() && requestedPx > 0f -> requestedPx
    measuredPx.isFinite() && measuredPx > 0f -> measuredPx
    else -> 0f
}

@Composable
fun GlassFloatingNavBar(
    selectedRoute: String?,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    destinations: List<GlassNavDestination> = GlassNavigationDefaults.destinations,
    quality: GlassQuality = GlassQuality.Balanced,
    isDark: Boolean = isSystemInDarkTheme(),
    showLabels: Boolean = true,
    translationY: () -> Float = { 0f },
    playerExpansionFraction: () -> Float = { 0f },
    slideDistancePx: Float? = null,
    reduceMotionPref: Boolean = false,
    optics: Modifier = Modifier,
    scrollToTop: Boolean = false,
    onSearchClick: (() -> Unit)? = null
) {
    if (destinations.isEmpty()) return
    val density = LocalDensity.current
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val floatingBarHeight = 64.dp
    val travelPx = resolveGlassNavSlideDistance(slideDistancePx, with(density) {
        (floatingBarHeight + bottomInset + GlassTokens.ChromeMargin * 2).toPx()
    })
    val pillFillColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.86f else 0.90f)
    val pillBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.45f else 0.35f)
    val surfaceBase = MaterialTheme.colorScheme.surfaceContainerHigh
    val navChromeBackground = remember(quality, surfaceBase, isDark) { when (quality) {
        GlassQuality.Off -> androidx.compose.ui.graphics.SolidColor(surfaceBase)
        GlassQuality.Balanced -> androidx.compose.ui.graphics.SolidColor(
            surfaceBase.copy(alpha = if (isDark) 0.56f else 0.68f)
        )
        GlassQuality.LiquidGlass -> Brush.verticalGradient(
            colors = if (isDark) {
                listOf(
                    Color.White.copy(alpha = 0.20f),
                    Color(0xFF10131C).copy(alpha = 0.26f),
                    Color.White.copy(alpha = 0.08f)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.56f),
                    Color.White.copy(alpha = 0.24f),
                    Color.White.copy(alpha = 0.42f)
                )
            }
        )
    } }
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val navChromeBorderWidth = if (quality == GlassQuality.LiquidGlass) 1.35.dp else 1.dp
    val navChromeBorderBrush = remember(quality, isDark, outlineVariant, primaryColor) { when (quality) {
        GlassQuality.Off -> androidx.compose.ui.graphics.SolidColor(
            outlineVariant.copy(alpha = 0.45f)
        )
        GlassQuality.Balanced -> androidx.compose.ui.graphics.SolidColor(
            Color.White.copy(alpha = if (isDark) 0.16f else 0.38f)
        )
        GlassQuality.LiquidGlass -> Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = if (isDark) 0.68f else 0.90f),
                primaryColor.copy(alpha = if (isDark) 0.34f else 0.28f),
                Color.White.copy(alpha = if (isDark) 0.14f else 0.32f),
                Color.White.copy(alpha = if (isDark) 0.52f else 0.78f)
            )
        )
    } }
    val fabTint = when (quality) {
        GlassQuality.Off -> surfaceBase
        GlassQuality.Balanced -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.52f)
        GlassQuality.LiquidGlass -> Color.Transparent
    }
    Box(
        modifier.graphicsLayer {
            val offset = resolveGlassNavTranslation(translationY(), playerExpansionFraction(), travelPx)
            this.translationY = offset
            alpha = if (offset >= travelPx - 1f) 0f else 1f
        }.semantics {
            if (resolveGlassNavTranslation(translationY(), playerExpansionFraction(), travelPx) >= travelPx - 1f) {
                hideFromAccessibility()
            }
        }.padding(
            start = GlassTokens.HorizontalMargin,
            end = GlassTokens.HorizontalMargin,
            top = GlassTokens.ChromeMargin,
            bottom = bottomInset + GlassTokens.ChromeMargin
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(floatingBarHeight)
                    .then(optics)
                    .background(navChromeBackground, CircleShape)
                    .border(navChromeBorderWidth, navChromeBorderBrush, CircleShape)
                    .clip(CircleShape)
                    .selectableGroup()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                destinations.forEach { destination ->
                    key(destination.route) {
                        val selected = destination.route == selectedRoute
                        val itemContentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            modifier = Modifier
                                .height(46.dp)
                                .clip(CircleShape)
                                .then(
                                    if (selected) {
                                        Modifier
                                            .background(pillFillColor, CircleShape)
                                            .border(1.dp, pillBorderColor, CircleShape)
                                    } else {
                                        Modifier
                                    }
                                )
                                .tvFocusHighlight(CircleShape)
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = { onNavigate(destination.route) }
                                )
                                .then(if (reduceMotionPref) Modifier else Modifier.animateContentSize())
                                .padding(horizontal = if (selected && showLabels) 16.dp else 14.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(destination.iconResId),
                                contentDescription = if (selected && showLabels) null else destination.label,
                                tint = itemContentColor,
                                modifier = Modifier.size(22.dp)
                            )
                            AnimatedVisibility(
                                visible = selected && showLabels,
                                enter = if (reduceMotionPref) EnterTransition.None else fadeIn() + expandHorizontally(),
                                exit = if (reduceMotionPref) ExitTransition.None else fadeOut() + shrinkHorizontally()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = destination.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                        color = itemContentColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (onSearchClick != null) {
                Surface(
                    onClick = onSearchClick,
                    shape = CircleShape,
                    color = fabTint,
                    border = null,
                    modifier = Modifier
                        .size(floatingBarHeight)
                        .then(optics)
                        .background(navChromeBackground, CircleShape)
                        .border(navChromeBorderWidth, navChromeBorderBrush, CircleShape)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (scrollToTop) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.Search,
                            contentDescription = if (scrollToTop) "Scroll to top" else "Search",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GlassNavigationRail(
    selectedRoute: String?,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    destinations: List<GlassNavDestination> = GlassNavigationDefaults.destinations,
    quality: GlassQuality = GlassQuality.Balanced,
    isDark: Boolean = isSystemInDarkTheme(),
    showLabels: Boolean = true
) {
    if (destinations.isEmpty()) return
    Column(
        modifier.width(GlassTokens.NavigationRailWidth).fillMaxHeight()
            .glassSurface(RoundedCornerShape(GlassTokens.CardRadius), GlassTokens.Chrome, quality, isDark)
            .statusBarsPadding().navigationBarsPadding().displayCutoutPadding()
            .selectableGroup().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        destinations.forEach { destination ->
            key(destination.route) {
                NavigationRailItem(
                    modifier = Modifier.tvFocusHighlight(),
                    selected = destination.route == selectedRoute,
                    onClick = { onNavigate(destination.route) },
                    icon = {
                        Icon(painterResource(destination.iconResId), if (showLabels) null else destination.label)
                    },
                    label = if (showLabels) { { Text(destination.label, maxLines = 1, overflow = TextOverflow.Ellipsis) } } else null,
                    alwaysShowLabel = showLabels
                )
            }
        }
    }
}
