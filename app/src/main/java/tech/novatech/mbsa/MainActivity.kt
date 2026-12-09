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

private fun buildPublishUrl(serverUrl: String, streamKey: String): String {
    val base = serverUrl.trim()
    val key = streamKey.trim()
    if (key.isEmpty()) return base

    // Keep query parameters at the end of the publish URL.
    val queryIndex = base.indexOf('?')
    val path = if (queryIndex >= 0) base.substring(0, queryIndex) else base
    val query = if (queryIndex >= 0) base.substring(queryIndex) else ""
    val normalizedPath = path.trimEnd('/')
    val normalizedKey = key.trimStart('/')

    // Avoid appending a key that is already present in a full publish URL.
    if (normalizedPath == normalizedKey || normalizedPath.endsWith("/$normalizedKey")) {
        return normalizedPath + query
    }
    return "$normalizedPath/$normalizedKey$query"
}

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
    var videoBitrate by remember { mutableFloatStateOf(prefs.getFloat("video_bitrate", 2500f)) }
    var outputFps by remember { mutableFloatStateOf(prefs.getFloat("output_fps", 30f)) }
    var audioBitrate by remember { mutableFloatStateOf(prefs.getFloat("audio_bitrate", 128f)) }
    LaunchedEffect(outputWidth, videoBitrate, outputFps, audioBitrate) {
        prefs.edit()
            .putInt("output_width", outputWidth)
            .putFloat("video_bitrate", videoBitrate)
            .putFloat("output_fps", outputFps)
            .putFloat("audio_bitrate", audioBitrate)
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
            primary = Color(0xFF9B8CFF),
            secondary = Color(0xFF73D7C2),
            background = Color(0xFF0D0E12),
            surface = Color(0xFF171920)
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (!modeConfirmed) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("MBSA", fontSize = 36.sp, fontWeight = FontWeight.Black)
                    Text("MOBILE BROADCAST STUDIO APP", color = Color.LightGray, fontSize = 11.sp, letterSpacing = 2.sp)
                    Text("сначала выбери режим", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text("после выбора приложение запросит только нужные разрешения.", color = Color.LightGray)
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
                    ) { Text("ПРОДОЛЖИТЬ В СТУДИЮ") }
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("MBSA • STUDIO", fontSize = 26.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                        TextButton(onClick = { modeConfirmed = false }) { Text("СМЕНИТЬ РЕЖИМ") }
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
                            Text("Медиабиблиотека", fontWeight = FontWeight.SemiBold)
                            Text("Добавляй видео и изображения для телевизионных сцен.")
                            OutlinedButton(
                                onClick = { mediaPicker.launch(arrayOf("image/*", "video/*")) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Добавить видео или изображения")
                            }
                            Text("Выбрано файлов: ${selectedMedia.size}", color = Color.LightGray)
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
                            SceneEditorPreview(
                                mediaCount = selectedMedia.size,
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
                            Text("ТЕКСТОВЫЕ СЛОИ", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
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
                            Text("РАСПОЛОЖЕНИЕ МЕДИА", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                            Text("масштаб: ${"%.2f".format(mediaScale)}×")
                            Slider(value = mediaScale, onValueChange = {
                                mediaScale = it
                                selectedMedia.getOrNull(activeMediaIndex)?.let { uri ->
                                    layerTransforms[uri] = LayerTransform(mediaScale, mediaX, mediaY)
                                }
                            }, valueRange = 0.5f..2.5f)
                            Text("сдвиг по горизонтали")
                            Slider(value = mediaX, onValueChange = {
                                mediaX = it
                                selectedMedia.getOrNull(activeMediaIndex)?.let { uri ->
                                    layerTransforms[uri] = LayerTransform(mediaScale, mediaX, mediaY)
                                }
                            }, valueRange = -0.5f..0.5f)
                            Text("сдвиг по вертикали")
                            Slider(value = mediaY, onValueChange = {
                                mediaY = it
                                selectedMedia.getOrNull(activeMediaIndex)?.let { uri ->
                                    layerTransforms[uri] = LayerTransform(mediaScale, mediaX, mediaY)
                                }
                            }, valueRange = -0.5f..0.5f)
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
                    Text("Профили сервера", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text("НАСТРОЙКИ ВЫХОДА", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = outputWidth == 1280, onClick = { outputWidth = 1280 }, label = { Text("720p") })
                        FilterChip(selected = outputWidth == 1920, onClick = { outputWidth = 1920 }, label = { Text("1080p") })
                    }
                    Text("видеобитрейт: ${videoBitrate.toInt()} кбит/с")
                    Slider(value = videoBitrate, onValueChange = { videoBitrate = it }, valueRange = 800f..8000f)
                    Text("частота кадров: ${outputFps.toInt()} FPS")
                    Slider(value = outputFps, onValueChange = { outputFps = it }, valueRange = 15f..60f, steps = 8)
                    Text("аудиобитрейт: ${audioBitrate.toInt()} кбит/с")
                    Slider(value = audioBitrate, onValueChange = { audioBitrate = it }, valueRange = 64f..320f, steps = 7)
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
                            val valid = rtmpUrl.trim().startsWith("rtmp://", ignoreCase = true) ||
                                rtmpUrl.trim().startsWith("rtmps://", ignoreCase = true)
                            if (profileName.isBlank() || !valid) {
                                rtmpMessage = "укажи название и корректный адрес rtmp:// или rtmps://"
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
                                            .putExtra(BroadcastActivity.EXTRA_OUTPUT_HEIGHT, outputWidth * 9 / 16)
                                            .putExtra(BroadcastActivity.EXTRA_VIDEO_BITRATE, (videoBitrate * 1000).toInt())
                                            .putExtra(BroadcastActivity.EXTRA_OUTPUT_FPS, outputFps.toInt())
                                            .putExtra(BroadcastActivity.EXTRA_AUDIO_BITRATE, (audioBitrate * 1000).toInt())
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
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) Color(0xFF292641) else Color(0xFF191C24)
        ),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF9B8CFF)) else null
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(mode.icon, contentDescription = null, tint = Color(0xFFB5A9FF), modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(mode.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(mode.description, color = Color.LightGray, fontSize = 12.sp)
            }
            if (selected) Icon(Icons.Default.CheckCircle, contentDescription = "Выбрано", tint = Color(0xFF73D7C2))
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
