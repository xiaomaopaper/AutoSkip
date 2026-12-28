package top.xjunz.automator.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.itos.coui.icon.Icon
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlin.math.roundToInt

/**
 * AGSL Liquid Glass Lens Shader with SDF rounded-rect edge refraction + 7-band spectral chromatic dispersion.
 */
private const val LIQUID_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float2 offset;
uniform float4 cornerRadii;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y; else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x; else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0) + float2(1e-5));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    return 1.0 - sqrt(max(0.0, 1.0 - x * x));
}

half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(1.0));
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);
    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);
    float d = circleMap(clamp(1.0 - (-sd) / max(refractionHeight, 1.0), 0.0, 1.0)) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 normCenter = centeredCoord / max(length(centeredCoord), 1e-4);
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normCenter);
    float2 refractedCoord = coord + d * grad;

    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / max(halfSize.x * halfSize.y, 1.0));
    float2 dispersedCoord = d * grad * dispersionIntensity;

    half4 color = half4(0.0);
    half4 red = content.eval(refractedCoord + dispersedCoord);
    color.r += red.r / 3.5; color.a += red.a / 7.0;
    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
    color.r += orange.r / 3.5; color.g += orange.g / 7.0; color.a += orange.a / 7.0;
    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
    color.r += yellow.r / 3.5; color.g += yellow.g / 3.5; color.a += yellow.a / 7.0;
    half4 green = content.eval(refractedCoord);
    color.g += green.g / 3.5; color.a += green.a / 7.0;
    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
    color.g += cyan.g / 3.5; color.b += cyan.b / 3.0; color.a += cyan.a / 7.0;
    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
    color.b += blue.b / 3.0; color.a += blue.a / 7.0;
    half4 purple = content.eval(refractedCoord - dispersedCoord);
    color.r += purple.r / 7.0; color.b += purple.b / 3.0; color.a += purple.a / 7.0;
    return color;
}
"""

data class LiquidGlassTabItem(
    val title: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

/**
 * Floating Liquid Glass Bottom Bar with real-time AGSL optical refraction,
 * 7-band chromatic dispersion, specular rim highlights, and draggable liquid droplet lens.
 */
@Composable
fun LiquidGlassBottomBar(
    items: List<LiquidGlassTabItem>,
    pagerState: PagerState,
    backdropLayer: GraphicsLayer,
    showActionButton: Boolean,
    isActionActive: Boolean,
    actionIcon: ImageVector,
    actionContentDescription: String,
    onSelectTab: (Int) -> Unit,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val view = LocalView.current
    val accent = CouiTheme.colorScheme.accent

    val barHeight = 62.dp
    val capsuleShape = RoundedCornerShape(31.dp)

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(pagerState.currentPage.toFloat()) }
    var lastHapticIndex by remember { mutableIntStateOf(pagerState.currentPage) }

    val pagerFraction = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
        .coerceIn(0f, (items.size - 1).coerceAtLeast(0).toFloat())
    val targetFraction = if (isDragging) dragFraction else pagerFraction

    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(
            dampingRatio = if (isDragging) 0.92f else 0.72f,
            stiffness = if (isDragging) Spring.StiffnessHigh else Spring.StiffnessMediumLow
        ),
        label = "dropletFraction"
    )
    val dropletScaleX by animateFloatAsState(
        targetValue = if (isDragging) 1.09f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "dropletScaleX"
    )
    val dropletScaleY by animateFloatAsState(
        targetValue = if (isDragging) 1.06f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "dropletScaleY"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Main Floating Liquid Glass Capsule
        LiquidGlassSurface(
            backdropLayer = backdropLayer,
            shape = capsuleShape,
            cornerRadiusDp = 31f,
            blurDp = 5.5f,
            refractionHeightDp = 22f,
            refractionAmountDp = -18f,
            depthEffect = 0.35f,
            chromaticAberration = 0.55f,
            dark = dark,
            modifier = Modifier
                .weight(1f)
                .height(barHeight)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .pointerInput(items.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isDragging = true
                                val tabW = size.width / items.size.toFloat()
                                val frac = (offset.x / tabW - 0.5f).coerceIn(0f, (items.size - 1).toFloat())
                                dragFraction = frac
                                lastHapticIndex = frac.roundToInt()
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val tabW = size.width / items.size.toFloat()
                                val frac = (change.position.x / tabW - 0.5f).coerceIn(0f, (items.size - 1).toFloat())
                                dragFraction = frac
                                val idx = frac.roundToInt()
                                if (idx != lastHapticIndex) {
                                    lastHapticIndex = idx
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                            },
                            onDragEnd = {
                                val targetIdx = dragFraction.roundToInt().coerceIn(0, items.lastIndex)
                                isDragging = false
                                onSelectTab(targetIdx)
                            },
                            onDragCancel = {
                                isDragging = false
                            }
                        )
                    }
            ) {
                val tabWidthPx = with(density) { (maxWidth / items.size).toPx() }
                val tabWidthDp = maxWidth / items.size
                val dropletOffsetX = (animatedFraction * tabWidthPx).roundToInt()

                // Draggable Liquid Glass Droplet Indicator
                Box(
                    modifier = Modifier
                        .offset { IntOffset(dropletOffsetX, 0) }
                        .width(tabWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = dropletScaleX
                            scaleY = dropletScaleY
                        }
                        .clip(RoundedCornerShape(27.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = if (dark) {
                                    listOf(
                                        Color.White.copy(alpha = if (isDragging) 0.24f else 0.17f),
                                        Color.White.copy(alpha = if (isDragging) 0.11f else 0.08f)
                                    )
                                } else {
                                    listOf(
                                        Color.White.copy(alpha = if (isDragging) 0.85f else 0.72f),
                                        Color.White.copy(alpha = if (isDragging) 0.52f else 0.38f)
                                    )
                                }
                            )
                        )
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (dark) 0.45f else 0.95f),
                                    Color.White.copy(alpha = if (dark) 0.08f else 0.20f),
                                    Color.White.copy(alpha = if (dark) 0.30f else 0.70f)
                                )
                            ),
                            shape = RoundedCornerShape(27.dp)
                        )
                )

                // Tab Labels & Icons
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val activeIdx = if (isDragging) dragFraction.roundToInt() else pagerState.targetPage
                    items.forEachIndexed { idx, item ->
                        val selected = idx == activeIdx
                        val contentColor = when {
                            selected -> accent
                            dark -> Color.White.copy(alpha = 0.72f)
                            else -> Color(0xFF1C1C1E).copy(alpha = 0.72f)
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onSelectTab(idx)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (selected) item.selectedIcon else item.icon,
                                contentDescription = item.title,
                                tint = contentColor,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.title,
                                kind = CouiTextKind.ItemSummary,
                                color = contentColor
                            )
                        }
                    }
                }
            }
        }

        // Floating Circular Liquid Glass Quick Action Button (Start / Stop)
        AnimatedVisibility(
            visible = showActionButton,
            enter = fadeIn() + scaleIn(initialScale = 0.75f),
            exit = fadeOut() + scaleOut(targetScale = 0.75f)
        ) {
            Row {
                Spacer(Modifier.width(10.dp))
                LiquidGlassSurface(
                    backdropLayer = backdropLayer,
                    shape = CircleShape,
                    cornerRadiusDp = 31f,
                    blurDp = 5.5f,
                    refractionHeightDp = 24f,
                    refractionAmountDp = -20f,
                    depthEffect = 0.45f,
                    chromaticAberration = 0.65f,
                    dark = dark,
                    tintOverride = if (isActionActive) accent.copy(alpha = 0.78f) else null,
                    modifier = Modifier.size(barHeight)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onActionClick()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = actionIcon,
                            contentDescription = actionContentDescription,
                            tint = if (isActionActive) Color.White else accent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassSurface(
    backdropLayer: GraphicsLayer,
    shape: androidx.compose.ui.graphics.Shape,
    cornerRadiusDp: Float,
    blurDp: Float,
    refractionHeightDp: Float,
    refractionAmountDp: Float,
    depthEffect: Float,
    chromaticAberration: Float,
    dark: Boolean,
    tintOverride: Color? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    var posInRoot by remember { mutableStateOf(Offset.Zero) }
    var widthPx by remember { mutableFloatStateOf(0f) }
    var heightPx by remember { mutableFloatStateOf(0f) }

    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_GLASS_LENS_AGSL) }.getOrNull()
        } else null
    }

    val surfaceTint = tintOverride ?: if (dark) {
        Color(0xFF1C1C1E).copy(alpha = 0.34f)
    } else {
        Color.White.copy(alpha = 0.26f)
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = 14.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (dark) 0.45f else 0.18f),
                spotColor = Color.Black.copy(alpha = if (dark) 0.50f else 0.20f)
            )
            .clip(shape)
            .onGloballyPositioned { coords ->
                posInRoot = coords.positionInRoot()
                widthPx = coords.size.width.toFloat()
                heightPx = coords.size.height.toFloat()
            }
    ) {
        // Layer 1: Live backdrop with AGSL Liquid Glass Refraction + 7-Band Dispersion + Blur
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    clip = true
                    this.shape = shape
                    if (widthPx > 1f && heightPx > 1f) {
                        val blurPx = with(density) { blurDp.dp.toPx() }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
                            renderEffect = buildLiquidGlassRenderEffect(
                                shader = shader,
                                width = widthPx,
                                height = heightPx,
                                radius = with(density) { cornerRadiusDp.dp.toPx() },
                                blurPx = blurPx,
                                refractionHeightPx = with(density) { refractionHeightDp.dp.toPx() },
                                refractionAmountPx = with(density) { refractionAmountDp.dp.toPx() },
                                depthEffect = depthEffect,
                                chromaticAberration = chromaticAberration
                            )
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            renderEffect = RenderEffect.createBlurEffect(
                                blurPx * 2f, blurPx * 2f, Shader.TileMode.CLAMP
                            ).asComposeRenderEffect()
                        }
                    }
                }
                .drawWithContent {
                    translate(left = -posInRoot.x, top = -posInRoot.y) {
                        drawLayer(backdropLayer)
                    }
                }
        )

        // Layer 2: Glass tint + Fresnel Specular Rim Highlight + Soft Inner Shadow
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cr = with(density) { cornerRadiusDp.dp.toPx() }
            drawRoundRect(
                color = surfaceTint,
                cornerRadius = CornerRadius(cr, cr)
            )
            // Subtle top-down glass sheen
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.14f else 0.36f),
                        Color.Transparent,
                        Color.Black.copy(alpha = if (dark) 0.18f else 0.05f)
                    )
                ),
                cornerRadius = CornerRadius(cr, cr)
            )
            // Specular diagonal Fresnel rim light
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.55f else 0.92f),
                        Color.White.copy(alpha = if (dark) 0.12f else 0.25f),
                        Color.White.copy(alpha = if (dark) 0.38f else 0.75f)
                    )
                ),
                cornerRadius = CornerRadius(cr, cr),
                style = Stroke(width = with(density) { 1.25.dp.toPx() })
            )
        }

        // Layer 3: Interactive foreground content (droplet + icons + labels)
        content()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun buildLiquidGlassRenderEffect(
    shader: RuntimeShader,
    width: Float,
    height: Float,
    radius: Float,
    blurPx: Float,
    refractionHeightPx: Float,
    refractionAmountPx: Float,
    depthEffect: Float,
    chromaticAberration: Float
): androidx.compose.ui.graphics.RenderEffect {
    shader.setFloatUniform("size", width, height)
    shader.setFloatUniform("offset", 0f, 0f)
    shader.setFloatUniform("cornerRadii", radius, radius, radius, radius)
    shader.setFloatUniform("refractionHeight", refractionHeightPx)
    shader.setFloatUniform("refractionAmount", refractionAmountPx)
    shader.setFloatUniform("depthEffect", depthEffect)
    shader.setFloatUniform("chromaticAberration", chromaticAberration)

    val blurEffect = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
    val lensEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
    return RenderEffect.createChainEffect(lensEffect, blurEffect).asComposeRenderEffect()
}
