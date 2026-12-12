package tech.novatech.mbsa

import android.graphics.SurfaceTexture
import android.view.Surface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import com.pedro.encoder.input.sources.OrientationConfig
import com.pedro.encoder.input.sources.video.VideoSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.concurrent.thread

/**
 * Combines a primary source (screen or media) with a live camera picture-in-picture.
 * The two source SurfaceTextures are composited into the encoder SurfaceTexture using GLES.
 */
class CompositeVideoSource(
    private val primary: VideoSource,
    private val camera: VideoSource? = null,
    private val caption: VideoSource? = null,
    private val primaryScale: Float = 1f,
    private val primaryAspectRatio: Float = 16f / 9f,
    private val primaryOffsetX: Float = 0f,
    private val primaryOffsetY: Float = 0f,
    private val cameraOffsetX: Float = 0.68f,
    private val cameraOffsetY: Float = 0.06f,
    private val cameraScale: Float = 1f,
    private val extraLayers: List<VideoSource> = emptyList(),
    private val extraLayerTransforms: List<LayerTransform> = emptyList()
) : VideoSource() {
    @Volatile private var running = false
    private var renderThread: Thread? = null
    private var outputSurface: Surface? = null
    private var primaryTexture: SurfaceTexture? = null
    private var cameraTexture: SurfaceTexture? = null
    private var captionTexture: SurfaceTexture? = null
    private val extraTextures = mutableListOf<SurfaceTexture>()
    private val extraTextureIds = mutableListOf<Int>()
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var primaryTexId = 0
    private var cameraTexId = 0
    private var captionTexId = 0
    private var positionHandle = 0
    private var texCoordHandle = 0
    private var matrixHandle = 0
    private var samplerHandle = 0
    private val matrix = FloatArray(16)
    private val vertices = floatBuffer(floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f))
    private val texCoords = floatBuffer(floatArrayOf(0f,1f, 1f,1f, 0f,0f, 1f,0f))

    override fun create(width: Int, height: Int, fps: Int, rotation: Int): Boolean {
        val primaryOk = primary.init(width, height, fps, rotation)
        val cameraOk = camera?.init(width, height, fps, rotation) ?: true
        val captionOk = caption?.init(width, height, fps, rotation) ?: true
        val extraOk = extraLayers.map { it.init(width, height, fps, rotation) }.all { it }
        return primaryOk && cameraOk && captionOk && extraOk
    }

    override fun start(surfaceTexture: SurfaceTexture) {
        this.surfaceTexture = surfaceTexture
        if (running) return
        surfaceTexture.setDefaultBufferSize(width, height)
        initEgl(surfaceTexture)
        primaryTexId = createExternalTexture()
        cameraTexId = if (camera != null) createExternalTexture() else 0
        captionTexId = if (caption != null) createExternalTexture() else 0
        extraTextureIds.clear()
        extraTextures.clear()
        extraLayers.forEach {
            extraTextureIds += createExternalTexture()
            extraTextures += SurfaceTexture(extraTextureIds.last()).apply { setDefaultBufferSize(width, height) }
        }
        primaryTexture = SurfaceTexture(primaryTexId).apply { setDefaultBufferSize(width, height) }
        cameraTexture = if (camera != null) SurfaceTexture(cameraTexId).apply { setDefaultBufferSize(width, height) } else null
        captionTexture = if (caption != null) SurfaceTexture(captionTexId).apply { setDefaultBufferSize(width, height) } else null
        primary.start(primaryTexture!!)
        camera?.start(cameraTexture!!)
        caption?.start(captionTexture!!)
        extraLayers.forEachIndexed { index, source -> source.start(extraTextures[index]) }
        // EGL contexts are thread-affine: release it here before the render thread takes ownership.
        EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        running = true
        renderThread = thread(name = "MBSA-Scene-Compositor") {
            val frameNs = 1_000_000_000L / fps.coerceAtLeast(1)
            while (running) {
                val started = System.nanoTime()
                try {
                    EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                    primaryTexture?.updateTexImage()
                    cameraTexture?.updateTexImage()
                    captionTexture?.updateTexImage()
                    extraTextures.forEach { it.updateTexImage() }
                    GLES20.glViewport(0, 0, width, height)
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    // Fit the source inside the output canvas. The cleared canvas remains black,
                    // producing natural letterbox/pillarbox bars without cropping the media.
                    val outputAspect = width.toFloat() / height.coerceAtLeast(1)
                    val sourceAspect = primaryAspectRatio.takeIf { it.isFinite() && it > 0.01f } ?: outputAspect
                    val fitWidth: Float
                    val fitHeight: Float
                    if (sourceAspect > outputAspect) {
                        fitWidth = width.toFloat()
                        fitHeight = width / sourceAspect
                    } else {
                        fitHeight = height.toFloat()
                        fitWidth = height * sourceAspect
                    }
                    val scale = primaryScale.coerceIn(0.5f, 2.5f)
                    val scaledWidth = (fitWidth * scale).toInt().coerceAtLeast(1)
                    val scaledHeight = (fitHeight * scale).toInt().coerceAtLeast(1)
                    val left = (width - scaledWidth) / 2 + (primaryOffsetX.coerceIn(-0.75f, 0.75f) * width).toInt()
                    val bottom = (height - scaledHeight) / 2 - (primaryOffsetY.coerceIn(-0.75f, 0.75f) * height).toInt()
                    GLES20.glViewport(left, bottom, scaledWidth, scaledHeight)
                    drawTexture(primaryTexId, primaryTexture)
                    // Secondary media sources appear as compact 16:9 tiles across the upper area.
                    // The first selected source remains the full-frame background.
                    extraTextures.forEachIndexed { index, texture ->
                        val transform = extraLayerTransforms.getOrNull(index) ?: LayerTransform()
                        val scale = transform.scale.coerceIn(0.5f, 2.5f)
                        val baseWidth = (width * 0.24f).toInt().coerceAtLeast(1)
                        val baseHeight = (baseWidth * 9f / 16f).toInt().coerceAtLeast(1)
                        val tileWidth = (baseWidth * scale).toInt().coerceIn(1, width)
                        val tileHeight = (baseHeight * scale).toInt().coerceIn(1, height)
                        val column = index % 3
                        val row = index / 3
                        val gap = (width * 0.025f).toInt()
                        val baseLeft = gap + column * (baseWidth + gap)
                        val baseTop = gap + row * (baseHeight + gap)
                        val tileLeft = (baseLeft + (transform.x.coerceIn(-0.5f, 0.5f) * width).toInt())
                            .coerceIn(0, width - tileWidth)
                        val baseBottom = height - baseTop - baseHeight
                        val tileBottom = (baseBottom + (transform.y.coerceIn(-0.5f, 0.5f) * height).toInt())
                            .coerceIn(0, height - tileHeight)
                        GLES20.glViewport(tileLeft, tileBottom, tileWidth, tileHeight)
                        drawTexture(extraTextureIds[index], texture)
                    }
                    // Camera PiP: lower-right corner, with a small margin.
                    if (cameraTexture != null) {
                        val pipWidth = (width * 0.28f * cameraScale.coerceIn(0.5f, 1.5f)).toInt().coerceAtLeast(1)
                        val pipHeight = (pipWidth * 9f / 16f).toInt().coerceAtLeast(1)
                        val pipLeft = (cameraOffsetX.coerceIn(0f, 0.72f) * width).toInt().coerceIn(0, width - pipWidth)
                        val pipBottom = (cameraOffsetY.coerceIn(0f, 0.72f) * height).toInt().coerceIn(0, height - pipHeight)
                        GLES20.glViewport(pipLeft, pipBottom, pipWidth, pipHeight)
                        drawTexture(cameraTexId, cameraTexture)
                    }
                    if (captionTexture != null) {
                        GLES20.glViewport(0, 0, width, height)
                        GLES20.glEnable(GLES20.GL_BLEND)
                        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                        drawTexture(captionTexId, captionTexture)
                        GLES20.glDisable(GLES20.GL_BLEND)
                    }
                    EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                } catch (_: Exception) {
                }
                val remaining = frameNs - (System.nanoTime() - started)
                if (remaining > 0) {
                    try { Thread.sleep(remaining / 1_000_000L, (remaining % 1_000_000L).toInt()) }
                    catch (_: InterruptedException) { break }
                }
            }
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
        }
    }

    private fun drawTexture(textureId: Int, texture: SurfaceTexture?) {
        if (texture == null) return
        texture.getTransformMatrix(matrix)
        GLES20.glUseProgram(program)
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, vertices)
        texCoords.position(0)
        GLES20.glEnableVertexAttribArray(texCoordHandle)
        GLES20.glVertexAttribPointer(texCoordHandle, 2, GLES20.GL_FLOAT, false, 0, texCoords)
        GLES20.glUniformMatrix4fv(matrixHandle, 1, false, matrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(samplerHandle, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(texCoordHandle)
    }

    private fun initEgl(output: SurfaceTexture) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val versions = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, versions, 0, versions, 1)) { "EGL initialization failed" }
        val configAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, configAttrs, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "No EGL config"
        }
        val contextAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttrs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "EGL context creation failed" }
        outputSurface = Surface(output)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], outputSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "EGL output surface creation failed" }
        check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "EGL context unavailable" }
        val vertex = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
              gl_Position = aPosition;
              vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """.trimIndent()
        val fragment = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() { gl_FragColor = texture2D(sTexture, vTexCoord); }
        """.trimIndent()
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs); GLES20.glAttachShader(it, fs); GLES20.glLinkProgram(it)
            val linked = IntArray(1); GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(it) }
        }
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        texCoordHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
        matrixHandle = GLES20.glGetUniformLocation(program, "uTexMatrix")
        samplerHandle = GLES20.glGetUniformLocation(program, "sTexture")
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    private fun createExternalTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    override fun stop() {
        running = false
        renderThread?.interrupt()
        runCatching { renderThread?.join(1000) }
        renderThread = null
        runCatching { primary.stop() }
        runCatching { camera?.stop() }
        runCatching { caption?.stop() }
        extraLayers.forEach { runCatching { it.stop() } }
        primaryTexture?.release(); primaryTexture = null
        cameraTexture?.release(); cameraTexture = null
        captionTexture?.release(); captionTexture = null
        extraTextures.forEach { runCatching { it.release() } }
        extraTextures.clear()
        extraTextureIds.clear()
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
        outputSurface?.release(); outputSurface = null
    }

    override fun release() {
        runCatching { primary.release() }
        runCatching { camera?.release() }
        runCatching { caption?.release() }
        extraLayers.forEach { runCatching { it.release() } }
    }

    fun switchCamera() { (camera as? com.pedro.encoder.input.sources.video.Camera2Source)?.switchCamera() }

    override fun isRunning(): Boolean = running

    override fun getOrientationConfig(): OrientationConfig = primary.getOrientationConfig()

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values).position(0) }
}
