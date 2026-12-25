@file:OptIn(ExperimentalForeignApi::class)

package io.github.nikkittap.timelineexporter.film

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSLog
import platform.gles3.*

/**
 * The film's OpenGL on iPhone and iPad. Used only while a [FilmScreen] is
 * current. A film holds some hundred megabytes of pictures, so [close] gives
 * back everything that was made here and does not wait for the context to go.
 */
internal class IosGl : Gl {
    private val places = HashMap<Pair<Int, String>, Int>()
    private val textures = HashSet<Int>()
    private val buffers = HashSet<Int>()
    private val framebuffers = ArrayList<Int>()
    private val renderbuffers = ArrayList<Int>()
    private val programs = ArrayList<Int>()
    private val logged = HashSet<Int>()
    private val anisotropic by lazy {
        glGetString(GL_EXTENSIONS.convert())?.reinterpret<ByteVar>()?.toKString().orEmpty()
            .contains("GL_EXT_texture_filter_anisotropic")
    }

    private inline fun made(make: (CPointer<UIntVar>) -> Unit): Int = memScoped {
        val one = alloc<UIntVar>()
        make(one.ptr)
        one.value.toInt()
    }

    private inline fun gone(name: Int, drop: (CPointer<UIntVar>) -> Unit) = memScoped {
        val one = alloc<UIntVar>()
        one.value = name.toUInt()
        drop(one.ptr)
    }

    private fun shader(kind: Int, text: String): UInt = memScoped {
        val s = glCreateShader(kind.convert())
        val lines = allocArray<CPointerVar<ByteVar>>(1)
        lines[0] = text.cstr.getPointer(this)
        glShaderSource(s, 1, lines.reinterpret(), null)
        glCompileShader(s)
        val done = alloc<IntVar>()
        glGetShaderiv(s, GL_COMPILE_STATUS.convert(), done.ptr)
        check(done.value != 0) {
            val log = allocArray<ByteVar>(LOG)
            glGetShaderInfoLog(s, LOG, null, log)
            "Shader: " + log.toKString()
        }
        s
    }

    override fun program(vertex: String, fragment: String): Int = memScoped {
        val p = glCreateProgram()
        programs += p.toInt()
        val v = shader(GL_VERTEX_SHADER, vertex)
        val f = shader(GL_FRAGMENT_SHADER, fragment)
        glAttachShader(p, v)
        glAttachShader(p, f)
        glLinkProgram(p)
        val done = alloc<IntVar>()
        glGetProgramiv(p, GL_LINK_STATUS.convert(), done.ptr)
        check(done.value != 0) {
            val log = allocArray<ByteVar>(LOG)
            glGetProgramInfoLog(p, LOG, null, log)
            "Program: " + log.toKString()
        }
        glDeleteShader(v)
        glDeleteShader(f)
        p.toInt()
    }

    override fun use(program: Int) = glUseProgram(program.convert())
    override fun place(program: Int, name: String): Int =
        places.getOrPut(program to name) { glGetUniformLocation(program.convert(), name) }

    override fun uniform(place: Int, x: Int) = glUniform1i(place, x)
    override fun uniform(place: Int, x: Float) = glUniform1f(place, x)
    override fun uniform(place: Int, x: Float, y: Float) = glUniform2f(place, x, y)
    override fun uniform(place: Int, x: Float, y: Float, z: Float) = glUniform3f(place, x, y, z)
    override fun uniform(place: Int, x: Float, y: Float, z: Float, w: Float) = glUniform4f(place, x, y, z, w)
    override fun uniform3(place: Int, values: FloatArray) = values.usePinned {
        glUniform3fv(place, values.size / 3, it.addressOf(0))
    }

    override fun uniformMatrix3(place: Int, columns: FloatArray) = columns.usePinned {
        glUniformMatrix3fv(place, 1, 0u, it.addressOf(0))
    }

    override fun texture(): Int = made { glGenTextures(1, it) }.also { textures += it }

    override fun bindTexture(unit: Int, texture: Int) {
        glActiveTexture((GL_TEXTURE0 + unit).convert())
        glBindTexture(GL_TEXTURE_2D.convert(), texture.convert())
    }

