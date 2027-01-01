package com.bcam.app

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.n2k02.theme.N2K02DashboardTheme
import dev.n2k02.updater.UpdateConfig
import dev.n2k02.updater.UpdateInstallGuard
import dev.n2k02.updater.hasPendingUpdate
import dev.n2k02.updater.UpdaterController
import java.util.Locale

internal object BCamSharedUpdater {
    private var controllerInstance: UpdaterController? by mutableStateOf(null)
    var experimental by mutableStateOf(false)
        private set
    val guard = UpdateInstallGuard { !RecordService.isRunning }
    fun initialize(activity: ComponentActivity) {
        if (controllerInstance != null) return
        experimental = AppUpdater.experimentalEnabled(activity)
        controllerInstance = newController(activity)
    }
    private fun newController(activity: ComponentActivity): UpdaterController {
        val p = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
        return UpdaterController(context = activity.applicationContext,
            config = UpdateConfig(repository = "N2K02/BCam", packageName = activity.packageName,
                installedVersionCode = code, experimentalEnabled = experimental),

            offerPreferences = activity.getSharedPreferences("app_updater", android.content.Context.MODE_PRIVATE))
    }
    val controller: UpdaterController get() = requireNotNull(controllerInstance)
    fun toggle(activity: ComponentActivity, enabled: Boolean) {
        controller.cancel()
        AppUpdater.setExperimentalEnabled(activity, enabled)
        experimental = enabled
        controllerInstance = newController(activity)
        controller.check(manual = true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BCamMaterialScreen(
    activity: ComponentActivity,
    startPage: BCamPage = BCamPage.SETTINGS,
    newRequests: Int = 0,
    checkNow: Boolean = false,
) {
    val updateStatus by BCamSharedUpdater.controller.status.collectAsState()
    var page by rememberSaveable { mutableStateOf(startPage) }
    // A shortcut or the notification can ask an open screen for another page.
    LaunchedEffect(newRequests) { if (newRequests > 0) page = startPage }
    var settings by remember { mutableStateOf(VideoSettings.load(activity)) }
    var overlayPermissionGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.M || AndroidSettings.canDrawOverlays(activity))
    }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayPermissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    AndroidSettings.canDrawOverlays(activity)
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                activity.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + activity.packageName)))
            }
        }
    }
    val prefs = activity.getSharedPreferences(VideoSettings.PREFS, android.content.Context.MODE_PRIVATE)
    var facing by remember { mutableIntStateOf(prefs.getInt(RecordService.KEY_FACING, CameraCharacteristics.LENS_FACING_BACK)) }
    var resetDialog by remember { mutableStateOf(false) }
    val cameraManager = remember { activity.getSystemService(CameraManager::class.java) }
    val caps = remember {
        runCatching {
            var maxHeight = 720
            var has60 = false
            val faces = mutableSetOf<Int>()
            for (id in cameraManager.cameraIdList) {
                val c = cameraManager.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.LENS_FACING)?.let { faces.add(it) }
                c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(MediaRecorder::class.java)?.forEach { maxHeight = maxOf(maxHeight, minOf(it.width, it.height)) }
                if (c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.any { it.upper >= 60 } == true) has60 = true
            }
            Triple(maxHeight, has60, faces.size > 1)
        }.getOrDefault(Triple(1080, false, false))
    }
    // Settings stops recording on entry; each choice is saved at once and used next time it starts.
    fun save() {
        settings.save(activity)
        prefs.edit().putInt(RecordService.KEY_FACING, facing).apply()
    }
    fun change(updated: VideoSettings) {
        settings = updated
        save()
    }
    fun openSettings() {
        stopActionWhenOpeningSettings(RecordService.isRunning)?.let { action ->
            activity.startService(Intent(activity, RecordService::class.java).setAction(action))
        }
        page = BCamPage.SETTINGS
    }
    // The Quit action stops the recorder through its existing save/finalize path.
    fun quitBCam() {
        save()
        BCamSharedUpdater.controller.cancel()
        if (RecordService.isRunning) {
            activity.startService(android.content.Intent(activity, RecordService::class.java)
                .setAction(RecordService.ACTION_STOP))
        }
        // Settings has its own task affinity; Updates may be in the ordinary
        // app task. Closing only this Activity can expose another BCam page.
        activity.getSystemService(android.app.ActivityManager::class.java)
            ?.appTasks?.forEach { task ->
                runCatching { task.finishAndRemoveTask() }
            }
        activity.finishAndRemoveTask()
    }
    BackHandler(enabled = page != BCamPage.SETTINGS && page != BCamPage.HOME) {
        page = page.backDestination()
    }
    // Initialize private diagnostics for both SettingsActivity and UpdatesActivity entry paths.
    LaunchedEffect(activity) { AppLog.init(activity.applicationContext) }
    // Match MRadio: the shared N2K02Theme owns system day/night and Material You colors.
    dev.n2k02.theme.N2K02Theme {
      N2K02DashboardTheme(coolDarkPalette = true) {
        // The opaque Settings/Updates host uses a legacy DeviceDefault window.
        // Match system icon appearance to the actual Compose background, without
        // changing inset handling or the translucent camera launcher.
        val lightStatusIconsBackground = MaterialTheme.colorScheme.background.luminance() > 0.5f
        LaunchedEffect(activity, lightStatusIconsBackground) {
            WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                .isAppearanceLightStatusBars = lightStatusIconsBackground
        }
        Scaffold(
            topBar = {
                // One host-owned header at every depth, matching mRadio settings.
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            Icon(
                                when (page) {
                                    BCamPage.HOME -> Icons.Rounded.Home
                                    BCamPage.SETTINGS -> Icons.Rounded.Settings
                                    BCamPage.RECORDING -> Icons.Rounded.Videocam
                                    BCamPage.AUDIO_FILES -> Icons.Rounded.AudioFile
                                    BCamPage.UPDATES -> Icons.Rounded.SystemUpdate
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(page.title, maxLines = 1)
                        }
                    },
                    actions = {
                        dev.n2k02.updater.N2K02AppIcon(Modifier.size(28.dp))
                        Text("BCam", modifier = Modifier.padding(start = 6.dp, end = 16.dp),
                            style = MaterialTheme.typography.titleMedium)
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    NavigationBarItem(
                        selected = page == BCamPage.HOME,
                        onClick = { page = BCamPage.HOME },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                        label = { Text("Home") },
                    )
                    NavigationBarItem(
                        selected = page.isSettingsPage,
                        onClick = { openSettings() },
                        icon = { dev.n2k02.updater.N2K02UpdateBadgedIcon(updateStatus) { Icon(Icons.Rounded.Settings, "Settings") } },
                        label = { Text("Settings") },
                    )
                    NavigationBarItem(
                        selected = false,
                        onClick = { quitBCam() },
                        icon = { Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Quit") },
                        label = { Text("Quit") },
                        alwaysShowLabel = true,
                    )
                }
            }
        ) { insets ->
            if (page == BCamPage.UPDATES) {
                // Standalone updater owns scrolling and receives the Scaffold
                // bottom-bar inset. Avoid a scrollable Column inside another.
                dev.n2k02.updater.N2K02UpdatePage(
                    controller = BCamSharedUpdater.controller,
                    installGuard = BCamSharedUpdater.guard,
                    modifier = Modifier.fillMaxSize().padding(insets),
                    experimentalEnabled = BCamSharedUpdater.experimental,
                    onExperimentalEnabledChange = { BCamSharedUpdater.toggle(activity, it) },
                )
            } else if (page == BCamPage.HOME) {
                BCamHome(activity, settings, facing == CameraCharacteristics.LENS_FACING_FRONT,
                    Modifier.fillMaxSize().padding(insets))
            } else {
            Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (page == BCamPage.SETTINGS) {
                    Text("Configure your camera", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 12.dp))
                    listOf(
                        Triple(BCamPage.RECORDING, "Camera, resolution, frame rate and quality", Icons.Rounded.Videocam),
                        Triple(BCamPage.AUDIO_FILES, "Sound, file length and auto-stop", Icons.Rounded.AudioFile),
                    ).forEach { (destination, subtitle, icon) ->
                        ListItem(headlineContent = { Text(destination.title) },
                            supportingContent = { Text(subtitle) },
                            leadingContent = { Icon(icon, null) },
                            modifier = Modifier.clickable { page = destination })
                    }
                    ListItem(
                        headlineContent = { Text("Floating recording controls") },
                        supportingContent = { Text(if (settings.overlayEnabled && !overlayPermissionGranted)
                            "Enabled, but Android display-over-other-apps access is required"
                            else "Enabled by default. Drag to move; Close hides controls without stopping video.") },
                        leadingContent = { Icon(Icons.Rounded.Layers, null) },
                        trailingContent = { Switch(checked = settings.overlayEnabled, onCheckedChange = { enabled ->
                            change(settings.copy(overlayEnabled = enabled))
                            if (enabled && !overlayPermissionGranted) requestOverlayPermission()
                        }) },
                    )
                    if (settings.overlayEnabled && !overlayPermissionGranted) {
                        TextButton(onClick = { requestOverlayPermission() },
                            modifier = Modifier.padding(start = 64.dp)) { Text("Grant overlay access") }
                    }
                    Text("Opening Settings stops recording and saves the current video.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    HorizontalDivider()
                    
                    ListItem(headlineContent = { Text("About & updates") },
                        supportingContent = { Text(if (updateStatus.hasPendingUpdate()) "A new update is available" else "Version, experimental channel and update checks") },
                        leadingContent = { Icon(Icons.Rounded.SystemUpdate, null) },
                        trailingContent = { dev.n2k02.updater.N2K02UpdateBadge(updateStatus) },
                        modifier = Modifier.clickable { page = BCamPage.UPDATES })

                } else {
                    if (page == BCamPage.RECORDING) {
                    if (caps.third) ChoiceRow("Camera", if (facing == CameraCharacteristics.LENS_FACING_FRONT) "Front camera" else "Back camera",
                        listOf("Back camera", "Front camera")) {
                        facing = if (it == "Front camera") CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
                        save()
                    }
                    ChoiceRow("Resolution", VideoSettings.resolutionLabel(settings.resolution),
                        VideoSettings.RESOLUTIONS.filter { it <= caps.first || it == settings.resolution }.map(VideoSettings::resolutionLabel)) { chosen ->
                        change(settings.copy(resolution = VideoSettings.RESOLUTIONS.first { VideoSettings.resolutionLabel(it) == chosen }))
                    }
                    ChoiceRow("Frame rate", "${settings.fps} fps",
                        VideoSettings.FPS_OPTIONS.filter { it != 60 || caps.second || settings.fps == 60 }.map { "$it fps" }) {
                        change(settings.copy(fps = it.substringBefore(" ").toInt()))
                    }
                    ChoiceRow("Quality", listOf("Low", "Standard", "High")[settings.quality], listOf("Low", "Standard", "High")) {
                        change(settings.copy(quality = listOf("Low", "Standard", "High").indexOf(it)))
                    }
                    ChoiceRow("Codec", if (settings.preferHevc) "H.265 (HEVC)" else "H.264 (AVC)", listOf("H.265 (HEVC)", "H.264 (AVC)")) {
                        change(settings.copy(preferHevc = it.startsWith("H.265")))
                    }
                    }
                    if (page == BCamPage.RECORDING) {
                    SwitchRow("Automatic quality", "Records lighter video when the phone is hot, the battery is low or space is short, instead of stopping.",
                        settings.automaticQuality) { change(settings.copy(automaticQuality = it)) }
                    SwitchRow("Recognise videos", "Notes what is in each video, like a person or a dog, so you can find it. Done on this phone; nothing is sent.",
                        settings.recognizeVideos) { change(settings.copy(recognizeVideos = it)) }
                    }
                    if (page == BCamPage.AUDIO_FILES) {
                    ChoiceRow("Sound", if (settings.audio) "On" else "Off", listOf("On", "Off")) {
                        change(settings.copy(audio = it == "On"))
                    }
                    ChoiceRow("New file every", "${settings.segmentMinutes} min", VideoSettings.SEGMENTS.map { "$it min" }) {
                        change(settings.copy(segmentMinutes = it.substringBefore(" ").toInt()))
                    }
                    ChoiceRow("Auto-stop after", if (settings.autoStopMinutes == 0) "Unlimited" else "${settings.autoStopMinutes} min",
                        (VideoSettings.AUTO_STOP_OPTIONS + settings.autoStopMinutes).distinct().map { if (it == 0) "Unlimited" else "$it min" }) {
                        change(settings.copy(autoStopMinutes = if (it == "Unlimited") 0 else it.substringBefore(" ").toInt()))
                    }
                    Text("The limit applies to the whole session, including pauses and file changes.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val mb = settings.estimatedPartBytes(settings.preferHevc) / 1_000_000.0
                    Text("Estimated ${String.format(Locale.US, "%.0f", mb)} MB per ${settings.segmentMinutes}-minute file",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Changes are saved as you make them and used from the next recording.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    OutlinedButton(onClick = { resetDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Reset recording settings")
                    }
                }
            }
            }
        }
        if (resetDialog) AlertDialog(onDismissRequest = { resetDialog = false },
            title = { Text("Reset video settings?") },
            text = { Text("Picture, sound and file settings go back to their defaults.") },
            confirmButton = { TextButton(onClick = { change(VideoSettings(overlayEnabled = settings.overlayEnabled)); resetDialog = false }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { resetDialog = false }) { Text("Cancel") } })
      }
    }
    LaunchedEffect(checkNow) { if (checkNow) BCamSharedUpdater.controller.check(manual = true) }
}

@Composable
private fun SwitchRow(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }) {
        ListItem(headlineContent = { Text(label) }, supportingContent = { Text(detail) },
            trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
    }
}

@Composable
private fun ChoiceRow(label: String, selected: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().clickable { expanded = true }) {
        Box {
            ListItem(headlineContent = { Text(label) },
                supportingContent = { Text(selected, fontWeight = FontWeight.Medium) },
                trailingContent = { Icon(Icons.Rounded.ArrowDropDown, null) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(option) }, onClick = { onSelect(option); expanded = false })
                }
            }
        }
    }
}
