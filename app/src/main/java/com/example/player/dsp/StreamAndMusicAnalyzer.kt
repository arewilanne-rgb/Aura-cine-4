package com.example.player.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * [LOOP 8 + LOOP 9] Zero-allocation real-time Stream Quality Profiler (`StreamAdapt`)
 * and Automatic Pure-Music Morphing detector (`musicPureScore`) for Native Aura Ciné.
 *
 * Strictly active ONLY on `AuraCalMode.NEXT` and `AuraCalMode.CUSTOM` (strictly 0.0 on `V66`/`CURRENT`).
 * Frozen below -42 dBFS (zero noise-floor lift in silence) with zero added latency.
 */
class StreamAndMusicAnalyzer {
    private var sampleRateHz = 48000.0

    // Dedicated zero-alloc analysis biquads (never shared with audio path)
    private val bodyBp = MonoBiquad()
    private val presBp = MonoBiquad()
    private val harshBp = MonoBiquad()

    // Per-block (64-sample) accumulators
    private var blkCount = 0
    private var blkTotSq = 0.0
    private var blkMidSq = 0.0
    private var blkSideSq = 0.0
    private var blkBodySq = 0.0
    private var blkPresSq = 0.0
    private var blkHarshSq = 0.0
    private var blkPk = 0.0

    // Control-rate (/64) smoothing coefficients
    private var aLufs = 0.0004
    private var aFeat = 0.0005
    private var aVoc = 0.0005
    private var aObs = 0.0016
    private var aOutAtk = 0.0030
    private var aOutRel = 0.0015
    private var aPkAtk = 0.037
    private var aPkRel = 0.00011
    private var aMusicUp = 0.0011
    private var aMusicDn = 0.0053

    private var aRngRel = 0.000074
    private var aSfNsVocAtk = 0.0074
    private var aSfNsVocRel = 0.00095
    private var ctrlDtSec = 64.0 / 48000.0

    // StreamAdapt slow internal state
    private var sfConf = 0.0
    private var sfActiveSec = 0.0
    private var sfVocObs = 0.0
    private var sfNsVocSlow = 0.0
    private var sfWidthObs = 0.0
    private var sfLufsSlow = -18.0
    private var sfLufsMin = -18.0
    private var sfLufsMax = -18.0
    private var sfCrestSlow = 12.0
    private var sfHarshSlow = 0.08
    private var sfWidthSlow = 0.25
    private var sfVocBrightSlow = 0.45
    private var sfPeakSlow = 0.0

    // Smoothed outputs written to DspFrame
    private var sfMacroGainDb = 0.0
    private var sfVoiceLift = 0.0
    private var sfHarshAssist = 0.0
    private var sfWidthBoost = 0.0
    private var sfDynLift = 0.0

    // Pure-Music smooth state (0..1)
    private var musicPureEnv = 0.0

    fun prepare(sampleRateHz: Double) {
        this.sampleRateHz = sampleRateHz
        bodyBp.setBandPass(sampleRateHz, 360.0, 0.85)
        presBp.setBandPass(sampleRateHz, 2200.0, 0.90)
        harshBp.setBandPass(sampleRateHz, 3400.0, 1.40)

        val dt = 64.0 / sampleRateHz
        val l8 = DspTuning.L8_StreamAdapt
        val l9 = DspTuning.L9_MusicPure
        aLufs = 1.0 - exp(-dt / l8.LUFS_TC_SEC)
        aFeat = 1.0 - exp(-dt / l8.FEAT_TC_SEC)
        aVoc = 1.0 - exp(-dt / l8.VOC_TC_SEC)
        aObs = 1.0 - exp(-dt / l8.OBS_TC_SEC)
        aOutAtk = 1.0 - exp(-dt / l8.OUT_ATK_SEC)
        aOutRel = 1.0 - exp(-dt / l8.OUT_REL_SEC)
        aPkAtk = 1.0 - exp(-dt / 0.035)
        aPkRel = 1.0 - exp(-dt / 12.0)
        ctrlDtSec = dt
        aRngRel = 1.0 - exp(-dt / 18.0)
        aSfNsVocAtk = 1.0 - exp(-dt / 0.18)
        aSfNsVocRel = 1.0 - exp(-dt / 1.40)
        aMusicUp = 1.0 - exp(-dt / l9.RISE_TC_SEC)
        aMusicDn = 1.0 - exp(-dt / l9.FALL_TC_SEC)
        reset()
    }

