package tech.novatech.mbsa

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.pedro.common.ConnectChecker
import com.pedro.common.AudioCodec
import com.pedro.common.VideoCodec
import com.pedro.common.socket.base.SocketType
import com.pedro.encoder.input.sources.audio.AudioFileSource
import com.pedro.encoder.input.sources.audio.AudioSource
import com.pedro.encoder.input.sources.audio.InternalAudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.NoAudioSource
import com.pedro.encoder.input.sources.audio.MixAudioSource
import com.pedro.encoder.input.sources.video.BitmapSource
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.encoder.input.sources.video.VideoFileSource
import com.pedro.encoder.input.sources.video.VideoSource
import com.pedro.library.generic.GenericStream


@Composable
private fun OutputMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(13.dp),
        color = Color(0xFF1B293B)
    ) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = Color(0xFF8FA3BD), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(value, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

class BroadcastActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_ENDPOINT = "endpoint"
        const val EXTRA_MEDIA = "media"
        const val EXTRA_SCENE_TEXT = "scene_text"
        const val EXTRA_CAPTIONS = "captions"
        const val EXTRA_MEDIA_VOLUMES = "media_volumes"
        const val EXTRA_MEDIA_SCALE = "media_scale"
        const val EXTRA_MEDIA_X = "media_x"
        const val EXTRA_MEDIA_Y = "media_y"
        const val EXTRA_LAYER_TRANSFORMS = "layer_transforms"
        const val EXTRA_CAPTION_X = "caption_x"
        const val EXTRA_CAPTION_Y = "caption_y"
        const val EXTRA_CAMERA_X = "camera_x"
        const val EXTRA_CAMERA_Y = "camera_y"
        const val EXTRA_CAMERA_SCALE = "camera_scale"
        const val EXTRA_OUTPUT_WIDTH = "output_width"
        const val EXTRA_OUTPUT_HEIGHT = "output_height"
        const val EXTRA_VIDEO_BITRATE = "video_bitrate"
        const val EXTRA_OUTPUT_FPS = "output_fps"
        const val EXTRA_AUDIO_BITRATE = "audio_bitrate"
        const val EXTRA_MASTER_VOLUME = "master_volume"
    }

    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null
    private var activeAudioSource: AudioSource? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val mode = intent.getStringExtra(EXTRA_MODE) ?: "GAME"
        val endpoint = intent.getStringExtra(EXTRA_ENDPOINT).orEmpty()
        val mediaUris = intent.getStringArrayListExtra(EXTRA_MEDIA).orEmpty().mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
        val sceneText = intent.getStringExtra(EXTRA_SCENE_TEXT).orEmpty()
        val mediaVolumes = runCatching {
            val array = org.json.JSONArray(intent.getStringExtra(EXTRA_MEDIA_VOLUMES).orEmpty())
            List(array.length()) { index -> array.optDouble(index, 1.0).toFloat().coerceIn(0f, 1.5f) }
        }.getOrDefault(emptyList())
        val captionLayers = runCatching {
            val array = org.json.JSONArray(intent.getStringExtra(EXTRA_CAPTIONS).orEmpty())
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                CaptionLayer(item.optString("text"), item.optDouble("x", 0.05).toFloat(), item.optDouble("y", 0.84).toFloat())
            }.filter { it.text.isNotBlank() }
        }.getOrDefault(if (sceneText.isNotBlank()) listOf(CaptionLayer(sceneText)) else emptyList())
        val mediaScale = intent.getFloatExtra(EXTRA_MEDIA_SCALE, 1f)
        val mediaX = intent.getFloatExtra(EXTRA_MEDIA_X, 0f)
        val mediaY = intent.getFloatExtra(EXTRA_MEDIA_Y, 0f)
        val layerTransforms = runCatching {
            val array = org.json.JSONArray(intent.getStringExtra(EXTRA_LAYER_TRANSFORMS).orEmpty())
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                LayerTransform(item.optDouble("scale", 1.0).toFloat(), item.optDouble("x", 0.0).toFloat(), item.optDouble("y", 0.0).toFloat())
            }
        }.getOrDefault(emptyList())
        val primaryTransform = layerTransforms.firstOrNull()
        val effectiveMediaScale = primaryTransform?.scale ?: mediaScale
        val effectiveMediaX = primaryTransform?.x ?: mediaX
        val effectiveMediaY = primaryTransform?.y ?: mediaY
        val captionX = intent.getFloatExtra(EXTRA_CAPTION_X, 0.05f)
        val captionY = intent.getFloatExtra(EXTRA_CAPTION_Y, 0.84f)
        val cameraX = intent.getFloatExtra(EXTRA_CAMERA_X, 0.68f)
        val cameraY = intent.getFloatExtra(EXTRA_CAMERA_Y, 0.06f)
        val cameraScale = intent.getFloatExtra(EXTRA_CAMERA_SCALE, 1f)
        val outputWidth = intent.getIntExtra(EXTRA_OUTPUT_WIDTH, 1280)
        val outputHeight = intent.getIntExtra(EXTRA_OUTPUT_HEIGHT, 720)
        val videoBitrate = intent.getIntExtra(EXTRA_VIDEO_BITRATE, 2_500_000)
        val outputFps = intent.getIntExtra(EXTRA_OUTPUT_FPS, 30)
        val audioBitrate = intent.getIntExtra(EXTRA_AUDIO_BITRATE, 128_000)
        val initialMasterVolume = intent.getFloatExtra(EXTRA_MASTER_VOLUME, 1f).coerceIn(0f, 1.5f)

        setContent {
            var trackVolumes by remember { mutableStateOf(emptyList<Float>()) }
            var status by remember { mutableStateOf("готово к запуску") }
            var starting by remember { mutableStateOf(false) }
            var live by remember { mutableStateOf(false) }
            var masterVolume by remember { mutableFloatStateOf(initialMasterVolume) }

            val checker = remember {
                object : ConnectChecker {
                    override fun onConnectionStarted(url: String) = runOnUiThread { status = "подключение к серверу…" }
                    override fun onConnectionSuccess() = runOnUiThread { status = "эфир идёт • сервер подключён"; live = true; starting = false }
                    override fun onConnectionFailed(reason: String) = runOnUiThread {
                        // Keep the server's actual reason visible; do not replace it with a generic message.
                        status = "ошибка RTMP: $reason"
                        live = false
                        starting = false
                        stopStream()
                    }
                    override fun onNewBitrate(bitrate: Long) = runOnUiThread {
                        status = if (live) {
                            "сервер подключён • отправка: ${bitrate / 1000} кбит/с"
                        } else {
                            "кодирование: ${bitrate / 1000} кбит/с • ждём подтверждения RTMP-сервера"
                        }
                    }
                    override fun onDisconnect() = runOnUiThread { status = "соединение закрыто"; live = false; starting = false }
                    override fun onAuthError() = runOnUiThread { status = "сервер отклонил ключ трансляции"; live = false; starting = false; stopStream() }
                    override fun onAuthSuccess() = runOnUiThread { status = "авторизация RTMP подтверждена" }
                }
            }

            fun startAfterPermissions(screenData: android.content.Intent? = null, resultCode: Int = Activity.RESULT_OK) {
                try {
                    val videoSource = when (mode) {
                        "GAME" -> {
                            val data = screenData ?: error("не получено разрешение на захват экрана")
                            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            projection = manager.getMediaProjection(resultCode, data)
                            ScreenSource(this, projection!!)
                        }
                        "GAME_CAMERA" -> {
                            val data = screenData ?: error("не получено разрешение на захват экрана")
                            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            projection = manager.getMediaProjection(resultCode, data)
                            CompositeVideoSource(ScreenSource(this, projection!!), Camera2Source(this), cameraOffsetX = cameraX, cameraOffsetY = cameraY, cameraScale = cameraScale)
                        }
                        "CAMERA" -> Camera2Source(this)
                        "TV" -> {
                            val media = createMediaSource(mediaUris.firstOrNull())
                            val caption = createCaptionSource(captionLayers)
                            val extraMedia = mediaUris.drop(1).map { createMediaSource(it) }
                            // Use RootEncoder's native media source for the common single-source case.
                            // The custom EGL compositor is only needed when the scene has overlays/layers.
                            if (caption == null && extraMedia.isEmpty()) {
                                media
                            } else {
                                CompositeVideoSource(
                                    media,
                                    caption = caption,
                                    primaryAspectRatio = getMediaAspectRatio(mediaUris.firstOrNull()),
                                    primaryScale = 1f,
                                    primaryOffsetX = 0f,
                                    primaryOffsetY = 0f,
                                    extraLayers = extraMedia,
                                    extraLayerTransforms = layerTransforms.drop(1)
                                )
                            }
                        }
                        "TV_CAMERA" -> CompositeVideoSource(
                            createMediaSource(mediaUris.firstOrNull()),
                            Camera2Source(this),
                            createCaptionSource(captionLayers),
                            primaryAspectRatio = getMediaAspectRatio(mediaUris.firstOrNull()),
                            primaryScale = effectiveMediaScale,
                            primaryOffsetX = effectiveMediaX,
                            primaryOffsetY = effectiveMediaY,
                            cameraOffsetX = cameraX,
                            cameraOffsetY = cameraY,
                            cameraScale = cameraScale,
                            extraLayers = mediaUris.drop(1).map { createMediaSource(it) },
                            extraLayerTransforms = layerTransforms.drop(1)
                        )
                        else -> error("неизвестный режим: $mode")
                    }

                    val audioSourceAndConfig = createAudioSource(mode, mediaUris, mediaVolumes, masterVolume)
                    val audioSource = audioSourceAndConfig.first
                    activeAudioSource = audioSource
                    val sampleRate = audioSourceAndConfig.second
                    val stereo = audioSourceAndConfig.third
                    val liveStream = GenericStream(this, checker, videoSource, audioSource)
                    // Telegram ingest expects a conventional H.264 video + AAC audio RTMP stream.
                    liveStream.setVideoCodec(VideoCodec.H264)
                    liveStream.setAudioCodec(AudioCodec.AAC)
                    // Use the direct Java socket implementation for custom RTMP/RTMPS endpoints.
                    // This avoids Ktor socket compatibility issues reported by RootEncoder users.
                    liveStream.getStreamClient().setSocketType(SocketType.JAVA)
                    liveStream.getStreamClient().setSocketTimeout(30_000L)
                    // Retry transient DNS, mobile-network and Wi-Fi interruptions.
                    liveStream.getStreamClient().setReTries(5)
                    stream = liveStream
                    if (!liveStream.prepareVideo(outputWidth, outputHeight, videoBitrate, outputFps, 2, 0)) {
                        error("устройство не поддерживает выбранный формат видео")
                    }
                    if (!liveStream.prepareAudio(sampleRate, stereo, audioBitrate, false, false)) {
                        error("не удалось подготовить источник звука")
                    }
                    starting = true
                    live = false
                    status = "подключаемся к RTMP-серверу…"
                    liveStream.startStream(endpoint)
                } catch (e: Exception) {
                    status = "не удалось запустить эфир: ${e.message ?: e.javaClass.simpleName}"
                    starting = false
                    live = false
                    stopStream()
                }
            }

            val projectionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                    startAfterPermissions(result.data, result.resultCode)
                } else {
                    status = "захват экрана отменён"
                    starting = false
                }
            }

            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { grants ->
                val cameraNeeded = mode == "CAMERA" || mode == "GAME_CAMERA" || mode == "TV_CAMERA"
                val cameraGranted = !cameraNeeded ||
                    grants[Manifest.permission.CAMERA] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                val micNeeded = mode == "CAMERA" || mode == "GAME_CAMERA"
                val micGranted = !micNeeded ||
                    grants[Manifest.permission.RECORD_AUDIO] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (!cameraGranted || !micGranted) {
                    status = "не выданы разрешения, необходимые для выбранного режима"
                    starting = false
                } else if (mode == "GAME" || mode == "GAME_CAMERA") {
                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                } else {
                    startAfterPermissions()
                }
            }

            MaterialTheme(
                colorScheme = androidx.compose.material3.darkColorScheme(
                    primary = Color(0xFF8AB4FF),
                    onPrimary = Color(0xFF071A33),
                    secondary = Color(0xFF70E1C1),
                    background = Color(0xFF080D16),
                    surface = Color(0xFF111A28),
                    surfaceVariant = Color(0xFF202D40)
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF080D16)) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Card(
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF14243A))
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF24466A)) {
                                    Icon(Icons.Default.Podcasts, contentDescription = null, tint = Color(0xFF8AB4FF), modifier = Modifier.padding(12.dp))
                                }
                                Spacer(Modifier.height(1.dp))
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text("NOVA TECH • MBSA", color = Color(0xFF70E1C1), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                                    Text("Эфирная аппаратная", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                                    Text(modeLabel(mode), color = Color(0xFFB7C4D8), fontSize = 12.sp)
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = when {
                                        live -> Color(0xFF193D32)
                                        starting -> Color(0xFF3D3420)
                                        else -> Color(0xFF263449)
                                    }
                                ) {
                                    Text(
                                        when { live -> "LIVE"; starting -> "CONNECTING"; else -> "STANDBY" },
                                        color = when { live -> Color(0xFF70E1C1); starting -> Color(0xFFFFD27A); else -> Color(0xFFB7C4D8) },
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111A28))
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("СОСТОЯНИЕ ТРАНСЛЯЦИИ", color = Color(0xFF70E1C1), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Text(status, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                if (starting && !live) {
                                    androidx.compose.material3.LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = Color(0xFF70E1C1),
                                        trackColor = Color(0xFF263449)
                                    )
                                }
                                Button(
                                    enabled = !starting || live,
                                    onClick = {
                                        if (live || stream != null) {
                                            stopStream()
                                            live = false
                                            starting = false
                                            status = "эфир остановлен"
                                        } else {
                                            starting = true
                                            val cameraNeeded = mode == "CAMERA" || mode == "GAME_CAMERA" || mode == "TV_CAMERA"
                                            val micNeeded = mode == "CAMERA" || mode == "GAME_CAMERA"
                                            val permissions = buildList {
                                                if (cameraNeeded) add(Manifest.permission.CAMERA)
                                                if (micNeeded) add(Manifest.permission.RECORD_AUDIO)
                                            }.toTypedArray()
                                            if (permissions.isEmpty()) {
                                                if (mode == "GAME" || mode == "GAME_CAMERA") {
                                                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                                                } else {
                                                    startAfterPermissions()
                                                }
                                                return@Button
                                            }
                                            permissionLauncher.launch(permissions)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Icon(if (live || stream != null) Icons.Default.Stop else Icons.Default.Podcasts, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (live || stream != null) "ОСТАНОВИТЬ ЭФИР" else if (starting) "ПОДКЛЮЧЕНИЕ…" else "НАЧАТЬ ТРАНСЛЯЦИЮ")
                                }
                            }
                        }
                        if ((mode == "TV" || mode == "TV_CAMERA") && mediaUris.isEmpty()) {
                            Text("для TV Mode сначала добавь видео или изображение в медиасцену.", color = Color(0xFFFFD27A))
                        }
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF111A28))
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("ПАРАМЕТРЫ ВЫХОДА", color = Color(0xFF70E1C1), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutputMetric("ВИДЕО", "${outputWidth}×${outputHeight}", Modifier.weight(1f))
                                    OutputMetric("ЧАСТОТА", "${outputFps} FPS", Modifier.weight(1f))
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutputMetric("ВИДЕОБИТРЕЙТ", "${videoBitrate / 1000} кбит/с", Modifier.weight(1f))
                                    OutputMetric("АУДИО", "${audioBitrate / 1000} кбит/с", Modifier.weight(1f))
                                }
                                HorizontalDivider(color = Color(0xFF263449))
                                Text("Кодек H.264 • звук AAC • RTMP / RTMPS", color = Color(0xFFB7C4D8), fontSize = 12.sp)
                                Text("Источник звука: ${sampleRateLabel(mode, mediaUris.firstOrNull())}", color = Color(0xFFB7C4D8), fontSize = 12.sp)
                            }
                        }
                        if (mode == "TV" || mode == "TV_CAMERA") {
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF111A28))
                            ) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("ГЛАВНЫЙ АУДИОМИКШЕР", color = Color(0xFF70E1C1), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text("Общая громкость: ${(masterVolume * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Slider(value = masterVolume, onValueChange = {
                                        masterVolume = it
                                        (activeAudioSource as? MultiTrackAudioSource)?.setMasterGain(it)
                                    }, valueRange = 0f..1.5f)
                                    Text("Управляет суммарным уровнем всех совместимых медиодорожек.", color = Color(0xFF8494AA), fontSize = 11.sp)
                                    val mixer = activeAudioSource as? MultiTrackAudioSource
                                    if ((mixer?.trackCount() ?: 0) > 1) {
                                        HorizontalDivider(color = Color(0xFF263449))
                                        Text("УРОВНИ ОТДЕЛЬНЫХ ДОРОЖЕК", color = Color(0xFF70E1C1), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        repeat(mixer!!.trackCount()) { index ->
                                            val gain = trackVolumes.getOrElse(index) { mixer.trackGain(index) }
                                            Text("Аудиодорожка ${index + 1}: ${(gain * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                                            Slider(
                                                value = gain,
                                                onValueChange = { value ->
                                                    val updated = trackVolumes.toMutableList()
                                                    while (updated.size <= index) updated.add(1f)
                                                    updated[index] = value
                                                    trackVolumes = updated
                                                    (activeAudioSource as? MultiTrackAudioSource)?.setTrackGain(index, value)
                                                },
                                                valueRange = 0f..1.5f
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (mode == "CAMERA" || mode == "GAME_CAMERA" || mode == "TV_CAMERA") {
                            Button(onClick = { switchCamera() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                                Icon(Icons.Default.Cameraswitch, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("ПЕРЕКЛЮЧИТЬ КАМЕРУ")
                            }
                        }
                        Button(onClick = { toggleAudioMute() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Icon(if (isAudioMuted()) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (isAudioMuted()) "ВКЛЮЧИТЬ ЗВУК" else "ВЫКЛЮЧИТЬ ЗВУК")
                        }
                        Text("сцена работает, пока это окно открыто. Android отдельно запрашивает системное разрешение на захват экрана.", color = Color(0xFF8494AA), fontSize = 11.sp)
                    }
                }
            }
        }
    }

    private fun getMediaAspectRatio(uri: Uri?): Float {
        if (uri == null) return 16f / 9f
        return runCatching {
            if (contentResolver.getType(uri).orEmpty().startsWith("video/")) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, uri)
                    val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull()
                    val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull()
                    val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (width == null || height == null || width <= 0f || height <= 0f) 16f / 9f
                    else if (rotation == 90 || rotation == 270) height / width else width / height
                } finally {
                    retriever.release()
                }
            } else {
                contentResolver.openInputStream(uri).use { input ->
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, options)
                    if (options.outWidth > 0 && options.outHeight > 0) options.outWidth.toFloat() / options.outHeight else 16f / 9f
                }
            }
        }.getOrDefault(16f / 9f)
    }

    private fun createMediaSource(uri: Uri?): VideoSource {
        requireNotNull(uri) { "в TV Mode не выбран медиафайл" }
        val mime = contentResolver.getType(uri).orEmpty()
        return if (mime.startsWith("video/")) {
            VideoFileSource(this, uri, true)
        } else {
            val bitmap = contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "не удалось открыть изображение" }
                BitmapFactory.decodeStream(input)
            } ?: error("не удалось декодировать изображение")
            BitmapSource(bitmap)
        }
    }

    private fun createCaptionSource(layers: List<CaptionLayer>): VideoSource? {
        val visibleLayers = layers.filter { it.text.isNotBlank() }
        if (visibleLayers.isEmpty()) return null
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(175, 8, 10, 16) }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 1f, 1f, android.graphics.Color.BLACK)
        }
        visibleLayers.forEach { layer ->
            val label = layer.text.take(90)
            val panelWidth = (textPaint.measureText(label) + 64f).coerceAtMost(1180f)
            val left = (layer.x.coerceIn(0f, 0.95f) * 1280f).coerceIn(0f, 1280f - panelWidth - 8f)
            val top = (layer.y.coerceIn(0f, 0.9f) * 720f).coerceIn(0f, 648f)
            canvas.drawRoundRect(left, top, left + panelWidth, top + 72f, 18f, 18f, panel)
            canvas.drawText(label, left + 32f, top + 47f, textPaint)
        }
        return BitmapSource(bitmap)
    }

    private fun createAudioSource(mode: String, mediaUris: List<Uri>, volumes: List<Float>, masterVolume: Float): Triple<AudioSource, Int, Boolean> {
        // TV modes are media-only: never fall back to the device microphone.
        if (mode == "TV" || mode == "TV_CAMERA") {
            data class TrackInfo(val uri: Uri, val sampleRate: Int, val channels: Int, val volume: Float)
            val tracks = mediaUris.mapIndexedNotNull { index, uri ->
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(this, uri, null)
                    var found: TrackInfo? = null
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        if (format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                            found = TrackInfo(
                                uri,
                                format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                                volumes.getOrNull(index) ?: 1f
                            )
                            break
                        }
                    }
                    found
                } catch (_: Exception) {
                    null
                } finally {
                    extractor.release()
                }
            }
            val reference = tracks.firstOrNull() ?: return Triple(NoAudioSource(), 44_100, true)
            // The encoder has one PCM format; only tracks with matching sample rate and channel count can be mixed.
            val compatible = tracks.filter {
                it.sampleRate == reference.sampleRate && it.channels == reference.channels
            }
            val mixer = MultiTrackAudioSource(this, compatible.map { it.uri to it.volume }, masterVolume)
            return Triple(mixer, reference.sampleRate, reference.channels > 1)
        }
        val uri = mediaUris.firstOrNull()
        if (mode == "GAME" && android.os.Build.VERSION.SDK_INT >= 29 && projection != null) {
            return Triple(InternalAudioSource(projection!!), 44_100, true)
        }
        if (mode == "GAME_CAMERA" && android.os.Build.VERSION.SDK_INT >= 29 && projection != null) {
            return Triple(MixAudioSource(projection!!), 44_100, true)
        }
        if (mode == "GAME") return Triple(NoAudioSource(), 44_100, true)
        return Triple(MicrophoneSource(), 44_100, true)
    }

    private fun switchCamera() {
        when (val source = stream?.videoSource) {
            is Camera2Source -> source.switchCamera()
            is CompositeVideoSource -> source.switchCamera()
        }
    }

    private fun toggleAudioMute() {
        val muted = isAudioMuted()
        when (val source = activeAudioSource) {
            is MicrophoneSource -> if (muted) source.unMute() else source.mute()
            is MixAudioSource -> if (muted) source.unMute() else source.mute()
            is AudioFileSource -> if (muted) source.unMute() else source.mute()
            is MultiTrackAudioSource -> if (muted) source.unMute() else source.mute()
        }
    }

    private fun isAudioMuted(): Boolean = when (val source = activeAudioSource) {
        is MicrophoneSource -> source.isMuted()
        is MixAudioSource -> source.isMuted()
        is AudioFileSource -> source.isMuted()
        is MultiTrackAudioSource -> source.isMuted()
        else -> false
    }

    private fun sampleRateLabel(mode: String, uri: Uri?): String =
        if ((mode == "TV" || mode == "TV_CAMERA") && uri != null) "медиа-аудио • микрофон отключён" else "44,1 кГц"

    private fun modeLabel(mode: String) = when (mode) {
        "GAME" -> "Game Mode"
        "CAMERA" -> "Camera Mode"
        "TV" -> "TV Mode"
        "GAME_CAMERA" -> "Gamer With Camera"
        "TV_CAMERA" -> "TV With Camera"
        else -> mode
    }

    private fun sourceLabel(mode: String) = when (mode) {
        "GAME" -> "экран"
        "CAMERA" -> "камера"
        "TV" -> "видеофайл / изображение"
        "GAME_CAMERA" -> "экран + камера PiP"
        "TV_CAMERA" -> "медиа + камера PiP"
        else -> "неизвестно"
    }

    private fun stopStream() {
        runCatching { stream?.stopStream() }
        stream = null
        activeAudioSource = null
        runCatching { projection?.stop() }
        projection = null
    }

    override fun onDestroy() {
        stopStream()
        super.onDestroy()
    }
}
