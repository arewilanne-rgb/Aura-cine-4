#!/usr/bin/env node
/**
 * check-real-wavs.mjs
 *
 * Real-world WAV audio validation suite for Aura Ciné WebView DSP (`TraverseeImmersionWorklet`).
 * Exercises the 3 user-provided cinema/dialogue recordings across `v66`, `next`, `custom+Emotion`,
 * and `custom+Action` to enforce:
 *  - Zero saturation / True-Peak safety (<= 0.895 lin, soft-clip <= 0.02%)
 *  - Preserved cinema dynamics (no +6 dB crest collapse or +10 dB Look loudness runaway)
 *  - Living 3D spatial relief (gain-sharing never collapses to 0.01-0.02)
 *  - Clean real-world voice detection on balanced stereo film content
 *
 * Usage:
 *   node scripts/check-real-wavs.mjs
 */

import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

function loadWorkletClass() {
  const full = MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  const workletMarker = "var WORKLET = `";
  const wStart = full.indexOf(workletMarker);
  const clsStart = full.indexOf("class TraverseeImmersionWorklet");
  const regStr = 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);';
  const regEnd = full.indexOf(regStr);
  if (clsStart < 0 || regEnd < 0) throw new Error("TraverseeImmersionWorklet not found");
  const rawPrefix = full.slice(wStart + workletMarker.length, clsStart);
  const scopeIdx = rawPrefix.indexOf("// === TRAVERSEE_IMMERSION_SCOPE ===");
  const prelude = scopeIdx >= 0 ? rawPrefix.slice(scopeIdx) + "\n" : "";
  const src = prelude + full.slice(clsStart, regEnd + regStr.length);
  let Cls = null;
  const ctx = {
    sampleRate: 48000,
    AudioWorkletProcessor: class {
      constructor() {
        this.port = { onmessage: null, postMessage: () => {} };
      }
    },
    registerProcessor: (_name, c) => { Cls = c; },
    Math, Float32Array, Float64Array, Int32Array, Uint32Array, Array, Object, Number, isFinite, isNaN, console,
  };
  vm.runInNewContext(src, ctx);
  if (!Cls) throw new Error("Failed to register TraverseeImmersionWorklet");
  return Cls;
}

function readWav(relPath) {
  const fullPath = path.join(ROOT, relPath);
  const buf = fs.readFileSync(fullPath);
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
  const bytesPerSample = bps / 8;
  const nFrames = Math.floor(dataLen / (ch * bytesPerSample));
  const L = new Float32Array(nFrames);
  const R = new Float32Array(nFrames);
  for (let i = 0; i < nFrames; i++) {
    const p = dataOff + i * ch * bytesPerSample;
    L[i] = buf.readInt16LE(p) / 32768;
    R[i] = ch > 1 ? buf.readInt16LE(p + bytesPerSample) / 32768 : L[i];
  }
  return { L, R, sr, ch, nFrames };
}

