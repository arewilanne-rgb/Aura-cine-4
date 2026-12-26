package com.example.player.dsp

import kotlin.math.exp
import kotlin.math.tanh

/**
 * Zero-allocation, causal INT8 neural 4-stem separator kernel (`AuraStemNet`).
 *
 * Bit-identical math to `assets/aura/aura_stem4_int8.onnx`:
 *   x1     = tanh(features @ W_in + b_in)                       [HID_DIM]
 *   z      = sigmoid(x1 @ W_z + h @ U_z + b_z)                  [HID_DIM]
 *   r      = sigmoid(x1 @ W_r + h @ U_r + b_r)                  [HID_DIM]
 *   n      = tanh(x1 @ W_n + (r * h) @ U_n + b_n)               [HID_DIM]
 *   h_next = (1 - z) * h + z * n                                [HID_DIM]
 *   masks  = softmax_4(h_next @ W_out + b_out)                  [BANDS x STEMS]
 *
 * Executes with zero heap allocations per STFT hop.
 */
class CausalStemNetInt8 {
    private val inDim = AuraStemNetWeights.IN_DIM
    private val hidDim = AuraStemNetWeights.HID_DIM
    private val bands = AuraStemNetWeights.BANDS
    private val stems = AuraStemNetWeights.STEMS
    private val outDim = AuraStemNetWeights.OUT_DIM

    // Pre-dequantized from INT8 weights once at construction (exact `q_i8 * scale`)
    private val wIn: FloatArray
    private val wZ: FloatArray
    private val uZ: FloatArray
    private val wR: FloatArray
    private val uR: FloatArray
    private val wN: FloatArray
    private val uN: FloatArray
    private val wOut: FloatArray

    private val bIn: FloatArray
    private val bZ: FloatArray
    private val bR: FloatArray
    private val bN: FloatArray
    private val bOut: FloatArray

    // Reusable zero-alloc activation & recurrent state buffers
    private val x1 = FloatArray(hidDim)
    private val zGate = FloatArray(hidDim)
    private val rGate = FloatArray(hidDim)
    private val rh = FloatArray(hidDim)
    private val nCand = FloatArray(hidDim)
    private val hState = FloatArray(hidDim)
    private val logits = FloatArray(outDim)

    init {
        val rawW = decodeBase64(AuraStemNetWeights.WEIGHTS_INT8_B64)
        val rawB = decodeBase64(AuraStemNetWeights.BIASES_INT16_B64)
        val scales = AuraStemNetWeights.WEIGHT_SCALES

        var wOff = 0
        fun takeWeight(count: Int, scaleIdx: Int): FloatArray {
            val s = scales[scaleIdx]
            val arr = FloatArray(count)
            for (i in 0 until count) {
                arr[i] = rawW[wOff + i].toInt() * s
            }
            wOff += count
            return arr
        }

        wIn = takeWeight(inDim * hidDim, 0)
        wZ = takeWeight(hidDim * hidDim, 1)
        uZ = takeWeight(hidDim * hidDim, 2)
        wR = takeWeight(hidDim * hidDim, 3)
        uR = takeWeight(hidDim * hidDim, 4)
        wN = takeWeight(hidDim * hidDim, 5)
        uN = takeWeight(hidDim * hidDim, 6)
        wOut = takeWeight(hidDim * outDim, 7)

        val bScale = AuraStemNetWeights.BIAS_SCALE
        var bOff = 0
        fun takeBias(count: Int): FloatArray {
            val arr = FloatArray(count)
            for (i in 0 until count) {
                val lo = rawB[bOff].toInt() and 0xFF
                val hi = rawB[bOff + 1].toInt()
                val q16 = (hi shl 8) or lo
                arr[i] = q16 * bScale
                bOff += 2
            }
            return arr
        }

        bIn = takeBias(hidDim)
        bZ = takeBias(hidDim)
        bR = takeBias(hidDim)
        bN = takeBias(hidDim)
        bOut = takeBias(outDim)
    }

    fun reset() {
        hState.fill(0f)
    }

    /** Copies the current 32-dim causal GRU state into [dst] (for ONNX parity testing & fallback handoff). */
    fun copyHiddenStateTo(dst: FloatArray) {
        System.arraycopy(hState, 0, dst, 0, hidDim)
    }

    /** Restores the 32-dim causal GRU state from [src] without heap allocation (used on ONNX runtime fallback). */
    fun setHiddenState(src: FloatArray) {
        System.arraycopy(src, 0, hState, 0, hidDim)
    }

