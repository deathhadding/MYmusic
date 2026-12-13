package com.my.music

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

// Reverb and bass boost, written by hand so they sound the same on every phone
class Dsp {
    @Volatile var reverb = false
    @Volatile var bass = false

    private class Comb(val buf: FloatArray) { var i = 0; var store = 0f }
    private class Allpass(val buf: FloatArray) { var i = 0 }

    private var channels = 2
    private var wet = 0f
    private var bassAmt = 0f
    private var dirty = false
    private var combs: Array<Array<Comb>> = emptyArray()
    private var allpasses: Array<Array<Allpass>> = emptyArray()
    private var z1 = FloatArray(2)
    private var z2 = FloatArray(2)
    private var fb0 = 1f
    private var fb1 = 0f
    private var fb2 = 0f
    private var fa1 = 0f
    private var fa2 = 0f

    // Gentle limiter so loud songs don't crackle when effects add volume
    private fun soft(x: Float): Float {
        val a = abs(x)
        if (a <= 0.8f) return x
        val v = 0.8f + 0.2f * tanh((a - 0.8f) / 0.2f)
        return if (x < 0f) -v else v
    }

    fun setup(sampleRate: Int, channelCount: Int) {
        channels = channelCount.coerceIn(1, 2)
        val k = sampleRate / 44100f
        val combLengths = intArrayOf(1116, 1188, 1277, 1356)
        val allLengths = intArrayOf(556, 441)
        combs = Array(channels) { c -> Array(4) { Comb(FloatArray(((combLengths[it] + c * 23) * k).toInt().coerceAtLeast(8))) } }
        allpasses = Array(channels) { c -> Array(2) { Allpass(FloatArray(((allLengths[it] + c * 11) * k).toInt().coerceAtLeast(8))) } }
        z1 = FloatArray(channels)
        z2 = FloatArray(channels)
        // low shelf filter: +9 dB below about 140 Hz
        val a = 10.0.pow(9.0 / 40.0)
        val w = 2.0 * PI * 140.0 / sampleRate
        val alpha = sin(w) / 2.0 * sqrt(2.0)
        val cw = cos(w)
        val sa = 2.0 * sqrt(a) * alpha
        val b0 = a * ((a + 1) - (a - 1) * cw + sa)
        val b1 = 2 * a * ((a - 1) - (a + 1) * cw)
        val b2 = a * ((a + 1) - (a - 1) * cw - sa)
        val a0 = (a + 1) + (a - 1) * cw + sa
        val a1 = -2 * ((a - 1) + (a + 1) * cw)
        val a2 = (a + 1) + (a - 1) * cw - sa
        fb0 = (b0 / a0).toFloat(); fb1 = (b1 / a0).toFloat(); fb2 = (b2 / a0).toFloat()
        fa1 = (a1 / a0).toFloat(); fa2 = (a2 / a0).toFloat()
        wet = 0f
        bassAmt = 0f
        dirty = false
    }

    private fun clear() {
        z1.fill(0f); z2.fill(0f)
        for (row in combs) for (c in row) { c.buf.fill(0f); c.store = 0f; c.i = 0 }
        for (row in allpasses) for (a in row) { a.buf.fill(0f); a.i = 0 }
    }

    // One sample per channel, values between -1 and 1. Changes the values in place.
    fun processFrame(s: FloatArray) {
        wet += ((if (reverb) 1f else 0f) - wet) * 0.0003f
        bassAmt += ((if (bass) 1f else 0f) - bassAmt) * 0.0003f
        val doReverb = reverb || wet > 0.002f
        val doBass = bass || bassAmt > 0.002f
        if (!doReverb && !doBass) {
            if (dirty) { clear(); dirty = false }
            return
        }
        dirty = true
        for (c in 0 until channels) {
            val x = s[c]
            var y = x
            if (doBass) {
                val t = fb0 * x + z1[c]
                z1[c] = fb1 * x - fa1 * t + z2[c]
                z2[c] = fb2 * x - fa2 * t
                y = x + (t - x) * bassAmt
                y *= 1f - 0.12f * bassAmt
            }
            var out = y
            if (doReverb) {
                val input = y * 0.25f
                var sum = 0f
                for (cb in combs[c]) {
                    val o = cb.buf[cb.i]
                    cb.store = o * 0.8f + cb.store * 0.2f
                    cb.buf[cb.i] = input + cb.store * FEEDBACK
                    cb.i = (cb.i + 1) % cb.buf.size
                    sum += o
                }
                for (ap in allpasses[c]) {
                    val o = ap.buf[ap.i]
                    val v = -sum + o
                    ap.buf[ap.i] = sum + o * 0.5f
                    ap.i = (ap.i + 1) % ap.buf.size
                    sum = v
                }
                out = y * (1f - 0.1f * wet) + sum * 0.4f * wet
            }
            s[c] = soft(out)
        }
    }
}

const val FEEDBACK = 0.9f

object Fx { val dsp = Dsp() }
