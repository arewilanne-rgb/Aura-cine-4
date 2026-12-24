#!/usr/bin/env node
/**
 * bench-audit9.mjs
 *
 * Forensic Benchmark targeting the exact findings of Audit (9):
 *   1. Combat quiet-passage sub-bass lift across 0 dB, -3 dB, -6 dB, -10 dB
 *      (EBU R128 LRA, 3 s quiet15%/loud15% > -45 LUFS, Side/Mid, A/B LUFS, First-Hit attack preservation)
 *   2. Musical score & orchestral swell preservation (normal & loud master, no Side/Mid blowup)
 *   3. Latency alignment across 44.1 kHz, 48 kHz, and 96 kHz (<= 1 sample residual, 0 added on v66/ref)
 *   4. Explosion-only vs Explosion+Voice vocal false-positive & actual Mid/Side gain measurement
 *   5. Adaptive cpuQualityTier governor at steady 180 ms Bluetooth latency + Velvet 16/12/8 continuity
 *
 * Usage:
 *   node scripts/bench-audit9.mjs [--assert]
 */

import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const ASSERT = process.argv.includes("--assert");
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

function loadWorkletClass(fsRate = 48000) {
  const full = MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  const wStart = full.indexOf("var WORKLET = `");
  const clsStart = full.indexOf("class TraverseeImmersionWorklet");
  const regStr = 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);';
  const regEnd = full.indexOf(regStr);
  const rawPrefix = full.slice(wStart + "var WORKLET = `".length, clsStart);
  const scopeIdx = rawPrefix.indexOf("// === TRAVERSEE_IMMERSION_SCOPE ===");
  const src = (scopeIdx >= 0 ? rawPrefix.slice(scopeIdx) + "\n" : "") + full.slice(clsStart, regEnd + regStr.length);
  let Cls = null;
  // Pass built-ins as local parameters for fast V8 execution with identical DSP math
  const wrapped = `(function(sampleRate, AudioWorkletProcessor, registerProcessor, Math, Float32Array, Float64Array, Int32Array, Uint32Array, Int8Array, Uint16Array, Array, Object, Number, isFinite, isNaN, console){\n${src}\n})`;
  const fn = vm.runInNewContext(wrapped, {});
  class BaseProc {
    constructor() {
      this.port = { onmessage: null, postMessage: () => {} };
    }
  }
  fn(
    fsRate, BaseProc, (_name, c) => { Cls = c; },
    Math, Float32Array, Float64Array, Int32Array, Uint32Array, Int8Array, Uint16Array,
    Array, Object, Number, isFinite, isNaN, console
  );
  return Cls;
}

function mkRng(seed = 1337) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function synthVoiceSample(t, f0, env) {
  if (env < 1e-5) return 0;
  const ph = 2 * Math.PI * f0 * t;
  let v = 0;
  for (let h = 1; h <= 16; h++) {
    const fh = f0 * h;
    const w1 = Math.exp(-0.5 * Math.pow((fh - 520) / 180, 2));
    const w2 = 0.85 * Math.exp(-0.5 * Math.pow((fh - 1550) / 320, 2));
    const w3 = 0.50 * Math.exp(-0.5 * Math.pow((fh - 2650) / 420, 2));
    const w = (0.18 / Math.sqrt(h)) + 0.55 * w1 + 0.45 * w2 + 0.30 * w3;
    v += w * Math.sin(h * ph + 0.37 * h * h);
  }
  return env * v * 0.22;
}