    override fun textureParameter(name: Int, value: Int) {
        // An extension everywhere, and here not in every simulator.
        if (name == Gl.TEXTURE_MAX_ANISOTROPY && !anisotropic) return
        glTexParameteri(GL_TEXTURE_2D.convert(), name.convert(), value)
    }

    override fun textureStorage(levels: Int, size: Int) =
        glTexStorage2D(GL_TEXTURE_2D.convert(), levels, GL_RGBA8.convert(), size, size)

    override fun textureAlpha(width: Int, height: Int, bytes: ByteArray) = bytes.usePinned {
        glPixelStorei(GL_UNPACK_ALIGNMENT.convert(), 1)
        glTexImage2D(
            GL_TEXTURE_2D.convert(), 0, GL_R8, width, height, 0, GL_RED.convert(), GL_UNSIGNED_BYTE.convert(), it.addressOf(0),
        )
    }

    override fun mipmap() = glGenerateMipmap(GL_TEXTURE_2D.convert())
    override fun deleteTexture(texture: Int) {
        if (textures.remove(texture)) gone(texture) { glDeleteTextures(1, it) }
    }

    override fun framebuffer(): Int = made { glGenFramebuffers(1, it) }.also { framebuffers += it }
    override fun bindFramebuffer(target: Int, framebuffer: Int) = glBindFramebuffer(target.convert(), framebuffer.convert())
    override fun attachTexture(texture: Int) = glFramebufferTexture2D(
        GL_FRAMEBUFFER.convert(), GL_COLOR_ATTACHMENT0.convert(), GL_TEXTURE_2D.convert(), texture.convert(), 0,
    )

    override fun attachSamples(samples: Int, size: Int) = attachBuffer(samples, size, size)

    /** Attaches a new RGBA buffer that cannot be read as a texture. */
    fun attachBuffer(samples: Int, width: Int, height: Int) {
        attachBuffer {
            glRenderbufferStorageMultisample(GL_RENDERBUFFER.convert(), samples, GL_RGBA8.convert(), width, height)
        }
    }

