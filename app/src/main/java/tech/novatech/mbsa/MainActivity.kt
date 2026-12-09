package tech.novatech.mbsa

import android.app.Activity
import android.content.Context
import android.content.Intent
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
    var selectedMode by remember { mutableStateOf<StudioMode?>(null) }
    var status by remember { mutableStateOf("Студия готова") }
    var selectedMedia by remember { mutableStateOf<List<String>>(emptyList()) }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mbsa_rtmp_profiles", Context.MODE_PRIVATE) }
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

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        selectedMedia = (selectedMedia + uris.map { it.toString() }).distinct()
        status = "Добавлено медиафайлов: ${selectedMedia.size}"
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        status = if (result.resultCode == Activity.RESULT_OK) {
            "Разрешение на захват экрана получено. Подключение движка захвата — следующий этап."
        } else {
            "Захват экрана отменён"
        }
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
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text("MBSA", fontSize = 34.sp, fontWeight = FontWeight.Black)
                    Text("MOBILE BROADCAST STUDIO APP", color = Color.LightGray, fontSize = 11.sp, letterSpacing = 2.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("выбери режим студии", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                items(StudioMode.entries.size) { index ->
                    val mode = StudioMode.entries[index]
                    ModeCard(mode, selectedMode == mode) { selectedMode = mode }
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
                        Button(
                            onClick = {
                                if (mode.needsScreen) {
                                    val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                                } else {
                                    status = when {
                                        mode.needsCamera -> "Режим выбран. Камера запрашивается при её включении."
                                        mode.needsMedia -> "Режим выбран. Можно добавлять медиафайлы."
                                        else -> "Режим выбран"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Открыть студию")
                        }
                    } ?: Text("выбери один из пяти режимов, чтобы увидеть его источники и настройки.", color = Color.Gray)
                }
                item {
                    HorizontalDivider(color = Color.DarkGray)
                    Text("ТРАНСЛЯЦИЯ • RTMP / RTMPS", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    Text("Профили сервера", fontSize = 21.sp, fontWeight = FontWeight.Bold)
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
                        label = { Text("Stream Key") }, modifier = Modifier.fillMaxWidth(),
                        singleLine = true, visualTransformation = PasswordVisualTransformation()
                    )
                    Button(
                        onClick = {
                            val valid = rtmpUrl.startsWith("rtmp://") || rtmpUrl.startsWith("rtmps://")
                            if (profileName.isBlank() || !valid || streamKey.isBlank()) {
                                rtmpMessage = "проверь название, URL и ключ. поддерживаются rtmp:// и rtmps://"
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
                    if (selectedProfile != null && (selectedMode == StudioMode.GAME || selectedMode == StudioMode.CAMERA)) {
                        Button(
                            onClick = {
                                val chosen = profiles.firstOrNull { it.name == selectedProfile }
                                if (chosen != null) {
                                    val endpoint = chosen.url.trimEnd('/') + "/" + chosen.key.trimStart('/')
                                    context.startActivity(
                                        Intent(context, BroadcastActivity::class.java)
                                            .putExtra(BroadcastActivity.EXTRA_MODE, selectedMode!!.name)
                                            .putExtra(BroadcastActivity.EXTRA_ENDPOINT, endpoint)
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Podcasts, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("НАЧАТЬ RTMP-ТРАНСЛЯЦИЮ")
                        }
                    }
                    Text("RTMP-профили сохраняются локально. Ключ скрыт на экране, но пока не зашифрован. Реальное подключение к серверу и отправка видеопотока будут подключены вместе с RTMP-движком.", color = Color.Gray, fontSize = 12.sp)
                }
                item {
                    Text(status, color = MaterialTheme.colorScheme.secondary)
                    Text("Nova Tech • MBSA 0.1.0", color = Color.Gray, fontSize = 12.sp)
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