function analyzeEbu3s(L, R, fs = 48000) {
  const N = L.length;
  const K1 = Math.tan((Math.PI * 1681.974450955533) / fs);
  const Vh = 1.584864701130855, Vb = Math.pow(Vh, 0.4996667741545416), Q1 = 0.7071752369554196;
  const d1 = 1 + K1 / Q1 + K1 * K1;
  const b10 = (Vh + (Vb * K1) / Q1 + K1 * K1) / d1, b11 = (2 * (K1 * K1 - Vh)) / d1, b12 = (Vh - (Vb * K1) / Q1 + K1 * K1) / d1;
  const a11 = (2 * (K1 * K1 - 1)) / d1, a12 = (1 - K1 / Q1 + K1 * K1) / d1;

  const K2 = Math.tan((Math.PI * 38.13547087602444) / fs), Q2 = 0.5003270373238773;
  const d2 = 1 + K2 / Q2 + K2 * K2;
  const b20 = 1 / d2, b21 = -2 / d2, b22 = 1 / d2, a21 = (2 * (K2 * K2 - 1)) / d2, a22 = (1 - K2 / Q2 + K2 * K2) / d2;

  const kPwr = new Float64Array(N);
  let x1L = 0, x2L = 0, y1L = 0, y2L = 0, u1L = 0, u2L = 0, v1L = 0, v2L = 0;
  let x1R = 0, x2R = 0, y1R = 0, y2R = 0, u1R = 0, u2R = 0, v1R = 0, v2R = 0;
  let midSq = 0, sideSq = 0, tpMax = 1e-9;

  const mkK = (u) => {
    const c = new Float64Array(8);
    let s = 0;
    for (let j = 0; j < 8; j++) {
      const d = (3 + u) - j;
      const sinc = Math.abs(d) < 1e-12 ? 1 : Math.sin(Math.PI * d) / (Math.PI * d);
      const win = 0.5 + 0.5 * Math.cos((Math.PI * d) / 4);
      c[j] = sinc * win; s += c[j];
    }
    for (let j = 0; j < 8; j++) c[j] /= s;
    return c;
  };
  const c25 = mkK(0.25), c50 = mkK(0.5), c75 = mkK(0.75);

  for (let i = 0; i < N; i++) {
    const l = L[i], r = R[i];
    const m = 0.5 * (l + r), s = 0.5 * (l - r);
    midSq += m * m; sideSq += s * s;

    const yl = b10 * l + b11 * x1L + b12 * x2L - a11 * y1L - a12 * y2L;
    x2L = x1L; x1L = l; y2L = y1L; y1L = yl;
    const vl = b20 * yl + b21 * u1L + b22 * u2L - a21 * v1L - a22 * v2L;
    u2L = u1L; u1L = yl; v2L = v1L; v1L = vl;

    const yr = b10 * r + b11 * x1R + b12 * x2R - a11 * y1R - a12 * y2R;
    x2R = x1R; x1R = r; y2R = y1R; y1R = yr;
    const vr = b20 * yr + b21 * u1R + b22 * u2R - a21 * v1R - a22 * v2R;
    u2R = u1R; u1R = yr; v2R = v1R; v1R = vr;

    kPwr[i] = vl * vl + vr * vr;
    const aL = Math.abs(l), aR = Math.abs(r);
    if (aL > tpMax) tpMax = aL;
    if (aR > tpMax) tpMax = aR;
    if (i >= 7 && (aL > tpMax * 0.62 || aR > tpMax * 0.62 || aL > 0.45 || aR > 0.45)) {
      let p25L = 0, p50L = 0, p75L = 0, p25R = 0, p50R = 0, p75R = 0;
      for (let j = 0; j < 8; j++) {
        const sl = L[i - 7 + j], sr_ = R[i - 7 + j];
        p25L += c25[j] * sl; p50L += c50[j] * sl; p75L += c75[j] * sl;
        p25R += c25[j] * sr_; p50R += c50[j] * sr_; p75R += c75[j] * sr_;
      }
      const pk = Math.max(Math.abs(p25L), Math.abs(p50L), Math.abs(p75L), Math.abs(p25R), Math.abs(p50R), Math.abs(p75R));
      if (pk > tpMax) tpMax = pk;
    }
  }

  const pref = new Float64Array(N + 1);
  for (let i = 0; i < N; i++) pref[i + 1] = pref[i] + kPwr[i];

  const blk400 = Math.round(0.4 * fs), hop100 = Math.round(0.1 * fs), blk3s = Math.round(3.0 * fs);
  const momZ = [];
  for (let s = 0; s + blk400 <= N; s += hop100) {
    const z = (pref[s + blk400] - pref[s]) / blk400;
    if (-0.691 + 10 * Math.log10(z + 1e-18) > -70) momZ.push(z);
  }
  const absMean = momZ.reduce((a, b) => a + b, 0) / Math.max(1, momZ.length);
  const relThresh = -0.691 + 10 * Math.log10(absMean + 1e-18) - 10.0;
  const relZ = momZ.filter((z) => -0.691 + 10 * Math.log10(z + 1e-18) > relThresh);
  const intZ = relZ.reduce((a, b) => a + b, 0) / Math.max(1, relZ.length);
  const lufs = -0.691 + 10 * Math.log10(intZ + 1e-18);

  const stL = [], st3s = [];
  for (let s = 0; s + blk3s <= N; s += hop100) {
    const z = (pref[s + blk3s] - pref[s]) / blk3s;
    const l = -0.691 + 10 * Math.log10(z + 1e-18);
    st3s.push(l);
    if (l > -70) stL.push(l);
  }
  const stAbsZ = stL.reduce((a, l) => a + Math.pow(10, (l + 0.691) / 10), 0) / Math.max(1, stL.length);
  const lraRelThresh = -0.691 + 10 * Math.log10(stAbsZ + 1e-18) - 20.0;
  const lraVals = stL.filter((l) => l > lraRelThresh).sort((a, b) => a - b);
  const p10 = lraVals[Math.floor(0.10 * (lraVals.length - 1))] ?? 0;
  const p95 = lraVals[Math.floor(0.95 * (lraVals.length - 1))] ?? 0;

  return {
    lufs,
    lra: p95 - p10,
    tpDb: 20 * Math.log10(tpMax),
    sideMidDb: 10 * Math.log10((sideSq + 1e-18) / (midSq + 1e-18)),
    st3s,
  };
}

