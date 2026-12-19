#!/usr/bin/env node
/**
 * check-long-term-stability.mjs
 *
 * Regression suite for long-term scene-to-scene consistency in WebView production modes:
 *  - Aura Next (heritage=true, streamAdapt=true) None & Emotion @ volNorm=0.48 (35-60% moderate listening)
 *  - Sur-Mesure / Custom (streamAdapt=true) None & Emotion @ volNorm=0.48
 *
 * Covers:
 *  1. Clean 30s 5-scene cinema probe (zero room-mic bias):
 *     MaleDeep (-29 dB) -> Choir (-16 dB) -> FemFast (-32 dB) -> BuriedMale (-17 dB) -> Intim (-34 dB)
 *  2. Three representative 15s windows from Personnalis__6_77396a68.wav (balanced L/R, volNorm=0.48)
 */

import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const FS = 48000;
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

function loadWorkletClass() {
  const full = MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  const wStart = full.indexOf("var WORKLET = `");
  const clsStart = full.indexOf("class TraverseeImmersionWorklet");
  const regStr = 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);';
  const regEnd = full.indexOf(regStr);
  const rawPrefix = full.slice(wStart + "var WORKLET = `".length, clsStart);
  const scopeIdx = rawPrefix.indexOf("// === TRAVERSEE_IMMERSION_SCOPE ===");
  const src = (scopeIdx >= 0 ? rawPrefix.slice(scopeIdx) + "\n" : "") + full.slice(clsStart, regEnd + regStr.length);
  let Cls = null;
  vm.runInNewContext(src, {
    sampleRate: FS,
    AudioWorkletProcessor: class {
      constructor() {
        this.port = { onmessage: null, postMessage: () => {} };
      }
    },
    registerProcessor: (_name, c) => { Cls = c; },
    Math, Float32Array, Float64Array, Int32Array, Uint32Array, Array, Object, Number, isFinite, isNaN, console,
  });
  if (!Cls) throw new Error("Failed to register TraverseeImmersionWorklet");
  return Cls;
}

function makeCleanMultiScene() {
  const N = FS * 30;
  const L = new Float32Array(N);
  const R = new Float32Array(N);
  let ph = 0, ph2 = 0;
  for (let i = 0; i < N; i++) {
    const t = i / FS;
    let l = 0, r = 0;
    if (t < 6) {
      const syl = 0.25 + 0.75 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 3.1 * t)), 1.6);
      const f0 = 105 + 14 * Math.sin(2 * Math.PI * 2.2 * t);
      ph += (2 * Math.PI * f0) / FS;
      const v = 0.095 * syl * (0.55 * Math.sin(ph) + 0.4 * Math.sin(2 * ph) + 0.28 * Math.sin(4 * ph) + 0.2 * Math.sin(9 * ph) + 0.14 * Math.sin(14 * ph));
      const bL = 0.025 * Math.sin(2 * Math.PI * 62 * t) + 0.015 * Math.sin(2 * Math.PI * 310 * t);
      const bR = 0.025 * Math.sin(2 * Math.PI * 62 * t) + 0.015 * Math.cos(2 * Math.PI * 310 * t);
      l = v + bL; r = v + bR;
    } else if (t < 12) {
      const sw = 0.7 + 0.3 * Math.sin(2 * Math.PI * 0.5 * t);
      const sub = 0.22 * sw * Math.sin(2 * Math.PI * 58 * t);
      const cL = 0.18 * sw * (Math.sin(2 * Math.PI * 262 * t) + 0.7 * Math.sin(2 * Math.PI * 392 * t) + 0.5 * Math.sin(2 * Math.PI * 784 * t) + 0.35 * Math.sin(2 * Math.PI * 1960 * t));
      const cR = 0.18 * sw * (Math.cos(2 * Math.PI * 262 * t) + 0.7 * Math.cos(2 * Math.PI * 392 * t) + 0.5 * Math.cos(2 * Math.PI * 784 * t) + 0.35 * Math.cos(2 * Math.PI * 1960 * t));
      l = sub + cL; r = sub + cR;
    } else if (t < 18) {
      const syl = 0.15 + 0.85 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 5.8 * t)), 1.4);
      const f0 = 235 + 32 * Math.sin(2 * Math.PI * 3.8 * t);
      ph2 += (2 * Math.PI * f0) / FS;
      const v = 0.088 * syl * (0.45 * Math.sin(ph2) + 0.38 * Math.sin(2 * ph2) + 0.3 * Math.sin(5 * ph2) + 0.2 * Math.sin(10 * ph2));
      l = v + 0.018 * Math.sin(2 * Math.PI * 180 * t);
      r = v + 0.018 * Math.cos(2 * Math.PI * 180 * t);
    } else if (t < 24) {
      const syl = 0.2 + 0.8 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 3.4 * t)), 1.5);
      const f0 = 118 + 18 * Math.sin(2 * Math.PI * 2.5 * t);
      ph += (2 * Math.PI * f0) / FS;
      const v = 0.095 * syl * (0.5 * Math.sin(ph) + 0.38 * Math.sin(2 * ph) + 0.32 * Math.sin(8 * ph) + 0.22 * Math.sin(14 * ph));
      const hit = t % 1.0 < 0.08 ? 0.32 * Math.exp(-(t % 1.0) / 0.025) * Math.sin(2 * Math.PI * 68 * t) : 0;
      const mL = 0.16 * (Math.sin(2 * Math.PI * 220 * t) + 0.6 * Math.sin(2 * Math.PI * 660 * t) + 0.3 * Math.sin(2 * Math.PI * 2100 * t));
      const mR = 0.16 * (Math.cos(2 * Math.PI * 220 * t) + 0.6 * Math.cos(2 * Math.PI * 660 * t) + 0.3 * Math.cos(2 * Math.PI * 2100 * t));
      l = v + hit + mL; r = v + hit + mR;
    } else {
      const syl = 0.2 + 0.8 * Math.pow(Math.max(0, Math.sin(2 * Math.PI * 3.6 * t)), 1.6);
      const f0 = 155 + 22 * Math.sin(2 * Math.PI * 2.8 * t);
      ph += (2 * Math.PI * f0) / FS;
      const v = 0.068 * syl * (0.5 * Math.sin(ph) + 0.38 * Math.sin(2 * ph) + 0.3 * Math.sin(6 * ph) + 0.18 * Math.sin(12 * ph));
      l = v + 0.01 * Math.sin(2 * Math.PI * 420 * t);
      r = v + 0.01 * Math.cos(2 * Math.PI * 420 * t);
    }
    L[i] = l;
    R[i] = r;
  }
  return { L, R };
}