    fun reset() {
        bodyBp.resetState()
        presBp.resetState()
        harshBp.resetState()
        blkCount = 0
        blkTotSq = 0.0
        blkMidSq = 0.0
        blkSideSq = 0.0
        blkBodySq = 0.0
        blkPresSq = 0.0
        blkHarshSq = 0.0
        blkPk = 0.0
        sfConf = 0.0
        sfActiveSec = 0.0
        sfVocObs = 0.0
        sfNsVocSlow = 0.0
        sfWidthObs = 0.0
        sfLufsSlow = -18.0
        sfLufsMin = -18.0
        sfLufsMax = -18.0
        sfCrestSlow = 12.0
        sfHarshSlow = 0.08
        sfWidthSlow = 0.25
        sfVocBrightSlow = 0.45
        sfPeakSlow = 0.0
        sfMacroGainDb = 0.0
        sfVoiceLift = 0.0
        sfHarshAssist = 0.0
        sfWidthBoost = 0.0
        sfDynLift = 0.0
        musicPureEnv = 0.0
    }

    /** Per-sample zero-alloc feature accumulation (strictly skipped on V66 & CURRENT). */
    fun observeSample(frame: DspFrame) {
        if (!frame.isNextOrCustom) {
            frame.sfMacroGainDb = 0.0
            frame.sfVoiceLift = 0.0
            frame.sfHarshAssist = 0.0
            frame.sfWidthBoost = 0.0
            frame.sfDynLift = 0.0
            frame.sfConf = 0.0
            frame.musicPureScore = 0.0
            return
        }

        val l = frame.rawL
        val r = frame.rawR
        val m = 0.5 * (l + r)
        val s = 0.5 * (l - r)
        val pk = max(abs(l), abs(r))
        if (pk > blkPk) blkPk = pk
        blkTotSq += 0.5 * (l * l + r * r)
        blkMidSq += m * m
        blkSideSq += s * s

        val bBody = bodyBp.process(m)
        val bPres = presBp.process(m)
        val bHarsh = harshBp.process(m)
        blkBodySq += bBody * bBody
        blkPresSq += bPres * bPres
        blkHarshSq += bHarsh * bHarsh
        blkCount++

        frame.sfMacroGainDb = sfMacroGainDb
        frame.sfVoiceLift = sfVoiceLift
        frame.sfHarshAssist = sfHarshAssist
        frame.sfWidthBoost = sfWidthBoost
        frame.sfDynLift = sfDynLift
        frame.sfConf = sfConf
        frame.musicPureScore = musicPureEnv
    }

