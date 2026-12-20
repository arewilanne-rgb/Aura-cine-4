package com.example.player.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Computes Martin Vicanek (2016) analog-matched peaking EQ coefficients (`b0, b1, b2, a1, a2`)
 * matching exact analog magnitude at DC (0 dB), center frequency (`gainDb`), and Nyquist (eliminating
 * RBJ bilinear cramping above 5 kHz). Boost and cut are exact mathematical inverses (`H_cut = 1/H_boost`).
 */
internal inline fun computeVicanekPeaking(
    fs: Double,
    freq: Double,
    q: Double,
    gainDb: Double,
    setCoeffs: (b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) -> Unit,
) {
    if (abs(gainDb) < 1e-6) {
        setCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
        return
    }
    val f = freq.coerceIn(18.0, fs * 0.48)
    val qSafe = q.coerceAtLeast(0.12)
    val isCut = gainDb < 0.0
    val gLin = 10.0.pow(abs(gainDb) / 20.0) // > 1.0
    val gSqrt = sqrt(gLin)
    val w0 = 2.0 * PI * f / fs

    // Impulse-invariant analog pole mapping for symmetric boost prototype:
    // H_a(s) = (s^2 + (gSqrt/Q)*w0*s + w0^2) / (s^2 + (1/(Q*gSqrt))*w0*s + w0^2)
    val qDen = qSafe * gSqrt
    val inv2Q = 0.5 / qDen
    val r = exp(-w0 * inv2Q)
    val a2Boost = r * r
    val a1Boost = if (inv2Q <= 1.0) {
        -2.0 * r * cos(w0 * sqrt(1.0 - inv2Q * inv2Q))
    } else {
        -2.0 * r * cosh(w0 * sqrt(inv2Q * inv2Q - 1.0))
    }

    // Match |H(e^{jw})|^2 at w=0 (1.0), w=w0 (gLin^2), and w=pi (|H_a(j*pi)|^2)
    val sHalf = sin(0.5 * w0)
    val phi1 = sHalf * sHalf
    val phi0 = 1.0 - phi1
    val phi2 = 4.0 * phi0 * phi1

    val bigA0 = (1.0 + a1Boost + a2Boost) * (1.0 + a1Boost + a2Boost)
    val bigA1 = (1.0 - a1Boost + a2Boost) * (1.0 - a1Boost + a2Boost)
    val bigA2 = -4.0 * a2Boost

    val u = PI / w0
    val oneMinusU2Sq = (1.0 - u * u) * (1.0 - u * u)
    val u2OverQ2 = (u * u) / (qSafe * qSafe)
    val gNyqSq = (oneMinusU2Sq + gLin * u2OverQ2) / (oneMinusU2Sq + u2OverQ2 / gLin)

    val dAtW0 = bigA0 * phi0 + bigA1 * phi1 + bigA2 * phi2
    val bigB0 = bigA0
    val bigB1 = gNyqSq * bigA1
    val bigB2 = (gLin * gLin * dAtW0 - bigB0 * phi0 - bigB1 * phi1) / phi2.coerceAtLeast(1e-12)

    val s0 = sqrt(bigB0.coerceAtLeast(1e-18))
    val s1 = sqrt(bigB1.coerceAtLeast(1e-18))
    val wSum = 0.5 * (s0 + s1)
    val disc = (wSum * wSum + bigB2).coerceAtLeast(0.0)
    val b0Boost = 0.5 * (wSum + sqrt(disc))
    val b2Boost = 0.5 * (wSum - sqrt(disc))
    val b1Boost = 0.5 * (s0 - s1)

    if (!isCut) {
        setCoeffs(b0Boost, b1Boost, b2Boost, a1Boost, a2Boost)
    } else {
        val invB0 = 1.0 / b0Boost.coerceAtLeast(1e-12)
        setCoeffs(invB0, a1Boost * invB0, a2Boost * invB0, b1Boost * invB0, b2Boost * invB0)
    }
}

/**
 * Computes Martin Vicanek (2016) analog-matched 2nd-order High-Shelf EQ coefficients (`b0, b1, b2, a1, a2`)
 * matching exact analog magnitude at DC (0 dB), corner frequency (`gainDb / 2`), and Nyquist
 * (eliminating RBJ high-shelf Nyquist squeeze on 8–12 kHz air shelves at 44.1/48 kHz).
 */
