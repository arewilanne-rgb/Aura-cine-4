#!/usr/bin/env node
/**
 * train-neural-4stem.mjs
 *
 * Trains AuraStemNet-v1: a causal, strictly level-invariant, INT8-quantized 4-Stem Separation
 * micro-neural network (Voice, SFX, Orchestra/Music, Ambience/Rain/Crowd) over 16 Bark/ERB bands.
 *
 * Architecture (9,984 INT8 weights + 192 biases = ~10.2 KB quantized):
 *   Input  : features [1, 56] (16 bands * [logShare, inPhaseCoher, spectralFlux] + 8 global cues)
 *            h_in     [1, 32] (causal GRU hidden state, ~20-32 ms temporal context)
 *   Layer 1: x1 = tanh(features @ W_in + b_in)                       [1, 32]
 *   Layer 2: Causal GRU Cell (H = 32):
 *              z = sigmoid(x1 @ W_z + h_in @ U_z + b_z)
 *              r = sigmoid(x1 @ W_r + h_in @ U_r + b_r)
 *              n = tanh(x1 @ W_n + (r * h_in) @ U_n + b_n)
 *              h_out = (1 - z) * h_in + z * n                        [1, 32]
 *   Layer 3: logits = h_out @ W_out + b_out                          [1, 64] -> [1, 16, 4]
 *            stem_masks = softmax(logits, axis=-1) -> [1, 64]        (16 bands x 4 stems, sum=1/band)
 *
 * Exports:
 *   1. app/src/main/assets/aura/aura_stem4_int8.onnx   (standards-compliant ONNX IR v9 / Opset 15 INT8 QDQ)
 *   2. app/src/main/assets/aura/aura_stem4_int8.json   (INT8 weights + scales + metadata)
 *   3. app/src/main/java/com/example/player/dsp/AuraStemNetWeights.kt (Kotlin embedded INT8 weights)
 */

import fs from "node:fs";
import path from "node:path";

const ROOT = process.cwd();
const FS = 48000;
const FFT_N = 512;
const HOP = 256;
const HALF = FFT_N >> 1;

const cliArgs = process.argv.slice(2);
function getCliVal(flag) {
  const idx = cliArgs.indexOf(flag);
  return idx >= 0 && cliArgs[idx + 1] && !cliArgs[idx + 1].startsWith("--") ? cliArgs[idx + 1] : null;
}

const BAND_EDGES_16 = [
  40, 120, 220, 360, 540, 780, 1100, 1500, 2050,
  2750, 3600, 4700, 6100, 7900, 10200, 13000, 16000,
];
// 24 zero-dead-band ERB bands (25 edges, >=1 FFT bin per band at 44.1/48/96 kHz) for AuraStemNet-v4
const BAND_EDGES_24 = [
  40, 130, 225, 325, 425, 530, 645, 780, 940, 1130, 1360, 1640, 1980,
  2380, 2860, 3440, 4140, 4980, 5980, 7180, 8620, 10350, 12100, 14000, 16000,
];

// Auto-detect band count / hidden dim from JSON checkpoint when loading legacy v3 or v4 checkpoints
const _earlyJsonPath =
  getCliVal("--eval-json") ||
  getCliVal("--export-from-json") ||
  getCliVal("--resume-json") ||
  getCliVal("--import-weights");
let _earlyMeta = null;
if (_earlyJsonPath && fs.existsSync(_earlyJsonPath)) {
  try {
    const _raw = JSON.parse(fs.readFileSync(_earlyJsonPath, "utf8"));
    if (_raw && typeof _raw === "object") _earlyMeta = _raw;
  } catch (_) {}
}

const _cliBands = getCliVal("--bands") ? Math.max(8, Number(getCliVal("--bands"))) : null;
const _cliHid = getCliVal("--hid") ? Math.max(16, Number(getCliVal("--hid"))) : null;

const BANDS = _cliBands || (_earlyMeta ? (_earlyMeta.bands || ((_earlyMeta.bandEdgesHz?.length || 17) - 1) || 16) : 24);
const HID_DIM = _cliHid || (_earlyMeta && _earlyMeta.hidDim ? _earlyMeta.hidDim : 96);
const STEMS = 4; // 0: Voice, 1: SFX, 2: Orchestra/Music, 3: Ambience/Rain/Crowd
const IN_DIM = BANDS * 6 + 8; // 104 (16-band) or 152 (24-band)
const OUT_DIM = BANDS * STEMS; // 64 (16-band) or 96 (24-band)

// Psychoacoustic Bark/ERB edges spanning 40 Hz .. 16000 Hz (shared verbatim with JS & Kotlin)
const BAND_EDGES = (_earlyMeta && Array.isArray(_earlyMeta.bandEdgesHz) && _earlyMeta.bandEdgesHz.length === BANDS + 1 && !_cliBands)
  ? _earlyMeta.bandEdgesHz.map(Number)
  : (BANDS === 16 ? BAND_EDGES_16 : BANDS === 24 ? BAND_EDGES_24 : (() => {
    const edges = [];
    for (let i = 0; i <= BANDS; i++) {
      edges.push(Math.round(40 * Math.pow(16000 / 40, i / BANDS)));
    }
    edges[0] = 40; edges[BANDS] = 16000;
    return edges;
  })());

const BAND_FC = new Float64Array(BANDS);
const BAND_LOW_EMPH = new Float64Array(BANDS);
for (let b = 0; b < BANDS; b++) {
  const fc = Math.sqrt(BAND_EDGES[b] * BAND_EDGES[b + 1]);
  BAND_FC[b] = fc;
  // Emphasize low-frequency (<225 Hz) baritone vs bass discrimination + vocal formant core
  BAND_LOW_EMPH[b] = fc < 225 ? 2.15 : (fc < 380 ? 1.45 : (fc >= 540 && fc <= 3520 ? 1.25 : 1.0));
}

function mkRng(seed = 20261220) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6D2B79F5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

// Dual-resolution radix-2 FFT contexts: 512/256 (WebView Worklet, aCoh=32ms) & 1024/512 (Android Kotlin STFT @ 48 kHz, aCoh=56ms)
function makeStftCtx(fftN, cohTau = 0.032) {
  const half = fftN >> 1;
  const hop = half;
  const br = new Uint16Array(fftN);
  const cos = new Float64Array(half);
  const sin = new Float64Array(half);
  const win = new Float64Array(fftN);
  let bits = 0;
  while ((1 << bits) < fftN) bits++;
  for (let i = 0; i < fftN; i++) {
    let x = i, y = 0;
    for (let b = 0; b < bits; b++) { y = (y << 1) | (x & 1); x >>= 1; }
    br[i] = y;
    win[i] = Math.sqrt(0.5 * (1 - Math.cos((2 * Math.PI * i) / fftN)));
  }
  for (let k = 0; k < half; k++) {
    cos[k] = Math.cos((2 * Math.PI * k) / fftN);
    sin[k] = Math.sin((2 * Math.PI * k) / fftN);
  }
  const binBand = new Int8Array(half).fill(-1);
  const binHz = FS / fftN;
  for (let k = 1; k < half; k++) {
    const f = k * binHz;
    for (let b = 0; b < BANDS; b++) {
      if (f >= BAND_EDGES[b] && f < BAND_EDGES[b + 1]) {
        binBand[k] = b;
        break;
      }
    }
  }
  return { fftN, hop, half, cohTau, br, cos, sin, win, binBand };
}
const STFT_512 = makeStftCtx(512, 0.032);
const STFT_1024 = makeStftCtx(1024, 0.056);

function fftStereo(re, im, ctx = STFT_512) {
  const { fftN, half, br, cos, sin } = ctx;
  for (let i = 0; i < fftN; i++) {
    const j = br[i];
    if (j > i) {
      let t = re[i]; re[i] = re[j]; re[j] = t;
      t = im[i]; im[i] = im[j]; im[j] = t;
    }
  }
  for (let size = 2, step = half; size <= fftN; size <<= 1, step >>= 1) {
    const h = size >> 1;
    for (let s0 = 0; s0 < fftN; s0 += size) {
      for (let k = 0, tw = 0; k < h; k++, tw += step) {
        const a = s0 + k, b = a + h;
        const wr = cos[tw], wi = -sin[tw];
        const xr = re[b] * wr - im[b] * wi;
        const xi = re[b] * wi + im[b] * wr;
        re[b] = re[a] - xr;
        im[b] = im[a] - xi;
        re[a] += xr;
        im[a] += xi;
      }
    }
  }
}

function clamp(v, lo, hi) {
  return v < lo ? lo : v > hi ? hi : v;
}
function smoothStep(e0, e1, x) {
  if (x <= e0) return 0;
  if (x >= e1) return 1;
  const t = (x - e0) / (e1 - e0);
  return t * t * (3 - 2 * t);
}

// --- Synthetic Cinema Multi-Stem Generators (produce clean ground-truth L/R per stem) ---

function genVoiceClip(N, rng, variant) {
  const L = new Float32Array(N), R = new Float32Array(N);
  const f0Base = variant === 0 ? 105 + rng() * 32
    : variant === 1 ? 195 + rng() * 65
      : variant === 4 ? 85 + rng() * 28 // deep baritone cinema voice
        : variant === 5 ? 235 + rng() * 85 // high/female/shouted voice
          : 142 + rng() * 48;
  const syllHz = 2.8 + rng() * 3.8;
  const panR = rng();
  const pan = panR < 0.62
    ? (rng() * 0.16 - 0.08)
    : panR < 0.84
      ? (rng() * 0.44 - 0.22)
      : ((rng() < 0.5 ? -1 : 1) * (0.28 + rng() * 0.34)); // centered, moderate, or wide off-center whisper/callout
  const gL = Math.cos((pan + 1) * Math.PI * 0.25);
  const gR = Math.sin((pan + 1) * Math.PI * 0.25);
  const whisper = variant === 3;
  const warmVoice = variant === 2 || variant === 4;
  const commsVoice = variant === 6;
  const f1 = commsVoice ? 650 + rng() * 200 : 420 + rng() * 280;
  const f2 = commsVoice ? 1650 + rng() * 500 : 1350 + rng() * 750;
  const f3 = commsVoice ? 2350 + rng() * 400 : 2500 + rng() * 650;
  const crispSyll = rng() < 0.55;
  let ph = rng() * 6.28, lp = 0, hp = 0, prev = 0, vLp = 0;
  const phaseOff = rng() * 6.28;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const f0 = f0Base * (1 + 0.14 * Math.sin(2 * Math.PI * (0.7 + 0.35 * (variant % 3)) * t + phaseOff));
    ph += (2 * Math.PI * f0) / FS;
    let env;
    if (crispSyll) {
      const s0 = 0.5 + 0.5 * Math.sin(2 * Math.PI * syllHz * t + phaseOff);
      env = s0 > 0.22 ? (s0 - 0.22) / 0.78 : 0.0;
    } else {
      const syl = Math.pow(Math.max(0, Math.sin(2 * Math.PI * syllHz * t + phaseOff)), 1.35);
      const pause = Math.sin(2 * Math.PI * 0.55 * t + phaseOff) > -0.55 ? 1 : 0.04;
      env = (0.06 + 0.94 * syl) * pause;
    }
    const w = rng() * 2 - 1;
    const d = w - prev; prev = w;
    lp += 0.35 * (d - lp); hp += 0.14 * (lp - hp);
    const breath = (lp - hp) * 0.45;
    let v = 0;
    if (!whisper) {
      const maxH = warmVoice ? 12 : 18;
      for (let h = 1; h <= maxH; h++) {
        const fh = f0 * h;
        if (fh > 7500) break;
        const wF = (0.16 / Math.sqrt(h)) +
          0.65 * Math.exp(-0.5 * Math.pow((fh - f1) / 155, 2)) +
          0.55 * Math.exp(-0.5 * Math.pow((fh - f2) / 300, 2)) +
          0.32 * Math.exp(-0.5 * Math.pow((fh - f3) / 400, 2));
        v += wF * Math.sin(h * ph + 0.37 * h * h);
      }
      if (warmVoice) {
        vLp += 0.20 * (v - vLp);
        v = vLp * 0.24 + breath * 0.04;
      } else {
        v = v * 0.22 + breath * 0.16;
      }
    } else {
      v = breath * 0.85 + 0.08 * Math.sin(ph) + 0.14 * Math.sin(2 * Math.PI * f2 * t) * (0.5 + 0.5 * w);
    }
    const s = env * v;
    L[i] = s * gL;
    R[i] = s * gR;
  }
  return { L, R };
}

function genSfxClip(N, rng, variant) {
  const L = new Float32Array(N), R = new Float32Array(N);
  // Sparse sharp impacts, explosions, centered-sub+lateral-crack cinema booms, rapid combat bursts,
  // gunshots, metallic clangs, centered snare/rimshot
  const rapidCombat = variant === 4;
  const cinemaBoom = variant === 5;
  const hitPeriod = rapidCombat
    ? (0.09 + rng() * 0.14)
    : cinemaBoom
      ? (0.16 + rng() * 0.22)
      : (0.18 + rng() * 0.30);
  let nextHit = Math.floor((0.008 + rng() * 0.06) * FS);
  let active = false, hitAge = 0, hitPan = 0, hitKind = variant;
  let subPh = 0, lp = 0, bp1 = 0, bp2 = 0, metallicF = 1800, hitGain = 1.0;
  let sideSign = rng() < 0.5 ? 1 : -1;
  let fSubBase = 68, fSubChirp = 45, tSubDec = 0.045, tCrackDec = 0.018, lpAlpha = 0.22, spillSide = 0.12;
  for (let i = 0; i < N; i++) {
    if (i >= nextHit) {
      active = true;
      hitAge = 0;
      sideSign = -sideSign;
      const rk = rng();
      if (cinemaBoom) {
        hitKind = 4; // dedicated centered sub punch + alternating lateral crisp crack
      } else if (rapidCombat) {
        hitKind = rk < 0.35 ? 0 : rk < 0.62 ? 4 : rk < 0.85 ? 1 : 3;
      } else {
        hitKind = rk < 0.26 ? 0 : rk < 0.52 ? 4 : rk < 0.72 ? 1 : rk < 0.86 ? 2 : 3;
      }
      hitPan = hitKind === 3
        ? (rng() * 0.18 - 0.09)
        : (rng() < 0.80) ? ((rng() < 0.5 ? -1 : 1) * (0.38 + rng() * 0.57)) : (rng() * 0.36 - 0.18);
      metallicF = 1400 + rng() * 3400;
      hitGain = 0.72 + rng() * 0.55;
      fSubBase = 54 + rng() * 34;
      fSubChirp = 32 + rng() * 52;
      tSubDec = 0.036 + rng() * 0.046;
      tCrackDec = 0.012 + rng() * 0.018;
      lpAlpha = 0.16 + rng() * 0.14;
      spillSide = 0.06 + rng() * 0.22;
      subPh = 0;
      nextHit = i + Math.floor((hitPeriod * (cinemaBoom ? (0.80 + rng() * 0.40) : (0.55 + rng() * 0.85))) * FS);
    }
    let outL = 0, outR = 0;
    if (active) {
      const dt = hitAge / FS;
      hitAge++;
      const w = rng() * 2 - 1;
      lp += lpAlpha * (w - lp);
      if (hitKind === 4) {
        // Cinema LFE/explosion boom: mono-centered decaying sub punch + independent lateral broadband crack
        const eSub = Math.exp(-dt / tSubDec);
        const eCrack = Math.exp(-dt / tCrackDec);
        const instF = fSubBase + fSubChirp * Math.exp(-dt / 0.012);
        subPh += (2 * Math.PI * instF) / FS;
        const punch = 0.86 * eSub * Math.sin(subPh);
        const crack = 1.12 * eCrack * (w - lp);
        outL = hitGain * (0.5 * punch + crack * (sideSign > 0 ? 1.0 : spillSide));
        outR = hitGain * (0.5 * punch + crack * (sideSign < 0 ? 1.0 : spillSide));
        if (dt > 0.30) active = false;
      } else {
        let s = 0;
        if (hitKind === 0) {
          // Explosion / heavy impact (fast transient + sub drop + crisp broadband shockwave)
          const eSub = Math.exp(-dt / (0.045 + 0.045 * (variant % 2)));
          const eCrack = Math.exp(-dt / 0.020);
          subPh += (2 * Math.PI * (52 + 65 * eCrack)) / FS;
          s = hitGain * (0.52 * eSub * Math.sin(subPh) + 0.62 * eCrack * (w - 0.35 * lp) + 0.24 * Math.exp(-dt / 0.055) * lp);
          if (dt > 0.30) active = false;
        } else if (hitKind === 1) {
          // Gunshot / crack / footsteps (ultra-fast wideband transient)
          const e = Math.exp(-dt / 0.017);
          s = hitGain * (0.76 * e * (w * 0.68 + (w - lp) * 0.65) + 0.38 * Math.exp(-dt / 0.032) * Math.sin(2 * Math.PI * 165 * dt));
          if (dt > 0.12) active = false;
        } else if (hitKind === 2) {
          // Metallic clang / laser / sword / off-screen mechanical SFX
          const e = Math.exp(-dt / 0.058);
          const r = 0.3 * w + 1.15 * bp1 - 0.72 * bp2;
          bp2 = bp1; bp1 = r;
          s = hitGain * e * (0.38 * Math.sin(2 * Math.PI * metallicF * dt) + 0.28 * Math.sin(2 * Math.PI * metallicF * 1.414 * dt) + 0.26 * r);
          if (dt > 0.22) active = false;
        } else {
          // Centered crisp snare drum / rimshot (190 Hz shell + broadband wire snap)
          const eBody = Math.exp(-dt / 0.028);
          const eWire = Math.exp(-dt / 0.045);
          s = hitGain * (0.48 * eBody * Math.sin(2 * Math.PI * (185 + 35 * Math.exp(-dt / 0.008)) * dt) +
            0.62 * eWire * (w - 0.72 * lp));
          if (dt > 0.16) active = false;
        }
        const gL = Math.cos((hitPan + 1) * Math.PI * 0.25);
        const gR = Math.sin((hitPan + 1) * Math.PI * 0.25);
        outL = s * gL;
        outR = s * gR;
      }
    }
    L[i] = outL;
    R[i] = outR;
  }
  return { L, R };
}

