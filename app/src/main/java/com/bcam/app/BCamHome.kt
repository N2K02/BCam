package com.bcam.app

import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import dev.n2k02.theme.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Home: what the recorder is doing, its controls, and the latest videos. */
@Composable
internal fun BCamHome(activity: ComponentActivity, settings: VideoSettings, frontCamera: Boolean, modifier: Modifier) {
    val status by RecordingStatus.state.collectAsState()
    val scope = rememberCoroutineScope()
    var resumed by remember { mutableIntStateOf(0) }
    var videos by remember { mutableStateOf<List<RecordedVideo>?>(null) }
    var remainingMs by remember { mutableStateOf<Long?>(null) }
    var toDelete by remember { mutableStateOf<RecordedVideo?>(null) }
    val tagRevision by VideoTagStore.revision.collectAsState()
    var tags by remember { mutableStateOf<Map<String, VideoTags>>(emptyMap()) }
    var filter by remember { mutableStateOf<String?>(null) }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumed++ }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    suspend fun reload() {
        videos = withContext(Dispatchers.IO) { runCatching { RecordingLibrary.recent(activity) }.getOrDefault(emptyList()) }
        remainingMs = withContext(Dispatchers.IO) {
            runCatching { RecordingSafetyPolicy.remainingMs(RecordService.freeBytes(activity), settings.expectedBitsPerSecond()) }.getOrNull()
        }
    }
    // A finished file appears when a part ends or the recorder stops.
    LaunchedEffect(resumed, status.phase, status.part) { reload() }
    LaunchedEffect(videos, tagRevision, settings.recognizeVideos) {
        tags = if (!settings.recognizeVideos) emptyMap() else withContext(Dispatchers.IO) {
            // Videos from before this existed, or that a restart left out.
            if (!status.active) runCatching { VideoTagService.schedule(activity) }
            VideoTagStore.all(activity)
        }
    }

    fun command(action: String) {
        activity.startService(Intent(activity, RecordService::class.java).setAction(action))
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "recorder") {
            RecorderCard(
                status = status,
                setup = HomeText.setup(settings, frontCamera),
                space = remainingMs?.let(HomeText::space),
                onStart = { activity.startActivity(Intent(activity, MainActivity::class.java)) },
                onPause = { command(RecordService.ACTION_PAUSE) },
                onResume = { command(RecordService.ACTION_RESUME) },
                onStop = { command(RecordService.ACTION_STOP) },
            )
        }
        val list = videos
        val filters = VideoTags.filters(list.orEmpty().mapNotNull { tags[it.name] })
        val chosen = filter?.takeIf { it in filters }
        item(key = "heading") {
            Text("Latest videos", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp))
        }
        if (list != null && list.isEmpty()) item(key = "empty") {
            Text("Videos you record show up here and in your gallery.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (filters.isNotEmpty()) item(key = "filters") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { name ->
                    FilterChip(selected = chosen == name, onClick = { filter = if (chosen == name) null else name },
                        label = { Text(name.replaceFirstChar(Char::uppercaseChar)) })
                }
            }
        }
        items(list.orEmpty().filter { chosen == null || tags[it.name]?.matches(chosen) == true }, key = { it.uri.toString() }) { video ->
            VideoRow(video, tags[video.name]?.label,
                onOpen = {
                    runCatching { activity.startActivity(RecordingLibrary.viewIntent(video)) }.onFailure {
                        Toast.makeText(activity, "No app can play this video", Toast.LENGTH_LONG).show()
                    }
                },
                onShare = { runCatching { activity.startActivity(RecordingLibrary.shareIntent(video)) } },
                onDelete = { toDelete = video },
            )
        }
    }
    toDelete?.let { video ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this video?") },
            text = { Text("${video.name} will be removed from your phone.") },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) { RecordingLibrary.delete(activity, video) }
                        if (!deleted) Toast.makeText(activity, "The video could not be deleted", Toast.LENGTH_LONG).show()
                        reload()
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RecorderCard(
    status: RecordingStatus.Snapshot,
    setup: String,
    space: String?,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    var elapsed by remember(status) { mutableLongStateOf(status.elapsedMs(System.currentTimeMillis())) }
    LaunchedEffect(status) {
        while (isActive && status.phase == RecordingStatus.Phase.RECORDING) {
            elapsed = status.elapsedMs(System.currentTimeMillis())
            delay(1000L - elapsed % 1000L)
        }
    }
    val live = status.phase == RecordingStatus.Phase.RECORDING
    N2K02DashboardPanel(Modifier.fillMaxWidth()) {
            val tone = when (status.phase) {
                RecordingStatus.Phase.RECORDING -> N2K02DashboardTone.ERROR
                RecordingStatus.Phase.PAUSED -> N2K02DashboardTone.WARN
                RecordingStatus.Phase.IDLE -> N2K02DashboardTone.NEUTRAL
                else -> N2K02DashboardTone.INFO
            }
            N2K02DashboardSectionHeader(
                title = "Recorder", icon = Icons.Rounded.Videocam, tone = tone,
                status = HomeText.title(status.phase), statusTone = tone,
                subtitle = when {
                    status.detail.isNotBlank() -> status.detail
                    status.active && status.part > 1 -> "File ${status.part} of this session"
                    else -> setup
                }
            )
            val showElapsed = live || (status.phase == RecordingStatus.Phase.PAUSED && status.frozenMs > 0L)
            val metrics = buildList {
                if (showElapsed) add(N2K02DashboardMetricItem("Elapsed", HomeText.clock(elapsed), Icons.Rounded.Schedule, tone))
                space?.let { add(N2K02DashboardMetricItem("Recording capacity", it, Icons.Rounded.Storage)) }
            }
            if (metrics.isNotEmpty()) N2K02DashboardMetricGrid(metrics)
            if (!status.active) {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.FiberManualRecord, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("Start recording")
                }
            } else {
                val saving = status.phase == RecordingStatus.Phase.SAVING
                val paused = status.phase == RecordingStatus.Phase.PAUSED
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stacked = maxWidth < 320.dp || LocalDensity.current.fontScale >= 1.3f
                    val pauseControl: @Composable (Modifier) -> Unit = { modifier ->
                        FilledTonalButton(onClick = if (paused) onResume else onPause, enabled = !saving,
                            modifier = modifier.heightIn(min = 48.dp)) {
                            Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(if (paused) "Resume" else "Pause")
                        }
                    }
                    val stopControl: @Composable (Modifier) -> Unit = { modifier ->
                        Button(onClick = onStop, enabled = !saving, modifier = modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Rounded.Stop, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Stop and save")
                        }
                    }
                    if (stacked) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        pauseControl(Modifier.fillMaxWidth()); stopControl(Modifier.fillMaxWidth())
                    } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pauseControl(Modifier.weight(1f)); stopControl(Modifier.weight(1f))
                    }
                }
                Text("Opening Settings stops and saves the recording.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
    }
}

@Composable
private fun VideoRow(video: RecordedVideo, contents: String?, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val thumbnail by produceState<ImageBitmap?>(null, video.uri) {
        value = withContext(Dispatchers.IO) { RecordingLibrary.thumbnail(context, video)?.asImageBitmap() }
    }
    val details = listOfNotNull(
        video.durationMs.takeIf { it > 0L }?.let(HomeText::clock),
        Formatter.formatShortFileSize(context, video.sizeBytes),
    ).joinToString(" · ")
    Surface(shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
    ListItem(
        headlineContent = {
            Text(DateUtils.formatDateTime(context, video.takenAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = { Text(listOfNotNull(contents, details).joinToString("\n")) },
        leadingContent = {
            Box(Modifier.size(width = 80.dp, height = 48.dp).clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                val image = thumbnail
                if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize())
                else Icon(Icons.Rounded.Videocam, contentDescription = null)
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Video options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Share") }, onClick = { menu = false; onShare() },
                        leadingIcon = { Icon(Icons.Rounded.Share, null) })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                }
            }
        },
        modifier = Modifier.clickable(onClickLabel = "Play video", onClick = onOpen),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    )
    }
}