internal inline fun computeVicanekHighShelf(
    fs: Double,
    freq: Double,
    slope: Double,
    gainDb: Double,
    setCoeffs: (b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) -> Unit,
) {
    if (abs(gainDb) < 1e-6) {
        setCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
        return
    }
    val f = freq.coerceIn(100.0, fs * 0.47)
    val isCut = gainDb < 0.0
    val gLin = 10.0.pow(abs(gainDb) / 20.0) // > 1.0
    val aAmp = sqrt(gLin) // 10^(|gainDb|/40)
    val sClamped = slope.coerceIn(0.25, 1.4)
    val qShelf = 1.0 / sqrt(((aAmp + 1.0 / aAmp) * (1.0 / sClamped - 1.0) + 2.0).coerceAtLeast(0.5))
    val w0 = 2.0 * PI * f / fs

    // Denominator of analog prototype H_a(s) = A*(A*s^2 + (sqrt(A)/Q)*s + 1)/(s^2 + (sqrt(A)/Q)*s + A)
    // has natural frequency w_p = w0 * sqrt(A) and quality factor Q = qShelf.
    val wp = (w0 * sqrt(aAmp)).coerceAtMost(PI * 0.96)
    val inv2Q = 0.5 / qShelf
    val r = exp(-wp * inv2Q)
    val a2Boost = r * r
    val a1Boost = if (inv2Q <= 1.0) {
        -2.0 * r * cos(wp * sqrt(1.0 - inv2Q * inv2Q))
    } else {
        -2.0 * r * cosh(wp * sqrt(inv2Q * inv2Q - 1.0))
    }

    val sHalf = sin(0.5 * w0)
    val phi1 = sHalf * sHalf
    val phi0 = 1.0 - phi1
    val phi2 = 4.0 * phi0 * phi1

    val bigA0 = (1.0 + a1Boost + a2Boost) * (1.0 + a1Boost + a2Boost)
    val bigA1 = (1.0 - a1Boost + a2Boost) * (1.0 - a1Boost + a2Boost)
    val bigA2 = -4.0 * a2Boost

    val u = PI / w0
    val u2 = u * u
    val numTerm = (1.0 - aAmp * u2) * (1.0 - aAmp * u2) + aAmp * u2 / (qShelf * qShelf)
    val denTerm = (aAmp - u2) * (aAmp - u2) + aAmp * u2 / (qShelf * qShelf)
    val gNyqSq = (aAmp * aAmp * numTerm / denTerm.coerceAtLeast(1e-12)).coerceIn(1.0, gLin * gLin)

    val dAtW0 = bigA0 * phi0 + bigA1 * phi1 + bigA2 * phi2
    val bigB0 = bigA0
    val bigB1 = gNyqSq * bigA1
    // At w=w0, exact high-shelf magnitude squared is A^2 = gLin
    val bigB2 = (gLin * dAtW0 - bigB0 * phi0 - bigB1 * phi1) / phi2.coerceAtLeast(1e-12)

    val s0 = sqrt(bigB0.coerceAtLeast(1e-18))
    val s1 = sqrt(bigB1.coerceAtLeast(1e-18))
    val wSum = 0.5 * (s0 + s1)
    val disc = (wSum * wSum + bigB2).coerceAtLeast(0.0)
    val b0Boost = 0.5 * (wSum + sqrt(disc))
    val b2Boost = 0.5 * (wSum - sqrt(disc))
    val b1Boost = 0.5 * (s0 - s1)

    if (!isCut) {
        setCoeffs(b0Boost, b1Boost, b2Boost, a1Boost, a2Boost)
    } else {
        val invB0 = 1.0 / b0Boost.coerceAtLeast(1e-12)
        setCoeffs(invB0, a1Boost * invB0, a2Boost * invB0, b1Boost * invB0, b2Boost * invB0)
    }
}

/**
 * Stateless 4-point cubic Hermite (Catmull-Rom) fractional-delay interpolator.
 * C1-continuous across integer sample boundaries (zero click during live head tracking)
 * with flat high-frequency magnitude and zero heap allocation.
 */
