#!/usr/bin/env node
/**
 * bench-stream-adapt.mjs
 *
 * Multi-source real-time stream adaptation & Next 11 Heritage refinement benchmark.
 * Validates both Aura Next 11 Heritage (calMode=3, spk=1, heritage=true)
 * and Sur-Mesure (calMode=2, spk=1) across heterogeneous video profiles,
 * while guaranteeing strict 0.00e+0 bit-isolation on v66, Actuel, Next Casque/BT, and Next 10.
 *
 * Usage:
 *   node scripts/bench-stream-adapt.mjs [--assert]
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

function mkRng(seed = 4242) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function synthVoice(t, f0Base, env, opts = {}) {
  if (env < 1e-5) return 0;
  const dark = opts.dark || 0;
  const harsh = opts.harsh || 0;
  const df = opts.df !== undefined ? opts.df : 16;
  const fm = opts.fm !== undefined ? opts.fm : 0.65;
  const f0 = f0Base + df * Math.sin(2 * Math.PI * fm * t);
  const ph = 2 * Math.PI * f0Base * t - (df / fm) * Math.cos(2 * Math.PI * fm * t);
  let v = 0;
  for (let h = 1; h <= 24; h++) {
    const fh = f0 * h;
    if (fh > 9000) break;
    const wLow = (1 + 1.45 * dark) * Math.exp(-0.5 * Math.pow((fh - 340) / 145, 2));
    const wF1 = (1 + 0.55 * dark) * Math.exp(-0.5 * Math.pow((fh - 540) / 170, 2));
    const wF2 = (1 - 0.78 * dark) * Math.exp(-0.5 * Math.pow((fh - 1750) / 360, 2));
    const wF3 = (1 - 0.82 * dark + 1.85 * harsh) * Math.exp(-0.5 * Math.pow((fh - 3300) / 460, 2));
    const wAir = (1 - 0.85 * dark) * 0.42 * Math.exp(-0.5 * Math.pow((fh - 5600) / 900, 2));
    const w = (0.14 / Math.sqrt(h)) + 0.50 * wLow + 0.50 * wF1 + 0.58 * wF2 + 0.44 * wF3 + wAir;
    v += w * Math.sin(h * ph + 0.41 * h * h);
  }
  return env * v * 0.20;
}

function synthMusicStereo(t, rand, width = 1.0, bright = 1.0) {
  const padL =
    0.18 * Math.sin(2 * Math.PI * 110 * t) +
    0.16 * Math.sin(2 * Math.PI * 220 * t + 0.4) +
    0.14 * Math.sin(2 * Math.PI * 330 * t + 0.9) +
    0.11 * bright * Math.sin(2 * Math.PI * 660 * t + 1.4) +
    0.07 * bright * Math.sin(2 * Math.PI * 1320 * t + 2.1) +
    0.045 * bright * Math.sin(2 * Math.PI * 2640 * t + 0.7);
  const padR =
    0.18 * Math.sin(2 * Math.PI * 110 * t + 0.15) +
    0.16 * Math.sin(2 * Math.PI * 220.4 * t + 1.8) +
    0.14 * Math.sin(2 * Math.PI * 329.3 * t + 2.4) +
    0.11 * bright * Math.sin(2 * Math.PI * 661.2 * t + 0.2) +
    0.07 * bright * Math.sin(2 * Math.PI * 1317 * t + 1.1) +
    0.045 * bright * Math.sin(2 * Math.PI * 2648 * t + 2.6);
  const nL = (rand() * 2 - 1) * 0.014 * bright;
  const nR = (rand() * 2 - 1) * 0.014 * bright;
  const m = 0.5 * ((padL + nL) + (padR + nR));
  const s = 0.5 * ((padL + nL) - (padR + nR)) * width;
  return [m + s, m - s];
}

function bandEnergy(buf, fs, fLo, fHi) {
  const N = buf.length;
  const b0 = Math.max(1, Math.floor((fLo / fs) * N));
  const b1 = Math.min(Math.floor(N / 2) - 1, Math.ceil((fHi / fs) * N));
  // 2nd-order bandpass bank (fast time-domain resonator sweep over 8 log-spaced points)
  let sum = 0;
  const steps = 8;
  for (let k = 0; k < steps; k++) {
    const fc = fLo * Math.pow(fHi / fLo, (k + 0.5) / steps);
    const w0 = 2 * Math.PI * fc / fs;
    const Q = 4.0;
    const alpha = Math.sin(w0) / (2 * Q);
    const cosw = Math.cos(w0);
    const a0 = 1 + alpha;
    const B0 = alpha / a0, B2 = -alpha / a0, A1 = (-2 * cosw) / a0, A2 = (1 - alpha) / a0;
    let x1 = 0, x2 = 0, y1 = 0, y2 = 0, p = 0;
    for (let i = 0; i < N; i++) {
      const x = buf[i];
      const y = B0 * x + B2 * x2 - A1 * y1 - A2 * y2;
      x2 = x1; x1 = x; y2 = y1; y1 = y;
      p += y * y;
    }
    sum += p / Math.max(1, N);
  }
  return sum / Math.max(1, steps) + 1e-18;
}

function computeStats(L, R, startIdx, endIdx, fs = 48000) {
  let midSq = 0, sideSq = 0, lr = 0, ll = 0, rr = 0, pk = 0, maxStep = 0;
  let softClips = 0;
  const N = Math.max(1, endIdx - startIdx);
  const M = new Float32Array(N);
  for (let i = startIdx; i < endIdx; i++) {
    const l = L[i], r = R[i];
    const m = 0.5 * (l + r), s = 0.5 * (l - r);
    M[i - startIdx] = m;
    midSq += m * m;
    sideSq += s * s;
    lr += l * r;
    ll += l * l;
    rr += r * r;
    const aL = Math.abs(l), aR = Math.abs(r);
    if (aL > pk) pk = aL;
    if (aR > pk) pk = aR;
    if (aL > 0.885 || aR > 0.885) softClips++;
    if (i > startIdx) {
      const dL = Math.abs(l - L[i - 1]), dR = Math.abs(r - R[i - 1]);
      if (dL > maxStep) maxStep = dL;
      if (dR > maxStep) maxStep = dR;
    }
  }
  const rmsDb = 10 * Math.log10((ll + rr) / (2 * N) + 1e-18);
  const smDb = 10 * Math.log10((sideSq + 1e-18) / (midSq + 1e-18));
  const corr = lr / (Math.sqrt(ll * rr) + 1e-18);
  const tpDb = 20 * Math.log10(pk + 1e-18);
  const eLowMid = bandEnergy(M, fs, 200, 620);
  const ePres = bandEnergy(M, fs, 1500, 4200);
  const eHarsh = bandEnergy(M, fs, 2800, 4000);
  return {
    rmsDb,
    smDb,
    corr,
    pk,
    tpDb,
    maxStep,
    softPct: (100 * softClips) / N,
    presOverLowDb: 10 * Math.log10(ePres / eLowMid),
    ePresDb: 10 * Math.log10(ePres),
    eHarshDb: 10 * Math.log10(eHarsh),
  };
}

function runWorklet(Cls, inL, inR, cfg, opts = {}) {
  const fs = opts.fs || 48000;
  const proc = new Cls({ processorOptions: { heritage: !!cfg.heritage } });
  const cal = Object.assign(
    { mode: cfg.mode || "next", voiceBody: 1, sighDetail: 1, planeSep: 1, ambClarity: 1, subImpact: 1 },
    cfg.cal || {}
  );
  proc.port.onmessage({
    data: {
      cal,
      dist: 0.55,
      landscape: true,
      s8uCal: true,
      abMatch: cfg.abMatch !== undefined ? cfg.abMatch : true,
      abLock: !!cfg.abLock,
      dolbyAssist: 0,
      strictRef: false,
      respiration: 1,
      streamAdapt: cfg.streamAdapt !== undefined ? !!cfg.streamAdapt : false,
    },
  });
  const N = inL.length;
  const outL = new Float32Array(N);
  const outR = new Float32Array(N);
  const a = new Float32Array(128), b = new Float32Array(128);
  const oL = new Float32Array(128), oR = new Float32Array(128);
  const params = {
    immersion: [cfg.immersion !== undefined ? cfg.immersion : 1.0],
    voice: [cfg.voice !== undefined ? cfg.voice : 0.72],
    bloom: [cfg.bloom !== undefined ? cfg.bloom : 0.7],
    reflections: [cfg.reflections !== undefined ? cfg.reflections : 0.14],
    subBody: [cfg.subBody !== undefined ? cfg.subBody : 0.24],
    speakerMode: [cfg.spk !== undefined ? cfg.spk : 1],
    dolby20: [cfg.dolby20 !== undefined ? cfg.dolby20 : 1],
    volNorm: [cfg.volNorm !== undefined ? cfg.volNorm : 0.85],
    lookMode: [cfg.lookMode !== undefined ? cfg.lookMode : 0],
  };
  let minShHi = 1, telemetryShMin = 1, dlgSum = 0, dlgCnt = 0;
  const resetAtBlk = opts.resetAtSec ? Math.floor((opts.resetAtSec * fs) / 128) : -1;
  const trackStartBlk = opts.trackStartSec ? Math.floor((opts.trackStartSec * fs) / 128) : 0;
  const prevPost = proc.port.postMessage;
  proc.port.postMessage = (msg) => {
    if (msg && Number.isFinite(msg.gainShareMin)) {
      telemetryShMin = Math.min(telemetryShMin, msg.gainShareMin / 100);
    }
    if (typeof prevPost === "function") prevPost.call(proc.port, msg);
  };
  let maxResetStep = 0;
  for (let off = 0, blk = 0; off < N; off += 128, blk++) {
    if (blk === resetAtBlk) {
      proc.port.onmessage({ data: { streamReset: true } });
    }
    const len = Math.min(128, N - off);
    a.fill(0); b.fill(0);
    for (let i = 0; i < len; i++) {
      a[i] = inL[off + i];
      b[i] = inR[off + i];
    }
    proc.process([[a, b]], [[oL, oR]], params);
    for (let i = 0; i < len; i++) {
      outL[off + i] = oL[i];
      outR[off + i] = oR[i];
      if (resetAtBlk >= 0 && blk >= resetAtBlk && blk <= resetAtBlk + 12 && off + i > 0) {
        const d = Math.max(Math.abs(outL[off + i] - outL[off + i - 1]), Math.abs(outR[off + i] - outR[off + i - 1]));
        if (d > maxResetStep) maxResetStep = d;
      }
    }
    if (blk >= trackStartBlk) {
      if (!Number.isFinite(proc.shareMinHi)) {
        throw new Error(`Mesure shareMinHi absente au bloc ${blk}`);
      }
      minShHi = Math.min(minShHi, proc.shareMinHi, telemetryShMin);
      dlgSum += proc.dlgConf;
      dlgCnt++;
    } else {
      telemetryShMin = 1;
    }
  }
  return {
    outL,
    outR,
    proc,
    minShHi,
    avgDlg: dlgSum / Math.max(1, dlgCnt),
    maxResetStep,
    sf: {
      conf: proc.sfConf,
      gainDb: proc.sfMacroGainDb,
      voice: proc.sfVoiceLift,
      dark: proc.sfVoiceDark,
      harsh: proc.sfHarshAssist,
      width: proc.sfWidthBoost,
      dyn: proc.sfDynLift,
      lufs: proc.sfLufsSlow,
    },
  };
}

// Scenario generators (48 kHz)
function genBalancedCinema(fs = 48000, sec = 10) {
  const N = Math.floor(fs * sec);
  const L = new Float32Array(N), R = new Float32Array(N);
  const rand = mkRng(101);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const syl = Math.max(0, Math.sin(2 * Math.PI * 3.4 * t)) * (Math.sin(2 * Math.PI * 0.45 * t) > -0.25 ? 1 : 0);
    const v = synthVoice(t, 148, syl, { df: 18, fm: 0.7 }) * 0.42;
    const [mL, mR] = synthMusicStereo(t, rand, 1.05, 1.0);
    L[i] = v + mL * 0.45;
    R[i] = v + mR * 0.45;
  }
  return { L, R };
}

function genMuffledVoiceVideo(fs = 48000, sec = 10) {
  const N = Math.floor(fs * sec);
  const L = new Float32Array(N), R = new Float32Array(N);
  const rand = mkRng(202);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const isSilence = t >= 8.2;
    const syl = isSilence ? 0 : Math.max(0, Math.sin(2 * Math.PI * 3.6 * t));
    const v = synthVoice(t, 135, syl, { dark: 0.92, df: 16, fm: 0.6 }) * 0.36;
    const [mL, mR] = synthMusicStereo(t, rand, 0.75, 0.55);
    const bg = isSilence ? 0.00025 : 0.30;
    L[i] = v + mL * bg;
    R[i] = v + mR * bg;
  }
  return { L, R };
}

function genNarrowFlatVideo(fs = 48000, sec = 10) {
  const N = Math.floor(fs * sec);
  const L = new Float32Array(N), R = new Float32Array(N);
  const rand = mkRng(303);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const inDialogue = t >= 7.5;
    const syl = inDialogue ? Math.max(0, Math.sin(2 * Math.PI * 3.8 * t)) : 0;
    const v = synthVoice(t, 152, syl, { df: 15, fm: 0.8 }) * 0.36;
    const [mL, mR] = synthMusicStereo(t, rand, 0.04, 1.0);
    const mGain = inDialogue ? 0.16 : 0.52;
    L[i] = v + mL * mGain;
    R[i] = v + mR * mGain;
  }
  return { L, R };
}

function genLoudHarshVideo(fs = 48000, sec = 10) {
  const N = Math.floor(fs * sec);
  const L = new Float32Array(N), R = new Float32Array(N);
  const rand = mkRng(404);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const syl = 0.45 + 0.55 * Math.max(0, Math.sin(2 * Math.PI * 4.2 * t));
    const v = synthVoice(t, 185, syl, { harsh: 1.0, df: 20, fm: 0.9 }) * 0.78;
    const [mL, mR] = synthMusicStereo(t, rand, 0.85, 1.35);
    const hTone = 0.19 * Math.sin(2 * Math.PI * 3380 * t);
    // Brickwall-compressed loud YouTube stream
    const rawL = (v + hTone + mL * 0.78) * 1.65;
    const rawR = (v + hTone + mR * 0.78) * 1.65;
    L[i] = Math.tanh(rawL) * 0.82;
    R[i] = Math.tanh(rawR) * 0.82;
  }
  return { L, R };
}

function genQuietFilm(fs = 48000, sec = 10) {
  const N = Math.floor(fs * sec);
  const L = new Float32Array(N), R = new Float32Array(N);
  const rand = mkRng(505);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    const isQuietTail = t >= 8.0;
    const syl = isQuietTail ? 0 : Math.max(0, Math.sin(2 * Math.PI * 3.3 * t));
    const v = synthVoice(t, 142, syl, { df: 14, fm: 0.65 }) * 0.14;
    const [mL, mR] = synthMusicStereo(t, rand, 1.0, 0.95);
    const bg = isQuietTail ? 0.00018 : 0.14;
    L[i] = v + mL * bg;
    R[i] = v + mR * bg;
  }
  return { L, R };
}

function genHotPeaksAndKick(fs = 48000, sec = 6) {
  const N = Math.floor(fs * sec);
  const L = new Float32Array(N), R = new Float32Array(N);
  const rand = mkRng(606);
  for (let i = 0; i < N; i++) {
    const t = i / fs;
    if (t < 3.0) {
      // Hot cinematic peaks with wide stereo ambience
      const [mL, mR] = synthMusicStereo(t, rand, 1.25, 1.15);
      const pulse = 0.65 + 0.35 * Math.sin(2 * Math.PI * 1.6 * t);
      L[i] = Math.tanh(mL * 2.4 * pulse) * 0.72;
      R[i] = Math.tanh(mR * 2.4 * pulse) * 0.72;
    } else {
      // Pure rhythmic kick + sub-riser (zero voice formants)
      const bt = (t - 3.0) % 0.5;
      const env = Math.exp(-bt * 16);
      const f = 54 + 62 * Math.exp(-bt * 28);
      const kick = env * Math.sin(2 * Math.PI * f * bt) * 0.58;
      const riser = 0.22 * ((t - 3.0) / 3.0) * Math.sin(2 * Math.PI * (42 + 45 * ((t - 3.0) / 3.0)) * t);
      L[i] = kick + riser;
      R[i] = kick + riser;
    }
  }
  return { L, R };
}

const Cls = loadWorkletClass(48000);
const failures = [];
function check(name, cond, detail) {
  const status = cond ? "PASS" : "FAIL";
  console.log(`[${status}] ${name} — ${detail}`);
  if (!cond) failures.push(`${name}: ${detail}`);
}

const TARGETS = [
  { label: "Next11-Heritage", cfg: { mode: "next", heritage: true, streamAdapt: true, spk: 1 } },
  { label: "Sur-Mesure", cfg: { mode: "custom", heritage: false, streamAdapt: true, spk: 1 } },
];

// 1. Balanced Cinema Dead-Zone
const bal = genBalancedCinema();
for (const t of TARGETS) {
  const res = runWorklet(Cls, bal.L, bal.R, t.cfg);
  const { sf } = res;
  check(
    `${t.label} 1.BalancedDeadZone`,
    Math.abs(sf.gainDb) < 0.35 && sf.voice < 0.15 && sf.harsh < 0.15 && sf.width < 0.15 && sf.dyn < 0.18,
    `gain=${sf.gainDb.toFixed(2)}dB voice=${sf.voice.toFixed(2)} harsh=${sf.harsh.toFixed(2)} width=${sf.width.toFixed(2)} dyn=${sf.dyn.toFixed(2)} lufs=${sf.lufs.toFixed(1)}`
  );
}

// 2. Muffled / Dark Web Video
const muf = genMuffledVoiceVideo();
const mufV66 = runWorklet(Cls, muf.L, muf.R, { mode: "v66", heritage: false, spk: 1 });
const mufV66St = computeStats(mufV66.outL, mufV66.outR, 48000 * 4, 48000 * 8);
for (const t of TARGETS) {
  const res = runWorklet(Cls, muf.L, muf.R, t.cfg);
  const stAct = computeStats(res.outL, res.outR, 48000 * 4, 48000 * 8);
  const stSil = computeStats(res.outL, res.outR, Math.floor(48000 * 8.6), 48000 * 10);
  const presDelta = stAct.presOverLowDb - mufV66St.presOverLowDb;
  check(
    `${t.label} 2.MuffledVoiceLift`,
    res.sf.voice > 0.30 && presDelta > 0.45 && stSil.rmsDb < -52,
    `sfVoice=${res.sf.voice.toFixed(2)} pres/lowDelta=${presDelta >= 0 ? "+" : ""}${presDelta.toFixed(2)}dB silRms=${stSil.rmsDb.toFixed(1)}dBFS`
  );
}

// 3. Narrow / Quasi-Mono Flat Video
const nar = genNarrowFlatVideo();
const narV66 = runWorklet(Cls, nar.L, nar.R, { mode: "v66", heritage: false, spk: 1 });
const narV66Mus = computeStats(narV66.outL, narV66.outR, 48000 * 4, Math.floor(48000 * 7.2));
for (const t of TARGETS) {
  const res = runWorklet(Cls, nar.L, nar.R, t.cfg);
  const stMus = computeStats(res.outL, res.outR, 48000 * 4, Math.floor(48000 * 7.2));
  const stDlg = computeStats(res.outL, res.outR, Math.floor(48000 * 7.8), 48000 * 10);
  const smGain = stMus.smDb - narV66Mus.smDb;
  check(
    `${t.label} 3.NarrowWidthAndCenterLock`,
    res.sf.width > 0.45 && smGain > 1.2 && stDlg.corr > 0.80,
    `sfWidth=${res.sf.width.toFixed(2)} musSide/MidGain=${smGain >= 0 ? "+" : ""}${smGain.toFixed(2)}dB dlgCorr=${stDlg.corr.toFixed(3)}`
  );
}

// 4. Loud & Piercing YouTube Video
const loud = genLoudHarshVideo();
for (const t of TARGETS) {
  const res = runWorklet(Cls, loud.L, loud.R, t.cfg);
  const st = computeStats(res.outL, res.outR, 48000 * 4, 48000 * 10);
  check(
    `${t.label} 4.LoudHarshTaming`,
    res.sf.gainDb < -0.65 && res.sf.harsh > 0.30 && res.sf.dyn > 0.15 && st.tpDb <= -1.14 && st.softPct === 0,
    `gain=${res.sf.gainDb.toFixed(2)}dB harsh=${res.sf.harsh.toFixed(2)} dyn=${res.sf.dyn.toFixed(2)} TP=${st.tpDb.toFixed(2)}dBTP soft=${st.softPct.toFixed(3)}%`
  );
}

// 5. Quiet Dynamic Film
const quiet = genQuietFilm();
for (const t of TARGETS) {
  const res = runWorklet(Cls, quiet.L, quiet.R, t.cfg);
  const stSil = computeStats(res.outL, res.outR, Math.floor(48000 * 8.5), 48000 * 10);
  check(
    `${t.label} 5.QuietFilmLiftAndSilenceFreeze`,
    res.sf.gainDb > 0.85 && stSil.rmsDb < -56,
    `gain=${res.sf.gainDb >= 0 ? "+" : ""}${res.sf.gainDb.toFixed(2)}dB lufs=${res.sf.lufs.toFixed(1)} silRms=${stSil.rmsDb.toFixed(1)}dBFS`
  );
}

// 6. Abrupt Video Switch (Loud/Harsh -> streamReset -> Quiet/Muffled)
const Nsw = 48000 * 12;
const swL = new Float32Array(Nsw), swR = new Float32Array(Nsw);
for (let i = 0; i < 48000 * 5; i++) {
  swL[i] = loud.L[i];
  swR[i] = loud.R[i];
}
for (let i = 0; i < 48000 * 7; i++) {
  swL[48000 * 5 + i] = muf.L[i % (48000 * 7)];
  swR[48000 * 5 + i] = muf.R[i % (48000 * 7)];
}
for (const t of TARGETS) {
  const res = runWorklet(Cls, swL, swR, t.cfg, { resetAtSec: 5.0 });
  check(
    `${t.label} 6.StreamSwitchResetZeroClick`,
    res.sf.voice > 0.28 && res.sf.harsh < 0.15 && res.maxResetStep < 0.72,
    `afterSwitch sfVoice=${res.sf.voice.toFixed(2)} sfHarsh=${res.sf.harsh.toFixed(2)} maxResetStep=${res.maxResetStep.toFixed(3)}`
  );
}

// 7. Strict Isolation Check (v66, current, next spk=0, Next 10 non-heritage)
for (const iso of [
  { name: "v66", cfg: { mode: "v66", heritage: false, streamAdapt: true, spk: 1 } },
  { name: "current", cfg: { mode: "current", heritage: false, streamAdapt: true, spk: 1 } },
  { name: "next-headphone", cfg: { mode: "next", heritage: true, streamAdapt: true, spk: 0 } },
  { name: "next10-noHeritage", cfg: { mode: "next", heritage: false, streamAdapt: true, spk: 1 } },
]) {
  const res = runWorklet(Cls, loud.L, loud.R, iso.cfg);
  const sum = Math.abs(res.sf.conf) + Math.abs(res.sf.gainDb) + Math.abs(res.sf.voice) + Math.abs(res.sf.harsh) + Math.abs(res.sf.width) + Math.abs(res.sf.dyn);
  check(`Isolation 7.${iso.name}`, sum === 0, `sumSf=${sum}`);
}

// 8. Next 11 Heritage Refinements: Hot-Peak Spatial Floor & Kick/Sub-Riser Formant Guard
const hotKick = genHotPeaksAndKick();
const resHot = runWorklet(Cls, hotKick.L, hotKick.R, { mode: "next", heritage: true, spk: 1 }, { trackStartSec: 0.5 });
const stHot = computeStats(resHot.outL, resHot.outR, 48000 * 0.5, 48000 * 3.0);
// Run kick-only half separately to inspect avgDlg cleanly
const kickOnlyL = hotKick.L.slice(48000 * 3.0);
const kickOnlyR = hotKick.R.slice(48000 * 3.0);
const resKick = runWorklet(Cls, kickOnlyL, kickOnlyR, { mode: "next", heritage: true, spk: 1 }, { trackStartSec: 0.3 });
check(
  `Next11-Heritage 8a.HotPeakSpatialHeadroom`,
  resHot.minShHi >= 0.18 && stHot.tpDb <= -1.14 && stHot.softPct === 0,
  `minShHi=${resHot.minShHi.toFixed(3)} TP=${stHot.tpDb.toFixed(2)}dBTP soft=${stHot.softPct.toFixed(3)}%`
);
check(
  `Next11-Heritage 8b.KickRiserFormantReject`,
  resKick.avgDlg < 0.05,
  `avgDlg=${resKick.avgDlg.toFixed(4)}`
);

// 8c. Guard self-test: verify missing shareMinHi throws explicitly (never silently passes at 1.000)
{
  let caughtMissing = false;
  const origProcess = Cls.prototype.process;
  Cls.prototype.process = function (inp, out, params) {
    const r = origProcess.call(this, inp, out, params);
    this.shareMinHi = undefined;
    return r;
  };
  try {
    runWorklet(Cls, hotKick.L.slice(0, 4800), hotKick.R.slice(0, 4800), { mode: "next", heritage: true, spk: 1 });
  } catch (err) {
    caughtMissing = /shareMinHi absente/i.test(String(err));
  } finally {
    Cls.prototype.process = origProcess;
  }
  check(`SelfCheck 8c.DetectsMissingShareMinHi`, caughtMissing, `caughtMissing=${caughtMissing}`);
}

// 9. Real-WAV High-Dynamic Cinema Crest Preservation (Personnalis_3 16-28s with streamAdapt=true)
const wav3Path = path.join(ROOT, "public/assets/aistudio/Personnalis__3_81a41ee3.wav");
if (fs.existsSync(wav3Path)) {
  const buf = fs.readFileSync(wav3Path);
  const dv = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  let pos = 12, fsW = 48000, ch = 2, bps = 16, dataOff = 0, dataLen = 0;
  while (pos + 8 <= buf.length) {
    const id = buf.toString("ascii", pos, pos + 4);
    const sz = dv.getUint32(pos + 4, true);
    if (id === "fmt ") { ch = dv.getUint16(pos + 10, true); fsW = dv.getUint32(pos + 12, true); bps = dv.getUint16(pos + 22, true); }
    else if (id === "data") { dataOff = pos + 8; dataLen = sz; break; }
    pos += 8 + sz + (sz & 1);
  }
  const s0 = Math.floor(16 * fsW), lenW = Math.floor(12 * fsW), warmW = Math.floor(fsW);
  const bytesPerFrame = ch * (bps >> 3);
  const wL = new Float32Array(lenW), wR = new Float32Array(lenW);
  let inSq = 0, inPk = 1e-9, inCnt = 0;
  for (let i = 0; i < lenW; i++) {
    const off = dataOff + (s0 + i) * bytesPerFrame;
    if (off + bytesPerFrame > buf.length) break;
    const l = dv.getInt16(off, true) / 32768;
    const r = ch > 1 ? dv.getInt16(off + 2, true) / 32768 : l;
    wL[i] = l; wR[i] = r;
    if (i >= warmW) {
      inSq += 0.5 * (l * l + r * r);
      const pk = Math.max(Math.abs(l), Math.abs(r));
      if (pk > inPk) inPk = pk;
      inCnt++;
    }
  }
  const inCrest = 20 * Math.log10(inPk / Math.sqrt(inSq / Math.max(1, inCnt) + 1e-18));
  const ClsW = fsW === 48000 ? Cls : loadWorkletClass(fsW);
  for (const t of [
    { label: "Next11-Heritage+Emo", cfg: { mode: "next", heritage: true, streamAdapt: true, spk: 1, lookMode: 3, volNorm: 0.0 } },
    { label: "Sur-Mesure+Emo", cfg: { mode: "custom", heritage: false, streamAdapt: true, spk: 1, lookMode: 3, volNorm: 0.0 } },
  ]) {
    const rw = runWorklet(ClsW, wL, wR, t.cfg, { fs: fsW, trackStartSec: 1.0 });
    const st = computeStats(rw.outL, rw.outR, warmW, lenW, fsW);
    const outCrest = st.tpDb - st.rmsDb;
    const crestDrop = inCrest - outCrest;
    check(
      `${t.label} 9.RealWav3HighDynCrest`,
      crestDrop <= 3.0 && st.tpDb <= -1.14 && st.softPct === 0,
      `crestDrop=${crestDrop.toFixed(2)}dB (<=3.0) sfGain=${rw.sf.gainDb.toFixed(2)}dB TP=${st.tpDb.toFixed(2)}dBTP soft=${st.softPct.toFixed(3)}%`
    );
  }
}

// 10. Automatic Pure-Music Morphing (MusicPure) + Fast Speech Retreat + Strict Isolation
{
  const fsM = 48000;
  const Nmus = fsM * 5;
  const Nmix = fsM * 6.5;
  const musL = new Float32Array(Nmus), musR = new Float32Array(Nmus);
  const swL = new Float32Array(Nmix), swR = new Float32Array(Nmix);
  const randM = mkRng(707);
  for (let i = 0; i < Nmix; i++) {
    const t = i / fsM;
    const [mL, mR] = synthMusicStereo(t, randM, 1.05, 1.0);
    if (i < Nmus) {
      musL[i] = mL * 0.55;
      musR[i] = mR * 0.55;
      swL[i] = mL * 0.55;
      swR[i] = mR * 0.55;
    } else {
      const syl = Math.max(0, Math.sin(2 * Math.PI * 3.8 * t));
      const v = synthVoice(t, 148, syl, { df: 16, fm: 0.7 }) * 0.45;
      swL[i] = v;
      swR[i] = v;
    }
  }
  for (const t of TARGETS) {
    const rMus = runWorklet(Cls, musL, musR, t.cfg);
    const rSw = runWorklet(Cls, swL, swR, t.cfg);
    const mpMus = rMus.proc.musicPureScore || 0;
    const mpAfterSpeech = rSw.proc.musicPureScore || 0;
    check(
      `${t.label} 10.MusicPureRiseAndSpeechRetreat`,
      mpMus > 0.40 && mpAfterSpeech < 0.20,
      `musicScore=${mpMus.toFixed(3)} afterSpeech=${mpAfterSpeech.toFixed(3)}`
    );
  }
  for (const iso of [
    { name: "v66", cfg: { mode: "v66", heritage: false, streamAdapt: true, spk: 1 } },
    { name: "current", cfg: { mode: "current", heritage: false, streamAdapt: true, spk: 1 } },
    { name: "next10-noHeritage", cfg: { mode: "next", heritage: false, streamAdapt: true, spk: 1 } },
  ]) {
    const rIso = runWorklet(Cls, musL, musR, iso.cfg);
    const mpIso = rIso.proc.musicPureScore || 0;
    check(`Isolation 10.${iso.name}-MusicPure`, mpIso === 0, `musicScore=${mpIso}`);
  }
}

console.log(`\nSummary: ${failures.length === 0 ? "ALL PASS" : failures.length + " FAILED"}`);
if (ASSERT && failures.length > 0) {
  for (const f of failures) console.error("  - " + f);
  process.exit(1);
}

