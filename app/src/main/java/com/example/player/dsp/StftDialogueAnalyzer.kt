package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation 3-Stream STFT Wiener Spectral Separator + 8-band Bark (150 Hz–5 kHz) Dialogue Priority
 * + Inter-Channel Coherence, F0/Harmonicity Estimator, and Speaker-Change Detector.
 *
 * Supports CPU Tier >= 1 adaptive analysis decimation (halving Wiener/F0 analysis frequency while keeping
 * overlap-add reconstruction 100% phase-continuous and click-free).
 */
class StftDialogueAnalyzer {
    var vfN: Int = 512
        private set
    var vfH: Int = 256
        private set
    private var vfNM: Int = 511
    private var sampleRateHz: Double = 48000.0
    private var binHz: Double = 48000.0 / 512.0

    private var inW = 0
    private var hopCnt = 0
    private var hopToggle = 0
    private var inRingL = FloatArray(512)
    private var inRingR = FloatArray(512)
    private var accL = DoubleArray(512)
    private var accR = DoubleArray(512)
    private var fftRe = DoubleArray(512)
    private var fftIm = DoubleArray(512)
    private var fftWin = DoubleArray(512)
    private var fftBr = IntArray(512)
    private var fftCos = DoubleArray(256)
    private var fftSin = DoubleArray(256)

    private var stftPll = DoubleArray(256)
    private var stftPrr = DoubleArray(256)
    private var stftPlrRe = DoubleArray(256)
    private var stftPlrIm = DoubleArray(256)
    private var stftPmc = DoubleArray(256)
    private var stftFlC = DoubleArray(256) { 1.0 }
    private var stftSpC = DoubleArray(256)
    private var stftSpCs = DoubleArray(256)
    private var stftWVoc = DoubleArray(256)
    private var stftBarkLo = IntArray(256) { -1 }
    private var stftBarkHi = IntArray(256) { -1 }
    private var stftBarkWLo = DoubleArray(256)
    private var stftBarkWHi = DoubleArray(256)
    private val eBarkC = DoubleArray(8)
    private val eBarkBg = DoubleArray(8)
    val barkDuck = DoubleArray(8)

    // [LOOP 10] On-Device AI 4-Stem Separator (16-band level-invariant feature buffers, zero-alloc)
    val neuralSeparator = NeuralStemSeparator()
    private var nsBinBand = IntArray(256) { -1 }
    // [Palier 1A] Raised-cosine 16-band interpolation tables & zero-alloc STFT spectral-mask sidechain buffers
    internal var nsBandLo = IntArray(256) { -1 }
        private set
    internal var nsBandHi = IntArray(256) { -1 }
        private set
    internal var nsBandWLo = DoubleArray(256)
        private set
    internal var nsBandWHi = DoubleArray(256)
        private set
    internal var nsBassTaper = DoubleArray(256)
        private set
    private var stemRe = DoubleArray(512)
    private var stemIm = DoubleArray(512)
    private var accStemAmb = DoubleArray(512)
    private var accStemBass = DoubleArray(512)
    private var nsBinV = DoubleArray(256)
    private var nsBinX = DoubleArray(256)
    private var nsBinM = DoubleArray(256)
    private var nsBinA = DoubleArray(256)
    private var nsBinTmp = DoubleArray(256)
    private val nsBandE = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandInPhNum = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandPanNum = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandPeak = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandSumE = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandCnt = IntArray(AuraStemNetWeights.BANDS)
    private val nsBandFastE = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandSlowE = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsPrevBandE = DoubleArray(AuraStemNetWeights.BANDS)
    private val nsBandEF = FloatArray(AuraStemNetWeights.BANDS)
    private val nsFeatures = FloatArray(AuraStemNetWeights.IN_DIM)
    private val nsIsBroad = BooleanArray(AuraStemNetWeights.BANDS) { b ->
        val edges = AuraStemNetWeights.BAND_EDGES_HZ
        val fc = sqrt(edges[b] * edges[b + 1])
        fc in 220.0..13000.0
    }
    private var nsEnvFast = 0.0
    private var nsEnvSlow = 0.0
    private var nsEnvFastA = 0.40
    private var nsEnvSlowA = 0.08
    private var nsBandFastA = 0.20
    private var nsBandSlowA = 0.02
    private var nsHasPrevBand = false

    // Precomputed F0 candidates spanning human speech (90 Hz .. 340 Hz)
    private val f0CandidatesHz = doubleArrayOf(
        92.0, 104.0, 117.0, 131.0, 147.0, 165.0, 185.0, 208.0,
        233.0, 260.0, 290.0, 325.0,
    )

    private var stftACoh = 0.85
    private var stftAFlM = 0.74
    private var stftFlRise = 1.003
    private var stftASpRel = 0.036
    private var stftABarkUp = 0.18
    private var stftABarkDn = 0.024
    private var speakerDecay = 0.92

    var stftVocGate: Double = 0.0
        private set
    var stftCenterPurity: Double = 1.0
        private set
    var stftHarmonicity: Double = 0.0
        private set
    var stftCoherence: Double = 1.0
        private set
    var speakerChangeScore: Double = 0.0
        private set
    var barkSideDuckAvg: Double = 0.0
        private set

    var stftSyllabicMod: Double = 0.0
        private set
    var orchSpectralComplex: Double = 0.0
        private set
    var nsBroadbandGate: Double = 0.0
        private set

    private var prevSpeakerF0Hz = 0.0
    private var prevSpeakerCentroidHz = 0.0
    private var activeSpeechHops = 0
    private var syllFastEnv = 0.0
    private var syllSlowEnv = 0.0
    private var syllModEnv = 0.0
    private var aSyllFast = 0.35
    private var aSyllSlow = 0.06
    private var aSyllModAtk = 0.14
    private var aSyllModRel = 0.05

    // Sample outputs from last pushSample call (zero-alloc)
    var outSigL: Double = 0.0
        private set
    var outSigR: Double = 0.0
        private set
    var outRefAlignedL: Double = 0.0
        private set
    var outRefAlignedR: Double = 0.0
        private set
    var outStemAmb: Double = 0.0
        private set
    var outStemBassNonVoc: Double = 0.0
        private set