    /** Control-rate (/64) update of StreamAdapt & Automatic Pure-Music morphing. */
    fun updateControlRate(frame: DspFrame) {
        if (!frame.isNextOrCustom) {
            if (sfConf > 0.0 || musicPureEnv > 0.0) reset()
            frame.sfMacroGainDb = 0.0
            frame.sfVoiceLift = 0.0
            frame.sfHarshAssist = 0.0
            frame.sfWidthBoost = 0.0
            frame.sfDynLift = 0.0
            frame.sfConf = 0.0
            frame.musicPureScore = 0.0
            return
        }
        val n = blkCount.coerceAtLeast(1).toDouble()
        val meanTot = blkTotSq / n
        val meanMid = blkMidSq / n
        val meanSide = blkSideSq / n
        val meanBody = blkBodySq / n
        val meanPres = blkPresSq / n
        val meanHarsh = blkHarshSq / n
        val blockPeak = blkPk

        blkCount = 0
        blkTotSq = 0.0
        blkMidSq = 0.0
        blkSideSq = 0.0
        blkBodySq = 0.0
        blkPresSq = 0.0
        blkHarshSq = 0.0
        blkPk = 0.0

        val l8 = DspTuning.L8_StreamAdapt
        val totDb = 10.0 * log10(meanTot + 1e-12)
        val midRms = sqrt(meanMid + 1e-12)
        val bodyRms = sqrt(meanBody + 1e-12)
        val sideFrac = meanSide / (meanMid + meanSide + 1e-12)

        sfPeakSlow += (if (blockPeak > sfPeakSlow) aPkAtk else aPkRel) * (blockPeak - sfPeakSlow)

        // --- [LOOP 9] Automatic Pure-Music Detector ---
        // Requires real Mid presence + musical warmth/tonality + low speech modulation; vetoed on >15.5 dB climaxes & pure Side probes
        val midPresence = smoothStep(0.010, 0.035, midRms)
        val tonalOrWarm = max(smoothStep(0.18, 0.45, frame.stftHarmonicity), smoothStep(0.012, 0.042, bodyRms))
        // True spoken speech = (STFT vocal gate WITH centered syllabic articulation) OR (strictly centered dry voice)
        val l1 = DspTuning.L1_FloorAndVocal
        val modulatedSpeech = frame.stftVocGate *
            smoothStep(0.16, 0.42, frame.stftSyllabicMod) *
            smoothStep(0.52, 0.78, frame.centerPurityEnv)
        val dryMonoSpeech = frame.vocGateSmooth * smoothStep(0.76, 0.92, frame.centerPurityEnv)
        val neuralUnderscoredSpeech = frame.stemVoice *
            smoothStep(l1.VOC_NAT_SING_SYLL_LO, l1.VOC_NAT_SING_SYLL_HI, frame.stftSyllabicMod) *
            smoothStep(0.38, 0.68, frame.stftCoherence)
        val speechEvidence = max(max(modulatedSpeech, dryMonoSpeech), neuralUnderscoredSpeech)
        val notSpeech = 1.0 - smoothStep(0.18, 0.48, speechEvidence)
        val neuralMusicCue = frame.stemMusic * (1.0 - 0.85 * frame.stemVoice) * frame.stemMusicMaskFull *
            smoothStep(0.008, 0.030, bodyRms)
        val musicTexture = min(
            1.0,
            0.88 * smoothStep(0.06, 0.24, sideFrac) * tonalOrWarm +
                0.55 * smoothStep(0.018, 0.060, bodyRms) * smoothStep(0.22, 0.52, frame.stftHarmonicity) +
                0.55 * neuralMusicCue * tonalOrWarm,
        )
        val climaxGuard = 1.0 - smoothStep(15.5, 18.0, frame.inCrestDbLive)
        val activeSignal = smoothStep(l8.ACT_FLOOR_DB, -34.0, totDb)
        val musicTarget = (activeSignal * midPresence * notSpeech * musicTexture * climaxGuard).coerceIn(0.0, 1.0)
        musicPureEnv += (if (musicTarget > musicPureEnv) aMusicUp else aMusicDn) * (musicTarget - musicPureEnv)

        // --- [LOOP 8] Real-Time Stream Quality Profiler (frozen below -42 dBFS) ---
        if (totDb > l8.ACT_FLOOR_DB) {
            val lufsSample = (-0.691 + 10.0 * log10(meanTot + 1e-12)).coerceIn(-36.0, -4.0)
            val crestSample = frame.inCrestDbLive.coerceIn(3.5, 20.0)
            if (sfActiveSec < 0.25) {
                sfLufsSlow = lufsSample
                sfLufsMin = lufsSample
                sfLufsMax = lufsSample
                sfCrestSlow = crestSample
            } else {
                sfLufsSlow += aLufs * (lufsSample - sfLufsSlow)
                sfLufsMin += (if (lufsSample < sfLufsMin) aObs * 0.35 else aRngRel) * (lufsSample - sfLufsMin)
                sfLufsMax += (if (lufsSample > sfLufsMax) aObs * 0.35 else aRngRel) * (lufsSample - sfLufsMax)
            }
            sfActiveSec += ctrlDtSec
            sfConf = min(1.0, sfConf + aObs * (1.0 - sfConf))

            if (totDb > -36.0) {
                sfCrestSlow += aFeat * (crestSample - sfCrestSlow)
                val harshFrac = (meanHarsh / (meanMid + 1e-12)).coerceIn(0.0, 0.75)
                sfHarshSlow += aFeat * (harshFrac - sfHarshSlow)
            }

            if (totDb > -38.0 && frame.vocGateSmooth < 0.35) {
                if (sfWidthObs < 1e-3) {
                    sfWidthSlow = sideFrac
                } else {
                    sfWidthSlow += aFeat * (sideFrac - sfWidthSlow)
                }
                sfWidthObs = min(1.0, sfWidthObs + aObs * (1.0 - sfWidthObs))
            }

            if (frame.vocGateSmooth > 0.26 && totDb > -38.0 && frame.centerPurityEnv > 0.52 && meanBody > 1e-7) {
                val presRatio = (sqrt(meanPres + 1e-12) / (bodyRms + 1e-6)).coerceIn(0.0, 2.5)
                if (sfVocObs < 1e-3) {
                    sfVocBrightSlow = presRatio
                } else {
                    sfVocBrightSlow += aVoc * (presRatio - sfVocBrightSlow)
                }
                sfVocObs = min(1.0, sfVocObs + aObs * 1.4 * (1.0 - sfVocObs))
            }
        }

        val cW = smoothStep(0.10, 0.65, sfConf)
        val quietNeed = 1.0 - smoothStep(l8.LUFS_LO_FULL, l8.LUFS_LO_DEAD, sfLufsSlow)
        val headroomGuard = (1.0 - smoothStep(0.18, 0.36, sfPeakSlow)) * (1.0 - smoothStep(13.5, 17.5, sfCrestSlow))
        val loudNeed = smoothStep(l8.LUFS_HI_DEAD, l8.LUFS_HI_FULL, sfLufsSlow)
        val sfDynSpanDb = max(0.0, sfLufsMax - sfLufsMin)
        val macroTimeW = smoothStep(3.0, 4.8, sfActiveSec)
        val macroDynScale = 1.0 - smoothStep(4.0, 8.0, sfDynSpanDb)
        val nsVocNow = frame.stemVoice
        sfNsVocSlow += (if (nsVocNow > sfNsVocSlow) aSfNsVocAtk else aSfNsVocRel) * (nsVocNow - sfNsVocSlow)
        val musCrescGuard = 1.0 - 0.85 * smoothStep(0.20, 0.55, max(musicPureEnv, neuralMusicCue)) *
            (1.0 - smoothStep(0.10, 0.26, max(nsVocNow, sfNsVocSlow)))
        val tMacro = cW * macroTimeW * macroDynScale * l8.MACRO_MAX_DB * (quietNeed * headroomGuard * musCrescGuard - loudNeed)
        val tHarsh = cW * smoothStep(0.18, 0.36, sfHarshSlow)
        val vocObsW = smoothStep(0.08, 0.55, sfVocObs)
        val tVoc = cW * vocObsW * (1.0 - smoothStep(0.16, 0.48, sfVocBrightSlow)) *
            (1.0 - 0.85 * tHarsh) * (1.0 - 0.70 * musicPureEnv)
        val tWidth = cW * smoothStep(0.08, 0.55, sfWidthObs) * (1.0 - smoothStep(0.03, 0.18, sfWidthSlow))
        val tDyn = cW * (1.0 - smoothStep(5.2, 9.2, sfCrestSlow)) * smoothStep(-34.0, -22.0, sfLufsSlow)

        sfMacroGainDb += (if (abs(tMacro) > abs(sfMacroGainDb)) aOutAtk else aOutRel) * (tMacro - sfMacroGainDb)
        sfHarshAssist += (if (tHarsh > sfHarshAssist) aOutAtk else aOutRel) * (tHarsh - sfHarshAssist)
        sfVoiceLift += (if (tVoc > sfVoiceLift) aOutAtk else aOutRel) * (tVoc - sfVoiceLift)
        sfWidthBoost += (if (tWidth > sfWidthBoost) aOutAtk else aOutRel) * (tWidth - sfWidthBoost)
        sfDynLift += (if (tDyn > sfDynLift) aOutAtk else aOutRel) * (tDyn - sfDynLift)

        frame.sfMacroGainDb = sfMacroGainDb
        frame.sfVoiceLift = sfVoiceLift
        frame.sfHarshAssist = sfHarshAssist
        frame.sfWidthBoost = sfWidthBoost
        frame.sfDynLift = sfDynLift
        frame.sfConf = sfConf
        frame.musicPureScore = musicPureEnv
    }
}
