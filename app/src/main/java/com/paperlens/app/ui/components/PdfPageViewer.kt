package com.paperlens.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.paperlens.app.data.model.HighlightSpan
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun PdfPageViewer(
    pageCount: Int,
    currentPageIndex: Int,
    renderPage: suspend (pageIndex: Int, targetWidthPx: Int) -> Bitmap?,
    highlightsForPage: (Int) -> List<HighlightSpan>,
    activeHighlightId: String?,
    highlightOpacity: Float,
    onPageChanged: (Int) -> Unit,
    onHighlightTapped: (HighlightSpan) -> Unit,
    modifier: Modifier = Modifier
) {
    if (pageCount <= 0) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "No pages found in this PDF.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val pagerState = rememberPagerState(
        initialPage = currentPageIndex.coerceIn(0, pageCount - 1),
        pageCount = { pageCount }
    )
    val scope = rememberCoroutineScope()

    // Sync external page jumps (e.g., tapping a citation in Brief or Ask AI)
    LaunchedEffect(currentPageIndex) {
        val target = currentPageIndex.coerceIn(0, pageCount - 1)
        if (pagerState.currentPage != target) {
            pagerState.animateScrollToPage(target)
        }
    }

    // Notify ViewModel when user swipes pages manually
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page ->
                onPageChanged(page)
            }
    }

    var pageScale by remember { mutableFloatStateOf(1f) }

    // Reset zoom when changing pages
    LaunchedEffect(pagerState.currentPage) {
        pageScale = 1f
    }

    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = pageScale <= 1.05f,
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val pageHighlights = highlightsForPage(pageIndex)
                PdfSinglePageSurface(
                    pageIndex = pageIndex,
                    renderPage = renderPage,
                    highlights = pageHighlights,
                    activeHighlightId = activeHighlightId,
                    highlightOpacity = highlightOpacity,
                    externalScale = if (pageIndex == pagerState.currentPage) pageScale else 1f,
                    onScaleChange = { newScale ->
                        if (pageIndex == pagerState.currentPage) {
                            pageScale = newScale
                        }
                    },
                    onHighlightTapped = onHighlightTapped
                )
            }
        }

        // Bottom page navigation bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        enabled = pagerState.currentPage > 0,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.ChevronLeft, contentDescription = "Previous page")
                    }
                    Text(
                        text = "Page ${pagerState.currentPage + 1} / $pageCount",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        enabled = pagerState.currentPage < pageCount - 1,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(pageCount - 1))
                            }
                        }
                    ) {
                        Icon(Icons.Outlined.ChevronRight, contentDescription = "Next page")
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        enabled = pageScale > 1.05f,
                        onClick = { pageScale = (pageScale - 0.5f).coerceIn(1f, 3.5f) }
                    ) {
                        Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom out")
                    }
                    Text(
                        text = "${(pageScale * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        enabled = pageScale < 3.45f,
                        onClick = { pageScale = (pageScale + 0.5f).coerceIn(1f, 3.5f) }
                    ) {
                        Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom in")
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfSinglePageSurface(
    pageIndex: Int,
    renderPage: suspend (pageIndex: Int, targetWidthPx: Int) -> Bitmap?,
    highlights: List<HighlightSpan>,
    activeHighlightId: String?,
    highlightOpacity: Float,
    externalScale: Float,
    onScaleChange: (Float) -> Unit,
    onHighlightTapped: (HighlightSpan) -> Unit
) {
    val density = LocalDensity.current
    var bitmap by remember(pageIndex) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(pageIndex) { mutableStateOf(true) }
    var offset by remember(pageIndex) { mutableStateOf(Offset.Zero) }

    val pulseTransition = rememberInfiniteTransition(label = "highlightPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    LaunchedEffect(externalScale) {
        if (externalScale <= 1.02f) {
            offset = Offset.Zero
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        val targetWidthPx = with(density) {
            (maxWidth.toPx() * 2.0f).toInt().coerceIn(960, 2160)
        }

        LaunchedEffect(pageIndex, targetWidthPx) {
            isLoading = true
            bitmap = renderPage(pageIndex, targetWidthPx)
            isLoading = false
        }

        when {
            isLoading -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "Rendering page ${pageIndex + 1}…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            bitmap != null -> {
                val bmp = bitmap!!
                val ratio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()

                Box(
                    modifier = Modifier
                        .aspectRatio(ratio)
                        .fillMaxWidth()
                        .shadow(4.dp, RoundedCornerShape(6.dp))
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White)
                        .graphicsLayer {
                            scaleX = externalScale
                            scaleY = externalScale
                            translationX = offset.x
                            translationY = offset.y
                        }
                        .pointerInput(pageIndex, externalScale) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var currentScale = externalScale
                                var currentOffset = offset
                                do {
                                    val event = awaitPointerEvent()
                                    val pointerCount = event.changes.count { it.pressed }
                                    val isPinching = pointerCount >= 2
                                    val isZoomed = currentScale > 1.02f
                                    if (isPinching || isZoomed) {
                                        val zoomChange = if (isPinching) event.calculateZoom() else 1f
                                        val panChange = event.calculatePan()
                                        val nextScale = (currentScale * zoomChange).coerceIn(1f, 3.5f)
                                        if (nextScale != currentScale) {
                                            currentScale = nextScale
                                            onScaleChange(nextScale)
                                        }
                                        if (currentScale > 1.02f) {
                                            val maxX = size.width * (currentScale - 1f) / 2f
                                            val maxY = size.height * (currentScale - 1f) / 2f
                                            currentOffset = Offset(
                                                x = (currentOffset.x + panChange.x).coerceIn(-maxX, maxX),
                                                y = (currentOffset.y + panChange.y).coerceIn(-maxY, maxY)
                                            )
                                            offset = currentOffset
                                        } else {
                                            currentOffset = Offset.Zero
                                            offset = Offset.Zero
                                        }
                                        if (isPinching || panChange != Offset.Zero) {
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .pointerInput(pageIndex, highlights) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (externalScale > 1.15f) {
                                        onScaleChange(1f)
                                        offset = Offset.Zero
                                    } else {
                                        onScaleChange(2.2f)
                                    }
                                },
                                onTap = { tapOffset ->
                                    if (highlights.isEmpty() || size.width <= 0 || size.height <= 0) return@detectTapGestures
                                    val nx = tapOffset.x / size.width.toFloat()
                                    val ny = tapOffset.y / size.height.toFloat()
                                    val hit = highlights.lastOrNull { span ->
                                        span.rects.any { r ->
                                            nx in (r.left - 0.01f)..(r.right + 0.01f) &&
                                                ny in (r.top - 0.01f)..(r.bottom + 0.01f)
                                        }
                                    }
                                    if (hit != null) {
                                        onHighlightTapped(hit)
                                    }
                                }
                            )
                        }
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "PDF page ${pageIndex + 1}",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )

                    if (highlights.isNotEmpty()) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height

                            highlights.forEach { span ->
                                val isActive = span.id == activeHighlightId
                                val fillAlpha = if (isActive) {
                                    (highlightOpacity + 0.18f).coerceAtMost(0.62f)
                                } else {
                                    highlightOpacity
                                }
                                val fillColor = span.category.accentColor().copy(alpha = fillAlpha)
                                val borderColor = span.category.borderColor()
                                    .copy(alpha = if (isActive) pulseAlpha else 0.35f)
                                val strokeWidthPx = if (isActive) 3.5f else 1.2f

                                span.rects.forEach { rect ->
                                    val topLeft = Offset(rect.left * w, rect.top * h)
                                    val rectSize = Size(
                                        width = (rect.width * w).coerceAtLeast(6f),
                                        height = (rect.height * h).coerceAtLeast(8f)
                                    )
                                    val corner = CornerRadius(4f, 4f)
                                    drawRoundRect(
                                        color = fillColor,
                                        topLeft = topLeft,
                                        size = rectSize,
                                        cornerRadius = corner
                                    )
                                    if (isActive) {
                                        drawRoundRect(
                                            color = borderColor,
                                            topLeft = topLeft,
                                            size = rectSize,
                                            cornerRadius = corner,
                                            style = Stroke(width = strokeWidthPx)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                Text(
                    text = "Could not render page ${pageIndex + 1}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
