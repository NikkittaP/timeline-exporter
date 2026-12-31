package io.github.nikkittap.timelineexporter.export

import kotlinx.io.Sink
import kotlinx.io.writeString

/**
 * The exporters append text; files take UTF-8 bytes. Characters are gathered
 * into a small buffer so a run of one-char appends is not a write each, and a
 * surrogate pair is never split across two writes.
 */
internal class SinkAppendable(private val sink: Sink) : Appendable {
    private val pending = StringBuilder(CHUNK)

    override fun append(value: Char): Appendable {
        pending.append(value)
        if (pending.length >= CHUNK && !value.isHighSurrogate()) drain()
        return this
    }

    override fun append(value: CharSequence?): Appendable {
        pending.append(value ?: "null")
        if (pending.length >= CHUNK && pending.last().isHighSurrogate().not()) drain()
        return this
    }

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): Appendable {
        pending.appendRange(value ?: "null", startIndex, endIndex)
        if (pending.length >= CHUNK && pending.last().isHighSurrogate().not()) drain()
        return this
    }

    fun flush() {
        drain()
        sink.flush()
    }

    private fun drain() {
        if (pending.isEmpty()) return
        sink.writeString(pending.toString())
        pending.clear()
    }

    private companion object {
        const val CHUNK = 8 * 1024
    }
}
