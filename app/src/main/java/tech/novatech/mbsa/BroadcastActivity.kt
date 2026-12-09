package tech.novatech.mbsa

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.pedro.common.ConnectChecker
import com.pedro.library.rtmp.RtmpCamera2
import com.pedro.library.rtmp.RtmpDisplay

class BroadcastActivity : ComponentActivity() {
    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_ENDPOINT = "endpoint"
    }

    private var cameraStream: RtmpCamera2? = null
    private var screenStream: RtmpDisplay? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra(EXTRA_MODE) ?: "GAME"
        val endpoint = intent.getStringExtra(EXTRA_ENDPOINT).orEmpty()
        setContent {
            var status by remember { mutableStateOf("готово к подключению") }
            var running by remember { mutableStateOf(false) }
            val checker = remember {
                object : ConnectChecker {
                    override fun onConnectionStarted(url: String) { runOnUiThread { status = "подключение к RTMP-серверу…" } }
                    override fun onConnectionSuccess() { runOnUiThread { status = "эфир идёт • подключено"; running = true } }
                    override fun onConnectionFailed(reason: String) { runOnUiThread { status = "ошибка подключения: $reason"; stopStreaming(); running = false } }
                    override fun onNewBitrate(bitrate: Long) { runOnUiThread { status = "эфир идёт • ${bitrate / 1000} кбит/с" } }
                    override fun onDisconnect() { runOnUiThread { status = "соединение закрыто"; running = false } }
                    override fun onAuthError() { runOnUiThread { status = "ошибка авторизации RTMP"; stopStreaming(); running = false } }
                    override fun onAuthSuccess() { runOnUiThread { status = "сервер принял авторизацию" } }
                }
            }
            val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                val data = result.data
                if (result.resultCode == Activity.RESULT_OK && data != null) {
                    try {
                        val stream = RtmpDisplay(this, true, checker)
                        stream.setIntentResult(result.resultCode, data)
                        if (!stream.prepareVideo(1280, 720, 30, 2_500_000, 0, resources.displayMetrics.densityDpi) ||
                            !stream.prepareAudio(128_000, 44_100, true, true, true)) {
                            status = "устройство не смогло подготовить кодировщики видео/аудио"
                            stream.stopStream()
                        } else {
                            screenStream = stream
                            stream.startStream(endpoint)
                            status = "запуск захвата экрана и отправки RTMP…"
                        }
                    } catch (e: Exception) {
                        status = "не удалось запустить захват экрана: ${e.message}"
                    }
                } else status = "пользователь отменил захват экрана"
            }
            val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
                val audioOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                val cameraOk = mode != "CAMERA" || grants[Manifest.permission.CAMERA] == true ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (!audioOk || !cameraOk) {
                    status = "нужны разрешения на микрофон" + if (mode == "CAMERA") " и камеру" else ""
                } else if (mode == "GAME") {
                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                } else {
                    try {
                        val stream = RtmpCamera2(this, checker)
                        if (!stream.prepareVideo(1280, 720, 30, 2_500_000, 2, 0) ||
                            !stream.prepareAudio(128_000, 44_100, true, true, true)) {
                            status = "устройство не смогло подготовить кодировщики камеры"
                            stream.stopStream()
                        } else {
                            cameraStream = stream
                            stream.startStream(endpoint)
                            status = "запуск камеры и отправки RTMP…"
                        }
                    } catch (e: Exception) {
                        status = "ошибка запуска камеры: ${e.message}"
                    }
                }
            }
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("MBSA • LIVE", style = MaterialTheme.typography.headlineMedium)
                        Text(if (mode == "GAME") "источник: экран устройства" else "источник: камера")
                        Text(status)
                        Button(
                            onClick = {
                                if (running || cameraStream != null || screenStream != null) {
                                    stopStreaming()
                                    running = false
                                    status = "трансляция остановлена"
                                } else {
                                    val required = if (mode == "CAMERA")
                                        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                                    else arrayOf(Manifest.permission.RECORD_AUDIO)
                                    permissionLauncher.launch(required)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (running || cameraStream != null || screenStream != null) "ОСТАНОВИТЬ ЭФИР" else "НАЧАТЬ ЭФИР") }
                        Spacer(Modifier.height(4.dp))
                        Text("видео: H.264 • 1280×720 • 30 FPS")
                        Text("аудио: AAC • 44,1 кГц")
                        Text("протокол: RTMP / RTMPS")
                        Text("не закрывай это окно во время эфира. для захвата экрана android отдельно покажет системное подтверждение.")
                    }
                }
            }
        }
    }

    private fun stopStreaming() {
        runCatching { cameraStream?.stopStream() }
        runCatching { screenStream?.stopStream() }
        cameraStream = null
        screenStream = null
    }

    override fun onDestroy() {
        stopStreaming()
        super.onDestroy()
    }
}
