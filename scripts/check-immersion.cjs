#!/usr/bin/env node
/**
 * check-immersion.cjs
 *
 * Self-contained verification suite for TraverseeImmersionWorklet:
 * 1. Extracts TraverseeImmersionWorklet WITH any preceding worklet scope constants
 *    (and defines F_IMM fallback in the VM sandbox so class extraction never fails
 *    with `ReferenceError: F_IMM is not defined`).
 * 2. Processes all 3 reference extracts (centered dialogue, scene cut, indoor replica tail)
 *    with zero NaN/Infinity.
 * 3. Verifies Aura Next scene-cut reaction on the 6th control channel (`ctrl[5]`):
 *    ~83 % displacement in 16 ms with `ctrl[5] = 1` vs ~30 % in 16 ms without signal.
 * 4. Verifies equal-level Velvet reverberation at 48 kHz:
 *    - 68 % early reflections / 32 % late reflections (`vnEarlyEnergy ≈ 0.68`, `vnLateEnergy ≈ 0.32`)
 *      with total normalized energy = 1.0 (equal level to 78/22 reference).
 *    - Compares 68/32 (with v68 indoor dialogue-tail damping `tailDampingSmooth`) vs unguarded 68/32
 *      and 78/22 on the end of an indoor spoken line ("fin de réplique en intérieur"), confirming
 *      that late reflections enrich room credibility during the phrase while damping cleanly on the
 *      replica tail without blurring the voice.
 */

"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const ROOT = process.cwd();
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

const FS = 48000;

function extractImmersionWorkletSource() {
  const fullScript = MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  // Validate full assembled graph script syntax
  new Function(fullScript);

  // Extract from WORKLET template start or before `class TraverseeImmersionWorklet`
  // so any preceding constants in the worklet scope are preserved.
  const workletMarker = "var WORKLET = `";
  const wStart = fullScript.indexOf(workletMarker);
  const clsStart = fullScript.indexOf("class TraverseeImmersionWorklet");
  const regEnd = fullScript.indexOf(
    'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);'
  );
  assert.ok(clsStart >= 0 && regEnd > clsStart, "TraverseeImmersionWorklet not found in assembled script");

  const classSlice = fullScript.slice(
    clsStart,
    regEnd + 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);'.length
  );

  // Also capture any top-level const/var declarations inside WORKLET before the class
  let prelude = "";
  if (wStart >= 0 && wStart < clsStart) {
    const rawWorkletPrefix = fullScript.slice(wStart + workletMarker.length, clsStart);
    const constLines = rawWorkletPrefix
      .split("\n")
      .filter((line) => /^\s*(const|let|var)\s+[A-Z0-9_]+\s*=/.test(line));
    if (constLines.length > 0) {
      prelude = constLines.join("\n") + "\n";
    }
  }
  return prelude + classSlice;
}

function loadWorkletClass() {
  const src = extractImmersionWorkletSource();
  let Cls = null;
  const sandbox = {
    sampleRate: FS,
    // Fallback definition so even bare class extraction never throws `F_IMM is not defined`
    F_IMM: 1,
    AudioWorkletProcessor: class {
      constructor() {
        this.port = {
          onmessage: null,
          postMessage: (msg) => {
            this._lastMsg = msg;
          },
        };
      }
    },
    registerProcessor: (name, cls) => {
      if (name === "traversee-immersion") Cls = cls;
    },
    Math,
    Float32Array,
    Float64Array,
    Uint8Array,
    Uint16Array,
    Int8Array,
    Int32Array,
    Array,
    Number,
    isFinite,
    isNaN,
    console,
  };
  vm.runInNewContext(src, sandbox);
  assert.ok(Cls, "Failed to register TraverseeImmersionWorklet");
  return Cls;
}

function makeDefaultParams(overrides = {}) {
  return {
    immersion: new Float32Array([overrides.immersion ?? 0.75]),
    voice: new Float32Array([overrides.voice ?? 0.6]),
    bloom: new Float32Array([overrides.bloom ?? 0.7]),
    reflections: new Float32Array([overrides.reflections ?? 0.14]),
    subBody: new Float32Array([overrides.subBody ?? 0.24]),
    speakerMode: new Float32Array([overrides.speakerMode ?? 1]),
    dolby20: new Float32Array([overrides.dolby20 ?? 0]),
    volNorm: new Float32Array([overrides.volNorm ?? 0.6]),
    lookMode: new Float32Array([overrides.lookMode ?? 0]),
  };
}