function genMusicClip(N, rng, variant) {
  const L = new Float32Array(N), R = new Float32Array(N);
  const p0 = rng() * 6.28;
  if (variant === 6) {
    // Centered solo cello / bowed low strings (coherent L≈R, smooth vibrato, warm decaying harmonics, NO syllabic mod)
    const f0 = [98.0, 110.0, 130.8, 146.8, 164.8, 196.0, 220.0][Math.floor(rng() * 7)];
    const vibRate = 4.6 + rng() * 1.4;
    const vibDepth = 0.004 + rng() * 0.006;
    const swellRate = 0.25 + rng() * 0.45;
    const pan = rng() * 0.10 - 0.05;
    const gL = Math.cos((pan + 1) * Math.PI * 0.25);
    const gR = Math.sin((pan + 1) * Math.PI * 0.25);
    const hWeights = [1.0, 0.55 + rng() * 0.15, 0.30 + rng() * 0.10, 0.18 + rng() * 0.08, 0.09, 0.05];
    const hPh = hWeights.map(() => rng() * 6.28);
    let ph = rng() * 6.28;
    for (let i = 0; i < N; i++) {
      const t = i / FS;
      const vib = 1 + vibDepth * Math.sin(2 * Math.PI * vibRate * t + p0);
      ph += (2 * Math.PI * f0 * vib) / FS;
      const swell = 0.72 + 0.28 * Math.sin(2 * Math.PI * swellRate * t + p0);
      let s = 0;
      for (let h = 0; h < hWeights.length; h++) {
        s += hWeights[h] * Math.sin((h + 1) * ph + hPh[h]);
      }
      s *= 0.22 * swell;
      L[i] = s * gL;
      R[i] = s * gR;
    }
    return { L, R };
  }
  if (variant === 7) {
    // Centered solo piano / acoustic chord (coherent L≈R, polyphonic harmonic sustain, zero syllabic formant modulation)
    const root = [130.8, 146.8, 164.8, 196.0, 220.0, 261.6][Math.floor(rng() * 6)];
    const notes = [1.0, 1.25, 1.5, 2.0, 2.5];
    const pan = rng() * 0.14 - 0.07;
    const gL = Math.cos((pan + 1) * Math.PI * 0.25);
    const gR = Math.sin((pan + 1) * Math.PI * 0.25);
    const strikePeriod = Math.floor((0.60 + rng() * 0.55) * FS);
    const phs = notes.map(() => rng() * 6.28);
    for (let i = 0; i < N; i++) {
      const age = (i % strikePeriod) / FS;
      const atk = Math.min(1, age / 0.018);
      const dec = 0.28 + 0.72 * Math.exp(-age / 0.65);
      const t = i / FS;
      let s = 0;
      for (let n = 0; n < notes.length; n++) {
        const fn = root * notes[n];
        s += (0.28 / (1 + 0.25 * n)) * (
          Math.sin(2 * Math.PI * fn * t + phs[n]) +
          0.42 * Math.exp(-age / 0.22) * Math.sin(2 * Math.PI * 2 * fn * t + phs[n]) +
          0.18 * Math.exp(-age / 0.12) * Math.sin(2 * Math.PI * 3 * fn * t + phs[n])
        );
      }
      const v = 0.28 * atk * dec * s;
      L[i] = v * gL;
      R[i] = v * gR;
    }
    return { L, R };
  }
  if (variant === 8) {
    // Deep sustained musical bass / sub-bass drone (45-105 Hz + warm 2nd/3rd harmonics, smooth steady envelope)
    const fBase = [46.2, 55.0, 61.7, 65.4, 73.4, 82.4, 98.0][Math.floor(rng() * 7)];
    const stepDur = Math.floor((0.45 + rng() * 0.50) * FS);
    let ph = rng() * 6.28;
    for (let i = 0; i < N; i++) {
      const f = fBase * ((Math.floor(i / stepDur) & 1) === 0 ? 1.0 : 1.1892);
      ph += (2 * Math.PI * f) / FS;
      const swell = 0.86 + 0.14 * Math.sin(2 * Math.PI * 0.5 * (i / FS) + p0);
      const s = 0.39 * swell * (0.72 * Math.sin(ph) + 0.22 * Math.sin(2 * ph + 0.3) + 0.08 * Math.sin(3 * ph + 0.7));
      L[i] = s;
      R[i] = s;
    }
    return { L, R };
  }
  if (variant >= 9) {
    // Epic orchestra score + sustained deep bass foundation + upper string overtones (up to ~9 kHz)
    const root = variant === 11
      ? [110.0, 130.8, 146.8, 164.8, 196.0][Math.floor(rng() * 5)]
      : [55.0, 65.4, 73.4, 82.4, 98.0][Math.floor(rng() * 5)];
    const chord = [1, 1.5, 2, 3, 4, 5, 6, 8, 10, 12, 16];
    const det = chord.map(() => (rng() - 0.5) * 1.4);
    const phs = chord.map(() => rng() * 6.28);
    const swRate = 0.30 + rng() * 0.45;
    for (let i = 0; i < N; i++) {
      const t = i / FS;
      const sw = 0.68 + 0.32 * Math.sin(2 * Math.PI * swRate * t + p0);
      let sL = (variant === 11 ? 0.22 : 0.26) * Math.sin(2 * Math.PI * root * t + phs[0]);
      let sR = (variant === 11 ? 0.22 : 0.26) * Math.sin(2 * Math.PI * root * t + phs[0] + 0.08);
      for (let c = 1; c < chord.length; c++) {
        const f = root * chord[c];
        if (f > 9000) continue;
        const w = 0.21 / Math.pow(c, 0.52);
        sL += w * Math.sin(2 * Math.PI * f * t + phs[c]);
        sR += w * Math.sin(2 * Math.PI * (f + det[c]) * t + phs[c] + 0.8 + 0.3 * c);
      }
      L[i] = sw * sL;
      R[i] = sw * sR;
    }
    return { L, R };
  }
  const root = [65.4, 73.4, 82.4, 98.0, 110.0, 130.8][Math.floor(rng() * 6)];
  const antiPhase = variant === 2;
  const warmScoreBed = variant === 4 || variant === 5;
  const wide = antiPhase ? 1.0 : (0.55 + rng() * 0.45);
  const swellRate = 0.25 + rng() * 0.55;
  const chord = warmScoreBed ? [1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10] : [1, 1.5, 2, 2.5, 3, 4, 5, 6];
  const detunes = chord.map(() => (rng() - 0.5) * 1.8);
  const phases = chord.map(() => rng() * 6.28);
  const maxHz = warmScoreBed ? 1500 : 6000;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const sw = 0.60 + 0.40 * Math.sin(2 * Math.PI * swellRate * t + p0);
    const vib = 1 + 0.006 * Math.sin(2 * Math.PI * 5.2 * t);
    let mL = 0, mR = 0;
    for (let c = 0; c < chord.length; c++) {
      const f = root * chord[c] * vib;
      if (f > maxHz) continue;
      const w = 0.22 / Math.pow(c + 1, 0.65);
      const sL = Math.sin(2 * Math.PI * f * t + phases[c]);
      const sR = antiPhase ? -sL : Math.sin(2 * Math.PI * (f + detunes[c]) * t + phases[c] + 0.9 + 0.4 * c);
      mL += w * sL;
      mR += w * sR;
    }
    const mid = 0.5 * (mL + mR);
    const sid = 0.5 * (mL - mR) * wide;
    L[i] = sw * (mid + sid);
    R[i] = sw * (mid - sid);
  }
  return { L, R };
}

function genAmbienceClip(N, rng, variant) {
  const L = new Float32Array(N), R = new Float32Array(N);
  let lpL1 = 0, lpR1 = 0, lpL2 = 0, lpR2 = 0;
  // 0: stereo rain (uncorrelated bright/broadband), 1: crowd/city bed (mid-weighted uncorrelated), 2: wind/room tone
  const a1 = variant === 0 ? 0.55 : variant === 1 ? 0.16 : 0.07;
  const a2 = variant === 0 ? 0.14 : variant === 1 ? 0.035 : 0.015;
  const p0 = rng() * 6.28;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const wL = rng() * 2 - 1, wR = rng() * 2 - 1;
    lpL1 += a1 * (wL - lpL1); lpR1 += a1 * (wR - lpR1);
    lpL2 += a2 * (wL - lpL2); lpR2 += a2 * (wR - lpR2);
    const slowDrift = 0.80 + 0.20 * Math.sin(2 * Math.PI * 0.35 * t + p0);
    let aL, aR;
    if (variant === 0) {
      // Rain: broadband + crisp HF hiss + light stereo droplets
      aL = (0.55 * (wL - 0.35 * lpL2) + 0.35 * lpL1) * 0.42;
      aR = (0.55 * (wR - 0.35 * lpR2) + 0.35 * lpR1) * 0.42;
    } else if (variant === 1) {
      // Crowd murmur / diffuse hall ambience
      aL = (lpL1 - 0.65 * lpL2) * 0.95;
      aR = (lpR1 - 0.65 * lpR2) * 0.95;
    } else {
      // Wind / diffuse outdoor bed
      aL = (0.65 * lpL1 + 0.35 * lpL2) * 0.85;
      aR = (0.65 * lpR1 + 0.35 * lpR2) * 0.85;
    }
    L[i] = slowDrift * aL;
    R[i] = slowDrift * aR;
  }
  return { L, R };
}

function genBaritoneClip(N, rng, withRoom = false, exactF0 = 0) {
  const L = new Float32Array(N), R = new Float32Array(N);
  const f0Base = exactF0 > 0 ? exactF0 : (75 + rng() * 45); // 75-120 Hz deep cinema baritone
  const syllHz = 2.6 + rng() * 3.0;
  const pan = rng() < 0.72 ? (rng() * 0.14 - 0.07) : ((rng() < 0.5 ? -1 : 1) * (0.14 + rng() * 0.24));
  const gL = Math.cos((pan + 1) * Math.PI * 0.25);
  const gR = Math.sin((pan + 1) * Math.PI * 0.25);
  const f1 = 380 + rng() * 190; // chesty low F1
  const f2 = 1050 + rng() * 450;
  const f3 = 2250 + rng() * 550;
  const phaseOff = rng() * 6.28;
  let ph = rng() * 6.28, prev = 0, lp = 0, hp = 0;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const f0 = f0Base * (1 + 0.11 * Math.sin(2 * Math.PI * (0.8 + 0.4 * (phaseOff % 1)) * t + phaseOff));
    ph += (2 * Math.PI * f0) / FS;
    const s0 = 0.5 + 0.5 * Math.sin(2 * Math.PI * syllHz * t + phaseOff);
    const pause = Math.sin(2 * Math.PI * 0.75 * t + phaseOff) > -0.62 ? 1.0 : 0.05;
    const env = (s0 > 0.20 ? Math.pow((s0 - 0.20) / 0.80, 1.15) : 0.02) * pause;
    const w = rng() * 2 - 1;
    const d = w - prev; prev = w;
    lp += 0.30 * (d - lp); hp += 0.12 * (lp - hp);
    const breath = (lp - hp) * 0.12;
    let v = 0;
    for (let h = 1; h <= 22; h++) {
      const fh = f0 * h;
      if (fh > 5200) break;
      const chest = h <= 3 ? (0.85 / Math.sqrt(h)) : (0.18 / Math.sqrt(h));
      const wF = chest +
        0.72 * Math.exp(-0.5 * Math.pow((fh - f1) / 145, 2)) +
        0.50 * Math.exp(-0.5 * Math.pow((fh - f2) / 260, 2)) +
        0.30 * Math.exp(-0.5 * Math.pow((fh - f3) / 360, 2));
      v += wF * Math.sin(h * ph + 0.29 * h * h);
    }
    const s = env * (v * 0.19 + breath * 0.25);
    L[i] = s * gL;
    R[i] = s * gR;
  }
  if (withRoom) applyRoomReverbInPlace(L, R, 0.22 + rng() * 0.18, 0.10 + rng() * 0.14);
  return { L, R };
}

function genDoubleBassClip(N, rng, exactF0 = 0) {
  const L = new Float32Array(N), R = new Float32Array(N);
  const f0Choices = [73.4, 82.4, 87.3, 98.0, 110.0];
  const f0 = exactF0 > 0 ? exactF0 : f0Choices[Math.floor(rng() * f0Choices.length)];
  const plucked = rng() < 0.35;
  const vibRate = 4.2 + rng() * 1.6;
  const vibDepth = plucked ? 0.002 : (0.005 + rng() * 0.006);
  const pan = rng() < 0.55 ? (rng() * 0.16 - 0.08) : ((rng() < 0.5 ? -1 : 1) * (0.15 + rng() * 0.32));
  const gL = Math.cos((pan + 1) * Math.PI * 0.25);
  const gR = Math.sin((pan + 1) * Math.PI * 0.25);
  const p0 = rng() * 6.28;
  const hW = [1.0, 0.62 + rng() * 0.18, 0.36 + rng() * 0.14, 0.18 + rng() * 0.08, 0.10, 0.05];
  const hPh = hW.map(() => rng() * 6.28);
  const period = Math.floor((0.45 + rng() * 0.45) * FS);
  let ph = rng() * 6.28;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const vib = 1 + vibDepth * Math.sin(2 * Math.PI * vibRate * t + p0);
    ph += (2 * Math.PI * f0 * vib) / FS;
    let env;
    if (plucked) {
      const age = (i % period) / FS;
      env = Math.min(1, age / 0.008) * (0.20 + 0.80 * Math.exp(-age / 0.26));
    } else {
      env = 0.78 + 0.22 * Math.sin(2 * Math.PI * 0.35 * t + p0);
    }
    let s = 0;
    for (let h = 0; h < hW.length; h++) {
      const damp = plucked ? Math.exp(-h * 0.22) : 1.0;
      s += hW[h] * damp * Math.sin((h + 1) * ph + hPh[h]);
    }
    s *= 0.28 * env;
    L[i] = s * gL;
    R[i] = s * gR;
  }
  return { L, R };
}

/**
 * Extracts exact sequence of (BANDS*6+8)-dim level-invariant features + BANDSx4 ground-truth IRM masks
 * using the EXACT SAME math that runs in WebView JS and Native Kotlin!
 */
function extractSequence(stemsLR, mixL, mixR, ctx = STFT_512) {
  const { fftN, hop, half, win, binBand } = ctx;
  const N = mixL.length;
  const numHops = Math.floor((N - fftN) / hop);
  const re = new Float64Array(fftN), im = new Float64Array(fftN);
  const sRe = new Float64Array(fftN), sIm = new Float64Array(fftN);
  const prevBandE = new Float64Array(BANDS);
  const pll = new Float64Array(half), prr = new Float64Array(half);
  const plrRe = new Float64Array(half), plrIm = new Float64Array(half);
  const aCoh = Math.exp(-(hop / FS) / (ctx.cohTau || 0.032)), bCoh = 1 - aCoh;
  let syllFast = 0, syllSlow = 0, syllMod = 0;
  let envFast = 0, envSlow = 0;
  const aSyllF = 1 - Math.exp(-(hop / FS) / 0.018);
  const aSyllS = 1 - Math.exp(-(hop / FS) / 0.140);
  const aEnvF = 1 - Math.exp(-(hop / FS) / 0.010);
  const aEnvS = 1 - Math.exp(-(hop / FS) / 0.120);
  const aBF = 1 - Math.exp(-(hop / FS) / 0.024);
  const aBS = 1 - Math.exp(-(hop / FS) / 0.240);
  const bandFastE = new Float64Array(BANDS);
  const bandSlowE = new Float64Array(BANDS);

  const feats = [];
  const targets = [];
  const weights = [];

  const binHz = FS / fftN;

  for (let h = 0; h < numHops; h++) {
    const off = h * hop;
    for (let j = 0; j < fftN; j++) {
      const wj = win[j];
      re[j] = mixL[off + j] * wj;
      im[j] = mixR[off + j] * wj;
    }
    fftStereo(re, im, ctx);

    const bandE = new Float64Array(BANDS);
    const bandInPhNum = new Float64Array(BANDS);
    const bandDiffNum = new Float64Array(BANDS);
    const bandPan = new Float64Array(BANDS);
    const bandPeak = new Float64Array(BANDS);
    const bandSumE = new Float64Array(BANDS);
    const bandCnt = new Int32Array(BANDS);
    let totE = 1e-18, eL = 1e-18, eR = 1e-18, eMid = 1e-18, eDiff = 1e-18;
    let eSub = 1e-18, eHi = 1e-18, eFormant = 1e-18;
    let tonalPeak = 0, tonalSum = 1e-18, tonalCnt = 0;
    let geoLogSum = 0, geoCnt = 0;

    for (let k = 1; k < half; k++) {
      const kn = fftN - k;
      const zr = re[k], zi = im[k], nr = re[kn], ni = im[kn];
      const xlr = 0.5 * (zr + nr), xli = 0.5 * (zi - ni);
      const xrr = 0.5 * (zi + ni), xri = 0.5 * (nr - zr);
      const pl = xlr * xlr + xli * xli;
      const pr = xrr * xrr + xri * xri;
      const eBin = 0.5 * (pl + pr);
      const pL = aCoh * pll[k] + bCoh * pl + 1e-24;
      const pR = aCoh * prr[k] + bCoh * pr + 1e-24;
      const pRe = aCoh * plrRe[k] + bCoh * (xlr * xrr + xli * xri);
      const pIm = aCoh * plrIm[k] + bCoh * (xli * xrr - xlr * xri);
      pll[k] = pL; prr[k] = pR; plrRe[k] = pRe; plrIm[k] = pIm;

      const den = Math.sqrt(pL * pR) + 1e-20;
      const coher = Math.min(1, Math.hypot(pRe, pIm) / den);
      const signedInPh = clamp(pRe / (0.5 * (pL + pR) + 1e-20), -1, 1);
      const bal = Math.abs(pL - pR) / (pL + pR + 1e-20);
      const mr = 0.5 * (xlr + xrr), mi = 0.5 * (xli + xri);
      const sr = 0.5 * (xlr - xrr), si = 0.5 * (xli - xri);
      const pm = mr * mr + mi * mi;
      const ps = sr * sr + si * si;

      totE += eBin; eL += pl; eR += pr; eMid += pm; eDiff += ps * (1 - 0.5 * coher);
      const f = k * binHz;
      if (f < 165) eSub += eBin;
      if (f >= 4000) eHi += eBin;
      if (f >= 450 && f <= 2800) {
        eFormant += pm * Math.max(0, signedInPh);
        tonalSum += eBin;
        tonalCnt++;
        if (eBin > tonalPeak) tonalPeak = eBin;
      }
      const b = binBand[k];
      if (b >= 0) {
        bandE[b] += eBin;
        bandInPhNum[b] += eBin * signedInPh * (1 - 0.45 * bal);
        bandDiffNum[b] += eBin * (1 - coher);
        bandPan[b] += eBin * bal;
        bandSumE[b] += eBin;
        bandCnt[b]++;
        if (eBin > bandPeak[b]) bandPeak[b] = eBin;
      }
    }

    const rms = Math.sqrt(totE * (4 / (fftN * fftN)));
    const fAmp = Math.sqrt(eFormant * (4 / (fftN * fftN)));
    if (h === 0) {
      syllFast = fAmp; syllSlow = fAmp;
      envFast = rms; envSlow = rms;
      for (let b = 0; b < BANDS; b++) {
        const sh = (bandE[b] + 1e-18) / (totE + 1e-18);
        bandFastE[b] = sh; bandSlowE[b] = sh;
      }
    } else {
      syllFast += aSyllF * (fAmp - syllFast);
      syllSlow += aSyllS * (fAmp - syllSlow);
      envFast += aEnvF * (rms - envFast);
      envSlow += aEnvS * (rms - envSlow);
    }
    const instSyll = clamp(Math.abs(syllFast - syllSlow) / (syllSlow + 1e-5), 0, 1.5);
    syllMod += (instSyll > syllMod ? 0.25 : 0.08) * (instSyll - syllMod);

    const x = new Float32Array(IN_DIM);
    for (let b = 0; b < BANDS; b++) {
      const eb = bandE[b];
      const share = (eb + 1e-18) / (totE + 1e-18);
      const flux = h === 0 ? 0 : Math.max(0, (eb - prevBandE[b]) / (eb + prevBandE[b] + 1e-18));
      const pan = clamp(bandPan[b] / (eb + 1e-18), 0, 1);
      const meanB = bandSumE[b] / Math.max(1, bandCnt[b]) + 1e-20;
      const p2mB = bandCnt[b] >= 2 ? (bandPeak[b] / meanB) : 1.0;
      const tone = clamp(smoothStep(1.5, 6.0, p2mB), 0, 1);
      if (h > 0) {
        bandFastE[b] += aBF * (share - bandFastE[b]);
        bandSlowE[b] += aBS * (share - bandSlowE[b]);
      }
      const modB = clamp(((bandFastE[b] - bandSlowE[b]) / (bandFastE[b] + bandSlowE[b] + 1e-6)) * 2.5, -1, 1);
      const fi = b * 6;
      x[fi + 0] = clamp((Math.log10(share) + 3.0) / 3.0, 0, 1);
      x[fi + 1] = clamp(bandInPhNum[b] / (eb + 1e-18), -1, 1);
      x[fi + 2] = clamp(flux * 2.0, 0, 1);
      x[fi + 3] = pan;
      x[fi + 4] = tone;
      x[fi + 5] = modB;
      prevBandE[b] = eb;
      geoLogSum += Math.log(eb + 1e-18);
      geoCnt++;
    }
    const arithMean = totE / BANDS;
    const geomMean = Math.exp(geoLogSum / Math.max(1, geoCnt));
    const flatness = clamp(geomMean / (arithMean + 1e-18), 0, 1);
    const peakToMean = tonalPeak / (tonalSum / Math.max(1, tonalCnt) + 1e-18);
    const harmonicity = smoothStep(2.2, 8.5, peakToMean) * (1 - 0.65 * flatness);
    const panAsym = Math.abs(eL - eR) / (eL + eR + 1e-18);
    const diffuseRatio = clamp(eDiff / (eMid + eDiff + 1e-18), 0, 1);
    const subRatio = clamp(eSub / totE, 0, 1);
    const hfRatio = clamp(eHi / totE, 0, 1);
    const transientCrest = clamp((envFast / (envSlow + 1e-5) - 1.05) / 1.4, 0, 1);

    const gOff = BANDS * 6;
    x[gOff + 0] = harmonicity;
    x[gOff + 1] = clamp(syllMod, 0, 1);
    x[gOff + 2] = flatness;
    x[gOff + 3] = panAsym;
    x[gOff + 4] = diffuseRatio;
    x[gOff + 5] = subRatio;
    x[gOff + 6] = hfRatio;
    x[gOff + 7] = transientCrest;

    // Ground-truth per-band Ideal Ratio Mask (IRM) from clean isolated stems
    const stemBandE = [new Float64Array(BANDS), new Float64Array(BANDS), new Float64Array(BANDS), new Float64Array(BANDS)];
    for (let st = 0; st < STEMS; st++) {
      const sl = stemsLR[st].L, sr = stemsLR[st].R;
      if (!sl) continue;
      for (let j = 0; j < fftN; j++) {
        const wj = win[j];
        sRe[j] = sl[off + j] * wj;
        sIm[j] = sr[off + j] * wj;
      }
      fftStereo(sRe, sIm, ctx);
      for (let k = 1; k < half; k++) {
        const b = binBand[k];
        if (b < 0) continue;
        const kn = fftN - k;
        const zr = sRe[k], zi = sIm[k], nr = sRe[kn], ni = sIm[kn];
        const xlr = 0.5 * (zr + nr), xli = 0.5 * (zi - ni);
        const xrr = 0.5 * (zi + ni), xri = 0.5 * (nr - zr);
        stemBandE[st][b] += 0.5 * (xlr * xlr + xli * xli + xrr * xrr + xri * xri);
      }
    }

    const y = new Float32Array(OUT_DIM);
    const wBand = new Float32Array(BANDS);
    const bShare = new Float32Array(BANDS);
    const gtStem = new Float32Array(STEMS);
    let sumAllS = 0;
    for (let b = 0; b < BANDS; b++) {
      const sumS = stemBandE[0][b] + stemBandE[1][b] + stemBandE[2][b] + stemBandE[3][b];
      sumAllS += sumS;
      if (sumS > 1e-14) {
        for (let st = 0; st < STEMS; st++) {
          y[b * STEMS + st] = stemBandE[st][b] / sumS;
          gtStem[st] += stemBandE[st][b];
        }
        wBand[b] = 0.25 + 0.75 * clamp(bandE[b] / (totE * 0.15 + 1e-18), 0, 1);
      } else {
        for (let st = 0; st < STEMS; st++) y[b * STEMS + st] = 0.25;
        wBand[b] = 0.05;
      }
    }
    const invAll = sumAllS > 1e-14 ? 1 / sumAllS : 0;
    for (let b = 0; b < BANDS; b++) bShare[b] = invAll * (stemBandE[0][b] + stemBandE[1][b] + stemBandE[2][b] + stemBandE[3][b]);
    for (let st = 0; st < STEMS; st++) gtStem[st] *= invAll;

    if (h >= 2) {
      feats.push(x);
      targets.push(y);
      weights.push(wBand);
      if (!feats._bShares) { feats._bShares = []; feats._gtStems = []; }
      feats._bShares.push(bShare);
      feats._gtStems.push(gtStem);
    }
  }
  return { feats, targets, weights, bShares: feats._bShares || [], gtStems: feats._gtStems || [] };
}

