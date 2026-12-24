#!/usr/bin/env node
/**
 * bench-7points.mjs
 *
 * Forensic 7-Point DSP Benchmark & Diagnostic Harness following the Aura Ciné Next audit protocol:
 *   Params: immersion=0.54, voice=0.66, bloom=0.49, reflections=0.07, subBody=0.1584,
 *           speakerMode=1, dolby20=1, volNorm=0.6, lookMode=0
 *   Msgs:   dist=0.55, dolbyAssist=true, s8uCal=true, landscape=true, abMatch=true,
 *           cal={ mode:"next"|"v66", voiceBody:1, sighDetail:1, planeSep:1, ambClarity:1, subImpact:1 }
 *
 * Note: Because the 3 external MP4 clips (01_combat_cour, 03_dialogue_interieur,
 * 05_piege_generique_musique) are not bundled in the repository, this benchmark builds
 * 4 deterministic 48 kHz stereo cinema scenes with matched source LRA/spectral profiles
 * (A: Combat ~15 LU, B: Indoor Dialogue ~9.2 LU, C: Musical Score ~11.2 LU, D: Holdout mixed scene)
 * and logs exact before/after metrics, gain decompositions, latency, bass taxonomy, and motion tests.
 *
 * Usage:
 *   node scripts/bench-7points.mjs [--trace]
 */

import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const TRACE = process.argv.includes("--trace");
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

function loadAuraSceneClass(fsRate = 48000) {
  const src = fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/02-worklets-motion.js"), "utf8");
  const regStr = "registerProcessor('aura-scene', AuraScene);";
  const end = src.indexOf(regStr);
  const chunk = src.slice(0, end + regStr.length);
  let Cls = null;
  const wrapped = `(function(sampleRate, AudioWorkletProcessor, registerProcessor, Math, Float32Array, Float64Array, Int32Array, Uint32Array, Array, Object, Number, JSON, isFinite, isNaN, console){\n${chunk}\n})`;
  const fn = vm.runInNewContext(wrapped, {});
  class BaseProc {
    constructor() {
      this.port = { onmessage: null, postMessage: () => {} };
    }
  }
  fn(
    fsRate, BaseProc, (_name, c) => { Cls = c; },
    Math, Float32Array, Float64Array, Int32Array, Uint32Array, Array, Object, Number, JSON, isFinite, isNaN, console
  );
  return Cls;
}

// Deterministic PRNG (Mulberry32)
function mkRng(seed = 1337) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