function readWavBalancedSlices(relPath, windows) {
  const buf = fs.readFileSync(path.join(ROOT, relPath));
  let off = 12, ch = 2, sr = 48000, bps = 16, dataOff = 0, dataLen = 0;
  while (off < buf.length - 8) {
    const id = buf.toString("ascii", off, off + 4);
    const sz = buf.readUInt32LE(off + 4);
    if (id === "fmt ") {
      ch = buf.readUInt16LE(off + 10);
      sr = buf.readUInt32LE(off + 12);
      bps = buf.readUInt16LE(off + 22);
    } else if (id === "data") {
      dataOff = off + 8;
      dataLen = sz;
      break;
    }
    off += 8 + sz + (sz & 1);
  }
  const stride = ch * (bps / 8);
  const totalFrames = Math.floor(dataLen / stride);
  // Global L/R balance from sparse stride sample
  let sL = 0, sR = 0;
  for (let i = 0; i < totalFrames; i += 64) {
    const p = dataOff + i * stride;
    const l = buf.readInt16LE(p) / 32768;
    const r = ch > 1 ? buf.readInt16LE(p + 2) / 32768 : l;
    sL += l * l;
    sR += r * r;
  }
  const rScale = Math.min(6.0, Math.sqrt((sL + 1e-12) / (sR + 1e-12)));
  return windows.map(([startSec, durSec]) => {
    const s0 = Math.min(totalFrames - 128, Math.floor(startSec * sr));
    const n = Math.min(totalFrames - s0, Math.floor(durSec * sr));
    const L = new Float32Array(n);
    const R = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const p = dataOff + (s0 + i) * stride;
      L[i] = buf.readInt16LE(p) / 32768;
      const rr = ch > 1 ? buf.readInt16LE(p + 2) / 32768 : L[i];
      R[i] = Math.max(-0.98, Math.min(0.98, rr * rScale));
    }
    return { label: `P6 ${startSec}-${startSec + durSec}s`, L, R };
  });
}

function makeProc(Cls, calMode, heritage) {
  const proc = new Cls({ processorOptions: { heritage } });
  proc.port.onmessage({
    data: {
      cal: { mode: calMode, voiceBody: 1, sighDetail: 1, planeSep: 1, ambClarity: 1, subImpact: 1, impactAttack: 1, impactBody: 1 },
      abMatch: true, abLock: false, s8uCal: true, landscape: true, respiration: 1, nightMode: false, cpuQualityTier: 2, streamAdapt: true,
    },
  });
  return proc;
}