function buildDataset(numSeq, seed, enrichAnchors = true) {
  const rng = mkRng(seed);
  const seqs = [];
  const seqLenSamples = FFT_N + HOP * 56; // ~54 hops (~288 ms causal sequence covering full impact->tail->impact + syllables)
  for (let i = 0; i < numSeq; i++) {
    // Explicit v4 hard-anchor slice (~32% of anchors):
    //   0: Solo deep male baritone (75-120 Hz F0 + realistic chest/formants, dry & slight room)
    //   1: Deep male baritone + orchestra / sustained bass
    //   2: 82 Hz double bass / cello + dialogue
    //   3: Whispered/quiet dialogue under battle/explosion/rain at -6..0 dB SNR
    if (enrichAnchors && (i % 10) < 3) {
      const hardMode = Math.floor(i / 10) % 4;
      const globalGain = Math.pow(10, (-22 * rng()) / 20);
      const stems = [
        { L: null, R: null },
        { L: null, R: null },
        { L: null, R: null },
        { L: null, R: null },
      ];
      const active = [false, false, false, false];
      const gStems = [1, 1, 1, 1];
      if (hardMode === 0) {
        // Solo deep male baritone (75-120 Hz, dry or mild room reverb)
        stems[0] = genBaritoneClip(seqLenSamples, rng, rng() < 0.45);
        active[0] = true;
      } else if (hardMode === 1) {
        // Deep male baritone + orchestra / sustained bass (-6..+6 dB SNR)
        stems[0] = genBaritoneClip(seqLenSamples, rng, rng() < 0.35);
        stems[2] = genMusicClip(seqLenSamples, rng, rng() < 0.55 ? 8 : 9 + Math.floor(rng() * 3));
        active[0] = true; active[2] = true;
        const snrDb = -6 + rng() * 12;
        gStems[0] = 0.65 * Math.pow(10, snrDb / 20);
        gStems[2] = 0.65;
      } else if (hardMode === 2) {
        // 82 Hz double bass / cello + dialogue
        const exactF = 73.4 + rng() * 24.6; // centered around 82.4 Hz E2 double bass
        stems[0] = rng() < 0.5 ? genBaritoneClip(seqLenSamples, rng, false) : genVoiceClip(seqLenSamples, rng, Math.floor(rng() * 7));
        stems[2] = genDoubleBassClip(seqLenSamples, rng, rng() < 0.65 ? 82.4 : exactF);
        active[0] = true; active[2] = true;
        const snrDb = -6 + rng() * 10;
        gStems[0] = 0.60 * Math.pow(10, snrDb / 20);
        gStems[2] = 0.85;
      } else {
        // Whispered/quiet dialogue under battle/explosion/rain at -6..0 dB SNR
        const vVar = rng() < 0.50 ? 3 : (rng() < 0.78 ? 4 : Math.floor(rng() * 7));
        stems[0] = vVar === 4 ? genBaritoneClip(seqLenSamples, rng, rng() < 0.25) : genVoiceClip(seqLenSamples, rng, vVar);
        stems[1] = genSfxClip(seqLenSamples, rng, rng() < 0.55 ? 5 : 4);
        stems[3] = genAmbienceClip(seqLenSamples, rng, rng() < 0.75 ? 0 : 1);
        active[0] = true; active[1] = true; active[3] = true;
        const snrDb = -6 + rng() * 6; // -6..0 dB SNR
        gStems[0] = 0.75 * Math.pow(10, snrDb / 20);
        gStems[1] = 0.68 + rng() * 0.25;
        gStems[3] = 0.42 + rng() * 0.35;
      }
      const mixL = new Float32Array(seqLenSamples);
      const mixR = new Float32Array(seqLenSamples);
      for (let st = 0; st < STEMS; st++) {
        if (!stems[st].L) continue;
        const sl = stems[st].L, sr = stems[st].R;
        // RMS-normalize active clip lightly before applying exact SNR gain
        let sq = 0;
        for (let n = 0; n < seqLenSamples; n++) sq += 0.5 * (sl[n] * sl[n] + sr[n] * sr[n]);
        const rms = Math.sqrt(sq / seqLenSamples);
        const norm = rms > 1e-4 ? (0.14 / rms) : 1.0;
        const g = globalGain * gStems[st] * norm;
        for (let n = 0; n < seqLenSamples; n++) {
          sl[n] *= g; sr[n] *= g;
          mixL[n] += sl[n];
          mixR[n] += sr[n];
        }
      }
      const stftCtx = (i & 1) === 1 ? STFT_1024 : STFT_512;
      const seq = extractSequence(stems, mixL, mixR, stftCtx);
      seq.active = active;
      seq.numActive = active[0] + active[1] + active[2] + active[3];
      seqs.push(seq);
      continue;
    }

    // Balanced hard multi-stem cinema curriculum: 24% pure, 24% 2-stem, 24% 3-stem, 28% full 4-stem dense battles
    const r = rng();
    const active = [false, false, false, false];
    let isDenseBattle = false;
    let hasSubBass = false;
    let isPureBassPair = false;
    if (r < 0.24) {
      active[i % 4] = true;
    } else if (r < 0.48) {
      // Equal hard pairs with extra Voice+Music/SubBass anchor coverage
      const pairs = [[0, 2], [0, 1], [1, 2], [0, 3], [2, 3], [1, 3], [0, 2]];
      const pr = pairs[i % pairs.length];
      active[pr[0]] = true; active[pr[1]] = true;
      if (pr[0] === 0 && pr[1] === 2) {
        const rb = rng();
        if (rb < 0.65) isPureBassPair = true;
        else if (rb < 0.85) hasSubBass = true;
      }
    } else if (r < 0.76) {
      const drops = [3, 3, 1, 2, 0]; // cinema 3-stem mixes frequently have Voice+SFX+Music without ambience bed
      const drop = drops[Math.floor(rng() * (rng() < 0.72 ? 3 : 5))];
      for (let k = 0; k < 4; k++) active[k] = k !== drop;
      if (active[0] && active[2] && rng() < 0.22) hasSubBass = true;
    } else {
      active.fill(true);
      isDenseBattle = true;
      hasSubBass = rng() < 0.65;
    }
    const musicBassDominant = isDenseBattle && hasSubBass && rng() < 0.55;

    // Random overall gain (-24 dB .. 0 dB) to enforce strict level-invariance
    const globalGain = Math.pow(10, (-22 * rng()) / 20);
    const isPureMusic = active[2] && !active[0] && !active[1] && !active[3];
    const isPureSfx = active[1] && !active[0] && !active[2] && !active[3];
    const isVxm3 = active[0] && active[1] && active[2] && !active[3] && !hasSubBass;
    const musVar = (isPureMusic && rng() < 0.26) || isPureBassPair
      ? 8
      : (isPureMusic && rng() < 0.34)
        ? 6
        : (isPureMusic && rng() < 0.24)
          ? 7
          : (isVxm3 && rng() < 0.55)
            ? (rng() < 0.5 ? 4 : 5)
            : (hasSubBass ? 9 + Math.floor(rng() * 3) : Math.floor(rng() * 12));
    const sfxVar = isDenseBattle
      ? (rng() < 0.35 ? 5 : rng() < 0.65 ? 4 : Math.floor(rng() * 4))
      : (isPureSfx && rng() < 0.40 ? 5 : Math.floor(rng() * 6));
    const stems = [
      active[0] ? (rng() < 0.22 ? genBaritoneClip(seqLenSamples, rng, rng() < 0.30) : genVoiceClip(seqLenSamples, rng, Math.floor(rng() * 7))) : { L: null, R: null },
      active[1] ? genSfxClip(seqLenSamples, rng, sfxVar) : { L: null, R: null },
      active[2] ? (musVar === 8 && rng() < 0.45 ? genDoubleBassClip(seqLenSamples, rng, 0) : genMusicClip(seqLenSamples, rng, musVar)) : { L: null, R: null },
      active[3] ? genAmbienceClip(seqLenSamples, rng, Math.floor(rng() * 3)) : { L: null, R: null },
    ];
    // On dense battles, layer a separate bassline into Music stem (realistic cinema mix)
    if (hasSubBass && stems[2].L) {
      const bass = rng() < 0.40 ? genDoubleBassClip(seqLenSamples, rng, 0) : genMusicClip(seqLenSamples, rng, 8);
      const bG = musicBassDominant ? (0.85 + rng() * 0.75) : (0.45 + rng() * 0.55);
      for (let n = 0; n < seqLenSamples; n++) {
        stems[2].L[n] += bass.L[n] * bG;
        stems[2].R[n] += bass.R[n] * bG;
      }
    }
    const mixL = new Float32Array(seqLenSamples);
    const mixR = new Float32Array(seqLenSamples);
    const softVoiceMix = active[0] && active[2] && !active[3] && rng() < 0.36;
    for (let st = 0; st < STEMS; st++) {
      if (!stems[st].L) continue;
      // Realistic cinema stem balance: keep Ambience varied & SFX clearly present in battles,
      // plus music+sub-bass-dominant dense 4-stem battles and soft-dialogue-under-score mixes.
      const gScale = musicBassDominant
        ? (st === 2 ? (1.05 + rng() * 0.65) : st === 3 ? (0.28 + rng() * 0.45) : st === 0 ? (0.28 + rng() * 0.40) : (0.28 + rng() * 0.48))
        : isDenseBattle
          ? (st === 3 ? (0.10 + rng() * 0.48) : st === 0 ? (0.55 + rng() * 0.95) : st === 1 ? (0.52 + rng() * 0.98) : (0.38 + rng() * 0.88))
          : isPureBassPair
            ? (st === 0 ? (0.25 + rng() * 0.65) : (0.75 + rng() * 0.65))
            : softVoiceMix
              ? (st === 0 ? (0.26 + rng() * 0.28) : st === 1 ? (0.45 + rng() * 0.55) : (0.80 + rng() * 0.50))
              : (st === 1 ? (0.50 + rng() * 1.00) : (0.40 + rng() * 1.00));
      const g = globalGain * gScale;
      const sl = stems[st].L, sr = stems[st].R;
      for (let n = 0; n < seqLenSamples; n++) {
        sl[n] *= g; sr[n] *= g;
        mixL[n] += sl[n];
        mixR[n] += sr[n];
      }
    }
    const stftCtx = (i & 1) === 1 ? STFT_1024 : STFT_512;
    const seq = extractSequence(stems, mixL, mixR, stftCtx);
    seq.active = active;
    seq.numActive = active[0] + active[1] + active[2] + active[3];
    seqs.push(seq);
  }
  return seqs;
}

function buildBaritoneDiagnostics(numPerSuite = 24, seed = 551199) {
  const rng = mkRng(seed);
  const N = FFT_N + HOP * 56;
  const normMix = (stems, gains, gAll) => {
    const mixL = new Float32Array(N), mixR = new Float32Array(N);
    for (let st = 0; st < STEMS; st++) {
      if (!stems[st].L) continue;
      const sl = stems[st].L, sr = stems[st].R;
      let sq = 0;
      for (let n = 0; n < N; n++) sq += 0.5 * (sl[n] * sl[n] + sr[n] * sr[n]);
      const rms = Math.sqrt(sq / N);
      const g = gAll * gains[st] * (rms > 1e-4 ? 0.14 / rms : 1.0);
      for (let n = 0; n < N; n++) {
        sl[n] *= g; sr[n] *= g;
        mixL[n] += sl[n]; mixR[n] += sr[n];
      }
    }
    return { mixL, mixR };
  };
  const soloBari = [], soloBass = [], maskedDlg = [], bassDlg = [];
  for (let i = 0; i < numPerSuite; i++) {
    const ctx = (i & 1) === 1 ? STFT_1024 : STFT_512;
    const gAll = Math.pow(10, (-16 * rng()) / 20);
    // 1. Solo 85 Hz baritone (dry + slight room)
    {
      const s = [{ L: null, R: null }, { L: null, R: null }, { L: null, R: null }, { L: null, R: null }];
      s[0] = genBaritoneClip(N, rng, i % 3 === 0, 82 + rng() * 8);
      const { mixL, mixR } = normMix(s, [1, 0, 0, 0], gAll);
      const seq = extractSequence(s, mixL, mixR, ctx); seq.numActive = 1; soloBari.push(seq);
    }
    // 2. Solo 82 Hz double bass
    {
      const s = [{ L: null, R: null }, { L: null, R: null }, { L: null, R: null }, { L: null, R: null }];
      s[2] = genDoubleBassClip(N, rng, 82.4);
      const { mixL, mixR } = normMix(s, [0, 0, 1, 0], gAll);
      const seq = extractSequence(s, mixL, mixR, ctx); seq.numActive = 1; soloBass.push(seq);
    }
    // 3. -3 dB SNR masked dialogue (voice under explosion/SFX + rain)
    {
      const s = [{ L: null, R: null }, { L: null, R: null }, { L: null, R: null }, { L: null, R: null }];
      s[0] = i % 2 === 0 ? genBaritoneClip(N, rng, false) : genVoiceClip(N, rng, 0);
      s[1] = genSfxClip(N, rng, 5);
      s[3] = genAmbienceClip(N, rng, 0);
      // bg total rms = sqrt(0.8^2 + 0.6^2) = 1.0, voice = 0.7079 -> -3.0 dB SNR
      const { mixL, mixR } = normMix(s, [0.7079, 0.80, 0, 0.60], gAll);
      const seq = extractSequence(s, mixL, mixR, ctx); seq.numActive = 3; maskedDlg.push(seq);
    }
    // 4. 82 Hz double bass + dialogue
    {
      const s = [{ L: null, R: null }, { L: null, R: null }, { L: null, R: null }, { L: null, R: null }];
      s[0] = genBaritoneClip(N, rng, false, 95 + rng() * 18);
      s[2] = genDoubleBassClip(N, rng, 82.4);
      const { mixL, mixR } = normMix(s, [0.75, 0, 0.90, 0], gAll);
      const seq = extractSequence(s, mixL, mixR, ctx); seq.numActive = 2; bassDlg.push(seq);
    }
  }
  return { soloBari, soloBass, maskedDlg, bassDlg };
}

// --- Real-Audio WAV Streaming Indexer & Multi-Stem Cinema Mixer ---

