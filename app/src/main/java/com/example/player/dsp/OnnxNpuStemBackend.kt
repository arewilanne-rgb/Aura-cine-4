package com.example.player.dsp

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet

/**
 * Hardware-accelerated ONNX Runtime Android NPU/NNAPI inference backend for `aura_stem4_int8.onnx`.
 *
 * Execution provider priority on Galaxy Tab S8 Ultra (Snapdragon 8 Gen 1 Hexagon NPU / Adreno GPU):
 *  1. ONNX Runtime + NNAPI Execution Provider (`ONNX-NNAPI-NPU`)
 *  2. ONNX Runtime + XNNPACK (`ONNX-XNNPACK`)
 *  3. ONNX Runtime + CPU (`ONNX-CPU`)
 *  4. Bit-identical zero-allocation Kotlin INT8 fallback (`INT8-Causal-CPU`) when JNI is unavailable (JVM tests).
 */
class OnnxNpuStemBackend {
    private val fallbackNet = CausalStemNetInt8()

    @Volatile
    private var ortEnv: OrtEnvironment? = null

    @Volatile
    private var ortSession: OrtSession? = null

    @Volatile
    var backendName: String = "INT8-Causal-CPU"
        private set

    @Volatile
    var isNpuAccelerated: Boolean = false
        private set

    @Volatile
    private var consecutiveRuntimeErrors: Int = 0

    // Pre-allocated direct buffers for zero-copy ONNX Runtime tensor wrapping on worker thread
    private val featBuf: FloatBuffer = ByteBuffer
        .allocateDirect(AuraStemNetWeights.IN_DIM * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val hBuf: FloatBuffer = ByteBuffer
        .allocateDirect(AuraStemNetWeights.HID_DIM * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val featShape = longArrayOf(1L, AuraStemNetWeights.IN_DIM.toLong())
    private val hShape = longArrayOf(1L, AuraStemNetWeights.HID_DIM.toLong())
    private val hState = FloatArray(AuraStemNetWeights.HID_DIM)

    /**
     * Loads `assets/aura/aura_stem4_int8.onnx` and initializes the fastest available hardware EP.
     * Safe to call off the audio thread; falls back cleanly on JVM or devices without NNAPI.
     */
    @Synchronized
    fun initializeFromAssets(context: Context, assetPath: String = DEFAULT_MODEL_ASSET): Boolean {
        if (ortSession != null) return true
        val modelBytes = runCatching {
            context.assets.open(assetPath).use { it.readBytes() }
        }.getOrNull() ?: return false
        return initializeFromBytes(modelBytes)
    }

    @Synchronized
    fun initializeFromBytes(modelBytes: ByteArray): Boolean {
        if (ortSession != null) return true
        val env = runCatching { OrtEnvironment.getEnvironment() }.getOrNull() ?: return false
        consecutiveRuntimeErrors = 0

        // 1. Try NNAPI Execution Provider (Qualcomm Hexagon NPU / GPU on Tab S8 Ultra)
        val nnapiSession = runCatching {
            OrtSession.SessionOptions().use { opts ->
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                opts.setIntraOpNumThreads(1)
                opts.addNnapi(EnumSet.noneOf(NNAPIFlags::class.java))
                env.createSession(modelBytes, opts)
            }
        }.getOrNull()
        if (nnapiSession != null) {
            ortEnv = env
            ortSession = nnapiSession
            backendName = "ONNX-NNAPI-NPU"
            isNpuAccelerated = true
            return true
        }

        // 2. Try XNNPACK Execution Provider (ARM NEON INT8/FP32 fast path)
        val xnnSession = runCatching {
            OrtSession.SessionOptions().use { opts ->
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                opts.setIntraOpNumThreads(1)
                opts.addXnnpack(mapOf("intra_op_num_threads" to "1"))
                env.createSession(modelBytes, opts)
            }
        }.getOrNull()
        if (xnnSession != null) {
            ortEnv = env
            ortSession = xnnSession
            backendName = "ONNX-XNNPACK"
            isNpuAccelerated = false
            return true
        }

        // 3. Try ONNX Runtime CPU Execution Provider
        val cpuSession = runCatching {
            OrtSession.SessionOptions().use { opts ->
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                opts.setIntraOpNumThreads(1)
                env.createSession(modelBytes, opts)
            }
        }.getOrNull()
        if (cpuSession != null) {
            ortEnv = env
            ortSession = cpuSession
            backendName = "ONNX-CPU"
            isNpuAccelerated = false
            return true
        }

        backendName = "INT8-Causal-CPU"
        isNpuAccelerated = false
        return false
    }

    fun reset() {
        hState.fill(0f)
        fallbackNet.reset()
    }

    /**
     * Runs one causal inference step (called exclusively on background NPU worker thread or synchronous test path).
     */
    fun infer(features: FloatArray, outMasks: FloatArray) {
        val env = ortEnv
        val session = ortSession
        if (env == null || session == null) {
            fallbackNet.infer(features, outMasks)
            return
        }

        val ok = runCatching {
            featBuf.clear()
            featBuf.put(features, 0, AuraStemNetWeights.IN_DIM)
            featBuf.rewind()
            hBuf.clear()
            hBuf.put(hState, 0, AuraStemNetWeights.HID_DIM)
            hBuf.rewind()

            OnnxTensor.createTensor(env, featBuf, featShape).use { fTensor ->
                OnnxTensor.createTensor(env, hBuf, hShape).use { hTensor ->
                    val inputs = mapOf("features" to fTensor, "h_in" to hTensor)
                    session.run(inputs).use { results ->
                        val masksOut = results[0] as OnnxTensor
                        val hOut = results[1] as OnnxTensor
                        val mFb = masksOut.floatBuffer
                        mFb.rewind()
                        mFb.get(outMasks, 0, AuraStemNetWeights.OUT_DIM)
                        val hFb = hOut.floatBuffer
                        hFb.rewind()
                        hFb.get(hState, 0, AuraStemNetWeights.HID_DIM)
                    }
                }
            }
        }.isSuccess

        if (ok) {
            consecutiveRuntimeErrors = 0
        } else {
            // Seamless stateful handoff to bit-identical Kotlin INT8 kernel on transient NNAPI/ORT error
            fallbackNet.setHiddenState(hState)
            fallbackNet.infer(features, outMasks)
            fallbackNet.copyHiddenStateTo(hState)
            if (++consecutiveRuntimeErrors >= MAX_CONSECUTIVE_ORT_ERRORS) {
                close()
            }
        }
    }

    @Synchronized
    fun close() {
        runCatching { ortSession?.close() }
        ortSession = null
        ortEnv = null
        consecutiveRuntimeErrors = 0
        backendName = "INT8-Causal-CPU"
        isNpuAccelerated = false
    }

    companion object {
        const val DEFAULT_MODEL_ASSET = "aura/aura_stem4_int8.onnx"
        private const val MAX_CONSECUTIVE_ORT_ERRORS = 3
    }
}