function runSegmented(proc, L, R, segments, lookId, lk) {
  const params = {
    immersion: new Float32Array([lk.imm]),
    voice: new Float32Array([lk.voice]),
    bloom: new Float32Array([lk.bloom]),
    reflections: new Float32Array([lk.refl]),
    subBody: new Float32Array([lk.sub]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.48]),
    lookMode: new Float32Array([lookId]),
  };
  const inL = new Float32Array(128);
  const inR = new Float32Array(128);
  const outL = new Float32Array(128);
  const outR = new Float32Array(128);
  const stats = [];

  for (const seg of segments) {
    let wIn = 0, wOut = 0, outPk = 0, cnt = 0, blk = 0;
    let dlg = 0, sing = 0, ab = 0, sfV = 0, ch = 0, shMin = 1, soft = 0;
    const s0 = seg.s0, e0 = seg.e0;
    for (let i = s0; i + 128 <= e0; i += 128) {
      inL.set(L.subarray(i, i + 128));
      inR.set(R.subarray(i, i + 128));
      proc.process([[inL, inR]], [[outL, outR]], params);
      if (i - s0 >= seg.warmup) {
        for (let k = 0; k < 128; k++) {
          const il = inL[k], ir = inR[k], ol = outL[k], or_ = outR[k];
          assert.ok(Number.isFinite(ol) && Number.isFinite(or_), "Non-finite output sample");
          wIn += il * il + ir * ir;
          wOut += ol * ol + or_ * or_;
          const op = Math.max(Math.abs(ol), Math.abs(or_));
          if (op > outPk) outPk = op;
          if (op > 0.875) soft++;
          cnt++;
        }
        blk++;
        dlg += proc.dlgConf || 0;
        sing += proc.singScore || 0;
        ab += proc.abGainDb || 0;
        sfV += proc.sfVoiceLift || 0;
        ch += proc.gVocLowChest || 0;
        if (proc.shareHi < shMin) shMin = proc.shareHi;
      }
    }
    const inDb = 10 * Math.log10(wIn / (cnt * 2) + 1e-12);
    const outDb = 10 * Math.log10(wOut / (cnt * 2) + 1e-12);
    stats.push({
      name: seg.name,
      inDb,
      dR: outDb - inDb,
      ab: ab / blk,
      sfV: sfV / blk,
      dlg: dlg / blk,
      sing: sing / blk,
      ch: ch / blk,
      shMin,
      outPk,
      softPct: (100 * soft) / cnt,
    });
  }
  return stats;
}

const NONE = { imm: 1.08, voice: 1.12, bloom: 0.70, refl: 0.14, sub: 0.30 };
const EMO = { imm: 1.40, voice: 1.32, bloom: 0.96, refl: 0.26, sub: 0.35 };
const Cls = loadWorkletClass();

console.log("=== Aura Ciné Long-Term Consistency Suite (volNorm=0.48) ===");
const clean = makeCleanMultiScene();
const cleanSegs = [
  { name: "S0:MaleDeep  ", s0: 0 * FS, e0: 6 * FS, warmup: 1 * FS },
  { name: "S1:Choir     ", s0: 6 * FS, e0: 12 * FS, warmup: 1 * FS },
  { name: "S2:FemFast   ", s0: 12 * FS, e0: 18 * FS, warmup: 1 * FS },
  { name: "S3:BuriedMale", s0: 18 * FS, e0: 24 * FS, warmup: 1 * FS },
  { name: "S4:Intim     ", s0: 24 * FS, e0: 30 * FS, warmup: 1 * FS },
];

const CASES = [
  { label: "AuraNext None", mode: "next", her: true, look: 0, lk: NONE, maxAbJump: 2.0 },
  { label: "AuraNext Emo ", mode: "next", her: true, look: 3, lk: EMO, maxAbJump: 5.0 },
  { label: "Custom   None", mode: "custom", her: true, look: 0, lk: NONE, maxAbJump: 2.5 },
];