function parseWavHeader(filePath) {
  const fd = fs.openSync(filePath, "r");
  try {
    const hdr = Buffer.alloc(4096);
    const nRead = fs.readSync(fd, hdr, 0, hdr.length, 0);
    if (nRead < 44) return null;
    if (hdr.toString("ascii", 0, 4) !== "RIFF" || hdr.toString("ascii", 8, 12) !== "WAVE") return null;
    let off = 12, ch = 1, sr = 48000, bps = 16, audioFmt = 1, dataOff = 0, dataLen = 0;
    while (off + 8 <= nRead) {
      const id = hdr.toString("ascii", off, off + 4);
      const sz = hdr.readUInt32LE(off + 4);
      if (id === "fmt ") {
        audioFmt = hdr.readUInt16LE(off + 8);
        ch = hdr.readUInt16LE(off + 10);
        sr = hdr.readUInt32LE(off + 12);
        bps = hdr.readUInt16LE(off + 22);
      } else if (id === "data") {
        dataOff = off + 8;
        dataLen = sz;
        break;
      }
      off += 8 + sz + (sz & 1);
    }
    if (!dataOff || audioFmt !== 1 || bps !== 16 || (ch !== 1 && ch !== 2) || sr !== FS) return null;
    const totalFrames = Math.floor(dataLen / (ch * 2));
    return { ch, sr, dataOff, totalFrames };
  } finally {
    fs.closeSync(fd);
  }
}

function indexRealWav(filePath, stemName, seqLenSamples) {
  const info = parseWavHeader(filePath);
  if (!info || info.totalFrames < seqLenSamples + 1024) return null;
  const winFrames = 2400; // 50 ms
  const stepFrames = 1200; // 25 ms
  const numWins = Math.floor((info.totalFrames - winFrames) / stepFrames) + 1;
  const winRms = new Float32Array(numWins);
  const frameBytes = info.ch * 2;
  const chunkBuf = Buffer.alloc(winFrames * frameBytes);
  const fd = fs.openSync(filePath, "r");
  let peakRms = 0;
  try {
    for (let w = 0; w < numWins; w++) {
      const fStart = w * stepFrames;
      const bytesRead = fs.readSync(fd, chunkBuf, 0, winFrames * frameBytes, info.dataOff + fStart * frameBytes);
      const nF = Math.floor(bytesRead / frameBytes);
      if (nF <= 0) continue;
      let sq = 0;
      if (info.ch === 1) {
        for (let i = 0; i < nF; i++) {
          const v = chunkBuf.readInt16LE(i * 2) / 32768;
          sq += v * v;
        }
      } else {
        for (let i = 0; i < nF; i++) {
          const l = chunkBuf.readInt16LE(i * 4) / 32768;
          const r = chunkBuf.readInt16LE(i * 4 + 2) / 32768;
          sq += 0.5 * (l * l + r * r);
        }
      }
      const rms = Math.sqrt(sq / nF);
      winRms[w] = rms;
      if (rms > peakRms) peakRms = rms;
    }
  } finally {
    fs.closeSync(fd);
  }
  if (peakRms < 0.008) return null;
  const maxStart = info.totalFrames - seqLenSamples;
  const activeStarts = [];
  const peakStarts = [];
  const winPerSeq = Math.max(1, Math.floor(seqLenSamples / stepFrames));
  let rmsSum = 0, rmsCnt = 0;
  const activeThr = Math.max(0.004, 0.08 * peakRms);
  for (let s = 0; s <= maxStart; s += Math.floor(seqLenSamples * 0.25)) {
    const w0 = Math.floor(s / stepFrames);
    const w1 = Math.min(numWins, w0 + winPerSeq);
    let sq = 0, cnt = 0, maxW = 0;
    for (let w = w0; w < w1; w++) {
      const rw = winRms[w];
      sq += rw * rw;
      if (rw > maxW) maxW = rw;
      cnt++;
    }
    const segRms = cnt > 0 ? Math.sqrt(sq / cnt) : 0;
    if (segRms >= activeThr && maxW >= activeThr * 1.4) {
      activeStarts.push(s);
      rmsSum += segRms;
      rmsCnt++;
      if (stemName === "sfx" && maxW >= 0.38 * peakRms) {
        // Center clip loosely around the strongest transient inside [w0, w1)
        let bestW = w0;
        for (let w = w0; w < w1; w++) if (winRms[w] > winRms[bestW]) bestW = w;
        const centered = clamp(bestW * stepFrames - Math.floor(seqLenSamples * 0.28), 0, maxStart);
        peakStarts.push(centered);
      }
    }
  }
  if (activeStarts.length === 0) return null;
  const base = path.basename(filePath);
  const category = base.includes("__") ? base.split("__")[0] : "default";
  const isMusdbBass = base.startsWith("musdb_bass__");
  const isBachSolo = base.startsWith("bach10_solo__");
  const isMusdbDrums = base.startsWith("musdb_drums__");
  const isLowSfx = /^(thunderstorm|fireworks|door_wood_knock|musdb_drums)__/.test(base);
  const isCrackSfx = /^(glass_breaking|door_wood_knock|footsteps|clapping|can_opening|musdb_drums)__/.test(base);
  return {
    filePath,
    stemName,
    category,
    ch: info.ch,
    dataOff: info.dataOff,
    totalFrames: info.totalFrames,
    activeStarts,
    peakStarts: peakStarts.length > 0 ? peakStarts : activeStarts,
    activeRms: rmsCnt > 0 ? rmsSum / rmsCnt : peakRms * 0.5,
    isMusdbBass,
    isBachSolo,
    isLowSfx,
    isCrackSfx,
  };
}

function loadRealSplit(realRoot, split, seqLenSamples) {
  const result = {};
  for (const stem of ["voice", "sfx", "music", "ambience"]) {
    const dir = path.join(realRoot, split, stem);
    const files = fs.existsSync(dir) ? fs.readdirSync(dir).filter((f) => f.endsWith(".wav")).sort() : [];
    const items = [];
    for (const f of files) {
      const idx = indexRealWav(path.join(dir, f), stem, seqLenSamples);
      if (idx) items.push(idx);
    }
    result[stem] = items;
    if (stem === "ambience") {
      const byCat = new Map();
      for (const it of items) {
        if (!byCat.has(it.category)) byCat.set(it.category, []);
        byCat.get(it.category).push(it);
      }
      result.ambByCat = Array.from(byCat.values()).filter((arr) => arr.length >= 1);
    }
    if (stem === "voice") {
      const bySpk = new Map();
      for (const it of items) {
        if (!bySpk.has(it.category)) bySpk.set(it.category, []);
        bySpk.get(it.category).push(it);
      }
      result.voiceBySpk = Array.from(bySpk.values()).filter((arr) => arr.length >= 1);
    }
  }
  result.musicBass = result.music.filter((m) => m.isMusdbBass);
  result.musicSolo = result.music.filter((m) => m.isBachSolo);
  result.musicFull = result.music.filter((m) => path.basename(m.filePath).startsWith("musdb_full_inst__"));
  result.musicHarm = result.music.filter((m) => {
    const bn = path.basename(m.filePath);
    return bn.startsWith("musdb_harm_bed__") || bn.startsWith("musdb_other__");
  });
  result.musicMain = result.music.filter((m) => !m.isMusdbBass && !m.isBachSolo);
  result.sfxDrums = result.sfx.filter((s) => path.basename(s.filePath).startsWith("musdb_drums__"));
  result.sfxEsc = result.sfx.filter((s) => !path.basename(s.filePath).startsWith("musdb_drums__"));
  result.sfxLow = result.sfx.filter((s) => s.isLowSfx);
  result.sfxCrack = result.sfx.filter((s) => s.isCrackSfx);
  console.log(
    `  Indexed ${split}: voice=${result.voice.length} (${result.voiceBySpk.length} spk), ` +
    `sfx=${result.sfx.length} (esc=${result.sfxEsc.length}, drums=${result.sfxDrums.length}), ` +
    `music=${result.music.length} (harm=${result.musicHarm.length}, full=${result.musicFull.length}, bass=${result.musicBass.length}, solo=${result.musicSolo.length}), ` +
    `ambience=${result.ambience.length} (${result.ambByCat.length} classes)`
  );
  return result;
}

function readRealSlice(item, startFrame, seqLenSamples) {
  const frameBytes = item.ch * 2;
  const buf = Buffer.alloc(seqLenSamples * frameBytes);
  const fd = fs.openSync(item.filePath, "r");
  try {
    fs.readSync(fd, buf, 0, seqLenSamples * frameBytes, item.dataOff + startFrame * frameBytes);
  } finally {
    fs.closeSync(fd);
  }
  const L = new Float32Array(seqLenSamples);
  const R = new Float32Array(seqLenSamples);
  let sq = 0;
  if (item.ch === 1) {
    for (let i = 0; i < seqLenSamples; i++) {
      const v = buf.readInt16LE(i * 2) / 32768;
      L[i] = v; R[i] = v;
      sq += v * v;
    }
  } else {
    for (let i = 0; i < seqLenSamples; i++) {
      const l = buf.readInt16LE(i * 4) / 32768;
      const r = buf.readInt16LE(i * 4 + 2) / 32768;
      L[i] = l; R[i] = r;
      sq += 0.5 * (l * l + r * r);
    }
  }
  const segRms = Math.sqrt(sq / seqLenSamples);
  const normG = segRms > 1e-4 ? Math.min(8.0, 0.14 / segRms) : 1.0;
  for (let i = 0; i < seqLenSamples; i++) {
    L[i] *= normG;
    R[i] *= normG;
  }
  return { L, R };
}

function applyRoomReverbInPlace(L, R, rt60, wet) {
  const N = L.length;
  const delaysL = [1103, 1327, 1557, 1617];
  const delaysR = [1151, 1361, 1580, 1640];
  const combsL = delaysL.map((d) => ({ buf: new Float32Array(d), idx: 0, g: Math.pow(10, -3 * d / (FS * rt60)) }));
  const combsR = delaysR.map((d) => ({ buf: new Float32Array(d), idx: 0, g: Math.pow(10, -3 * d / (FS * rt60)) }));
  for (let i = 0; i < N; i++) {
    const xL = L[i], xR = R[i];
    let wL = 0, wR = 0;
    for (let k = 0; k < 4; k++) {
      const cL = combsL[k], yL = cL.buf[cL.idx]; cL.buf[cL.idx] = xL + yL * cL.g; cL.idx = (cL.idx + 1) % cL.buf.length; wL += yL;
      const cR = combsR[k], yR = cR.buf[cR.idx]; cR.buf[cR.idx] = xR + yR * cR.g; cR.idx = (cR.idx + 1) % cR.buf.length; wR += yR;
    }
    L[i] = xL + wet * 0.25 * wL;
    R[i] = xR + wet * 0.25 * wR;
  }
}

function sampleRealVoice(pool, N, rng, cinemaAug = false) {
  // Speaker-balanced sampling so p006/p007 (120 files each) don't drown out p001..p005 (53 files each)
  let item;
  if (cinemaAug && pool.voiceBySpk && pool.voiceBySpk.length > 0) {
    const spkGrp = pool.voiceBySpk[Math.floor(rng() * pool.voiceBySpk.length)];
    item = spkGrp[Math.floor(rng() * spkGrp.length)];
  } else {
    item = pool.voice[Math.floor(rng() * pool.voice.length)];
  }
  const start = item.activeStarts[Math.floor(rng() * item.activeStarts.length)];
  const { L: raw } = readRealSlice(item, start, N);
  const L = new Float32Array(N), R = new Float32Array(N);
  const augR = rng();
  let wantReverb = false;
  if (cinemaAug) {
    if (augR < 0.34) {
      wantReverb = true;
    } else if (augR < 0.50) {
      const a = 0.16 + rng() * 0.26;
      let lp = 0;
      for (let i = 0; i < N; i++) { lp += a * (raw[i] - lp); raw[i] = lp; }
    } else if (augR < 0.58) {
      // High-pass / slight radio/comms tilt
      const a = 0.96 + rng() * 0.025;
      let prevX = 0, hp = 0;
      for (let i = 0; i < N; i++) { hp = a * (hp + raw[i] - prevX); prevX = raw[i]; raw[i] = hp; }
    }
  } else {
    if (augR < 0.15) {
      const tap = Math.floor((0.008 + rng() * 0.010) * FS);
      for (let i = N - 1; i >= tap; i--) raw[i] += raw[i - tap] * 0.158;
    } else if (augR < 0.25) {
      const a = 0.18 + rng() * 0.22;
      let lp = 0;
      for (let i = 0; i < N; i++) { lp += a * (raw[i] - lp); raw[i] = lp; }
    }
  }
  const panR = rng();
  const pan = panR < (cinemaAug ? 0.52 : 0.62)
    ? (rng() * 0.16 - 0.08)
    : panR < 0.80
      ? (rng() * 0.50 - 0.25)
      : ((rng() < 0.5 ? -1 : 1) * (0.28 + rng() * 0.36));
  const gL = Math.cos((pan + 1) * Math.PI * 0.25) * 1.4142;
  const gR = Math.sin((pan + 1) * Math.PI * 0.25) * 1.4142;
  for (let i = 0; i < N; i++) {
    L[i] = raw[i] * gL;
    R[i] = raw[i] * gR;
  }
  if (wantReverb) {
    applyRoomReverbInPlace(L, R, 0.20 + rng() * 0.28, 0.12 + rng() * 0.26);
  }
  return { L, R };
}

function sampleRealSfx(pool, N, rng, cinemaAug = false) {
  const layerBoom = rng() < (cinemaAug ? 0.20 : 0.25) && pool.sfxLow.length > 0 && pool.sfxCrack.length > 0;
  if (layerBoom) {
    const lowIt = pool.sfxLow[Math.floor(rng() * pool.sfxLow.length)];
    const crkIt = pool.sfxCrack[Math.floor(rng() * pool.sfxCrack.length)];
    const lStart = lowIt.peakStarts[Math.floor(rng() * lowIt.peakStarts.length)];
    const cStart = crkIt.peakStarts[Math.floor(rng() * crkIt.peakStarts.length)];
    const { L: lowM } = readRealSlice(lowIt, lStart, N);
    const { L: crkM } = readRealSlice(crkIt, cStart, N);
    const pan = cinemaAug
      ? (rng() < 0.35 ? (rng() * 0.28 - 0.14) : (rng() < 0.5 ? -1 : 1) * (0.30 + rng() * 0.62))
      : ((rng() < 0.5 ? -1 : 1) * (0.40 + rng() * 0.52));
    const gL = Math.cos((pan + 1) * Math.PI * 0.25) * 1.4142;
    const gR = Math.sin((pan + 1) * Math.PI * 0.25) * 1.4142;
    const L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) {
      L[i] = 0.65 * lowM[i] + 0.72 * crkM[i] * gL;
      R[i] = 0.65 * lowM[i] + 0.72 * crkM[i] * gR;
    }
    if (cinemaAug && rng() < 0.22) applyRoomReverbInPlace(L, R, 0.22 + rng() * 0.25, 0.12 + rng() * 0.20);
    return { L, R };
  }
  let item;
  if (cinemaAug && pool.sfxEsc && pool.sfxEsc.length > 0) {
    // Keep clean ESC-50 foley/impacts dominant (88%) and stereo drums modest (12%) to avoid Music contradiction
    if (rng() < 0.12 && pool.sfxDrums && pool.sfxDrums.length > 0) {
      item = pool.sfxDrums[Math.floor(rng() * pool.sfxDrums.length)];
    } else {
      item = pool.sfxEsc[Math.floor(rng() * pool.sfxEsc.length)];
    }
  } else {
    item = pool.sfx[Math.floor(rng() * pool.sfx.length)];
  }
  const starts = rng() < 0.80 ? item.peakStarts : item.activeStarts;
  const start = starts[Math.floor(rng() * starts.length)];
  // Preserve TRUE STEREO on 2-channel SFX (e.g. musdb_drums) during cinemaAug!
  if (cinemaAug && item.ch === 2) {
    const { L, R } = readRealSlice(item, start, N);
    const flip = rng() < 0.5;
    const wide = rng() < 0.22 ? (rng() * 0.25) : (0.60 + rng() * 0.65);
    for (let i = 0; i < N; i++) {
      const l = flip ? R[i] : L[i], r = flip ? L[i] : R[i];
      const mid = 0.5 * (l + r), sid = 0.5 * (l - r) * wide;
      L[i] = mid + sid; R[i] = mid - sid;
    }
    return { L, R };
  }
  const { L: raw } = readRealSlice(item, start, N);
  // Eliminate pan shortcut: cover center (40%), moderate (20%), and lateral (40%)!
  let pan;
  if (cinemaAug) {
    const pr = rng();
    if (pr < 0.40) pan = rng() * 0.24 - 0.12;
    else if (pr < 0.60) pan = (rng() < 0.5 ? -1 : 1) * (0.14 + rng() * 0.30);
    else pan = (rng() < 0.5 ? -1 : 1) * (0.44 + rng() * 0.48);
  } else {
    pan = rng() < 0.75
      ? ((rng() < 0.5 ? -1 : 1) * (0.35 + rng() * 0.57))
      : (rng() * 0.36 - 0.18);
  }
  const gL = Math.cos((pan + 1) * Math.PI * 0.25) * 1.4142;
  const gR = Math.sin((pan + 1) * Math.PI * 0.25) * 1.4142;
  const L = new Float32Array(N), R = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    L[i] = raw[i] * gL;
    R[i] = raw[i] * gR;
  }
  if (cinemaAug && rng() < 0.20) applyRoomReverbInPlace(L, R, 0.20 + rng() * 0.26, 0.10 + rng() * 0.22);
  return { L, R };
}

function sampleRealMusic(pool, N, rng, forceBass = false, cinemaAug = false) {
  let item;
  if (forceBass && pool.musicBass.length > 0) {
    item = pool.musicBass[Math.floor(rng() * pool.musicBass.length)];
  } else if (cinemaAug && pool.musicHarm && pool.musicHarm.length > 0) {
    // Prefer clean drum-free harmonic music (46%), bass (18%), solo (14%), full_inst with drums (22%)
    const r = rng();
    if (r < 0.18 && pool.musicBass.length > 0) item = pool.musicBass[Math.floor(rng() * pool.musicBass.length)];
    else if (r < 0.32 && pool.musicSolo.length > 0) item = pool.musicSolo[Math.floor(rng() * pool.musicSolo.length)];
    else if (r < 0.54 && pool.musicFull && pool.musicFull.length > 0) item = pool.musicFull[Math.floor(rng() * pool.musicFull.length)];
    else item = pool.musicHarm[Math.floor(rng() * pool.musicHarm.length)];
  } else {
    const r = rng();
    if (r < 0.16 && pool.musicBass.length > 0) {
      item = pool.musicBass[Math.floor(rng() * pool.musicBass.length)];
    } else if (r < 0.30 && pool.musicSolo.length > 0) {
      item = pool.musicSolo[Math.floor(rng() * pool.musicSolo.length)];
    } else if (pool.musicMain.length > 0) {
      item = pool.musicMain[Math.floor(rng() * pool.musicMain.length)];
    } else {
      item = pool.music[Math.floor(rng() * pool.music.length)];
    }
  }
  const start = item.activeStarts[Math.floor(rng() * item.activeStarts.length)];
  const { L, R } = readRealSlice(item, start, N);
  const flip = rng() < 0.5;
  const wide = (item.isBachSolo && rng() < 0.48) || (forceBass && rng() < 0.40)
    ? 0.0
    : (cinemaAug && rng() < 0.20 ? (rng() * 0.30) : (0.65 + rng() * 0.60));
  const subOnly = forceBass && rng() < 0.25;
  let lpL1 = 0, lpL2 = 0, lpR1 = 0, lpR2 = 0;
  const aSub = 1 - Math.exp((-2 * Math.PI * 135) / FS);
  for (let i = 0; i < N; i++) {
    let l = flip ? R[i] : L[i];
    let r = flip ? L[i] : R[i];
    if (subOnly) {
      lpL1 += aSub * (l - lpL1); lpL2 += aSub * (lpL1 - lpL2);
      lpR1 += aSub * (r - lpR1); lpR2 += aSub * (lpR1 - lpR2);
      l = lpL2 * 1.45; r = lpR2 * 1.45;
    }
    const mid = 0.5 * (l + r);
    const sid = 0.5 * (l - r) * wide;
    L[i] = mid + sid;
    R[i] = mid - sid;
  }
  return { L, R };
}

