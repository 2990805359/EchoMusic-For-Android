package com.hoowhoami.echomusic.mobile

import java.nio.ByteBuffer
import kotlin.math.abs

// Estimate periodic attacks from a rolling eight-second history of 10 ms PCM envelopes.
class BeatMeter {
    private val attacks = DoubleArray(800)
    private var cursor = 0
    private var samples = 0
    private var energy = 0.0
    private var previous = 0.0
    @Volatile var beatMs = 0L
        private set

    fun reset() {
        cursor = 0
        samples = 0
        energy = 0.0
        previous = 0.0
        beatMs = 0
        attacks.fill(0.0)
    }

    fun accept(input: ByteBuffer, rate: Int, channels: Int) {
        val block = (rate / 100).coerceAtLeast(1)
        for (i in input.position() until input.limit() - 1 step 2 * channels) {
            energy += abs(input.getShort(i).toInt())
            if (++samples < block) continue
            attacks[cursor % attacks.size] = (energy - previous).coerceAtLeast(0.0)
            previous = energy
            energy = 0.0
            samples = 0
            if (++cursor >= 400 && cursor % 100 == 0) estimate()
        }
    }

    private fun estimate() {
        val start = maxOf(0, cursor - attacks.size)
        var best = 0.28
        var interval = 0
        for (lag in 33..85) {
            var cross = 0.0
            var norm = 0.0
            for (i in start + lag until cursor) {
                val a = attacks[i % attacks.size]
                val b = attacks[(i - lag) % attacks.size]
                cross += a * b
                norm += a * a + b * b
            }
            if (norm > 0 && 2 * cross > best * norm) {
                best = 2 * cross / norm
                interval = lag
            }
        }
        beatMs = interval * 10L
    }
}