// BS.1770-4 K-Weighting + Integrated LUFS + EBU R128 LRA + 4x Polyphase True-Peak + Side/Mid
function analyzeEbu(L, R, fs = 48000) {
  const N = L.length;
  // Stage 1: pre-filter high shelf +4 dB @ 1681.97 Hz
  const K1 = Math.tan((Math.PI * 1681.974450955533) / fs);
  const Vh = 1.584864701130855;
  const Vb = Math.pow(Vh, 0.4996667741545416);
  const Q1 = 0.7071752369554196;
  const d1 = 1 + K1 / Q1 + K1 * K1;
  const b10 = (Vh + (Vb * K1) / Q1 + K1 * K1) / d1;
  const b11 = (2 * (K1 * K1 - Vh)) / d1;
  const b12 = (Vh - (Vb * K1) / Q1 + K1 * K1) / d1;
  const a11 = (2 * (K1 * K1 - 1)) / d1;
  const a12 = (1 - K1 / Q1 + K1 * K1) / d1;

  // Stage 2: RLB high-pass @ 38.135 Hz
  const K2 = Math.tan((Math.PI * 38.13547087602444) / fs);
  const Q2 = 0.5003270373238773;
  const d2 = 1 + K2 / Q2 + K2 * K2;
  const b20 = 1 / d2, b21 = -2 / d2, b22 = 1 / d2;
  const a21 = (2 * (K2 * K2 - 1)) / d2;
  const a22 = (1 - K2 / Q2 + K2 * K2) / d2;

  const kPwr = new Float64Array(N);
  let x1L = 0, x2L = 0, y1L = 0, y2L = 0, u1L = 0, u2L = 0, v1L = 0, v2L = 0;
  let x1R = 0, x2R = 0, y1R = 0, y2R = 0, u1R = 0, u2R = 0, v1R = 0, v2R = 0;

  let midSq = 0, sideSq = 0;
  // 4x polyphase 8-tap Hann-windowed sinc True-Peak
  const mkK = (u) => {
    const c = new Float64Array(8);
    let s = 0;
    for (let j = 0; j < 8; j++) {
      const d = (3 + u) - j;
      const sinc = Math.abs(d) < 1e-12 ? 1 : Math.sin(Math.PI * d) / (Math.PI * d);
      const win = 0.5 + 0.5 * Math.cos((Math.PI * d) / 4);
      c[j] = sinc * win;
      s += c[j];
    }
    for (let j = 0; j < 8; j++) c[j] /= s;
    return c;
  };
  const c25 = mkK(0.25), c50 = mkK(0.5), c75 = mkK(0.75);
  let tpMax = 1e-9;

  for (let i = 0; i < N; i++) {
    const l = L[i], r = R[i];
    const m = 0.5 * (l + r), s = 0.5 * (l - r);
    midSq += m * m;
    sideSq += s * s;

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
    // Fast exact pre-screen: 4x sinc overshoot cannot exceed ~1.4x neighbor peak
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

  // Prefix sum of kPwr for exact 400 ms momentary and 3.0 s short-term EBU R128 blocks
  const pref = new Float64Array(N + 1);
  for (let i = 0; i < N; i++) pref[i + 1] = pref[i] + kPwr[i];

  // 400 ms blocks (100 ms hop) for integrated LUFS
  const blk400 = Math.round(0.4 * fs), hop100 = Math.round(0.1 * fs);
  const momZ = [];
  for (let s = 0; s + blk400 <= N; s += hop100) {
    const z = (pref[s + blk400] - pref[s]) / blk400;
    const l = -0.691 + 10 * Math.log10(z + 1e-18);
    if (l > -70) momZ.push(z);
  }
  const absMean = momZ.reduce((a, b) => a + b, 0) / Math.max(1, momZ.length);
  const relThresh = -0.691 + 10 * Math.log10(absMean + 1e-18) - 10.0;
  const relZ = momZ.filter((z) => -0.691 + 10 * Math.log10(z + 1e-18) > relThresh);
  const intZ = relZ.reduce((a, b) => a + b, 0) / Math.max(1, relZ.length);
  const lufs = -0.691 + 10 * Math.log10(intZ + 1e-18);

  // 3.0 s short-term blocks (100 ms hop) for EBU R128 LRA
  const blk3s = Math.round(3.0 * fs);
  const stL = [];
  const stTimeline = [];
  for (let s = 0; s + blk3s <= N; s += hop100) {
    const z = (pref[s + blk3s] - pref[s]) / blk3s;
    const l = -0.691 + 10 * Math.log10(z + 1e-18);
    stTimeline.push(l);
    if (l > -70) stL.push(l);
  }
  const stAbsZ = stL.reduce((a, l) => a + Math.pow(10, (l + 0.691) / 10), 0) / Math.max(1, stL.length);
  const lraRelThresh = -0.691 + 10 * Math.log10(stAbsZ + 1e-18) - 20.0;
  const lraVals = stL.filter((l) => l > lraRelThresh).sort((a, b) => a - b);
  const p10 = lraVals[Math.floor(0.10 * (lraVals.length - 1))] ?? 0;
  const p95 = lraVals[Math.floor(0.95 * (lraVals.length - 1))] ?? 0;
  const lra = p95 - p10;

  // 200 ms windows for matched Quiet 15% vs Loud 15% source-aligned comparison
  const blk200 = Math.round(0.2 * fs);
  const winDb = [];
  for (let s = 0; s + blk200 <= N; s += blk200) {
    const z = (pref[s + blk200] - pref[s]) / blk200;
    winDb.push(-0.691 + 10 * Math.log10(z + 1e-18));
  }

  const sideMidDb = 10 * Math.log10((sideSq + 1e-18) / (midSq + 1e-18));
  const midDb = 10 * Math.log10(midSq / N + 1e-18);
  const sideDb = 10 * Math.log10(sideSq / N + 1e-18);
  const tpDb = 20 * Math.log10(tpMax);

  return { lufs, lra, tpDb, tpLin: tpMax, sideMidDb, midDb, sideDb, winDb };
}

// Helper: speech formant burst generator (syllabic 3.5-5.5 Hz modulated pitch + formants)
function synthVoiceSample(t, f0, env) {
  if (env < 1e-5) return 0;
  const ph = 2 * Math.PI * f0 * t;
  // Glottal-like harmonic series weighted into speech formants (~480, 1450, 2550 Hz)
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

// Scene A: Combat courtyard (~15 LU source LRA, quiet suspense passages + huge impacts/clashes + brief shouts)
function buildSceneA(fs = 48000, dur = 16) {
  const N = fs * dur, L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(101);
  let lpL = 0, lpR = 0, bpL = 0, bpR = 0, subPh = 0;
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const wnL = rng() * 2 - 1, wnR = rng() * 2 - 1;
    lpL += 0.04 * (wnL - lpL); lpR += 0.04 * (wnR - lpR);
    bpL += 0.16 * (wnL - bpL); bpR += 0.16 * (wnR - bpR);

    // Quiet courtyard suspense (0-5s, 9-12.5s) vs violent combat waves (5-9s, 12.5-16s)
    const inCombat = (t >= 5 && t < 9) || (t >= 12.5 && t < 16);
    const quietAmb = 0.018 * lpL;
    const quietAmbR = 0.018 * lpR;
    const tensionMid = 0.014 * Math.sin(2 * Math.PI * 118 * t) + 0.008 * Math.sin(2 * Math.PI * 340 * t);

    let voice = 0;
    if ((t >= 1.2 && t < 4.2) || (t >= 9.6 && t < 12.0)) {
      const syll = Math.max(0, Math.sin(2 * Math.PI * 3.8 * t)) * (0.5 + 0.5 * Math.sin(2 * Math.PI * 0.7 * t));
      const f0 = 135 + 14 * Math.sin(2 * Math.PI * 1.4 * t);
      voice = synthVoiceSample(t, f0, 0.055 * syll);
    }

    let hitL = 0, hitR = 0;
    if (inCombat) {
      // Periodic combat impacts every 0.85s + sword clangs + explosion
      const cyc = (t % 0.85);
      const impEnv = cyc < 0.22 ? Math.exp(-cyc / 0.045) : 0;
      const bodyEnv = cyc < 0.45 ? Math.exp(-cyc / 0.14) : 0;
      subPh += (2 * Math.PI * (52 + 48 * impEnv)) / fs;
      const subHit = 0.48 * bodyEnv * Math.sin(subPh);
      const crack = 0.34 * impEnv * (bpL - lpL);
      const clang = 0.22 * impEnv * Math.sin(2 * Math.PI * 2450 * t) * Math.cos(2 * Math.PI * 310 * t);
      const pan = Math.sin(t * 2.3) * 0.55;
      // Combat orchestral/noise swell
      const roarL = 0.16 * bpL + 0.10 * Math.sin(2 * Math.PI * 92 * t);
      const roarR = 0.16 * bpR + 0.10 * Math.sin(2 * Math.PI * 92 * t + 0.4);
      hitL = subHit + (1 + pan) * 0.5 * (crack + clang) + roarL;
      hitR = subHit + (1 - pan) * 0.5 * (crack + clang) + roarR;
      // Loud shout during combat
      if (t >= 6.2 && t < 7.8) {
        const sEnv = Math.max(0, Math.sin(2 * Math.PI * 4.5 * t));
        voice += synthVoiceSample(t, 185 + 20 * Math.sin(3 * t), 0.28 * sEnv);
      }
    }

    L[i] = Math.max(-0.98, Math.min(0.98, quietAmb + tensionMid + voice + hitL));
    R[i] = Math.max(-0.98, Math.min(0.98, quietAmbR + tensionMid + voice + hitR));
  }
  return { L, R, name: "A_combat" };
}

// Scene B: Indoor dialogue (~9.2 LU source LRA, realistic stereo room ambience + alternating centered speech + pauses)
function buildSceneB(fs = 48000, dur = 16) {
  const N = fs * dur, L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(202);
  let aL = 0, aR = 0, dL = 0, dR = 0;
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const nL = rng() * 2 - 1, nR = rng() * 2 - 1;
    aL += 0.08 * (nL - aL); aR += 0.08 * (nR - aR);
    dL += 0.25 * (nL - dL); dR += 0.25 * (nR - dR);
    const ambL = 0.042 * aL + 0.018 * (dL - aL) + 0.012 * Math.sin(2 * Math.PI * 240 * t + 0.3) * (0.5 + 0.5 * Math.sin(0.4 * t));
    const ambR = 0.042 * aR + 0.018 * (dR - aR) + 0.012 * Math.sin(2 * Math.PI * 243 * t + 1.9) * (0.5 + 0.5 * Math.cos(0.4 * t));

    let v = 0;
    const phrase = t % 5.0;
    if (phrase >= 0.5 && phrase < 3.8) {
      const fade = Math.min(1, (phrase - 0.5) / 0.15) * Math.min(1, (3.8 - phrase) / 0.20);
      const syll = Math.pow(Math.max(0, Math.sin(2 * Math.PI * 4.2 * t + 0.4 * Math.sin(1.3 * t))), 0.8);
      const isWhisper = t >= 5 && t < 10;
      const isLoud = t >= 10 && t < 15;
      const lvl = isWhisper ? 0.045 : isLoud ? 0.24 : 0.13;
      const f0 = (t % 10 < 5 ? 132 : 210) + 18 * Math.sin(2 * Math.PI * 1.1 * t);
      v = synthVoiceSample(t, f0, lvl * fade * (0.20 + 0.80 * syll));
    }
    L[i] = ambL + v;
    R[i] = ambR + v;
  }
  return { L, R, name: "B_dialogue" };
}