function sampleRealAmbience(pool, N, rng) {
  // True diffuse stereo ambience: pair two DISTINCT real clips of the SAME ambience class for L and R!
  const catGroup = pool.ambByCat[Math.floor(rng() * pool.ambByCat.length)];
  const idxL = Math.floor(rng() * catGroup.length);
  const itL = catGroup[idxL];
  let itR = itL;
  let startL = itL.activeStarts[Math.floor(rng() * itL.activeStarts.length)];
  let startR;
  if (catGroup.length >= 2) {
    let idxR = Math.floor(rng() * (catGroup.length - 1));
    if (idxR >= idxL) idxR++;
    itR = catGroup[idxR];
    startR = itR.activeStarts[Math.floor(rng() * itR.activeStarts.length)];
  } else {
    const minSep = Math.floor(1.5 * FS);
    const farStarts = itL.activeStarts.filter((s) => Math.abs(s - startL) >= minSep);
    startR = farStarts.length > 0
      ? farStarts[Math.floor(rng() * farStarts.length)]
      : (startL + minSep) % Math.max(1, itL.totalFrames - N);
  }
  const { L } = readRealSlice(itL, startL, N);
  const { R } = readRealSlice(itR, startR, N);
  return { L, R };
}

function buildRealDataset(pool, numSeq, seed, cinemaAug = false, seqHops = 56) {
  const rng = mkRng(seed);
  const seqs = [];
  const seqLenSamples = FFT_N + HOP * seqHops;
  for (let i = 0; i < numSeq; i++) {
    const r = rng();
    const active = [false, false, false, false];
    let isDenseBattle = false;
    let forceBass = false;
    if (r < (cinemaAug ? 0.24 : 0.22)) {
      active[i % 4] = true;
    } else if (r < 0.50) {
      const pairs = cinemaAug
        ? [[0, 2], [0, 1], [1, 2], [0, 3], [2, 3], [1, 3], [0, 1], [0, 3]]
        : [[0, 2], [0, 1], [1, 2], [0, 3], [2, 3], [1, 3]];
      const pr = pairs[i % pairs.length];
      active[pr[0]] = true; active[pr[1]] = true;
      if (pr[0] === 0 && pr[1] === 2 && rng() < 0.38) forceBass = true;
    } else if (r < 0.76) {
      const drops = [3, 3, 1, 2, 0];
      const drop = drops[Math.floor(rng() * (rng() < 0.68 ? 3 : 5))];
      for (let k = 0; k < 4; k++) active[k] = k !== drop;
      if (active[0] && active[2] && rng() < 0.28) forceBass = true;
    } else {
      active.fill(true);
      isDenseBattle = true;
      if (CAL_LOSS && rng() < 0.45) forceBass = true;
    }

    const globalGain = Math.pow(10, (-22 * rng()) / 20);
    const stems = [
      active[0] ? sampleRealVoice(pool, seqLenSamples, rng, cinemaAug) : { L: null, R: null },
      active[1] ? sampleRealSfx(pool, seqLenSamples, rng, cinemaAug) : { L: null, R: null },
      active[2] ? sampleRealMusic(pool, seqLenSamples, rng, forceBass, cinemaAug) : { L: null, R: null },
      active[3] ? sampleRealAmbience(pool, seqLenSamples, rng) : { L: null, R: null },
    ];
    if (CAL_LOSS && isDenseBattle && forceBass && stems[2].L && pool.musicBass.length > 0) {
      const bass = sampleRealMusic(pool, seqLenSamples, rng, true, cinemaAug);
      const bG = 0.55 + rng() * 0.85;
      for (let n = 0; n < seqLenSamples; n++) {
        stems[2].L[n] += bass.L[n] * bG;
        stems[2].R[n] += bass.R[n] * bG;
      }
    }
    const mixL = new Float32Array(seqLenSamples);
    const mixR = new Float32Array(seqLenSamples);
    const softVoiceMix = active[0] && active[2] && !active[3] && rng() < 0.35;
    for (let st = 0; st < STEMS; st++) {
      if (!stems[st].L) continue;
      const gScale = isDenseBattle
        ? (st === 3 ? (0.14 + rng() * 0.48) : st === 0 ? (0.55 + rng() * 0.95) : st === 1 ? (0.50 + rng() * 0.95) : (0.40 + rng() * 0.88))
        : softVoiceMix
          ? (st === 0 ? (0.28 + rng() * 0.28) : st === 1 ? (0.45 + rng() * 0.55) : (0.78 + rng() * 0.48))
          : (st === 1 ? (0.48 + rng() * 1.00) : (0.42 + rng() * 0.98));
      const g = globalGain * gScale;
      const sl = stems[st].L, sr = stems[st].R;
      for (let n = 0; n < seqLenSamples; n++) {
        sl[n] *= g; sr[n] *= g;
        mixL[n] += sl[n];
        mixR[n] += sr[n];
      }
    }
    // Proportional soft-knee bus compression on ~16% of mastered real cinema mixes (preserves exact IRM targets)
    if (cinemaAug && rng() < 0.16) {
      let env = 0;
      const thr = 0.14 * globalGain * 1.3;
      const aAtt = 1 - Math.exp(-1 / (0.008 * FS));
      const aRel = 1 - Math.exp(-1 / (0.080 * FS));
      for (let n = 0; n < seqLenSamples; n++) {
        const pk = Math.max(Math.abs(mixL[n]), Math.abs(mixR[n]));
        env += (pk > env ? aAtt : aRel) * (pk - env);
        const cg = env > thr ? Math.pow(env / thr, 1 / 4 - 1) : 1.0;
        mixL[n] *= cg; mixR[n] *= cg;
        for (let st = 0; st < STEMS; st++) if (stems[st].L) { stems[st].L[n] *= cg; stems[st].R[n] *= cg; }
      }
    }
    const stftCtx = (i & 1) === 1 ? STFT_1024 : STFT_512;
    const seq = extractSequence(stems, mixL, mixR, stftCtx);
    seq.active = active;
    seq.numActive = active[0] + active[1] + active[2] + active[3];
    seqs.push(seq);
  }
  return seqs;
}

function loadModelFromJson(jsonPath) {
  const j = JSON.parse(fs.readFileSync(jsonPath, "utf8"));
  const jIn = j.inDim || IN_DIM;
  const jHid = j.hidDim || HID_DIM;
  const jBands = j.bands || ((j.bandEdgesHz?.length || 0) - 1) || BANDS;
  const jOut = jBands * STEMS;
  if (jIn !== IN_DIM || jHid !== HID_DIM || jOut !== OUT_DIM) {
    throw new Error(`Checkpoint shape mismatch for ${jsonPath}: json=(in=${jIn},hid=${jHid},bands=${jBands},out=${jOut}) vs configured=(in=${IN_DIM},hid=${HID_DIM},bands=${BANDS},out=${OUT_DIM})`);
  }
  const shapes = {
    W_in: [IN_DIM, HID_DIM], W_z: [HID_DIM, HID_DIM], U_z: [HID_DIM, HID_DIM],
    W_r: [HID_DIM, HID_DIM], U_r: [HID_DIM, HID_DIM], W_n: [HID_DIM, HID_DIM],
    U_n: [HID_DIM, HID_DIM], W_out: [HID_DIM, OUT_DIM],
  };
  const bLens = { b_in: HID_DIM, b_z: HID_DIM, b_r: HID_DIM, b_n: HID_DIM, b_out: OUT_DIM };
  const model = {};
  if (j.weightsInt8Base64 && j.biasesInt16Base64) {
    const wBuf = Buffer.from(j.weightsInt8Base64, "base64");
    const wAll = new Int8Array(wBuf.buffer, wBuf.byteOffset, wBuf.byteLength);
    const bBuf = Buffer.from(j.biasesInt16Base64, "base64");
    const bAll = new Int16Array(bBuf.buffer, bBuf.byteOffset, bBuf.byteLength / 2);
    let wOff = 0;
    j.weightOrder.forEach((k, idx) => {
      const [rows, cols] = shapes[k];
      const len = rows * cols;
      const scale = j.scales[idx];
      const data = new Float32Array(len);
      for (let i = 0; i < len; i++) data[i] = wAll[wOff + i] * scale;
      model[k] = { rows, cols, data };
      wOff += len;
    });
    let bOff = 0;
    j.biasOrder.forEach((k) => {
      const len = bLens[k];
      const data = new Float32Array(len);
      for (let i = 0; i < len; i++) data[i] = bAll[bOff + i] * j.biasScale;
      model[k] = { rows: 1, cols: len, data };
      bOff += len;
    });
  } else if (j.weightsFloat32) {
    for (const [k, [rows, cols]] of Object.entries(shapes)) {
      model[k] = { rows, cols, data: Float32Array.from(j.weightsFloat32[k]) };
    }
    for (const [k, len] of Object.entries(bLens)) {
      model[k] = { rows: 1, cols: len, data: Float32Array.from(j.weightsFloat32[k]) };
    }
  } else {
    throw new Error(`Unsupported JSON checkpoint format in ${jsonPath}`);
  }
  return { model, meta: j };
}


// --- Parameter Initialization & BPTT Training (Adam) ---

function makeParam(rows, cols, rng, scale) {
  const w = new Float32Array(rows * cols);
  for (let i = 0; i < w.length; i++) {
    // Box-Muller approx
    const u = (rng() + rng() + rng() - 1.5) * 1.15;
    w[i] = u * scale;
  }
  return {
    rows, cols, data: w,
    grad: new Float32Array(w.length),
    m: new Float32Array(w.length),
    v: new Float32Array(w.length),
  };
}
function makeBias(len) {
  return {
    rows: 1, cols: len, data: new Float32Array(len),
    grad: new Float32Array(len),
    m: new Float32Array(len),
    v: new Float32Array(len),
  };
}

function initModel(seed = 777) {
  const rng = mkRng(seed);
  return {
    W_in: makeParam(IN_DIM, HID_DIM, rng, Math.sqrt(2 / (IN_DIM + HID_DIM))),
    b_in: makeBias(HID_DIM),
    W_z: makeParam(HID_DIM, HID_DIM, rng, Math.sqrt(1 / HID_DIM)),
    U_z: makeParam(HID_DIM, HID_DIM, rng, Math.sqrt(1 / HID_DIM)),
    b_z: makeBias(HID_DIM),
    W_r: makeParam(HID_DIM, HID_DIM, rng, Math.sqrt(1 / HID_DIM)),
    U_r: makeParam(HID_DIM, HID_DIM, rng, Math.sqrt(1 / HID_DIM)),
    b_r: makeBias(HID_DIM),
    W_n: makeParam(HID_DIM, HID_DIM, rng, Math.sqrt(1 / HID_DIM)),
    U_n: makeParam(HID_DIM, HID_DIM, rng, Math.sqrt(1 / HID_DIM)),
    b_n: makeBias(HID_DIM),
    W_out: makeParam(HID_DIM, OUT_DIM, rng, Math.sqrt(2 / (HID_DIM + OUT_DIM))),
    b_out: makeBias(OUT_DIM),
  };
}

function sigmoid(x) {
  return x >= 0 ? 1 / (1 + Math.exp(-x)) : Math.exp(x) / (1 + Math.exp(x));
}

function matVecAdd(x, W, b, out) {
  const R = W.rows, C = W.cols, wd = W.data, bd = b ? b.data : null;
  for (let c = 0; c < C; c++) {
    let s = bd ? bd[c] : 0;
    for (let r = 0; r < R; r++) s += x[r] * wd[r * C + c];
    out[c] = s;
  }
}

function matVecAccum(x, W, out) {
  const R = W.rows, C = W.cols, wd = W.data;
  for (let c = 0; c < C; c++) {
    let s = out[c];
    for (let r = 0; r < R; r++) s += x[r] * wd[r * C + c];
    out[c] = s;
  }
}

function forwardStep(model, x, hPrev) {
  const x1Pre = new Float32Array(HID_DIM);
  const x1 = new Float32Array(HID_DIM);
  matVecAdd(x, model.W_in, model.b_in, x1Pre);
  for (let j = 0; j < HID_DIM; j++) x1[j] = Math.tanh(x1Pre[j]);

  const zPre = new Float32Array(HID_DIM);
  const rPre = new Float32Array(HID_DIM);
  const nPre = new Float32Array(HID_DIM);
  matVecAdd(x1, model.W_z, model.b_z, zPre);
  matVecAccum(hPrev, model.U_z, zPre);
  matVecAdd(x1, model.W_r, model.b_r, rPre);
  matVecAccum(hPrev, model.U_r, rPre);

  const z = new Float32Array(HID_DIM);
  const r = new Float32Array(HID_DIM);
  const rh = new Float32Array(HID_DIM);
  for (let j = 0; j < HID_DIM; j++) {
    z[j] = sigmoid(zPre[j]);
    r[j] = sigmoid(rPre[j]);
    rh[j] = r[j] * hPrev[j];
  }
  matVecAdd(x1, model.W_n, model.b_n, nPre);
  matVecAccum(rh, model.U_n, nPre);

  const n = new Float32Array(HID_DIM);
  const hOut = new Float32Array(HID_DIM);
  for (let j = 0; j < HID_DIM; j++) {
    n[j] = Math.tanh(nPre[j]);
    hOut[j] = (1 - z[j]) * hPrev[j] + z[j] * n[j];
  }

  const logits = new Float32Array(OUT_DIM);
  matVecAdd(hOut, model.W_out, model.b_out, logits);
  const probs = new Float32Array(OUT_DIM);
  for (let b = 0; b < BANDS; b++) {
    const o = b * STEMS;
    let mx = logits[o];
    for (let s = 1; s < STEMS; s++) if (logits[o + s] > mx) mx = logits[o + s];
    let sum = 0;
    for (let s = 0; s < STEMS; s++) { probs[o + s] = Math.exp(logits[o + s] - mx); sum += probs[o + s]; }
    const inv = 1 / sum;
    for (let s = 0; s < STEMS; s++) probs[o + s] *= inv;
  }
  return { x, hPrev, x1, z, r, rh, n, hOut, probs };
}

function accumOuter(a, b, W) {
  const R = W.rows, C = W.cols, g = W.grad;
  for (let r = 0; r < R; r++) {
    const ar = a[r];
    const rowOff = r * C;
    for (let c = 0; c < C; c++) g[rowOff + c] += ar * b[c];
  }
}

function matTransVecAdd(W, dy, dx) {
  const R = W.rows, C = W.cols, wd = W.data;
  for (let r = 0; r < R; r++) {
    let s = dx[r];
    const rowOff = r * C;
    for (let c = 0; c < C; c++) s += wd[rowOff + c] * dy[c];
    dx[r] = s;
  }
}

