package com.graden.editor

import android.annotation.SuppressLint
import android.content.Context
import kotlin.math.abs
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared state of the graded preview. Each picture draws on a GL thread of its own (see [GlCore]): handing a
 * frame to the screen can wait several milliseconds, and on a shared thread that wait would hold up every other
 * layer, which shows as dropped frames and a stall at each cut.
 *
 * The view named by [scopeTag] also draws a small copy of its graded picture, read back for the scopes.
 */
object GradeGl {
    private val views = ConcurrentHashMap<String, GradedVideoView>()

    /**
     * The first thing that went wrong drawing the preview (surface, shader, draw), with the GPU's name: shown small on
     * the preview, so a screenshot from any phone says what failed there. Null while all is well.
     */
    private val problemState = androidx.compose.runtime.mutableStateOf<String?>(null)
    val problem: String? get() = problemState.value
    @Volatile var renderer = ""
    private val mainH = android.os.Handler(android.os.Looper.getMainLooper())
    internal fun report(where: String, what: String?) {
        val msg = "$where: ${what?.take(160) ?: "?"}"
        android.util.Log.e("GradePreview", "$msg ($renderer)")
        mainH.post { if (problemState.value == null) problemState.value = "$msg · ${renderer.ifEmpty { "GPU ?" }}" }
    }

    /** Which view feeds the scopes (null: none), and where the read-back pixels go: (rgba, width, height). */
    @Volatile var scopeTag: String? = null
        set(v) {
            if (field == v) return
            field = v
            v?.let { views[it] }?.redraw()
        }
    @Volatile var scopeSink: ((ByteBuffer, Int, Int) -> Unit)? = null
    internal val lastScopeAt = AtomicLong(0L)
    /** Width of the picture read back for the scopes; enough for a sharp waveform, cheap to read. */
    const val SCOPE_W = 384

    /** The view called [key], if it is on screen. */
    fun view(key: String): GradedVideoView? = views[key]

    internal fun register(v: GradedVideoView) {
        views[v.key] = v
    }

    internal fun unregister(v: GradedVideoView) {
        views.remove(v.key, v)
    }

    // ---- HDR on the phone's screen -----------------------------------------------------------------

    /** The screen shows HDR10 and the GPU can write it (set once by [probeHdr]). */
    @Volatile var hdrSupported = false
        private set
    /** The screen's peak brightness in nits, which the HDR preview rolls highlights off to. */
    @Volatile var displayPeak = 500f
        private set

    /** The views draw HDR (Rec.2100 PQ) rather than SDR. */
    @Volatile var hdrOut = false
        private set

    /**
     * Finds out once whether the preview can be HDR here: Android 14 or later (HDR windows), a screen that takes HDR10,
     * and EGL that can write a PQ surface. Only standard APIs; anywhere else the preview stays SDR.
     */
    fun probeHdr(activity: android.app.Activity) {
        if (android.os.Build.VERSION.SDK_INT < 34) return
        runCatching {
            @Suppress("DEPRECATION")
            val caps = activity.display?.hdrCapabilities ?: return
            if (android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 !in caps.supportedHdrTypes) return
            displayPeak = caps.desiredMaxLuminance.takeIf { it > 100f } ?: 500f
            val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2)
            EGL14.eglInitialize(d, v, 0, v, 1)
            hdrSupported = EGL14.eglQueryString(d, EGL14.EGL_EXTENSIONS)?.contains("EGL_EXT_gl_colorspace_bt2020_pq") == true
        }
    }

    /** Switches every view between HDR and SDR output. */
    fun setHdr(on: Boolean) {
        val want = on && hdrSupported
        if (want == hdrOut) return
        hdrOut = want
        views.values.forEach { it.redraw() }
    }

    /** The project's HDR mastering peak: the scopes measure the master, not the screen's roll-off. */
    @Volatile var masterNits = 1000f

    internal const val EGL_GL_COLORSPACE_KHR = 0x309D
    internal const val EGL_GL_COLORSPACE_BT2020_PQ_EXT = 0x3340
}