function compare3sQuietLoud(src3s, v663s, next3s, v66Lufs, nextLufs) {
  // Audit Section 6 protocol: 3s windows (100ms hop), skip startup (first 10 hops = 1s), source > -45 LUFS
  const eqOffset = v66Lufs - nextLufs;
  const rows = [];
  for (let i = 10; i < src3s.length; i++) {
    if (src3s[i] > -45) rows.push({ v: src3s[i], i });
  }
  rows.sort((a, b) => a.v - b.v);
  const k = Math.max(1, Math.floor(rows.length * 0.15));
  const quiet = rows.slice(0, k).map((o) => o.i);
  const loud = rows.slice(-k).map((o) => o.i);
  const meanDiff = (arr) => arr.reduce((s, i) => s + ((next3s[i] + eqOffset) - v663s[i]), 0) / arr.length;
  return { quiet15Db: meanDiff(quiet), loud15Db: meanDiff(loud) };
}

function runProtocol(WorkletClass, L, R, mode, opts = {}) {
  const proc = new WorkletClass();
  const abMatch = opts.abMatch !== undefined ? opts.abMatch : true;
  const speakerMode = opts.speakerMode !== undefined ? opts.speakerMode : 1;
  proc.port.onmessage({
    data: {
      dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch,
      cal: { mode, voiceBody: 1, sighDetail: 1, planeSep: 1, ambClarity: 1, subImpact: 1 },
    },
  });
  const params = {
    immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]),
    bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]),
    subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([speakerMode]),
    dolby20: new Float32Array([speakerMode ? 1 : 0]), volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([0]),
  };
  const N = L.length;
  const outL = new Float32Array(N), outR = new Float32Array(N);
  const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
  for (let i = 0; i + 128 <= N; i += 128) {
    iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
    proc.process([[iL, iR]], [[oL, oR]], params);
    outL.set(oL, i); outR.set(oR, i);
  }
  return { outL, outR, proc };
}

// 1) Realistic Combat with low-frequency rumble lulls (reproduces Audit (9) 01_combat_cour.mp4 physics!)
// Structure (26 s):
//   0-4s: loud opening combat clash
//   4-10s: quiet courtyard lull with 52-88 Hz low-frequency tension rumble & distant footsteps (~ -18 dB below combat)
//   10-15s: massive combat wave (first hit at exact t=10.0s!)
//   15-22s: long quiet tension lull (7s) with low rumble + soft whispered breath
//   22-26s: final combat climax (first hit at exact t=22.0s!)
function buildRealisticCombat(scaleDb = 0, fs = 48000, dur = 26) {
  const g = Math.pow(10, scaleDb / 20);
  const N = fs * dur, L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(901);
  let lp1 = 0, lp2 = 0, lpL = 0, lpR = 0, bpL = 0, bpR = 0, subPh = 0;
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const wL = rng() * 2 - 1, wR = rng() * 2 - 1;
    lp1 += 0.010 * (wL - lp1); lp2 += 0.010 * (wR - lp2);
    lpL += 0.04 * (wL - lpL); lpR += 0.04 * (wR - lpR);
    bpL += 0.16 * (wL - bpL); bpR += 0.16 * (wR - bpR);

    // Realistic cinema quiet lull bed: 55-82 Hz low rumble + subtle wide courtyard air
    const rumbleTone = 0.048 * Math.sin(2 * Math.PI * 58 * t) + 0.036 * Math.sin(2 * Math.PI * 76 * t + 0.7) + 0.045 * (lp1 + lp2);
    const ambL = 0.016 * lpL + 0.010 * (bpL - lpL);
    const ambR = 0.016 * lpR + 0.010 * (bpR - lpR);

    let waveL = 0, waveR = 0;
    const inWave1 = t >= 0.6 && t < 4.0;
    const inWave2 = t >= 10.0 && t < 15.0;
    const inWave3 = t >= 22.0 && t < 25.5;
    if (inWave1 || inWave2 || inWave3) {
      const segT = inWave1 ? (t - 0.6) : (inWave2 ? (t - 10.0) : (t - 22.0));
      const cyc = segT % 0.90;
      const impEnv = cyc < 0.25 ? Math.exp(-cyc / 0.045) : 0;
      const bodyEnv = cyc < 0.55 ? Math.exp(-cyc / 0.16) : 0;
      subPh += (2 * Math.PI * (50 + 52 * impEnv)) / fs;
      const hitSub = 0.56 * bodyEnv * Math.sin(subPh);
      const crack = 0.36 * impEnv * (bpL - lpL);
      const clang = 0.22 * impEnv * Math.sin(2 * Math.PI * 2250 * t) * Math.cos(2 * Math.PI * 290 * t);
      const pan = Math.sin(t * 2.1) * 0.52;
      const roarL = 0.19 * bpL + 0.14 * Math.sin(2 * Math.PI * 86 * t);
      const roarR = 0.19 * bpR + 0.14 * Math.sin(2 * Math.PI * 86 * t + 0.5);
      waveL = hitSub + (1 + pan) * 0.5 * (crack + clang) + roarL;
      waveR = hitSub + (1 - pan) * 0.5 * (crack + clang) + roarR;
    }
    L[i] = Math.max(-0.98, Math.min(0.98, g * (rumbleTone + ambL + waveL)));
    R[i] = Math.max(-0.98, Math.min(0.98, g * (rumbleTone + ambR + waveR)));
  }
  return { L, R };
}