function trainSequence(model, seq) {
  const T = seq.feats.length;
  const cache = new Array(T);
  let h = new Float32Array(HID_DIM);
  let loss = 0;
  let maeSum = 0;
  let maeCnt = 0;

  for (let t = 0; t < T; t++) {
    const st = forwardStep(model, seq.feats[t], h);
    cache[t] = st;
    h = st.hOut;
    const tgt = seq.targets[t];
    const wb = seq.weights[t];
    for (let b = 0; b < BANDS; b++) {
      const w = wb[b];
      const o = b * STEMS;
      for (let s = 0; s < STEMS; s++) {
        const p = Math.max(1e-7, st.probs[o + s]);
        loss -= w * tgt[o + s] * Math.log(p);
        maeSum += Math.abs(st.probs[o + s] - tgt[o + s]);
        maeCnt++;
      }
    }
  }

  // BPTT with composite loss:
  //   1) Per-band energy-weighted IRM Cross-Entropy
  //   2) Energy-weighted global 4-stem posterior MSE (kills 3x Ambience/SFX bias in dense mixes!)
  //   3) Zero-stem anti-hallucination penalty (when gtStem[s] < 0.005)
  let dhNext = new Float32Array(HID_DIM);
  let dhPrev = new Float32Array(HID_DIM);
  const dh = new Float32Array(HID_DIM);
  const dLogits = new Float32Array(OUT_DIM);
  const dzPre = new Float32Array(HID_DIM);
  const dnPre = new Float32Array(HID_DIM);
  const drPre = new Float32Array(HID_DIM);
  const drh = new Float32Array(HID_DIM);
  const dx1 = new Float32Array(HID_DIM);
  const dx1Pre = new Float32Array(HID_DIM);
  const scaleT = 1 / (T * BANDS);
  const postW = CAL_LOSS ? 1.05 : 1.00; // global stem posterior gradient weight
  const absHallW = CAL_LOSS ? 1.25 : 1.35; // extra penalty for hallucinating absent stems in global posterior
  const stemRecallW = CAL_LOSS
    ? [1.00, 1.00, 1.00, 1.00]
    : BALANCED_LOSS
      ? [1.58, 1.44, 0.99, 0.76]
      : (REAL_DATA_DIR ? [1.96, 1.26, 0.94, 0.68] : [1.05, 1.32, 1.06, 0.84]);
  const bandRecallW = CAL_LOSS
    ? [1.00, 1.00, 1.00, 1.00]
    : BALANCED_LOSS
      ? [1.44, 1.34, 1.00, 0.82]
      : (REAL_DATA_DIR ? [1.74, 1.18, 0.96, 0.76] : [1.05, 1.10, 1.04, 0.94]);
  const bandHallW = CAL_LOSS
    ? [1.40, 1.20, 1.15, 1.65]
    : BALANCED_LOSS
      ? [2.12, 1.45, 1.38, 2.50]
      : (REAL_DATA_DIR ? [2.15, 1.50, 1.10, 3.00] : [0.80, 0.90, 0.80, 1.40]);
  const bandMseW = CAL_LOSS ? 0.25 : 0.0;
  const isDenseSeq = (seq.numActive || 0) >= 3;
  const dMse = new Float32Array(STEMS);
  const predStem = new Float32Array(STEMS);
  const dPost = new Float32Array(STEMS);
  const aTgt = new Float32Array(STEMS);
  const dHall = new Float32Array(STEMS);
  for (let t = T - 1; t >= 0; t--) {
    const st = cache[t];
    const tgt = seq.targets[t];
    const wb = seq.weights[t];
    const bs = seq.bShares[t];
    const gs = seq.gtStems[t];
    predStem.fill(0);
    for (let b = 0; b < BANDS; b++) {
      const o = b * STEMS, bsb = bs[b];
      for (let s = 0; s < STEMS; s++) predStem[s] += bsb * st.probs[o + s];
    }
    for (let s = 0; s < STEMS; s++) {
      const err = predStem[s] - gs[s];
      const hallPen = (gs[s] < 0.005 && err > 0) ? absHallW : 0;
      const rW = (gs[s] > 0.04 && err < 0) ? stemRecallW[s] : 1.0;
      dPost[s] = (postW * rW * err + hallPen * err) / T;
    }
    for (let b = 0; b < BANDS; b++) {
      // Frequency-based boost: <380 Hz bass/chest, 540-3520 Hz vocal formants, >3520 Hz HF
      const fc = BAND_FC[b];
      const bandBoost = fc < 225 ? 1.55 : (fc < 380 ? 1.32 : (fc >= 540 && fc <= 3520 ? 1.24 : (BALANCED_LOSS && fc > 3520 ? 1.16 : 1.0)));
      const w = wb[b] * scaleT * bandBoost;
      const bsb = bs[b];
      const o = b * STEMS;
      const lowEmph = BAND_LOW_EMPH[b];
      // Jacobian of softmax for global posterior term: p_s * (dPost_s - sum_k p_k * dPost_k)
      // Plus unbiased asymmetric per-band CE weighting, absent-stem suppression, and Spectral-Remix L1 leakage loss
      let dotP = 0, sumAT = 0, dotHall = 0, dotMse = 0, dotRemix = 0;
      const tv = tgt[o], tx = tgt[o + 1], tm = tgt[o + 2], ta = tgt[o + 3];
      for (let s = 0; s < STEMS; s++) {
        const p = st.probs[o + s], ts = tgt[o + s];
        dotP += p * dPost[s];
        const bw = (ts > 0.05 && p < ts) ? bandRecallW[s] : 1.0;
        const at = bw * ts;
        aTgt[s] = at;
        sumAT += at;
        const dhVal = (gs[s] < 0.005 && ts < 0.005 && p > 0.005) ? bandHallW[s] * p : 0;
        dHall[s] = dhVal;
        dotHall += p * dhVal;
        let dm = (isDenseSeq && bandMseW > 0) ? bandMseW * 2.0 * (p - ts) : 0;
        if (REMIX_LOSS) {
          // Smooth L1 (Huber delta=0.02) weighted by energy share & low-freq (<225 Hz) emphasis
          const err = p - ts;
          const sl1 = err / Math.sqrt(err * err + 0.0004);
          let rw = 0.28 * (0.25 + 3.0 * bsb) * lowEmph;
          // Explicit cross-stem leakage penalties:
          //   Voice leaking into Amb (s=3) or Music/Bass (s=2) when Voice is present
          if (tv > 0.25 && err > 0 && (s === 3 || (s === 2 && fc < 240))) rw *= (s === 3 ? 2.1 : 1.85);
          //   Bass/Music/Amb/SFX leaking into Voice (s=0) when non-Voice dominates (<240 Hz especially strict!)
          if (s === 0 && (tm + ta + tx) > 0.35 && err > 0) rw *= (fc < 240 ? 2.35 : 1.55);
          dm += rw * sl1;
        }
        dMse[s] = dm;
        dotMse += p * dm;
      }
      void dotRemix;
      for (let s = 0; s < STEMS; s++) {
        const p = st.probs[o + s];
        const g = w * (sumAT * p - aTgt[s] + p * (dHall[s] - dotHall) + p * (dMse[s] - dotMse)) + bsb * p * (dPost[s] - dotP);
        dLogits[o + s] = g;
        model.b_out.grad[o + s] += g;
      }
    }
    accumOuter(st.hOut, dLogits, model.W_out);
    dh.set(dhNext);
    matTransVecAdd(model.W_out, dLogits, dh);

    dx1.fill(0);
    drh.fill(0);

    for (let j = 0; j < HID_DIM; j++) {
      const dhj = dh[j];
      const zj = st.z[j], nj = st.n[j], hpj = st.hPrev[j];
      dhPrev[j] = dhj * (1 - zj);
      dzPre[j] = dhj * (nj - hpj) * zj * (1 - zj);
      dnPre[j] = dhj * zj * (1 - nj * nj);
      model.b_z.grad[j] += dzPre[j];
      model.b_n.grad[j] += dnPre[j];
    }

    accumOuter(st.x1, dnPre, model.W_n);
    accumOuter(st.rh, dnPre, model.U_n);
    matTransVecAdd(model.W_n, dnPre, dx1);
    matTransVecAdd(model.U_n, dnPre, drh);

    for (let j = 0; j < HID_DIM; j++) {
      const rj = st.r[j];
      dhPrev[j] += drh[j] * rj;
      drPre[j] = drh[j] * st.hPrev[j] * rj * (1 - rj);
      model.b_r.grad[j] += drPre[j];
    }

    accumOuter(st.x1, dzPre, model.W_z);
    accumOuter(st.hPrev, dzPre, model.U_z);
    matTransVecAdd(model.W_z, dzPre, dx1);
    matTransVecAdd(model.U_z, dzPre, dhPrev);

    accumOuter(st.x1, drPre, model.W_r);
    accumOuter(st.hPrev, drPre, model.U_r);
    matTransVecAdd(model.W_r, drPre, dx1);
    matTransVecAdd(model.U_r, drPre, dhPrev);

    for (let j = 0; j < HID_DIM; j++) {
      const v = dx1[j] * (1 - st.x1[j] * st.x1[j]);
      dx1Pre[j] = v;
      model.b_in.grad[j] += v;
    }
    accumOuter(st.x, dx1Pre, model.W_in);

    const tmpDh = dhNext;
    dhNext = dhPrev;
    dhPrev = tmpDh;
  }

  return { loss: loss / (T * BANDS), mae: maeSum / maeCnt };
}

function stepAdam(model, lr, stepNum, batchSize, weightDecay = 3.5e-4) {
  const b1 = 0.9, b2 = 0.999, eps = 1e-8;
  const bc1 = 1 - Math.pow(b1, stepNum);
  const bc2 = 1 - Math.pow(b2, stepNum);
  const params = Object.values(model);

  // Global grad norm clip
  let normSq = 0;
  for (const p of params) {
    const g = p.grad;
    for (let i = 0; i < g.length; i++) {
      const gi = g[i] / batchSize;
      normSq += gi * gi;
    }
  }
  const clip = Math.sqrt(normSq) > 2.5 ? 2.5 / Math.sqrt(normSq) : 1.0;

  for (const p of params) {
    const isWeight = p.rows > 1;
    const d = p.data, g = p.grad, m = p.m, v = p.v;
    for (let i = 0; i < d.length; i++) {
      let gi = (g[i] / batchSize) * clip;
      if (isWeight) gi += weightDecay * d[i];
      m[i] = b1 * m[i] + (1 - b1) * gi;
      v[i] = b2 * v[i] + (1 - b2) * gi * gi;
      d[i] -= lr * (m[i] / bc1) / (Math.sqrt(v[i] / bc2) + eps);
      g[i] = 0;
    }
  }
}

function quantizeModelInt8(model) {
  const qWeights = {};
  const weightNames = ["W_in", "W_z", "U_z", "W_r", "U_r", "W_n", "U_n", "W_out"];
  const biasNames = ["b_in", "b_z", "b_r", "b_n", "b_out"];
  const deqModel = {};
  for (const name of weightNames) {
    const p = model[name];
    let maxAbs = 1e-6;
    for (let i = 0; i < p.data.length; i++) {
      const a = Math.abs(p.data[i]);
      if (a > maxAbs) maxAbs = a;
    }
    const scale = maxAbs / 127.0;
    const inv = 1.0 / scale;
    const q = new Int8Array(p.data.length);
    const deq = new Float32Array(p.data.length);
    for (let i = 0; i < p.data.length; i++) {
      const qi = Math.max(-127, Math.min(127, Math.round(p.data[i] * inv)));
      q[i] = qi;
      deq[i] = qi * scale;
    }
    qWeights[name] = { rows: p.rows, cols: p.cols, scale, int8: q };
    deqModel[name] = { rows: p.rows, cols: p.cols, data: deq };
  }
  const biases = {};
  for (const name of biasNames) {
    const p = model[name];
    biases[name] = new Float32Array(p.data);
    deqModel[name] = { rows: 1, cols: p.cols, data: new Float32Array(p.data) };
  }
  return { qWeights, biases, deqModel };
}

function evaluateModel(model, valSeqs) {
  let maeSum = 0, maeCnt = 0;
  let postMaeSum = 0, postMaeCnt = 0;
  let densePostMaeSum = 0, densePostMaeCnt = 0;
  let remixL1Sum = 0, remixL1Cnt = 0;
  const denseBias = [0, 0, 0, 0];
  let denseFrames = 0;
  let domCorrect = 0, domTotal = 0;
  const stemCorrect = [0, 0, 0, 0];
  const stemTotal = [0, 0, 0, 0];
  const predStem = new Float32Array(STEMS);
  for (const seq of valSeqs) {
    let h = new Float32Array(HID_DIM);
    const isDense = (seq.numActive || 0) >= 3;
    for (let t = 0; t < seq.feats.length; t++) {
      const st = forwardStep(model, seq.feats[t], h);
      h = st.hOut;
      const tgt = seq.targets[t];
      const wb = seq.weights[t];
      const bs = seq.bShares[t];
      const gs = seq.gtStems[t];
      predStem.fill(0);
      for (let b = 0; b < BANDS; b++) {
        const o = b * STEMS;
        const bsb = bs[b];
        const lowEmph = BAND_LOW_EMPH[b];
        let bestT = 0, bestP = 0;
        for (let s = 0; s < STEMS; s++) {
          const d = Math.abs(st.probs[o + s] - tgt[o + s]);
          maeSum += d;
          maeCnt++;
          remixL1Sum += bsb * lowEmph * d;
          predStem[s] += bsb * st.probs[o + s];
          if (tgt[o + s] > tgt[o + bestT]) bestT = s;
          if (st.probs[o + s] > st.probs[o + bestP]) bestP = s;
        }
        remixL1Cnt += bsb * lowEmph * STEMS;
        if (wb[b] > 0.35 && tgt[o + bestT] > 0.60) {
          domTotal++;
          stemTotal[bestT]++;
          if (bestP === bestT) {
            domCorrect++;
            stemCorrect[bestT]++;
          }
        }
      }
      if (t >= 6) {
        for (let s = 0; s < STEMS; s++) {
          const err = predStem[s] - gs[s];
          postMaeSum += Math.abs(err);
          postMaeCnt++;
          if (isDense) {
            densePostMaeSum += Math.abs(err);
            densePostMaeCnt++;
            denseBias[s] += err;
          }
        }
        if (isDense) denseFrames++;
      }
    }
  }
  return {
    mae: maeSum / Math.max(1, maeCnt),
    postMae: postMaeSum / Math.max(1, postMaeCnt),
    densePostMae: densePostMaeSum / Math.max(1, densePostMaeCnt),
    remixL1: remixL1Sum / Math.max(1e-6, remixL1Cnt),
    denseBias: denseBias.map((v) => v / Math.max(1, denseFrames)),
    acc: domCorrect / Math.max(1, domTotal),
    perStemAcc: stemCorrect.map((c, i) => c / Math.max(1, stemTotal[i])),
  };
}

function evalBaritoneSuite(model, seqs, focusStem, lowBandOnly = false) {
  const meanPost = [0, 0, 0, 0];
  let frames = 0;
  let lowOk = 0, lowTot = 0;
  let vocLeakAmb = 0, vocLeakBass = 0, bassLeakVoc = 0, leakCnt = 0;
  let formVocSum = 0, formVocCnt = 0;
  let vocBandMae = 0, vocBandCnt = 0;
  const predStem = new Float32Array(STEMS);
  for (const seq of seqs) {
    let h = new Float32Array(HID_DIM);
    for (let t = 0; t < seq.feats.length; t++) {
      const st = forwardStep(model, seq.feats[t], h);
      h = st.hOut;
      if (t < 6) continue;
      const tgt = seq.targets[t];
      const wb = seq.weights[t];
      const bs = seq.bShares[t];
      predStem.fill(0);
      for (let b = 0; b < BANDS; b++) {
        const o = b * STEMS;
        const fc = BAND_FC[b];
        const bsb = bs[b];
        const pv = st.probs[o], px = st.probs[o + 1], pm = st.probs[o + 2], pa = st.probs[o + 3];
        const tv = tgt[o], tx = tgt[o + 1], tm = tgt[o + 2], ta = tgt[o + 3];
        predStem[0] += bsb * pv;
        predStem[1] += bsb * px;
        predStem[2] += bsb * pm;
        predStem[3] += bsb * pa;
        if (wb[b] > 0.25 && (!lowBandOnly || fc < 240)) {
          if (focusStem >= 0 && tgt[o + focusStem] > 0.55) {
            lowTot++;
            let bestP = 0;
            for (let s = 1; s < STEMS; s++) if (st.probs[o + s] > st.probs[o + bestP]) bestP = s;
            if (bestP === focusStem) lowOk++;
          }
        }
        if (wb[b] > 0.25) {
          if (tv > 0.45) {
            vocLeakAmb += Math.max(0, pa - ta);
            if (fc < 240) vocLeakBass += Math.max(0, pm - tm);
            leakCnt++;
          }
          if (fc < 240 && tm > 0.45) {
            bassLeakVoc += Math.max(0, pv - tv);
          }
          if (fc >= 500 && fc <= 3500 && tv > 0.30) {
            formVocSum += pv;
            formVocCnt++;
          }
          if (tv > 0.20) {
            vocBandMae += Math.abs(pv - tv);
            vocBandCnt++;
          }
        }
      }
      for (let s = 0; s < STEMS; s++) meanPost[s] += predStem[s];
      frames++;
    }
  }
  const invF = 1 / Math.max(1, frames);
  return {
    post: meanPost.map((v) => v * invF),
    domAcc: lowOk / Math.max(1, lowTot),
    vocLeakAmb: vocLeakAmb / Math.max(1, leakCnt),
    vocLeakBass: vocLeakBass / Math.max(1, leakCnt),
    bassLeakVoc: bassLeakVoc / Math.max(1, frames),
    formVocRecall: formVocSum / Math.max(1, formVocCnt),
    vocBandMae: vocBandMae / Math.max(1, vocBandCnt),
  };
}

function printBaritoneDiagnostics(model, suites) {
  console.log(`\n  --- Baritone / 82Hz Double Bass / -3dB Masked Dialogue Diagnostic (bands=${BANDS}) ---`);
  const dBari = evalBaritoneSuite(model, suites.soloBari, 0, true);
  const dBass = evalBaritoneSuite(model, suites.soloBass, 2, true);
  const dMask = evalBaritoneSuite(model, suites.maskedDlg, 0, false);
  const dPair = evalBaritoneSuite(model, suites.bassDlg, 2, true);
  const fmtP = (a) => `[${a.map((v) => v.toFixed(2)).join(",")}]`;
  console.log(`  Solo 85Hz Baritone    : post[V,X,M,A]=${fmtP(dBari.post)} | <240Hz V-acc=${(dBari.domAcc * 100).toFixed(1)}% | V->A leak=${dBari.vocLeakAmb.toFixed(3)} V->Bass=${dBari.vocLeakBass.toFixed(3)}`);
  console.log(`  Solo 82Hz Double Bass : post[V,X,M,A]=${fmtP(dBass.post)} | <240Hz M-acc=${(dBass.domAcc * 100).toFixed(1)}% | Bass->V leak=${dBass.bassLeakVoc.toFixed(3)}`);
  console.log(`  -3dB Masked Dialogue  : post[V,X,M,A]=${fmtP(dMask.post)} | V-MAE=${dMask.vocBandMae.toFixed(4)} | Formant V=${(dMask.formVocRecall * 100).toFixed(1)}% | V->A leak=${dMask.vocLeakAmb.toFixed(3)}`);
  console.log(`  82Hz Bass + Dialogue  : post[V,X,M,A]=${fmtP(dPair.post)} | <240Hz M-acc=${(dPair.domAcc * 100).toFixed(1)}% | Bass->V leak=${dPair.bassLeakVoc.toFixed(3)}`);
}

// --- Minimal Standards-Compliant ONNX IR v9 / Opset 15 Protobuf Serializer ---

function pbVarint(val) {
  const out = [];
  let v = BigInt(val);
  if (v < 0n) v = BigInt.asUintN(64, v);
  while (v >= 0x80n) {
    out.push(Number((v & 0x7Fn) | 0x80n));
    v >>= 7n;
  }
  out.push(Number(v));
  return Buffer.from(out);
}
function pbKey(field, wire) { return pbVarint((field << 3) | wire); }
function pbInt64(field, val) { return Buffer.concat([pbKey(field, 0), pbVarint(val)]); }
function pbBytes(field, buf) { return Buffer.concat([pbKey(field, 2), pbVarint(buf.length), buf]); }
function pbString(field, str) { return pbBytes(field, Buffer.from(str, "utf8")); }
function pbFloat(field, val) {
  const b = Buffer.alloc(4);
  b.writeFloatLE(val, 0);
  return Buffer.concat([pbKey(field, 5), b]);
}

function onnxTensorFloat(name, dims, floatArr) {
  const raw = Buffer.alloc(floatArr.length * 4);
  for (let i = 0; i < floatArr.length; i++) raw.writeFloatLE(floatArr[i], i * 4);
  const parts = [];
  for (const d of dims) parts.push(pbInt64(1, d));
  parts.push(pbInt64(2, 1)); // TensorProto.FLOAT = 1
  parts.push(pbString(8, name));
  parts.push(pbBytes(9, raw));
  return Buffer.concat(parts);
}

function onnxTensorInt8(name, dims, int8Arr) {
  const raw = Buffer.from(int8Arr.buffer, int8Arr.byteOffset, int8Arr.byteLength);
  const parts = [];
  for (const d of dims) parts.push(pbInt64(1, d));
  parts.push(pbInt64(2, 3)); // TensorProto.INT8 = 3
  parts.push(pbString(8, name));
  parts.push(pbBytes(9, raw));
  return Buffer.concat(parts);
}

function onnxTensorInt64(name, dims, vals) {
  const raw = Buffer.alloc(vals.length * 8);
  for (let i = 0; i < vals.length; i++) raw.writeBigInt64LE(BigInt(vals[i]), i * 8);
  const parts = [];
  for (const d of dims) parts.push(pbInt64(1, d));
  parts.push(pbInt64(2, 7)); // TensorProto.INT64 = 7
  parts.push(pbString(8, name));
  parts.push(pbBytes(9, raw));
  return Buffer.concat(parts);
}

function onnxAttrInt(name, val) {
  // AttributeProto: name=1, i=3, type=20 (INT=2)
  return Buffer.concat([pbString(1, name), pbInt64(3, val), pbInt64(20, 2)]);
}

function onnxNode(opType, inputs, outputs, name, attrs = []) {
  const parts = [];
  for (const inp of inputs) parts.push(pbString(1, inp));
  for (const out of outputs) parts.push(pbString(2, out));
  parts.push(pbString(3, name));
  parts.push(pbString(4, opType));
  for (const a of attrs) parts.push(pbBytes(5, a));
  return Buffer.concat(parts);
}

function onnxValueInfoFloat(name, dims) {
  const dimMsgs = dims.map((d) => pbBytes(1, pbInt64(1, d))); // TensorShapeProto.Dimension { dim_value = d }
  const shape = Buffer.concat(dimMsgs);
  const tensorType = Buffer.concat([pbInt64(1, 1), pbBytes(2, shape)]); // elem_type=FLOAT(1), shape
  const typeProto = pbBytes(1, tensorType); // TypeProto.tensor_type
  return Buffer.concat([pbString(1, name), pbBytes(2, typeProto)]);
}

