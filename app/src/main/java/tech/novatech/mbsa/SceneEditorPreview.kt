package tech.novatech.mbsa

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Touch editor for the TV scene. Coordinates are normalized and are passed unchanged
 * to BroadcastActivity so the editor and encoded composition use the same values.
 */
@Composable
fun SceneEditorPreview(
    mediaCount: Int,
    aspectRatio: Float = 16f / 9f,
    mediaUris: List<String>,
    caption: String,
    mediaScale: Float,
    mediaX: Float,
    mediaY: Float,
    captionX: Float,
    captionY: Float,
    onMediaMove: (Float, Float) -> Unit,
    onMediaScale: (Float) -> Unit,
    onCaptionMove: (Float, Float) -> Unit
) {
    val context = LocalContext.current
    val firstMedia = mediaUris.firstOrNull()
    val previewBitmap by produceState<Bitmap?>(initialValue = null, firstMedia) {
        value = withContext(Dispatchers.IO) {
            firstMedia?.let { raw ->
                runCatching {
                    val uri = Uri.parse(raw)
                    if (context.contentResolver.getType(uri).orEmpty().startsWith("video/")) {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(context, uri)
                            retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        } finally {
                            retriever.release()
                        }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    }
                }.getOrNull()
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("ПРЕДПРОСМОТР СЦЕНЫ • КАДР МЕДИА", color = Color(0xFF73D7C2), fontWeight = FontWeight.Bold)
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth()
                .aspectRatio(aspectRatio.coerceIn(0.45f, 2.2f))
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF080A10))
                .border(1.dp, Color(0xFF55516F), RoundedCornerShape(14.dp))
        ) {
            val canvasWidth = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val canvasHeight = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(Color(0xFF080A10)),
                contentAlignment = Alignment.Center
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap!!.asImageBitmap(),
                        contentDescription = "предпросмотр выбранного медиа",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (mediaCount > 0) "МЕДИА • $mediaCount" else "МЕДИАФАЙЛ НЕ ВЫБРАН",
                            color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (caption.isNotBlank()) {
                Box(
                    modifier = Modifier.offset {
                        IntOffset(
                            (captionX.coerceIn(0f, 0.92f) * canvasWidth).roundToInt(),
                            (captionY.coerceIn(0f, 0.88f) * canvasHeight).roundToInt()
                        )
                    }
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xDD080A10))
                        .border(1.dp, Color(0xFF73D7C2), RoundedCornerShape(6.dp))
                        .pointerInput(canvasWidth, canvasHeight, captionX, captionY) {
                            var currentX = captionX
                            var currentY = captionY
                            detectDragGestures { change, drag ->
                                change.consume()
                                currentX = (currentX + drag.x / canvasWidth).coerceIn(0f, 0.92f)
                                currentY = (currentY + drag.y / canvasHeight).coerceIn(0f, 0.88f)
                                onCaptionMove(currentX, currentY)
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(caption.take(60), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(if (aspectRatio < 1f) "9:16" else "16:9", modifier = Modifier.align(Alignment.TopEnd).padding(7.dp),
                color = Color.LightGray, fontSize = 9.sp)
        }
        Text("показывается изображение или первый кадр видео; это ещё не живой видеомонитор.",
            color = Color.Gray, fontSize = 11.sp)
    }
}