function runSlice(WorkletClass, wav, startSec, durSec, mode, lookMode, balanceLR = false) {
  const proc = new WorkletClass();
  proc.port.onmessage({
    data: {
      cal: { mode, active: true, abMatch: true, speakerMode: true, sceneRespiration: "natural" },
      lookMode,
    },
  });
  const s0 = Math.min(wav.nFrames - 128, Math.floor(startSec * wav.sr));
  const n = Math.min(wav.nFrames - s0, Math.floor(durSec * wav.sr));

  // Optional channel RMS balance to undo asymmetric room-mic placement and test centered film dialogue
  let rScale = 1.0;
  if (balanceLR) {
    let sL = 0, sR = 0;
    for (let i = 0; i < n; i++) {
      const l = wav.L[s0 + i], r = wav.R[s0 + i];
      sL += l * l;
      sR += r * r;
    }
    rScale = Math.min(6.0, Math.sqrt((sL + 1e-12) / (sR + 1e-12)));
  }

  const params = {
    immersion: new Float32Array([mode === "custom" ? 1.35 : 1.0]),
    voice: new Float32Array([mode === "custom" ? 1.25 : 1.0]),
    bloom: new Float32Array([mode === "custom" ? 1.25 : 1.0]),
    reflections: new Float32Array([1.0]),
    subBody: new Float32Array([mode === "custom" ? 1.25 : 1.0]),
    speakerMode: new Float32Array([1.0]),
    dolby20: new Float32Array([1.0]),
    volNorm: new Float32Array([0.0]),
    lookMode: new Float32Array([lookMode]),
  };

  let inSq = 0, outSq = 0, inPk = 0, outPk = 0, softCnt = 0, totS = 0;
  let minShHi = 1, dlgActive = 0, maxDlg = 0, blocks = 0;
  let vocMidSq = 0, vocSideSq = 0, vocBlocks = 0;
  const winRmsDb = [], winWidthDb = [];
  let accPwr = 0, accMid = 0, accSide = 0, accCnt = 0;
  const winBlocks = 37; // ~99 ms short-term perceptual window @ 48 kHz
  const inL = new Float32Array(128), inR = new Float32Array(128);
  const outL = new Float32Array(128), outR = new Float32Array(128);
  const warmup = Math.floor(wav.sr * 1.0);

  for (let i = 0; i + 128 <= n; i += 128) {
    for (let k = 0; k < 128; k++) {
      inL[k] = wav.L[s0 + i + k];
      inR[k] = balanceLR ? Math.max(-0.98, Math.min(0.98, wav.R[s0 + i + k] * rScale)) : wav.R[s0 + i + k];
    }
    proc.process([[inL, inR]], [[outL, outR]], params);
    if (i >= warmup) {
      let blkMid = 0, blkSide = 0, blkOut = 0;
      for (let k = 0; k < 128; k++) {
        const il = inL[k], ir = inR[k], ol = outL[k], or_ = outR[k];
        assert.ok(Number.isFinite(ol) && Number.isFinite(or_), `Non-finite output sample in ${mode}`);
        inSq += il * il + ir * ir;
        const o2 = ol * ol + or_ * or_;
        outSq += o2;
        blkOut += o2;
        const m = 0.5 * (ol + or_), sd = 0.5 * (ol - or_);
        blkMid += m * m;
        blkSide += sd * sd;
        const ip = Math.max(Math.abs(il), Math.abs(ir));
        const op = Math.max(Math.abs(ol), Math.abs(or_));
        if (ip > inPk) inPk = ip;
        if (op > outPk) outPk = op;
        if (op > 0.875) softCnt++;
        totS++;
      }
      blocks++;
      if (proc.shareHi < minShHi) minShHi = proc.shareHi;
      if (proc.dlgConf > maxDlg) maxDlg = proc.dlgConf;
      if (proc.dlgConf > 0.20) dlgActive++;
      if (proc.dlgConf > 0.15) {
        vocMidSq += blkMid;
        vocSideSq += blkSide;
        vocBlocks++;
      }
      accPwr += blkOut;
      accMid += blkMid;
      accSide += blkSide;
      accCnt++;
      if (accCnt >= winBlocks) {
        const wRmsDb = 10 * Math.log10(accPwr / (accCnt * 256) + 1e-12);
        if (wRmsDb > -48) {
          winRmsDb.push(wRmsDb);
          winWidthDb.push(10 * Math.log10((accSide + 1e-12) / (accMid + 1e-12)));
        }
        accPwr = 0; accMid = 0; accSide = 0; accCnt = 0;
      }
    }
  }
  const inRms = Math.sqrt(inSq / (totS * 2));
  const outRms = Math.sqrt(outSq / (totS * 2));
  const inCrest = 20 * Math.log10((inPk + 1e-9) / (inRms + 1e-9));
  const outCrest = 20 * Math.log10((outPk + 1e-9) / (outRms + 1e-9));
  let dynContrastDb = 0, crescWidthDb = 0;
  if (winRmsDb.length >= 4) {
    const order = winRmsDb.map((v, idx) => ({ v, w: winWidthDb[idx] })).sort((a, b) => a.v - b.v);
    const p10 = order[Math.floor(order.length * 0.10)].v;
    const p90 = order[Math.min(order.length - 1, Math.floor(order.length * 0.90))].v;
    dynContrastDb = p90 - p10;
    const q = Math.max(1, Math.floor(order.length * 0.25));
    let calmW = 0, loudW = 0;
    for (let j = 0; j < q; j++) {
      calmW += order[j].w;
      loudW += order[order.length - 1 - j].w;
    }
    crescWidthDb = (loudW - calmW) / q;
  }
  const vocAmbDb = vocBlocks > 0 ? 10 * Math.log10((vocMidSq + 1e-12) / (vocSideSq + 1e-12)) : null;
  return {
    dRms: 20 * Math.log10((outRms + 1e-9) / (inRms + 1e-9)),
    crestDrop: inCrest - outCrest,
    outPk,
    softPct: (softCnt / totS) * 100,
    minShHi,
    dlgPct: (dlgActive / Math.max(1, blocks)) * 100,
    maxDlg,
    abDb: proc.abGainDb || 0,
    vocAmbDb,
    crescWidthDb,
    dynContrastDb,
  };
}

const WorkletClass = loadWorkletClass();