// Scene C: Musical score / credits (~11.2 LU source LRA, wide pads + centered strings + vibrato vocals + crescendo)
function buildSceneC(fs = 48000, dur = 16) {
  const N = fs * dur, L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(303);
  let pL = 0, pR = 0;
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const nL = rng() * 2 - 1, nR = rng() * 2 - 1;
    pL += 0.06 * (nL - pL); pR += 0.06 * (nR - pR);
    const cresc = 0.22 + 0.78 * (0.5 - 0.5 * Math.cos(Math.PI * Math.min(1, t / 13)));
    const cello = 0.10 * cresc * (Math.sin(2 * Math.PI * 73.4 * t) + 0.55 * Math.sin(2 * Math.PI * 146.8 * t));
    const vib = 1 + 0.014 * Math.sin(2 * Math.PI * 5.6 * t);
    const melody = 0.095 * cresc * (
      Math.sin(2 * Math.PI * 293.7 * vib * t) +
      0.55 * Math.sin(2 * Math.PI * 587.3 * vib * t) +
      0.35 * Math.sin(2 * Math.PI * 1174.7 * vib * t) +
      0.22 * Math.sin(2 * Math.PI * 1762.0 * vib * t)
    );
    const padL = 0.11 * cresc * (
      Math.sin(2 * Math.PI * 220.0 * t + 0.2) +
      0.70 * Math.sin(2 * Math.PI * 440.5 * t + 1.1) +
      0.50 * Math.sin(2 * Math.PI * 881.2 * t + 2.3) +
      0.35 * Math.sin(2 * Math.PI * 1648.0 * t) +
      0.25 * Math.sin(2 * Math.PI * 3120.0 * t)
    ) + 0.025 * cresc * pL;
    const padR = 0.11 * cresc * (
      Math.sin(2 * Math.PI * 220.6 * t + 2.1) +
      0.70 * Math.sin(2 * Math.PI * 439.4 * t + 3.4) +
      0.50 * Math.sin(2 * Math.PI * 879.1 * t + 0.4) +
      0.35 * Math.sin(2 * Math.PI * 1654.0 * t + 1.8) +
      0.25 * Math.sin(2 * Math.PI * 3132.0 * t + 2.7)
    ) + 0.025 * cresc * pR;
    const tc = t % 1.2;
    const timp = (t > 7 && tc < 0.35) ? 0.16 * cresc * Math.exp(-tc / 0.11) * Math.sin(2 * Math.PI * 82 * t) : 0;

    L[i] = Math.max(-0.98, Math.min(0.98, cello + melody + padL + timp));
    R[i] = Math.max(-0.98, Math.min(0.98, cello + melody + padR + timp));
  }
  return { L, R, name: "C_music" };
}

// Scene D (Holdout Validation): dialogue over orchestral bed + lateral SFX + quiet-to-loud swing
function buildSceneD(fs = 48000, dur = 14) {
  const N = fs * dur, L = new Float32Array(N), R = new Float32Array(N);
  const rng = mkRng(404);
  let n1 = 0, n2 = 0;
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    n1 += 0.10 * ((rng() * 2 - 1) - n1);
    n2 += 0.10 * ((rng() * 2 - 1) - n2);
    const bed = 0.06 * (0.4 + 0.6 * Math.sin(Math.PI * Math.min(1, t / 18)));
    const orchL = bed * (Math.sin(2 * Math.PI * 196 * t) + 0.6 * Math.sin(2 * Math.PI * 588 * t + 1.2) + 0.4 * Math.sin(2 * Math.PI * 1480 * t)) + 0.03 * n1;
    const orchR = bed * (Math.sin(2 * Math.PI * 197 * t + 1.9) + 0.6 * Math.sin(2 * Math.PI * 586 * t + 3.1) + 0.4 * Math.sin(2 * Math.PI * 1486 * t + 2.4)) + 0.03 * n2;
    const phrase = t % 5.0;
    const v = (phrase > 0.8 && phrase < 3.6)
      ? synthVoiceSample(t, 155 + 15 * Math.sin(1.6 * t), 0.14 * Math.max(0, Math.sin(2 * Math.PI * 4.0 * t)))
      : 0;
    const sfxT = t % 7.5;
    const sfx = (sfxT > 5.0 && sfxT < 5.35) ? 0.28 * Math.exp(-(sfxT - 5.0) / 0.07) * Math.sin(2 * Math.PI * 1950 * t) : 0;
    L[i] = Math.max(-0.98, Math.min(0.98, orchL + v + 0.9 * sfx));
    R[i] = Math.max(-0.98, Math.min(0.98, orchR + v + 0.1 * sfx));
  }
  return { L, R, name: "D_holdout" };
}