function buildOnnxModelInt8(qWeights, biases) {
  const initializers = [];
  const nodes = [];

  // Helper to emit INT8 weight + DequantizeLinear -> FP32 tensor (standard ONNX QDQ for NNAPI/XNNPACK/CPU)
  function addWeightDequant(name) {
    const w = qWeights[name];
    const qName = `${name}_i8`;
    const sName = `${name}_scale`;
    const zpName = `${name}_zp`;
    initializers.push(onnxTensorInt8(qName, [w.rows, w.cols], w.int8));
    initializers.push(onnxTensorFloat(sName, [], new Float32Array([w.scale])));
    initializers.push(onnxTensorInt8(zpName, [], new Int8Array([0])));
    nodes.push(onnxNode("DequantizeLinear", [qName, sName, zpName], [name], `deq_${name}`));
  }

  for (const wn of ["W_in", "W_z", "U_z", "W_r", "U_r", "W_n", "U_n", "W_out"]) {
    addWeightDequant(wn);
  }
  for (const bn of ["b_in", "b_z", "b_r", "b_n", "b_out"]) {
    initializers.push(onnxTensorFloat(bn, [1, biases[bn].length], biases[bn]));
  }
  const shape3dName = `shape_1_${BANDS}_4`;
  const shapeFlatName = `shape_1_${OUT_DIM}`;
  initializers.push(onnxTensorFloat("const_one", [1, HID_DIM], new Float32Array(HID_DIM).fill(1.0)));
  initializers.push(onnxTensorInt64(shape3dName, [3], [1, BANDS, STEMS]));
  initializers.push(onnxTensorInt64(shapeFlatName, [2], [1, OUT_DIM]));

  // Layer 1: x1 = tanh(features @ W_in + b_in)
  nodes.push(onnxNode("MatMul", ["features", "W_in"], ["x1_mm"], "mm_in"));
  nodes.push(onnxNode("Add", ["x1_mm", "b_in"], ["x1_pre"], "add_in"));
  nodes.push(onnxNode("Tanh", ["x1_pre"], ["x1"], "tanh_in"));

  // Layer 2: Causal GRU Cell
  // z = sigmoid(x1 @ W_z + h_in @ U_z + b_z)
  nodes.push(onnxNode("MatMul", ["x1", "W_z"], ["z_x"], "mm_wz"));
  nodes.push(onnxNode("MatMul", ["h_in", "U_z"], ["z_h"], "mm_uz"));
  nodes.push(onnxNode("Add", ["z_x", "z_h"], ["z_xh"], "add_z1"));
  nodes.push(onnxNode("Add", ["z_xh", "b_z"], ["z_pre"], "add_z2"));
  nodes.push(onnxNode("Sigmoid", ["z_pre"], ["z_gate"], "sig_z"));

  // r = sigmoid(x1 @ W_r + h_in @ U_r + b_r)
  nodes.push(onnxNode("MatMul", ["x1", "W_r"], ["r_x"], "mm_wr"));
  nodes.push(onnxNode("MatMul", ["h_in", "U_r"], ["r_h"], "mm_ur"));
  nodes.push(onnxNode("Add", ["r_x", "r_h"], ["r_xh"], "add_r1"));
  nodes.push(onnxNode("Add", ["r_xh", "b_r"], ["r_pre"], "add_r2"));
  nodes.push(onnxNode("Sigmoid", ["r_pre"], ["r_gate"], "sig_r"));

  // n = tanh(x1 @ W_n + (r * h_in) @ U_n + b_n)
  nodes.push(onnxNode("Mul", ["r_gate", "h_in"], ["rh"], "mul_rh"));
  nodes.push(onnxNode("MatMul", ["x1", "W_n"], ["n_x"], "mm_wn"));
  nodes.push(onnxNode("MatMul", ["rh", "U_n"], ["n_h"], "mm_un"));
  nodes.push(onnxNode("Add", ["n_x", "n_h"], ["n_xh"], "add_n1"));
  nodes.push(onnxNode("Add", ["n_xh", "b_n"], ["n_pre"], "add_n2"));
  nodes.push(onnxNode("Tanh", ["n_pre"], ["n_cand"], "tanh_n"));

  // h_out = (1 - z) * h_in + z * n
  nodes.push(onnxNode("Sub", ["const_one", "z_gate"], ["one_minus_z"], "sub_1mz"));
  nodes.push(onnxNode("Mul", ["one_minus_z", "h_in"], ["h_keep"], "mul_keep"));
  nodes.push(onnxNode("Mul", ["z_gate", "n_cand"], ["h_new"], "mul_new"));
  nodes.push(onnxNode("Add", ["h_keep", "h_new"], ["h_out"], "add_hout"));

  // Layer 3: logits = h_out @ W_out + b_out -> Reshape [1,BANDS,4] -> Softmax(axis=2) -> Reshape [1,OUT_DIM]
  nodes.push(onnxNode("MatMul", ["h_out", "W_out"], ["out_mm"], "mm_out"));
  nodes.push(onnxNode("Add", ["out_mm", "b_out"], ["logits_flat"], "add_out"));
  nodes.push(onnxNode("Reshape", ["logits_flat", shape3dName], ["logits_3d"], "reshape_3d"));
  nodes.push(onnxNode("Softmax", ["logits_3d"], ["masks_3d"], "softmax_4stem", [onnxAttrInt("axis", 2)]));
  nodes.push(onnxNode("Reshape", ["masks_3d", shapeFlatName], ["stem_masks"], "reshape_flat"));

  // GraphProto: node=1, name=2, initializer=5, input=11, output=12
  const graphName = BANDS >= 24 ? "AuraStemNetV4_CausalInt8" : "AuraStemNetV3_CausalInt8";
  const graphParts = [];
  for (const n of nodes) graphParts.push(pbBytes(1, n));
  graphParts.push(pbString(2, graphName));
  for (const init of initializers) graphParts.push(pbBytes(5, init));
  graphParts.push(pbBytes(11, onnxValueInfoFloat("features", [1, IN_DIM])));
  graphParts.push(pbBytes(11, onnxValueInfoFloat("h_in", [1, HID_DIM])));
  graphParts.push(pbBytes(12, onnxValueInfoFloat("stem_masks", [1, OUT_DIM])));
  graphParts.push(pbBytes(12, onnxValueInfoFloat("h_out", [1, HID_DIM])));
  const graph = Buffer.concat(graphParts);

  // OperatorSetIdProto: domain="" (omitted), version=15
  const opset = pbInt64(2, 15);
  // ModelProto: ir_version=1 (9), producer_name=2, producer_version=3, model_version=5, doc_string=6, graph=7, opset_import=8
  return Buffer.concat([
    pbInt64(1, 9),
    pbString(2, "AuraCine-NeuralDSP"),
    pbString(3, BANDS >= 24 ? "4.0.0" : "3.0.0"),
    pbInt64(5, BANDS >= 24 ? 4 : 3),
    pbString(6, `Aura Cine ${BANDS >= 24 ? "v4" : "v3"} Causal INT8 4-Stem Separator (Voice, SFX, Orchestra, Ambience) — ${BANDS} ERB bands, IN=${IN_DIM}, H=${HID_DIM} causal GRU`),
    pbBytes(7, graph),
    pbBytes(8, opset),
  ]);
}

// --- Main Training & Export Pipeline ---

const REAL_DATA_DIR = getCliVal("--real-data");
const EVAL_JSON_PATH = getCliVal("--eval-json");
const EXPORT_FROM_JSON = getCliVal("--export-from-json");
const IMPORT_WEIGHTS_PATH = getCliVal("--import-weights");
const EXPORT_FEATURES_PATH = getCliVal("--export-features");
const OUT_JSON_ONLY = getCliVal("--out-json");
const CINEMA_AUG = cliArgs.includes("--cinema-aug");
const BALANCED_LOSS = cliArgs.includes("--balanced-loss");
const CAL_LOSS = cliArgs.includes("--calibrated-loss");
const REMIX_LOSS = cliArgs.includes("--remix-loss") || BANDS >= 24;
const EVAL_BARITONE = cliArgs.includes("--eval-baritone");
const TRAIN_HOPS = getCliVal("--train-hops") ? Math.max(56, Number(getCliVal("--train-hops"))) : 56;
const REAL_TRAIN_SEQS = getCliVal("--real-seqs") ? Math.max(200, Number(getCliVal("--real-seqs"))) : 1120;
const LR_END_FRAC = getCliVal("--lr-end-frac") ? clamp(Number(getCliVal("--lr-end-frac")), 0.02, 1.0) : 0.08;
const ANCHOR_SEQS = getCliVal("--anchors") ? Math.max(60, Number(getCliVal("--anchors"))) : 300;
const SEQ_LEN_SAMPLES = FFT_N + HOP * 56;
const TRAIN_SEQ_LEN_SAMPLES = FFT_N + HOP * TRAIN_HOPS;

function fmtEvalLine(label, v) {
  return (
    `${label} | mae=${v.mae.toFixed(4)} postMAE=${v.postMae.toFixed(4)} denseMAE=${v.densePostMae.toFixed(4)} | ` +
    `acc=${(v.acc * 100).toFixed(1)}% ` +
    `[V:${(v.perStemAcc[0] * 100).toFixed(0)}% X:${(v.perStemAcc[1] * 100).toFixed(0)}% ` +
    `M:${(v.perStemAcc[2] * 100).toFixed(0)}% A:${(v.perStemAcc[3] * 100).toFixed(0)}%] ` +
    `bias=[${v.denseBias.map((x) => (x >= 0 ? "+" : "") + x.toFixed(2)).join(",")}]` +
    (v.remixL1 !== undefined ? ` remixL1=${v.remixL1.toFixed(4)}` : "")
  );
}

function evalScore(v) {
  const minStemAcc = Math.min(...v.perStemAcc);
  return CAL_LOSS
    ? v.mae + 0.75 * v.densePostMae + 0.30 * v.postMae + 0.30 * (1 - v.acc) + 0.15 * (1 - minStemAcc) + (REMIX_LOSS && v.remixL1 ? 0.35 * v.remixL1 : 0)
    : v.mae + 0.85 * v.densePostMae + 0.35 * v.postMae + 0.22 * (1 - minStemAcc);
}

// Binary feature dump ("AV4F" LE) for fast C++ OpenMP QAT BPTT trainer
function exportFeaturesBin(outPath, splitGroups) {
  let totalSeqs = 0;
  for (const g of splitGroups) totalSeqs += g.seqs.length;
  // Header: 8 x int32 + (BANDS + 1) x float32
  const hdrInts = new Int32Array(8);
  hdrInts[0] = 0x41563446; // "F4VA" LE
  hdrInts[1] = 1; // version
  hdrInts[2] = BANDS;
  hdrInts[3] = IN_DIM;
  hdrInts[4] = OUT_DIM;
  hdrInts[5] = splitGroups.length;
  hdrInts[6] = totalSeqs;
  hdrInts[7] = STEMS;
  const edgesF32 = Float32Array.from(BAND_EDGES);

  const dir = path.dirname(outPath);
  if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true });
  const fd = fs.openSync(outPath, "w");
  let bytesWritten = 0;
  try {
    const bHdr = Buffer.from(hdrInts.buffer);
    fs.writeSync(fd, bHdr); bytesWritten += bHdr.length;
    const bEdg = Buffer.from(edgesF32.buffer);
    fs.writeSync(fd, bEdg); bytesWritten += bEdg.length;
    const meta = new Int32Array(4);
    const bMeta = Buffer.from(meta.buffer);
    for (const g of splitGroups) {
      for (const seq of g.seqs) {
        const T = seq.feats.length;
        meta[0] = g.splitId;
        meta[1] = T;
        meta[2] = seq.numActive || 1;
        meta[3] = seq.isAnchor ? 1 : 0;
        fs.writeSync(fd, bMeta); bytesWritten += bMeta.length;
        const xFlat = new Float32Array(T * IN_DIM);
        const yFlat = new Float32Array(T * OUT_DIM);
        const wFlat = new Float32Array(T * BANDS);
        const bsFlat = new Float32Array(T * BANDS);
        const gsFlat = new Float32Array(T * STEMS);
        for (let t = 0; t < T; t++) {
          xFlat.set(seq.feats[t], t * IN_DIM);
          yFlat.set(seq.targets[t], t * OUT_DIM);
          wFlat.set(seq.weights[t], t * BANDS);
          bsFlat.set(seq.bShares[t], t * BANDS);
          gsFlat.set(seq.gtStems[t], t * STEMS);
        }
        const bx = Buffer.from(xFlat.buffer); fs.writeSync(fd, bx); bytesWritten += bx.length;
        const by = Buffer.from(yFlat.buffer); fs.writeSync(fd, by); bytesWritten += by.length;
        const bw = Buffer.from(wFlat.buffer); fs.writeSync(fd, bw); bytesWritten += bw.length;
        const bb = Buffer.from(bsFlat.buffer); fs.writeSync(fd, bb); bytesWritten += bb.length;
        const bg = Buffer.from(gsFlat.buffer); fs.writeSync(fd, bg); bytesWritten += bg.length;
      }
    }
  } finally {
    fs.closeSync(fd);
  }
  console.log(`Exported features binary: ${outPath} (${totalSeqs} seqs, ${(bytesWritten / (1024 * 1024)).toFixed(2)} MB)`);
}

let realTrainPool = null;
let realValPool = null;
let realValSeqs = null;
let cinemaValSeqs = null;
const t0 = Date.now();

if (REAL_DATA_DIR) {
  console.log(`=== Indexing Real 4-Stem Corpus (${REAL_DATA_DIR}) | bands=${BANDS} inDim=${IN_DIM} hid=${HID_DIM} outDim=${OUT_DIM} ===`);
  if (!EVAL_JSON_PATH && !EXPORT_FROM_JSON) {
    realTrainPool = loadRealSplit(REAL_DATA_DIR, "train", TRAIN_SEQ_LEN_SAMPLES);
  }
  realValPool = loadRealSplit(REAL_DATA_DIR, "val", Math.max(SEQ_LEN_SAMPLES, FFT_N + HOP * 72));
  realValSeqs = buildRealDataset(realValPool, 320, 777111, false, 56);
  if (CINEMA_AUG || EXPORT_FEATURES_PATH || EVAL_JSON_PATH) {
    cinemaValSeqs = buildRealDataset(realValPool, 220, 888222, true, 72);
    console.log(`Built Real-Val (${realValSeqs.length} legacy) + Cinema-Val (${cinemaValSeqs.length} all-pan/reverb/stereo-drums) in ${((Date.now() - t0) / 1000).toFixed(2)}s`);
  } else {
    console.log(`Built Real-Val (${realValSeqs.length} unseen real seqs, legacy recipe for apples-to-apples) in ${((Date.now() - t0) / 1000).toFixed(2)}s`);
  }
}

const synthValSeqs = buildDataset(180, 999888, false);
const baritoneDiagSuites = (EVAL_BARITONE || EXPORT_FEATURES_PATH || EVAL_JSON_PATH) ? buildBaritoneDiagnostics(24, 551199) : null;

if (EVAL_JSON_PATH) {
  console.log(`\n=== Evaluating Existing INT8 Model: ${EVAL_JSON_PATH} (bands=${BANDS}, inDim=${IN_DIM}, hid=${HID_DIM}) ===`);
  const { model: evalM, meta } = loadModelFromJson(EVAL_JSON_PATH);
  console.log(`  model=${meta.model} version=${meta.version} corpus=${meta.trainingCorpus || "synthetic"}`);
  if (realValSeqs) {
    const rv = evaluateModel(evalM, realValSeqs);
    console.log("  " + fmtEvalLine("Real-Val  ", rv));
  }
  if (cinemaValSeqs) {
    const cv = evaluateModel(evalM, cinemaValSeqs);
    console.log("  " + fmtEvalLine("Cinema-Val", cv));
  }
  const sv = evaluateModel(evalM, synthValSeqs);
  console.log("  " + fmtEvalLine("Synth-Val ", sv));
  if (baritoneDiagSuites) printBaritoneDiagnostics(evalM, baritoneDiagSuites);
  process.exit(0);
}

let trainSeqs;
let EPOCHS;
let BASE_LR;
let TRAINING_CORPUS;

const CLI_EPOCHS = getCliVal("--epochs") ? Math.max(1, Number(getCliVal("--epochs"))) : null;
const RESUME_JSON_PATH = getCliVal("--resume-json");
const CLI_LR = getCliVal("--lr") ? Number(getCliVal("--lr")) : null;
const CLI_SEED = getCliVal("--seed") ? Number(getCliVal("--seed")) : 202621;
let anchorSeqs = null;

let bestScore = Infinity;
let bestSnapshot = null;

let EXPORT_VERSION = null;
const LOAD_EXPORT_JSON = EXPORT_FROM_JSON || IMPORT_WEIGHTS_PATH;

if (EXPORT_FEATURES_PATH) {
  const realTrainSeqs = REAL_DATA_DIR ? buildRealDataset(realTrainPool, REAL_TRAIN_SEQS, CLI_SEED, CINEMA_AUG, TRAIN_HOPS) : [];
  anchorSeqs = buildDataset(ANCHOR_SEQS, CLI_SEED - 9, true);
  anchorSeqs.forEach((s) => { s.isAnchor = true; });
  const trainAll = realTrainSeqs.concat(anchorSeqs);
  const groups = [
    { splitId: 0, seqs: trainAll },
    ...(realValSeqs ? [{ splitId: 1, seqs: realValSeqs }] : []),
    ...(cinemaValSeqs ? [{ splitId: 2, seqs: cinemaValSeqs }] : []),
    { splitId: 3, seqs: synthValSeqs },
    { splitId: 4, seqs: baritoneDiagSuites.soloBari },
    { splitId: 5, seqs: baritoneDiagSuites.soloBass },
    { splitId: 6, seqs: baritoneDiagSuites.maskedDlg },
    { splitId: 7, seqs: baritoneDiagSuites.bassDlg },
  ];
  exportFeaturesBin(EXPORT_FEATURES_PATH, groups);
  process.exit(0);
}