/** One GL thread and context, with the grade shader, for one view. */
private class GlCore(name: String) {
    private val thread = HandlerThread("grade-$name", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    val handler = Handler(thread.looper)
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    /** The grade shader and where its inputs are; one reads video frames, the other plain images (native frames at rest). */
    private class Prog(val id: Int) {
        val aPos = GLES20.glGetAttribLocation(id, "aPos")
        val uTex = GLES20.glGetUniformLocation(id, "uTex")
        val uRect = GLES20.glGetUniformLocation(id, "uRect")
        val uG = GLES20.glGetUniformLocation(id, "uG")
        val uOn = GLES20.glGetUniformLocation(id, "uOn")
        val uTexel = GLES20.glGetUniformLocation(id, "uTexel")
        val uSrc = GLES20.glGetUniformLocation(id, "uSrc")
        val uL = GLES20.glGetUniformLocation(id, "uL")
        val uTime = GLES20.glGetUniformLocation(id, "uTime")
    }
    // Null until the grade programs are made (see ShaderCache.warmUp); meanwhile pictures are drawn plain.
    private var video: Prog? = null
    private var image: Prog? = null
    private var seenGeneration = -1
    private lateinit var quad: FloatBuffer
    private val looks = GradeTextures()
    private val extras = FrameExtras()
    private var copyOes = 0
    private var copy2d = 0
    /** The stamp of the newest frame kept in history, and the layers the last picture was drawn with (for the scopes). */
    private var histNs = Long.MIN_VALUE
    private var drawnLayers: FloatArray? = null
    private var glowReady = false
    private var keepFrames = 0
    private var fbo = 0
    private var fboTex = 0
    private var fboW = 0
    private var fboH = 0
    private var readBuf: ByteBuffer? = null

    init {
        handler.post(::setUp)
    }

    private fun setUp() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        EGL14.eglInitialize(display, v, 0, v, 1)
        fun choose(bits: Int, alpha: Int): EGLConfig? {
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, bits, EGL14.EGL_GREEN_SIZE, bits, EGL14.EGL_BLUE_SIZE, bits, EGL14.EGL_ALPHA_SIZE, alpha,
                EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(8)
            val n = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, configs.size, n, 0)) return null
            // The first with exactly these sizes (the list can put bigger formats first).
            return (0 until n[0]).mapNotNull { configs[it] }.firstOrNull { c ->
                val r = IntArray(1)
                EGL14.eglGetConfigAttrib(display, c, EGL14.EGL_RED_SIZE, r, 0)
                r[0] == bits
            }
        }
        // Where the screen can show HDR, 10 bits a channel, so the same surface can be SDR or HDR.
        config = (if (GradeGl.hdrSupported) choose(10, 2)?.also { tenBit = true } else null) ?: choose(8, 8)
        // OpenGL ES 3 (the grade shader itself is ES 2), so compiled programs can be saved and loaded back.
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        pbuffer = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        // The grade programs, when they are made already; picked up later otherwise (see [graded]).
        graded()
        copyOes = ShaderCache.program(GradeShader.VERTEX, FrameExtras.COPY_OES)
        copy2d = ShaderCache.program(GradeShader.VERTEX, FrameExtras.COPY_2D)
        // On ANGLE (Vulkan underneath: Samsung's Xclipse GPUs, among others) the full grade shader reading a video frame
        // directly fails to build its pipeline and draws nothing (black preview). There, each frame is first copied
        // into a plain texture by a tiny shader and graded from that, as pictures are.
        viaCopy = GLES20.glGetString(GLES20.GL_RENDERER)?.contains("ANGLE", ignoreCase = true) == true
        GradeGl.renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: ""
        quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
    }


    /** Whether this context's surfaces are 10-bit (needed for HDR). */
    var tenBit = false
        private set

    /** A surface on the view's texture: Rec.2100 PQ when [hdr] (and possible here), else plain SDR. */
    fun windowSurface(st: SurfaceTexture, hdr: Boolean): EGLSurface {
        if (hdr && tenBit) {
            val s = EGL14.eglCreateWindowSurface(display, config, st, intArrayOf(GradeGl.EGL_GL_COLORSPACE_KHR, GradeGl.EGL_GL_COLORSPACE_BT2020_PQ_EXT, EGL14.EGL_NONE), 0)
            if (s != null && s != EGL14.EGL_NO_SURFACE) return s
        }
        val s = EGL14.eglCreateWindowSurface(display, config, st, intArrayOf(EGL14.EGL_NONE), 0)
        if (s == null || s == EGL14.EGL_NO_SURFACE) GradeGl.report("surface", "eglCreateWindowSurface 0x" + Integer.toHexString(EGL14.eglGetError()))
        return s
    }

    /** Replaces [old] with a new surface on [st] (to switch between SDR and HDR). Runs on the thread. */
    fun replaceSurface(old: EGLSurface, st: SurfaceTexture, hdr: Boolean): EGLSurface {
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        EGL14.eglDestroySurface(display, old)
        return windowSurface(st, hdr)
    }

    fun newOesTexture(): Int {
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return t[0]
    }

    /** Takes everything down and ends the thread. Runs on the thread. */
    fun release(surface: EGLSurface?, tex: Int) {
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        if (tex != 0) GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        looks.release()
        extras.release()
        cinemaGl?.release()
        if (fbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
        }
        if (copyFbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(copyFbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(copyTex), 0)
        }
        surface?.let { EGL14.eglDestroySurface(display, it) }
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, pbuffer)
        SatCompTable.forget(context)
        EGL14.eglDestroyContext(display, context)
        thread.quitSafely()
    }

    private var fbW = 1
    private var fbH = 1
    private var cinemaGl: CinemaGl? = null
    /** The stabilisation for the picture being drawn (null: none), and how its edges are filled. */
    private var stabTrack: StabTrack? = null
    private var stabIndex = -1
    private val stabBuf = FloatArray(9)
    private val stabGl = StabGl()

    /** Video frames go through [frameCopy] first (see where it is set). */
    private var viaCopy = false
    private var emptyReads = 0
    private var copyFbo = 0
    private var copyTex = 0
    private var copyW = 0
    private var copyH = 0

    /**
     * Copies video frame [tex] (an external texture, placed by [texM]) into a plain texture of [w] × [h] and returns it,
     * upright as the grade reads it. Leaves the frame buffer that was bound.
     */
    private fun frameCopy(tex: Int, texM: FloatArray, w: Int, h: Int): Int {
        val prev = IntArray(1).also { GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, it, 0) }[0]
        val vp = IntArray(4).also { GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, it, 0) }
        if (copyFbo == 0 || copyW != w || copyH != h) {
            if (copyFbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(copyFbo), 0); GLES20.glDeleteTextures(1, intArrayOf(copyTex), 0) }
            copyTex = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, copyTex)
            android.opengl.GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, android.opengl.GLES30.GL_RGBA16F, w, h)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            copyFbo = IntArray(1).also { GLES20.glGenFramebuffers(1, it, 0) }[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, copyFbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, copyTex, 0)
            copyW = w; copyH = h
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, copyFbo)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUseProgram(copyOes)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(copyOes, "uSrc"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(copyOes, "uTex"), 1, false, texM, 0)
        GLES20.glUniform4fv(GLES20.glGetUniformLocation(copyOes, "uRect"), 1, FULL, 0)
        val a = GLES20.glGetAttribLocation(copyOes, "aPos")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prev)
        GLES20.glViewport(vp[0], vp[1], vp[2], vp[3])
        return copyTex
    }

    private fun drawQuad(tex: Int, texM: FloatArray, rect: FloatArray, grade: FloatArray?, texelX: Float, texelY: Float, still: Boolean = false, cm: FloatArray = CM_OFF, look: Grade? = null, layers: FloatArray? = null) {
        if (!still && viaCopy) {
            val w = (1f / texelX).toInt().coerceIn(1, 4096)
            val h = (1f / texelY).toInt().coerceIn(1, 4096)
            return drawQuad(frameCopy(tex, texM, w, h), IDENTITY_M, rect, grade, texelX, texelY, true, cm, look, layers)
        }
        val p = (if (still) image else video) ?: return drawPlain(tex, texM, rect, still)
        GLES20.glUseProgram(p.id)
        looks.bind(p.id, if (grade != null) look else null)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(if (still) GLES20.GL_TEXTURE_2D else GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(p.uSrc, 0)
        GLES20.glUniformMatrix4fv(p.uTex, 1, false, texM, 0)
        GLES20.glUniform4fv(p.uRect, 1, rect, 0)
        GLES20.glUniform1f(p.uOn, if (grade != null) 1f else 0f)
        if (grade != null) GLES20.glUniform4fv(p.uG, 9, grade, 0)
        GLES20.glUniform2f(p.uTexel, texelX, texelY)
        ColorPipe.set(p.id, cm)
        stabGl.set(p.id, stabTrack, stabIndex, stabBuf)
        GLES20.glUniform4fv(p.uL, LayerPack.SIZE, layers ?: LayerPack.PREVIEW_NONE, 0)
        GLES20.glUniform1f(p.uTime, (SystemClock.uptimeMillis() % 100_000L) / 1000f)
        extras.bindGlow(p.id, glowReady, fbW, fbH)
        extras.bindHistory(p.id, keepFrames)
        GLES20.glEnableVertexAttribArray(p.aPos)
        GLES20.glVertexAttribPointer(p.aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** True when the grade programs are here; looks for them again only when new ones have been made. */
    private fun graded(): Boolean {
        if (video != null && image != null) return true
        val g = ShaderCache.generation
        if (g == seenGeneration) return false
        seenGeneration = g
        if (video == null) ShaderCache.cached(GradeShader.VERTEX, GradeShader.FRAGMENT).takeIf { it != 0 }?.let { video = Prog(it) }
        if (image == null) ShaderCache.cached(GradeShader.VERTEX, GradeShader.IMAGE_FRAGMENT).takeIf { it != 0 }?.let { image = Prog(it) }
        if (video == null || image == null) { if (ShaderCache.ready) ShaderCache.need(); return false }
        return true
    }

    /** The picture as it is, placed where it goes: shown only until the grade programs are ready. */
    private fun drawPlain(tex: Int, texM: FloatArray, rect: FloatArray, still: Boolean) {
        val p = if (still) copy2d else copyOes
        GLES20.glUseProgram(p)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(if (still) GLES20.GL_TEXTURE_2D else GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uSrc"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "uTex"), 1, false, texM, 0)
        GLES20.glUniform4fv(GLES20.glGetUniformLocation(p, "uRect"), 1, rect, 0)
        val a = GLES20.glGetAttribLocation(p, "aPos")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /**
     * Puts [bmp] into image texture [tex] (made if 0) and returns it. The whole picture is the texture, at its own size:
     * nothing in between can crop, letterbox or rescale it.
     */
    fun uploadStill(tex: Int, bmp: android.graphics.Bitmap): Int {
        EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
        val t = if (tex != 0) tex else IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        return t
    }

    /** Draws the view: its last frame, graded, placed by its fit/fill rule; then the scope copy if it feeds the scopes. */
    fun draw(v: GradedVideoView, surface: EGLSurface, tex: Int, texM: FloatArray, w: Int, h: Int, hasFrame: Boolean) {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            GradeGl.report("surface", "eglMakeCurrent 0x" + Integer.toHexString(EGL14.eglGetError()))
            return
        }
        graded()
        EGL14.eglSwapInterval(display, 0)
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val grade = v.gradeUniforms
        val still = v.shownStill
        // What this grade needs besides the frame: the blurred copy (halation, bloom, deflicker) and earlier frames.
        val look = v.look
        var layers = v.layers
        val needGlow = look != null && layers != null && (look.film.glows || look.deflicker.on) && (still != 0 || hasFrame)
        keepFrames = if (still == 0 && layers != null) look?.noise?.history ?: 0 else 0
        val ns = v.lastFrameNs
        val st = v.stab
        val stUs = if (st != null && (still != 0 || hasFrame)) v.stabClock?.invoke(ns) else null
        stabIndex = if (st != null && stUs != null) st.at(stUs, stabBuf) else -1
        stabTrack = st
        // A jump in time (a seek, a cut) means the kept frames no longer belong to this picture.
        if (keepFrames > 0 && (ns < histNs || ns - histNs > 120_000_000L)) extras.resetHistory()
        if (keepFrames == 0) extras.resetHistory()
        glowReady = false
        // Cinema: the lens goes on the frame first, and the grade reads its result like any other frame.
        var lensed = 0
        val cine = v.cinema?.takeIf { still != 0 || hasFrame }
        if (cine != null) {
            val rect = v.placement(w, h)
            val cw = ((rect[2] - rect[0]) / 2f * w).toInt().coerceAtLeast(8)
            val ch = ((rect[3] - rect[1]) / 2f * h).toInt().coerceAtLeast(8)
            val us = v.stabClock?.invoke(ns) ?: v.dofUs
            v.dofUs = us
            CinemaGl.redraw = { v.redraw() }
            CinemaGl.settle = { v.removeCallbacks(v.dofSettle); v.postDelayed(v.dofSettle, 200L) }
            val frame = if (still != 0) still else frameCopy(tex, texM, cw, ch)
            val r = runCatching { (cinemaGl ?: CinemaGl(v.context.applicationContext).also { cinemaGl = it }).render(frame, cw, ch, still != 0, cine, us, false, CinemaGl.view) }
                .onFailure { android.util.Log.w("Cinema", "frame not drawn", it) }.getOrDefault(frame)
            if (r != frame || still == 0) lensed = r
        }
        val dofM = if (still != 0) FLIP_Y else IDENTITY_M
        if (needGlow) {
            val rect = v.placement(w, h)
            val gl = layers!!.copyOf()
            gl[70 * 4 + 2] = -1f
            gl[70 * 4 + 3] = 1f
            fbW = w; fbH = h
            extras.glowBegin(w, h)
            val pw = (rect[2] - rect[0]) / 2f * w
            val ph = (rect[3] - rect[1]) / 2f * h
            if (lensed != 0) drawQuad(lensed, dofM, rect, grade, 1f / pw.coerceAtLeast(1f), 1f / ph.coerceAtLeast(1f), still = true, cm = v.cmUniforms, look = look, layers = gl)
            else if (still != 0) drawQuad(still, FLIP_Y, rect, grade, 1f / pw.coerceAtLeast(1f), 1f / ph.coerceAtLeast(1f), still = true, cm = v.cmUniforms, look = look, layers = gl)
            else drawQuad(tex, texM, rect, grade, 1f / pw.coerceAtLeast(1f), 1f / ph.coerceAtLeast(1f), cm = v.cmUniforms, look = look, layers = gl)
            extras.glowEnd()
            layers = layers.copyOf()
            if (look!!.deflicker.on) layers[5 * 4] = extras.deflickerGain(extras.mean(), look.deflicker.strength, look.deflicker.speed)
            else extras.resetDeflicker()
            layers[68 * 4 + 3] = 1f
            glowReady = true
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, w, h)
        }
        drawnLayers = layers
        fbW = w; fbH = h
        if (lensed != 0) {
            val rect = v.placement(w, h)
            val pw = (rect[2] - rect[0]) / 2f * w
            val ph = (rect[3] - rect[1]) / 2f * h
            drawQuad(lensed, dofM, rect, grade, 1f / pw.coerceAtLeast(1f), 1f / ph.coerceAtLeast(1f), still = true, cm = v.cmUniforms, look = v.look, layers = layers)
        } else if (still != 0) {
            // A native frame at rest: the image texture, upright (bitmap rows run top to bottom).
            val rect = v.placement(w, h)
            val pw = (rect[2] - rect[0]) / 2f * w
            val ph = (rect[3] - rect[1]) / 2f * h
            drawQuad(still, FLIP_Y, rect, grade, 1f / pw.coerceAtLeast(1f), 1f / ph.coerceAtLeast(1f), still = true, cm = v.cmUniforms, look = v.look, layers = layers)
        } else if (hasFrame) {
            val rect = v.placement(w, h)
            val pw = (rect[2] - rect[0]) / 2f * w
            val ph = (rect[3] - rect[1]) / 2f * h
            drawQuad(tex, texM, rect, grade, 1f / pw.coerceAtLeast(1f), 1f / ph.coerceAtLeast(1f), cm = v.cmUniforms, look = v.look, layers = layers)
        }
        // The frame just shown joins the history, as read in, for the next frames' noise reduction and motion blur.
        if (keepFrames > 0 && hasFrame && still == 0 && ns != histNs) {
            extras.pushBegin(w, h, keepFrames)
            GLES20.glUseProgram(copyOes)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(copyOes, "uSrc"), 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(copyOes, "uTex"), 1, false, texM, 0)
            GLES20.glUniform4fv(GLES20.glGetUniformLocation(copyOes, "uRect"), 1, FULL, 0)
            val a = GLES20.glGetAttribLocation(copyOes, "aPos")
            GLES20.glEnableVertexAttribArray(a)
            GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, w, h)
            histNs = ns
        }
        GLES20.glGetError().let { e -> if (e != GLES20.GL_NO_ERROR) GradeGl.report("draw", "GL error 0x" + Integer.toHexString(e) + if (viaCopy) " (copy)" else "") }
        val t0 = System.nanoTime()
        if (!EGL14.eglSwapBuffers(display, surface)) GradeGl.report("swap", "eglSwapBuffers 0x" + Integer.toHexString(EGL14.eglGetError()))
        val t1 = System.nanoTime()
        if ((t1 - t0) > 6_000_000L) android.util.Log.w("GradeProbe", "slow swap ${v.key} ${(t1 - t0) / 1_000_000}ms")
        if ((hasFrame || still != 0) && v.key == GradeGl.scopeTag) scopeCopy(v, tex, texM)
    }

    private fun scopeCopy(v: GradedVideoView, tex: Int, texM: FloatArray) {
        val sink = GradeGl.scopeSink ?: return
        val now = SystemClock.uptimeMillis()
        if (now - GradeGl.lastScopeAt.get() < 30) {
            // Too soon after the last one; make sure the latest picture still reaches the scopes.
            handler.removeCallbacks(v.lateScope)
            handler.postDelayed(v.lateScope, 34)
            return
        }
        GradeGl.lastScopeAt.set(now)
        val aspect = v.contentAspect.takeIf { it > 0f } ?: 16f / 9f
        val w = GradeGl.SCOPE_W
        val h = (w / aspect).toInt().coerceIn(32, 512)
        if (fbo == 0 || fboW != w || fboH != h) {
            if (fbo != 0) {
                GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
            }
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            fboTex = t[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            val f = IntArray(1)
            GLES20.glGenFramebuffers(1, f, 0)
            fbo = f[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0)
            fboW = w
            fboH = h
            readBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
        val still = v.shownStill
        // In HDR the scopes read the signal as the master has it (its own peak), not rolled off for this screen.
        val x = ColorSpaces.XF_SIZE
        val cm = v.cmUniforms.let { c -> if (c[x + 2] == ColorSpaces.PQG.code.toFloat()) c.copyOf().also { it[x + 5] = maxOf(it[x + 5], GradeGl.masterNits / 203f) } else c }
        fbW = w; fbH = h
        if (still != 0) drawQuad(still, FLIP_Y, FULL, v.gradeUniforms, 1f / w, 1f / h, still = true, cm = cm, look = v.look, layers = drawnLayers ?: v.layers)
        else drawQuad(tex, texM, FULL, v.gradeUniforms, 1f / w, 1f / h, cm = cm, look = v.look, layers = drawnLayers ?: v.layers)
        val buf = readBuf!!
        buf.position(0)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        // The grade draws an opaque picture: one that comes back with nothing in it means the grade program drew
        // nothing on this GPU (as on ANGLE). Then frames are copied first and graded from the copy, which works there.
        if (still == 0 && !viaCopy) {
            var any = false
            var i = 3
            val n = w * h * 4
            while (i < n) { if (buf.get(i) != 0.toByte()) { any = true; break }; i += 4 * 7 }
            emptyReads = if (any) 0 else emptyReads + 1
            if (emptyReads >= 3) {
                viaCopy = true
                emptyReads = 0
                GradeGl.report("grade", "drew nothing; now grading from a copy")
                handler.post { v.redraw() }
            }
        }
        buf.position(0)
        sink(buf, w, h)
    }

    private companion object {
        val FULL = floatArrayOf(-1f, -1f, 1f, 1f)
        /** No change: a copied frame is already upright. */
        val IDENTITY_M = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        val CM_OFF = GradeCore.CM_OFF
        /** Texture transform that turns an image upright: y becomes 1 - y. */
        val FLIP_Y = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
    }
}

internal object GradeCore {
    /** Colour management off: Rec.709 all the way. */
    val CM_OFF = FloatArray(ColorPipe.SIZE).also { b ->
        for (at in intArrayOf(0, ColorSpaces.XF_SIZE)) { b[at + 8] = 1f; b[at + 12] = 1f; b[at + 16] = 1f }
    }
}

/**
 * A video picture drawn through the grade, on its own GL thread. The decoder writes into a texture of ours
 * (handed out through [onInput]); each new frame is drawn into the view at once, and because the last frame
 * stays in the texture, a changed grade redraws without decoding anything. The frame is letterboxed (fit) or
 * cropped (fill) to [contentAspect], or stretched over the view when that is 0, and the view is transparent
 * around it so the layers underneath show through.
 */
@SuppressLint("ViewConstructor")
/** Pixels one preview view may draw into when zoomed in: more on phones with more memory. */
private var detailBudgetPx = 0f
internal fun detailBudget(ctx: Context): Float {
    if (detailBudgetPx == 0f) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val gb = mi.totalMem / 1e9f
        detailBudgetPx = when { am.isLowRamDevice || gb < 4.5f -> 2.2e6f; gb < 7f -> 4e6f; else -> 6.5e6f }
    }
    return detailBudgetPx
}

class GradedVideoView(context: Context, val key: String) : TextureView(context), TextureView.SurfaceTextureListener {
    init { ShaderCache.watch(this) }
    /** Given the decoder's surface when it is ready (true), and again just before it goes away (false). */
    var onInput: ((Surface, Boolean) -> Unit)? = null
        set(v) {
            field = v
            input?.let { v?.invoke(it, true) }
        }
    private var input: Surface? = null
    /** The input surface, as the GL thread knows it (for drawing still pictures into it). */
    @Volatile private var glInput: Surface? = null
    private var core: GlCore? = null
    // GL-thread state.
    @Volatile private var inputTexture: SurfaceTexture? = null
    private var tex = 0
    private var egl: EGLSurface? = null
    /** The view's own texture the picture is drawn into, and whether its surface is HDR right now. */
    private var outSt: SurfaceTexture? = null
    private var surfaceHdr = false
    private var w = 0
    private var h = 0
    private val texM = FloatArray(16)
    private var hasFrame = false
    private var drawPending = false
    @Volatile internal var gradeUniforms: FloatArray? = null
    /** The grade itself, for its curves and LUT. */
    @Volatile internal var look: Grade? = null
    /** Its layers, packed for the shader (see [LayerPack]). */
    @Volatile internal var layers: FloatArray? = null
    /** Colour path for this view, as [ColorPipe] packs it. */
    @Volatile internal var cmUniforms: FloatArray = GradeCore.CM_OFF
    @Volatile private var stillShown: (() -> Unit)? = null
    /** The native frame's image texture (0: none); set and used on the GL thread. */
    @Volatile internal var stillTex = 0
    /** A picture the player handed over (a picture clip), until the next video frame; GL thread. */
    private var pictureTex = 0
    private var pictureOn = false
    /** What is drawn as a still: the native frame at rest, else a picture clip's picture. */
    internal val shownStill: Int get() = if (stillTex != 0) stillTex else if (pictureOn) pictureTex else 0
    /** The stamp of the last video frame this view drew (the time the player released it for display). */
    @Volatile var lastFrameNs = 0L
        private set
    /** Stabilisation of the clip shown, and the file time (us) of the frame drawn, from its stamp (null: unknown). */
    @Volatile var stab: StabTrack? = null
    @Volatile var stabClock: ((Long) -> Long?)? = null
    /** The file time of the last frame the lens was drawn on. */
    @Volatile internal var dofUs = 0L
    /** Cinema on the clip shown, measured and resolved (null: none). Redraws when it changes. */
    @Volatile internal var cinema: CinemaRun? = null
        set(v) { if (field !== v) { field = v; redraw() } }
    internal val dofSettle = Runnable { redraw() }

    /** Sets the stabilisation; redraws when it changed. */
    fun setStab(track: StabTrack?, clock: ((Long) -> Long?)?) {
        stabClock = clock
        if (track === stab) return
        stab = track
        redraw()
    }
    @Volatile var contentAspect = 0f
        private set
    /**
     * The shape of the video frame being sent to this view now (width / height as shown; NaN: not known), set by the
     * decoder right before each frame. Drawn frames always take the shape of their own frame: when a view's clip
     * changes, frames of the old clip are still on their way for a moment, and a shape set from the clip (or applied
     * with "the next frame") drew them stretched, squeezed into a sliver or blown up at every cut.
     */
    @Volatile var frameAspect = Float.NaN
    /** The shape the clip says (setLook), used for still pictures and when frames carry none. */
    @Volatile private var lookAspect = 0f
    /** The clip's shape before the last change: frames of that clip may still be arriving. */
    @Volatile private var prevLookAspect = 0f

    /**
     * The shape to draw a frame of shape [r] (from its pixel size) in. A proxy's pixel size is off from its clip's real
     * shape by encoder rounding and padding; drawn at that, the picture grew or shrank a little whenever the view went
     * between proxy and original. So the frame's size only tells which clip it belongs to (the current one or the one
     * before), and that clip's exact shape is used.
     */
    private fun shapeOf(r: Float): Float {
        fun near(a: Float) = a > 0f && kotlin.math.abs(r - a) / a < 0.08f
        return when {
            near(lookAspect) -> lookAspect
            near(prevLookAspect) -> prevLookAspect
            else -> r
        }
    }
    @Volatile private var fill = false
    private var lastGrade: Grade? = null
    internal val lateScope = Runnable { drawNow() }

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    /** What to show: [grade] (null shows the picture as it is), the picture's shape, and fit or fill. Cheap to call often. */
    fun setLook(grade: Grade?, aspect: Float, fill: Boolean, cm: FloatArray? = null, layers: FloatArray? = null) {
        val g = grade?.takeIf { !it.isIdentity }
        val cmNow = cm ?: GradeCore.CM_OFF
        val cmChanged = !cmNow.contentEquals(cmUniforms)
        cmUniforms = cmNow
        val ly = if (g == null) null else layers
        val lyChanged = !(ly?.contentEquals(this.layers) ?: (this.layers == null))
        this.layers = ly
        if (!cmChanged && !lyChanged && g == lastGrade && aspect == lookAspect && fill == this.fill) return
        lastGrade = g
        look = g
        gradeUniforms = g?.uniforms()
        if (aspect != lookAspect) prevLookAspect = lookAspect
        lookAspect = aspect
        // Video frames bring their own shape; the clip's shape is used for pictures, and until a frame says otherwise.
        if (pictureOn || frameAspect.isNaN() || !hasFrame) contentAspect = aspect
        this.fill = fill
        redraw()
    }

    internal fun placement(vw: Int, vh: Int): FloatArray {
        val a = contentAspect
        if (a <= 0f) return floatArrayOf(-1f, -1f, 1f, 1f)
        val viewA = vw.toFloat() / vh.coerceAtLeast(1)
        val wider = a > viewA
        var sx = 1f
        var sy = 1f
        if (wider != fill) sy = viewA / a else sx = a / viewA
        return floatArrayOf(-sx, -sy, sx, sy)
    }

    /**
     * For a view with no decoder attached: puts [bmp] in as its picture. It is then drawn through the grade and placed
     * exactly like a video frame. Returns false if the view is not ready yet.
     */
    fun showStill(bmp: android.graphics.Bitmap, onShown: () -> Unit): Boolean {
        val c = core ?: return false
        if (onInput != null) return false
        c.handler.post {
            if (core !== c || egl == null) return@post
            stillTex = c.uploadStill(stillTex, bmp)
            drawNow()
            // Called back once the picture has been drawn, so whoever shows the view never shows what it had before.
            post(onShown)
        }
        return true
    }

    /**
     * A still picture played by the player: [bmp] goes into the input surface as its next frame, at the picture's own
     * size, and is drawn through the grade and placed exactly like a video frame. (The player gives pictures as
     * bitmaps, never into the video surface: without this a picture on the timeline showed as black.)
     */
    fun drawPicture(bmp: android.graphics.Bitmap) {
        // Kept until a video frame takes its place: a surface that comes (again) later draws it then.
        heldPicture = bmp
        val c = core ?: return
        c.handler.post {
            if (core !== c) return@post
            if (egl == null) return@post
            // Kept on the GPU side as a texture, never drawn into the decoder's surface: on some drivers (Exynos, through
            // ANGLE) a canvas stayed attached to that surface, so the next video never reached it and the picture
            // showed on every clip after it. The picture is dropped the moment a video frame arrives.
            runCatching {
                pictureTex = c.uploadStill(pictureTex, bmp)
                contentAspect = if (lookAspect > 0f) lookAspect else bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                pictureOn = true
                drawNow()
            }.onFailure { android.util.Log.w("GradedVideoView", "picture not drawn", it) }
        }
    }

    @Volatile private var heldPicture: android.graphics.Bitmap? = null
    /** The photo this view is to show (its file), or null while it shows video. */
    @Volatile private var photo: String? = null

    /** Shows the photo at [uri] (null: video). Read off the main thread once and kept while it is wanted; cheap to call often. */
    fun setPhoto(uri: String?) {
        if (uri == photo) return
        photo = uri
        if (uri == null) return
        Photos.load(context.applicationContext, uri) { bmp -> if (photo == uri) drawPicture(bmp) }
    }

    /** Redraws the last frame soon (coalesced), e.g. after the grade changed. */
    internal fun redraw() {
        val c = core ?: return
        c.handler.post {
            if (drawPending) return@post
            drawPending = true
            c.handler.post {
                drawPending = false
                drawNow()
            }
        }
    }

    private fun drawNow() {
        var s = egl ?: return
        val c0 = core ?: return
        // HDR switched on or off: the surface is made again in the other colour space.
        val hdrNow = GradeGl.hdrOut && c0.tenBit
        val st = outSt
        if (hdrNow != surfaceHdr && st != null) {
            s = c0.replaceSurface(s, st, hdrNow)
            egl = s
            surfaceHdr = hdrNow
        }
        core?.draw(this, s, tex, texM, w, h, hasFrame)
    }

    // ---- blend mode ---------------------------------------------------------------------------------------------
    private var blendShown = Blend.NORMAL

    /**
     * Draws this view onto what is under it (the lanes below) with blend mode [m]: the view's layer paint carries the
     * mode, and the system compositor mixes it on the GPU as it draws the preview. (Its layer must not be drawn into
     * a buffer of its own first, or there would be nothing under it to mix with: the preview gives blended lanes
     * per-draw alpha instead.)
     */
    fun setBlend(m: Int) {
        if (m == blendShown) return
        blendShown = m
        setLayerPaint(Blend.android(m)?.let { mode -> android.graphics.Paint().apply { blendMode = mode } })
    }

    // ---- detail when zoomed in ----------------------------------------------------------------------------------
    // The view is moved and scaled as a whole on screen; a picture scaled up 3x would show this view's own pixels 3x
    // over and look soft. So while its clip is zoomed in, the view draws into a larger buffer (shown shrunk to the
    // view, then scaled back up on screen): as many pixels as the zoom asks for, no more than the source has, and
    // within a memory budget for this phone.
    private var viewW = 0
    private var viewH = 0
    private var detail = 1f

    /** The buffer size for the view's own size. */
    private fun bufferFor(width: Int, height: Int): Pair<Int, Int> =
        (width * detail).toInt().coerceAtLeast(1) to (height * detail).toInt().coerceAtLeast(1)

    /**
     * [zoom] is the most the clip is scaled up on screen (its keyframes included), [sourceW] the picture's own width in
     * pixels and [shownFrac] how much of the view's width the picture fills before scaling.
     */
    fun setDetail(zoom: Float, sourceW: Int, shownFrac: Float) {
        val vw = viewW; val vh = viewH
        if (vw <= 0 || vh <= 0) { pendingDetail = Triple(zoom, sourceW, shownFrac); return }
        val bySource = if (sourceW > 0 && shownFrac > 0f) sourceW / (vw * shownFrac) else zoom
        val byMemory = kotlin.math.sqrt(detailBudget(context) / (vw.toFloat() * vh))
        // In steps, so a pinch does not reallocate the buffer every frame; never below the view's own size.
        val want = minOf(zoom, bySource, byMemory, 4096f / maxOf(vw, vh)).coerceAtLeast(1f)
        val z = if (want < 1.15f) 1f else (kotlin.math.round(want * 4f) / 4f)
        if (abs(z - detail) < 0.01f) return
        detail = z
        val st = surfaceTexture ?: return
        val (bw, bh) = bufferFor(vw, vh)
        st.setDefaultBufferSize(bw, bh)
        resized(bw, bh)
    }
    private var pendingDetail: Triple<Float, Int, Float>? = null

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        viewW = width; viewH = height
        pendingDetail?.let { (z, sw, f) -> pendingDetail = null; detail = 1f; setDetail(z, sw, f) }
        val (bw0, bh0) = bufferFor(width, height)
        if (detail > 1f) st.setDefaultBufferSize(bw0, bh0)
        val c = GlCore(key)
        core = c
        c.handler.post {
            w = bw0
            h = bh0
            outSt = st
            surfaceHdr = GradeGl.hdrOut && c.tenBit
            egl = c.windowSurface(st, surfaceHdr)
            tex = c.newOesTexture()
            val it = SurfaceTexture(tex)
            it.setOnFrameAvailableListener({ t ->
                if (inputTexture !== t || egl == null) return@setOnFrameAvailableListener
                runCatching {
                    t.updateTexImage()
                    t.getTransformMatrix(texM)
                    frameAspect.let { if (!it.isNaN() && it > 0f) contentAspect = shapeOf(it) } // this frame's own clip's shape
                    hasFrame = true
                    // A frame of the clip before may still arrive after a photo is up; it does not take the photo's place.
                    if (photo == null) { pictureOn = false; heldPicture = null }
                    lastFrameNs = t.timestamp
                    drawNow()
                }.onFailure { GradeGl.report("frame", it.message ?: it.javaClass.simpleName) }
                stillShown?.let { cb ->
                    stillShown = null
                    post(cb)
                }
            }, c.handler)
            inputTexture = it
            val surface = Surface(it)
            glInput = surface
            post {
                if (core !== c) return@post
                input = surface
                onInput?.invoke(surface, true)
            }
            drawNow()
            heldPicture?.let { b -> post { if (core === c && heldPicture === b) drawPicture(b) } }
        }
        GradeGl.register(this)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        viewW = width; viewH = height
        val (bw, bh) = bufferFor(width, height)
        if (detail > 1f) st.setDefaultBufferSize(bw, bh)
        resized(bw, bh)
    }

    /**
     * Draws at the new buffer size. The surface has already handed out a buffer of the old size, so the first frame after
     * a change goes into that one (off centre) and only the next has the new size: while paused nothing else would draw,
     * so it is drawn again, and once more a little later for drivers that keep two ahead.
     */
    private fun resized(bw: Int, bh: Int) {
        val c = core ?: return
        c.handler.post {
            w = bw
            h = bh
            drawNow()
            drawNow()
            c.handler.postDelayed({ if (core === c && w == bw && h == bh) drawNow() }, 60L)
        }
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        // The decoder lets go of our surface first, here on the main thread; then the GL side is taken down.
        GradeGl.unregister(this)
        val s = input
        input = null
        if (s != null) onInput?.invoke(s, false)
        val c = core
        core = null
        if (c == null) st.release()
        else c.handler.post {
            glInput = null
            inputTexture?.release()
            inputTexture = null
            s?.release()
            c.release(egl, tex)
            egl = null
            outSt = null
            tex = 0
            hasFrame = false
            st.release()
        }
        return false
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}

/**
 * The grade shader is large: compiling it takes the GPU driver a while, and every preview picture has its own context.
 * So it is compiled once, one at a time, and the program saved (in memory and on disk, keyed by its source and the
 * driver) and loaded back everywhere else. The app warms it up at start ([warmUp]), so a project opens straight away.
 */
internal object ShaderCache {
    private val lock = Any()
    private val mem = ConcurrentHashMap<String, Pair<Int, ByteArray>>()
    @Volatile var dir: java.io.File? = null

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GradeGl.report("shader", log)
            throw IllegalStateException("Grade shader: $log")
        }
        return s
    }

    private fun link(vs: String, fs: String): Int {
        val p = GLES20.glCreateProgram()
        val a = compile(GLES20.GL_VERTEX_SHADER, vs)
        val b = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        GLES20.glAttachShader(p, a)
        GLES20.glAttachShader(p, b)
        android.opengl.GLES30.glProgramParameteri(p, android.opengl.GLES30.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GLES20.GL_TRUE)
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(a)
        GLES20.glDeleteShader(b)
        return p
    }

    private fun linked(p: Int): Boolean = IntArray(1).also { GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, it, 0) }[0] != 0

    /** A linked program for [vs] + [fs] in the current (ES 3) context. */
    fun program(vs: String, fs: String): Int {
        val key = key(vs, fs)
        // One lock per program: two different programs can compile at the same time, each in its own context.
        return synchronized(locks.getOrPut(key) { Any() }) { programLocked(vs, fs, key) }
    }

    private val locks = ConcurrentHashMap<String, Any>()

    private fun programLocked(vs: String, fs: String, key: String): Int {
        val file = dir?.let { java.io.File(it, "$key.bin") }
        val saved = mem[key] ?: file?.takeIf { it.exists() }?.let { f ->
            runCatching { java.io.DataInputStream(f.inputStream().buffered()).use { val fmt = it.readInt(); fmt to it.readBytes() } }.getOrNull()
        }
        if (saved != null) {
            val p = GLES20.glCreateProgram()
            val buf = ByteBuffer.allocateDirect(saved.second.size).order(ByteOrder.nativeOrder()).put(saved.second).also { it.position(0) }
            android.opengl.GLES30.glProgramBinary(p, saved.first, buf, saved.second.size)
            if (linked(p)) {
                mem[key] = saved
                return p
            }
            GLES20.glDeleteProgram(p)
            file?.delete()
        }
        val t0 = SystemClock.uptimeMillis()
        val p = link(vs, fs)
        android.util.Log.i("GradeGl", "grade shader compiled in ${SystemClock.uptimeMillis() - t0} ms")
        runCatching {
            val len = IntArray(1).also { GLES20.glGetProgramiv(p, android.opengl.GLES30.GL_PROGRAM_BINARY_LENGTH, it, 0) }[0]
            if (len > 0) {
                val buf = ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder())
                val got = IntArray(1)
                val fmt = IntArray(1)
                android.opengl.GLES30.glGetProgramBinary(p, len, got, 0, fmt, 0, buf)
                val bytes = ByteArray(got[0]).also { buf.position(0); buf.get(it) }
                mem[key] = fmt[0] to bytes
                file?.let { f ->
                    // Written aside and renamed: the other process may be reading the folder.
                    f.parentFile?.mkdirs()
                    val part = java.io.File(f.path + ".part" + Process.myPid())
                    java.io.DataOutputStream(part.outputStream().buffered()).use { it.writeInt(fmt[0]); it.write(bytes) }
                    if (!part.renameTo(f)) part.delete()
                }
            }
        }
        return p
    }

    private fun key(vs: String, fs: String) =
        Integer.toHexString((vs + fs + GLES20.glGetString(GLES20.GL_RENDERER) + GLES20.glGetString(GLES20.GL_VERSION)).hashCode())

    private fun load(saved: Pair<Int, ByteArray>): Int {
        val p = GLES20.glCreateProgram()
        val buf = ByteBuffer.allocateDirect(saved.second.size).order(ByteOrder.nativeOrder()).put(saved.second).also { it.position(0) }
        android.opengl.GLES30.glProgramBinary(p, saved.first, buf, saved.second.size)
        if (linked(p)) return p
        GLES20.glDeleteProgram(p)
        return 0
    }

    /**
     * The program for [vs] + [fs] if it is already made (in memory, or saved on disk), else 0. Never compiles and never
     * waits, so the preview can draw a plain picture meanwhile. Call on a GL thread.
     */
    fun cached(vs: String, fs: String): Int {
        val key = key(vs, fs)
        mem[key]?.let { s -> load(s).let { if (it != 0) return it } }
        val f = dir?.let { java.io.File(it, "$key.bin") }?.takeIf { it.exists() } ?: return 0
        val saved = runCatching { java.io.DataInputStream(f.inputStream().buffered()).use { val fmt = it.readInt(); fmt to it.readBytes() } }.getOrNull() ?: return 0
        val p = load(saved)
        if (p != 0) mem[key] = saved
        return p
    }

    /**
     * True once the preview's programs are ready (compiled, or loaded from the cache). The app's start never waits for
     * this: the preview shows the plain picture until then.
     */
    @Volatile var ready = false
        private set
    /** Goes up each time new programs are on disk, so the previews look again. */
    @Volatile var generation = 0
        private set

    private var app: Context? = null
    private var started = false
    private val views = java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<GradedVideoView>>()

    /** The source of every preview program; the saved marker names it, so a new version of the app makes them again. */
    private val sources: String by lazy { Integer.toHexString((GradeShader.VERTEX + GradeShader.FRAGMENT + GradeShader.IMAGE_FRAGMENT).hashCode()) }
    private fun marker(c: Context) = java.io.File(java.io.File(c.cacheDir, "shaders"), "ready-" + sources)
    private fun part(c: Context, which: String) = java.io.File(java.io.File(c.cacheDir, "shaders"), "part-$which-" + sources)

    internal fun watch(v: GradedVideoView) { views.removeAll { it.get() == null }; views += java.lang.ref.WeakReference(v) }

    private fun announce() {
        generation++
        views.forEach { it.get()?.redraw() }
    }

    /**
     * Makes sure the preview's programs will exist. They are compiled in a process of their own ([ShaderService]), so
     * the GPU driver's lock is never held in the app's process: older Adreno drivers let only one shader compile at a
     * time per process, and a long compile here kept the UI from drawing until Android closed the app. Already made
     * for this version: nothing to do.
     */
    fun warmUp(context: Context) {
        val c = context.applicationContext
        app = c
        dir = java.io.File(c.cacheDir, "shaders")
        if (marker(c).exists()) { ready = true; return }
        start(c)
    }

    /** A preview found its program missing though the marker said ready (a driver update, say): make them again. */
    fun need() {
        val c = app ?: return
        synchronized(views) {
            if (started) return
            ready = false
            marker(c).delete()
            start(c)
        }
    }

    private fun start(c: Context) {
        synchronized(views) { if (started) return; started = true }
        val mark = marker(c)
        val failed = java.io.File(mark.parentFile, "failed")
        failed.delete()
        // Bound, not just started: a bound process runs at the app's own priority (an unbound one is treated as
        // background and given the slow cores: the compile took 32 s instead of 5 s).
        // One connection per process, so each is let go as soon as its own program is saved. (With one connection for
        // both, the first to finish ended itself while still bound, and Android started it again.)
        fun conn() = object : android.content.ServiceConnection {
            override fun onServiceConnected(name: android.content.ComponentName?, service: android.os.IBinder?) {}
            override fun onServiceDisconnected(name: android.content.ComponentName?) {}
        }
        // Two processes, one program each: the driver lets only one compile at a time per process, so this halves the wait.
        val parts = listOf(ShaderService::class.java to part(c, "v"), ShaderImageService::class.java to part(c, "i"))
        parts.forEach { it.second.delete() }
        val conns = parts.map { conn() }
        val bound = BooleanArray(parts.size)
        val viaService = parts.indices.all { i ->
            runCatching { c.bindService(android.content.Intent(c, parts[i].first), conns[i], Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT) }
                .getOrDefault(false).also { bound[i] = it }
        }
        fun letGo(i: Int) { if (bound[i]) { bound[i] = false; runCatching { c.unbindService(conns[i]) } } }
        Thread({
            // Waits for the other processes; if they can't (they failed, or never ran), compiles here after all.
            val t0 = SystemClock.uptimeMillis()
            while (viaService && !parts.all { it.second.exists() } && !failed.exists() && SystemClock.uptimeMillis() - t0 < 180_000) {
                parts.indices.forEach { if (parts[it].second.exists()) letGo(it) }
                Thread.sleep(150)
            }
            if (parts.all { it.second.exists() }) { mark.writeText("ok"); parts.forEach { it.second.delete() } }
            parts.indices.forEach { letGo(it) }
            if (!mark.exists()) compileAll(c)
            ready = true
            synchronized(views) { started = false }
            announce()
        }, "shader-wait").apply { isDaemon = true }.start()
    }

    /** Compiles (or loads) the preview's programs in a context of its own, then writes the marker. Blocks. */
    internal fun compileAll(c: Context, only: String? = null) {
        dir = java.io.File(c.cacheDir, "shaders")
        fun one(fs: String): Boolean = runCatching {
            val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2)
            EGL14.eglInitialize(d, v, 0, v, 1)
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            EGL14.eglChooseConfig(d, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, configs, 0, 1, n, 0)
            val ctx = EGL14.eglCreateContext(d, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val pb = EGL14.eglCreatePbufferSurface(d, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(d, pb, pb, ctx)
            val p = program(GradeShader.VERTEX, fs)
            GLES20.glDeleteProgram(p)
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(d, pb)
            SatCompTable.forget(ctx)
            EGL14.eglDestroyContext(d, ctx)
            p != 0
        }.onFailure { android.util.Log.w("GradeGl", "shader warm-up failed", it) }.getOrDefault(false)
        if (only != null) {
            // One program, in one of the shader processes: its part marker says it is done.
            val ok = one(if (only == "v") GradeShader.FRAGMENT else GradeShader.IMAGE_FRAGMENT)
            val f = if (ok) part(c, only) else java.io.File(marker(c).parentFile, "failed")
            f.parentFile?.mkdirs()
            f.writeText(if (ok) "ok" else "failed")
            return
        }
        val ok = one(GradeShader.FRAGMENT) && one(GradeShader.IMAGE_FRAGMENT)
        val mark = marker(c)
        mark.parentFile?.mkdirs()
        // Old markers (earlier versions of the shaders) go.
        mark.parentFile?.listFiles()?.forEach { if (it.name.startsWith("ready-") && it.name != mark.name) it.delete() }
        if (ok) mark.writeText("ok") else java.io.File(mark.parentFile, "failed").writeText("failed")
    }
}