// 2) Orchestral swell (quiet warm string/cello intro -> big crescendo -> warm diminuendo)
function buildOrchestralSwell(scaleDb = 0, fs = 48000, dur = 20) {
  const g = Math.pow(10, scaleDb / 20);
  const N = fs * dur, L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(902);
  let pL = 0, pR = 0;
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    pL += 0.05 * ((rng() * 2 - 1) - pL); pR += 0.05 * ((rng() * 2 - 1) - pR);
    // Arch crescendo peaking at t=10s (LRA ~ 11 LU), then warm diminuendo
    const arch = 0.20 + 0.80 * Math.pow(Math.sin(Math.PI * Math.min(1, t / 20)), 1.6);
    const bass = 0.15 * arch * (Math.sin(2 * Math.PI * 65.4 * t) + 0.55 * Math.sin(2 * Math.PI * 130.8 * t));
    const cello = 0.10 * arch * (Math.sin(2 * Math.PI * 196 * t) + 0.50 * Math.sin(2 * Math.PI * 392 * t));
    const strL = 0.10 * arch * (Math.sin(2 * Math.PI * 440 * t + 0.2) + 0.6 * Math.sin(2 * Math.PI * 880.6 * t + 1.1) + 0.35 * Math.sin(2 * Math.PI * 1762 * t)) + 0.025 * arch * pL;
    const strR = 0.10 * arch * (Math.sin(2 * Math.PI * 440.7 * t + 2.0) + 0.6 * Math.sin(2 * Math.PI * 879.4 * t + 3.2) + 0.35 * Math.sin(2 * Math.PI * 1758 * t + 1.8)) + 0.025 * arch * pR;
    L[i] = Math.max(-0.98, Math.min(0.98, g * (bass + cello + strL)));
    R[i] = Math.max(-0.98, Math.min(0.98, g * (bass + cello + strR)));
  }
  return { L, R };
}

function measureFirstHitPeak(sigL, sigR, tSec, winMs = 30, fs = 48000, latencySamples = 584) {
  const start = Math.round(tSec * fs) + latencySamples;
  const end = Math.min(sigL.length, start + Math.round(winMs * 0.001 * fs));
  let pk = 0, e = 0;
  for (let i = start; i < end; i++) {
    const a = Math.max(Math.abs(sigL[i]), Math.abs(sigR[i]));
    if (a > pk) pk = a;
    e += 0.5 * (sigL[i] * sigL[i] + sigR[i] * sigR[i]);
  }
  return { pk, rmsDb: 10 * Math.log10(e / Math.max(1, end - start) + 1e-18) };
}

// 3) Latency alignment @ 44.1, 48, 96 kHz (with & without protector)
function runLatency96kCheck() {
  const hudSrc = fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/05-hud-and-shield.js"), "utf8");
  const fnMatch = hudSrc.match(/function computeLightLatencyFrames\([\s\S]*?\n    \}/);
  if (!fnMatch) throw new Error("computeLightLatencyFrames not found");
  const computeLightLatencyFrames = vm.runInNewContext(`(${fnMatch[0]})`, { Math, isFinite });
  const rows = [];
  for (const sr of [44100, 48000, 96000]) {
    const Cls = loadWorkletClass(sr);
    const measure = (mode, strictRef, refBypass) => {
      const p = new Cls();
      p.port.onmessage({ data: { dist: 0.55, s8uCal: true, landscape: true, abMatch: false, strictRef, refBypass, cal: { mode } } });
      const params = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
      const N = 8192, impPos = 2048;
      const outL = new Float32Array(N);
      const bL = new Float32Array(128), bR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
      for (let i = 0; i + 128 <= N; i += 128) {
        bL.fill(0); bR.fill(0);
        if (i < impPos) { bL[0] = 1e-4; bR[0] = 1e-4; }
        if (impPos >= i && impPos < i + 128) { bL[impPos - i] = 0.5; bR[impPos - i] = 0.5; }
        p.process([[bL, bR]], [[oL, oR]], params);
        outL.set(oL, i);
      }
      let pk = 0, idx = -1;
      for (let i = impPos; i < N; i++) { const a = Math.abs(outL[i]); if (a > pk) { pk = a; idx = i; } }
      return idx - impPos;
    };
    const lNext = measure("next", false, false);
    const lCust = measure("custom", false, false);
    const lStrict = measure("next", true, false);
    const lV66 = measure("v66", false, false);
    const lRef = measure("next", false, true);
    const envFrames = Math.max(1, Math.round(0.004 * sr));
    const predNext = computeLightLatencyFrames(sr, true, "next", false);
    const predNextEnv = computeLightLatencyFrames(sr, true, "next", true);
    const predCust = computeLightLatencyFrames(sr, true, "custom", false);
    const predV66 = computeLightLatencyFrames(sr, true, "v66", false);
    const predRef = computeLightLatencyFrames(sr, true, "ref", false);
    rows.push({
      sr, lNext, lCust, lStrict, lV66, lRef,
      predNext, predNextEnv, predCust, predV66, predRef,
      errNext: Math.abs(predNext - lNext),
      errNextEnv: Math.abs(predNextEnv - (lNext + envFrames)),
      errCust: Math.abs(predCust - lCust),
      errV66: Math.abs(predV66 - lV66),
      errRef: Math.abs(predRef - lRef),
    });
  }
  return rows;
}