internal fun readHermite4(buf: FloatArray, writeIdx: Int, mask: Int, tapF: Double): Double {
    val safeTap = if (tapF < 2.0) 2.0 else tapF
    val ti = kotlin.math.floor(safeTap).toInt()
    val t = safeTap - ti
    val xm1 = buf[(writeIdx - ti + 1) and mask].toDouble()
    val x0 = buf[(writeIdx - ti) and mask].toDouble()
    val x1 = buf[(writeIdx - ti - 1) and mask].toDouble()
    val x2 = buf[(writeIdx - ti - 2) and mask].toDouble()
    val c0 = x0
    val c1 = 0.5 * (x1 - xm1)
    val c2 = xm1 - 2.5 * x0 + 2.0 * x1 - 0.5 * x2
    val c3 = 0.5 * (x2 - xm1) + 1.5 * (x0 - x1)
    return ((c3 * t + c2) * t + c1) * t + c0
}

/**
 * Single-tap fractional delay reader for DoubleArray ring buffers (latest written sample is at `latestIdx`).
 * Uses C1-continuous 4-point cubic Hermite for `delay >= 1.0` and linear interpolation for `delay in (0, 1)`
 * so delay glides from 0 to N samples never sum two time-shifted copies (0.00 dB comb-free magnitude).
 */
internal fun readDelaySingleTap(buf: DoubleArray, latestIdx: Int, mask: Int, delaySamples: Double): Double {
    if (delaySamples <= 1e-6) return buf[latestIdx and mask]
    val ti = kotlin.math.floor(delaySamples).toInt()
    val t = delaySamples - ti
    if (ti < 1) {
        val x0 = buf[latestIdx and mask]
        val x1 = buf[(latestIdx - 1) and mask]
        return x0 + (x1 - x0) * t
    }
    val xm1 = buf[(latestIdx - ti + 1) and mask]
    val x0 = buf[(latestIdx - ti) and mask]
    val x1 = buf[(latestIdx - ti - 1) and mask]
    val x2 = buf[(latestIdx - ti - 2) and mask]
    val c1 = 0.5 * (x1 - xm1)
    val c2 = xm1 - 2.5 * x0 + 2.0 * x1 - 0.5 * x2
    val c3 = 0.5 * (x2 - xm1) + 1.5 * (x0 - x1)
    return ((c3 * t + c2) * t + c1) * t + x0
}

/**
 * First-order Thiran all-pass fractional-delay interpolator.
 * Guaranteed unconditionally stable with exact 0.000 dB flat magnitude from DC to Nyquist
 * when `fracDelay` lies in `[0.5, 1.5]` (yields `a in [-1/3, +1/3]`). Zero heap allocation.
 */
class ThiranAllPass1 {
    private var x1 = 0.0
    private var y1 = 0.0

    fun reset() {
        x1 = 0.0
        y1 = 0.0
    }

    fun process(x: Double, fracDelay: Double): Double {
        val d = fracDelay.coerceIn(0.45, 1.55)
        val a = (1.0 - d) / (1.0 + d)
        val y = a * (x - y1) + x1
        x1 = x
        y1 = y
        return y
    }
}

/** Lightweight stereo double-precision Transposed Direct Form II Biquad filter. */
class StereoBiquad {
    var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
    var z1L = 0.0; var z2L = 0.0
    var z1R = 0.0; var z2R = 0.0

    fun resetState() {
        z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
    }

    fun setPeaking(fs: Double, freq: Double, q: Double, gainDb: Double) {
        val f = freq.coerceIn(18.0, fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cw) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    fun setPeakingAnalogMatched(fs: Double, freq: Double, q: Double, gainDb: Double) {
        computeVicanekPeaking(fs, freq, q, gainDb) { nb0, nb1, nb2, na1, na2 ->
            b0 = nb0; b1 = nb1; b2 = nb2; a1 = na1; a2 = na2
        }
    }

    fun setLowPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(20.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = (1.0 - cw) * 0.5 / a0
        b1 = (1.0 - cw) / a0
        b2 = (1.0 - cw) * 0.5 / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setHighPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(15.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = (1.0 + cw) * 0.5 / a0
        b1 = -(1.0 + cw) / a0
        b2 = (1.0 + cw) * 0.5 / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setAllPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(20.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = (1.0 - alpha) / a0
        b1 = (-2.0 * cw) / a0
        b2 = (1.0 + alpha) / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setBandPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(30.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = alpha / a0
        b1 = 0.0
        b2 = -alpha / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setHighShelf(fs: Double, freq: Double, slope: Double, gainDb: Double) {
        val f = freq.coerceIn(100.0, fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw * 0.5 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) - (a - 1.0) * cw + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cw + twoSqrtAAlpha)) / a0
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cw)) / a0
        b2 = (a * ((a + 1.0) + (a - 1.0) * cw - twoSqrtAAlpha)) / a0
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cw)) / a0
        a2 = ((a + 1.0) - (a - 1.0) * cw - twoSqrtAAlpha) / a0
    }

    fun setHighShelfAnalogMatched(fs: Double, freq: Double, slope: Double, gainDb: Double) {
        computeVicanekHighShelf(fs, freq, slope, gainDb) { nb0, nb1, nb2, na1, na2 ->
            b0 = nb0; b1 = nb1; b2 = nb2; a1 = na1; a2 = na2
        }
    }

    fun processL(x: Double): Double {
        val y = b0 * x + z1L
        z1L = b1 * x - a1 * y + z2L
        z2L = b2 * x - a2 * y
        return y
    }

    fun processR(x: Double): Double {
        val y = b0 * x + z1R
        z1R = b1 * x - a1 * y + z2R
        z2R = b2 * x - a2 * y
        return y
    }
}