    fun prepare(fs: Double) {
        sampleRateHz = fs
        val n = when {
            fs > 100000.0 -> 2048
            fs >= 32000.0 -> 1024
            else -> 512
        }
        val h = n shr 1
        vfN = n
        vfH = h
        vfNM = n - 1
        binHz = fs / n

        if (inRingL.size != n) {
            inRingL = FloatArray(n)
            inRingR = FloatArray(n)
            accL = DoubleArray(n)
            accR = DoubleArray(n)
            fftRe = DoubleArray(n)
            fftIm = DoubleArray(n)
            fftWin = DoubleArray(n)
            fftBr = IntArray(n)
            stemRe = DoubleArray(n)
            stemIm = DoubleArray(n)
            accStemAmb = DoubleArray(n)
            accStemBass = DoubleArray(n)
        }
        if (fftCos.size != h) {
            fftCos = DoubleArray(h)
            fftSin = DoubleArray(h)
            stftPll = DoubleArray(h)
            stftPrr = DoubleArray(h)
            stftPlrRe = DoubleArray(h)
            stftPlrIm = DoubleArray(h)
            stftPmc = DoubleArray(h)
            stftFlC = DoubleArray(h) { 1.0 }
            stftSpC = DoubleArray(h)
            stftSpCs = DoubleArray(h)
            stftWVoc = DoubleArray(h)
            stftBarkLo = IntArray(h) { -1 }
            stftBarkHi = IntArray(h) { -1 }
            stftBarkWLo = DoubleArray(h)
            stftBarkWHi = DoubleArray(h)
            nsBinBand = IntArray(h) { -1 }
            nsBandLo = IntArray(h) { -1 }
            nsBandHi = IntArray(h) { -1 }
            nsBandWLo = DoubleArray(h)
            nsBandWHi = DoubleArray(h)
            nsBassTaper = DoubleArray(h)
            nsBinV = DoubleArray(h)
            nsBinX = DoubleArray(h)
            nsBinM = DoubleArray(h)
            nsBinA = DoubleArray(h)
            nsBinTmp = DoubleArray(h)
        }

        var bits = 0
        while ((1 shl bits) < n) bits++
        for (j in 0 until n) {
            fftWin[j] = sqrt(0.5 * (1.0 - cos(2.0 * PI * j / n)))
            var x = j
            var y = 0
            for (b in 0 until bits) {
                y = (y shl 1) or (x and 1)
                x = x shr 1
            }
            fftBr[j] = y
        }

        val hopS = h / fs
        // 8 Bark bands spanning strictly 150 Hz – 5 kHz with raised-cosine inter-band transitions
        val bMids = doubleArrayOf(210.0, 355.0, 570.0, 900.0, 1425.0, 2200.0, 3175.0, 4350.0)
        val nsEdges = AuraStemNetWeights.BAND_EDGES_HZ
        val nsMids = DoubleArray(AuraStemNetWeights.BANDS) { b ->
            sqrt(nsEdges[b] * nsEdges[b + 1])
        }
        for (k in 0 until h) {
            fftCos[k] = cos(2.0 * PI * k / n)
            fftSin[k] = sin(2.0 * PI * k / n)
            val f = k * binHz
            nsBinBand[k] = -1
            if (k > 0) {
                for (nb in 0 until AuraStemNetWeights.BANDS) {
                    if (f >= nsEdges[nb] && f < nsEdges[nb + 1]) {
                        nsBinBand[k] = nb
                        break
                    }
                }
            }
            nsBandLo[k] = -1
            nsBandHi[k] = -1
            nsBandWLo[k] = 0.0
            nsBandWHi[k] = 0.0
            nsBassTaper[k] = when {
                k == 0 -> 0.0
                f < 40.0 -> 0.0
                f <= 160.0 -> 1.0
                f < 240.0 -> 0.5 + 0.5 * cos(PI * (f - 160.0) / 80.0)
                else -> 0.0
            }
            if (k > 0 && f >= nsEdges[0] && f <= nsEdges[AuraStemNetWeights.BANDS]) {
                when {
                    f <= nsMids[0] -> {
                        nsBandLo[k] = 0
                        nsBandWLo[k] = 1.0
                    }
                    f >= nsMids[AuraStemNetWeights.BANDS - 1] -> {
                        nsBandLo[k] = AuraStemNetWeights.BANDS - 1
                        nsBandWLo[k] = 1.0
                    }
                    else -> {
                        for (b in 0 until AuraStemNetWeights.BANDS - 1) {
                            if (f >= nsMids[b] && f <= nsMids[b + 1]) {
                                val t = 0.5 - 0.5 * cos(PI * (f - nsMids[b]) / (nsMids[b + 1] - nsMids[b]))
                                nsBandLo[k] = b
                                nsBandHi[k] = b + 1
                                nsBandWLo[k] = 1.0 - t
                                nsBandWHi[k] = t
                                break
                            }
                        }
                    }
                }
            }
            stftWVoc[k] = when {
                k == 0 -> 0.0
                f < 240.0 -> 0.0
                f < 340.0 -> (f - 240.0) / 100.0
                f <= 2750.0 -> 1.0
                f <= 3400.0 -> 1.0 - 0.50 * (f - 2750.0) / 650.0
                f <= 5000.0 -> 0.50 * (5000.0 - f) / 1600.0
                else -> 0.0
            }
            stftBarkLo[k] = -1
            stftBarkHi[k] = -1
            stftBarkWLo[k] = 0.0
            stftBarkWHi[k] = 0.0
            if (f > 150.0 && f < 5000.0) {
                when {
                    f <= bMids[0] -> {
                        stftBarkLo[k] = 0
                        stftBarkWLo[k] = 0.5 - 0.5 * cos(PI * (f - 150.0) / (bMids[0] - 150.0))
                    }
                    f >= bMids[7] -> {
                        stftBarkLo[k] = 7
                        stftBarkWLo[k] = 0.5 - 0.5 * cos(PI * (5000.0 - f) / (5000.0 - bMids[7]))
                    }
                    else -> {
                        for (b in 0 until 7) {
                            if (f >= bMids[b] && f <= bMids[b + 1]) {
                                val t = 0.5 - 0.5 * cos(PI * (f - bMids[b]) / (bMids[b + 1] - bMids[b]))
                                stftBarkLo[k] = b
                                stftBarkHi[k] = b + 1
                                stftBarkWLo[k] = 1.0 - t
                                stftBarkWHi[k] = t
                                break
                            }
                        }
                    }
                }
            }
        }

        val l2 = DspTuning.L2_StftDialogue
        stftACoh = exp(-hopS / 0.056)
        stftAFlM = exp(-hopS / 0.018)
        stftFlRise = 10.0.pow(l2.FLOOR_RISE_DB_PER_SEC * hopS / 10.0)
        stftASpRel = 1.0 - exp(-hopS / 0.145)
        stftABarkUp = 1.0 - exp(-hopS / 0.026)
        stftABarkDn = 1.0 - exp(-hopS / 0.220)
        speakerDecay = exp(-hopS / 0.180)
        // 3–8 Hz syllabic modulation tracker on 500 Hz–2.5 kHz speech formants
        aSyllFast = 1.0 - exp(-hopS / 0.020)
        aSyllSlow = 1.0 - exp(-hopS / 0.120)
        aSyllModAtk = 1.0 - exp(-hopS / 0.085)
        aSyllModRel = 1.0 - exp(-hopS / 0.110)
        nsEnvFastA = 1.0 - exp(-hopS / 0.010)
        nsEnvSlowA = 1.0 - exp(-hopS / 0.120)
        nsBandFastA = 1.0 - exp(-hopS / 0.024)
        nsBandSlowA = 1.0 - exp(-hopS / 0.240)
        neuralSeparator.prepare(hopS)
        reset()
    }