    /**
     * Runs one causal forward step with strictly zero heap allocations.
     * @param features Length-IN_DIM level-invariant acoustic-spatial feature vector.
     * @param outMasks Length-OUT_DIM output array receiving BANDS x STEMS soft masks (sum == 1 per band).
     */
    fun infer(features: FloatArray, outMasks: FloatArray) {
        val h = hidDim

        // Layer 1: x1 = tanh(features @ W_in + b_in)
        for (c in 0 until h) {
            var sum = bIn[c]
            var wIdx = c
            for (r in 0 until inDim) {
                sum += features[r] * wIn[wIdx]
                wIdx += h
            }
            x1[c] = tanh(sum.toDouble()).toFloat()
        }

        // Layer 2: Causal GRU gates z & r
        for (c in 0 until h) {
            var sz = bZ[c]
            var sr = bR[c]
            var wIdx = c
            for (r in 0 until h) {
                val xv = x1[r]
                val hv = hState[r]
                sz += xv * wZ[wIdx] + hv * uZ[wIdx]
                sr += xv * wR[wIdx] + hv * uR[wIdx]
                wIdx += h
            }
            val zg = sigmoid(sz)
            val rg = sigmoid(sr)
            zGate[c] = zg
            rGate[c] = rg
            rh[c] = rg * hState[c]
        }

        // Candidate n & state update h_next = (1 - z) * h + z * n
        for (c in 0 until h) {
            var sn = bN[c]
            var wIdx = c
            for (r in 0 until h) {
                sn += x1[r] * wN[wIdx] + rh[r] * uN[wIdx]
                wIdx += h
            }
            val nc = tanh(sn.toDouble()).toFloat()
            nCand[c] = nc
            val zg = zGate[c]
            hState[c] = (1f - zg) * hState[c] + zg * nc
        }

        // Layer 3: logits = h_next @ W_out + b_out -> per-band 4-stem Softmax
        for (c in 0 until outDim) {
            var sum = bOut[c]
            var wIdx = c
            for (r in 0 until h) {
                sum += hState[r] * wOut[wIdx]
                wIdx += outDim
            }
            logits[c] = sum
        }

        for (b in 0 until bands) {
            val o = b * stems
            var mx = logits[o]
            if (logits[o + 1] > mx) mx = logits[o + 1]
            if (logits[o + 2] > mx) mx = logits[o + 2]
            if (logits[o + 3] > mx) mx = logits[o + 3]
            val e0 = exp((logits[o] - mx).toDouble()).toFloat()
            val e1 = exp((logits[o + 1] - mx).toDouble()).toFloat()
            val e2 = exp((logits[o + 2] - mx).toDouble()).toFloat()
            val e3 = exp((logits[o + 3] - mx).toDouble()).toFloat()
            val inv = 1f / (e0 + e1 + e2 + e3 + 1e-12f)
            outMasks[o] = e0 * inv
            outMasks[o + 1] = e1 * inv
            outMasks[o + 2] = e2 * inv
            outMasks[o + 3] = e3 * inv
        }
    }

    private fun sigmoid(x: Float): Float {
        return if (x >= 0f) {
            (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()
        } else {
            val ex = exp(x.toDouble())
            (ex / (1.0 + ex)).toFloat()
        }
    }

    companion object {
        /** Minimal pure-Kotlin RFC 4648 Base64 decoder (works identically on Android & JVM without android.util.Base64). */
        internal fun decodeBase64(b64: String): ByteArray {
            val len = b64.length
            var pad = 0
            if (len >= 1 && b64[len - 1] == '=') pad++
            if (len >= 2 && b64[len - 2] == '=') pad++
            val outLen = (len * 3) / 4 - pad
            val out = ByteArray(outLen)
            var outIdx = 0
            var i = 0
            while (i + 3 < len) {
                val c0 = b64Val(b64[i])
                val c1 = b64Val(b64[i + 1])
                val c2 = b64Val(b64[i + 2])
                val c3 = b64Val(b64[i + 3])
                val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
                if (outIdx < outLen) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
                if (outIdx < outLen) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
                if (outIdx < outLen) out[outIdx++] = (triple and 0xFF).toByte()
                i += 4
            }
            return out
        }

        private fun b64Val(c: Char): Int = when (c) {
            in 'A'..'Z' -> c.code - 'A'.code
            in 'a'..'z' -> c.code - 'a'.code + 26
            in '0'..'9' -> c.code - '0'.code + 52
            '+' -> 62
            '/' -> 63
            else -> 0
        }
    }
}