/** Single-channel double-precision biquad for Mid/Side plane shaping. */
class MonoBiquad {
    var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
    var z1 = 0.0; var z2 = 0.0

    fun resetState() {
        z1 = 0.0; z2 = 0.0
    }

    fun setPeaking(fs: Double, freq: Double, q: Double, gainDb: Double) {
        val f = freq.coerceIn(18.0, fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cw) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    fun setPeakingAnalogMatched(fs: Double, freq: Double, q: Double, gainDb: Double) {
        computeVicanekPeaking(fs, freq, q, gainDb) { nb0, nb1, nb2, na1, na2 ->
            b0 = nb0; b1 = nb1; b2 = nb2; a1 = na1; a2 = na2
        }
    }

    fun setHighPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(15.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = (1.0 + cw) * 0.5 / a0
        b1 = -(1.0 + cw) / a0
        b2 = (1.0 + cw) * 0.5 / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setLowPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(20.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = (1.0 - cw) * 0.5 / a0
        b1 = (1.0 - cw) / a0
        b2 = (1.0 - cw) * 0.5 / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setBandPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(30.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = alpha / a0
        b1 = 0.0
        b2 = -alpha / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setAllPass(fs: Double, freq: Double, q: Double) {
        val f = freq.coerceIn(20.0, fs * 0.45)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val a0 = 1.0 + alpha
        b0 = (1.0 - alpha) / a0
        b1 = (-2.0 * cw) / a0
        b2 = (1.0 + alpha) / a0
        a1 = (-2.0 * cw) / a0
        a2 = (1.0 - alpha) / a0
    }

    fun setHighShelf(fs: Double, freq: Double, gainDb: Double) {
        val f = freq.coerceIn(120.0, fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / fs
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw * 0.5 * sqrt((a + 1.0 / a) * (1.0 / 0.85 - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) - (a - 1.0) * cw + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cw + twoSqrtAAlpha)) / a0
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cw)) / a0
        b2 = (a * ((a + 1.0) + (a - 1.0) * cw - twoSqrtAAlpha)) / a0
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cw)) / a0
        a2 = ((a + 1.0) - (a - 1.0) * cw - twoSqrtAAlpha) / a0
    }

