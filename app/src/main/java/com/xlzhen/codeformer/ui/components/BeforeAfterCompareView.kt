package com.xlzhen.codeformer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xlzhen.codeformer.R
import com.xlzhen.codeformer.batch.PhotoTaskItem
import java.io.File
import kotlin.math.roundToInt

@Composable
fun BeforeAfterCompareView(
    item: PhotoTaskItem,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var splitFraction by remember(item.id) { mutableFloatStateOf(0.5f) }
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }

    val beforeModel: Any? = item.sourceUri ?: item.assetPath?.let { "file:///android_asset/$it" }
    val afterModel: Any? = item.outputFilePath?.let { File(it) }

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clipToBounds()
            .pointerInput(item.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 4f)
                    scale = newScale
                    offset = if (newScale > 1f) {
                        Offset(offset.x + pan.x, offset.y + pan.y)
                    } else {
                        Offset.Zero
                    }
                }
            }
    ) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }

        val imageModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }

        // Base: Before image
        AsyncImage(
            model = ImageRequest.Builder(context).data(beforeModel).crossfade(true).build(),
            contentDescription = "原图",
            contentScale = ContentScale.Fit,
            modifier = imageModifier
        )

        // Overlay: After image clipped to [splitFraction..1.0]
        if (afterModel != null) {
            val rightClipShape = remember(splitFraction) {
                object : Shape {
                    override fun createOutline(
                        size: androidx.compose.ui.geometry.Size,
                        layoutDirection: LayoutDirection,
                        density: Density
                    ): androidx.compose.ui.graphics.Outline {
                        val left = (size.width * splitFraction).coerceIn(0f, size.width)
                        return androidx.compose.ui.graphics.Outline.Rectangle(
                            androidx.compose.ui.geometry.Rect(left, 0f, size.width, size.height)
                        )
                    }
                }
            }

            AsyncImage(
                model = ImageRequest.Builder(context).data(afterModel).crossfade(true).build(),
                contentDescription = "修复后",
                contentScale = ContentScale.Fit,
                modifier = imageModifier.clip(rightClipShape)
            )

            // Split divider & handle
            val dividerX = (widthPx * splitFraction).roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(dividerX - 18.dp.roundToPx(), 0) }
                    .width(36.dp)
                    .fillMaxHeight()
                    .pointerInput(widthPx) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            if (widthPx > 0f) {
                                splitFraction = (splitFraction + dragAmount / widthPx).coerceIn(0.05f, 0.95f)
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.White.copy(alpha = 0.9f))
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CompareArrows,
                            contentDescription = stringResource(R.string.cd_drag_compare),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Corner Labels
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.label_before),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.label_after),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
