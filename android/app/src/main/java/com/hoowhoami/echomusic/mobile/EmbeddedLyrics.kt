package com.hoowhoami.echomusic.mobile

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Read only bounded tag blocks. Malformed or unsupported tags fall back to title search.
internal fun embeddedLyrics(input: InputStream): String? = runCatching {
    val stream = DataInputStream(input.buffered())
    fun bytes(n: Int) = ByteArray(n).also { stream.readFully(it) }
    fun size(value: Int): Int {
        require(value and 0x80808080.toInt() == 0)
        return (value and 127) or ((value ushr 8 and 127) shl 7) or
            ((value ushr 16 and 127) shl 14) or ((value ushr 24 and 127) shl 21)
    }
    val head = bytes(4)
    if (head.decodeToString() == "fLaC") {
        var remaining = 16 * 1024 * 1024
        repeat(128) {
            val header = stream.readInt()
            val length = header and 0xffffff
            remaining -= length + 4
            require(remaining >= 0)
            if (header ushr 24 and 127 == 4) {
                require(length <= 1024 * 1024)
                val block = ByteBuffer.wrap(bytes(length)).order(ByteOrder.LITTLE_ENDIAN)
                fun field(): String {
                    val n = block.int
                    require(n in 0..block.remaining())
                    return ByteArray(n).also { block.get(it) }.decodeToString()
                }
                field()
                repeat(block.int.coerceIn(0, 4096)) {
                    val tag = field()
                    if (tag.substringBefore('=').uppercase() in setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS"))
                        return@runCatching tag.substringAfter('=', "")
                }
            } else require(stream.skipBytes(length) == length)
            if (header < 0) return@runCatching null
        }
    } else if (head.decodeToString(0, 3) == "ID3") {
        val version = head[3].toInt()
        require(version in 3..4 && stream.skipBytes(2) == 2)
        var remaining = size(stream.readInt())
        require(remaining <= 16 * 1024 * 1024)
        repeat(1024) {
            if (remaining < 10) return@runCatching null
            val id = bytes(4).decodeToString()
            val n = if (version == 4) size(stream.readInt()) else stream.readInt()
            require(n in 1..remaining - 10 && stream.skipBytes(2) == 2)
            remaining -= n + 10
            if (id == "USLT" && n in 5..524288) {
                val data = bytes(n)
                val charset = listOf(Charsets.ISO_8859_1, Charsets.UTF_16, Charsets.UTF_16BE, Charsets.UTF_8)[data[0].toInt()]
                return@runCatching String(data, 4, n - 4, charset).substringAfter(0.toChar()).trim(0.toChar())
            }
            require(stream.skipBytes(n) == n)
        }
    }
    null
}.getOrNull()?.takeIf { Lyrics.parse(it).isNotEmpty() }
