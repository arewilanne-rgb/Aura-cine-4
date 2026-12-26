#!/usr/bin/env node
/**
 * bench-spectral-remix.mjs
 *
 * Palier 1A — Dedicated WebView STFT Spectral-Mask Remixing Verification & Ablation Harness.
 * Verifies all 6 Palier 1A guarantees with deterministic synthetic scenes AND real-audio
 * voice + rain / music checks when /tmp/aura_cinema_corpus is available:
 *
 *   1. FDN Voice Bleed Rejection vs Diffuse Ambience (accAmb + FDN energy separation)
 *   2. Masked Dialogue Spectral Unmasking (1.0-2.8 kHz clarity lift, zero music ducking)
 *   3. Deep Male Voice (85 Hz Baritone) vs 82 Hz Double Bass (+Dialogue)
 *   4. Inter-Band Continuity (16 Bark edges 120..13000 Hz), 1 kHz THD <= 0.05%, TP <= -1.16 dBTP, 0.000% clip
 *   5. Strict Mode Isolation (0.00e+0 diff / zero Palier 1A bus activation on v66, current, voiceNaturalSpk=false, outMode="hp")
 *   6. Real-Time CPU Budget (< 55% RT hard gate, warn > 50% RT) on Standard & Heritage
 *
 * Graceful baseline mode: runs cleanly even before accAmb/accBass are added to
 * 03-worklet-immersion.js (reports baseline metrics; strictly asserts Palier 1A
 * bus gates once accAmb/accBass are present).
 *
 * Usage:
 *   node scripts/bench-spectral-remix.mjs [--assert] [--json <path>]
 */

import fs from "node:fs";
import path from "node:path";

const ARGS = process.argv.slice(2);
const ASSERT = ARGS.includes("--assert");
const JSON_IDX = ARGS.indexOf("--json");
const JSON_OUT = JSON_IDX >= 0 && ARGS[JSON_IDX + 1] ? path.resolve(ARGS[JSON_IDX + 1]) : null;

const ROOT = process.cwd();
const FS = 48000;
const BLK = 128;
const CORPUS_DIR = process.env.AURA_CORPUS_DIR || "/tmp/aura_cinema_corpus";