if (LOAD_EXPORT_JSON) {
  console.log(`\n=== Loading Verified Weights Checkpoint: ${LOAD_EXPORT_JSON} (bands=${BANDS}, inDim=${IN_DIM}, hid=${HID_DIM}) ===`);
  const { model: loadedM, meta } = loadModelFromJson(LOAD_EXPORT_JSON);
  bestSnapshot = loadedM;
  EPOCHS = 0;
  EXPORT_VERSION = meta.version || (BANDS >= 24 ? "6.0.0-real-v4-24erb-h96-soup" : "5.0.0-real-v5-104-h96-soup");
  TRAINING_CORPUS = meta.trainingCorpus || "EARS-48k + ESC-50 + MUSDB18-7 (strictly disjoint train/val + deep-baritone/masked-dialogue anchors)";
  trainSeqs = [];
} else if (REAL_DATA_DIR) {
  console.log(`\n=== Training AuraStemNet-${BANDS >= 24 ? "v4" : "v3"} (bands=${BANDS} in=${IN_DIM} H=${HID_DIM} Real Audio | cinemaAug=${CINEMA_AUG} remixLoss=${REMIX_LOSS} trainHops=${TRAIN_HOPS} realSeqs=${REAL_TRAIN_SEQS}) ===`);
  const realTrainSeqs = buildRealDataset(realTrainPool, REAL_TRAIN_SEQS, CLI_SEED, CINEMA_AUG, TRAIN_HOPS);
  anchorSeqs = buildDataset(ANCHOR_SEQS, CLI_SEED - 9, true);
  trainSeqs = realTrainSeqs.concat(anchorSeqs);
  EPOCHS = CLI_EPOCHS || (RESUME_JSON_PATH ? 11 : 28);
  BASE_LR = CLI_LR || (RESUME_JSON_PATH ? 0.0028 : 0.0095);
  TRAINING_CORPUS = CINEMA_AUG
    ? "EARS-48k (6 spk balanced+reverb) + ESC-50 (all-pan) + MUSDB18-7 (harm/full/bass/stereo-drums) + deep-baritone/82Hz-bass/masked-dlg anchors"
    : "EARS-48k (6 spk) + ESC-50 + MUSDB18-7 (inst+bass+drums) + enriched anchors";
  console.log(`Dataset ready in ${((Date.now() - t0) / 1000).toFixed(2)}s (train=${trainSeqs.length} [${realTrainSeqs.length} real + ${anchorSeqs.length} anchors], realVal=${realValSeqs.length}, synthVal=${synthValSeqs.length}, resume=${RESUME_JSON_PATH || "scratch"})`);
} else {
  console.log(`=== Training AuraStemNet-${BANDS >= 24 ? "v4" : "v3"} (bands=${BANDS} in=${IN_DIM} H=${HID_DIM} — Synthetic Balanced + Baritone/Bass Curriculum) ===`);
  trainSeqs = buildDataset(800, CLI_SEED, true);
  EPOCHS = CLI_EPOCHS || 42;
  BASE_LR = CLI_LR || (RESUME_JSON_PATH ? 0.0045 : 0.011);
  TRAINING_CORPUS = "synthetic-enriched-v4";
  console.log(`Dataset generated in ${((Date.now() - t0) / 1000).toFixed(2)}s (train=${trainSeqs.length} seqs, val=${synthValSeqs.length} seqs)`);
}

const model = initModel(CLI_SEED);

function cloneWeights(m) {
  const copy = {};
  for (const [k, p] of Object.entries(m)) {
    copy[k] = { rows: p.rows, cols: p.cols, data: new Float32Array(p.data) };
  }
  return copy;
}

if (RESUME_JSON_PATH) {
  const { model: loaded } = loadModelFromJson(RESUME_JSON_PATH);
  for (const [k, p] of Object.entries(model)) {
    p.data.set(loaded[k].data);
  }
  const initSynth = evaluateModel(model, synthValSeqs);
  const initReal = realValSeqs ? evaluateModel(model, realValSeqs) : null;
  const initCin = cinemaValSeqs ? evaluateModel(model, cinemaValSeqs) : null;
  const initCombo = initCin
    ? (0.45 * evalScore(initCin) + 0.30 * evalScore(initReal) + 0.25 * evalScore(initSynth))
    : initReal
      ? (0.65 * evalScore(initReal) + 0.35 * evalScore(initSynth))
      : evalScore(initSynth);
  console.log(`Loaded warm-start weights from ${RESUME_JSON_PATH} (init combo=${initCombo.toFixed(4)})`);
  if (initReal) console.log(`   init ${fmtEvalLine("Real ", initReal)}`);
  if (initCin) console.log(`   init ${fmtEvalLine("Cin  ", initCin)}`);
  console.log(`   init ${fmtEvalLine("Synth", initSynth)}`);
  bestScore = initCombo;
  bestSnapshot = cloneWeights(model);
}
const BATCH = 16;
let stepNum = 0;
const rngShuffle = mkRng(12345 + (CLI_SEED & 0xffff));
const idxArr = trainSeqs.map((_, i) => i);

for (let ep = 1; ep <= EPOCHS; ep++) {
  if (REAL_DATA_DIR && ep > 1 && (ep - 1) % 6 === 0) {
    const freshReal = buildRealDataset(realTrainPool, REAL_TRAIN_SEQS, CLI_SEED + ep * 131, CINEMA_AUG, TRAIN_HOPS);
    trainSeqs = freshReal.concat(anchorSeqs);
  }
  for (let i = idxArr.length - 1; i > 0; i--) {
    const j = Math.floor(rngShuffle() * (i + 1));
    const tmp = idxArr[i]; idxArr[i] = idxArr[j]; idxArr[j] = tmp;
  }
  const lr = BASE_LR * (LR_END_FRAC + (1 - LR_END_FRAC) * 0.5 * (1 + Math.cos((Math.PI * (ep - 1)) / EPOCHS)));
  let epLoss = 0;
  for (let b0 = 0; b0 < idxArr.length; b0 += BATCH) {
    const end = Math.min(idxArr.length, b0 + BATCH);
    for (let k = b0; k < end; k++) {
      const r = trainSequence(model, trainSeqs[idxArr[k]]);
      epLoss += r.loss;
    }
    stepNum++;
    stepAdam(model, lr, stepNum, end - b0);
  }
  const synthVal = evaluateModel(model, synthValSeqs);
  const realVal = realValSeqs ? evaluateModel(model, realValSeqs) : null;
  const cinVal = cinemaValSeqs ? evaluateModel(model, cinemaValSeqs) : null;
  const score = cinVal
    ? (0.45 * evalScore(cinVal) + 0.30 * evalScore(realVal) + 0.25 * evalScore(synthVal))
    : realVal
      ? (0.65 * evalScore(realVal) + 0.35 * evalScore(synthVal))
      : evalScore(synthVal);
  if (score < bestScore) {
    bestScore = score;
    bestSnapshot = cloneWeights(model);
  }
  if (ep === 1 || ep % 3 === 0 || ep === EPOCHS) {
    if (realVal) {
      console.log(`Epoch ${String(ep).padStart(2)}/${EPOCHS} | lr=${lr.toFixed(4)} | loss=${(epLoss / idxArr.length).toFixed(4)} | ${fmtEvalLine("Real ", realVal)}`);
      if (cinVal) console.log(`   -> ${fmtEvalLine("Cin  ", cinVal)}`);
      console.log(`   -> ${fmtEvalLine("Synth", synthVal)} | combo=${score.toFixed(4)}${score === bestScore ? " *" : ""}`);
    } else {
      console.log(`Epoch ${String(ep).padStart(2)}/${EPOCHS} | lr=${lr.toFixed(4)} | loss=${(epLoss / idxArr.length).toFixed(4)} | ${fmtEvalLine("Val", synthVal)}`);
    }
  }
}

const bestModel = bestSnapshot || model;
const fpVal = evaluateModel(bestModel, synthValSeqs);
const fpRealVal = realValSeqs ? evaluateModel(bestModel, realValSeqs) : null;
const fpCinVal = cinemaValSeqs ? evaluateModel(bestModel, cinemaValSeqs) : null;
const { qWeights, biases, deqModel } = quantizeModelInt8(bestModel);
const int8Val = evaluateModel(deqModel, synthValSeqs);
const int8RealVal = realValSeqs ? evaluateModel(deqModel, realValSeqs) : null;
const int8CinVal = cinemaValSeqs ? evaluateModel(deqModel, cinemaValSeqs) : null;
console.log(`\nQuantization check (INT8 vs FP32, best checkpoint):`);
console.log(`  Synth FP32 valMAE=${fpVal.mae.toFixed(5)} densePostMAE=${fpVal.densePostMae.toFixed(5)} acc=${(fpVal.acc * 100).toFixed(2)}%`);
console.log(`  Synth INT8 valMAE=${int8Val.mae.toFixed(5)} densePostMAE=${int8Val.densePostMae.toFixed(5)} acc=${(int8Val.acc * 100).toFixed(2)}% (deltaMAE=${(int8Val.mae - fpVal.mae).toFixed(5)})`);
console.log(`  Synth INT8 dense bias [V,X,M,A]: [${int8Val.denseBias.map((v) => (v >= 0 ? "+" : "") + v.toFixed(3)).join(", ")}]`);
if (int8RealVal && fpRealVal) {
  console.log(`  Real  FP32 valMAE=${fpRealVal.mae.toFixed(5)} densePostMAE=${fpRealVal.densePostMae.toFixed(5)} acc=${(fpRealVal.acc * 100).toFixed(2)}%`);
  console.log(`  Real  INT8 valMAE=${int8RealVal.mae.toFixed(5)} densePostMAE=${int8RealVal.densePostMae.toFixed(5)} acc=${(int8RealVal.acc * 100).toFixed(2)}% (deltaMAE=${(int8RealVal.mae - fpRealVal.mae).toFixed(5)})`);
  console.log(`  Real  INT8 perStemAcc [V,X,M,A]: [${int8RealVal.perStemAcc.map((v) => (v * 100).toFixed(1) + "%").join(", ")}]`);
  console.log(`  Real  INT8 dense bias [V,X,M,A]: [${int8RealVal.denseBias.map((v) => (v >= 0 ? "+" : "") + v.toFixed(3)).join(", ")}]`);
}
if (int8CinVal && fpCinVal) {
  console.log(`  Cin   INT8 valMAE=${int8CinVal.mae.toFixed(5)} densePostMAE=${int8CinVal.densePostMae.toFixed(5)} acc=${(int8CinVal.acc * 100).toFixed(2)}% [V:${(int8CinVal.perStemAcc[0] * 100).toFixed(1)}% X:${(int8CinVal.perStemAcc[1] * 100).toFixed(1)}% M:${(int8CinVal.perStemAcc[2] * 100).toFixed(1)}% A:${(int8CinVal.perStemAcc[3] * 100).toFixed(1)}%]`);
}
if (baritoneDiagSuites) printBaritoneDiagnostics(deqModel, baritoneDiagSuites);

// Export 1: Standards-compliant ONNX IR v9 / Opset 15 INT8 QDQ file
if (!OUT_JSON_ONLY) {
  const onnxBuf = buildOnnxModelInt8(qWeights, biases);
  const onnxPath = path.join(ROOT, "app/src/main/assets/aura/aura_stem4_int8.onnx");
  fs.writeFileSync(onnxPath, onnxBuf);
  console.log(`\nWrote ONNX INT8 model : ${path.relative(ROOT, onnxPath)} (${onnxBuf.length} bytes)`);
}

// Pack all INT8 weights into a single contiguous Int8Array + scales + float32 biases
const weightOrder = ["W_in", "W_z", "U_z", "W_r", "U_r", "W_n", "U_n", "W_out"];
const biasOrder = ["b_in", "b_z", "b_r", "b_n", "b_out"];
const totalWeights = weightOrder.reduce((s, k) => s + qWeights[k].int8.length, 0);
const totalBiases = biasOrder.reduce((s, k) => s + biases[k].length, 0);
const packedInt8 = new Int8Array(totalWeights);
const scales = new Float32Array(weightOrder.length);
let wOff = 0;
weightOrder.forEach((k, idx) => {
  packedInt8.set(qWeights[k].int8, wOff);
  scales[idx] = qWeights[k].scale;
  wOff += qWeights[k].int8.length;
});
const packedBias = new Float32Array(totalBiases);
let bOff = 0;
biasOrder.forEach((k) => {
  packedBias.set(biases[k], bOff);
  bOff += biases[k].length;
});
const weightsB64 = Buffer.from(packedInt8.buffer).toString("base64");
const biasQ16 = new Int16Array(totalBiases);
let maxBiasAbs = 1e-6;
for (let i = 0; i < totalBiases; i++) maxBiasAbs = Math.max(maxBiasAbs, Math.abs(packedBias[i]));
const biasScale = maxBiasAbs / 32767.0;
for (let i = 0; i < totalBiases; i++) biasQ16[i] = Math.max(-32767, Math.min(32767, Math.round(packedBias[i] / biasScale)));
const biasB64 = Buffer.from(biasQ16.buffer).toString("base64");

// Export 2: JSON manifest
const modelLabel = BANDS >= 24 ? "AuraStemNetV4_CausalInt8" : "AuraStemNetV3_CausalInt8";
const modelTag = BANDS >= 24 ? "AuraStemNet-v4" : "AuraStemNet-v3";
const metricsObj = {
  valMaeInt8: Number(int8Val.mae.toFixed(5)),
  valPostMaeInt8: Number(int8Val.postMae.toFixed(5)),
  valAccInt8: Number(int8Val.acc.toFixed(4)),
  perStemAcc: int8Val.perStemAcc.map((v) => Number(v.toFixed(4))),
};
if (int8RealVal) {
  metricsObj.realValMaeInt8 = Number(int8RealVal.mae.toFixed(5));
  metricsObj.realValPostMaeInt8 = Number(int8RealVal.postMae.toFixed(5));
  metricsObj.realValAccInt8 = Number(int8RealVal.acc.toFixed(4));
  metricsObj.realPerStemAcc = int8RealVal.perStemAcc.map((v) => Number(v.toFixed(4)));
}
if (int8CinVal) {
  metricsObj.cinemaValMaeInt8 = Number(int8CinVal.mae.toFixed(5));
  metricsObj.cinemaValPostMaeInt8 = Number(int8CinVal.postMae.toFixed(5));
  metricsObj.cinemaValAccInt8 = Number(int8CinVal.acc.toFixed(4));
  metricsObj.cinemaPerStemAcc = int8CinVal.perStemAcc.map((v) => Number(v.toFixed(4)));
}
const jsonOut = {
  model: modelLabel,
  version: EXPORT_VERSION || (BANDS >= 24 ? "6.0.0-real-v4-24erb-h96" : (REAL_DATA_DIR ? "5.0.0-real-v5-104-h96-soup" : "5.0.0")),
  trainingCorpus: TRAINING_CORPUS,
  quantization: "INT8_SYMMETRIC_PER_TENSOR",
  onnxOpset: 15,
  inDim: IN_DIM,
  hidDim: HID_DIM,
  bands: BANDS,
  stems: ["voice", "sfx", "music", "ambience"],
  bandEdgesHz: BAND_EDGES,
  metrics: metricsObj,
  weightOrder,
  scales: Array.from(scales).map((v) => Number(v.toPrecision(7))),
  biasOrder,
  biasScale: Number(biasScale.toPrecision(7)),
  weightsInt8Base64: weightsB64,
  biasesInt16Base64: biasB64,
};
const jsonPath = OUT_JSON_ONLY || path.join(ROOT, "app/src/main/assets/aura/aura_stem4_int8.json");
fs.writeFileSync(jsonPath, JSON.stringify(jsonOut, null, 2) + "\n", "utf8");
console.log(`Wrote JSON INT8 weights: ${OUT_JSON_ONLY ? jsonPath : path.relative(ROOT, jsonPath)} (${weightsB64.length} b64 chars)`);
if (OUT_JSON_ONLY) {
  console.log("Candidate-only mode (--out-json): skipped overwriting ONNX/Kotlin/WebView repo files.");
  process.exit(0);
}

// Export 3: Kotlin AuraStemNetWeights.kt (chunked string literal for JVM/Kotlin zero-alloc decoding)
function chunkString(str, width = 100) {
  const chunks = [];
  for (let i = 0; i < str.length; i += width) chunks.push(`"${str.slice(i, i + width)}"`);
  return chunks.join(" +\n        ");
}

const valSummaryLine = int8RealVal
  ? `Validation INT8: Real-Val ${(int8RealVal.acc * 100).toFixed(1)}% (MAE=${int8RealVal.mae.toFixed(4)})` +
    (int8CinVal ? ` | Cinema-Val ${(int8CinVal.acc * 100).toFixed(1)}% (MAE=${int8CinVal.mae.toFixed(4)})` : "") +
    ` | Synth-Val ${(int8Val.acc * 100).toFixed(1)}% (MAE=${int8Val.mae.toFixed(4)}).`
  : `Validation INT8 accuracy: ${(int8Val.acc * 100).toFixed(1)}% (MAE=${int8Val.mae.toFixed(4)}).`;

const ktCode = `package com.example.player.dsp

/**
 * Trained INT8 quantized weights for ${modelTag} (Causal 4-Stem Separator: Voice, SFX, Orchestra, Ambience).
 * Generated by \`scripts/train-neural-4stem.mjs\` and bit-identical to \`assets/aura/aura_stem4_int8.onnx\`.
 *
 * Corpus: ${TRAINING_CORPUS}.
 * Architecture: Linear(${IN_DIM}->${HID_DIM}, Tanh) -> Causal GRU(${HID_DIM}) -> Linear(${HID_DIM}->${OUT_DIM}) -> ${BANDS}-band x 4-stem Softmax.
 * ${valSummaryLine}
 */
internal object AuraStemNetWeights {
    const val IN_DIM = ${IN_DIM}
    const val HID_DIM = ${HID_DIM}
    const val BANDS = ${BANDS}
    const val STEMS = ${STEMS}
    const val OUT_DIM = ${OUT_DIM}

    val BAND_EDGES_HZ: DoubleArray = doubleArrayOf(
        ${BAND_EDGES.map((v) => `${v}.0`).join(", ")}
    )

    // Per-tensor INT8 scales: [W_in, W_z, U_z, W_r, U_r, W_n, U_n, W_out]
    val WEIGHT_SCALES: FloatArray = floatArrayOf(
        ${Array.from(scales).map((v) => `${v.toPrecision(7)}f`).join(", ")}
    )

    const val BIAS_SCALE: Float = ${biasScale.toPrecision(7)}f

    // Packed signed INT8 weights (${totalWeights} bytes)
    val WEIGHTS_INT8_B64: String =
        ${chunkString(weightsB64)}

    // Packed INT16 quantized biases (${totalBiases} values, little-endian)
    val BIASES_INT16_B64: String =
        ${chunkString(biasB64)}
}
`;
const ktPath = path.join(ROOT, "app/src/main/java/com/example/player/dsp/AuraStemNetWeights.kt");
fs.writeFileSync(ktPath, ktCode, "utf8");
console.log(`Wrote Kotlin weights  : ${path.relative(ROOT, ktPath)}`);

// Export 4: Sync NEURAL4STEM_MODEL in WebView AudioWorklet (03-worklet-immersion.js)
const workletPath = path.join(ROOT, "app/src/main/assets/aura/03-worklet-immersion.js");
let workletSrc = fs.readFileSync(workletPath, "utf8");
const bandEdgesJs = BAND_EDGES.join(",");
const scalesJs = Array.from(scales).map((v) => Number(v.toPrecision(7))).join(",");
const biasScaleJs = Number(biasScale.toPrecision(7));
const modelRe = /(inDim:)\d+(,\s*\n\s*hidDim:)\d+(,\s*\n\s*bandEdges:Object\.freeze\(\[)[^\]]*(\]\),\s*\n\s*scales:Object\.freeze\(\[)[^\]]*(\]\),\s*\n\s*biasScale:)[^,]*(,\s*\n\s*wB64:")[^"]*(",\s*\n\s*bB64:")[^"]*(")/;
if (!modelRe.test(workletSrc)) {
  throw new Error("Could not locate NEURAL4STEM_MODEL block in 03-worklet-immersion.js");
}
workletSrc = workletSrc.replace(
  modelRe,
  (_, p1, p2, p3, p4, p5, p6, p7, p8) =>
    `${p1}${IN_DIM}${p2}${HID_DIM}${p3}${bandEdgesJs}${p4}${scalesJs}${p5}${biasScaleJs}${p6}${weightsB64}${p7}${biasB64}${p8}`
);
fs.writeFileSync(workletPath, workletSrc, "utf8");
console.log(`Synced WebView weights: ${path.relative(ROOT, workletPath)}`);
console.log("Done!");