function runWorkletProtocol(WorkletClass, scene, mode, opts = {}) {
  const proc = new WorkletClass();
  const abMatch = opts.abMatch !== undefined ? opts.abMatch : true;
  const speakerMode = opts.speakerMode !== undefined ? opts.speakerMode : 1;
  proc.port.onmessage({
    data: {
      dist: 0.55,
      dolbyAssist: true,
      s8uCal: true,
      landscape: true,
      abMatch,
      cal: {
        mode,
        voiceBody: 1,
        sighDetail: 1,
        planeSep: 1,
        ambClarity: 1,
        subImpact: 1,
      },
    },
  });
  const params = {
    immersion: new Float32Array([opts.immersion ?? 0.54]),
    voice: new Float32Array([opts.voice ?? 0.66]),
    bloom: new Float32Array([0.49]),
    reflections: new Float32Array([0.07]),
    subBody: new Float32Array([0.1584]),
    speakerMode: new Float32Array([speakerMode]),
    dolby20: new Float32Array([speakerMode ? 1 : 0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([opts.lookMode ?? 0]),
  };
  const N = scene.L.length;
  const outL = new Float32Array(N), outR = new Float32Array(N);
  const inB_L = new Float32Array(128), inB_R = new Float32Array(128);
  const outB_L = new Float32Array(128), outB_R = new Float32Array(128);
  const trace = { detGain: [], dlgConf: [], abDb: [], shareHi: [], vocStrict: [] };

  for (let i = 0; i + 128 <= N; i += 128) {
    for (let k = 0; k < 128; k++) {
      inB_L[k] = scene.L[i + k];
      inB_R[k] = scene.R[i + k];
    }
    proc.process([[inB_L, inB_R]], [[outB_L, outB_R]], params);
    for (let k = 0; k < 128; k++) {
      outL[i + k] = outB_L[k];
      outR[i + k] = outB_R[k];
    }
    if ((i & 8191) === 0) {
      trace.detGain.push(proc.detGain || 0);
      trace.dlgConf.push(proc.dlgConf || 0);
      trace.abDb.push(proc.abGainDb || 0);
      trace.shareHi.push(proc.shareHi ?? 1);
      trace.vocStrict.push(proc.vocStrictGate || 0);
    }
  }
  return { outL, outR, trace, proc };
}

function compareQuietLoud(srcWin, v66Win, nextWin, v66Lufs, nextLufs) {
  // Align Next to v66 at equal integrated LUFS to isolate dynamic contrast compression
  const eqOffset = v66Lufs - nextLufs;
  const idx = srcWin.map((v, i) => ({ v, i })).filter((o) => o.v > -65).sort((a, b) => a.v - b.v);
  const k = Math.max(1, Math.floor(idx.length * 0.15));
  const quietIdx = idx.slice(0, k).map((o) => o.i);
  const loudIdx = idx.slice(-k).map((o) => o.i);
  const meanDiff = (arr) => arr.reduce((s, i) => s + ((nextWin[i] + eqOffset) - v66Win[i]), 0) / arr.length;
  return { quietDeltaDb: meanDiff(quietIdx), loudDeltaDb: meanDiff(loudIdx) };
}

function measureImpulseLatency(fsRate, mode, strictRef = false, refBypass = false) {
  const Cls = loadWorkletClass(fsRate);
  const proc = new Cls();
  proc.port.onmessage({
    data: {
      dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch: false,
      strictRef, refBypass,
      cal: { mode, voiceBody: 1, sighDetail: 1, planeSep: 1, ambClarity: 1, subImpact: 1 },
    },
  });
  const params = {
    immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]),
    bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]),
    subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]),
  };
  const N = 8192, impPos = 2048;
  const outL = new Float32Array(N);
  const bInL = new Float32Array(128), bInR = new Float32Array(128);
  const bOutL = new Float32Array(128), bOutR = new Float32Array(128);
  for (let i = 0; i + 128 <= N; i += 128) {
    bInL.fill(0); bInR.fill(0);
    // Warmup tiny non-zero sample so idle sleep doesn't arm wake fade
    if (i < impPos) { bInL[0] = 1e-4; bInR[0] = 1e-4; }
    if (impPos >= i && impPos < i + 128) { bInL[impPos - i] = 0.5; bInR[impPos - i] = 0.5; }
    proc.process([[bInL, bInR]], [[bOutL, bOutR]], params);
    for (let k = 0; k < 128; k++) outL[i + k] = bOutL[k];
  }
  let pk = 0, pkIdx = -1;
  for (let i = impPos; i < N; i++) {
    const a = Math.abs(outL[i]);
    if (a > pk) { pk = a; pkIdx = i; }
  }
  return pkIdx - impPos;
}

// Point 5: Bass vs Impact Taxonomy
function runBassTaxonomy(WorkletClass) {
  const fs = 48000, dur = 3.0, N = fs * dur;
  const tests = [
    ["Contrabass_55Hz_held", (t) => 0.22 * Math.sin(2 * Math.PI * 55 * t) * Math.min(1, t / 0.3)],
    ["Kick_60Hz_hits", (t) => { const c = t % 0.6; return c < 0.16 ? 0.45 * Math.exp(-c / 0.035) * Math.sin(2 * Math.PI * (55 + 55 * Math.exp(-c / 0.02)) * c) : 0; }],
    ["Explosion_burst", (t, rng) => { const c = (t - 0.8); return (c >= 0 && c < 0.9) ? (0.42 * Math.exp(-c / 0.22) * Math.sin(2 * Math.PI * 42 * c) + 0.22 * Math.exp(-c / 0.08) * (rng() * 2 - 1)) : 0; }],
    ["Engine_drone_70Hz", (t) => 0.20 * (Math.sin(2 * Math.PI * 70 * t) + 0.4 * Math.sin(2 * Math.PI * 140 * t))],
    ["Sub_riser_slow", (t) => 0.35 * Math.pow(Math.min(1, t / 2.6), 2.2) * Math.sin(2 * Math.PI * (45 + 35 * t / 2.6) * t)],
    ["Deep_voice_105Hz", (t) => synthVoiceSample(t, 105, 0.18 * Math.max(0, Math.sin(2 * Math.PI * 4.0 * t)))],
  ];
  const rows = [];
  for (const [name, fn] of tests) {
    const rng = mkRng(777);
    const L = new Float32Array(N), R = new Float32Array(N);
    for (let i = 0; i < N; i++) { const v = fn(i / fs, rng); L[i] = v; R[i] = v; }
    const proc = new WorkletClass();
    proc.port.onmessage({ data: { dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch: false, cal: { mode: "next", voiceBody: 1, sighDetail: 1, planeSep: 1, ambClarity: 1, subImpact: 1 } } });
    const params = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
    let maxTdA = 0, maxBAtt = 0, maxPk = 0, maxDlg = 0;
    const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
    for (let i = 0; i + 128 <= N; i += 128) {
      for (let k = 0; k < 128; k++) { iL[k] = L[i + k]; iR[k] = R[i + k]; }
      proc.process([[iL, iR]], [[oL, oR]], params);
      if (i >= fs * 0.4) {
        if (proc.tdA > maxTdA) maxTdA = proc.tdA;
        if (proc.bAtt > maxBAtt) maxBAtt = proc.bAtt;
        if (proc.dlgConf > maxDlg) maxDlg = proc.dlgConf;
        for (let k = 0; k < 128; k++) {
          const p = Math.max(Math.abs(oL[k]), Math.abs(oR[k]));
          if (p > maxPk) maxPk = p;
        }
      }
    }
    rows.push({ name, maxTdA: +maxTdA.toFixed(3), maxBAtt: +maxBAtt.toFixed(3), maxDlg: +maxDlg.toFixed(3), maxPk: +maxPk.toFixed(4) });
  }
  return rows;
}

