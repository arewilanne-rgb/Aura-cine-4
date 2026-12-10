package com.example.player.dsp

import com.example.data.AuraCalMode
import com.example.data.AuraSoundLook
import com.example.data.AuraSpaceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CpuBudgetGuardTest {

    private val sampleRate = 48000.0

    @Test
    fun degradesProgressivelyAbove70PercentHoldsInDeadbandAndRecoversBelow52Percent() {
        val guard = CpuBudgetGuard()
        guard.prepare(sampleRate)

        val blockFrames = 512
        val budgetNs = ((blockFrames.toDouble() / sampleRate) * 1_000_000_000.0).toLong()

        // 1. Measured real timing (no simulated override): 85% load ramps EMA past 0.70 and climbs 0 -> 1 -> 2 -> 3
        val highNs = (budgetNs * 0.90).toLong()
        val seenTiers = mutableSetOf(guard.qualityTier)
        for (b in 0 until 30) {
            guard.onBlockCompleted(highNs, blockFrames, sampleRate)
            seenTiers.add(guard.qualityTier)
        }
        assertEquals("Overload must visit all tiers 0, 1, 2, 3 progressively", setOf(0, 1, 2, 3), seenTiers)
        assertEquals("Sustained >70% load must reach max Tier 3", 3, guard.qualityTier)

        // 2. Hysteresis deadband (52%..70%): must hold Tier 2/3 strictly with ZERO flapping
        guard.setSimulatedCpuLoadRatio(0.61)
        for (b in 0 until 40) {
            guard.onBlockCompleted(0L, blockFrames, sampleRate)
            assertEquals("Deadband 52%-70% must hold tier without flapping (block=$b)", 3, guard.qualityTier)
        }

        // 3. Recovery below 52%: requires 12 consecutive blocks per tier step (3 -> 2 -> 1 -> 0)
        guard.setSimulatedCpuLoadRatio(0.35)
        for (b in 1..11) {
            guard.onBlockCompleted(0L, blockFrames, sampleRate)
            assertEquals("Must not recover before 12 hysteresis blocks (block=$b)", 3, guard.qualityTier)
        }
        guard.onBlockCompleted(0L, blockFrames, sampleRate) // 12th block
        assertEquals("12th low-load block must step Tier 3 -> 2", 2, guard.qualityTier)

        for (b in 0 until 24) {
            guard.onBlockCompleted(0L, blockFrames, sampleRate)
        }
        assertEquals("Continued <52% load must recover cleanly back to Tier 0", 0, guard.qualityTier)
    }

    @Test
    fun fadeWeightsRampMonotonicallyAndSnapCleanlyToBounds() {
        val guard = CpuBudgetGuard()
        guard.prepare(sampleRate)

        // Drive to Tier 2 (fdnFade -> 0.0, xtcFade stays 1.0)
        guard.setSimulatedCpuLoadRatio(0.85)
        repeat(6) { guard.onBlockCompleted(0L, 512, sampleRate) }
        assertEquals(2, guard.qualityTier)

        var prevFdn = guard.fdnFade
        for (n in 0 until 12000) {
            guard.stepSample()
            assertTrue("fdnFade must decrease monotonically (prev=$prevFdn, cur=${guard.fdnFade})", guard.fdnFade <= prevFdn + 1e-12)
            assertTrue("fdnFade must stay in [0, 1]", guard.fdnFade in 0.0..1.0)
            assertEquals("xtcFade must remain 1.0 at Tier 2", 1.0, guard.xtcFade, 1e-9)
            prevFdn = guard.fdnFade
        }
        assertEquals("fdnFade must snap cleanly to 0.0 after settling", 0.0, guard.fdnFade, 0.0)

        // Drive to Tier 3 (xtcFade -> 0.0)
        repeat(3) { guard.onBlockCompleted(0L, 512, sampleRate) }
        assertEquals(3, guard.qualityTier)

        var prevXtc = guard.xtcFade
        for (n in 0 until 12000) {
            guard.stepSample()
            assertTrue("xtcFade must decrease monotonically (prev=$prevXtc, cur=${guard.xtcFade})", guard.xtcFade <= prevXtc + 1e-12)
            assertTrue("xtcFade must stay in [0, 1]", guard.xtcFade in 0.0..1.0)
            prevXtc = guard.xtcFade
        }
        assertEquals("xtcFade must snap cleanly to 0.0 after settling", 0.0, guard.xtcFade, 0.0)

        // Recover to Tier 0 and confirm monotonic ramp back to 1.0
        guard.setSimulatedCpuLoadRatio(0.25)
        repeat(36) { guard.onBlockCompleted(0L, 512, sampleRate) }
        assertEquals(0, guard.qualityTier)

        prevFdn = guard.fdnFade
        prevXtc = guard.xtcFade
        for (n in 0 until 15000) {
            guard.stepSample()
            assertTrue("fdnFade recovery must be monotonic", guard.fdnFade >= prevFdn - 1e-12)
            assertTrue("xtcFade recovery must be monotonic", guard.xtcFade >= prevXtc - 1e-12)
            prevFdn = guard.fdnFade
            prevXtc = guard.xtcFade
        }
        assertEquals("fdnFade must snap cleanly back to 1.0", 1.0, guard.fdnFade, 0.0)
        assertEquals("xtcFade must snap cleanly back to 1.0", 1.0, guard.xtcFade, 0.0)
    }

    @Test
    fun tierTransitionsInDspChainProduceZeroAudioClick() {
        val chain = DspChain()
        val guard = CpuBudgetGuard()
        chain.prepare(sampleRate)
        guard.prepare(sampleRate)

        val f = chain.frame
        f.calMode = AuraCalMode.NEXT
        f.modeIdx = 3
        f.isNextOrCustom = true
        f.isV66 = false
        f.isAutoLook = false
        f.isBaselineLook = true
        f.isExternalEffective = false
        f.isLandscape = true
        f.abMatchEnabled = false
        f.hrtfActive = false
        f.look = LookSpec.NEUTRAL
        f.deviceProfile = DeviceProfileSpec.TAB_S8_ULTRA
        f.voiceNorm = 0.65
        f.voiceChestSpanDb = 2.3
        f.widthGainSm = 1.45
        f.roomMixSm = 0.24
        f.rearMixSm = 0.14
        f.domeMixSm = 0.10
        f.xtcMixSm = 0.42
        f.xtcTapF = 6.5
        f.xtcLpA = 0.28
        f.subBoostSm = 0.14
        f.midGainSm = 1.06
        f.lookOutGainLinSm = 1.0
        f.deviceEqMixSm = 1.0
        f.dolbyEnvGainSm = 0.18
        f.fdnPollLp = 0.36
        f.abGainLinSm = 1.0

        chain.ensureFilters(
            calMode = AuraCalMode.NEXT,
            look = AuraSoundLook.NONE,
            space = AuraSpaceMode.AURA,
            voice = 0.65f,
            immersion = 0.85f,
            heightSound = true,
            calSighDetail = 1.0f,
            calAmbClarity = 1.0f,
            deviceProfile = DeviceProfileSpec.TAB_S8_ULTRA,
        )

        val blockFrames = 512
        var sampleIdx = 0
        var prevL = 0.0
        var prevR = 0.0
        var baselineMaxStep = 0.0
        var transitionMaxStep = 0.0
        val observedTransitions = mutableListOf<Pair<Int, Int>>()

        fun runBlocks(count: Int, simLoad: Double, recordBaseline: Boolean) {
            guard.setSimulatedCpuLoadRatio(simLoad)
            for (b in 0 until count) {
                val tierBefore = guard.qualityTier
                for (i in 0 until blockFrames) {
                    guard.stepSample()
                    f.fdnCpuFade = guard.fdnFade
                    f.xtcCpuFade = guard.xtcFade
                    f.qualityTier = guard.qualityTier

                    val t = sampleIdx.toDouble() / sampleRate
                    val mid = 0.14 * sin(2.0 * PI * 280.0 * t) + 0.08 * sin(2.0 * PI * 1120.0 * t)
                    val side = 0.12 * sin(2.0 * PI * 640.0 * t) + 0.06 * sin(2.0 * PI * 2400.0 * t)
                    chain.processSample(
                        rawL = mid + side,
                        rawR = mid - side,
                        effPlaneSep = 1.0,
                        effAmb = 1.0,
                        voiceSetting = 0.65,
                        reducedCpuTier = guard.qualityTier >= 1,
                    )
                    val curL = f.outL.toDouble()
                    val curR = f.outR.toDouble()
                    assertTrue("Non-finite output during CPU transition", curL.isFinite() && curR.isFinite())
                    assertTrue("Clipped output during CPU transition", abs(curL) <= 1.0 && abs(curR) <= 1.0)
                    if (recordBaseline && b >= 4) {
                        val step = maxOf(abs(curL - prevL), abs(curR - prevR))
                        if (step > baselineMaxStep) baselineMaxStep = step
                    } else if (!recordBaseline) {
                        val step = maxOf(abs(curL - prevL), abs(curR - prevR))
                        if (step > transitionMaxStep) transitionMaxStep = step
                    }
                    prevL = curL
                    prevR = curR
                    sampleIdx++
                }
                guard.onBlockCompleted(0L, blockFrames, sampleRate)
                val tierAfter = guard.qualityTier
                if (tierAfter != tierBefore) {
                    observedTransitions.add(tierBefore to tierAfter)
                }
            }
        }

        // Warm-up at Tier 0 (measure steady continuous slope) -> degrade 0->1->2->3 -> settle -> recover 3->2->1->0
        runBlocks(10, 0.25, recordBaseline = true)
        runBlocks(20, 0.88, recordBaseline = false)
        runBlocks(8, 0.88, recordBaseline = false)
        runBlocks(48, 0.25, recordBaseline = false)

        val expected = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 2, 2 to 1, 1 to 0)
        assertEquals("Must traverse every CPU quality tier boundary cleanly", expected, observedTransitions)
        assertTrue(
            "CPU tier transitions (0->1->2->3->2->1->0) must add zero click above steady signal slope " +
                "(baseline=$baselineMaxStep, transition=$transitionMaxStep)",
            transitionMaxStep <= baselineMaxStep * 1.15 + 0.005,
        )
    }

    @Test
    fun prepareResetsDegradedTierAndFadeWeightsToCleanInitialState() {
        val guard = CpuBudgetGuard()
        guard.prepare(sampleRate)
        guard.setSimulatedCpuLoadRatio(0.92)
        repeat(12) { guard.onBlockCompleted(0L, 512, sampleRate) }
        repeat(12000) { guard.stepSample() }
        assertEquals("Must reach degraded Tier 3 before prepare()", 3, guard.qualityTier)
        assertEquals("fdnFade must be muted at Tier 3", 0.0, guard.fdnFade, 0.0)
        assertEquals("xtcFade must be muted at Tier 3", 0.0, guard.xtcFade, 0.0)

        // Format change triggers prepare(newSampleRate) without an explicit reset() call
        guard.prepare(96000.0)
        assertEquals("prepare() must reset qualityTier back to Tier 0", 0, guard.qualityTier)
        assertEquals("prepare() must restore fdnFade to 1.0", 1.0, guard.fdnFade, 0.0)
        assertEquals("prepare() must restore xtcFade to 1.0", 1.0, guard.xtcFade, 0.0)
        assertEquals("prepare() must reset cpuLoadRatio to 0.0", 0.0, guard.cpuLoadRatio, 0.0)
    }
}