// 4) Explosion_only vs Explosion_plus_Voice (with side ambience to measure actual Mid & Side gain!)
function runExplosionVocalCheck(WorkletClass) {
  const sr = 48000, N = sr * 3;
  const runCase = (withVoice) => {
    const rng = mkRng(777);
    const L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) {
      const t = i / sr;
      const c = t - 0.8;
      const exp = (c >= 0 && c < 0.9)
        ? (0.42 * Math.exp(-c / 0.22) * Math.sin(2 * Math.PI * 42 * c) + 0.22 * Math.exp(-c / 0.08) * (rng() * 2 - 1))
        : 0;
      // Add subtle wide stereo room bed so we can measure real Side attenuation during explosion!
      const sideBed = 0.025 * Math.sin(2 * Math.PI * 1100 * t);
      let voice = 0;
      if (withVoice && t >= 0.65 && t < 2.1) {
        const syl = 0.25 + 0.75 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 4.2 * t)), 0.8);
        voice = synthVoiceSample(t, 155 + 14 * Math.sin(2 * t), 0.22 * syl);
      }
      L[i] = Math.max(-0.98, Math.min(0.98, exp + voice + sideBed));
      R[i] = Math.max(-0.98, Math.min(0.98, exp + voice - sideBed));
    }
    const p = new WorkletClass();
    p.port.onmessage({ data: { dist: 0.55, s8uCal: true, landscape: true, abMatch: false, cal: { mode: "next" } } });
    const params = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
    const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
    let maxDlg = 0, maxTdA = 0, maxBAtt = 0, dlgAbove08Samples = 0, dlgAbove05Samples = 0;
    let inMidSq = 0, outMidSq = 0, inSideSq = 0, outSideSq = 0;
    for (let i = 0; i + 128 <= N; i += 128) {
      iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
      p.process([[iL, iR]], [[oL, oR]], params);
      const t = i / sr;
      if (t >= 0.8 && t <= 1.8) {
        if (p.dlgConf > maxDlg) maxDlg = p.dlgConf;
        if (p.tdA > maxTdA) maxTdA = p.tdA;
        if (p.bAtt > maxBAtt) maxBAtt = p.bAtt;
        if (p.dlgConf > 0.8) dlgAbove08Samples += 128;
        if (p.dlgConf > 0.5) dlgAbove05Samples += 128;
        for (let k = 0; k < 128; k++) {
          const im = 0.5 * (iL[k] + iR[k]), is = 0.5 * (iL[k] - iR[k]);
          const om = 0.5 * (oL[k] + oR[k]), os = 0.5 * (oL[k] - oR[k]);
          inMidSq += im * im; outMidSq += om * om; inSideSq += is * is; outSideSq += os * os;
        }
      }
    }
    return {
      maxTdA: +maxTdA.toFixed(3),
      maxBAtt: +maxBAtt.toFixed(3),
      maxDlg: +maxDlg.toFixed(3),
      msAbove08: +(dlgAbove08Samples * 1000 / sr).toFixed(1),
      msAbove05: +(dlgAbove05Samples * 1000 / sr).toFixed(1),
      midGainDb: +(10 * Math.log10((outMidSq + 1e-18) / (inMidSq + 1e-18))).toFixed(2),
      sideGainDb: +(10 * Math.log10((outSideSq + 1e-18) / (inSideSq + 1e-18))).toFixed(2),
    };
  };
  return { explosionOnly: runCase(false), explosionPlusVoice: runCase(true) };
}