let passed = 0;
for (const c of CASES) {
  const proc = makeProc(Cls, c.mode, c.her);
  const st = runSegmented(proc, clean.L, clean.R, cleanSegs, c.look, c.lk);
  const dRs = st.map((s) => s.dR);
  const abs = st.map((s) => s.ab);
  const spread = Math.max(...dRs) - Math.min(...dRs);
  const abSpan = Math.max(...abs) - Math.min(...abs);
  console.log(`\n[Clean 30s] ${c.label} | dR spread = ${spread.toFixed(2)} dB | ab span = ${abSpan.toFixed(2)} dB`);
  for (const s of st) {
    console.log(
      `  ${s.name} in=${s.inDb.toFixed(1).padStart(5)} dR=${s.dR.toFixed(2).padStart(5)} ab=${s.ab.toFixed(2).padStart(5)} sfV=${s.sfV.toFixed(2)} dlg=${s.dlg.toFixed(2)} sing=${s.sing.toFixed(2)} ch=${s.ch.toFixed(2)} sh=${s.shMin.toFixed(2)} pk=${s.outPk.toFixed(3)} sft=${s.softPct.toFixed(2)}%`
    );
    assert.ok(s.outPk <= 0.895, `${c.label} ${s.name}: peak ${s.outPk.toFixed(4)} > 0.895`);
    assert.ok(s.softPct <= 0.02, `${c.label} ${s.name}: soft ${s.softPct.toFixed(3)}% > 0.02%`);
  }
  assert.ok(abSpan <= c.maxAbJump, `${c.label}: ab span ${abSpan.toFixed(2)} dB > ${c.maxAbJump} dB`);
  if (c.mode === "next") {
    assert.ok(st[0].ch > 0.06, `${c.label} S0 MaleDeep chest ${st[0].ch.toFixed(3)} <= 0.06`);
    assert.ok(st[3].sing < 0.35, `${c.label} S3 BuriedMale singing hijack ${st[3].sing.toFixed(2)} >= 0.35`);
    assert.ok(st[3].dlg > 0.35, `${c.label} S3 BuriedMale dlg ${st[3].dlg.toFixed(2)} <= 0.35`);
    const minShTarget = c.look === 0 ? 0.70 : 0.45;
    assert.ok(st[3].shMin >= minShTarget, `${c.label} S3 BuriedMale shareHi ${st[3].shMin.toFixed(2)} < ${minShTarget.toFixed(2)}`);
    assert.ok(st[1].sfV < 0.80, `${c.label} S1 Choir stale sfVoiceLift ${st[1].sfV.toFixed(2)} >= 0.80`);
  }
  passed++;
}

// 2. Three targeted 8s windows from real user recording Personnalis__6_77396a68.wav (L/R balanced)
const p6Slices = readWavBalancedSlices("public/assets/aistudio/Personnalis__6_77396a68.wav", [
  [2, 8],
  [92, 8],
  [132, 8],
]);
{
  const c = CASES[0];
  const proc = makeProc(Cls, c.mode, c.her);
  console.log(`\n[Personnalis_6] ${c.label}`);
  const p6Stats = [];
  for (const sl of p6Slices) {
    const [s] = runSegmented(proc, sl.L, sl.R, [{ name: sl.label.padEnd(13), s0: 0, e0: sl.L.length, warmup: 1 * FS }], c.look, c.lk);
    p6Stats.push(s);
    console.log(
      `  ${s.name} in=${s.inDb.toFixed(1).padStart(5)} dR=${s.dR.toFixed(2).padStart(5)} ab=${s.ab.toFixed(2).padStart(5)} sfV=${s.sfV.toFixed(2)} dlg=${s.dlg.toFixed(2)} sing=${s.sing.toFixed(2)} ch=${s.ch.toFixed(2)} sh=${s.shMin.toFixed(2)} pk=${s.outPk.toFixed(3)} sft=${s.softPct.toFixed(2)}%`
    );
    assert.ok(s.outPk <= 0.895, `P6 ${c.label} ${s.name}: peak ${s.outPk.toFixed(4)} > 0.895`);
    assert.ok(s.softPct <= 0.02, `P6 ${c.label} ${s.name}: soft ${s.softPct.toFixed(3)}% > 0.02%`);
  }
  const p6dR = p6Stats.map((s) => s.dR);
  const p6Spread = Math.max(...p6dR) - Math.min(...p6dR);
  console.log(`  P6 dR spread = ${p6Spread.toFixed(2)} dB`);
  assert.ok(p6Spread <= 1.0, `P6 ${c.label}: dR spread ${p6Spread.toFixed(2)} dB > 1.0 dB`);
  assert.ok(p6Stats[2].ch > 0.01, `P6 ${c.label} 132-140s chest ${p6Stats[2].ch.toFixed(3)} <= 0.01`);
  passed++;
}

console.log(`\nAll ${passed} long-term stability checks passed.`);
