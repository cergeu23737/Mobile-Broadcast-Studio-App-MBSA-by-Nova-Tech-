package tech.novatech.mbsa

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class RtmpProfile(val name: String, val url: String, val key: String)
private data class ScenePreset(val name: String, val payload: String)

private fun normalizeRtmpScheme(value: String): String {
    val trimmed = value.trim()
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd <= 0) return trimmed
    val scheme = trimmed.substring(0, schemeEnd).lowercase()
    return "$scheme${trimmed.substring(schemeEnd)}"
}

private fun buildPublishUrl(serverUrl: String, streamKey: String): String {
    val base = normalizeRtmpScheme(serverUrl)
    val key = streamKey.trim().trimStart('/')
    if (key.isEmpty()) return base

    // Keep query parameters after the publish path; some providers use them for authorization.
    val queryIndex = base.indexOf('?')
    val path = if (queryIndex >= 0) base.substring(0, queryIndex) else base
    val query = if (queryIndex >= 0) base.substring(queryIndex) else ""
    val normalizedPath = path.trimEnd('/')

    // Accept both a server URL plus a separate key and a complete publish URL.
    if (normalizedPath == key || normalizedPath.endsWith("/$key")) return normalizedPath + query
    return "$normalizedPath/$key$query"
}

private fun isValidPublishUrl(serverUrl: String, streamKey: String): Boolean = runCatching {
    val endpoint = java.net.URI(buildPublishUrl(serverUrl, streamKey))
    endpoint.scheme?.lowercase() in setOf("rtmp", "rtmps", "rtmpt", "rtmpts") &&
        !endpoint.host.isNullOrBlank() &&
        endpoint.rawPath != null &&
        endpoint.port <= 65535
}.getOrDefault(false)

data class LayerTransform(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f)
data class CaptionLayer(val text: String = "", val x: Float = 0.05f, val y: Float = 0.84f)

private enum class StudioMode(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val needsScreen: Boolean,
    val needsCamera: Boolean,
    val needsMedia: Boolean
) {
    GAME("Game Mode", "Захват экрана и игровая композиция", Icons.Default.SportsEsports, true, false, false),
    CAMERA("Camera Mode", "Камера и специальные настройки съёмки", Icons.Default.Videocam, false, true, false),
    TV("TV Mode", "Видео, изображения, текст и медиасцены", Icons.Default.Tv, false, false, true),
    GAME_CAMERA("Gamer With Camera", "Захват экрана вместе с камерой", Icons.Default.VideogameAsset, true, true, false),
    TV_CAMERA("TV With Camera", "Телевизионная композиция с камерой", Icons.Default.LiveTv, false, true, true)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MBSAApp() }
    }
}