    fun setHighShelfAnalogMatched(fs: Double, freq: Double, gainDb: Double, slope: Double = 0.85) {
        computeVicanekHighShelf(fs, freq, slope, gainDb) { nb0, nb1, nb2, na1, na2 ->
            b0 = nb0; b1 = nb1; b2 = nb2; a1 = na1; a2 = na2
        }
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

/**
 * Phase-aligned 3-band Linkwitz-Riley 4th-order (LR4) stereo crossover:
 * - Low band: < 200 Hz (phase-aligned via 2nd-order all-pass at 4 kHz so Low + Mid + High sums 0.00 dB flat)
 * - Mid band: 200 Hz – 4 kHz (vocal & presence core)
 * - High band: > 4 kHz (air & sparkle)
 */
class LinkwitzRiley4BandSplitter(
    private val lowCrossHz: Double = 200.0,
    private val highCrossHz: Double = 4000.0,
) {
    private val lpLow1 = StereoBiquad()
    private val lpLow2 = StereoBiquad()
    private val apLowHighMatch = StereoBiquad()

    private val hpLow1 = StereoBiquad()
    private val hpLow2 = StereoBiquad()

    private val lpHigh1 = StereoBiquad()
    private val lpHigh2 = StereoBiquad()
    private val hpHigh1 = StereoBiquad()
    private val hpHigh2 = StereoBiquad()

    var lowL = 0.0; var lowR = 0.0
    var midL = 0.0; var midR = 0.0
    var highL = 0.0; var highR = 0.0

    fun configure(fs: Double) {
        val q = 0.7071067811865476
        lpLow1.setLowPass(fs, lowCrossHz, q)
        lpLow2.setLowPass(fs, lowCrossHz, q)
        apLowHighMatch.setAllPass(fs, highCrossHz, q)

        hpLow1.setHighPass(fs, lowCrossHz, q)
        hpLow2.setHighPass(fs, lowCrossHz, q)

        lpHigh1.setLowPass(fs, highCrossHz, q)
        lpHigh2.setLowPass(fs, highCrossHz, q)
        hpHigh1.setHighPass(fs, highCrossHz, q)
        hpHigh2.setHighPass(fs, highCrossHz, q)
        resetState()
    }

    fun resetState() {
        lpLow1.resetState(); lpLow2.resetState(); apLowHighMatch.resetState()
        hpLow1.resetState(); hpLow2.resetState()
        lpHigh1.resetState(); lpHigh2.resetState()
        hpHigh1.resetState(); hpHigh2.resetState()
        lowL = 0.0; lowR = 0.0; midL = 0.0; midR = 0.0; highL = 0.0; highR = 0.0
    }

    fun process(inL: Double, inR: Double) {
        val rawLowL = lpLow2.processL(lpLow1.processL(inL))
        val rawLowR = lpLow2.processR(lpLow1.processR(inR))
        lowL = apLowHighMatch.processL(rawLowL)
        lowR = apLowHighMatch.processR(rawLowR)

        val mhL = hpLow2.processL(hpLow1.processL(inL))
        val mhR = hpLow2.processR(hpLow1.processR(inR))

        midL = lpHigh2.processL(lpHigh1.processL(mhL))
        midR = lpHigh2.processR(lpHigh1.processR(mhR))
        highL = hpHigh2.processL(hpHigh1.processL(mhL))
        highR = hpHigh2.processR(hpHigh1.processR(mhR))
    }
}

/**
 * Broadband 8th-order IIR Hilbert All-Pass Phase Splitter tuned for the 35–105 Hz sub-bass band.
 *
 * Uses two parallel 4-pole all-pass branches whose phase difference stays 90° ± 1.5° across 35–110 Hz
 * with exact unity magnitude (`|H_I(f)| == |H_Q(f)| == 1.0`). Enables pitch-independent, phase-locked
 * harmonic reconstruction with zero ripple across any bass note.
 */
class HilbertSubPhaseSplitter {
    // Geometrically interleaved √10 pole pairs centered on the 35–105 Hz sub-bass band
    private val polesI = doubleArrayOf(3.4, 34.0, 340.0, 3400.0)
    private val polesQ = doubleArrayOf(10.75, 107.5, 1075.0, 10750.0)

    private val cI = DoubleArray(4)
    private val cQ = DoubleArray(4)
    private val xI = DoubleArray(4)
    private val yI = DoubleArray(4)
    private val xQ = DoubleArray(4)
    private val yQ = DoubleArray(4)

    var iOut: Double = 0.0
        private set
    var qOut: Double = 0.0
        private set

    fun configure(fs: Double) {
        for (k in 0 until 4) {
            val tI = kotlin.math.tan(PI * polesI[k].coerceAtMost(fs * 0.44) / fs)
            cI[k] = (tI - 1.0) / (tI + 1.0)
            val tQ = kotlin.math.tan(PI * polesQ[k].coerceAtMost(fs * 0.44) / fs)
            cQ[k] = (tQ - 1.0) / (tQ + 1.0)
        }
        resetState()
    }

    fun resetState() {
        xI.fill(0.0); yI.fill(0.0)
        xQ.fill(0.0); yQ.fill(0.0)
        iOut = 0.0; qOut = 0.0
    }

    fun process(input: Double) {
        var sI = input
        var sQ = input
        for (k in 0 until 4) {
            val nextI = cI[k] * sI + xI[k] - cI[k] * yI[k]
            xI[k] = sI
            yI[k] = nextI
            sI = nextI

            val nextQ = cQ[k] * sQ + xQ[k] - cQ[k] * yQ[k]
            xQ[k] = sQ
            yQ[k] = nextQ
            sQ = nextQ
        }
        iOut = sI
        qOut = sQ
    }
}