    /** Attaches and returns a new buffer that [store] gives its memory, while it is bound. */
    fun attachBuffer(store: () -> Unit): Int {
        val buffer = made { glGenRenderbuffers(1, it) }
        renderbuffers += buffer
        glBindRenderbuffer(GL_RENDERBUFFER.convert(), buffer.convert())
        store()
        glFramebufferRenderbuffer(
            GL_FRAMEBUFFER.convert(), GL_COLOR_ATTACHMENT0.convert(), GL_RENDERBUFFER.convert(), buffer.convert(),
        )
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER.convert()).toInt() == GL_FRAMEBUFFER_COMPLETE) { "Framebuffer" }
        return buffer
    }

    override fun blit(size: Int) = glBlitFramebuffer(
        0, 0, size, size, 0, 0, size, size, GL_COLOR_BUFFER_BIT.convert(), GL_NEAREST.convert(),
    )

    override fun buffer(): Int = made { glGenBuffers(1, it) }.also { buffers += it }
    override fun bindBuffer(target: Int, buffer: Int) = glBindBuffer(target.convert(), buffer.convert())

    override fun bufferData(target: Int, data: FloatArray, count: Int, usage: Int) = if (count == 0) {
        glBufferData(target.convert(), 0, null, usage.convert())
    } else {
        data.usePinned { glBufferData(target.convert(), count * 4L, it.addressOf(0), usage.convert()) }
    }

    override fun bufferData(target: Int, data: ShortArray, usage: Int) = if (data.isEmpty()) {
        glBufferData(target.convert(), 0, null, usage.convert())
    } else {
        data.usePinned { glBufferData(target.convert(), data.size * 2L, it.addressOf(0), usage.convert()) }
    }

    override fun bufferData(target: Int, data: IntArray, usage: Int) = if (data.isEmpty()) {
        glBufferData(target.convert(), 0, null, usage.convert())
    } else {
        data.usePinned { glBufferData(target.convert(), data.size * 4L, it.addressOf(0), usage.convert()) }
    }

    override fun deleteBuffer(buffer: Int) {
        if (buffers.remove(buffer)) gone(buffer) { glDeleteBuffers(1, it) }
    }

    override fun attribute(index: Int, size: Int, type: Int, stride: Int, offset: Int, divisor: Int) {
        glEnableVertexAttribArray(index.convert())
        glVertexAttribPointer(index.convert(), size, type.convert(), 0u, stride, offset.toLong().toCPointer<ByteVar>())
        glVertexAttribDivisor(index.convert(), divisor.convert())
    }

    override fun disableAttribute(index: Int) {
        glVertexAttribDivisor(index.convert(), 0u)
        glDisableVertexAttribArray(index.convert())
    }

    override fun drawStrip(first: Int, count: Int) = glDrawArrays(GL_TRIANGLE_STRIP.convert(), first, count)
    override fun drawStrips(count: Int, instances: Int) =
        glDrawArraysInstanced(GL_TRIANGLE_STRIP.convert(), 0, count, instances)

    override fun drawPoints(count: Int) = glDrawArrays(GL_POINTS.convert(), 0, count)
    override fun drawTriangles(count: Int, offset: Int) =
        glDrawElements(GL_TRIANGLES.convert(), count, GL_UNSIGNED_INT.convert(), offset.toLong().toCPointer<ByteVar>())

    override fun enable(what: Int, on: Boolean) = if (on) glEnable(what.convert()) else glDisable(what.convert())
    override fun blend(source: Int, target: Int, sourceAlpha: Int, targetAlpha: Int) =
        glBlendFuncSeparate(source.convert(), target.convert(), sourceAlpha.convert(), targetAlpha.convert())

    override fun blendEquation(mode: Int) = glBlendEquation(mode.convert())
    override fun colorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean) =
        glColorMask(bit(red), bit(green), bit(blue), bit(alpha))

    private fun bit(on: Boolean): UByte = if (on) 1u else 0u

    override fun clear() {
        glClearColor(0f, 0f, 0f, 0f)
        glClear(GL_COLOR_BUFFER_BIT.convert())
    }

    override fun viewport(width: Int, height: Int) = glViewport(0, 0, width, height)
    override fun scissor(x: Int, y: Int, width: Int, height: Int) = glScissor(x, y, width, height)

    /** What the driver complained about since the last time. It keeps each kind of error once, until asked. */
    private fun errors(): List<Int> {
        val found = ArrayList<Int>()
        while (found.size < KINDS) {
            val error = glGetError().toInt()
            if (error == GL_NO_ERROR) break
            found += error
        }
        return found
    }

    /** The same as a message, or null. */
    fun complaint(): String? = errors().takeIf { it.isNotEmpty() }?.let { "OpenGL error " + it.joinToString() }

    /**
     * Asks after drawing [what]. A refused call leaves out a detail at worst,
     * and the preview draws with the same calls and never asks: it is
     * logged once. Without memory or a picture to draw into there is no film.
     */
    fun checkDrawing(what: () -> String) {
        val errors = errors()
        if (errors.isEmpty()) return
        val message = "OpenGL error ${errors.joinToString()}, ${what()}"
        check(errors.none { it == GL_OUT_OF_MEMORY || it == GL_INVALID_FRAMEBUFFER_OPERATION }) { message }
        if (logged.addAll(errors)) NSLog("The trip video goes on after: $message")
    }

    fun close() {
        textures.toList().forEach(::deleteTexture)
        buffers.toList().forEach(::deleteBuffer)
        for (f in framebuffers) gone(f) { glDeleteFramebuffers(1, it) }
        for (r in renderbuffers) gone(r) { glDeleteRenderbuffers(1, it) }
        for (p in programs) glDeleteProgram(p.convert())
        framebuffers.clear()
        renderbuffers.clear()
        programs.clear()
        places.clear()
        glFinish()
    }

    private companion object {
        const val LOG = 4096

        /** More than OpenGL has; a lost context may go on complaining for ever. */
        const val KINDS = 8
    }
}
