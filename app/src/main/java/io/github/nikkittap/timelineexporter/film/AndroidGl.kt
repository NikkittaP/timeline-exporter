package io.github.nikkittap.timelineexporter.film

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The film's OpenGL on Android. Lives on the thread of an [EglScreen]. */
internal class AndroidGl : Gl {
    private val one = IntArray(1)
    private val places = HashMap<Pair<Int, String>, Int>()
    private var scratch = room(1 shl 16)

    private fun room(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
    private fun cleared(bytes: Int): ByteBuffer {
        // Tiles are large and rare, ways are small and drawn every frame.
        if (bytes > MOST_KEPT) return room(bytes)
        if (scratch.capacity() < bytes) scratch = room(maxOf(bytes, scratch.capacity() * 2))
        scratch.clear()
        return scratch
    }

    private fun shader(kind: Int, text: String): Int {
        val s = GLES20.glCreateShader(kind)
        GLES20.glShaderSource(s, text)
        GLES20.glCompileShader(s)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, one, 0)
        check(one[0] != 0) { "Shader: " + GLES20.glGetShaderInfoLog(s) }
        return s
    }

    override fun program(vertex: String, fragment: String): Int {
        val p = GLES20.glCreateProgram()
        val v = shader(GLES20.GL_VERTEX_SHADER, vertex)
        val f = shader(GLES20.GL_FRAGMENT_SHADER, fragment)
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, one, 0)
        check(one[0] != 0) { "Program: " + GLES20.glGetProgramInfoLog(p) }
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        return p
    }

    override fun use(program: Int) = GLES20.glUseProgram(program)
    override fun place(program: Int, name: String): Int =
        places.getOrPut(program to name) { GLES20.glGetUniformLocation(program, name) }

    override fun uniform(place: Int, x: Int) = GLES20.glUniform1i(place, x)
    override fun uniform(place: Int, x: Float) = GLES20.glUniform1f(place, x)
    override fun uniform(place: Int, x: Float, y: Float) = GLES20.glUniform2f(place, x, y)
    override fun uniform(place: Int, x: Float, y: Float, z: Float) = GLES20.glUniform3f(place, x, y, z)
    override fun uniform(place: Int, x: Float, y: Float, z: Float, w: Float) = GLES20.glUniform4f(place, x, y, z, w)
    override fun uniform3(place: Int, values: FloatArray) = GLES20.glUniform3fv(place, values.size / 3, values, 0)
    override fun uniformMatrix3(place: Int, columns: FloatArray) = GLES20.glUniformMatrix3fv(place, 1, false, columns, 0)

    override fun texture(): Int {
        GLES20.glGenTextures(1, one, 0)
        return one[0]
    }

    override fun bindTexture(unit: Int, texture: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
    }

    override fun textureParameter(name: Int, value: Int) = GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, name, value)
    override fun textureStorage(levels: Int, size: Int) =
        GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, levels, GLES30.GL_RGBA8, size, size)

    override fun textureAlpha(width: Int, height: Int, bytes: ByteArray) {
        val b = cleared(bytes.size)
        b.put(bytes).flip()
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES30.GL_R8, width, height, 0, GLES30.GL_RED, GLES20.GL_UNSIGNED_BYTE, b,
        )
    }

    override fun mipmap() = GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
    override fun deleteTexture(texture: Int) = GLES20.glDeleteTextures(1, intArrayOf(texture), 0)

    override fun framebuffer(): Int {
        GLES20.glGenFramebuffers(1, one, 0)
        return one[0]
    }

    override fun bindFramebuffer(target: Int, framebuffer: Int) = GLES20.glBindFramebuffer(target, framebuffer)
    override fun attachTexture(texture: Int) = GLES20.glFramebufferTexture2D(
        GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texture, 0,
    )

    override fun attachSamples(samples: Int, size: Int) = attachBuffer(samples, size, size)

    /** Attaches a new RGBA buffer that cannot be read as a texture. */
    fun attachBuffer(samples: Int, width: Int, height: Int) {
        GLES20.glGenRenderbuffers(1, one, 0)
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, one[0])
        GLES30.glRenderbufferStorageMultisample(GLES20.GL_RENDERBUFFER, samples, GLES30.GL_RGBA8, width, height)
        GLES20.glFramebufferRenderbuffer(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_RENDERBUFFER, one[0],
        )
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Framebuffer" }
    }

    override fun blit(size: Int) = GLES30.glBlitFramebuffer(
        0, 0, size, size, 0, 0, size, size, GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_NEAREST,
    )

    override fun buffer(): Int {
        GLES20.glGenBuffers(1, one, 0)
        return one[0]
    }

    override fun bindBuffer(target: Int, buffer: Int) = GLES20.glBindBuffer(target, buffer)

    private fun send(target: Int, b: ByteBuffer, bytes: Int, usage: Int) {
        b.position(0).limit(bytes)
        GLES20.glBufferData(target, bytes, b, usage)
    }

    override fun bufferData(target: Int, data: FloatArray, count: Int, usage: Int) {
        val b = cleared(count * 4)
        b.asFloatBuffer().put(data, 0, count)
        send(target, b, count * 4, usage)
    }

    override fun bufferData(target: Int, data: ShortArray, usage: Int) {
        val b = cleared(data.size * 2)
        b.asShortBuffer().put(data)
        send(target, b, data.size * 2, usage)
    }

    override fun bufferData(target: Int, data: IntArray, usage: Int) {
        val b = cleared(data.size * 4)
        b.asIntBuffer().put(data)
        send(target, b, data.size * 4, usage)
    }

    override fun deleteBuffer(buffer: Int) = GLES20.glDeleteBuffers(1, intArrayOf(buffer), 0)

    override fun attribute(index: Int, size: Int, type: Int, stride: Int, offset: Int, divisor: Int) {
        GLES20.glEnableVertexAttribArray(index)
        GLES20.glVertexAttribPointer(index, size, type, false, stride, offset)
        GLES30.glVertexAttribDivisor(index, divisor)
    }

    override fun disableAttribute(index: Int) {
        GLES30.glVertexAttribDivisor(index, 0)
        GLES20.glDisableVertexAttribArray(index)
    }

    override fun drawStrip(first: Int, count: Int) = GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, first, count)
    override fun drawStrips(count: Int, instances: Int) =
        GLES30.glDrawArraysInstanced(GLES20.GL_TRIANGLE_STRIP, 0, count, instances)

    override fun drawPoints(count: Int) = GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)
    override fun drawTriangles(count: Int, offset: Int) =
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, count, GLES20.GL_UNSIGNED_INT, offset)

    override fun enable(what: Int, on: Boolean) = if (on) GLES20.glEnable(what) else GLES20.glDisable(what)
    override fun blend(source: Int, target: Int, sourceAlpha: Int, targetAlpha: Int) =
        GLES20.glBlendFuncSeparate(source, target, sourceAlpha, targetAlpha)

    override fun blendEquation(mode: Int) = GLES20.glBlendEquation(mode)
    override fun colorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean) =
        GLES20.glColorMask(red, green, blue, alpha)

    override fun clear() {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    }

    override fun viewport(width: Int, height: Int) = GLES20.glViewport(0, 0, width, height)
    override fun scissor(x: Int, y: Int, width: Int, height: Int) = GLES20.glScissor(x, y, width, height)

    private companion object {
        const val MOST_KEPT = 1 shl 20
    }
}