    fun reset() {
        inRingL.fill(0f); inRingR.fill(0f)
        accL.fill(0.0); accR.fill(0.0)
        fftRe.fill(0.0); fftIm.fill(0.0)
        stemRe.fill(0.0); stemIm.fill(0.0)
        accStemAmb.fill(0.0); accStemBass.fill(0.0)
        nsBinV.fill(0.0); nsBinX.fill(0.0); nsBinM.fill(0.0); nsBinA.fill(0.0)
        nsBinTmp.fill(0.0)
        stftPll.fill(0.0); stftPrr.fill(0.0); stftPlrRe.fill(0.0); stftPlrIm.fill(0.0)
        stftPmc.fill(0.0); stftFlC.fill(1.0); stftSpC.fill(0.0); stftSpCs.fill(0.0)
        eBarkC.fill(0.0); eBarkBg.fill(0.0); barkDuck.fill(0.0)
        nsBandE.fill(0.0); nsBandInPhNum.fill(0.0); nsPrevBandE.fill(0.0)
        nsBandPanNum.fill(0.0); nsBandPeak.fill(0.0); nsBandSumE.fill(0.0); nsBandCnt.fill(0)
        nsBandFastE.fill(0.0); nsBandSlowE.fill(0.0)
        nsBandEF.fill(0f); nsFeatures.fill(0f)
        nsEnvFast = 0.0; nsEnvSlow = 0.0; nsHasPrevBand = false
        neuralSeparator.reset()
        inW = 0; hopCnt = 0; hopToggle = 0
        stftVocGate = 0.0
        stftCenterPurity = 1.0
        stftHarmonicity = 0.0
        stftCoherence = 1.0
        speakerChangeScore = 0.0
        stftSyllabicMod = 0.0
        orchSpectralComplex = 0.0
        nsBroadbandGate = 0.0
        barkSideDuckAvg = 0.0
        prevSpeakerF0Hz = 0.0
        prevSpeakerCentroidHz = 0.0
        activeSpeechHops = 0
        syllFastEnv = 0.0
        syllSlowEnv = 0.0
        syllModEnv = 0.0
        outSigL = 0.0; outSigR = 0.0
        outRefAlignedL = 0.0; outRefAlignedR = 0.0
        outStemAmb = 0.0; outStemBassNonVoc = 0.0
        barkDuckLowMid = 0.0; barkDuckMid = 0.0; barkDuckHiMid = 0.0
    }

    var barkDuckLowMid: Double = 0.0
        private set
    var barkDuckMid: Double = 0.0
        private set
    var barkDuckHiMid: Double = 0.0
        private set

    fun pushSample(
        rawL: Double,
        rawR: Double,
        effPlaneSep: Double,
        effAmb: Double,
        voiceSetting: Double,
        prevVocGateSmooth: Double,
        reducedCpuTier: Boolean,
        sidechainOnly: Boolean = false,
    ) {
        if (sidechainOnly) {
            inRingL[inW] = rawL.toFloat()
            inRingR[inW] = rawR.toFloat()
            inW = (inW + 1) and vfNM
            outSigL = rawL
            outSigR = rawR
            outRefAlignedL = rawL
            outRefAlignedR = rawR
            outStemAmb = accStemAmb[hopCnt]
            outStemBassNonVoc = accStemBass[hopCnt]
            hopCnt++
            if (hopCnt >= vfH) {
                hopCnt = 0
                processHop(effPlaneSep, effAmb, voiceSetting, prevVocGateSmooth, reducedCpuTier, skipSynthesis = true)
            }
            return
        }
        outRefAlignedL = inRingL[inW].toDouble()
        outRefAlignedR = inRingR[inW].toDouble()
        inRingL[inW] = rawL.toFloat()
        inRingR[inW] = rawR.toFloat()
        inW = (inW + 1) and vfNM
        outSigL = accL[hopCnt]
        outSigR = accR[hopCnt]
        hopCnt++
        if (hopCnt >= vfH) {
            hopCnt = 0
            processHop(effPlaneSep, effAmb, voiceSetting, prevVocGateSmooth, reducedCpuTier, skipSynthesis = false)
        }
    }

