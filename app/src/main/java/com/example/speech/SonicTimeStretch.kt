package com.example.speech

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin pitch-preserving WSOLA time-stretcher (inspired by Sonic used in Android TalkBack).
 * Keeps tiny-ava neural duration scaling inside [0.75x..1.30x] and handles faster playback cleanly.
 */
object SonicTimeStretch {
    private const val MIN_PITCH_HZ = 65
    private const val MAX_PITCH_HZ = 420

    fun changeSpeed(samples: FloatArray, sampleRate: Int, factor: Float): FloatArray {
        if (samples.isEmpty() || abs(factor - 1.0f) < 0.02f) return samples
        val minPeriod = (sampleRate / MAX_PITCH_HZ).coerceAtLeast(32)
        val maxPeriod = (sampleRate / MIN_PITCH_HZ).coerceAtMost(samples.size / 3)
        if (maxPeriod <= minPeriod || samples.size < maxPeriod * 3) {
            return samples
        }

        val n = samples.size
        val outList = ArrayList<Float>((n / factor).roundToInt() + 1024)
        var inPos = 0

        while (inPos + maxPeriod * 2 < n) {
            val period = findPitchPeriod(samples, inPos, minPeriod, maxPeriod)
            if (factor > 1.0f) {
                val skip = if (factor >= 2.0f) {
                    (period * (factor - 1.0f)).roundToInt().coerceAtLeast(period)
                } else {
                    period
                }
                val copyAfter = if (factor >= 2.0f) {
                    0
                } else {
                    (period * (2.0f - factor) / (factor - 1.0f)).roundToInt().coerceAtLeast(0)
                }
                if (inPos + skip + period >= n) break
                for (i in 0 until period) {
                    val w = i.toFloat() / period.toFloat()
                    val v = samples[inPos + i] * (1.0f - w) + samples[inPos + skip + i] * w
                    outList.add(v)
                }
                inPos += period + skip
                val safeCopy = minOf(copyAfter, n - inPos)
                for (i in 0 until safeCopy) {
                    outList.add(samples[inPos + i])
                }
                inPos += safeCopy
            } else {
                val insert = period
                val copyAfter = (period * factor / (1.0f - factor)).roundToInt().coerceAtLeast(0)
                for (i in 0 until period) outList.add(samples[inPos + i])
                for (i in 0 until insert) {
                    outList.add(samples[inPos + i])
                }
                inPos += period
                val safeCopy = minOf(copyAfter, n - inPos)
                for (i in 0 until safeCopy) outList.add(samples[inPos + i])
                inPos += safeCopy
            }
        }

        while (inPos < n) {
            outList.add(samples[inPos++])
        }

        return FloatArray(outList.size) { outList[it] }
    }

    private fun findPitchPeriod(
        samples: FloatArray,
        offset: Int,
        minP: Int,
        maxP: Int,
    ): Int {
        var bestP = minP
        var bestDiff = Float.MAX_VALUE
        var p = minP
        while (p <= maxP) {
            var diff = 0f
            var i = 0
            while (i < p) {
                diff += abs(samples[offset + i] - samples[offset + p + i])
                i += 2
            }
            val norm = diff / (p / 2 + 1)
            if (norm < bestDiff) {
                bestDiff = norm
                bestP = p
            }
            p += 2
        }

        val lo = (bestP - 2).coerceAtLeast(minP)
        val hi = (bestP + 2).coerceAtMost(maxP)
        var fineBest = bestP
        var fineDiff = Float.MAX_VALUE
        for (cand in lo..hi) {
            var diff = 0f
            for (i in 0 until cand) {
                diff += abs(samples[offset + i] - samples[offset + cand + i])
            }
            val norm = diff / cand
            if (norm < fineDiff) {
                fineDiff = norm
                fineBest = cand
            }
        }
        return fineBest
    }
}