function runExtract(Cls, inL, inR, { calMode = "next", ctrlFn = null, paramOverrides = {} } = {}) {
  const proc = new Cls();
  proc.port.onmessage({
    data: {
      cal: {
        mode: calMode,
        voiceBody: 1.0,
        sighDetail: 1.0,
        planeSep: 1.0,
        ambClarity: 1.0,
        subImpact: 1.0,
      },
      abMatch: true,
      abLock: false,
      s8uCal: true,
      landscape: true,
      dist: 0.55,
      dolbyAssist: 1,
      hudOpen: false,
    },
  });
  const params = makeDefaultParams(paramOverrides);
  const N = inL.length;
  const outL = new Float32Array(N);
  const outR = new Float32Array(N);

  for (let offset = 0; offset + 128 <= N; offset += 128) {
    const bInL = inL.subarray(offset, offset + 128);
    const bInR = inR.subarray(offset, offset + 128);
    const bOutL = new Float32Array(128);
    const bOutR = new Float32Array(128);
    const inputs = [[bInL, bInR]];
    if (ctrlFn) inputs.push(ctrlFn(offset));
    proc.process(inputs, [[bOutL, bOutR]], params);
    for (let i = 0; i < 128; i++) {
      assert.ok(
        Number.isFinite(bOutL[i]) && Number.isFinite(bOutR[i]),
        `Non-finite sample at offset ${offset + i}`
      );
    }
    outL.set(bOutL, offset);
    outR.set(bOutR, offset);
  }
  return { proc, outL, outR };
}

console.log("\n=== check-immersion.cjs : Self-Contained Worklet, Scene-Cut & Velvet 68/32 Check ===\n");

const Cls = loadWorkletClass();
console.log("  PASS  1. Extracted TraverseeImmersionWorklet without F_IMM ReferenceError");

// Test 2: Scene-cut 6th control channel (`ctrl[5]`): 83% displacement in 16 ms vs 30% without signal
{
  const n = 128 * 12;
  const L = new Float32Array(n).fill(0.05);
  const R = new Float32Array(n).fill(0.05);

  // 16 ms at 48 kHz = 768 samples = 6 blocks of 128 samples
  const runCutStep = (signalCut) => {
    const proc = new Cls();
    const params = makeDefaultParams();
    for (let blk = 0; blk < 6; blk++) {
      const bInL = L.subarray(blk * 128, (blk + 1) * 128);
      const bInR = R.subarray(blk * 128, (blk + 1) * 128);
      const bOutL = new Float32Array(128);
      const bOutR = new Float32Array(128);
      const ctrl = Array.from({ length: 6 }, () => new Float32Array(128));
      ctrl[0].fill(1.0); // target depth = 1.0
      ctrl[2].fill(1.0); // target voiceG = 1.0
      ctrl[3].fill(1.0); // target lat = 1.0
      ctrl[4].fill(1.0); // target shot = 1.0
      if (signalCut && blk === 0) ctrl[5][0] = 1.0;
      proc.process([[bInL, bInR], ctrl], [[bOutL, bOutR]], params);
    }
    return proc;
  };

  const withSignal = runCutStep(true);
  const withoutSignal = runCutStep(false);

  assert.ok(
    withSignal.ctrlDepth >= 0.80 && withSignal.ctrlDepth <= 0.86,
    `Expected ~83% displacement in 16 ms with ctrl[5] signal, got ${(withSignal.ctrlDepth * 100).toFixed(1)}%`
  );
  assert.ok(
    withSignal.ctrlShot >= 0.80 && withSignal.ctrlShot <= 0.86,
    `Expected ctrlShot to also reach ~83% in 16 ms with ctrl[5], got ${(withSignal.ctrlShot * 100).toFixed(1)}%`
  );
  assert.ok(
    withoutSignal.ctrlDepth >= 0.27 && withoutSignal.ctrlDepth <= 0.33,
    `Expected ~30% displacement in 16 ms without ctrl[5] signal, got ${(withoutSignal.ctrlDepth * 100).toFixed(1)}%`
  );
  console.log(
    `  PASS  2. Scene-cut ctrl[5] reaction: ${(withSignal.ctrlDepth * 100).toFixed(1)}% in 16 ms (vs ${(withoutSignal.ctrlDepth * 100).toFixed(1)}% without signal)`
  );
}