    private fun processHop(
        effPlaneSep: Double,
        effAmb: Double,
        voiceSetting: Double,
        prevVocGateSmooth: Double,
        reducedCpuTier: Boolean,
        skipSynthesis: Boolean = false,
    ) {
        val n = vfN
        val h = vfH
        val nm = vfNM
        val w = fftWin
        val re = fftRe
        val im = fftIm
        val o = inW

        if (!skipSynthesis) {
            // Shift overlap-add accumulator by H samples
            System.arraycopy(accL, h, accL, 0, h)
            java.util.Arrays.fill(accL, h, n, 0.0)
            System.arraycopy(accR, h, accR, 0, h)
            java.util.Arrays.fill(accR, h, n, 0.0)
        }

        for (j in 0 until n) {
            val p = (o + j) and nm
            val wj = w[j]
            re[j] = inRingL[p].toDouble() * wj
            im[j] = inRingR[p].toDouble() * wj
        }
        fftInPlace(re, im, inv = false)

        hopToggle = hopToggle xor 1
        val skipHeavyAnalysis = reducedCpuTier && (hopToggle == 1)

        val aCoh = stftACoh
        val bCoh = 1.0 - aCoh
        val aFlM = stftAFlM
        val bFlM = 1.0 - aFlM
        val flRise = stftFlRise
        val aSpRel = stftASpRel
        val norm = 4.0 / (n * n)

        if (!skipHeavyAnalysis) {
            eBarkC.fill(0.0)
            eBarkBg.fill(0.0)
            nsBandE.fill(0.0)
            nsBandInPhNum.fill(0.0)
            nsBandPanNum.fill(0.0)
            nsBandPeak.fill(0.0)
            nsBandSumE.fill(0.0)
            nsBandCnt.fill(0)

            var eMidU = 1e-20
            var eDiffU = 1e-20
            var eVoc = 1e-20
            var eVocFl = 1e-20
            var eSubLow = 1e-20
            var eFormant = 1e-20
            var nsEL = 1e-18
            var nsER = 1e-18
            var nsEMid = 1e-18
            var nsEDiff = 1e-18
            var nsSubE = 1e-18
            var nsEHi = 1e-18
            var nsTonalPeak = 0.0
            var nsTonalSum = 1e-18
            var nsTonalCnt = 0
            var cohWeightedSum = 0.0
            var cohWeight = 1e-20
            var centroidNum = 0.0
            var centroidDen = 1e-20
            var maxVocBinPwr = 0.0
            var vocBinCount = 0
            var eOrchTot = 1e-20
            var eOrchBody = 1e-20
            var eOrchUpper = 1e-20
            var orchTop1 = 0.0
            var orchTop2 = 0.0

            // Pass 1: Wiener coherence/balance, Bark salience, inter-channel coherence & vocal centroid
            for (k in 1 until h) {
                val kn = n - k
                val zr = re[k]; val zi = im[k]
                val nr = re[kn]; val ni = im[kn]
                val xlr = 0.5 * (zr + nr); val xli = 0.5 * (zi - ni)
                val xrr = 0.5 * (zi + ni); val xri = 0.5 * (nr - zr)

                val pl = xlr * xlr + xli * xli
                val pr = xrr * xrr + xri * xri
                val pll = aCoh * stftPll[k] + bCoh * pl + 1e-24
                val prr = aCoh * stftPrr[k] + bCoh * pr + 1e-24
                var plr = aCoh * stftPlrRe[k] + bCoh * (xlr * xrr + xli * xri)
                var pli = aCoh * stftPlrIm[k] + bCoh * (xli * xrr - xlr * xri)
                if (plr > -1e-24 && plr < 1e-24) plr = 0.0
                if (pli > -1e-24 && pli < 1e-24) pli = 0.0
                stftPll[k] = pll; stftPrr[k] = prr
                stftPlrRe[k] = plr; stftPlrIm[k] = pli

                val inPh = if (plr > 0.0) min(1.0, plr / (0.5 * (pll + prr) + 1e-20)) else 0.0
                val bal = abs(pll - prr) / (pll + prr + 1e-20)
                val wC = (2.0 * inPh / (1.0 + inPh)) * (1.0 - smoothStep(0.18, 0.58, bal))
                // Extended in-phase off-center vocal mask (up to +/-35% pan without artificially re-centering)
                val wVocOff = (2.0 * inPh / (1.0 + inPh)) * (1.0 - smoothStep(0.48, 0.84, bal))
                val denLR = sqrt(pll * prr) + 1e-20
                val coher = min(1.0, sqrt(plr * plr + pli * pli) / denLR)
                val wA = min(1.0 - wC, (1.0 - smoothStep(0.35, 0.82, coher)) * (1.0 - smoothStep(0.28, 0.72, bal)))
                val wP = max(0.0, 1.0 - wC - wA)
                val af = wA / (wP + wA + 1e-12)

                val mr = 0.5 * (xlr + xrr); val mi = 0.5 * (xli + xri)
                val cr = wC * mr; val ci = wC * mi
                val rlr = xlr - cr; val rli = xli - ci
                val rrr = xrr - cr; val rri = xri - ci

                val crDet = wVocOff * mr; val ciDet = wVocOff * mi
                val pmc = crDet * crDet + ciDet * ciDet
                val pmS = aFlM * stftPmc[k] + bFlM * pmc + 1e-24
                stftPmc[k] = pmS
                val wv = stftWVoc[k]
                val voiceFloorHold = (stftVocGate > 0.20 || prevVocGateSmooth > 0.20 ||
                    (stftHarmonicity > 0.28 && stftCoherence > 0.55)) && wVocOff > 0.35 && wv > 0.0
                val fl = if (voiceFloorHold) stftFlC[k] else stftFlC[k] * flRise
                val flCap = pmS * DspTuning.L2_StftDialogue.FLOOR_CAP_RATIO
                stftFlC[k] = if (fl < flCap) fl else flCap
                val pmr = 0.5 * (rlr * rlr + rli * rli + rrr * rrr + rri * rri)

                val sp = ((pmS / (stftFlC[k] + 1e-20) - 1.50) / 4.4).coerceIn(0.0, 1.0)
                stftSpC[k] += (if (sp > stftSpC[k]) 0.46 else aSpRel) * (sp - stftSpC[k])

                val fHz = k * binHz
                val eBin = 0.5 * (pl + pr)
                eOrchTot += eBin
                nsEL += pl
                nsER += pr
                val sReN = 0.5 * (xlr - xrr)
                val sImN = 0.5 * (xli - xri)
                nsEMid += mr * mr + mi * mi
                nsEDiff += (sReN * sReN + sImN * sImN) * (1.0 - 0.5 * coher)
                if (fHz < 165.0) nsSubE += eBin
                if (fHz >= 4000.0) nsEHi += eBin
                if (fHz in 450.0..2800.0) {
                    nsTonalSum += eBin
                    nsTonalCnt++
                    if (eBin > nsTonalPeak) nsTonalPeak = eBin
                }
                val nb = nsBinBand[k]
                if (nb >= 0) {
                    val signedInPh = (plr / (0.5 * (pll + prr) + 1e-20)).coerceIn(-1.0, 1.0)
                    nsBandE[nb] += eBin
                    nsBandInPhNum[nb] += eBin * signedInPh * (1.0 - 0.45 * bal)
                    nsBandPanNum[nb] += eBin * bal
                    nsBandSumE[nb] += eBin
                    nsBandCnt[nb]++
                    if (eBin > nsBandPeak[nb]) nsBandPeak[nb] = eBin
                }
                if (fHz in 120.0..3200.0) {
                    if (fHz <= 400.0) eOrchBody += eBin else if (fHz >= 450.0) eOrchUpper += eBin
                    if (eBin >= orchTop1) {
                        orchTop2 = orchTop1
                        orchTop1 = eBin
                    } else if (eBin > orchTop2) {
                        orchTop2 = eBin
                    }
                }
                if (fHz < 165.0) {
                    eSubLow += 0.5 * (pll + prr)
                } else if (fHz in 500.0..2500.0) {
                    eFormant += pmc
                }
                if (wv > 0.0) {
                    eMidU += pmc
                    eDiffU += pmr * af
                    eVoc += pmS * wv
                    eVocFl += stftFlC[k] * wv
                    val weight = pmS * wv
                    cohWeightedSum += coher * weight
                    cohWeight += weight
                    centroidNum += (k * binHz) * weight
                    centroidDen += weight
                    if (pmS > maxVocBinPwr) maxVocBinPwr = pmS
                    vocBinCount++
                }
                val b0 = stftBarkLo[k]
                val b1 = stftBarkHi[k]
                if (b0 >= 0) {
                    val w0 = stftBarkWLo[k]
                    eBarkC[b0] += max(0.0, pmS - stftFlC[k]) * wv * w0
                    eBarkBg[b0] += (pmr + stftFlC[k]) * w0
                }
                if (b1 >= 0) {
                    val w1 = stftBarkWHi[k]
                    eBarkC[b1] += max(0.0, pmS - stftFlC[k]) * wv * w1
                    eBarkBg[b1] += (pmr + stftFlC[k]) * w1
                }
            }

            // Smooth spectral salience across neighboring bins
            val orchBodyShare = smoothStep(0.08, 0.25, eOrchBody / (eOrchTot + 1e-20))
            val orchUpperPres = smoothStep(0.15, 0.45, eOrchUpper / (eOrchBody + 1e-20))
            val orchNotPure = 1.0 - smoothStep(0.58, 0.82, (orchTop1 + orchTop2) / (eOrchBody + eOrchUpper + 1e-20))
            val orchCplxTgt = orchBodyShare * orchUpperPres * orchNotPure
            orchSpectralComplex += (if (orchCplxTgt > orchSpectralComplex) 0.18 else 0.24) * (orchCplxTgt - orchSpectralComplex)

            stftSpCs[0] = stftSpC[0]
            stftSpCs[h - 1] = stftSpC[h - 1]
            for (k in 1 until h - 1) {
                stftSpCs[k] = 0.2 * stftSpC[k - 1] + 0.6 * stftSpC[k] + 0.2 * stftSpC[k + 1]
            }

            // F0 / Harmonicity comb estimator on centered spectrum stftPmc[k]
            var bestCombRatio = 0.5
            var estF0Hz = 0.0
            val rmsVoc = sqrt(eVoc * norm)
            if (rmsVoc > 0.0015) {
                var bestScore = 0.0
                for (c in f0CandidatesHz.indices) {
                    val f0 = f0CandidatesHz[c]
                    var harmSum = 0.0
                    var troughSum = 0.0
                    for (m in 1..5) {
                        val hk = ((m * f0) / binHz + 0.5).toInt()
                        if (hk in 1 until (h - 1)) {
                            harmSum += max(stftPmc[hk], max(stftPmc[hk - 1], stftPmc[hk + 1]))
                        }
                        if (m < 5) {
                            val tk = (((m + 0.5) * f0) / binHz + 0.5).toInt()
                            if (tk in 1 until h) {
                                troughSum += stftPmc[tk]
                            }
                        }
                    }
                    val ratio = harmSum / (harmSum + troughSum + 1e-20)
                    val score = ratio * harmSum
                    if (score > bestScore) {
                        bestScore = score
                        bestCombRatio = ratio
                        estF0Hz = f0
                    }
                }
            }
            val meanVocBinPwr = eVoc / (vocBinCount.coerceAtLeast(1))
            val peakToMean = maxVocBinPwr / (meanVocBinPwr + 1e-20)
            val tonalPeakScore = smoothStep(2.8, 7.5, peakToMean)
            val combScore = smoothStep(0.56, 0.84, bestCombRatio)
            val rawHarmonicity = (0.58 * combScore + 0.42 * tonalPeakScore).coerceIn(0.0, 1.0) *
                smoothStep(0.0012, 0.0045, rmsVoc)
            stftHarmonicity += 0.26 * (rawHarmonicity - stftHarmonicity)

            val cohVoc = (cohWeightedSum / cohWeight).coerceIn(0.0, 1.0)
            stftCoherence += 0.24 * (cohVoc - stftCoherence)

            // Speaker-change detector (F0 octave jump or vocal centroid shift between windows)
            val centroidHz = (centroidNum / centroidDen).coerceIn(200.0, 4800.0)
            speakerChangeScore *= speakerDecay
            if (rmsVoc > 0.004 && stftHarmonicity > 0.25 && stftCoherence > 0.45) {
                if (activeSpeechHops >= 4 && prevSpeakerCentroidHz > 150.0) {
                    val f0JumpOct = if (estF0Hz > 60.0 && prevSpeakerF0Hz > 60.0) {
                        abs(ln(estF0Hz / prevSpeakerF0Hz)) / 0.69314718
                    } else {
                        0.0
                    }
                    val centJump = abs(centroidHz - prevSpeakerCentroidHz) / (prevSpeakerCentroidHz + 180.0)
                    val changeInst = max(
                        smoothStep(0.22, 0.60, f0JumpOct),
                        smoothStep(0.22, 0.55, centJump),
                    )
                    if (changeInst > speakerChangeScore) {
                        speakerChangeScore = changeInst
                    }
                }
                if (prevSpeakerCentroidHz <= 0.0) {
                    prevSpeakerCentroidHz = centroidHz
                    prevSpeakerF0Hz = estF0Hz
                } else {
                    // Track speaker profile moderately slowly (~180 ms) so rapid speaker turns stand out cleanly
                    val spkTrack = if (speakerChangeScore > 0.45) 0.28 else 0.09
                    prevSpeakerCentroidHz += spkTrack * (centroidHz - prevSpeakerCentroidHz)
                    if (estF0Hz > 60.0) {
                        prevSpeakerF0Hz = if (prevSpeakerF0Hz <= 0.0) estF0Hz else prevSpeakerF0Hz + spkTrack * (estF0Hz - prevSpeakerF0Hz)
                    }
                }
                activeSpeechHops = min(activeSpeechHops + 1, 200)
            } else {
                activeSpeechHops = max(0, activeSpeechHops - 1)
            }

            // 3–8 Hz syllabic envelope modulation in speech formants (500 Hz–2.5 kHz):
            // Separates natural speech cadences from sustained centered instruments (cello, synth, organ)
            // without dropping held spoken vowels.
            val formantAmp = sqrt(eFormant * norm)
            if (syllSlowEnv < 1e-5 && formantAmp > 0.0012) {
                // Seed envelopes on first onset from silence so steady tones never produce a false step-response spike
                syllFastEnv = formantAmp
                syllSlowEnv = formantAmp
            } else {
                syllFastEnv += aSyllFast * (formantAmp - syllFastEnv)
                syllSlowEnv += aSyllSlow * (formantAmp - syllSlowEnv)
            }
            val instSyllRatio = if (syllSlowEnv > 0.0018) {
                (abs(syllFastEnv - syllSlowEnv) / (syllSlowEnv + 0.0020)).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            syllModEnv += (if (instSyllRatio > syllModEnv) aSyllModAtk else aSyllModRel) * (instSyllRatio - syllModEnv)
            stftSyllabicMod = smoothStep(0.07, 0.28, syllModEnv) * smoothStep(0.0018, 0.0055, syllSlowEnv)

            // [LOOP 2] Combine salience, inter-channel coherence, harmonicity, sub-dominance guard & syllabic modulation
            val l2 = DspTuning.L2_StftDialogue
            val snrVoc = 4.342944819 * ln(eVoc / (eVocFl + 1e-20))
            val mPurityRaw = min(1.0, eMidU / (eMidU + 0.42 * eDiffU + 1e-18))
            stftCenterPurity += 0.22 * (mPurityRaw - stftCenterPurity)
            val coherenceGuard = smoothStep(l2.COH_GUARD_LO, l2.COH_GUARD_HI, stftCoherence)
            val harmonicGuard = smoothStep(l2.HARM_GUARD_LO, l2.HARM_GUARD_HI, stftHarmonicity)
            val effHarmGuard = max(harmonicGuard, l2.SYLL_HARM_FALLBACK_WEIGHT * stftSyllabicMod * coherenceGuard)
            val subDomGuard = max(
                smoothStep(0.0012, 0.009, eVoc / (eSubLow + eVoc + 1e-20)),
                smoothStep(0.012, 0.028, rmsVoc),
            )
            val effSnrGate = smoothStep(
                l2.SNR_GATE_BASE_LO - l2.SNR_GATE_SYLL_LO_SHIFT * stftSyllabicMod,
                l2.SNR_GATE_BASE_HI - l2.SNR_GATE_SYLL_HI_SHIFT * stftSyllabicMod,
                snrVoc,
            )
            val vocTgt = (smoothStep(0.0010, 0.0052, rmsVoc) *
                smoothStep(0.26, 0.58, stftCenterPurity) *
                effSnrGate *
                coherenceGuard *
                effHarmGuard *
                subDomGuard *
                (0.96 + 0.14 * stftSyllabicMod)).coerceIn(0.0, 1.0)
            val vocAtk = if (speakerChangeScore > 0.35) 0.58 else 0.30
            stftVocGate += (if (vocTgt > stftVocGate) vocAtk else 0.055) * (vocTgt - stftVocGate)

            // 8-band Bark (150 Hz–5 kHz) Dialogue Priority ducking curves with Zwicker adjacent-band spreading
            val dlgEff = max(stftVocGate, prevVocGateSmooth)
            val maxUnmask = (l2.BARK_MAX_UNMASK_BASE * min(1.25, voiceSetting / 0.60)).coerceIn(0.0, l2.BARK_MAX_UNMASK_CAP)
            var barkSum = 0.0
            val barkAtk = if (speakerChangeScore > 0.35) min(0.55, stftABarkUp * 2.2) else stftABarkUp
            for (b in 0 until 8) {
                val ePrev = if (b > 0) eBarkC[b - 1] else 0.0
                val eNext = if (b < 7) eBarkC[b + 1] else 0.0
                val eSpreadC = 0.56 * eBarkC[b] + 0.22 * (ePrev + eNext)
                val tD = if (dlgEff > 0.04 && eSpreadC * norm > 1e-9) {
                    val mrB = eBarkBg[b] / (eSpreadC + 1e-18)
                    dlgEff * smoothStep(0.12, 1.35, mrB) * maxUnmask
                } else {
                    0.0
                }
                barkDuck[b] += (if (tD > barkDuck[b]) barkAtk else stftABarkDn) * (tD - barkDuck[b])
                barkSum += barkDuck[b]
            }
            barkSideDuckAvg = (barkSum / 8.0).coerceIn(0.0, 1.0)
            barkDuckLowMid = max(barkDuck[0], barkDuck[1]).coerceIn(0.0, 1.0)
            barkDuckMid = max(max(barkDuck[2], barkDuck[3]), max(barkDuck[4], barkDuck[5])).coerceIn(0.0, 1.0)
            barkDuckHiMid = max(barkDuck[6], barkDuck[7]).coerceIn(0.0, 1.0)

            // [LOOP 10] Extract strictly level-invariant v5/v4 features & run causal INT8 4-stem neural separator
            val nsTotE = eOrchTot + 1e-18
            val nsRms = sqrt(nsTotE * norm)
            val hadPrev = nsHasPrevBand
            if (!hadPrev) {
                nsEnvFast = nsRms
                nsEnvSlow = nsRms
                for (b in 0 until AuraStemNetWeights.BANDS) {
                    val sh = (nsBandE[b] + 1e-18) / nsTotE
                    nsBandFastE[b] = sh
                    nsBandSlowE[b] = sh
                }
            } else {
                nsEnvFast += nsEnvFastA * (nsRms - nsEnvFast)
                nsEnvSlow += nsEnvSlowA * (nsRms - nsEnvSlow)
            }
            var geoLogSum = 0.0
            var activeBroadBands = 0
            val invLn10 = 0.4342944819032518
            for (b in 0 until AuraStemNetWeights.BANDS) {
                val eb = nsBandE[b]
                nsBandEF[b] = eb.toFloat()
                val share = (eb + 1e-18) / nsTotE
                if (nsIsBroad[b] && share > 0.008) activeBroadBands++
                val logShare = ((ln(share) * invLn10 + 3.0) / 3.0).coerceIn(0.0, 1.0)
                val bCoh = (nsBandInPhNum[b] / (eb + 1e-18)).coerceIn(-1.0, 1.0)
                val flux = if (!hadPrev) {
                    0.0
                } else {
                    (max(0.0, (eb - nsPrevBandE[b]) / (eb + nsPrevBandE[b] + 1e-18)) * 2.0).coerceIn(0.0, 1.0)
                }
                val bPan = (nsBandPanNum[b] / (eb + 1e-18)).coerceIn(0.0, 1.0)
                val cntB = nsBandCnt[b]
                val meanB = nsBandSumE[b] / cntB.coerceAtLeast(1) + 1e-20
                val p2mB = if (cntB >= 2) nsBandPeak[b] / meanB else 1.0
                val bTone = smoothStep(1.5, 6.0, p2mB).coerceIn(0.0, 1.0)
                if (hadPrev) {
                    nsBandFastE[b] += nsBandFastA * (share - nsBandFastE[b])
                    nsBandSlowE[b] += nsBandSlowA * (share - nsBandSlowE[b])
                }
                val bMod = (((nsBandFastE[b] - nsBandSlowE[b]) / (nsBandFastE[b] + nsBandSlowE[b] + 1e-6)) * 2.5).coerceIn(-1.0, 1.0)
                val fi = b * 6
                nsFeatures[fi + 0] = logShare.toFloat()
                nsFeatures[fi + 1] = bCoh.toFloat()
                nsFeatures[fi + 2] = flux.toFloat()
                nsFeatures[fi + 3] = bPan.toFloat()
                nsFeatures[fi + 4] = bTone.toFloat()
                nsFeatures[fi + 5] = bMod.toFloat()
                nsPrevBandE[b] = eb
                geoLogSum += ln(eb + 1e-18)
            }
            nsHasPrevBand = true
            val arithMean = nsTotE / AuraStemNetWeights.BANDS
            val geomMean = exp(geoLogSum / AuraStemNetWeights.BANDS)
            val nsFlatness = (geomMean / (arithMean + 1e-18)).coerceIn(0.0, 1.0)
            val nsPeakToMean = nsTonalPeak / (nsTonalSum / nsTonalCnt.coerceAtLeast(1) + 1e-18)
            val nsHarm = (smoothStep(2.2, 8.5, nsPeakToMean) * (1.0 - 0.65 * nsFlatness)).coerceIn(0.0, 1.0)
            val nsPanAsym = (abs(nsEL - nsER) / (nsEL + nsER + 1e-18)).coerceIn(0.0, 1.0)
            val nsDiffRatio = (nsEDiff / (nsEMid + nsEDiff + 1e-18)).coerceIn(0.0, 1.0)
            val nsSubRatio = (nsSubE / nsTotE).coerceIn(0.0, 1.0)
            val nsHfRatio = (nsEHi / nsTotE).coerceIn(0.0, 1.0)
            val nsTrCrest = ((nsEnvFast / (nsEnvSlow + 1e-5) - 1.05) / 1.4).coerceIn(0.0, 1.0)

            val gOff = AuraStemNetWeights.BANDS * 6
            nsFeatures[gOff + 0] = nsHarm.toFloat()
            nsFeatures[gOff + 1] = syllModEnv.coerceIn(0.0, 1.0).toFloat()
            nsFeatures[gOff + 2] = nsFlatness.toFloat()
            nsFeatures[gOff + 3] = nsPanAsym.toFloat()
            nsFeatures[gOff + 4] = nsDiffRatio.toFloat()
            nsFeatures[gOff + 5] = nsSubRatio.toFloat()
            nsFeatures[gOff + 6] = nsHfRatio.toFloat()
            nsFeatures[gOff + 7] = nsTrCrest.toFloat()

            nsBroadbandGate = smoothStep(2.0, 4.0, activeBroadBands.toDouble())
            val nsFloorGate = smoothStep(0.0020, 0.0079, nsRms)
            neuralSeparator.processHop(nsFeatures, nsBandEF, nsFloorGate)
        }

        if (skipSynthesis) {
            System.arraycopy(accStemAmb, h, accStemAmb, 0, h)
            java.util.Arrays.fill(accStemAmb, h, n, 0.0)
            System.arraycopy(accStemBass, h, accStemBass, 0, h)
            java.util.Arrays.fill(accStemBass, h, n, 0.0)
            if (reducedCpuTier) return

            // Interpolate 16-band AuraStemNet-v3 soft masks with raised-cosine curves + 3-bin [0.2, 0.6, 0.2] smoothing
            interpolateStemMask(0, nsBinV, h)
            interpolateStemMask(1, nsBinX, h)
            interpolateStemMask(2, nsBinM, h)
            interpolateStemMask(3, nsBinA, h)

            val bbGate = nsBroadbandGate
            stemRe[0] = 0.0; stemIm[0] = 0.0
            stemRe[h] = 0.0; stemIm[h] = 0.0
            for (k in 1 until h) {
                val kn = n - k
                val zr = re[k]; val zi = im[k]
                val nr = re[kn]; val ni = im[kn]
                val xlr = 0.5 * (zr + nr); val xli = 0.5 * (zi - ni)
                val xrr = 0.5 * (zi + ni); val xri = 0.5 * (nr - zr)

                val bv = nsBinV[k]
                val bx = nsBinX[k]
                val bm = nsBinM[k]
                val ba = nsBinA[k]

                val fHz = k * binHz
                val wAmbSpec = if (fHz >= 150.0) {
                    max(0.0, ba + 0.30 * bm - 0.85 * bv - 0.55 * bx) * bbGate
                } else {
                    0.0
                }
                val sideR = 0.5 * (xlr - xrr)
                val sideI = 0.5 * (xli - xri)
                val ambR = sideR * wAmbSpec
                val ambI = sideI * wAmbSpec

                val taper = nsBassTaper[k]
                val wBassSpec = if (taper > 0.0) {
                    taper * ((bm + bx) - 0.90 * bv).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }
                val midR = 0.5 * (xlr + xrr)
                val midI = 0.5 * (xli + xri)
                val basR = midR * wBassSpec
                val basI = midI * wBassSpec

                stemRe[k] = ambR - basI
                stemIm[k] = ambI + basR
                stemRe[kn] = ambR + basI
                stemIm[kn] = basR - ambI
            }

            fftInPlace(stemRe, stemIm, inv = true)
            val sc = 1.0 / n
            for (j in 0 until n) {
                val wsc = w[j] * sc
                accStemAmb[j] += stemRe[j] * wsc
                accStemBass[j] += stemIm[j] * wsc
            }
            return
        }

        // Pass 2: Spectral re-synthesis — Side ducking strictly confined to 8 Bark bands (150 Hz–5 kHz)
        val l2 = DspTuning.L2_StftDialogue
        val dlgEff = max(stftVocGate, prevVocGateSmooth)
        val planeRecess = (l2.PLANE_RECESS_SCALE * effPlaneSep * dlgEff).coerceIn(0.0, l2.PLANE_RECESS_CAP)
        val ambKeep = (1.0 - 0.16 * (1.0 - effAmb)).coerceIn(0.84, 1.08)
        for (k in 1 until h) {
            val kn = n - k
            val zr = re[k]; val zi = im[k]
            val nr = re[kn]; val ni = im[kn]
            val xlr = 0.5 * (zr + nr); val xli = 0.5 * (zi - ni)
            val xrr = 0.5 * (zi + ni); val xri = 0.5 * (nr - zr)

            val pll = stftPll[k]; val prr = stftPrr[k]
            val plr = stftPlrRe[k]; val pli = stftPlrIm[k]
            val inPh = if (plr > 0.0) min(1.0, plr / (0.5 * (pll + prr) + 1e-20)) else 0.0
            val bal = abs(pll - prr) / (pll + prr + 1e-20)
            val wC = (2.0 * inPh / (1.0 + inPh)) * (1.0 - smoothStep(0.18, 0.58, bal))
            val denLR = sqrt(pll * prr) + 1e-20
            val coher = min(1.0, sqrt(plr * plr + pli * pli) / denLR)
            val wA = min(1.0 - wC, (1.0 - smoothStep(0.35, 0.82, coher)) * (1.0 - smoothStep(0.28, 0.72, bal)))
            val wP = max(0.0, 1.0 - wC - wA)
            val af = wA / (wP + wA + 1e-12)

            val mr = 0.5 * (xlr + xrr); val mi = 0.5 * (xli + xri)
            val cr = wC * mr; val ci = wC * mi
            val rlr = xlr - cr; val rli = xli - ci
            val rrr = xrr - cr; val rri = xri - ci

            val spK = stftSpCs[k]
            val wv = stftWVoc[k]
            val b0 = stftBarkLo[k]
            val b1 = stftBarkHi[k]
            // Smooth Bark ducking strictly inside 150 Hz–5 kHz; <150 Hz and >5 kHz remain 0.0 untouched
            val bDk = (if (b0 >= 0) barkDuck[b0] * stftBarkWLo[k] else 0.0) +
                (if (b1 >= 0) barkDuck[b1] * stftBarkWHi[k] else 0.0)

            val spForm = smoothStep(0.18, 0.62, spK) * wv
            val gc = 1.0 + l2.CENTER_FORMANT_BOOST * effPlaneSep * spForm * dlgEff
            val gMidNoiseRecess = 1.0 - planeRecess * (1.0 - spK) * af
            // Surgical vocal-core Side unmasking (weighted by stftWVoc so <340 Hz warmth & >3.2 kHz air stay free behind dialogue)
            val gSideRem = (1.0 - l2.BARK_SIDE_REM_WEIGHT * bDk * wv) * ((1.0 - af) + af * ambKeep)
            val gMidRem = (1.0 - l2.BARK_MID_REM_WEIGHT * bDk * (0.25 + 0.75 * wv) * (1.0 - 0.60 * spForm)) * ((1.0 - af) + af * ambKeep) * gMidNoiseRecess

            val mRemR = 0.5 * (rlr + rrr) * gMidRem
            val mRemI = 0.5 * (rli + rri) * gMidRem
            val sRemR = 0.5 * (rlr - rrr) * gSideRem
            val sRemI = 0.5 * (rli - rri) * gSideRem

            val ylr = gc * cr + mRemR + sRemR
            val yli = gc * ci + mRemI + sRemI
            val yrr = gc * cr + mRemR - sRemR
            val yri = gc * ci + mRemI - sRemI

            re[k] = ylr - yri
            im[k] = yli + yrr
            re[kn] = ylr + yri
            im[kn] = yrr - yli
        }

        fftInPlace(re, im, inv = true)
        val sc = 1.0 / n
        for (j in 0 until n) {
            val wsc = w[j] * sc
            accL[j] += re[j] * wsc
            accR[j] += im[j] * wsc
        }
    }

    private fun fftInPlace(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        val n = vfN
        val br = fftBr
        val cs = fftCos
        val sn = fftSin
        for (i in 0 until n) {
            val j = br[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var size = 2
        var step = n shr 1
        while (size <= n) {
            val half = size shr 1
            var s0 = 0
            while (s0 < n) {
                var k = 0
                var tw = 0
                while (k < half) {
                    val a = s0 + k
                    val b = a + half
                    val wr = cs[tw]
                    val wi = if (inv) sn[tw] else -sn[tw]
                    val xr0 = re[b]
                    val xi0 = im[b]
                    val xr = xr0 * wr - xi0 * wi
                    val xi = xr0 * wi + xi0 * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    k++
                    tw += step
                }
                s0 += size
            }
            size = size shl 1
            step = step shr 1
        }
    }

    private fun interpolateStemMask(stem: Int, dst: DoubleArray, h: Int) {
        val tmp = nsBinTmp
        val ns = neuralSeparator
        val loArr = nsBandLo
        val hiArr = nsBandHi
        val wLoArr = nsBandWLo
        val wHiArr = nsBandWHi
        tmp[0] = 0.0
        for (k in 1 until h) {
            val lo = loArr[k]
            val hi = hiArr[k]
            var v = 0.0
            if (lo >= 0) v += ns.maskAt(lo, stem).toDouble() * wLoArr[k]
            if (hi >= 0) v += ns.maskAt(hi, stem).toDouble() * wHiArr[k]
            tmp[k] = v
        }
        dst[0] = 0.0
        if (h > 2) {
            dst[1] = 0.8 * tmp[1] + 0.2 * tmp[2]
            for (k in 2 until h - 1) {
                dst[k] = 0.2 * tmp[k - 1] + 0.6 * tmp[k] + 0.2 * tmp[k + 1]
            }
            dst[h - 1] = 0.2 * tmp[h - 2] + 0.8 * tmp[h - 1]
        } else if (h > 1) {
            dst[1] = tmp[1]
        }
    }
}
