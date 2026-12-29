package com.xlzhen.codeformer.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xlzhen.codeformer.R
import com.xlzhen.codeformer.batch.BatchSummary
import com.xlzhen.codeformer.batch.PhotoTaskItem
import com.xlzhen.codeformer.batch.TaskStatus
import com.xlzhen.codeformer.ui.components.BeforeAfterCompareView
import java.io.File

@Composable
fun RestoreWorkbenchScreen(
    items: List<PhotoTaskItem>,
    selectedItem: PhotoTaskItem?,
    summary: BatchSummary,
    onPickPhotos: () -> Unit,
    onLoadSamples: () -> Unit,
    onSelectItem: (String) -> Unit,
    onStartBatch: () -> Unit,
    onPauseBatch: () -> Unit,
    onResumeBatch: () -> Unit,
    onCancelBatch: () -> Unit,
    onRetryItem: (String) -> Unit,
    onExportItem: (PhotoTaskItem) -> Unit,
    onExportAll: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Main Preview / Compare Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (selectedItem != null) {
                BeforeAfterCompareView(
                    item = selectedItem,
                    modifier = Modifier.fillMaxSize()
                )
                // Compact metadata bar outside face area (bottom-end)
                if (selectedItem.status == TaskStatus.SUCCESS) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${selectedItem.inferenceTimeMs}ms · ${selectedItem.usedBackend?.shortLabel ?: ""}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                            FilledTonalIconButton(
                                onClick = { onExportItem(selectedItem) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SaveAlt,
                                    contentDescription = stringResource(R.string.cd_save_to_gallery),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                EmptyWorkbenchCard(
                    onPickPhotos = onPickPhotos,
                    onLoadSamples = onLoadSamples,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 2. Batch Progress Strip
        if (items.isNotEmpty()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                summary.isRunning && summary.isPaused ->
                                    stringResource(R.string.status_paused, summary.completed, summary.total)
                                summary.isRunning ->
                                    stringResource(R.string.status_running, summary.completed, summary.total)
                                summary.completed == summary.total && summary.total > 0 ->
                                    stringResource(R.string.status_done, summary.completed)
                                else ->
                                    stringResource(R.string.status_queued, summary.queued, summary.total)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (summary.avgTimeMs > 0) {
                                Text(
                                    text = stringResource(R.string.avg_ms, summary.avgTimeMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (summary.etaSeconds > 0) {
                                    Text(
                                        text = stringResource(R.string.eta_sec, summary.etaSeconds),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(
                                onClick = onClearAll,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = stringResource(R.string.cd_clear_queue),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    LinearProgressIndicator(
                        progress = { summary.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )

                    // Horizontal thumbnail queue
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        items(items, key = { it.id }) { item ->
                            QueueThumbnailItem(
                                item = item,
                                isSelected = item.id == selectedItem?.id,
                                onClick = { onSelectItem(item.id) },
                                onRetry = { onRetryItem(item.id) }
                            )
                        }
                    }
                }
            }
        }

        // 3. Bottom Action Bar (shown only when queue has items; empty state has its own clean actions)
        if (items.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = onPickPhotos,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        Icons.Rounded.AddPhotoAlternate,
                        contentDescription = stringResource(R.string.btn_add_photos),
                        modifier = Modifier.size(20.dp)
                    )
                }

                when {
                    summary.isRunning && !summary.isPaused -> {
                        Button(
                            onClick = onPauseBatch,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_pause), maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = onCancelBatch) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_cancel), modifier = Modifier.size(18.dp))
                        }
                    }
                    summary.isRunning && summary.isPaused -> {
                        Button(
                            onClick = onResumeBatch,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_resume), maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = onCancelBatch) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_cancel), modifier = Modifier.size(18.dp))
                        }
                    }
                    summary.queued > 0 -> {
                        Button(
                            onClick = onStartBatch,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_batch_restore, summary.queued), maxLines = 1, softWrap = false)
                        }
                    }
                    summary.completed > 0 -> {
                        Button(
                            onClick = onExportAll,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_export_all, summary.completed), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyWorkbenchCard(
    onPickPhotos: () -> Unit,
    onLoadSamples: () -> Unit,
    modifier: Modifier = Modifier
) {
    ElevatedCard(
        modifier = modifier.padding(bottom = 12.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(72.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.FaceRetouchingNatural,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.empty_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = onPickPhotos,
                modifier = Modifier.fillMaxWidth(0.8f)
            ) {
                Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.btn_pick_photos), maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onLoadSamples,
                modifier = Modifier.fillMaxWidth(0.8f)
            ) {
                Icon(Icons.Rounded.FaceRetouchingNatural, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.btn_load_samples), maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun QueueThumbnailItem(
    item: PhotoTaskItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRetry: () -> Unit
) {
    val context = LocalContext.current
    val thumbData: Any? = item.outputFilePath?.let { File(it) }
        ?: item.sourceUri
        ?: item.assetPath?.let { "file:///android_asset/$it" }

    Surface(
        shape = RoundedCornerShape(14.dp),
        border = if (isSelected) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(thumbData).size(160).crossfade(true).build(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                when (item.status) {
                    TaskStatus.QUEUED -> Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = "排队中",
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                    TaskStatus.PROCESSING -> CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp)
                    )
                    TaskStatus.SUCCESS -> Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "完成",
                        tint = Color(0xFF4CAF50),
                        modifier = Modifier.size(14.dp)
                    )
                    TaskStatus.FAILED -> Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "点击重试",
                        tint = Color(0xFFFF5252),
                        modifier = Modifier
                            .size(14.dp)
                            .clickable(onClick = onRetry)
                    )
                    TaskStatus.CANCELLED -> Icon(
                        imageVector = Icons.Rounded.Error,
                        contentDescription = "已取消",
                        tint = Color.Gray,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}