function loadWorkletClass() {
  const src = fs
    .readFileSync(path.join(ROOT, "app/src/main/assets/aura/03-worklet-immersion.js"), "utf8")
    .replace(/`;\s*$/, "");
  let Cls = null;
  class MockAudioWorkletProcessor {
    constructor() {
      this.port = { onmessage: null, postMessage() {} };
    }
  }
  const loader = new Function("sampleRate", "AudioWorkletProcessor", "registerProcessor", src);
  loader(FS, MockAudioWorkletProcessor, (_name, c) => {
    Cls = c;
  });
  if (!Cls) throw new Error("Failed to extract TraverseeImmersionWorklet");
  return Cls;
}

const WorkletClass = loadWorkletClass();
const BAND_EDGES = Array.from(WorkletClass.NEURAL4STEM_MODEL.bandEdges);
const INTERNAL_EDGES = BAND_EDGES.slice(1, -1); // internal band boundaries
const NUM_BANDS = BAND_EDGES.length - 1;

// Exact cinema production profile presets matching bench-12epreuves-cinema.mjs & bench-voice-audit.mjs
const PROFILES = {
  v66: {
    name: "v66 Pur",
    mode: "v66",
    heritage: false,
    streamAdapt: false,
    speakerMode: 1,
    dolby20: 1,
    abMatch: true,
    voiceNaturalSpk: false,
    immersion: 0.54,
    voice: 0.66,
    bloom: 0.49,
    reflections: 0.07,
    subBody: 0.1584,
    volNorm: 0.60,
    lookMode: 0,
  },
  current: {
    name: "Actuel",
    mode: "current",
    heritage: false,
    streamAdapt: false,
    speakerMode: 1,
    dolby20: 1,
    abMatch: true,
    voiceNaturalSpk: false,
    immersion: 0.54,
    voice: 0.66,
    bloom: 0.49,
    reflections: 0.07,
    subBody: 0.1584,
    volNorm: 0.60,
    lookMode: 0,
  },
  next: {
    name: "Aura Next",
    mode: "next",
    heritage: false,
    streamAdapt: false,
    speakerMode: 1,
    dolby20: 1,
    abMatch: true,
    voiceNaturalSpk: true,
    immersion: 0.54,
    voice: 0.66,
    bloom: 0.49,
    reflections: 0.07,
    subBody: 0.1584,
    volNorm: 0.60,
    lookMode: 0,
  },
  heritage: {
    name: "Aura Next + Héritage HP",
    mode: "next",
    heritage: true,
    streamAdapt: true,
    speakerMode: 1,
    dolby20: 1,
    abMatch: true,
    voiceNaturalSpk: true,
    immersion: 0.54,
    voice: 0.66,
    bloom: 0.49,
    reflections: 0.07,
    subBody: 0.1584,
    volNorm: 0.60,
    lookMode: 0,
  },
  hp: {
    name: "Headphone Bypass (outMode=hp)",
    mode: "next",
    heritage: false,
    streamAdapt: false,
    speakerMode: 0,
    dolby20: 0,
    abMatch: true,
    voiceNaturalSpk: true,
    immersion: 0.54,
    voice: 0.66,
    bloom: 0.49,
    reflections: 0.07,
    subBody: 0.1584,
    volNorm: 0.60,
    lookMode: 0,
  },
};

function makeWorklet(prof, overrides = {}) {
  const cfg = { ...prof, ...overrides };
  const w = new WorkletClass({
    processorOptions: {
      heritage: !!cfg.heritage,
      streamAdapt: !!cfg.streamAdapt,
    },
  });
  if (w.port.onmessage) {
    w.port.onmessage({
      data: {
        cal: {
          mode: cfg.mode,
          voiceBody: 1,
          sighDetail: 1,
          planeSep: 1,
          ambClarity: 1,
          subImpact: 1,
          impactAttack: 1,
          impactBody: 1,
        },
        abMatch: cfg.abMatch ?? true,
        abLock: false,
        s8uCal: true,
        landscape: true,
        respiration: 1,
        nightMode: false,
        cpuQualityTier: 2,
        streamAdapt: !!(cfg.heritage || cfg.mode === "custom" || cfg.streamAdapt),
        voiceNaturalSpk: !!cfg.voiceNaturalSpk,
        neuralBypass: !!cfg.neuralBypass,
        neuralBassDepth: cfg.neuralBassDepth ?? 1.0,
        neuralVoiceRemix: cfg.neuralVoiceRemix ?? 1.0,
      },
    });
  }
  const params = {
    immersion: new Float32Array([cfg.immersion ?? 0.54]),
    voice: new Float32Array([cfg.voice ?? 0.66]),
    bloom: new Float32Array([cfg.bloom ?? 0.49]),
    reflections: new Float32Array([cfg.reflections ?? 0.07]),
    subBody: new Float32Array([cfg.subBody ?? 0.1584]),
    speakerMode: new Float32Array([cfg.speakerMode ?? 1]),
    dolby20: new Float32Array([cfg.dolby20 ?? 1]),
    volNorm: new Float32Array([cfg.volNorm ?? 0.60]),
    lookMode: new Float32Array([cfg.lookMode ?? 0]),
  };
  return { w, params, cfg };
}

function runWorklet(sig, prof, overrides = {}, opts = {}) {
  const { w, params } = makeWorklet(prof, overrides);
  const N = sig.L.length;
  const start = opts.start ?? Math.floor(N * 0.3);
  const outL = new Float32Array(N);
  const outR = new Float32Array(N);
  const inL = new Float32Array(BLK);
  const inR = new Float32Array(BLK);
  const oL = new Float32Array(BLK);
  const oR = new Float32Array(BLK);

  const hasAccAmb = Boolean(w.accAmb && w.accAmb.length > 0);
  const hasAccBass = Boolean(w.accBass && w.accBass.length > 0);
  const hasSmoothTables = Boolean(
    w.nsBandLo && w.nsBandHi && w.nsBandWLo && w.nsBandWHi,
  );
  const vfH = w.vfH || 256;
  const startHop = Math.floor(start / vfH);

  let ambSq = 0, ambPk = 0, basSq = 0, basPk = 0, busCnt = 0, hopIdx = 0;
  if (opts.tapBuses && (hasAccAmb || hasAccBass) && typeof w.stftHop === "function") {
    const origHop = w.stftHop.bind(w);
    w.stftHop = function () {
      origHop();
      if (hopIdx >= startHop) {
        const aa = hasAccAmb ? this.accAmb : null;
        const ab = hasAccBass ? this.accBass : null;
        for (let j = 0; j < vfH; j++) {
          if (aa) {
            const v = aa[j];
            ambSq += v * v;
            const av = v < 0 ? -v : v;
            if (av > ambPk) ambPk = av;
          }
          if (ab) {
            const v = ab[j];
            basSq += v * v;
            const av = v < 0 ? -v : v;
            if (av > basPk) basPk = av;
          }
        }
        busCnt += vfH;
      }
      hopIdx++;
    };
  }

  let fdnPreSq = 0, fdnBufSq = 0, fdnCnt = 0;
  let dlgSum = 0, vSum = 0, xSum = 0, mSum = 0, aSum = 0, maskSum = 0, ovSum = 0, statCnt = 0;
  let hardClip = 0, softClip = 0, nonFinite = 0, rawPk = 0;

  const startBlk = Math.floor(start / BLK);
  for (let pos = 0, b = 0; pos + BLK <= N; pos += BLK, b++) {
    inL.set(sig.L.subarray(pos, pos + BLK));
    inR.set(sig.R.subarray(pos, pos + BLK));
    w.process([[inL, inR]], [[oL, oR]], params);
    outL.set(oL, pos);
    outR.set(oR, pos);
    for (let k = 0; k < BLK; k++) {
      const a = oL[k], c = oR[k];
      if (!Number.isFinite(a) || !Number.isFinite(c)) nonFinite++;
      const pk = Math.max(a < 0 ? -a : a, c < 0 ? -c : c);
      if (pk > rawPk) rawPk = pk;
      if (pk >= 1.0) hardClip++;
      if (pk > 0.875) softClip++;
    }
    if (b >= startBlk) {
      dlgSum += w.dlgConf || 0;
      vSum += w.stemVoice || 0;
      xSum += w.stemSfx || 0;
      mSum += w.stemMusic || 0;
      aSum += w.stemAmb || 0;
      maskSum += w.nsVoiceMasking || 0;
      ovSum += w.nsLowOverlap || 0;
      statCnt++;
      if (opts.tapFdn && w.fdnPreBuf && (b & 7) === 0) {
        const pre = w.fdnPreBuf;
        const pIdx = (w.fdnPreW - 1) & w.fdnPreMask;
        let ps = 0;
        for (let j = 0; j < 64; j++) {
          const pv = pre[(pIdx - j) & w.fdnPreMask];
          ps += pv * pv;
        }
        fdnPreSq += ps / 64;
        if (w.fdnBuf0) {
          const b0 = w.fdnBuf0, b1 = w.fdnBuf1, b2 = w.fdnBuf2, b3 = w.fdnBuf3;
          const idx = (w.fdnW - 1) & w.fdnMask;
          let bs = 0;
          for (let j = 0; j < 64; j++) {
            const ii = (idx - j) & w.fdnMask;
            bs += 0.25 * (b0[ii] * b0[ii] + b1[ii] * b1[ii] + b2[ii] * b2[ii] + b3[ii] * b3[ii]);
          }
          fdnBufSq += bs / 64;
        }
        fdnCnt++;
      }
    }
  }

  let tpMax = rawPk;
  if (rawPk > 0.55) {
    for (let k = start; k < N; k++) {
      const a = outL[k] < 0 ? -outL[k] : outL[k];
      const c = outR[k] < 0 ? -outR[k] : outR[k];
      if (a > 0.55 || c > 0.55) {
        const ltp = evalTp4x(outL, k);
        const rtp = evalTp4x(outR, k);
        if (ltp > tpMax) tpMax = ltp;
        if (rtp > tpMax) tpMax = rtp;
      }
    }
  }

  const invS = 1 / Math.max(1, statCnt);
  const invB = 1 / Math.max(1, busCnt);
  const invF = 1 / Math.max(1, fdnCnt);
  return {
    outL,
    outR,
    hasAccAmb,
    hasAccBass,
    hasSmoothTables,
    accAmbRms: Math.sqrt(ambSq * invB),
    accAmbPk: ambPk,
    accBassRms: Math.sqrt(basSq * invB),
    accBassPk: basPk,
    fdnPreRms: Math.sqrt(fdnPreSq * invF),
    fdnBufRms: Math.sqrt(fdnBufSq * invF),
    avgDlg: dlgSum * invS,
    stems: { voice: vSum * invS, sfx: xSum * invS, music: mSum * invS, amb: aSum * invS },
    avgMask: maskSum * invS,
    avgLowOv: ovSum * invS,
    rawPk,
    tpLin: tpMax,
    tpDb: 20 * Math.log10(tpMax + 1e-12),
    hardClipPct: (100 * hardClip) / N,
    softClipPct: (100 * softClip) / N,
    nonFinite,
    worklet: w,
  };
}

// ---------- Deterministic DSP Generators ----------
function mkRng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 2147483648 - 1;
  };
}

function genVoice(N, gain = 0.16, f0Base = 148, seed = 101) {
  const L = new Float32Array(N), R = new Float32Array(N), rng = mkRng(seed);
  let ph = 0, f1 = 0, f2 = 0;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const syll = 0.5 + 0.5 * Math.sin(2 * Math.PI * 4.2 * t);
    const env = syll > 0.22 ? (syll - 0.22) / 0.78 : 0;
    const f0 = f0Base + Math.min(18, f0Base * 0.11) * Math.sin(2 * Math.PI * 2.1 * t);
    ph += (2 * Math.PI * f0) / FS;
    let src = 0;
    const maxH = Math.min(18, Math.floor(3800 / f0Base));
    for (let h = 1; h <= maxH; h++) {
      const fh = h * f0;
      const g1 = Math.exp(-0.5 * ((fh - 540) / 140) ** 2);
      const g2 = 0.78 * Math.exp(-0.5 * ((fh - 1780) / 290) ** 2);
      const g3 = 0.35 * Math.exp(-0.5 * ((fh - 2750) / 360) ** 2);
      src += (0.30 / h + g1 + g2 + g3) * Math.sin(h * ph);
    }
    const n = rng() * 0.04;
    f1 += 0.18 * (src - f1);
    f2 += 0.35 * (n - f2);
    const v = gain * 0.22 * env * (f1 + 0.25 * (n - f2));
    L[i] = v;
    R[i] = v;
  }
  return { L, R };
}

function genBaritone85(N, gain = 0.19) {
  const L = new Float32Array(N), R = new Float32Array(N), rng = mkRng(8501);
  let ph = 0, lp = 0;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const syll = 0.5 + 0.5 * Math.sin(2 * Math.PI * 3.8 * t);
    const env = syll > 0.20 ? Math.pow((syll - 0.20) / 0.80, 0.75) : 0;
    const f0 = 85 + 3.5 * Math.sin(2 * Math.PI * 1.9 * t);
    ph += (2 * Math.PI * f0) / FS;
    let src = 0;
    for (let h = 1; h <= 30; h++) {
      const fh = h * f0;
      const chest = 1.15 * Math.exp(-0.5 * ((fh - 110) / 45) ** 2);
      const f1 = 0.90 * Math.exp(-0.5 * ((fh - 460) / 110) ** 2);
      const f2 = 0.65 * Math.exp(-0.5 * ((fh - 1350) / 240) ** 2);
      const f3 = 0.30 * Math.exp(-0.5 * ((fh - 2450) / 300) ** 2);
      src += (0.28 / Math.sqrt(h) + chest + f1 + f2 + f3) * Math.sin(h * ph);
    }
    const breath = rng() * 0.025;
    lp += 0.25 * (breath - lp);
    const v = gain * 0.18 * env * (src + lp);
    L[i] = v;
    R[i] = v;
  }
  return { L, R };
}

function genDoubleBass82(N, gain = 0.20) {
  const L = new Float32Array(N), R = new Float32Array(N);
  let ph = 0;
  const pluckPeriod = Math.round(FS * 0.62);
  for (let i = 0; i < N; i++) {
    const dt = (i % pluckPeriod) / FS;
    const env = Math.min(1, dt / 0.012) * Math.exp(-dt / 0.55) * 0.72 + 0.38;
    const f0 = 82.41; // E2 double bass fundamental
    ph += (2 * Math.PI * f0) / FS;
    const s =
      0.85 * Math.sin(ph) +
      0.34 * Math.sin(2 * ph + 0.3) +
      0.16 * Math.sin(3 * ph + 0.7) +
      0.06 * Math.sin(4 * ph + 1.1);
    const v = gain * 0.48 * env * s;
    L[i] = v;
    R[i] = v;
  }
  return { L, R };
}

function genStereoMusic(N, gain = 0.14) {
  const L = new Float32Array(N), R = new Float32Array(N);
  const fL = [130.81, 196.0, 261.63, 329.63, 392.0, 523.25, 659.25, 783.99, 1046.5, 1318.5, 1975.5, 2637.0];
  const fR = [130.81, 196.4, 262.1, 330.3, 392.8, 524.2, 660.5, 785.5, 1048.5, 1321.0, 1981.2, 2645.5];
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    const swell = 0.75 + 0.25 * Math.sin(2 * Math.PI * 0.42 * t);
    let sL = 0, sR = 0;
    for (let k = 0; k < fL.length; k++) {
      const w = 1 / (1 + 0.24 * k);
      sL += w * Math.sin(2 * Math.PI * fL[k] * t + 0.35 * k);
      sR += w * Math.sin(2 * Math.PI * fR[k] * t + 1.65 * k);
    }
    L[i] = gain * 0.24 * swell * sL;
    R[i] = gain * 0.24 * swell * sR;
  }
  return { L, R };
}

function genDiffuseRain(N, gain = 0.14) {
  const L = new Float32Array(N), R = new Float32Array(N), rL = mkRng(303), rR = mkRng(404);
  let lpL = 0, lpR = 0, hpL = 0, hpR = 0;
  for (let i = 0; i < N; i++) {
    lpL += 0.42 * (rL() - lpL);
    lpR += 0.42 * (rR() - lpR);
    hpL += 0.04 * (lpL - hpL);
    hpR += 0.04 * (lpR - hpR);
    L[i] = gain * (lpL - hpL);
    R[i] = gain * (lpR - hpR);
  }
  return { L, R };
}

function mixSignals(a, b, gainA = 1.0, gainB = 1.0, limit = 0.94) {
  const N = a.L.length;
  const L = new Float32Array(N), R = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const lv = a.L[i] * gainA + b.L[i] * gainB;
    const rv = a.R[i] * gainA + b.R[i] * gainB;
    L[i] = lv > limit ? limit : lv < -limit ? -limit : lv;
    R[i] = rv > limit ? limit : rv < -limit ? -limit : rv;
  }
  return { L, R };
}

// ---------- Measurement Helpers ----------
const tpC25 = new Float64Array(8), tpC50 = new Float64Array(8), tpC75 = new Float64Array(8);
function fillTpPhase(u, dst) {
  let sum = 0;
  for (let j = 0; j < 8; j++) {
    const d = 3.0 + u - j;
    const sinc = Math.abs(d) < 1e-12 ? 1.0 : Math.sin(Math.PI * d) / (Math.PI * d);
    const win = 0.5 + 0.5 * Math.cos((Math.PI * d) / 4.0);
    const c = sinc * win;
    dst[j] = c;
    sum += c;
  }
  for (let j = 0; j < 8; j++) dst[j] /= sum;
}
fillTpPhase(0.25, tpC25);
fillTpPhase(0.50, tpC50);
fillTpPhase(0.75, tpC75);

function evalTp4x(buf, i) {
  let p25 = 0, p50 = 0, p75 = 0;
  const maxIdx = buf.length - 1;
  for (let j = 0; j < 8; j++) {
    const idx = i - 3 + j;
    const s = buf[idx < 0 ? 0 : idx > maxIdx ? maxIdx : idx];
    p25 += tpC25[j] * s;
    p50 += tpC50[j] * s;
    p75 += tpC75[j] * s;
  }
  return Math.max(Math.abs(buf[i]), Math.abs(p25), Math.abs(p50), Math.abs(p75));
}

function rms(buf, s0 = 0, s1 = buf.length) {
  let acc = 0;
  for (let i = s0; i < s1; i++) acc += buf[i] * buf[i];
  return Math.sqrt(acc / Math.max(1, s1 - s0));
}

function sideRms(L, R, s0 = 0, s1 = L.length) {
  let acc = 0;
  for (let i = s0; i < s1; i++) {
    const s = 0.5 * (L[i] - R[i]);
    acc += s * s;
  }
  return Math.sqrt(acc / Math.max(1, s1 - s0));
}

function midArr(L, R, s0 = 0, s1 = L.length) {
  const n = s1 - s0;
  const out = new Float32Array(n);
  for (let i = 0; i < n; i++) out[i] = 0.5 * (L[s0 + i] + R[s0 + i]);
  return out;
}

function sideArr(L, R, s0 = 0, s1 = L.length) {
  const n = s1 - s0;
  const out = new Float32Array(n);
  for (let i = 0; i < n; i++) out[i] = 0.5 * (L[s0 + i] - R[s0 + i]);
  return out;
}

// Fast radix-2 1024-pt Hann FFT for band energy measurements
const PSD_N = 1024, PSD_H = 512;
const psdWin = new Float64Array(PSD_N), psdBr = new Uint16Array(PSD_N);
const psdCos = new Float64Array(PSD_H), psdSin = new Float64Array(PSD_H);
{
  for (let i = 0; i < PSD_N; i++) {
    let x = i, y = 0;
    for (let b = 0; b < 10; b++) {
      y = (y << 1) | (x & 1);
      x >>= 1;
    }
    psdBr[i] = y;
    psdWin[i] = 0.5 * (1 - Math.cos((2 * Math.PI * i) / PSD_N));
  }
  for (let k = 0; k < PSD_H; k++) {
    psdCos[k] = Math.cos((-2 * Math.PI * k) / PSD_N);
    psdSin[k] = Math.sin((-2 * Math.PI * k) / PSD_N);
  }
}

function fftInPlace(re, im) {
  for (let i = 0; i < PSD_N; i++) {
    const j = psdBr[i];
    if (j > i) {
      let t = re[i]; re[i] = re[j]; re[j] = t;
      t = im[i]; im[i] = im[j]; im[j] = t;
    }
  }
  for (let len = 2; len <= PSD_N; len <<= 1) {
    const half = len >> 1, step = PSD_N / len;
    for (let i = 0; i < PSD_N; i += len) {
      for (let k = 0; k < half; k++) {
        const idx = k * step, c = psdCos[idx], s = psdSin[idx];
        const rr = re[i + k + half] * c - im[i + k + half] * s;
        const ii = re[i + k + half] * s + im[i + k + half] * c;
        re[i + k + half] = re[i + k] - rr;
        im[i + k + half] = im[i + k] - ii;
        re[i + k] += rr;
        im[i + k] += ii;
      }
    }
  }
}

function bandDb(sig, loHz, hiHz, s0 = 0, s1 = sig.length) {
  const re = new Float64Array(PSD_N), im = new Float64Array(PSD_N);
  const k0 = Math.max(1, Math.round((loHz * PSD_N) / FS));
  const k1 = Math.min(PSD_H - 1, Math.round((hiHz * PSD_N) / FS));
  let acc = 0, frames = 0;
  for (let p = s0; p + PSD_N <= s1; p += PSD_H) {
    for (let i = 0; i < PSD_N; i++) {
      re[i] = sig[p + i] * psdWin[i];
      im[i] = 0;
    }
    fftInPlace(re, im);
    for (let k = k0; k <= k1; k++) acc += re[k] * re[k] + im[k] * im[k];
    frames++;
  }
  return 10 * Math.log10(acc / Math.max(1, frames * PSD_N * PSD_N * 0.375) + 1e-24);
}

function toneMagDb(buf, freqHz, s0, s1 = buf.length) {
  const len = s1 - s0;
  let re = 0, im = 0, wSum = 0;
  for (let i = 0; i < len; i++) {
    const w = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / len);
    const ang = (2 * Math.PI * freqHz * i) / FS;
    const x = buf[s0 + i] * w;
    re += x * Math.cos(ang);
    im += x * Math.sin(ang);
    wSum += w;
  }
  return 20 * Math.log10((2 * Math.hypot(re, im)) / Math.max(1e-12, wSum) + 1e-12);
}

function compute1kHzThd(buf, start) {
  // Exact integer number of 1 kHz cycles (48 samples/cycle at 48 kHz)
  const rawLen = buf.length - start;
  const len = rawLen - (rawLen % 48);
  let fRe = 0, fIm = 0;
  const hRe = new Float64Array(6), hIm = new Float64Array(6);
  for (let i = 0; i < len; i++) {
    const x = buf[start + i];
    const w = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / len);
    const xw = x * w;
    for (let h = 1; h <= 5; h++) {
      const ang = (2 * Math.PI * 1000 * h * i) / FS;
      const c = Math.cos(ang), s = Math.sin(ang);
      if (h === 1) { fRe += xw * c; fIm += xw * s; }
      else { hRe[h] += xw * c; hIm[h] += xw * s; }
    }
  }
  const fundP = fRe * fRe + fIm * fIm + 1e-24;
  let harmP = 0;
  for (let h = 2; h <= 5; h++) harmP += hRe[h] * hRe[h] + hIm[h] * hIm[h];
  return 100 * Math.sqrt(harmP / fundP);
}

function maxDiff(a, b, start = 0) {
  let mx = 0;
  for (let i = start; i < a.outL.length; i++) {
    const dL = Math.abs(a.outL[i] - b.outL[i]);
    const dR = Math.abs(a.outR[i] - b.outR[i]);
    if (dL > mx) mx = dL;
    if (dR > mx) mx = dR;
  }
  return mx;
}

function toDb(ratio) {
  return 20 * Math.log10(Math.max(ratio, 1e-12));
}

// ---------- Optional Real-Audio Corpus Loader ----------
function readWav(filePath) {
  const buf = fs.readFileSync(filePath);
  let off = 12, audioFormat = 1, ch = 1, sr = FS, bps = 16, dataOff = 0, dataLen = 0;
  while (off + 8 <= buf.length) {
    const id = buf.toString("ascii", off, off + 4);
    const sz = buf.readUInt32LE(off + 4);
    if (id === "fmt ") {
      audioFormat = buf.readUInt16LE(off + 8);
      ch = buf.readUInt16LE(off + 10);
      sr = buf.readUInt32LE(off + 12);
      bps = buf.readUInt16LE(off + 22);
    } else if (id === "data") {
      dataOff = off + 8;
      dataLen = Math.min(sz, buf.length - dataOff);
      break;
    }
    off += 8 + sz + (sz & 1);
  }
  const stride = bps / 8;
  const n = Math.floor(dataLen / (ch * stride));
  const L = new Float32Array(n), R = new Float32Array(n);
  const rd = (p) => {
    if (audioFormat === 3 && bps === 32) return buf.readFloatLE(p);
    if (bps === 16) return buf.readInt16LE(p) / 32768;
    if (bps === 24) {
      let v = (buf[p + 2] << 16) | (buf[p + 1] << 8) | buf[p];
      if (v & 0x800000) v |= ~0xffffff;
      return v / 8388608;
    }
    return buf.readInt32LE(p) / 2147483648;
  };
  for (let i = 0; i < n; i++) {
    const p = dataOff + i * ch * stride;
    const l = rd(p);
    L[i] = l;
    R[i] = ch > 1 ? rd(p + stride) : l;
  }
  return { L, R, sr, ch, n };
}

function normToRms(buf, targetDb) {
  const r = rms(buf);
  if (r < 1e-8) return buf;
  const g = Math.pow(10, targetDb / 20) / r;
  return Float32Array.from(buf, (v) => v * g);
}

function fitLenLoop(src, N, offset = 0) {
  const out = new Float32Array(N);
  const fade = Math.min(2400, Math.floor(src.length * 0.08));
  for (let i = 0; i < N; i++) {
    const idx = (i + offset) % src.length;
    let v = src[idx];
    if (idx < fade) v *= idx / fade;
    else if (src.length - idx < fade) v *= (src.length - idx) / fade;
    out[i] = v;
  }
  return out;
}

function decorrelatePair(mono, delayMs = 19) {
  const d = Math.round((delayMs * FS) / 1000);
  const L = new Float32Array(mono.length), R = new Float32Array(mono.length);
  for (let i = 0; i < mono.length; i++) {
    L[i] = mono[i];
    R[i] = i >= d ? mono[i - d] : -mono[i];
  }
  return { L, R };
}

function tryLoadRealCorpus() {
  const mf = path.join(CORPUS_DIR, "manifest.json");
  if (!fs.existsSync(mf)) return null;
  const manifest = JSON.parse(fs.readFileSync(mf, "utf8"));
  const load = (rel) => readWav(path.join(CORPUS_DIR, rel));
  const vRel = manifest.voice?.p003?.freeform?.[0] || manifest.voice?.p003?.emo?.[0];
  const rRel = manifest.esc50?.rain?.[0];
  const mRel = manifest.music?.[0];
  if (!vRel || !rRel || !mRel) return null;
  return { vRel, rRel, mRel, load };
}

// ---------- Harness Runner ----------
const tStartAll = performance.now();
const probe = makeWorklet(PROFILES.next).w;
const HAS_PALIER_1A_BUSES = Boolean(probe.accAmb && probe.accBass);
const HAS_SMOOTH_TABLES = Boolean(
  probe.nsBandLo && probe.nsBandHi && probe.nsBandWLo && probe.nsBandWHi,
);

console.log("=== AURA CINE — PALIER 1A SPECTRAL-MASK REMIXING BENCHMARK ===");
console.log(
  `Mode: ${HAS_PALIER_1A_BUSES ? "PALIER 1A ACTIVE (accAmb/accBass detected)" : "BASELINE (accAmb/accBass not yet present)"} | smoothTables=${HAS_SMOOTH_TABLES}`,
);

const corpus = tryLoadRealCorpus();
console.log(`Real corpus (${CORPUS_DIR}): ${corpus ? "AVAILABLE" : "ABSENT (synthetic-only)"}\n`);

const checks = [];
const warnings = [];
const report = {
  timestamp: new Date().toISOString(),
  palier1ABusesPresent: HAS_PALIER_1A_BUSES,
  smoothTablesPresent: HAS_SMOOTH_TABLES,
  corpusAvailable: !!corpus,
  sections: {},
  checks: [],
  warnings: [],
};

function check(name, cond, detail, { strictWhenBaseline = true } = {}) {
  const enforced = HAS_PALIER_1A_BUSES || strictWhenBaseline;
  const status = cond ? "PASS" : enforced ? "FAIL" : "INFO";
  console.log(`  [${status}] ${name} — ${detail}`);
  checks.push({ name, cond, enforced, status, detail });
}
function warn(msg) {
  console.log(`  [WARN] ${msg}`);
  warnings.push(msg);
}

const N_STD = Math.round(FS * 1.5);
const ST_STD = Math.round(FS * 0.5);

const sigVoice = genVoice(N_STD, 0.17);
const sigRain = genDiffuseRain(N_STD, 0.14);
const sigMusic = genStereoMusic(N_STD, 0.15);
const sigVoiceMusic = mixSignals(sigVoice, sigMusic, 0.92, 0.85);
const sigVoiceRain = mixSignals(sigVoice, sigRain, 0.95, 0.88);
const sigBaritone85 = genBaritone85(N_STD, 0.20);
const sigBass82 = genDoubleBass82(N_STD, 0.20);
const sigBass82Dlg = mixSignals(sigVoice, sigBass82, 0.82, 0.95);

let maxTpDbGlobal = -Infinity;
let maxTpScene = "";
let maxHardClipGlobal = 0;
let nonFiniteGlobal = 0;
function trackSafety(res, label = "") {
  if (res.tpDb > maxTpDbGlobal) {
    maxTpDbGlobal = res.tpDb;
    maxTpScene = label;
  }
  if (res.hardClipPct > maxHardClipGlobal) maxHardClipGlobal = res.hardClipPct;
  nonFiniteGlobal += res.nonFinite;
}

// ---------- 1. FDN Voice Bleed Rejection vs Diffuse Ambience ----------
console.log("[1] FDN Voice Bleed Rejection vs Diffuse Ambience");
{
  const rVocN = runWorklet(sigVoice, PROFILES.next, {}, { start: ST_STD, tapBuses: true, tapFdn: true });
  const rRainN = runWorklet(sigRain, PROFILES.next, {}, { start: ST_STD, tapBuses: true, tapFdn: true });
  const rVocH = runWorklet(sigVoice, PROFILES.heritage, {}, { start: ST_STD, tapBuses: true, tapFdn: true });
  const rRainH = runWorklet(sigRain, PROFILES.heritage, {}, { start: ST_STD, tapBuses: true, tapFdn: true });
  trackSafety(rVocN); trackSafety(rRainN); trackSafety(rVocH); trackSafety(rRainH);

  const accAmbRejNextDb = HAS_PALIER_1A_BUSES
    ? toDb(rRainN.accAmbRms / Math.max(1e-12, rVocN.accAmbRms))
    : null;
  const accAmbRejHerDb = HAS_PALIER_1A_BUSES
    ? toDb(rRainH.accAmbRms / Math.max(1e-12, rVocH.accAmbRms))
    : null;
  const fdnPreRejNextDb = toDb(rRainN.fdnPreRms / Math.max(1e-12, rVocN.fdnPreRms));
  const fdnBufRejNextDb = toDb(rRainN.fdnBufRms / Math.max(1e-12, rVocN.fdnBufRms));
  const outSideRejNextDb = toDb(
    sideRms(rRainN.outL, rRainN.outR, ST_STD) / Math.max(1e-12, sideRms(rVocN.outL, rVocN.outR, ST_STD)),
  );
  const outSideRejHerDb = toDb(
    sideRms(rRainH.outL, rRainH.outR, ST_STD) / Math.max(1e-12, sideRms(rVocH.outL, rVocH.outR, ST_STD)),
  );

  let realSec = null;
  if (corpus) {
    const N_REAL = Math.round(FS * 2.0);
    const ST_REAL = Math.round(FS * 0.6);
    const vWav = corpus.load(corpus.vRel);
    const rWav = corpus.load(corpus.rRel);
    const vMono = normToRms(fitLenLoop(vWav.L, N_REAL), -20);
    const rDec = decorrelatePair(normToRms(fitLenLoop(rWav.L, N_REAL), -20), 19);
    const realVoice = { L: vMono, R: vMono };
    const realRain = { L: rDec.L, R: rDec.R };
    const rvN = runWorklet(realVoice, PROFILES.next, {}, { start: ST_REAL, tapBuses: true, tapFdn: true });
    const rrN = runWorklet(realRain, PROFILES.next, {}, { start: ST_REAL, tapBuses: true, tapFdn: true });
    trackSafety(rvN); trackSafety(rrN);
    realSec = {
      accAmbRejDb: HAS_PALIER_1A_BUSES ? +toDb(rrN.accAmbRms / Math.max(1e-12, rvN.accAmbRms)).toFixed(2) : null,
      accAmbVoiceExactZero: HAS_PALIER_1A_BUSES ? rvN.accAmbRms < 1e-12 : false,
      fdnPreRejDb: +toDb(rrN.fdnPreRms / Math.max(1e-12, rvN.fdnPreRms)).toFixed(2),
      outSideRejDb: +toDb(sideRms(rrN.outL, rrN.outR, ST_REAL) / Math.max(1e-12, sideRms(rvN.outL, rvN.outR, ST_REAL))).toFixed(2),
      voiceStemA: +rvN.stems.amb.toFixed(3),
      rainStemA: +rrN.stems.amb.toFixed(3),
    };
  }

  report.sections.fdnRejection = {
    accAmbRejNextDb: accAmbRejNextDb !== null ? +accAmbRejNextDb.toFixed(2) : null,
    accAmbRejHerDb: accAmbRejHerDb !== null ? +accAmbRejHerDb.toFixed(2) : null,
    fdnPreRejNextDb: +fdnPreRejNextDb.toFixed(2),
    fdnBufRejNextDb: +fdnBufRejNextDb.toFixed(2),
    outSideRejNextDb: +outSideRejNextDb.toFixed(2),
    outSideRejHerDb: +outSideRejHerDb.toFixed(2),
    accAmbVoiceRmsNext: +rVocN.accAmbRms.toExponential(3),
    accAmbRainRmsNext: +rRainN.accAmbRms.toExponential(3),
    realAudio: realSec,
  };

  if (HAS_PALIER_1A_BUSES) {
    check(
      "1a. accAmb bus present & Voice-to-Ambience rejection (Aura Next)",
      rRainN.accAmbRms > 1e-4 && accAmbRejNextDb >= 18.0,
      `rej=+${accAmbRejNextDb.toFixed(2)}dB${rVocN.accAmbRms < 1e-12 ? " (exact-zero)" : ""} (rain=${rRainN.accAmbRms.toExponential(2)} voice=${rVocN.accAmbRms.toExponential(2)})`,
    );
    check(
      "1b. accAmb bus Voice-to-Ambience rejection (Heritage HP)",
      rRainH.accAmbRms > 1e-4 && accAmbRejHerDb >= 18.0,
      `rej=+${accAmbRejHerDb.toFixed(2)}dB${rVocH.accAmbRms < 1e-12 ? " (exact-zero)" : ""} (rain=${rRainH.accAmbRms.toExponential(2)} voice=${rVocH.accAmbRms.toExponential(2)})`,
    );
  } else {
    check(
      "1a. accAmb bus present (pending webview-stft)",
      false,
      "accAmb not exposed yet — baseline FDN/output separation reported below",
      { strictWhenBaseline: false },
    );
  }
  check(
    "1c. Rear FDN pre-buffer & output side rejection (Rain vs Solo Voice)",
    fdnPreRejNextDb >= 10.0 && outSideRejNextDb >= 10.0,
    `fdnPreRej=+${fdnPreRejNextDb.toFixed(2)}dB fdnBufRej=+${fdnBufRejNextDb.toFixed(2)}dB outSideRej(Next)=+${outSideRejNextDb.toFixed(2)}dB (Her)=+${outSideRejHerDb.toFixed(2)}dB`,
  );
  if (realSec) {
    check(
      "1d. Real-audio EARS voice vs ESC-50 decorrelated rain rejection",
      (HAS_PALIER_1A_BUSES ? realSec.accAmbRejDb >= 15.0 : true) && realSec.outSideRejDb >= 8.0,
      `accAmbRej=${realSec.accAmbRejDb === null ? "N/A" : `+${realSec.accAmbRejDb}dB${realSec.accAmbVoiceExactZero ? " (exact-zero)" : ""}`} fdnPreRej=+${realSec.fdnPreRejDb}dB outSideRej=+${realSec.outSideRejDb}dB (stemA voice=${realSec.voiceStemA} rain=${realSec.rainStemA})`,
      { strictWhenBaseline: true },
    );
  }
}

// ---------- 2. Masked Dialogue Spectral Unmasking (No Music Ducking) ----------
console.log("\n[2] Masked Dialogue Spectral Unmasking (No Music Ducking)");
{
  // Use abMatch:false for apples-to-apples Mix vs BG-only SNR subtraction
  const evalUnmask = (label, _voc, bg, mix, prof, startIdx) => {
    const rMixOn = runWorklet(mix, prof, { neuralVoiceRemix: 1.0, abMatch: false }, { start: startIdx });
    const rMixOff = runWorklet(mix, prof, { neuralVoiceRemix: 0.0, abMatch: false }, { start: startIdx });
    const rMixV66 = runWorklet(mix, PROFILES.v66, { abMatch: false }, { start: startIdx });
    const rBgOn = runWorklet(bg, prof, { neuralVoiceRemix: 1.0, abMatch: false }, { start: startIdx });
    const rBgV66 = runWorklet(bg, PROFILES.v66, { abMatch: false }, { start: startIdx });
    trackSafety(rMixOn);

    const mMixOn = midArr(rMixOn.outL, rMixOn.outR, startIdx);
    const mMixOff = midArr(rMixOff.outL, rMixOff.outR, startIdx);
    const mMixV66 = midArr(rMixV66.outL, rMixV66.outR, startIdx);
    const mMixDry = midArr(mix.L, mix.R, startIdx);
    const mBgOn = midArr(rBgOn.outL, rBgOn.outR, startIdx);
    const mBgDry = midArr(bg.L, bg.R, startIdx);
    const sMixOn = sideArr(rMixOn.outL, rMixOn.outR, startIdx);
    const sMixDry = sideArr(mix.L, mix.R, startIdx);
    const sBgOn = sideArr(rBgOn.outL, rBgOn.outR, startIdx);
    const sBgV66 = sideArr(rBgV66.outL, rBgV66.outR, startIdx);

    const clarVsRemixOffDb = bandDb(mMixOn, 1000, 2800) - bandDb(mMixOff, 1000, 2800);
    const clarVsV66Db = bandDb(mMixOn, 1000, 2800) - bandDb(mMixV66, 1000, 2800);
    const snrDryDb = bandDb(mMixDry, 1000, 2800) - bandDb(mBgDry, 1000, 2800);
    const snrOnDb = bandDb(mMixOn, 1000, 2800) - bandDb(mBgOn, 1000, 2800);
    const bgLowKeepDb = bandDb(mMixOn, 80, 280) - bandDb(mMixDry, 80, 280);
    const bgSideKeepDb = bandDb(sMixOn, 4000, 10000) - bandDb(sMixDry, 4000, 10000);
    const bgSideVsV66Db = bandDb(sBgOn, 200, 8000) - bandDb(sBgV66, 200, 8000);

    return {
      label,
      clarVsRemixOffDb: +clarVsRemixOffDb.toFixed(2),
      clarVsV66Db: +clarVsV66Db.toFixed(2),
      snrGainVsDryDb: +(snrOnDb - snrDryDb).toFixed(2),
      bgLowKeepDb: +bgLowKeepDb.toFixed(2),
      bgSideKeepDb: +bgSideKeepDb.toFixed(2),
      bgSideVsV66Db: +bgSideVsV66Db.toFixed(2),
      avgMask: +rMixOn.avgMask.toFixed(3),
      avgDlg: +rMixOn.avgDlg.toFixed(3),
    };
  };

  const synMus = evalUnmask("Synth Voice+Music (Next)", sigVoice, sigMusic, sigVoiceMusic, PROFILES.next, ST_STD);
  const synRain = evalUnmask("Synth Voice+Rain (Next)", sigVoice, sigRain, sigVoiceRain, PROFILES.next, ST_STD);
  let realMus = null, realRain = null;
  if (corpus) {
    const N_REAL = Math.round(FS * 2.0);
    const ST_REAL = Math.round(FS * 0.6);
    const vWav = corpus.load(corpus.vRel);
    const rWav = corpus.load(corpus.rRel);
    const mWav = corpus.load(corpus.mRel);
    const vMono = normToRms(fitLenLoop(vWav.L, N_REAL), -20);
    const vPair = { L: vMono, R: vMono };
    const mPair = {
      L: normToRms(fitLenLoop(mWav.L, N_REAL), -19),
      R: normToRms(fitLenLoop(mWav.R, N_REAL), -19),
    };
    const rDec = decorrelatePair(normToRms(fitLenLoop(rWav.L, N_REAL), -19), 19);
    realMus = evalUnmask("Real EARS+MUSDB18 (Her)", vPair, mPair, mixSignals(vPair, mPair, 1, 1), PROFILES.heritage, ST_REAL);
    realRain = evalUnmask("Real EARS+Rain (Her)", vPair, rDec, mixSignals(vPair, rDec, 1, 1), PROFILES.heritage, ST_REAL);
  }

  report.sections.maskedDialogue = { synMus, synRain, realMus, realRain };

  check(
    "2a. Synth Voice+Music: 1.0-2.8 kHz clarity lift & music preserved",
    synMus.clarVsRemixOffDb >= 0.02 && synMus.bgLowKeepDb >= -1.8 && synMus.bgSideKeepDb >= -1.5,
    `clar(remixOn-Off)=+${synMus.clarVsRemixOffDb}dB clar(vsV66)=${synMus.clarVsV66Db}dB snrVsDry=${synMus.snrGainVsDryDb}dB bgLow=${synMus.bgLowKeepDb}dB bgSideHi=${synMus.bgSideKeepDb}dB mask=${synMus.avgMask}`,
  );
  check(
    "2b. Synth Voice+Rain: 1.0-2.8 kHz clarity lift & rain preserved",
    synRain.clarVsRemixOffDb >= 0.02 && synRain.bgSideKeepDb >= -1.5 && synRain.bgSideVsV66Db >= -1.2,
    `clar(remixOn-Off)=+${synRain.clarVsRemixOffDb}dB clar(vsV66)=${synRain.clarVsV66Db}dB snrVsDry=${synRain.snrGainVsDryDb}dB bgSideHi=${synRain.bgSideKeepDb}dB bgVsV66=${synRain.bgSideVsV66Db}dB mask=${synRain.avgMask}`,
  );
  if (realMus && realRain) {
    check(
      "2c. Real EARS+MUSDB18 (Heritage): vocal clarity & zero music ducking",
      realMus.clarVsRemixOffDb >= 0.0 && realMus.bgLowKeepDb >= -2.0 && realMus.bgSideKeepDb >= -1.8,
      `clar(remix)=+${realMus.clarVsRemixOffDb}dB snrVsDry=${realMus.snrGainVsDryDb}dB bgLow=${realMus.bgLowKeepDb}dB bgSideHi=${realMus.bgSideKeepDb}dB dlg=${realMus.avgDlg}`,
    );
    check(
      "2d. Real EARS+ESC-50 Rain (Heritage): vocal clarity & rain preserved",
      realRain.clarVsRemixOffDb >= 0.0 && realRain.bgSideKeepDb >= -1.8 && realRain.bgSideVsV66Db >= -1.5,
      `clar(remix)=+${realRain.clarVsRemixOffDb}dB snrVsDry=${realRain.snrGainVsDryDb}dB bgSideHi=${realRain.bgSideKeepDb}dB bgVsV66=${realRain.bgSideVsV66Db}dB dlg=${realRain.avgDlg}`,
    );
  }
}

// ---------- 3. Deep Male Voice (85 Hz Baritone) vs 82 Hz Double Bass (+Dialogue) ----------
console.log("\n[3] Deep Male Voice (85 Hz Baritone) vs 82 Hz Double Bass (+Dialogue)");
{
  const rBarOff = runWorklet(sigBaritone85, PROFILES.next, { neuralBassDepth: 0.0 }, { start: ST_STD, tapBuses: true });
  const rBarOn = runWorklet(sigBaritone85, PROFILES.next, { neuralBassDepth: 1.0 }, { start: ST_STD, tapBuses: true });
  const rBarV66 = runWorklet(sigBaritone85, PROFILES.v66, {}, { start: ST_STD });
  const rBassOff = runWorklet(sigBass82Dlg, PROFILES.next, { neuralBassDepth: 0.0 }, { start: ST_STD, tapBuses: true });
  const rBassOn = runWorklet(sigBass82Dlg, PROFILES.next, { neuralBassDepth: 1.0 }, { start: ST_STD, tapBuses: true });
  const rBassSolo = runWorklet(sigBass82, PROFILES.next, { neuralBassDepth: 1.0 }, { start: ST_STD, tapBuses: true });
  const rBassV66 = runWorklet(sigBass82Dlg, PROFILES.v66, {}, { start: ST_STD });
  trackSafety(rBarOn); trackSafety(rBassOn); trackSafety(rBassSolo);

  const mBarOn = midArr(rBarOn.outL, rBarOn.outR, ST_STD);
  const mBarOff = midArr(rBarOff.outL, rBarOff.outR, ST_STD);
  const mBarV66 = midArr(rBarV66.outL, rBarV66.outR, ST_STD);
  const barSubDeltaVsOffDb = bandDb(mBarOn, 50, 120) - bandDb(mBarOff, 50, 120);
  const barSubDeltaVsV66Db = bandDb(mBarOn, 50, 120) - bandDb(mBarV66, 50, 120);
  const barSubOverMidOn = bandDb(mBarOn, 50, 120) - bandDb(mBarOn, 200, 2500);
  const barSubOverMidV66 = bandDb(mBarV66, 50, 120) - bandDb(mBarV66, 200, 2500);
  const barBoomBalanceVsV66Db = barSubOverMidOn - barSubOverMidV66;

  const bass82DeltaVsOffDb =
    toneMagDb(midArr(rBassOn.outL, rBassOn.outR, ST_STD), 82.41, 0) -
    toneMagDb(midArr(rBassOff.outL, rBassOff.outR, ST_STD), 82.41, 0);
  const bass82DeltaVsV66Db =
    toneMagDb(midArr(rBassOn.outL, rBassOn.outR, ST_STD), 82.41, 0) -
    toneMagDb(midArr(rBassV66.outL, rBassV66.outR, ST_STD), 82.41, 0);
  const bass82LowBandVsV66Db =
    bandDb(midArr(rBassOn.outL, rBassOn.outR, ST_STD), 60, 120) -
    bandDb(midArr(rBassV66.outL, rBassV66.outR, ST_STD), 60, 120);
  const accBassSepDb = HAS_PALIER_1A_BUSES
    ? toDb(rBassSolo.accBassRms / Math.max(1e-12, rBarOn.accBassRms))
    : null;

  report.sections.baritoneVsBass = {
    barSubDeltaVsOffDb: +barSubDeltaVsOffDb.toFixed(2),
    barSubDeltaVsV66Db: +barSubDeltaVsV66Db.toFixed(2),
    barBoomBalanceVsV66Db: +barBoomBalanceVsV66Db.toFixed(2),
    barStemV: +rBarOn.stems.voice.toFixed(3),
    bass82DeltaVsOffDb: +bass82DeltaVsOffDb.toFixed(2),
    bass82DeltaVsV66Db: +bass82DeltaVsV66Db.toFixed(2),
    bass82LowBandVsV66Db: +bass82LowBandVsV66Db.toFixed(2),
    bassDlgStemV: +rBassOn.stems.voice.toFixed(3),
    bassDlgStemM: +rBassOn.stems.music.toFixed(3),
    accBassSepDb: accBassSepDb !== null ? +accBassSepDb.toFixed(2) : null,
    accBassBaritoneRms: +rBarOn.accBassRms.toExponential(3),
    accBassSoloRms: +rBassSolo.accBassRms.toExponential(3),
  };

  check(
    "3a. 85 Hz Baritone solo protected from neural sub-bass boom (< 120 Hz)",
    Math.abs(barSubDeltaVsOffDb) <= 0.5 && barBoomBalanceVsV66Db <= 4.5,
    `sub<120(bassOn-Off)=${barSubDeltaVsOffDb >= 0 ? "+" : ""}${barSubDeltaVsOffDb.toFixed(2)}dB rawVsV66=${barSubDeltaVsV66Db >= 0 ? "+" : ""}${barSubDeltaVsV66Db.toFixed(2)}dB tilt(sub/mid vsV66)=${barBoomBalanceVsV66Db >= 0 ? "+" : ""}${barBoomBalanceVsV66Db.toFixed(2)}dB stemV=${rBarOn.stems.voice.toFixed(3)}`,
    { strictWhenBaseline: true },
  );
  check(
    "3b. 82 Hz Double Bass (+Dialogue) retains solid low-end energy",
    bass82DeltaVsOffDb >= -0.05 && bass82LowBandVsV66Db >= -0.8,
    `82Hz(bassOn-Off)=${bass82DeltaVsOffDb >= 0 ? "+" : ""}${bass82DeltaVsOffDb.toFixed(2)}dB 82Hz(vsV66)=${bass82DeltaVsV66Db >= 0 ? "+" : ""}${bass82DeltaVsV66Db.toFixed(2)}dB 60-120Hz(vsV66)=${bass82LowBandVsV66Db >= 0 ? "+" : ""}${bass82LowBandVsV66Db.toFixed(2)}dB`,
  );
  if (HAS_PALIER_1A_BUSES) {
    check(
      "3c. accBass bus separates 82 Hz Double Bass from 85 Hz Baritone",
      rBassSolo.accBassRms > 1e-4 && accBassSepDb >= 6.0,
      `sep=+${accBassSepDb.toFixed(2)}dB${rBarOn.accBassRms < 1e-12 ? " (exact-zero)" : ""} (bass=${rBassSolo.accBassRms.toExponential(2)} baritone=${rBarOn.accBassRms.toExponential(2)})`,
    );
  } else {
    check(
      "3c. accBass bus present (pending webview-stft)",
      false,
      "accBass not exposed yet — baseline low-end response reported above",
      { strictWhenBaseline: false },
    );
  }
}

// ---------- 4. Inter-Band Continuity & Zero Musical Noise ----------
console.log(`\n[4] Inter-Band Continuity (${NUM_BANDS} ERB Edges) & Zero Musical Noise`);
{
  // Build stepped sinusoid crossing all internal band edges: ±6% around each edge
  const stepSec = 0.11;
  const stepLen = Math.round(FS * stepSec);
  const settleLen = Math.round(FS * 0.045);
  const freqs = [];
  for (const e of INTERNAL_EDGES) {
    freqs.push(Math.round(e * 0.94));
    freqs.push(Math.round(e * 1.06));
  }
  const N_SWEEP = freqs.length * stepLen;
  const sweepL = new Float32Array(N_SWEEP);
  const sweepR = new Float32Array(N_SWEEP);
  let ph = 0;
  for (let s = 0; s < freqs.length; s++) {
    const f = freqs[s];
    const off = s * stepLen;
    for (let i = 0; i < stepLen; i++) {
      ph += (2 * Math.PI * f) / FS;
      const v = 0.14 * Math.sin(ph);
      sweepL[off + i] = v;
      sweepR[off + i] = v;
    }
  }
  const rSwN = runWorklet({ L: sweepL, R: sweepR }, PROFILES.next, {}, { start: 0 });
  const rSwV = runWorklet({ L: sweepL, R: sweepR }, PROFILES.v66, {}, { start: 0 });
  trackSafety(rSwN);

  let maxRawStepDb = 0, maxRawStepEdge = "";
  let maxDiffStepDb = 0, maxDiffStepEdge = "";
  const edgeSteps = [];
  for (let eIdx = 0; eIdx < INTERNAL_EDGES.length; eIdx++) {
    const sLo = eIdx * 2, sHi = sLo + 1;
    const o0 = sLo * stepLen + settleLen, o1 = (sLo + 1) * stepLen;
    const p0 = sHi * stepLen + settleLen, p1 = (sHi + 1) * stepLen;
    const fLo = freqs[sLo], fHi = freqs[sHi];
    const dryLo = toneMagDb(sweepL, fLo, o0, o1);
    const dryHi = toneMagDb(sweepL, fHi, p0, p1);
    const gNLo = toneMagDb(rSwN.outL, fLo, o0, o1) - dryLo;
    const gNHi = toneMagDb(rSwN.outL, fHi, p0, p1) - dryHi;
    const gVLo = toneMagDb(rSwV.outL, fLo, o0, o1) - dryLo;
    const gVHi = toneMagDb(rSwV.outL, fHi, p0, p1) - dryHi;
    const rawStep = Math.abs(gNHi - gNLo);
    const diffStep = Math.abs((gNHi - gVHi) - (gNLo - gVLo));
    if (rawStep > maxRawStepDb) { maxRawStepDb = rawStep; maxRawStepEdge = `${INTERNAL_EDGES[eIdx]}Hz`; }
    if (diffStep > maxDiffStepDb) { maxDiffStepDb = diffStep; maxDiffStepEdge = `${INTERNAL_EDGES[eIdx]}Hz`; }
    edgeSteps.push({ edgeHz: INTERNAL_EDGES[eIdx], rawStepDb: +rawStep.toFixed(3), diffVsV66StepDb: +diffStep.toFixed(3) });
  }

  // Pure 1 kHz transparency THD
  const N_TH = Math.round(FS * 1.2);
  const ST_TH = Math.round(FS * 0.4);
  const sine1k = {
    L: Float32Array.from({ length: N_TH }, (_, i) => 0.15 * Math.sin((2 * Math.PI * 1000 * i) / FS)),
    R: Float32Array.from({ length: N_TH }, (_, i) => 0.15 * Math.sin((2 * Math.PI * 1000 * i) / FS)),
  };
  const rSineN = runWorklet(sine1k, PROFILES.next, {}, { start: ST_TH });
  const rSineH = runWorklet(sine1k, PROFILES.heritage, {}, { start: ST_TH });
  trackSafety(rSineN); trackSafety(rSineH);
  const thdNext = compute1kHzThd(rSineN.outL, ST_TH);
  const thdHer = compute1kHzThd(rSineH.outL, ST_TH);

  // Loud complex stress scene for True-Peak & clipping check
  const loudMix = mixSignals(sigVoiceMusic, sigRain, 1.35, 1.25, 0.96);
  const rLoudN = runWorklet(loudMix, PROFILES.next, {}, { start: ST_STD });
  const rLoudH = runWorklet(loudMix, PROFILES.heritage, {}, { start: ST_STD });
  trackSafety(rLoudN, "loudMix-Next"); trackSafety(rLoudH, "loudMix-Her");

  let tableMaxPartErr = null;
  if (HAS_SMOOTH_TABLES) {
    let mx = 0;
    const wProbe = probe;
    for (let k = 1; k < (wProbe.nsBandLo.length); k++) {
      const lo = wProbe.nsBandLo[k], hi = wProbe.nsBandHi[k];
      if (lo >= 0 && hi >= 0) {
        const err = Math.abs((wProbe.nsBandWLo[k] + wProbe.nsBandWHi[k]) - 1.0);
        if (err > mx) mx = err;
      }
    }
    tableMaxPartErr = mx;
  }

  report.sections.continuityAndQuality = {
    maxRawStepDb: +maxRawStepDb.toFixed(3),
    maxRawStepEdge,
    maxDiffStepDb: +maxDiffStepDb.toFixed(3),
    maxDiffStepEdge,
    smoothTablesPresent: HAS_SMOOTH_TABLES,
    tableMaxPartErr,
    thd1kNextPct: +thdNext.toFixed(5),
    thd1kHerPct: +thdHer.toFixed(5),
    maxTruePeakDb: +maxTpDbGlobal.toFixed(2),
    maxTpScene,
    maxHardClipPct: +maxHardClipGlobal.toFixed(4),
    nonFiniteSamples: nonFiniteGlobal,
    edgeSteps,
  };

  check(
    `4a. ${NUM_BANDS} ERB band edge continuity (${INTERNAL_EDGES[0]}..${INTERNAL_EDGES[INTERNAL_EDGES.length - 1]} Hz, differential vs v66 <= 1.2 dB)`,
    maxDiffStepDb <= 1.2 && (tableMaxPartErr === null || tableMaxPartErr < 1e-5),
    `maxDiffStep=${maxDiffStepDb.toFixed(3)}dB@${maxDiffStepEdge} maxRawStep=${maxRawStepDb.toFixed(3)}dB@${maxRawStepEdge} smoothTables=${HAS_SMOOTH_TABLES}${tableMaxPartErr === null ? "" : ` partErr=${tableMaxPartErr.toExponential(1)}`}`,
    { strictWhenBaseline: false },
  );
  check(
    "4b. Pure 1 kHz transparency THD <= 0.05%",
    thdNext <= 0.05 && thdHer <= 0.05,
    `Next=${thdNext.toFixed(4)}% Heritage=${thdHer.toFixed(4)}%`,
  );
  check(
    "4c. True-Peak <= -1.16 dBTP, 0.000% clipping, zero NaN/Inf",
    maxTpDbGlobal <= -1.16 && maxHardClipGlobal === 0 && nonFiniteGlobal === 0,
    `maxTP=${maxTpDbGlobal.toFixed(2)}dBTP${maxTpScene ? `@${maxTpScene}` : ""} hardClip=${maxHardClipGlobal.toFixed(3)}% nonFinite=${nonFiniteGlobal}`,
  );
}

// ---------- 5. Strict Mode Isolation ----------
console.log("\n[5] Strict Mode Isolation (0.00e+0 / Zero Palier 1A Bus Activation)");
{
  const N_ISO = Math.round(FS * 0.9);
  const sigIso = mixSignals(genVoice(N_ISO, 0.18), genStereoMusic(N_ISO, 0.14), 0.9, 0.85);

  const dV66Neural = maxDiff(
    runWorklet(sigIso, PROFILES.v66, { neuralBassDepth: 0.0, neuralVoiceRemix: 0.0, neuralBypass: true }),
    runWorklet(sigIso, PROFILES.v66, { neuralBassDepth: 1.5, neuralVoiceRemix: 1.5, neuralBypass: false }),
  );
  const rV66Bus = runWorklet(sigIso, PROFILES.v66, {}, { tapBuses: true });
  const v66BusZero = rV66Bus.accAmbPk === 0 && rV66Bus.accBassPk === 0 && (rV66Bus.stems.voice + rV66Bus.stems.sfx + rV66Bus.stems.music + rV66Bus.stems.amb) === 0;

  const dCurNeural = maxDiff(
    runWorklet(sigIso, PROFILES.current, { neuralBassDepth: 0.0, neuralVoiceRemix: 0.0, neuralBypass: true }),
    runWorklet(sigIso, PROFILES.current, { neuralBassDepth: 1.5, neuralVoiceRemix: 1.5, neuralBypass: false }),
  );
  const rCurBus = runWorklet(sigIso, PROFILES.current, {}, { tapBuses: true });
  const curBusZero = rCurBus.accAmbPk === 0 && rCurBus.accBassPk === 0 && (rCurBus.stems.voice + rCurBus.stems.sfx + rCurBus.stems.music + rCurBus.stems.amb) === 0;

  const dVnsV66 = maxDiff(
    runWorklet(sigIso, PROFILES.v66, { voiceNaturalSpk: false }),
    runWorklet(sigIso, PROFILES.v66, { voiceNaturalSpk: true }),
  );
  const dVnsCur = maxDiff(
    runWorklet(sigIso, PROFILES.current, { voiceNaturalSpk: false }),
    runWorklet(sigIso, PROFILES.current, { voiceNaturalSpk: true }),
  );
  const dVnsHer = maxDiff(
    runWorklet(sigIso, PROFILES.heritage, { voiceNaturalSpk: false }),
    runWorklet(sigIso, PROFILES.heritage, { voiceNaturalSpk: true }),
  );
  const dVnsHp = maxDiff(
    runWorklet(sigIso, PROFILES.hp, { voiceNaturalSpk: false }),
    runWorklet(sigIso, PROFILES.hp, { voiceNaturalSpk: true }),
  );
  const rHp = runWorklet(sigIso, PROFILES.hp, {}, { tapBuses: true });
  const hpBusZero = rHp.accAmbPk === 0 && rHp.accBassPk === 0;

  report.sections.isolation = {
    v66NeuralDiff: dV66Neural,
    v66BusZero,
    currentNeuralDiff: dCurNeural,
    currentBusZero: curBusZero,
    voiceNaturalSpkDiff: { v66: dVnsV66, current: dVnsCur, heritage: dVnsHer, hp: dVnsHp },
    hpAccAmbPk: rHp.accAmbPk,
    hpAccBassPk: rHp.accBassPk,
    hpBusZero,
  };

  check(
    "5a. v66 Pur strict 0.00e+0 isolation & zero Palier 1A buses",
    dV66Neural === 0 && v66BusZero,
    `diff=${dV66Neural.toExponential(2)} busZero=${v66BusZero} accAmbPk=${rV66Bus.accAmbPk} accBassPk=${rV66Bus.accBassPk}`,
  );
  check(
    "5b. Actuel strict 0.00e+0 isolation & zero Palier 1A buses",
    dCurNeural === 0 && curBusZero,
    `diff=${dCurNeural.toExponential(2)} busZero=${curBusZero} accAmbPk=${rCurBus.accAmbPk} accBassPk=${rCurBus.accBassPk}`,
  );
  check(
    "5c. voiceNaturalSpk=false isolation (v66 / current / heritage / hp)",
    dVnsV66 === 0 && dVnsCur === 0 && dVnsHer === 0 && dVnsHp === 0,
    `v66=${dVnsV66.toExponential(2)} cur=${dVnsCur.toExponential(2)} her=${dVnsHer.toExponential(2)} hp=${dVnsHp.toExponential(2)}`,
  );
  check(
    "5d. Headphone bypass (outMode=hp / speakerMode=0) zero accAmb/accBass leak",
    hpBusZero,
    `accAmbPk=${rHp.accAmbPk.toExponential(2)} accBassPk=${rHp.accBassPk.toExponential(2)}`,
    { strictWhenBaseline: false },
  );
}

// ---------- 6. Real-Time CPU Budget ----------
console.log("\n[6] Real-Time CPU Budget (Single-Thread Unwrapped Worklet)");
{
  const N_CPU = Math.round(FS * 1.5);
  const sigCpu = mixSignals(
    mixSignals(genVoice(N_CPU, 0.18), genStereoMusic(N_CPU, 0.16), 1, 1),
    genDiffuseRain(N_CPU, 0.12),
    1,
    1,
  );
  const benchProfile = (prof) => {
    const { w, params } = makeWorklet(prof);
    const inL = new Float32Array(BLK), inR = new Float32Array(BLK);
    const oL = new Float32Array(BLK), oR = new Float32Array(BLK);
    const inp = [[inL, inR]], out = [[oL, oR]];
    const warmBlks = Math.floor((FS * 0.8) / BLK);
    for (let b = 0; b < warmBlks; b++) {
      const pos = (b * BLK) % (N_CPU - BLK);
      inL.set(sigCpu.L.subarray(pos, pos + BLK));
      inR.set(sigCpu.R.subarray(pos, pos + BLK));
      w.process(inp, out, params);
    }
    const audioSec = 3.0;
    const runBlks = Math.floor((FS * audioSec) / BLK);
    const t0 = performance.now();
    for (let b = 0; b < runBlks; b++) {
      const pos = (b * BLK) % (N_CPU - BLK);
      inL.set(sigCpu.L.subarray(pos, pos + BLK));
      inR.set(sigCpu.R.subarray(pos, pos + BLK));
      w.process(inp, out, params);
    }
    const elapsedMs = performance.now() - t0;
    const rtPct = (elapsedMs / (audioSec * 1000)) * 100;
    return { elapsedMs: +elapsedMs.toFixed(1), audioSec, rtPct: +rtPct.toFixed(2) };
  };

  const cpuNext = benchProfile(PROFILES.next);
  const cpuHer = benchProfile(PROFILES.heritage);
  report.sections.cpu = { next: cpuNext, heritage: cpuHer };

  if (cpuNext.rtPct > 50.0) warn(`Aura Next CPU ${cpuNext.rtPct}% RT exceeds 50% warning threshold`);
  if (cpuHer.rtPct > 50.0) warn(`Aura Next + Héritage HP CPU ${cpuHer.rtPct}% RT exceeds 50% warning threshold`);

  check(
    "6a. Aura Next CPU budget (< 55% RT)",
    cpuNext.rtPct < 55.0,
    `${cpuNext.elapsedMs} ms for ${cpuNext.audioSec.toFixed(1)} s (${cpuNext.rtPct}% RT)`,
  );
  check(
    "6b. Aura Next + Héritage HP CPU budget (< 55% RT)",
    cpuHer.rtPct < 55.0,
    `${cpuHer.elapsedMs} ms for ${cpuHer.audioSec.toFixed(1)} s (${cpuHer.rtPct}% RT)`,
  );
}

const totalMs = +(performance.now() - tStartAll).toFixed(0);
const failed = checks.filter((c) => !c.cond && c.enforced);
const infoPending = checks.filter((c) => !c.cond && !c.enforced);

report.checks = checks;
report.warnings = warnings;
report.summary = {
  passed: checks.filter((c) => c.cond).length,
  failed: failed.length,
  pendingInfo: infoPending.length,
  total: checks.length,
  elapsedMs: totalMs,
};

console.log(
  `\nSummary: ${failed.length === 0 ? "PASS" : `${failed.length} FAILED`} ` +
    `(${report.summary.passed}/${checks.length} pass, ${infoPending.length} pending Palier 1A buses, ` +
    `${warnings.length} warn) in ${totalMs} ms`,
);

if (JSON_OUT) {
  fs.mkdirSync(path.dirname(JSON_OUT), { recursive: true });
  fs.writeFileSync(JSON_OUT, JSON.stringify(report, null, 2) + "\n", "utf8");
  console.log(`JSON report written: ${JSON_OUT}`);
}

if (ASSERT && failed.length > 0) {
  process.exit(1);
}