// Point 6: Stereo Motion Trajectory Check (TraverseeImmersionWorklet ctrl[3]/ctrl[5] + AuraScene.place)
function runMotionChecks(WorkletClass, AuraSceneClass) {
  const fs = 48000;
  // 1. TraverseeImmersionWorklet ctrl[3] lateral tracking + ctrl[5] hard cut + 150 ms occlusion stability
  const proc = new WorkletClass();
  proc.port.onmessage({ data: { dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch: false, cal: { mode: "next" } } });
  const params = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
  const N = Math.round(fs * 2.0);
  const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
  const c0 = new Float32Array(128), c1 = new Float32Array(128), c2 = new Float32Array(128), c3 = new Float32Array(128), c4 = new Float32Array(128), c5 = new Float32Array(128);
  let posAtLeft = 0, posAfterCut16ms = 0, maxJumpDuringSweep = 0, prevLat = 0;
  for (let i = 0; i + 128 <= N; i += 128) {
    const t = i / fs;
    for (let k = 0; k < 128; k++) {
      const tk = (i + k) / fs;
      const sig = 0.15 * Math.sin(2 * Math.PI * 650 * tk);
      iL[k] = sig; iR[k] = sig;
      // 0..0.8s smooth crossing vehicle left(-0.8) -> right(+0.8); 0.8..1.2s steady left(-0.8); 1.2s hard cut to right(+0.8)
      const lat = tk < 0.8 ? (-0.8 + 2.0 * tk) : (tk < 1.2 ? -0.8 : 0.8);
      c3[k] = lat;
      c5[k] = (tk >= 1.2 && tk < 1.204) ? 1.0 : 0.0;
    }
    proc.process([[iL, iR], [c0, c1, c2, c3, c4, c5]], [[oL, oR]], params);
    if (t > 0.1 && t < 0.78) {
      const jump = Math.abs(proc.ctrlLat - prevLat);
      if (jump > maxJumpDuringSweep) maxJumpDuringSweep = jump;
    }
    prevLat = proc.ctrlLat;
    if (Math.abs(t - 1.19) < 0.004) posAtLeft = proc.ctrlLat;
    if (Math.abs(t - 1.216) < 0.004) posAfterCut16ms = proc.ctrlLat;
  }
  const cutReachPct = ((posAfterCut16ms - posAtLeft) / (0.8 - posAtLeft)) * 100;

  // 2. AuraScene.place mono-center stability & off-center placement check
  const scene = new AuraSceneClass();
  scene.port.onmessage({ data: { tablet: true, voice: 0.66, ambience: true, expand: false, render: { spread: 2.2, x: 0, d: 0.55, gamma: 0.8, rear: 0.3, height: 0.2, rearAmb: 0.2, amb: 1.7, exag: 0.4 } } });
  const aOut = [new Float32Array(128), new Float32Array(128), new Float32Array(128), new Float32Array(128), new Float32Array(128), new Float32Array(128)];
  let monoDiffSq = 0, monoMidSq = 0, rightPanL = 0, rightPanR = 0;
  for (let b = 0; b < 80; b++) {
    for (let k = 0; k < 128; k++) {
      const tk = (b * 128 + k) / fs;
      const v = 0.2 * Math.sin(2 * Math.PI * 1000 * tk);
      if (b < 40) { iL[k] = v; iR[k] = v; } // centered mono
      else { iL[k] = 0.25 * v; iR[k] = 1.0 * v; } // panned right
    }
    scene.process([[iL, iR]], [aOut]);
    if (b >= 15 && b < 40) {
      for (let k = 0; k < 128; k++) {
        const d = aOut[0][k] - aOut[1][k], m = 0.5 * (aOut[0][k] + aOut[1][k]);
        monoDiffSq += d * d; monoMidSq += m * m;
      }
    } else if (b >= 55) {
      for (let k = 0; k < 128; k++) {
        rightPanL += aOut[0][k] * aOut[0][k];
        rightPanR += aOut[1][k] * aOut[1][k];
      }
    }
  }
  const monoLeakDb = 10 * Math.log10((monoDiffSq + 1e-18) / (monoMidSq + 1e-18));
  const rightBiasDb = 10 * Math.log10((rightPanR + 1e-18) / (rightPanL + 1e-18));

  // 3. Brief 150 ms occlusion stability + speaker change tracking
  const occProc = new WorkletClass();
  occProc.port.onmessage({ data: { dist: 0.55, dolbyAssist: true, s8uCal: true, landscape: true, abMatch: false, cal: { mode: "next" } } });
  let latBeforeOcc = 0, latEndOcc = 0, spkChgMax = 0;
  for (let i = 0; i + 128 <= Math.round(fs * 1.4); i += 128) {
    const t = i / fs;
    for (let k = 0; k < 128; k++) {
      const tk = (i + k) / fs;
      // Speaker switches from male 125 Hz (<0.7s) to female 235 Hz (>=0.7s)
      const f0 = tk < 0.7 ? 125 : 235;
      const syl = 0.25 + 0.75 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 4.0 * tk)), 0.8);
      const v = synthVoiceSample(tk, f0, 0.18 * syl);
      iL[k] = v; iR[k] = v;
      // Steady right pan (+0.65) with brief 150 ms occlusion dropout to 0 at [0.40, 0.55]
      c3[k] = (tk >= 0.40 && tk < 0.55) ? 0.0 : 0.65;
      c5[k] = 0.0;
    }
    occProc.process([[iL, iR], [c0, c1, c2, c3, c4, c5]], [[oL, oR]], params);
    if (Math.abs(t - 0.39) < 0.004) latBeforeOcc = occProc.ctrlLat;
    if (Math.abs(t - 0.54) < 0.004) latEndOcc = occProc.ctrlLat;
    if (occProc.speakerChange > spkChgMax) spkChgMax = occProc.speakerChange;
  }
  return {
    maxJumpDuringSweep: +maxJumpDuringSweep.toFixed(4),
    cutReachPct: +cutReachPct.toFixed(1),
    monoLeakDb: +monoLeakDb.toFixed(1),
    rightBiasDb: +rightBiasDb.toFixed(2),
    latBeforeOcc: +latBeforeOcc.toFixed(3),
    latEndOcc: +latEndOcc.toFixed(3),
    speakerCount: occProc.speakerCount,
  };
}

// Point 4b: Verify computeLightLatencyFrames in 05-hud-and-shield.js matches measured worklet latency (<= 1 sample)
function runLatencyAlignmentCheck() {
  const hudSrc = fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/05-hud-and-shield.js"), "utf8");
  const fnMatch = hudSrc.match(/function computeLightLatencyFrames\([\s\S]*?\n    \}/);
  if (!fnMatch) throw new Error("computeLightLatencyFrames not found in 05-hud-and-shield.js");
  const computeLightLatencyFrames = vm.runInNewContext(`(${fnMatch[0]})`, { Math, isFinite });
  const rows = [];
  for (const fsRate of [44100, 48000, 96000]) {
    const lNext = measureImpulseLatency(fsRate, "next", false, false);
    const lStrict = measureImpulseLatency(fsRate, "next", true, false);
    const lV66 = measureImpulseLatency(fsRate, "v66", false, false);
    const lRefByp = measureImpulseLatency(fsRate, "next", false, true);
    const predNext = computeLightLatencyFrames(fsRate, true, "next", false);
    const predCustom = computeLightLatencyFrames(fsRate, true, "custom", false);
    const predV66 = computeLightLatencyFrames(fsRate, true, "v66", false);
    const predCur = computeLightLatencyFrames(fsRate, true, "current", false);
    const predRef = computeLightLatencyFrames(fsRate, true, "ref", false);
    rows.push({
      fsRate, lNext, lStrict, lV66, lRefByp,
      predNext, predCustom, predV66, predCur, predRef,
      errNext: Math.abs(predNext - lNext),
      errV66: Math.abs(predV66 - lV66),
      errRef: Math.abs(predRef - lRefByp),
    });
  }
  return rows;
}