/** Compiles the preview's video program in a process of its own (see [ShaderCache.warmUp]), then ends that process. */
open class ShaderService : android.app.Service() {
    protected open val which = "v"
    override fun onCreate() {
        super.onCreate()
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
            // Done: the app sees the part marker and lets go of this process, which then ends (onUnbind). Ending here,
            // while still bound, would make Android start it again.
            ShaderCache.compileAll(applicationContext, which)
        }, "shader-compile").start()
    }
    override fun onBind(intent: android.content.Intent?): android.os.IBinder = android.os.Binder()
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        // Nothing holds this process now (the app has its program, or gave up waiting): it ends at once, freeing the GPU
        // driver's memory, and with no binding left Android does not start it again.
        android.os.Handler(android.os.Looper.getMainLooper()).post { stopSelf(); Process.killProcess(Process.myPid()) }
        return false
    }
}

/** The same for the picture program, in a second process, so both compile at once. */
class ShaderImageService : ShaderService() {
    override val which = "i"
}

/** Photos as the preview draws them: upright, at most 4K on the long side, the last few kept while memory allows. */
private object Photos {
    private val exec = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "photos").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val kept = HashMap<String, java.lang.ref.SoftReference<android.graphics.Bitmap>>()

    /** Calls [done] on the main thread: at once if it is in memory. */
    fun load(app: Context, uri: String, done: (android.graphics.Bitmap) -> Unit) {
        kept[uri]?.get()?.let { done(it); return }
        exec.execute {
            val bmp = runCatching {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(app.contentResolver, android.net.Uri.parse(uri))) { d, info, _ ->
                    d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    d.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
                    val k = (3840f / maxOf(info.size.width, info.size.height)).coerceAtMost(1f)
                    if (k < 1f) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
                }.let { if (it.config == android.graphics.Bitmap.Config.ARGB_8888) it else it.copy(android.graphics.Bitmap.Config.ARGB_8888, false) }
            }.onFailure { android.util.Log.w("GradedVideoView", "photo not read", it) }.getOrNull() ?: return@execute
            main.post { kept[uri] = java.lang.ref.SoftReference(bmp); done(bmp) }
        }
    }
}