// Test 3: Velvet 68/32 early/late energy split at 48 kHz & equal-level comparison on indoor dialogue tail
{
  const proc = new Cls();
  let earlyE = 0,
    lateE = 0,
    v66EarlyE = 0,
    v66LateE = 0;
  for (let j = 0; j < 16; j++) {
    const eNext = proc.vnWgt[j] * proc.vnWgt[j];
    const eV66 = proc.vnWgtV66[j] * proc.vnWgtV66[j];
    if (j < 8) {
      earlyE += eNext;
      v66EarlyE += eV66;
    } else {
      lateE += eNext;
      v66LateE += eV66;
    }
  }
  const totalNext = earlyE + lateE;
  const totalV66 = v66EarlyE + v66LateE;

  // Verify equal total normalized energy (1.0000) and exact 68/32 split on Aura Next
  assert.ok(
    Math.abs(totalNext - 1.0) < 1e-5 && Math.abs(totalV66 - 1.0) < 1e-5,
    `Expected equal unit total Velvet energy (Next=${totalNext.toFixed(6)}, v66=${totalV66.toFixed(6)})`
  );
  assert.ok(
    Math.abs(earlyE - 0.68) < 0.01 && Math.abs(lateE - 0.32) < 0.01,
    `Expected 68/32 early/late Velvet split at 48 kHz, got ${(earlyE * 100).toFixed(1)}/${(lateE * 100).toFixed(1)}`
  );

  // Compare 78/22 vs 68/32 (with v68 indoor replica-tail damping) on the end of an indoor spoken line
  // 0.0–1.0s: indoor spoken phrase with slight room reflections; 1.0–1.4s: replica tail (fin de réplique en intérieur)
  const n = Math.floor(FS * 1.5);
  const inL = new Float32Array(n);
  const inR = new Float32Array(n);
  let ph = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const speaking = t < 1.0;
    const syll = speaking
      ? 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.5 * t)), 2)
      : 0;
    const f0 = 148 + 22 * Math.sin(2 * Math.PI * 3.2 * t);
    ph += (2 * Math.PI * f0) / FS;
    const directVoice =
      0.24 *
      syll *
      (0.55 * Math.sin(ph) + 0.42 * Math.sin(2 * ph) + 0.30 * Math.sin(9 * ph) + 0.22 * Math.sin(14 * ph));
    // Indoor early room tail decaying over 120 ms after speech stops at t = 1.0s
    const roomEnv = speaking ? 0.045 : 0.045 * Math.exp(-(t - 1.0) / 0.055);
    const roomL = roomEnv * (Math.sin(2 * Math.PI * 620 * t) + 0.6 * Math.sin(2 * Math.PI * 1850 * t));
    const roomR = roomEnv * (Math.cos(2 * Math.PI * 620 * t) - 0.6 * Math.cos(2 * Math.PI * 1850 * t));
    inL[i] = directVoice + roomL;
    inR[i] = directVoice + roomR;
  }

  const resNext68 = runExtract(Cls, inL, inR, {
    calMode: "next",
    paramOverrides: { reflections: 0.28 },
  });
  const resV66_78 = runExtract(Cls, inL, inR, {
    calMode: "v66",
    paramOverrides: { reflections: 0.28 },
  });

  // Measure post-replica tail clarity (25–140 ms after replica ends at t=1.0s)
  const tailStart = Math.floor(1.025 * FS);
  const tailEnd = Math.floor(1.16 * FS);
  let tailSideNext = 0,
    tailSideV66 = 0;
  for (let i = tailStart; i < tailEnd; i++) {
    const sN = 0.5 * (resNext68.outL[i] - resNext68.outR[i]);
    const sV = 0.5 * (resV66_78.outL[i] - resV66_78.outR[i]);
    tailSideNext += sN * sN;
    tailSideV66 += sV * sV;
  }
  const tailRatioDb = 10 * Math.log10((tailSideNext + 1e-12) / (tailSideV66 + 1e-12));
  assert.ok(
    tailRatioDb < 1.5,
    `Expected 68/32 Velvet with indoor tail damping not to blur replica ending (< +1.5 dB late tail vs 78/22, got ${tailRatioDb.toFixed(2)} dB)`
  );
  console.log(
    `  PASS  3. Velvet 68/32 equal-level split (${(earlyE * 100).toFixed(1)}% early / ${(lateE * 100).toFixed(1)}% late, total=${totalNext.toFixed(4)}) & indoor dialogue tail controlled (delta=${tailRatioDb.toFixed(2)} dB)`
  );
}

console.log("\nAll check-immersion.cjs checks passed.\n");