// Point 5b: Simultaneous voice + kick & impactAttackMs / impactBodyMs responsiveness
function runBassControlsAndVoiceMix(WorkletClass) {
  const fs = 48000, N = fs * 2;
  const L = new Float32Array(N), R = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const syl = 0.25 + 0.75 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 4.0 * t)), 0.8);
    const voice = synthVoiceSample(t, 145 + 12 * Math.sin(2 * t), 0.16 * syl);
    const c = t % 0.6;
    const kick = c < 0.16 ? 0.42 * Math.exp(-c / 0.035) * Math.sin(2 * Math.PI * (55 + 45 * Math.exp(-c / 0.02)) * c) : 0;
    L[i] = voice + kick; R[i] = voice + kick;
  }
  const runCfg = (atkMs, bodyMs) => {
    const p = new WorkletClass();
    p.port.onmessage({ data: { dist: 0.55, s8uCal: true, landscape: true, abMatch: false, impactAttackMs: atkMs, impactBodyMs: bodyMs, cal: { mode: "next" } } });
    const params = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.07]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
    const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
    let sumBAtt = 0, maxBAtt = 0, maxDlg = 0, cnt = 0;
    for (let i = 0; i + 128 <= N; i += 128) {
      iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
      p.process([[iL, iR]], [[oL, oR]], params);
      if (i >= fs * 0.5) {
        sumBAtt += p.bAtt;
        if (p.bAtt > maxBAtt) maxBAtt = p.bAtt;
        if (p.dlgConf > maxDlg) maxDlg = p.dlgConf;
        cnt++;
      }
    }
    return { avgBAtt: +(sumBAtt / cnt).toFixed(4), maxBAtt: +maxBAtt.toFixed(3), maxDlg: +maxDlg.toFixed(3), tdDecA: p.tdDecA, bDec: p.bDec };
  };
  const tight = runCfg(3.0, 40.0);
  const full = runCfg(10.0, 120.0);
  return { tight, full };
}

// Point 7: Click-free cpuQualityTier transitions (2 -> 1 -> 0 -> 2) & governor hysteresis check
function runCpuTierCheck(WorkletClass) {
  const sr = 48000, N = sr * 2;
  const L = new Float32Array(N), R = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    const t = i / sr;
    const syl = 0.25 + 0.75 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 4.0 * t)), 0.8);
    const v = synthVoiceSample(t, 150, 0.16 * syl);
    const side = 0.08 * Math.sin(2 * Math.PI * 520 * t) + 0.05 * Math.sin(2 * Math.PI * 2200 * t);
    L[i] = v + side; R[i] = v - side;
  }
  const proc = new WorkletClass();
  proc.port.onmessage({ data: { dist: 0.55, s8uCal: true, landscape: true, abMatch: false, cpuQualityTier: 2, cal: { mode: "next" } } });
  const params = { immersion: new Float32Array([0.54]), voice: new Float32Array([0.66]), bloom: new Float32Array([0.49]), reflections: new Float32Array([0.14]), subBody: new Float32Array([0.1584]), speakerMode: new Float32Array([1]), dolby20: new Float32Array([1]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]) };
  const iL = new Float32Array(128), iR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
  const outL = new Float32Array(N), outR = new Float32Array(N);
  let maxSwitchStep = 0, prevL = 0, prevR = 0, nonFinite = 0;
  for (let i = 0; i + 128 <= N; i += 128) {
    if (i === Math.floor(0.5 * sr)) proc.port.onmessage({ data: { cpuQualityTier: 1 } });
    if (i === Math.floor(1.0 * sr)) proc.port.onmessage({ data: { cpuQualityTier: 0 } });
    if (i === Math.floor(1.5 * sr)) proc.port.onmessage({ data: { cpuQualityTier: 2 } });
    iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
    proc.process([[iL, iR]], [[oL, oR]], params);
    const nearSwitch = Math.abs(i - 0.5 * sr) < 256 || Math.abs(i - 1.0 * sr) < 256 || Math.abs(i - 1.5 * sr) < 256;
    for (let k = 0; k < 128; k++) {
      const a = oL[k], b = oR[k];
      if (!Number.isFinite(a) || !Number.isFinite(b)) nonFinite++;
      if (nearSwitch && i + k > 0) {
        const st = Math.max(Math.abs(a - prevL), Math.abs(b - prevR));
        if (st > maxSwitchStep) maxSwitchStep = st;
      }
      prevL = a; prevR = b;
      outL[i + k] = a; outR[i + k] = b;
    }
  }
  // Compare steady-state Mid vocal energy across Tier 2 vs Tier 0
  const measureMidRms = (tier) => {
    const p = new WorkletClass();
    p.port.onmessage({ data: { dist: 0.55, s8uCal: true, landscape: true, abMatch: false, cpuQualityTier: tier, cal: { mode: "next" } } });
    let e = 0, cnt = 0;
    for (let i = 0; i + 128 <= sr; i += 128) {
      iL.set(L.subarray(i, i + 128)); iR.set(R.subarray(i, i + 128));
      p.process([[iL, iR]], [[oL, oR]], params);
      if (i >= sr * 0.4) {
        for (let k = 0; k < 128; k++) { const m = 0.5 * (oL[k] + oR[k]); e += m * m; cnt++; }
      }
    }
    return 10 * Math.log10(e / Math.max(1, cnt) + 1e-18);
  };
  const midDiffTier2vs0Db = Math.abs(measureMidRms(2) - measureMidRms(0));

  // Verify governor hysteresis in 05-hud-and-shield.js
  const hudSrc = fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/05-hud-and-shield.js"), "utf8");
  const govMatch = hudSrc.match(/var cpuGov = \{[\s\S]*?\n  function updateCpuQualityGovernor\([\s\S]*?\n  \}/);
  if (!govMatch) throw new Error("updateCpuQualityGovernor not found in 05-hud-and-shield.js");
  let simNow = 1000, simCtxTime = 1.0, applyCalls = 0, simTotal = 0, simDrop = 0;
  const govSandbox = {
    performance: { now: () => simNow },
    document: { hidden: false },
    ctx: { outputLatency: 0.18, get currentTime() { return simCtxTime; } },
    chains: [{ apply: () => { applyCalls++; } }],
    Math, isFinite,
  };
  vm.runInNewContext(govMatch[0], govSandbox);
  const mockVid = [{
    paused: false, ended: false, currentSrc: "https://test/v.mp4",
    getVideoPlaybackQuality: () => ({ totalVideoFrames: simTotal, droppedVideoFrames: simDrop }),
  }];
  // Baseline tick + 12 calm ticks at steady 180 ms Bluetooth latency -> MUST stay at Tier 2
  govSandbox.updateCpuQualityGovernor(mockVid, true);
  let minTierBt180 = 2;
  for (let t = 0; t < 12; t++) {
    simNow += 500; simCtxTime += 0.5; simTotal += 25;
    govSandbox.updateCpuQualityGovernor(mockVid, true);
    if (govSandbox.cpuGov.tier < minTierBt180) minTierBt180 = govSandbox.cpuGov.tier;
  }
  // Brief 2-tick spike must NOT downscale (hysteresis)
  for (let t = 0; t < 2; t++) { simNow += 500; simCtxTime += 0.5; simTotal += 25; simDrop += 3; govSandbox.updateCpuQualityGovernor(mockVid, true); }
  const tierAfterBriefSpike = govSandbox.cpuGov.tier;
  // Sustained mild drop (4%) for 8 ticks -> downscale 2 -> 1
  for (let t = 0; t < 8; t++) { simNow += 500; simCtxTime += 0.5; simTotal += 25; simDrop += 1; govSandbox.updateCpuQualityGovernor(mockVid, true); }
  const tierAfterSustainedMild = govSandbox.cpuGov.tier;
  // Cooldown (8 ticks) + sustained heavy drop (12%) -> downscale 1 -> 0
  for (let t = 0; t < 16; t++) { simNow += 500; simCtxTime += 0.5; simTotal += 25; simDrop += 3; govSandbox.updateCpuQualityGovernor(mockVid, true); }
  const tierAfterHeavy = govSandbox.cpuGov.tier;
  // Recovery at steady 180 ms Bluetooth latency: cooldown (8) + calm hold (24) -> upscale 0 -> 1
  for (let t = 0; t < 34; t++) { simNow += 500; simCtxTime += 0.5; simTotal += 25; govSandbox.updateCpuQualityGovernor(mockVid, true); }
  const tierAfterCalm1 = govSandbox.cpuGov.tier;

  return {
    nonFinite,
    maxSwitchStep: +maxSwitchStep.toFixed(4),
    midDiffTier2vs0Db: +midDiffTier2vs0Db.toFixed(3),
    minTierBt180,
    tierAfterBriefSpike,
    tierAfterSustainedMild,
    tierAfterHeavy,
    tierAfterCalm1,
    applyCalls,
  };
}