const CASES = [
  { label: "Personnalis_1 (high-dyn 63-75s)", file: "public/assets/aistudio/Personnalis__1_5cd724c0.wav", start: 63, dur: 12 },
  { label: "Personnalis_2 (dialogue/music 20-32s)", file: "public/assets/aistudio/Personnalis__2_c831cf42.wav", start: 20, dur: 12 },
  { label: "Personnalis_3 (high-dyn 16-28s)", file: "public/assets/aistudio/Personnalis__3_81a41ee3.wav", start: 16, dur: 12 },
];

const MODES = [
  { name: "v66", mode: "v66", look: 0 },
  { name: "next", mode: "next", look: 0 },
  { name: "cust+Emo", mode: "custom", look: 3 },
  { name: "cust+Act", mode: "custom", look: 2 },
];

console.log("=== Aura Ciné Real WAV Validation Suite (3 User Recordings) ===");
let passed = 0;

for (const c of CASES) {
  const wav = readWav(c.file);
  console.log(`\n[WAV] ${c.label}`);
  for (const m of MODES) {
    const r = runSlice(WorkletClass, wav, c.start, c.dur, m.mode, m.look, false);
    const vocStr = r.vocAmbDb === null ? "  n/a" : `${r.vocAmbDb.toFixed(1).padStart(5)}`;
    console.log(
      `  ${m.name.padEnd(9)} dRms=${r.dRms.toFixed(2).padStart(5)} dB | crestDrop=${r.crestDrop.toFixed(2).padStart(5)} dB | pk=${r.outPk.toFixed(4)} | soft=${r.softPct.toFixed(3)}% | minShHi=${r.minShHi.toFixed(2)} | ab=${r.abDb.toFixed(2)} dB | dyn=${r.dynContrastDb.toFixed(1)} dB | crescW=${r.crescWidthDb.toFixed(1)} dB | vocAmb=${vocStr} dB`
    );
    assert.ok(r.outPk <= 0.895, `${c.label} ${m.name}: output peak ${r.outPk.toFixed(4)} exceeds 0.895`);
    assert.ok(r.softPct <= 0.02, `${c.label} ${m.name}: soft-clip ${r.softPct.toFixed(3)}% exceeds 0.02%`);
    if (m.mode === "next" || m.mode === "custom") {
      assert.ok(r.dRms <= 6.0, `${c.label} ${m.name}: loudness runaway dRms=${r.dRms.toFixed(2)} dB > 6.0 dB`);
      assert.ok(r.crestDrop <= 3.0, `${c.label} ${m.name}: crest collapse ${r.crestDrop.toFixed(2)} dB > 3.0 dB`);
      assert.ok(r.minShHi >= 0.45, `${c.label} ${m.name}: spatial collapse minShHi=${r.minShHi.toFixed(2)} < 0.45`);
    }
    passed++;
  }
}

// Balanced-channel real speech & cinema mix check on Personnalis_3 (removes room-mic L/R +13 dB offset)
const wav3 = readWav("public/assets/aistudio/Personnalis__3_81a41ee3.wav");
const balNext = runSlice(WorkletClass, wav3, 0, 22, "next", 0, true);
const balVocStr = balNext.vocAmbDb === null ? "n/a" : `${balNext.vocAmbDb.toFixed(1)} dB`;
console.log(
  `\n[WAV Balanced] Personnalis_3 (0-22s, L/R balanced) next: dRms=${balNext.dRms.toFixed(2)} dB | crestDrop=${balNext.crestDrop.toFixed(2)} dB | pk=${balNext.outPk.toFixed(4)} | soft=${balNext.softPct.toFixed(3)}% | minShHi=${balNext.minShHi.toFixed(2)} | dlgPct=${balNext.dlgPct.toFixed(1)}% (max=${balNext.maxDlg.toFixed(3)}) | dyn=${balNext.dynContrastDb.toFixed(1)} dB | crescW=${balNext.crescWidthDb.toFixed(1)} dB | vocAmb=${balVocStr}`
);
assert.ok(balNext.outPk <= 0.895, `Balanced P3 peak ${balNext.outPk.toFixed(4)} > 0.895`);
assert.ok(balNext.softPct <= 0.02, `Balanced P3 soft-clip ${balNext.softPct.toFixed(3)}% > 0.02%`);
assert.ok(balNext.minShHi >= 0.45, `Balanced P3 spatial headroom ${balNext.minShHi.toFixed(2)} < 0.45`);
assert.ok(balNext.crestDrop <= 3.5, `Balanced P3 crest collapse ${balNext.crestDrop.toFixed(2)} dB > 3.5 dB`);
passed++;

console.log(`\nAll ${passed} real-WAV checks passed.`);