@Composable
private fun MBSAApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mbsa_rtmp_profiles", Context.MODE_PRIVATE) }
    var selectedMode by remember { mutableStateOf<StudioMode?>(null) }
    var modeConfirmed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Студия готова") }
    var selectedMedia by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeMediaIndex by remember { mutableIntStateOf(0) }
    val mediaVolumes = remember { mutableStateMapOf<String, Float>() }
    val layerTransforms = remember { mutableStateMapOf<String, LayerTransform>() }
    val captionLayers = remember { mutableStateListOf(CaptionLayer()) }
    var activeCaptionIndex by remember { mutableIntStateOf(0) }
    var mediaScale by remember { mutableFloatStateOf(1f) }
    var mediaX by remember { mutableFloatStateOf(0f) }
    var mediaY by remember { mutableFloatStateOf(0f) }
    var captionX by remember { mutableFloatStateOf(0.05f) }
    var captionY by remember { mutableFloatStateOf(0.84f) }
    var cameraX by remember { mutableFloatStateOf(0.68f) }
    var cameraY by remember { mutableFloatStateOf(0.06f) }
    var cameraScale by remember { mutableFloatStateOf(1f) }
    var outputWidth by remember { mutableIntStateOf(prefs.getInt("output_width", 1280)) }
    var outputPortrait by remember { mutableStateOf(prefs.getBoolean("output_portrait", false)) }
    var videoBitrate by remember { mutableFloatStateOf(prefs.getFloat("video_bitrate", 2500f)) }
    var outputFps by remember { mutableFloatStateOf(prefs.getFloat("output_fps", 30f)) }
    var audioBitrate by remember { mutableFloatStateOf(prefs.getFloat("audio_bitrate", 128f)) }
    var masterVolume by remember { mutableFloatStateOf(prefs.getFloat("master_volume", 1f)) }
    var scenePresetName by remember { mutableStateOf("") }
    var scenePresets by remember {
        mutableStateOf(runCatching {
            val array = JSONArray(prefs.getString("scene_presets", "[]"))
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                ScenePreset(item.getString("name"), item.getString("payload"))
            }
        }.getOrDefault(emptyList()))
    }
    fun persistScenePresets(items: List<ScenePreset>) {
        val array = JSONArray()
        items.forEach { item -> array.put(JSONObject().put("name", item.name).put("payload", item.payload)) }
        prefs.edit().putString("scene_presets", array.toString()).apply()
        scenePresets = items
    }
    LaunchedEffect(outputWidth, outputPortrait, videoBitrate, outputFps, audioBitrate, masterVolume) {
        prefs.edit()
            .putInt("output_width", outputWidth)
            .putBoolean("output_portrait", outputPortrait)
            .putFloat("video_bitrate", videoBitrate)
            .putFloat("output_fps", outputFps)
            .putFloat("audio_bitrate", audioBitrate)
            .putFloat("master_volume", masterVolume)
            .apply()
    }
    var profileName by remember { mutableStateOf("") }
    var rtmpUrl by remember { mutableStateOf("") }
    var streamKey by remember { mutableStateOf("") }
    var rtmpMessage by remember { mutableStateOf("Профили ещё не настроены") }
    var profiles by remember {
        mutableStateOf(runCatching {
            val array = JSONArray(prefs.getString("profiles", "[]"))
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                RtmpProfile(item.getString("name"), item.getString("url"), item.getString("key"))
            }
        }.getOrDefault(emptyList()))
    }
    var selectedProfile by remember { mutableStateOf<String?>(null) }
    fun persistProfiles(items: List<RtmpProfile>) {
        val array = JSONArray()
        items.forEach { p -> array.put(JSONObject().put("name", p.name).put("url", p.url).put("key", p.key)) }
        prefs.edit().putString("profiles", array.toString()).apply()
        profiles = items
    }

    val modePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val mode = selectedMode
        val cameraNeeded = mode?.needsCamera == true
        val micNeeded = mode == StudioMode.CAMERA || mode == StudioMode.GAME_CAMERA
        val cameraOk = !cameraNeeded || grants[android.Manifest.permission.CAMERA] == true ||
            context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micOk = !micNeeded || grants[android.Manifest.permission.RECORD_AUDIO] == true ||
            context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (cameraOk && micOk) {
            modeConfirmed = true
            status = "режим выбран • разрешения получены"
        } else {
            status = "не все разрешения для выбранного режима выданы"
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri -> runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        selectedMedia = (selectedMedia + uris.map { it.toString() }).distinct()
        uris.forEach { uri ->
            layerTransforms.putIfAbsent(uri.toString(), LayerTransform())
            mediaVolumes.putIfAbsent(uri.toString(), 1f)
        }
        status = "Добавлено медиафайлов: ${selectedMedia.size}"
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF8AB4FF),
            onPrimary = Color(0xFF071A33),
            secondary = Color(0xFF70E1C1),
            background = Color(0xFF080D16),
            surface = Color(0xFF111A28),
            surfaceVariant = Color(0xFF202D40),
            onSurface = Color(0xFFF1F5FC),
            onSurfaceVariant = Color(0xFFB7C4D8),
            error = Color(0xFFFF7B86)
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp)
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (!modeConfirmed) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(26.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF14243A))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF24466A)) {
                                    Icon(Icons.Default.Podcasts, contentDescription = null, tint = Color(0xFF8AB4FF), modifier = Modifier.padding(12.dp).size(28.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text("NOVA TECH", color = Color(0xFF70E1C1), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                                    Text("MBSA", fontSize = 32.sp, fontWeight = FontWeight.Black, color = Color.White)
                                }
                                Spacer(Modifier.weight(1f))
                                Surface(shape = RoundedCornerShape(50), color = Color(0xFF203C39)) {
                                    Text("ALPHA 0.1.0", color = Color(0xFF70E1C1), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                                }
                            }
                            Text("MOBILE BROADCAST STUDIO", color = Color(0xFFB8C8DD), fontSize = 11.sp, letterSpacing = 1.5.sp)
                            Text("твоя мобильная эфирная студия", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("выбери сценарий работы — интерфейс подготовит нужные источники и разрешения.", color = Color(0xFFB8C8DD), fontSize = 12.sp)
                        }
                    }
                    Text("ВЫБОР РЕЖИМА", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF70E1C1), letterSpacing = 1.4.sp)
                    StudioMode.entries.forEach { mode ->
                        ModeCard(mode, selectedMode == mode) { selectedMode = mode }
                    }
                    Button(
                        enabled = selectedMode != null,
                        onClick = {
                            val mode = selectedMode ?: return@Button
                            val permissions = buildList {
                                if (mode.needsCamera) add(android.Manifest.permission.CAMERA)
                                if (mode == StudioMode.CAMERA || mode == StudioMode.GAME_CAMERA) {
                                    add(android.Manifest.permission.RECORD_AUDIO)
                                }
                            }.toTypedArray()
                            if (permissions.isEmpty()) {
                                modeConfirmed = true
                                status = "режим выбран"
                            } else {
                                modePermissionLauncher.launch(permissions)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("ВЫБРАТЬ РЕЖИМ И ПРОДОЛЖИТЬ") }
                    Text(status, color = MaterialTheme.colorScheme.secondary)
                    Text("разрешение на захват экрана Android покажет отдельно при запуске Game Mode.", color = Color.Gray, fontSize = 12.sp)
                }
            } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF14243A))
                    ) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(shape = RoundedCornerShape(13.dp), color = Color(0xFF24466A)) {
                                Icon(Icons.Default.Podcasts, contentDescription = null, tint = Color(0xFF8AB4FF), modifier = Modifier.padding(10.dp).size(25.dp))
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text("NOVA TECH • MBSA", color = Color(0xFF70E1C1), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                                Text("Эфирная студия", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { modeConfirmed = false }) { Text("РЕЖИМ") }
                        }
                    }
                }
                item {
                    selectedMode?.takeIf { it.needsMedia }?.let {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("ПРЕДПРОСМОТР", color = Color(0xFF70E1C1), fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp)
                                Spacer(Modifier.weight(1f))
                                Text(if (outputPortrait) "9:16" else "16:9", color = Color.LightGray, fontSize = 11.sp)
                            }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF05070B)),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(6.dp)) {
                                SceneEditorPreview(
                                    mediaCount = selectedMedia.size,
                                    aspectRatio = if (outputPortrait) outputWidth.toFloat() / (outputWidth * 16f / 9f) else 16f / 9f,
                                    mediaUris = selectedMedia.drop(activeMediaIndex.coerceIn(0, (selectedMedia.size - 1).coerceAtLeast(0))) + selectedMedia.take(activeMediaIndex.coerceIn(0, selectedMedia.size)),
                                    caption = captionLayers.getOrNull(activeCaptionIndex)?.text.orEmpty(),
                                    mediaScale = mediaScale,
                                    mediaX = mediaX,
                                    mediaY = mediaY,
                                    captionX = captionLayers.getOrNull(activeCaptionIndex)?.x ?: captionX,
                                    captionY = captionLayers.getOrNull(activeCaptionIndex)?.y ?: captionY,
                                    onMediaMove = { x, y ->
                                        mediaX = x
                                        mediaY = y
                                        selectedMedia.getOrNull(activeMediaIndex)?.let { uri ->
                                            layerTransforms[uri] = LayerTransform(mediaScale, x, y)
                                        }
                                    },
                                    onMediaScale = { scale ->
                                        mediaScale = scale
                                        selectedMedia.getOrNull(activeMediaIndex)?.let { uri ->
                                            layerTransforms[uri] = LayerTransform(scale, mediaX, mediaY)
                                        }
                                    },
                                    onCaptionMove = { x, y ->
                                        captionX = x
                                        captionY = y
                                        captionLayers.getOrNull(activeCaptionIndex)?.let { layer ->
                                            captionLayers[activeCaptionIndex] = layer.copy(x = x, y = y)
                                        }
                                    }
                                )
                                }
                            }
                        }
                    }
                }
                item {
                    selectedMode?.let { mode ->
                        HorizontalDivider(color = Color.DarkGray)
                        Text("НАСТРОЙКИ РЕЖИМА", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                        Text(mode.title, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text("Источники, которые будут доступны:", color = Color.LightGray)
                        SourceLine("Захват экрана", mode.needsScreen)
                        SourceLine("Камера", mode.needsCamera)
                        SourceLine("Медиафайлы и текст", mode.needsMedia || mode == StudioMode.TV)
                        if (mode.needsMedia) {
                            Text("ИСТОЧНИКИ", color = Color(0xFF70E1C1), fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp)
                            Text("Добавляй видео, изображения и текстовые слои.", color = Color.LightGray, fontSize = 12.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { mediaPicker.launch(arrayOf("video/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.VideoLibrary, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Видео")
                                }
                                OutlinedButton(
                                    onClick = { mediaPicker.launch(arrayOf("image/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Image, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Фото")
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    captionLayers.add(CaptionLayer("Новый текст"))
                                    activeCaptionIndex = captionLayers.lastIndex
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Title, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Добавить текст поверх сцены")
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("ИСТОЧНИКИ СЦЕНЫ", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.weight(1f))
                                Text("${selectedMedia.size} шт.", color = Color(0xFF70E1C1), fontSize = 11.sp)
                            }
                            selectedMedia.forEachIndexed { index, mediaUri ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        activeMediaIndex = index
                                        val transform = layerTransforms[mediaUri] ?: LayerTransform()
                                        mediaScale = transform.scale
                                        mediaX = transform.x
                                        mediaY = transform.y
                                    },
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (activeMediaIndex == index) Color(0xFF292641) else Color(0xFF20232D)
                                    ),
                                    border = if (activeMediaIndex == index) androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF9B8CFF)) else null
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            (if (activeMediaIndex == index) "▶ " else "") + "Источник ${index + 1} • ${mediaUri.substringAfterLast('/').takeLast(24)}",
                                            modifier = Modifier.weight(1f),
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            maxLines = 1
                                        )
                                        IconButton(onClick = {
                                            selectedMedia = selectedMedia.filterIndexed { i, _ -> i != index }
                                            activeMediaIndex = when {
                                                selectedMedia.isEmpty() -> 0
                                                activeMediaIndex > index -> activeMediaIndex - 1
                                                activeMediaIndex >= selectedMedia.size -> selectedMedia.lastIndex
                                                else -> activeMediaIndex
                                            }
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Удалить слой", tint = Color(0xFFFF8585))
                                        }
                                        IconButton(
                                            enabled = index > 0,
                                            onClick = {
                                                val reordered = selectedMedia.toMutableList()
                                                val item = reordered.removeAt(index)
                                                reordered.add(index - 1, item)
                                                selectedMedia = reordered
                                                activeMediaIndex = when (activeMediaIndex) {
                                                    index -> index - 1
                                                    index - 1 -> index
                                                    else -> activeMediaIndex
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Переместить выше")
                                        }
                                        IconButton(
                                            enabled = index < selectedMedia.lastIndex,
                                            onClick = {
                                                val reordered = selectedMedia.toMutableList()
                                                val item = reordered.removeAt(index)
                                                reordered.add(index + 1, item)
                                                selectedMedia = reordered
                                                activeMediaIndex = when (activeMediaIndex) {
                                                    index -> index + 1
                                                    index + 1 -> index
                                                    else -> activeMediaIndex
                                                }
                                            }
                                        ) {
                                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Переместить ниже")
                                        }
                                    }
                                }
                                Text("громкость: ${((mediaVolumes[mediaUri] ?: 1f) * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
                                Slider(
                                    value = mediaVolumes[mediaUri] ?: 1f,
                                    onValueChange = { mediaVolumes[mediaUri] = it },
                                    valueRange = 0f..1.5f
                                )
                            }

                            Text("СЦЕНЫ", color = Color(0xFF70E1C1), fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp)
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF171F2B)),
                                shape = RoundedCornerShape(18.dp)
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(9.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Bookmarks, contentDescription = null, tint = Color(0xFF73D7C2))
                                        Spacer(Modifier.width(8.dp))
                                        Text("ПРЕСЕТЫ СЦЕН", fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                    OutlinedTextField(
                                        value = scenePresetName,
                                        onValueChange = { scenePresetName = it.take(32) },
                                        label = { Text("Название пресета") },
                                        placeholder = { Text("Например, Новости 16:9") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(
                                        enabled = scenePresetName.isNotBlank(),
                                        onClick = {
                                            val payload = JSONObject()
                                                .put("media", JSONArray(selectedMedia))
                                                .put("activeMedia", activeMediaIndex)
                                                .put("transforms", JSONObject().apply {
                                                    layerTransforms.forEach { (uri, t) ->
                                                        put(uri, JSONObject().put("scale", t.scale).put("x", t.x).put("y", t.y))
                                                    }
                                                })
                                                .put("volumes", JSONObject().apply { mediaVolumes.forEach { (uri, volume) -> put(uri, volume) } })
                                                .put("captions", JSONArray().apply {
                                                    captionLayers.forEach { layer ->
                                                        put(JSONObject().put("text", layer.text).put("x", layer.x).put("y", layer.y))
                                                    }
                                                })
                                                .put("cameraX", cameraX).put("cameraY", cameraY).put("cameraScale", cameraScale)
                                                .put("outputWidth", outputWidth).put("outputPortrait", outputPortrait).put("videoBitrate", videoBitrate)
                                                .put("outputFps", outputFps).put("audioBitrate", audioBitrate)
                                                .toString()
                                            val item = ScenePreset(scenePresetName.trim(), payload)
                                            persistScenePresets(scenePresets.filterNot { it.name.equals(item.name, true) } + item)
                                            status = "пресет «${item.name}» сохранён"
                                            scenePresetName = ""
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Default.Save, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text("СОХРАНИТЬ СЦЕНУ")
                                    }
                                    if (scenePresets.isEmpty()) {
                                        Text("сохраняй композиции, чтобы быстро переключаться между оформлением эфиров.", color = Color.LightGray, fontSize = 12.sp)
                                    }
                                    scenePresets.forEach { preset ->
                                        Row(
                                            Modifier.fillMaxWidth().background(Color(0xFF222B39), RoundedCornerShape(12.dp)).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(preset.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                                Text("сцена • локальный пресет", color = Color.LightGray, fontSize = 10.sp)
                                            }
                                            TextButton(onClick = {
                                                runCatching {
                                                    val data = JSONObject(preset.payload)
                                                    selectedMedia = data.getJSONArray("media").let { arr -> List(arr.length()) { i -> arr.getString(i) } }
                                                    activeMediaIndex = data.optInt("activeMedia", 0).coerceIn(0, (selectedMedia.size - 1).coerceAtLeast(0))
                                                    layerTransforms.clear()
                                                    val transforms = data.optJSONObject("transforms") ?: JSONObject()
                                                    transforms.keys().forEach { uri ->
                                                        val t = transforms.getJSONObject(uri)
                                                        layerTransforms[uri] = LayerTransform(t.optDouble("scale", 1.0).toFloat(), t.optDouble("x", 0.0).toFloat(), t.optDouble("y", 0.0).toFloat())
                                                    }
                                                    mediaVolumes.clear()
                                                    val volumes = data.optJSONObject("volumes") ?: JSONObject()
                                                    volumes.keys().forEach { uri -> mediaVolumes[uri] = volumes.optDouble(uri, 1.0).toFloat() }
                                                    captionLayers.clear()
                                                    val captions = data.optJSONArray("captions") ?: JSONArray()
                                                    for (i in 0 until captions.length()) {
                                                        val c = captions.getJSONObject(i)
                                                        captionLayers.add(CaptionLayer(c.optString("text"), c.optDouble("x", 0.05).toFloat(), c.optDouble("y", 0.84).toFloat()))
                                                    }
                                                    if (captionLayers.isEmpty()) captionLayers.add(CaptionLayer())
                                                    activeCaptionIndex = 0
                                                    cameraX = data.optDouble("cameraX", 0.68).toFloat()
                                                    cameraY = data.optDouble("cameraY", 0.06).toFloat()
                                                    cameraScale = data.optDouble("cameraScale", 1.0).toFloat()
                                                    outputWidth = data.optInt("outputWidth", 1280)
                                                    outputPortrait = data.optBoolean("outputPortrait", false)
                                                    videoBitrate = data.optDouble("videoBitrate", 2500.0).toFloat()
                                                    outputFps = data.optDouble("outputFps", 30.0).toFloat()
                                                    audioBitrate = data.optDouble("audioBitrate", 128.0).toFloat()
                                                    val activeUri = selectedMedia.getOrNull(activeMediaIndex)
                                                    val transform = activeUri?.let { layerTransforms[it] } ?: LayerTransform()
                                                    mediaScale = transform.scale; mediaX = transform.x; mediaY = transform.y
                                                    captionLayers.firstOrNull()?.let { captionX = it.x; captionY = it.y }
                                                    status = "загружен пресет «${preset.name}»"
                                                }.onFailure { status = "не удалось загрузить пресет: ${it.message}" }
                                            }) { Text("ЗАГРУЗИТЬ") }
                                            IconButton(onClick = {
                                                persistScenePresets(scenePresets.filterNot { it.name == preset.name })
                                                status = "пресет удалён"
                                            }) { Icon(Icons.Default.Delete, contentDescription = "Удалить пресет", tint = Color(0xFFFF8585)) }
                                        }
                                    }
                                }
                            }
                            Text("ТЕКСТОВЫЕ ИСТОЧНИКИ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                            captionLayers.forEachIndexed { index, layer ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        activeCaptionIndex = index
                                        captionX = layer.x
                                        captionY = layer.y
                                    },
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (activeCaptionIndex == index) Color(0xFF292641) else Color(0xFF20232D)
                                    )
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("Текстовый слой ${index + 1}", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                            IconButton(onClick = {
                                                if (captionLayers.size > 1) {
                                                    captionLayers.removeAt(index)
                                                    activeCaptionIndex = activeCaptionIndex.coerceAtMost(captionLayers.lastIndex)
                                                } else captionLayers[0] = CaptionLayer()
                                            }) {
                                                Icon(Icons.Default.Delete, contentDescription = "Удалить текстовый слой", tint = Color(0xFFFF8585))
                                            }
                                        }
                                        OutlinedTextField(
                                            value = layer.text,
                                            onValueChange = { value -> captionLayers[index] = layer.copy(text = value.take(90)) },
                                            label = { Text("Текст") },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true
                                        )
                                        Text("позиция X: ${"%.2f".format(layer.x)}")
                                        Slider(value = layer.x, onValueChange = { value ->
                                            captionLayers[index] = layer.copy(x = value)
                                            if (activeCaptionIndex == index) captionX = value
                                        }, valueRange = 0f..0.9f)
                                        Text("позиция Y: ${"%.2f".format(layer.y)}")
                                        Slider(value = layer.y, onValueChange = { value ->
                                            captionLayers[index] = layer.copy(y = value)
                                            if (activeCaptionIndex == index) captionY = value
                                        }, valueRange = 0f..0.9f)
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    captionLayers.add(CaptionLayer("Новый текст"))
                                    activeCaptionIndex = captionLayers.lastIndex
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("ДОБАВИТЬ ТЕКСТОВЫЙ СЛОЙ")
                            }

                        }
                        when (mode) {
                            StudioMode.GAME, StudioMode.GAME_CAMERA -> {
                                Text("Формат игрового холста", fontWeight = FontWeight.SemiBold)
                                Text("16:9 • исходное соотношение • пользовательский формат")
                                Text("Поля и чёрные полосы настраиваются отдельно для игрового холста.")
                            }
                            StudioMode.CAMERA -> {
                                Text("Настройки камеры", fontWeight = FontWeight.SemiBold)
                                Text("Разрешение и частота кадров выбираются из возможностей камеры устройства.")
                            }
                            StudioMode.TV -> {
                                Text("TV Mode использует только медиаслои. Поля и чёрные полосы захвата здесь не применяются.")
                            }
                            StudioMode.TV_CAMERA -> {
                                Text("Формат камеры", fontWeight = FontWeight.SemiBold)
                                Text("16:9 • 4:3 • 1:1")
                                Text("Будут доступны только форматы, которые реально поддерживает камера. Искусственные поля не добавляются.")
                            }
                        }
                        if (mode.needsCamera && mode != StudioMode.CAMERA) {
                            Text("РАСПОЛОЖЕНИЕ КАМЕРЫ • PiP", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                            Text("горизонталь: ${(cameraX * 100).toInt()}%")
                            Slider(value = cameraX, onValueChange = { cameraX = it }, valueRange = 0f..0.72f)
                            Text("вертикаль: ${(cameraY * 100).toInt()}%")
                            Slider(value = cameraY, onValueChange = { cameraY = it }, valueRange = 0f..0.72f)
                            Text("размер: ${"%.2f".format(cameraScale)}×")
                            Slider(value = cameraScale, onValueChange = { cameraScale = it }, valueRange = 0.5f..1.5f)
                        }
                        Text(
                            if (mode.needsScreen && mode.needsCamera) "при запуске будут запрошены экран и камера, камера выводится отдельным PiP-слоем."
                            else if (mode.needsMedia && mode.needsCamera) "медиа будет основным слоем, камера — отдельным PiP-слоем."
                            else "источники сцены будут подготовлены перед подключением к серверу.",
                            color = Color.LightGray,
                            fontSize = 12.sp
                        )
                    } ?: Text("выбери один из пяти режимов, чтобы увидеть его источники и настройки.", color = Color.Gray)
                }
                item {
                    HorizontalDivider(color = Color.DarkGray)
                    Text("ТРАНСЛЯЦИЯ • RTMP / RTMPS", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    Text("УПРАВЛЕНИЕ ЭФИРОМ", color = Color(0xFF70E1C1), fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp)
                    Text("Профили сервера", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("НАСТРОЙКИ ВЫХОДА", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = outputWidth == 1280, onClick = { outputWidth = 1280 }, label = { Text("720p") })
                        FilterChip(selected = outputWidth == 1920, onClick = { outputWidth = 1920 }, label = { Text("1080p") })
                    }
                    Text("ФОРМАТ КАДРА", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !outputPortrait, onClick = { outputPortrait = false }, label = { Text("16:9 • горизонтальный") })
                        FilterChip(selected = outputPortrait, onClick = { outputPortrait = true }, label = { Text("9:16 • вертикальный") })
                    }
                    Text(if (outputPortrait) "вертикальный эфир • ${outputWidth}×${outputWidth * 16 / 9}" else "горизонтальный эфир • ${outputWidth}×${outputWidth * 9 / 16}", color = Color.LightGray, fontSize = 11.sp)
                    Text("видеобитрейт: ${videoBitrate.toInt()} кбит/с")
                    Slider(value = videoBitrate, onValueChange = { videoBitrate = it }, valueRange = 800f..8000f)
                    Text("частота кадров: ${outputFps.toInt()} FPS")
                    Slider(value = outputFps, onValueChange = { outputFps = it }, valueRange = 15f..60f, steps = 8)
                    Text("аудиобитрейт: ${audioBitrate.toInt()} кбит/с")
                    Slider(value = audioBitrate, onValueChange = { audioBitrate = it }, valueRange = 64f..320f, steps = 7)
                    if (selectedMode == StudioMode.TV || selectedMode == StudioMode.TV_CAMERA) {
                        Text("общая громкость микшера: ${(masterVolume * 100).toInt()}%")
                        Slider(value = masterVolume, onValueChange = { masterVolume = it }, valueRange = 0f..1.5f)
                        Text("регулятор применяется к суммарному звуку всех медиодорожек.", color = Color.Gray, fontSize = 11.sp)
                    }
                    OutlinedTextField(
                        value = profileName, onValueChange = { profileName = it },
                        label = { Text("Название профиля") }, modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = rtmpUrl, onValueChange = { rtmpUrl = it.trim() },
                        label = { Text("Server URL (rtmp:// или rtmps://)") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true
                    )
                    OutlinedTextField(
                        value = streamKey, onValueChange = { streamKey = it },
                        label = { Text("Stream Key (необязательно, если URL полный)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true, visualTransformation = PasswordVisualTransformation()
                    )
                    Text(
                        "можно указать базовый адрес и ключ отдельно или вставить полный publish URL, оставив ключ пустым.",
                        color = Color.Gray, fontSize = 12.sp
                    )
                    Button(
                        onClick = {
                            val valid = isValidPublishUrl(rtmpUrl, streamKey)
                            if (profileName.isBlank() || !valid) {
                                rtmpMessage = "укажи название и полный адрес RTMP/RTMPS (rtmp://, rtmps://, rtmpt:// или rtmpts://)"
                            } else {
                                val item = RtmpProfile(profileName.trim(), rtmpUrl.trim(), streamKey.trim())
                                val updated = profiles.filterNot { it.name == item.name } + item
                                persistProfiles(updated)
                                selectedProfile = item.name
                                rtmpMessage = "профиль «${item.name}» сохранён на устройстве"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.Save, contentDescription = null); Spacer(Modifier.width(8.dp)); Text("Сохранить профиль") }
                    profiles.forEach { profile ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                selectedProfile = profile.name
                                profileName = profile.name
                                rtmpUrl = profile.url
                                streamKey = profile.key
                                rtmpMessage = "выбран профиль «${profile.name}»"
                            },
                            colors = CardDefaults.cardColors(
                                containerColor = if (selectedProfile == profile.name) Color(0xFF292641) else Color(0xFF191C24)
                            )
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(profile.name, fontWeight = FontWeight.Bold)
                                    Text(profile.url, color = Color.LightGray, fontSize = 11.sp)
                                }
                                IconButton(onClick = {
                                    persistProfiles(profiles.filterNot { it.name == profile.name })
                                    if (selectedProfile == profile.name) selectedProfile = null
                                    rtmpMessage = "профиль удалён"
                                }) { Icon(Icons.Default.Delete, contentDescription = "Удалить профиль") }
                            }
                        }
                    }
                    Text(rtmpMessage, color = MaterialTheme.colorScheme.secondary)
                    if (selectedProfile != null && selectedMode != null) {
                        Button(
                            onClick = {
                                val chosen = profiles.firstOrNull { it.name == selectedProfile }
                                val mode = selectedMode
                                if (chosen != null && mode != null) {
                                    val endpoint = buildPublishUrl(chosen.url, chosen.key)
                                    context.startActivity(
                                        Intent(context, BroadcastActivity::class.java)
                                            .putExtra(BroadcastActivity.EXTRA_MODE, mode.name)
                                            .putExtra(BroadcastActivity.EXTRA_ENDPOINT, endpoint)
                                            .putStringArrayListExtra(BroadcastActivity.EXTRA_MEDIA, ArrayList(selectedMedia.drop(activeMediaIndex.coerceIn(0, (selectedMedia.size - 1).coerceAtLeast(0))) + selectedMedia.take(activeMediaIndex.coerceIn(0, selectedMedia.size))))
                                            .putExtra(BroadcastActivity.EXTRA_MEDIA_VOLUMES, JSONArray().apply {
                                                val ordered = selectedMedia.drop(activeMediaIndex.coerceIn(0, (selectedMedia.size - 1).coerceAtLeast(0))) +
                                                    selectedMedia.take(activeMediaIndex.coerceIn(0, selectedMedia.size))
                                                ordered.forEach { uri -> put(mediaVolumes[uri] ?: 1f) }
                                            }.toString())
                                            .putExtra(BroadcastActivity.EXTRA_CAPTIONS, JSONArray().apply {
                                                captionLayers.forEach { layer ->
                                                    put(JSONObject().put("text", layer.text).put("x", layer.x).put("y", layer.y))
                                                }
                                            }.toString())
                                            .putExtra(BroadcastActivity.EXTRA_MEDIA_SCALE, mediaScale)
                                            .putExtra(BroadcastActivity.EXTRA_MEDIA_X, mediaX)
                                            .putExtra(BroadcastActivity.EXTRA_MEDIA_Y, mediaY)
                                            .putExtra(BroadcastActivity.EXTRA_LAYER_TRANSFORMS, JSONArray().apply {
                                                val ordered = selectedMedia.drop(activeMediaIndex.coerceIn(0, (selectedMedia.size - 1).coerceAtLeast(0))) +
                                                    selectedMedia.take(activeMediaIndex.coerceIn(0, selectedMedia.size))
                                                ordered.forEach { uri ->
                                                    val t = layerTransforms[uri] ?: LayerTransform()
                                                    put(JSONObject().put("scale", t.scale).put("x", t.x).put("y", t.y))
                                                }
                                            }.toString())
                                            .putExtra(BroadcastActivity.EXTRA_CAPTION_X, captionX)
                                            .putExtra(BroadcastActivity.EXTRA_CAPTION_Y, captionY)
                                            .putExtra(BroadcastActivity.EXTRA_CAMERA_X, cameraX)
                                            .putExtra(BroadcastActivity.EXTRA_CAMERA_Y, cameraY)
                                            .putExtra(BroadcastActivity.EXTRA_CAMERA_SCALE, cameraScale)
                                            .putExtra(BroadcastActivity.EXTRA_OUTPUT_WIDTH, outputWidth)
                                            .putExtra(BroadcastActivity.EXTRA_OUTPUT_HEIGHT, if (outputPortrait) outputWidth * 16 / 9 else outputWidth * 9 / 16)
                                            .putExtra(BroadcastActivity.EXTRA_VIDEO_BITRATE, (videoBitrate * 1000).toInt())
                                            .putExtra(BroadcastActivity.EXTRA_OUTPUT_FPS, outputFps.toInt())
                                            .putExtra(BroadcastActivity.EXTRA_AUDIO_BITRATE, (audioBitrate * 1000).toInt())
                                            .putExtra(BroadcastActivity.EXTRA_MASTER_VOLUME, masterVolume)
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Podcasts, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("НАЧАТЬ ЭФИР • ${selectedMode!!.title}")
                        }
                    }
                    Text("RTMP/RTMPS: профиль сервера, ключ, источник сцены и управление эфиром. Для TV-режимов выбери хотя бы один медиафайл.", color = Color.Gray, fontSize = 12.sp)
                }
                item {
                    Text(status, color = MaterialTheme.colorScheme.secondary)
                    Text("Nova Tech • MBSA 0.1.0", color = Color.Gray, fontSize = 12.sp)
                }
            }
            }
        }
    }
}

