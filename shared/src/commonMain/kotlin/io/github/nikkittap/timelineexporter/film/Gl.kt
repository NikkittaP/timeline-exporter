package io.github.nikkittap.timelineexporter.film

/**
 * The part of OpenGL ES 3.0 the film is drawn with. Both phones have it, each
 * behind its own names; the values below are the standard's.
 */
interface Gl {
    /** Compiles and links, or throws with the driver's message. */
    fun program(vertex: String, fragment: String): Int
    fun use(program: Int)
    fun place(program: Int, name: String): Int
    fun uniform(place: Int, x: Int)
    fun uniform(place: Int, x: Float)
    fun uniform(place: Int, x: Float, y: Float)
    fun uniform(place: Int, x: Float, y: Float, z: Float)
    fun uniform(place: Int, x: Float, y: Float, z: Float, w: Float)
    fun uniform3(place: Int, values: FloatArray)
    fun uniformMatrix3(place: Int, columns: FloatArray)

    fun texture(): Int
    fun bindTexture(unit: Int, texture: Int)
    fun textureParameter(name: Int, value: Int)

    /** Room for a square RGBA picture with all its smaller copies. */
    fun textureStorage(levels: Int, size: Int)

    /** One byte per pixel, readable as red. */
    fun textureAlpha(width: Int, height: Int, bytes: ByteArray)
    fun mipmap()
    fun deleteTexture(texture: Int)

    fun framebuffer(): Int
    fun bindFramebuffer(target: Int, framebuffer: Int)
    fun attachTexture(texture: Int)

    /** Attaches a new RGBA buffer that is smoothed by [samples]. */
    fun attachSamples(samples: Int, size: Int)
    fun blit(size: Int)

    fun buffer(): Int
    fun bindBuffer(target: Int, buffer: Int)
    fun bufferData(target: Int, data: FloatArray, count: Int, usage: Int)
    fun bufferData(target: Int, data: ShortArray, usage: Int)
    fun bufferData(target: Int, data: IntArray, usage: Int)
    fun deleteBuffer(buffer: Int)
    fun attribute(index: Int, size: Int, type: Int, stride: Int, offset: Int, divisor: Int)
    fun disableAttribute(index: Int)

    fun drawStrip(first: Int, count: Int)
    fun drawStrips(count: Int, instances: Int)
    fun drawPoints(count: Int)
    fun drawTriangles(count: Int, offset: Int)

    fun enable(what: Int, on: Boolean)
    fun blend(source: Int, target: Int, sourceAlpha: Int = source, targetAlpha: Int = target)
    fun blendEquation(mode: Int)
    fun colorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean)
    fun clear()
    fun viewport(width: Int, height: Int)
    fun scissor(x: Int, y: Int, width: Int, height: Int)

    companion object {
        const val ZERO = 0
        const val ONE = 1
        const val SRC_ALPHA = 0x0302
        const val ONE_MINUS_SRC_ALPHA = 0x0303
        const val FUNC_ADD = 0x8006
        const val MAX = 0x8008
        const val DEPTH_TEST = 0x0B71
        const val BLEND = 0x0BE2
        const val SCISSOR_TEST = 0x0C11
        const val SHORT = 0x1402
        const val FLOAT = 0x1406
        const val ARRAY_BUFFER = 0x8892
        const val ELEMENT_ARRAY_BUFFER = 0x8893
        const val STREAM_DRAW = 0x88E0
        const val STATIC_DRAW = 0x88E4
        const val FRAMEBUFFER = 0x8D40
        const val READ_FRAMEBUFFER = 0x8CA8
        const val DRAW_FRAMEBUFFER = 0x8CA9
        const val TEXTURE_MAG_FILTER = 0x2800
        const val TEXTURE_MIN_FILTER = 0x2801
        const val TEXTURE_WRAP_S = 0x2802
        const val TEXTURE_WRAP_T = 0x2803
        const val TEXTURE_MAX_ANISOTROPY = 0x84FE
        const val LINEAR = 0x2601
        const val LINEAR_MIPMAP_LINEAR = 0x2703
        const val REPEAT = 0x2901
        const val CLAMP_TO_EDGE = 0x812F
    }
}
