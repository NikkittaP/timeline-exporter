package io.github.nikkittap.timelineexporter.film

import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface

/**
 * An OpenGL ES 3 context that draws onto [window]: a video encoder's Surface,
 * a TextureView's SurfaceTexture, or nothing. Create, use and close it on one
 * thread.
 */
internal class EglScreen(window: Any?, forVideo: Boolean = false) : AutoCloseable {
    private var display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        try {
            val v = IntArray(2)
            confirm(EGL14.eglInitialize(display, v, 0, v, 1))
            val want = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, if (window == null) EGL14.EGL_PBUFFER_BIT else EGL14.EGL_WINDOW_BIT,
                if (forVideo) EGL_RECORDABLE_ANDROID else EGL14.EGL_NONE, 1, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            confirm(EGL14.eglChooseConfig(display, want, 0, configs, 0, 1, v, 0) && v[0] > 0)
            context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
            )
            surface = if (window == null) {
                EGL14.eglCreatePbufferSurface(
                    display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 8, EGL14.EGL_HEIGHT, 8, EGL14.EGL_NONE), 0,
                )
            } else {
                EGL14.eglCreateWindowSurface(display, configs[0], window, intArrayOf(EGL14.EGL_NONE), 0)
            }
            confirm(EGL14.eglMakeCurrent(display, surface, surface, context))
        } catch (e: RuntimeException) {
            close()
            throw e
        }
    }

    /** Shows the frame, or hands it to the encoder with its [time] in nanoseconds. False when the window is gone. */
    fun swap(time: Long? = null): Boolean {
        if (time != null) EGLExt.eglPresentationTimeANDROID(display, surface, time)
        return EGL14.eglSwapBuffers(display, surface)
    }

    override fun close() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        display = EGL14.EGL_NO_DISPLAY
    }

    private fun confirm(ok: Boolean) = check(ok) { "EGL " + Integer.toHexString(EGL14.eglGetError()) }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