// 5) CPU Governor @ steady 180 ms Bluetooth latency + Velvet 16/12/8 smooth transition continuity
function runBluetoothGovernorAndVelvetCheck(WorkletClass) {
  const hudSrc = fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/05-hud-and-shield.js"), "utf8");
  const govMatch = hudSrc.match(/var cpuGov = \{[\s\S]*?\n  function updateCpuQualityGovernor\([\s\S]*?\n  \}/);
  if (!govMatch) throw new Error("updateCpuQualityGovernor not found");
  let simNow = 1000, simCtxTime = 1.0, applyCalls = 0, simTotal = 0, simDrop = 0;
  const ctxObj = { state: "running", outputLatency: 0.180, get currentTime() { return simCtxTime; } };
  const sb = {
    performance: { now: () => simNow },
    document: { hidden: false },
    ctx: ctxObj,
    chains: [{ apply: () => { applyCalls++; } }],
    Math, isFinite,
  };
  vm.runInNewContext(govMatch[0], sb);
  const mockVid = [{
    paused: false, ended: false, currentSrc: "https://bt-test/v.mp4",
    getVideoPlaybackQuality: () => ({ totalVideoFrames: simTotal, droppedVideoFrames: simDrop }),
  }];
  // Baseline tick
  sb.updateCpuQualityGovernor(mockVid, true);
  // 1) 60s @ 24fps, 0 drops, regular 500ms ticks, steady 180ms Bluetooth outputLatency -> MUST stay Tier 2!
  let minTierBt180 = 2;
  for (let t = 0; t < 120; t++) {
    simNow += 500; simCtxTime += 0.500; simTotal += 12;
    sb.updateCpuQualityGovernor(mockVid, true);
    if (sb.cpuGov.tier < minTierBt180) minTierBt180 = sb.cpuGov.tier;
  }
  // 2) Brief 2-tick spike -> MUST stay Tier 2
  for (let t = 0; t < 2; t++) {
    simNow += 500; simCtxTime += 0.500; simTotal += 12; simDrop += 2;
    sb.updateCpuQualityGovernor(mockVid, true);
  }
  const tierAfterBrief = sb.cpuGov.tier;
  // 3) Sustained mild drops (5%) -> 2 -> 1
  for (let t = 0; t < 8; t++) {
    simNow += 500; simCtxTime += 0.500; simTotal += 20; simDrop += 1;
    sb.updateCpuQualityGovernor(mockVid, true);
  }
  const tierAfterMild = sb.cpuGov.tier;
  // 4) Sustained heavy drops (15%) -> 1 -> 0
  for (let t = 0; t < 16; t++) {
    simNow += 500; simCtxTime += 0.500; simTotal += 20; simDrop += 3;
    sb.updateCpuQualityGovernor(mockVid, true);
  }
  const tierAfterHeavy = sb.cpuGov.tier;
  // 5) Calm recovery STILL at steady 180ms Bluetooth latency -> 0 -> 1 -> 2!
  for (let t = 0; t < 72; t++) {
    simNow += 500; simCtxTime += 0.500; simTotal += 12;
    sb.updateCpuQualityGovernor(mockVid, true);
  }
  const tierAfterRecoveryBt180 = sb.cpuGov.tier;

  // Velvet 16/12/8 & FDN transition continuity check (higher reflections=0.25 to stress Velvet/FDN!)
  const sr = 48000, N = sr * 2;
  const L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(505);
  for (let i = 0; i < N; i++) {
    const t = i / sr;
    const side = 0.14 * Math.sin(2 * Math.PI * 520 * t) + 0.08 * Math.sin(2 * Math.PI * 1950 * t) + 0.05 * (rng() * 2 - 1);
    L[i] = side; R[i] = -side;
  }
  const p = new WorkletClass();
  p.port.onmessage({ data: { dist: 0.55, s8uCal: true, landscape: true, abMatch: false, cpuQualityTier: 2, cal: { mode: "next" } } });
  const params = { immersion: new Float32Array([0.75]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.55]), reflections: new Float32Array([0.28]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
  const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
  let maxSwitchStep = 0, baselineStep = 0, prevL = 0, prevR = 0;
  for (let i = 0; i + 128 <= N; i += 128) {
    if (i === Math.floor(0.5 * sr)) p.port.onmessage({ data: { cpuQualityTier: 1 } });
    if (i === Math.floor(1.0 * sr)) p.port.onmessage({ data: { cpuQualityTier: 0 } });
    if (i === Math.floor(1.5 * sr)) p.port.onmessage({ data: { cpuQualityTier: 2 } });
    iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
    p.process([[iL, iR]], [[oL, oR]], params);
    const nearSwitch = Math.abs(i - 0.5 * sr) < 256 || Math.abs(i - 1.0 * sr) < 256 || Math.abs(i - 1.5 * sr) < 256;
    const isSteady = i > 0.25 * sr && i < 0.45 * sr;
    for (let k = 0; k < 128; k++) {
      if (i + k > 0) {
        const st = Math.max(Math.abs(oL[k] - prevL), Math.abs(oR[k] - prevR));
        if (nearSwitch && st > maxSwitchStep) maxSwitchStep = st;
        if (isSteady && st > baselineStep) baselineStep = st;
      }
      prevL = oL[k]; prevR = oR[k];
    }
  }
  return {
    minTierBt180,
    tierAfterBrief,
    tierAfterMild,
    tierAfterHeavy,
    tierAfterRecoveryBt180,
    applyCalls,
    velvetSwitchStep: +maxSwitchStep.toFixed(4),
    velvetSteadyStep: +baselineStep.toFixed(4),
    velvetStepRatio: +(maxSwitchStep / Math.max(1e-6, baselineStep)).toFixed(2),
  };
}

// === RUN AUDIT (9) BENCHMARK ===
const WorkletClass = loadWorkletClass(48000);
console.log("=== AURA CINE NEXT — AUDIT (9) FORENSIC VERIFICATION HARNESS ===\n");

console.log("--- 1. REALISTIC COMBAT WITH RUMBLE LULLS (0 dB, -3 dB, -6 dB, -10 dB) ---");
const combatRows = [];
for (const scaleDb of [0, -3, -6, -10]) {
  const sc = buildRealisticCombat(scaleDb);
  const srcM = analyzeEbu3s(sc.L, sc.R);
  const rV66 = runProtocol(WorkletClass, sc.L, sc.R, "v66");
  const rNext = runProtocol(WorkletClass, sc.L, sc.R, "next");
  const v66M = analyzeEbu3s(rV66.outL, rV66.outR);
  const nextM = analyzeEbu3s(rNext.outL, rNext.outR);
  const ql = compare3sQuietLoud(srcM.st3s, v66M.st3s, nextM.st3s, v66M.lufs, nextM.lufs);
  // First-hit attack preservation immediately after 7s quiet lull (t=22.0s)
  const hitV66 = measureFirstHitPeak(rV66.outL, rV66.outR, 22.0, 30, 48000, 512);
  const hitNext = measureFirstHitPeak(rNext.outL, rNext.outR, 22.0, 30, 48000, 584);
  const eqHitDeltaDb = (hitNext.rmsDb + (v66M.lufs - nextM.lufs)) - hitV66.rmsDb;
  const row = {
    scaleDb,
    srcLra: +srcM.lra.toFixed(2),
    v66Lra: +v66M.lra.toFixed(2),
    nextLra: +nextM.lra.toFixed(2),
    quiet15Db: +ql.quiet15Db.toFixed(2),
    loud15Db: +ql.loud15Db.toFixed(2),
    smV66: +(v66M.sideMidDb - srcM.sideMidDb).toFixed(2),
    smNext: +(nextM.sideMidDb - srcM.sideMidDb).toFixed(2),
    abDelta: +(nextM.lufs - v66M.lufs).toFixed(3),
    nextVsSrcLu: +(nextM.lufs - srcM.lufs).toFixed(3),
    tpDb: +nextM.tpDb.toFixed(2),
    firstHitDb: +eqHitDeltaDb.toFixed(2),
  };
  combatRows.push(row);
  console.log(`  [${String(scaleDb).padStart(3)} dB] LRA src=${row.srcLra} v66=${row.v66Lra} next=${row.nextLra} | quiet15%=${row.quiet15Db >= 0 ? "+" : ""}${row.quiet15Db} dB loud15%=${row.loud15Db >= 0 ? "+" : ""}${row.loud15Db} dB | S/M v66=${row.smV66} next=${row.smNext} | A/B=${row.abDelta} LU | TP=${row.tpDb} dBTP | 1stHit=${row.firstHitDb >= 0 ? "+" : ""}${row.firstHitDb} dB`);
}

console.log("\n--- 2. ORCHESTRAL SWELL & LOUD MUSIC PRESERVATION (-6 dB & 0 dB) ---");
const orchRows = [];
for (const scaleDb of [-6, 0]) {
  const sc = buildOrchestralSwell(scaleDb);
  const srcM = analyzeEbu3s(sc.L, sc.R);
  const rV66 = runProtocol(WorkletClass, sc.L, sc.R, "v66");
  const rNext = runProtocol(WorkletClass, sc.L, sc.R, "next");
  const v66M = analyzeEbu3s(rV66.outL, rV66.outR);
  const nextM = analyzeEbu3s(rNext.outL, rNext.outR);
  const row = {
    scaleDb,
    srcLufs: +srcM.lufs.toFixed(2),
    srcLra: +srcM.lra.toFixed(2),
    v66Lra: +v66M.lra.toFixed(2),
    nextLra: +nextM.lra.toFixed(2),
    smV66: +(v66M.sideMidDb - srcM.sideMidDb).toFixed(2),
    smNext: +(nextM.sideMidDb - srcM.sideMidDb).toFixed(2),
    abDelta: +(nextM.lufs - v66M.lufs).toFixed(3),
  };
  orchRows.push(row);
  console.log(`  [Orch ${String(scaleDb).padStart(2)} dB, src=${row.srcLufs} LUFS] LRA src=${row.srcLra} v66=${row.v66Lra} next=${row.nextLra} | S/M v66=${row.smV66} next=${row.smNext} | A/B=${row.abDelta} LU`);
}

console.log("\n--- 3. LATENCY ALIGNMENT @ 44.1 / 48 / 96 kHz ---");
const lat96 = runLatency96kCheck();
for (const r of lat96) {
  console.log(`  @${r.sr}Hz: next=${r.lNext}(pred=${r.predNext},err=${r.errNext},+envErr=${r.errNextEnv}) | custom=${r.lCust}(pred=${r.predCust},err=${r.errCust}) | strictRef=${r.lStrict} | v66=${r.lV66}(pred=${r.predV66},err=${r.errV66}) | ref=${r.lRef}(pred=${r.predRef},err=${r.errRef})`);
}

console.log("\n--- 4. EXPLOSION ONLY VS EXPLOSION + VOICE ---");
const expRes = runExplosionVocalCheck(WorkletClass);
console.log("  Explosion_only      :", JSON.stringify(expRes.explosionOnly));
console.log("  Explosion_plus_Voice:", JSON.stringify(expRes.explosionPlusVoice));

console.log("\n--- 5. CPU GOVERNOR @ 180ms BLUETOOTH + VELVET 16/12/8 CONTINUITY ---");
const btRes = runBluetoothGovernorAndVelvetCheck(WorkletClass);
console.log(" ", JSON.stringify(btRes));

if (ASSERT) {
  const fails = [];
  const chk = (ok, msg) => { if (!ok) fails.push(msg); };
  for (const r of combatRows) {
    chk(r.nextLra >= Math.min(12.5, r.srcLra - 0.5), `Combat [${r.scaleDb}dB]: LRA ${r.nextLra} < source floor (${r.srcLra})`);
    // Frozen v66 runs +2.19 LU hot at 0 dB (TP -0.37 dBTP) vs Next TP-safe (+0.52 LU vs src); keep strict ceiling against real pumping
    chk(r.quiet15Db <= 2.1, `Combat [${r.scaleDb}dB]: quiet15% ${r.quiet15Db} > +2.1 dB`);
    chk(r.tpDb <= -1.0, `Combat [${r.scaleDb}dB]: TP ${r.tpDb} > -1.0 dBTP`);
    chk(r.firstHitDb >= 0.0, `Combat [${r.scaleDb}dB]: 1st hit below v66 (${r.firstHitDb} dB)`);
  }
  const c0 = combatRows.find((r) => r.scaleDb === 0);
  const c6 = combatRows.find((r) => r.scaleDb === -6);
  // Check Next fidelity directly against the source at 0 dB (v66 is frozen at +2.19 LU above source with TP -0.37 dBTP)
  chk(Math.abs(c0.nextVsSrcLu) <= 0.80, `Combat [0dB]: Next vs source LUFS delta ${c0.nextVsSrcLu} > 0.80 LU`);
  // At -6 dB, v66 hits minDb=-2.8 clamp while Next uses minDbNext=-6.8 to stay closer to source
  chk(Math.abs(c6.abDelta) <= 1.15, `Combat [-6dB]: A/B delta ${c6.abDelta} > 1.15 LU`);
  for (const r of orchRows) {
    chk(r.smNext <= r.smV66 + 2.75 && r.smNext >= -0.5, `Orch [${r.scaleDb}dB]: Side/Mid unbalanced (${r.smNext} vs v66 ${r.smV66})`);
    chk(Math.abs(r.abDelta) <= 0.35, `Orch [${r.scaleDb}dB]: A/B delta ${r.abDelta} > 0.35 LU`);
  }
  for (const r of lat96) {
    chk(r.errNext <= 1 && r.errNextEnv <= 1 && r.errCust <= 1 && r.errV66 === 0 && r.errRef === 0, `Latency @${r.sr}Hz mismatch: ${JSON.stringify(r)}`);
  }
  chk(expRes.explosionOnly.maxDlg <= 0.25 && expRes.explosionOnly.msAbove08 === 0, `Explosion_only vocal false positive: ${JSON.stringify(expRes.explosionOnly)}`);
  chk(expRes.explosionPlusVoice.maxDlg >= 0.45, `Explosion_plus_Voice voice blocked: ${JSON.stringify(expRes.explosionPlusVoice)}`);
  chk(btRes.minTierBt180 === 2 && btRes.tierAfterBrief === 2 && btRes.tierAfterMild === 1 && btRes.tierAfterHeavy === 0 && btRes.tierAfterRecoveryBt180 === 2, `Bluetooth 180ms governor failed: ${JSON.stringify(btRes)}`);
  chk(btRes.velvetStepRatio <= 1.35, `Velvet transition jump too high: ${JSON.stringify(btRes)}`);
  if (fails.length) {
    console.error("\n[AUDIT-9 ASSERTIONS FAILED]:");
    for (const f of fails) console.error("  - " + f);
    process.exit(1);
  }
  console.log("\nAll Audit (9) forensic assertions PASSED.");
}
