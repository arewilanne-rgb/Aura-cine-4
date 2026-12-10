package com.example.player.dsp

import kotlin.math.exp

/**
 * Real-time CPU budget guard measuring per-block execution via [System.nanoTime].
 * When smoothed load exceeds 70% of the real-time audio buffer budget, progressively
 * degrades heavy stages with click-free crossfade and hysteresis recovery:
 * - Tier 0: Full quality (STFT full rate + FDN + XTC)
 * - Tier 1: STFT reduced resolution/rate (1024 -> 512 / decimated hop)
 * - Tier 2: Micro-FDN smoothly faded out (early reflections preserved)
 * - Tier 3: Geometric XTC smoothly faded out
 */
class CpuBudgetGuard {
    @Volatile
    var cpuLoadRatio: Double = 0.0
        private set

    @Volatile
    var qualityTier: Int = 0
        private set

    @Volatile
    private var simulatedLoadRatio: Double? = null

    var fdnFade: Double = 1.0
        private set

    var xtcFade: Double = 1.0
        private set

    private var overBudgetStreak = 0
    private var underBudgetStreak = 0
    private var fadeAlpha = 0.002

    fun prepare(sampleRateHz: Double) {
        fadeAlpha = 1.0 - exp(-1.0 / (sampleRateHz * 0.025))
        reset()
    }

    fun reset() {
        cpuLoadRatio = 0.0
        qualityTier = 0
        fdnFade = 1.0
        xtcFade = 1.0
        overBudgetStreak = 0
        underBudgetStreak = 0
    }

    /** Deterministic hook for unit tests to simulate CPU load ratio (e.g. 0.85 for 85% budget). */
    fun setSimulatedCpuLoadRatio(ratio: Double?) {
        simulatedLoadRatio = ratio
    }

    fun onBlockCompleted(elapsedNs: Long, frameCount: Int, sampleRateHz: Double) {
        if (frameCount <= 0 || sampleRateHz <= 0.0) return
        val budgetNs = (frameCount.toDouble() / sampleRateHz) * 1_000_000_000.0
        val measured = simulatedLoadRatio ?: (elapsedNs.toDouble() / budgetNs.coerceAtLeast(1.0))
        val clamped = measured.coerceIn(0.0, 2.5)
        cpuLoadRatio = if (simulatedLoadRatio != null) {
            clamped
        } else {
            cpuLoadRatio + 0.18 * (clamped - cpuLoadRatio)
        }

        if (cpuLoadRatio > 0.70) {
            overBudgetStreak++
            underBudgetStreak = 0
            if (overBudgetStreak >= 3 && qualityTier < 3) {
                qualityTier++
                overBudgetStreak = 0
            }
        } else if (cpuLoadRatio < 0.52) {
            underBudgetStreak++
            overBudgetStreak = 0
            if (underBudgetStreak >= 12 && qualityTier > 0) {
                qualityTier--
                underBudgetStreak = 0
            }
        } else {
            overBudgetStreak = 0
            underBudgetStreak = 0
        }
    }

    /** Advances smooth crossfade weights per sample so tier transitions never click. */
    fun stepSample() {
        val fdnTarget = if (qualityTier >= 2) 0.0 else 1.0
        val xtcTarget = if (qualityTier >= 3) 0.0 else 1.0
        fdnFade += fadeAlpha * (fdnTarget - fdnFade)
        xtcFade += fadeAlpha * (xtcTarget - xtcFade)
        if (fdnFade < 1e-4 && fdnTarget == 0.0) fdnFade = 0.0
        if (fdnFade > 0.9999 && fdnTarget == 1.0) fdnFade = 1.0
        if (xtcFade < 1e-4 && xtcTarget == 0.0) xtcFade = 0.0
        if (xtcFade > 0.9999 && xtcTarget == 1.0) xtcFade = 1.0
    }
}