// === RUN FULL BENCHMARK ===
const ASSERT = process.argv.includes("--assert");
const WorkletClass = loadWorkletClass(48000);
const AuraSceneClass = loadAuraSceneClass(48000);
const scenes = [buildSceneA(), buildSceneB(), buildSceneC(), buildSceneD()];
const sceneResults = {};

console.log("=== AURA CINE NEXT — 7-POINT FORENSIC BENCHMARK (SYNTHETIC COMPARABLE SCENES) ===");
console.log("Protocol: imm=0.54 voice=0.66 bloom=0.49 refl=0.07 sub=0.1584 spk=1 d20=1 vol=0.6 look=0 s8u=1 ab=1\n");

for (const sc of scenes) {
  const srcM = analyzeEbu(sc.L, sc.R);
  const rV66 = runWorkletProtocol(WorkletClass, sc, "v66");
  const rNext = runWorkletProtocol(WorkletClass, sc, "next");
  const rNextNoAb = runWorkletProtocol(WorkletClass, sc, "next", { abMatch: false });
  const rNextHp = runWorkletProtocol(WorkletClass, sc, "next", { speakerMode: 0 });
  const v66M = analyzeEbu(rV66.outL, rV66.outR);
  const nextM = analyzeEbu(rNext.outL, rNext.outR);
  const noAbM = analyzeEbu(rNextNoAb.outL, rNextNoAb.outR);
  const hpM = analyzeEbu(rNextHp.outL, rNextHp.outR);
  const ql = compareQuietLoud(srcM.winDb, v66M.winDb, nextM.winDb, v66M.lufs, nextM.lufs);

  const smV66 = v66M.sideMidDb - srcM.sideMidDb;
  const smNext = nextM.sideMidDb - srcM.sideMidDb;
  const smHp = hpM.sideMidDb - srcM.sideMidDb;
  const avg = (a) => a.reduce((x, y) => x + y, 0) / Math.max(1, a.length);
  sceneResults[sc.name] = {
    srcM, v66M, nextM, noAbM, hpM, ql, smV66, smNext, smHp,
    avgDet: avg(rNext.trace.detGain),
    avgDlg: avg(rNext.trace.dlgConf),
    avgAb: avg(rNext.trace.abDb),
    minShHi: Math.min(...rNext.trace.shareHi),
  };

  console.log(`[${sc.name}]`);
  console.log(`  LUFS        : src=${srcM.lufs.toFixed(2)} | v66=${v66M.lufs.toFixed(2)} | next=${nextM.lufs.toFixed(2)} | delta(Next-v66)=${(nextM.lufs - v66M.lufs).toFixed(2)} LU`);
  console.log(`  LRA (LU)    : src=${srcM.lra.toFixed(2)} | v66=${v66M.lra.toFixed(2)} | next=${nextM.lra.toFixed(2)} | quiet15%=${ql.quietDeltaDb >= 0 ? "+" : ""}${ql.quietDeltaDb.toFixed(2)} dB | loud15%=${ql.loudDeltaDb >= 0 ? "+" : ""}${ql.loudDeltaDb.toFixed(2)} dB`);
  console.log(`  Side/Mid dB : v66=${smV66 >= 0 ? "+" : ""}${smV66.toFixed(2)} | next=${smNext >= 0 ? "+" : ""}${smNext.toFixed(2)} (vs v66: ${(smNext - smV66).toFixed(2)} dB) | nextHP=${smHp >= 0 ? "+" : ""}${smHp.toFixed(2)}`);
  console.log(`  TruePeak    : next(ab=1)=${nextM.tpDb.toFixed(2)} dBTP | next(ab=0)=${noAbM.tpDb.toFixed(2)} dBTP | nextHP=${hpM.tpDb.toFixed(2)} dBTP`);
  if (TRACE) {
    console.log(`  Trace(Next) : avgDet=${sceneResults[sc.name].avgDet.toFixed(3)} avgDlg=${sceneResults[sc.name].avgDlg.toFixed(3)} avgAb=${sceneResults[sc.name].avgAb.toFixed(2)} dB minShHi=${sceneResults[sc.name].minShHi.toFixed(2)}`);
  }
}

console.log("\n=== POINT 4 : IMPULSE LATENCY & GRAPH ALIGNMENT (SAMPLES) ===");
const latRows = runLatencyAlignmentCheck();
for (const r of latRows) {
  console.log(`  @${r.fsRate}Hz: next=${r.lNext}(pred=${r.predNext},err=${r.errNext}) | strictRef=${r.lStrict} | v66=${r.lV66}(pred=${r.predV66},err=${r.errV66}) | refBypass=${r.lRefByp}(pred=${r.predRef},err=${r.errRef})`);
}

console.log("\n=== POINT 5 : BASS VS IMPACT TAXONOMY & CONTROLS (NEXT, ab=0) ===");
const bassRows = runBassTaxonomy(WorkletClass);
for (const r of bassRows) {
  console.log(`  ${r.name.padEnd(22)} tdA=${r.maxTdA} | bAtt=${r.maxBAtt} | dlg=${r.maxDlg} | outPk=${r.maxPk}`);
}
const bassMix = runBassControlsAndVoiceMix(WorkletClass);
console.log("  Voice+Kick & Attack/Body:", JSON.stringify(bassMix));

console.log("\n=== POINT 6 : STEREO MOTION & AURASCENE TRAJECTORY ===");
const motionRes = runMotionChecks(WorkletClass, AuraSceneClass);
console.log(" ", JSON.stringify(motionRes));

console.log("\n=== POINT 7 : ADAPTIVE CPU QUALITY TIER & GOVERNOR ===");
const cpuRes = runCpuTierCheck(WorkletClass);
console.log(" ", JSON.stringify(cpuRes));

