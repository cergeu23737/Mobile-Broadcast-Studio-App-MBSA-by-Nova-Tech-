package tech.novatech.mbsa

import android.content.Context
import android.net.Uri
import com.pedro.encoder.Frame
import com.pedro.encoder.input.audio.GetMicrophoneData
import com.pedro.encoder.input.sources.audio.AudioFileSource
import com.pedro.encoder.input.sources.audio.AudioSource
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * Mixes compatible audio tracks from TV scene media.
 * The first audio-bearing source is the timing master.
 */
class MultiTrackAudioSource(
    context: Context,
    tracks: List<Pair<Uri, Float>>,
    masterVolume: Float = 1f
) : AudioSource() {
    private data class PcmFrame(val bytes: ByteArray, val timestampUs: Long)

    private val sources = tracks.map { (uri, _) -> AudioFileSource(context, uri, true) }
    private val gains = AtomicIntegerArray(tracks.map { (_, volume) -> java.lang.Float.floatToIntBits(volume.coerceIn(0f, 1.5f)) }.toIntArray())
    @Volatile private var masterGain = masterVolume.coerceIn(0f, 1.5f)
    private val latestFrames = arrayOfNulls<PcmFrame>(sources.size)
    private val lock = Any()
    @Volatile private var running = false
    @Volatile private var muted = false

    override fun create(sampleRate: Int, isStereo: Boolean, echoCanceler: Boolean, noiseSuppressor: Boolean): Boolean {
        return sources.all { it.init(sampleRate, isStereo, echoCanceler, noiseSuppressor) }
    }

    override fun start(getMicrophoneData: GetMicrophoneData) {
        this.getMicrophoneData = getMicrophoneData
        if (running) return
        running = true
        sources.forEachIndexed { index, source ->
            source.start(object : GetMicrophoneData {
                override fun inputPCMData(frame: Frame) {
                    val offset = frame.offset.coerceAtLeast(0)
                    val size = frame.size.coerceAtMost(frame.buffer.size - offset).coerceAtLeast(0)
                    if (size == 0) return
                    val pcm = frame.buffer.copyOfRange(offset, offset + size)
                    val snapshot = synchronized(lock) {
                        latestFrames[index] = PcmFrame(pcm, frame.timeStamp)
                        latestFrames.map { it }
                    }
                    if (index == 0 && running) emitMixed(pcm, frame.timeStamp, snapshot)
                }
            })
        }
    }

    private fun emitMixed(master: ByteArray, timestampUs: Long, snapshot: List<PcmFrame?>) {
        val output = ByteArray(master.size)
        if (muted) {
            getMicrophoneData?.inputPCMData(Frame(output, 0, output.size, timestampUs))
            return
        }
        val sampleCount = master.size / 2
        for (sample in 0 until sampleCount) {
            val byteIndex = sample * 2
            var mixed = 0f
            for (trackIndex in sources.indices) {
                val pcm = if (trackIndex == 0) master else {
                    val candidate = snapshot.getOrNull(trackIndex) ?: continue
                    if (abs(candidate.timestampUs - timestampUs) > 300_000L) continue
                    candidate.bytes
                }
                if (byteIndex + 1 >= pcm.size) continue
                val value = ((pcm[byteIndex].toInt() and 0xFF) or (pcm[byteIndex + 1].toInt() shl 8)).toShort().toInt()
                mixed += value * java.lang.Float.intBitsToFloat(gains.get(trackIndex)) * masterGain
            }
            val clipped = mixed.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output[byteIndex] = (clipped and 0xFF).toByte()
            output[byteIndex + 1] = ((clipped shr 8) and 0xFF).toByte()
        }
        getMicrophoneData?.inputPCMData(Frame(output, 0, output.size, timestampUs))
    }

    override fun stop() {
        running = false
        getMicrophoneData = null
        sources.forEach { runCatching { it.stop() } }
        synchronized(lock) { latestFrames.fill(null) }
    }

    override fun isRunning(): Boolean = running

    fun setMasterGain(value: Float) { masterGain = value.coerceIn(0f, 1.5f) }
    fun setTrackGain(index: Int, value: Float) {
        if (index in 0 until gains.length()) gains.set(index, java.lang.Float.floatToIntBits(value.coerceIn(0f, 1.5f)))
    }
    fun masterGain(): Float = masterGain
    fun trackCount(): Int = sources.size
    fun trackGain(index: Int): Float = if (index in 0 until gains.length()) java.lang.Float.intBitsToFloat(gains.get(index)) else 1f

    fun mute() { muted = true }
    fun unMute() { muted = false }
    fun isMuted(): Boolean = muted

    override fun release() {
        sources.forEach { runCatching { it.release() } }
    }
}