@Composable
private fun ModeCard(mode: StudioMode, selected: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFF1A3450) else Color(0xFF111A28)),
        border = androidx.compose.foundation.BorderStroke(
            if (selected) 1.5.dp else 0.7.dp,
            if (selected) Color(0xFF70E1C1) else Color(0xFF26364B)
        )
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(14.dp), color = if (selected) Color(0xFF28566A) else Color(0xFF202D40)) {
                Icon(mode.icon, contentDescription = null, tint = if (selected) Color(0xFF70E1C1) else Color(0xFF8AB4FF), modifier = Modifier.padding(12.dp).size(27.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(mode.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White)
                Text(mode.description, color = Color(0xFFB7C4D8), fontSize = 12.sp)
                Text(
                    listOfNotNull(
                        if (mode.needsScreen) "ЭКРАН" else null,
                        if (mode.needsCamera) "КАМЕРА" else null,
                        if (mode.needsMedia) "МЕДИА" else null,
                        if (mode == StudioMode.CAMERA || mode == StudioMode.GAME_CAMERA) "МИКРОФОН" else null
                    ).joinToString("  •  ").ifBlank { "ИСТОЧНИКИ НЕ ТРЕБУЮТСЯ" },
                    color = Color(0xFF70E1C1), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp
                )
            }
            if (selected) Icon(Icons.Default.CheckCircle, contentDescription = "Выбрано", tint = Color(0xFF70E1C1), modifier = Modifier.size(23.dp))
        }
    }
}

@Composable
private fun SourceLine(label: String, enabled: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (enabled) Icons.Default.CheckCircle else Icons.Default.Block,
            contentDescription = null,
            tint = if (enabled) Color(0xFF73D7C2) else Color.Gray,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(label, color = if (enabled) Color.White else Color.Gray)
    }
}