if (ASSERT) {
  const failures = [];
  const check = (cond, msg) => { if (!cond) failures.push(msg); };
  // Point 1 & 4a: Combat contrast + True-Peak <= -1.0 dBTP everywhere
  check(sceneResults.A_combat.nextM.tpDb <= -1.0 && sceneResults.A_combat.noAbM.tpDb <= -1.0 && sceneResults.A_combat.hpM.tpDb <= -1.0, "Point 4a: A_combat True-Peak exceeded -1.0 dBTP");
  check(sceneResults.C_music.nextM.tpDb <= -1.0 && sceneResults.C_music.noAbM.tpDb <= -1.0 && sceneResults.C_music.hpM.tpDb <= -1.0, "Point 4a: C_music True-Peak exceeded -1.0 dBTP");
  check(Math.abs(sceneResults.A_combat.nextM.lufs - sceneResults.A_combat.v66M.lufs) <= 0.35, `Point 4: A_combat A/B spread > 0.35 LU (${(sceneResults.A_combat.nextM.lufs - sceneResults.A_combat.v66M.lufs).toFixed(2)})`);
  // Account for s8uEq (58 Hz HPF + 102 Hz +1.75 dB) and frozen v66 expansion (+0.53 dB loud / -2.31 dB quiet vs src)
  // while keeping strict protection against real dynamic compression relative to the source.
  check(
    sceneResults.A_combat.ql.quietDeltaDb <= 1.30 && sceneResults.A_combat.nextM.lra >= sceneResults.A_combat.srcM.lra - 1.2,
    `Point 1: A_combat quiet15% lift > +1.30 dB or LRA collapsed (${sceneResults.A_combat.ql.quietDeltaDb.toFixed(2)} dB, LRA ${sceneResults.A_combat.nextM.lra.toFixed(2)} vs src ${sceneResults.A_combat.srcM.lra.toFixed(2)})`
  );
  // Point 2: Dialogue Side/Mid recovery & A/B loudness
  check(sceneResults.B_dialogue.smNext > sceneResults.B_dialogue.smV66 + 0.5, `Point 2: B_dialogue Side/Mid should exceed v66 +0.5 dB (got ${(sceneResults.B_dialogue.smNext - sceneResults.B_dialogue.smV66).toFixed(2)} dB)`);
  check(Math.abs(sceneResults.B_dialogue.nextM.lufs - sceneResults.B_dialogue.v66M.lufs) <= 0.35, `Point 4: B_dialogue A/B spread > 0.35 LU (${(sceneResults.B_dialogue.nextM.lufs - sceneResults.B_dialogue.v66M.lufs).toFixed(2)})`);
  // Point 3: Music Side/Mid breadth & reduced false dialogue
  check(sceneResults.C_music.smNext >= sceneResults.C_music.smV66 + 0.3, `Point 3: C_music Side/Mid should exceed v66 +0.3 dB (got ${(sceneResults.C_music.smNext - sceneResults.C_music.smV66).toFixed(2)} dB)`);
  check(sceneResults.C_music.avgDlg <= 0.22, `Point 3: C_music avgDlg false positive > 0.22 (${sceneResults.C_music.avgDlg.toFixed(3)})`);
  // Point 4b: Latency alignment <= 1 sample @ 44.1, 48 & 96 kHz + 0 added latency on v66
  for (const r of latRows) {
    const expV66 = r.fsRate >= 90000 ? 1024 : 512;
    check(r.errNext <= 1 && r.errV66 === 0 && r.errRef === 0 && r.lV66 === expV66, `Point 4b: Latency alignment mismatch @${r.fsRate}Hz`);
  }
  // Point 5: Bass taxonomy & voice+kick + separate Attack/Body decay
  const byName = Object.fromEntries(bassRows.map((r) => [r.name, r]));
  check(byName.Contrabass_55Hz_held.maxDlg <= 0.05 && byName.Contrabass_55Hz_held.maxTdA <= 0.05, "Point 5: Contrabass false trigger");
  check(byName.Kick_60Hz_hits.maxBAtt >= 0.6 && byName.Kick_60Hz_hits.maxDlg <= 0.10, "Point 5: Kick taxonomy failed");
  check(byName.Explosion_burst.maxBAtt >= 0.6 && byName.Explosion_burst.maxTdA >= 0.20 && byName.Explosion_burst.maxDlg <= 0.25, "Point 5: Explosion impact detection or vocal false-positive guard failed");
  check(byName.Engine_drone_70Hz.maxDlg <= 0.05 && byName.Engine_drone_70Hz.maxTdA <= 0.05, "Point 5: Engine drone false trigger");
  check(byName.Sub_riser_slow.maxDlg <= 0.05 && byName.Sub_riser_slow.maxTdA <= 0.05, "Point 5: Sub riser false trigger");
  check(byName.Deep_voice_105Hz.maxDlg >= 0.05 && byName.Deep_voice_105Hz.maxTdA <= 0.05, "Point 5: Deep voice 105 Hz not detected cleanly");
  check(bassMix.tight.maxBAtt >= 0.5 && bassMix.tight.maxDlg >= 0.25 && bassMix.full.bDec > bassMix.tight.bDec && bassMix.full.tdDecA > bassMix.tight.tdDecA, "Point 5: Voice+Kick or Attack/Body controls failed");
  // Point 6: Stereo motion trajectories
  check(motionRes.maxJumpDuringSweep <= 0.02, `Point 6: Sweep jump too large (${motionRes.maxJumpDuringSweep})`);
  check(motionRes.cutReachPct >= 75, `Point 6: Hard cut reach < 75% (${motionRes.cutReachPct}%)`);
  check(motionRes.monoLeakDb <= -60, `Point 6: AuraScene mono leak too high (${motionRes.monoLeakDb} dB)`);
  check(motionRes.rightBiasDb >= 3.0, `Point 6: AuraScene right pan bias too weak (${motionRes.rightBiasDb} dB)`);
  check(motionRes.speakerCount >= 1, `Point 6: Speaker change detector did not trigger (${motionRes.speakerCount})`);
  // Point 7: Click-free cpuQualityTier & Bluetooth-safe governor hysteresis
  check(cpuRes.nonFinite === 0 && cpuRes.maxSwitchStep < 0.25 && cpuRes.midDiffTier2vs0Db <= 0.15, `Point 7: cpuQualityTier transition artifact (${JSON.stringify(cpuRes)})`);
  check(cpuRes.minTierBt180 === 2 && cpuRes.tierAfterBriefSpike === 2 && cpuRes.tierAfterSustainedMild === 1 && cpuRes.tierAfterHeavy === 0 && cpuRes.tierAfterCalm1 === 1, `Point 7: Governor hysteresis failed (${JSON.stringify(cpuRes)})`);

  if (failures.length > 0) {
    console.error("\n[7-POINT ASSERTIONS FAILED]:");
    for (const f of failures) console.error("  - " + f);
    process.exit(1);
  }
  console.log("\nAll 7-point forensic behavioral assertions PASSED.");
}

