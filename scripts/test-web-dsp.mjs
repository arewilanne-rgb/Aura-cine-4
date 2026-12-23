#!/usr/bin/env node
/**
 * Automated WebView DSP & Traversée HUD Regression Test Suite.
 *
 * Verifies:
 * 1. Modular assembly of app/src/main/assets/aura/01..05*.js + JS syntax
 * 2. P0 Traversée HUD immunity against ad-shield & click-hijack guards
 * 3. TraverseeImmersionWorklet zero-NaN & 4-mode health
 * 4. Singing vs speech discrimination (`tuneSing`)
 * 5. `ctrl[5]` scene-cut impulse response
 * 6. Calm-to-impact dynamic contrast preservation
 * 7. BS.1770 K-weighted A/B equal-loudness alignment
 * 8. Dedicated Tab S8 Ultra 4-speaker EQ (active in Next on speakers, 0-diff bypass on headphones & v66/Actuel)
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

const filterArg = process.argv.find((a) => a.startsWith("--filter="));
const testFilter = filterArg ? new RegExp(filterArg.slice("--filter=".length), "i") : null;
let passed = 0;
function test(name, fn) {
  if (testFilter && !testFilter.test(name)) return;
  try {
    fn();
    passed++;
    console.log(`  PASS  ${name}`);
  } catch (err) {
    console.error(`  FAIL  ${name}\n        ${err.stack || err.message}`);
    process.exitCode = 1;
  }
}

console.log("\n=== Aura Ciné WebView Modular & DSP Regression Suite ===\n");

// 1. Assemble modules & validate syntax
const moduleSources = MODULES.map((rel) => {
  const full = path.join(ROOT, rel);
  assert.ok(fs.existsSync(full), `Missing module: ${rel}`);
  return fs.readFileSync(full, "utf8");
});
const fullScript = moduleSources.join("\n");

test("1. Modular assembly (5 files) compiles with valid JS syntax", () => {
  assert.equal(
    fs.existsSync(path.join(ROOT, "app/src/main/assets/aura-browser.js")),
    false,
    "Legacy monolith aura-browser.js must be deleted"
  );
  new Function(fullScript);
  assert.ok(fullScript.length > 900_000, "Assembled script unexpectedly small");
});

// 2. P0 Traversée HUD immunity checks
test("2. P0 Traversée HUD is whitelisted across ad-shield, click-hijack & early attachShadow hook", () => {
  const hudSrc = moduleSources[4];
  assert.ok(hudSrc.includes("function isAuraOwnNode("), "Missing isAuraOwnNode helper");
  assert.ok(
    /function neutralizeAdNode\([^)]*\)\s*\{[^}]*isAuraOwnNode\(node\)/.test(hudSrc),
    "neutralizeAdNode must guard with isAuraOwnNode"
  );
  assert.ok(
    /function isVignetteOrAdPopup\([^)]*\)\s*\{[^}]*isAuraOwnNode\(el\)/.test(hudSrc),
    "isVignetteOrAdPopup must guard with isAuraOwnNode"
  );
  assert.ok(
    /function guardClickHijack\(ev\)\s*\{[\s\S]{0,600}isAuraOwnNode\(/.test(hudSrc),
    "guardClickHijack must guard with isAuraOwnNode"
  );
  assert.ok(
    hudSrc.includes("voiceBassInput") && hudSrc.includes("lastHudSeenAt"),
    "Compact Traversée pill (Grave Voix slider) & grace window must be present"
  );
  const clientsKt = fs.readFileSync(
    path.join(ROOT, "app/src/main/java/com/example/browser/AuraWebViewClients.kt"),
    "utf8"
  );
  assert.ok(
    clientsKt.includes("hasAttribute('data-aura')"),
    "EARLY_POPUP_SHIELD_JS must skip [data-aura] hosts in attachShadow hook"
  );
});

// Extract & instantiate TraverseeImmersionWorklet inside a clean VM sandbox
const immersionSrc = moduleSources[2].replace(/\n`;\s*$/, "");
const FS = 48000;
let TraverseeImmersionWorkletClass = null;

function loadWorkletClass() {
  if (TraverseeImmersionWorkletClass) return TraverseeImmersionWorkletClass;
  const sandbox = {
    sampleRate: FS,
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
      if (name === "traversee-immersion") TraverseeImmersionWorkletClass = cls;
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
  vm.runInNewContext(immersionSrc, sandbox);
  assert.ok(TraverseeImmersionWorkletClass, "Failed to register TraverseeImmersionWorklet");
  return TraverseeImmersionWorkletClass;
}

function runWorklet({
  inL,
  inR,
  calMode = "next",
  voiceBody = 1,
  immersion = 0.75,
  speakerMode = 1,
  abMatch = true,
  s8uCal = true,
  landscape = true,
  lookMode = 0,
  volNorm = 0.6,
  nightMode = false,
  ctrlFn = null,
}) {
  const Cls = loadWorkletClass();
  const proc = new Cls();
  proc.port.onmessage({
    data: {
      cal: {
        mode: calMode,
        voiceBody,
        sighDetail: 1,
        planeSep: 1,
        ambClarity: 1,
        subImpact: 1,
      },
      abMatch,
      abLock: false,
      s8uCal,
      landscape,
      dist: 0.55,
      dolbyAssist: 1,
      hudOpen: true,
      nightMode,
    },
  });

  const N = inL.length;
  const outL = new Float32Array(N);
  const outR = new Float32Array(N);
  const params = {
    immersion: new Float32Array([immersion]),
    voice: new Float32Array([0.6]),
    bloom: new Float32Array([0.7]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.24]),
    speakerMode: new Float32Array([speakerMode]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([volNorm]),
    lookMode: new Float32Array([lookMode]),
  };

  for (let offset = 0; offset + 128 <= N; offset += 128) {
    const blkInL = inL.subarray(offset, offset + 128);
    const blkInR = inR.subarray(offset, offset + 128);
    const blkOutL = new Float32Array(128);
    const blkOutR = new Float32Array(128);
    const inputs = [[blkInL, blkInR]];
    if (ctrlFn) {
      const ctrlCh = ctrlFn(offset);
      inputs.push(ctrlCh);
    }
    proc.process(inputs, [[blkOutL, blkOutR]], params);
    outL.set(blkOutL, offset);
    outR.set(blkOutR, offset);
  }
  return { outL, outR, proc };
}

function makeStereoComplex(seconds) {
  const n = Math.floor(FS * seconds);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const voice =
      0.14 * Math.sin(2 * Math.PI * 210 * t) +
      0.09 * Math.sin(2 * Math.PI * 980 * t) +
      0.05 * Math.sin(2 * Math.PI * 2450 * t);
    const ambL = 0.08 * Math.sin(2 * Math.PI * 640 * t) + 0.05 * Math.sin(2 * Math.PI * 3200 * t);
    const ambR = 0.08 * Math.cos(2 * Math.PI * 640 * t) - 0.05 * Math.cos(2 * Math.PI * 3200 * t);
    const sub = 0.11 * Math.sin(2 * Math.PI * 95 * t);
    L[i] = voice + ambL + sub;
    R[i] = voice + ambR + sub;
  }
  return { L, R };
}

function kWeightedLufs(L, R, startSec, endSec) {
  // Exact ITU-R BS.1770-4 K-weighting at 48 kHz
  const K1 = Math.tan((Math.PI * 1681.974450955533) / FS);
  const Vh = 1.584864701130855;
  const Vb = Math.pow(Vh, 0.4996667741545416);
  const Q1 = 0.7071752369554196;
  const d1 = 1 + K1 / Q1 + K1 * K1;
  const b10 = (Vh + (Vb * K1) / Q1 + K1 * K1) / d1;
  const b11 = (2 * (K1 * K1 - Vh)) / d1;
  const b12 = (Vh - (Vb * K1) / Q1 + K1 * K1) / d1;
  const a11 = (2 * (K1 * K1 - 1)) / d1;
  const a12 = (1 - K1 / Q1 + K1 * K1) / d1;

  const K2 = Math.tan((Math.PI * 38.13547087602444) / FS);
  const Q2 = 0.5003270373238773;
  const d2 = 1 + K2 / Q2 + K2 * K2;
  const b20 = 1 / d2;
  const b21 = -2 / d2;
  const b22 = 1 / d2;
  const a21 = (2 * (K2 * K2 - 1)) / d2;
  const a22 = (1 - K2 / Q2 + K2 * K2) / d2;

  let s1L1 = 0, s1L2 = 0, s2L1 = 0, s2L2 = 0;
  let s1R1 = 0, s1R2 = 0, s2R1 = 0, s2R2 = 0;
  const iStart = Math.floor(startSec * FS);
  const iEnd = Math.min(L.length, Math.floor(endSec * FS));
  let sumSq = 0;
  let count = 0;
  for (let i = 0; i < iEnd; i++) {
    const xL = L[i], xR = R[i];
    const y1L = b10 * xL + s1L1; s1L1 = b11 * xL - a11 * y1L + s1L2; s1L2 = b12 * xL - a12 * y1L;
    const y2L = b20 * y1L + s2L1; s2L1 = b21 * y1L - a21 * y2L + s2L2; s2L2 = b22 * y1L - a22 * y2L;
    const y1R = b10 * xR + s1R1; s1R1 = b11 * xR - a11 * y1R + s1R2; s1R2 = b12 * xR - a12 * y1R;
    const y2R = b20 * y1R + s2R1; s2R1 = b21 * y1R - a21 * y2R + s2R2; s2R2 = b22 * y1R - a22 * y2R;
    if (i >= iStart) {
      sumSq += y2L * y2L + y2R * y2R;
      count++;
    }
  }
  return -0.691 + 10 * Math.log10(sumSq / Math.max(1, count) + 1e-12);
}

function maxDiff(a, b) {
  let m = 0;
  for (let i = 0; i < a.length; i++) {
    const d = Math.abs(a[i] - b[i]);
    if (d > m) m = d;
  }
  return m;
}

// 3. Zero-NaN & 4 modes
test("3. TraverseeImmersionWorklet produces 0-NaN finite output across all 4 modes", () => {
  const { L, R } = makeStereoComplex(1.0);
  for (const mode of ["v66", "current", "next", "custom"]) {
    const { outL, outR } = runWorklet({ inL: L, inR: R, calMode: mode });
    for (let i = 0; i < outL.length; i++) {
      assert.ok(Number.isFinite(outL[i]) && Number.isFinite(outR[i]), `Non-finite output in ${mode}`);
    }
  }
});

// 4. Singing vs Speech (smoothstep fix regression)
test("4. Singing vs speech detector activates on steady vibrato singing voice", () => {
  const n = Math.floor(FS * 2.5);
  const singL = new Float32Array(n);
  const singR = new Float32Array(n);
  let phase = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    // Steady sung note (261.6 Hz C4) with natural 5.5 Hz ±0.25 semitone vibrato + harmonics
    const f0 = 261.63 * Math.pow(2, (0.22 * Math.sin(2 * Math.PI * 5.5 * t)) / 12);
    phase += (2 * Math.PI * f0) / FS;
    const s = 0.22 * (Math.sin(phase) + 0.55 * Math.sin(2 * phase) + 0.30 * Math.sin(3 * phase));
    singL[i] = s;
    singR[i] = s;
  }
  const resSing = runWorklet({ inL: singL, inR: singR, calMode: "next" });
  assert.ok(
    resSing.proc.tuneSing > 0.15,
    `Expected tuneSing > 0.15 on sung voice, got ${resSing.proc.tuneSing.toFixed(4)}`
  );
});

// 5. Scene-cut ctrl[5] reaction
test("5. Depth DSP reacts cleanly to scene-cut impulse on ctrl[5]", () => {
  const { L, R } = makeStereoComplex(1.2);
  const makeCtrl = (withCut) => (offset) => {
    const ch = Array.from({ length: 6 }, () => new Float32Array(128));
    // First 0.6s strong lateral+depth shift, then abrupt cut to opposite side
    const afterCut = offset >= Math.floor(0.6 * FS);
    ch[0].fill(afterCut ? 0.1 : 0.9);
    ch[3].fill(afterCut ? -0.75 : 0.85);
    ch[4].fill(afterCut ? 0.1 : 0.85);
    if (withCut && offset >= Math.floor(0.6 * FS) && offset < Math.floor(0.6 * FS) + 256) {
      ch[5].fill(1.0);
    }
    return ch;
  };
  const noCut = runWorklet({ inL: L, inR: R, calMode: "next", ctrlFn: makeCtrl(false) });
  const withCut = runWorklet({ inL: L, inR: R, calMode: "next", ctrlFn: makeCtrl(true) });
  const delta = Math.max(maxDiff(noCut.outL, withCut.outL), maxDiff(noCut.outR, withCut.outR));
  assert.ok(delta > 1e-4, `Expected measurable scene-cut response on ctrl[5], got ${delta}`);
});

// 6. Calm-to-impact dynamic contrast preservation
test("6. Calm-to-impact dynamic contrast stays wide in Aura Next", () => {
  const n = Math.floor(FS * 3.0);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const hit = t >= 1.8 && t <= 2.3;
    const amp = hit ? 0.45 : 0.032;
    L[i] = amp * (0.55 * Math.sin(2 * Math.PI * 82 * t) + 0.30 * Math.sin(2 * Math.PI * 1100 * t));
    R[i] = amp * (0.55 * Math.sin(2 * Math.PI * 82 * t) + 0.30 * Math.cos(2 * Math.PI * 1100 * t));
  }
  const { outL, outR } = runWorklet({ inL: L, inR: R, calMode: "next", abMatch: true });
  const calmLufs = kWeightedLufs(outL, outR, 0.5, 1.6);
  const hitLufs = kWeightedLufs(outL, outR, 1.85, 2.25);
  const contrast = hitLufs - calmLufs;
  assert.ok(contrast >= 15.0, `Expected calm-to-impact contrast >= 15 LU, got ${contrast.toFixed(2)} LU`);
});

// 7. BS.1770 A/B loudness alignment
test("7. BS.1770 A/B equal-loudness matcher aligns Aura Next to v66 Pur (< 1.0 LU)", () => {
  const { L, R } = makeStereoComplex(4.5);
  const nextRes = runWorklet({ inL: L, inR: R, calMode: "next", abMatch: true, s8uCal: true });
  const v66Res = runWorklet({ inL: L, inR: R, calMode: "v66", abMatch: true, s8uCal: true });
  const lufsNext = kWeightedLufs(nextRes.outL, nextRes.outR, 2.5, 4.4);
  const lufsV66 = kWeightedLufs(v66Res.outL, v66Res.outR, 2.5, 4.4);
  const spread = Math.abs(lufsNext - lufsV66);
  assert.ok(
    spread < 1.0,
    `Expected BS.1770 A/B spread < 1.0 LU, got ${spread.toFixed(2)} LU (Next=${lufsNext.toFixed(2)}, v66=${lufsV66.toFixed(2)})`
  );
});

// 8. Dedicated Tab S8 Ultra 4-speaker acoustic calibration & bypasses
test("8. Tab S8 Ultra 4-speaker EQ active in Next on speakers & 0-diff bypassed on headphones and v66/Actuel", () => {
  const { L, R } = makeStereoComplex(1.0);

  // Active on built-in speakers in Aura Next
  const spkOn = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true });
  const spkOff = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const spkDiff = Math.max(maxDiff(spkOn.outL, spkOff.outL), maxDiff(spkOn.outR, spkOff.outR));
  assert.ok(spkDiff > 0.015, `Expected Tab S8 Ultra EQ delta > 0.015 on speakers, got ${spkDiff}`);

  // Exact 0-diff auto-bypass on headphones (speakerMode=0)
  const hpOn = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 0, abMatch: false, s8uCal: true });
  const hpOff = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 0, abMatch: false, s8uCal: false });
  const hpDiff = Math.max(maxDiff(hpOn.outL, hpOff.outL), maxDiff(hpOn.outR, hpOff.outR));
  assert.ok(hpDiff < 1e-7, `Tab S8 Ultra EQ must bypass on headphones, got diff=${hpDiff}`);

  // Exact 0-diff bypass in v66 Pur and Actuel
  for (const refMode of ["v66", "current"]) {
    const rOn = runWorklet({ inL: L, inR: R, calMode: refMode, speakerMode: 1, abMatch: false, s8uCal: true });
    const rOff = runWorklet({ inL: L, inR: R, calMode: refMode, speakerMode: 1, abMatch: false, s8uCal: false });
    const rDiff = Math.max(maxDiff(rOn.outL, rOff.outL), maxDiff(rOn.outR, rOff.outR));
    assert.ok(rDiff < 1e-7, `Tab S8 Ultra EQ must NEVER alter ${refMode}, got diff=${rDiff}`);
  }
});

// 9. Surgical Grave Voix (110–450 Hz) boosts centered speech while leaving non-vocal stereo mix untouched
test("9. Surgical Grave Voix (110–450 Hz) enriches centered dialogue with zero non-vocal mix degradation", () => {
  const n = Math.floor(FS * 2.0);
  // A) Syllabic centered speech signal (4 Hz syllabic envelope with 155 Hz chest + 330 Hz warmth + 1200 Hz formants)
  const spL = new Float32Array(n);
  const spR = new Float32Array(n);
  let ph0 = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.2 * t)), 2);
    const f0 = 152 + 24 * Math.sin(2 * Math.PI * 3.1 * t);
    ph0 += (2 * Math.PI * f0) / FS;
    const sig =
      0.22 *
      syll *
      (0.55 * Math.sin(ph0) +
        0.45 * Math.sin(2 * ph0) +
        0.35 * Math.sin(2 * Math.PI * 1150 * t) +
        0.18 * Math.sin(2 * Math.PI * 2250 * t));
    spL[i] = sig;
    spR[i] = sig;
  }
  const spBase = runWorklet({ inL: spL, inR: spR, calMode: "next", voiceBody: 1.0, abMatch: false });
  const spBoost = runWorklet({ inL: spL, inR: spR, calMode: "next", voiceBody: 1.65, abMatch: false });
  let pwrBase = 0,
    pwrBoost = 0;
  for (let i = Math.floor(0.4 * FS); i < n; i++) {
    const mBase = 0.5 * (spBase.outL[i] + spBase.outR[i]);
    const mBoost = 0.5 * (spBoost.outL[i] + spBoost.outR[i]);
    pwrBase += mBase * mBase;
    pwrBoost += mBoost * mBoost;
  }
  const speechGainDb = 10 * Math.log10((pwrBoost + 1e-12) / (pwrBase + 1e-12));
  assert.ok(
    speechGainDb > 0.35,
    `Expected Grave Voix 165% to boost centered speech > +0.35 dB, got ${speechGainDb.toFixed(3)} dB`
  );

  // B) Wide decorrelated stereo non-vocal music / ambient mix -> zero mix degradation (< 0.08 dB)
  const ambL = new Float32Array(n);
  const ambR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    ambL[i] =
      0.16 * Math.sin(2 * Math.PI * 240 * t) +
      0.12 * Math.sin(2 * Math.PI * 780 * t) +
      0.08 * Math.sin(2 * Math.PI * 2600 * t);
    ambR[i] =
      -0.16 * Math.sin(2 * Math.PI * 240 * t) +
      0.12 * Math.cos(2 * Math.PI * 780 * t) -
      0.08 * Math.cos(2 * Math.PI * 2600 * t);
  }
  const ambBase = runWorklet({ inL: ambL, inR: ambR, calMode: "next", voiceBody: 1.0, abMatch: false });
  const ambBoost = runWorklet({ inL: ambL, inR: ambR, calMode: "next", voiceBody: 1.65, abMatch: false });
  const lufsAmbBase = kWeightedLufs(ambBase.outL, ambBase.outR, 0.4, 1.9);
  const lufsAmbBoost = kWeightedLufs(ambBoost.outL, ambBoost.outR, 0.4, 1.9);
  const ambDeltaDb = Math.abs(lufsAmbBoost - lufsAmbBase);
  assert.ok(
    ambDeltaDb < 0.08,
    `Expected Grave Voix to have zero impact (< 0.08 dB) on non-vocal stereo mix, got ${ambDeltaDb.toFixed(4)} dB`
  );
});

// 10. Anti-stacking & Z-axis contrast preservation (Crest Factor never squashed)
test("10. Stacking Aura Next + Tab S8 Ultra + Grave Voix 150% preserves Crest Factor & Z-axis contrast", () => {
  const n = Math.floor(FS * 2.4);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    // Combine dialogue + diffuse background + periodic sharp transient impacts
    const syll = 0.3 + 0.7 * Math.max(0, Math.sin(2 * Math.PI * 3.8 * t));
    const voice = 0.14 * syll * (Math.sin(2 * Math.PI * 185 * t) + 0.5 * Math.sin(2 * Math.PI * 1050 * t));
    const bgL = 0.05 * Math.sin(2 * Math.PI * 520 * t);
    const bgR = 0.05 * Math.cos(2 * Math.PI * 520 * t);
    const transient = (i % Math.floor(FS * 0.4)) < 180 ? 0.52 * Math.sin(2 * Math.PI * 140 * t) : 0;
    L[i] = voice + bgL + transient;
    R[i] = voice + bgR + transient;
  }
  const stacked = runWorklet({
    inL: L,
    inR: R,
    calMode: "next",
    voiceBody: 1.5,
    speakerMode: 1,
    s8uCal: true,
    abMatch: true,
  });
  let peak = 0,
    sumSq = 0,
    cnt = 0;
  for (let i = Math.floor(0.5 * FS); i < n; i++) {
    const aL = Math.abs(stacked.outL[i]),
      aR = Math.abs(stacked.outR[i]);
    if (aL > peak) peak = aL;
    if (aR > peak) peak = aR;
    sumSq += 0.5 * (aL * aL + aR * aR);
    cnt++;
  }
  const rms = Math.sqrt(sumSq / cnt + 1e-12);
  const crestDb = 20 * Math.log10(peak / rms);
  assert.ok(
    crestDb >= 11.5,
    `Expected stacked DSP to preserve strong dynamic Crest Factor (>= 11.5 dB), got ${crestDb.toFixed(2)} dB`
  );
});

// 11. v66+ vocal signature in Aura Next: 1800 Hz presence + Tab S8 Ultra vocal timbre shield (1450/2850 Hz) + clean center detachment
test("11. v66+ vocal signature in Aura Next boosts 1.4–2.8 kHz vocal articulation & shields against Tab S8 Ultra cuts", () => {
  const n = Math.floor(FS * 2.0);
  // Syllabic centered dialogue with pitch-gliding speech harmonics + 1450/1800/2850 Hz formants
  const dlgL = new Float32Array(n);
  const dlgR = new Float32Array(n);
  let ph0 = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.15 + 0.85 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.2 * t)), 2);
    const f0 = 152 + 26 * Math.sin(2 * Math.PI * 3.1 * t);
    ph0 += (2 * Math.PI * f0) / FS;
    const s =
      0.20 *
      syll *
      (0.50 * Math.sin(ph0) +
        0.42 * Math.sin(2 * ph0) +
        0.30 * Math.sin(9 * ph0) +
        0.34 * Math.sin(12 * ph0) +
        0.26 * Math.sin(18 * ph0));
    dlgL[i] = s;
    dlgR[i] = s;
  }

  // Compare Aura Next (with v66+ vocal signature & S8U vocal shield) vs Actuel (calMode="current")
  const nextDlg = runWorklet({
    inL: dlgL,
    inR: dlgR,
    calMode: "next",
    speakerMode: 1,
    s8uCal: true,
    abMatch: false,
  });
  const currDlg = runWorklet({
    inL: dlgL,
    inR: dlgR,
    calMode: "current",
    speakerMode: 1,
    s8uCal: false,
    abMatch: false,
  });

  // Measure high-mid vocal articulation energy via 1st-difference (1.4–2.8 kHz weighted)
  let eNext = 0,
    eCurr = 0;
  for (let i = Math.floor(0.4 * FS); i < n; i++) {
    const mN = 0.5 * (nextDlg.outL[i] + nextDlg.outR[i]) - 0.5 * (nextDlg.outL[i - 1] + nextDlg.outR[i - 1]);
    const mC = 0.5 * (currDlg.outL[i] + currDlg.outR[i]) - 0.5 * (currDlg.outL[i - 1] + currDlg.outR[i - 1]);
    eNext += mN * mN;
    eCurr += mC * mC;
  }
  const presAdvantageDb = 10 * Math.log10((eNext + 1e-12) / (eCurr + 1e-12));
  assert.ok(
    presAdvantageDb > 0.35,
    `Expected Aura Next v66+ vocal signature to deliver stronger 1.4–2.8 kHz vocal articulation than Actuel even with S8U EQ active (> +0.35 dB, got ${presAdvantageDb.toFixed(2)} dB)`
  );
});

// 12. 6th control channel ctrl[5] scene-cut displacement (83% in 16 ms vs 30%) & Velvet 68/32 equal-level split
test("12. Scene-cut ctrl[5] reaches ~83% displacement in 16 ms (vs ~30% without) & Velvet splits 68/32 at equal level", () => {
  const Cls = loadWorkletClass();
  const proc = new Cls();
  assert.ok(
    Math.abs(proc.vnEarlyEnergy - 0.68) < 0.01 && Math.abs(proc.vnLateEnergy - 0.32) < 0.01,
    `Expected 68/32 Velvet energy split, got ${(proc.vnEarlyEnergy * 100).toFixed(1)}/${(proc.vnLateEnergy * 100).toFixed(1)}`
  );
  assert.ok(
    Math.abs(proc.vnEarlyEnergy + proc.vnLateEnergy - 1.0) < 1e-5,
    "Expected total normalized Velvet energy === 1.0"
  );

  // 16 ms at 48 kHz = 768 samples = 6 blocks of 128 samples
  const stepTest = (withCutSignal) => {
    const p = new Cls();
    const bIn = new Float32Array(128).fill(0.05);
    const bOutL = new Float32Array(128);
    const bOutR = new Float32Array(128);
    const params = {
      immersion: new Float32Array([0.75]),
      voice: new Float32Array([0.6]),
      bloom: new Float32Array([0.7]),
      reflections: new Float32Array([0.14]),
      subBody: new Float32Array([0.24]),
      speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.6]),
      lookMode: new Float32Array([0]),
    };
    for (let blk = 0; blk < 6; blk++) {
      const ctrl = Array.from({ length: 6 }, () => new Float32Array(128));
      ctrl[0].fill(1.0);
      ctrl[2].fill(1.0);
      ctrl[3].fill(1.0);
      ctrl[4].fill(1.0);
      if (withCutSignal && blk === 0) ctrl[5][0] = 1.0;
      p.process([[bIn, bIn], ctrl], [[bOutL, bOutR]], params);
    }
    return p;
  };
  const cutOn = stepTest(true);
  const cutOff = stepTest(false);
  assert.ok(
    cutOn.ctrlDepth >= 0.80 && cutOn.ctrlDepth <= 0.86 && cutOn.ctrlShot >= 0.80,
    `Expected ~83% displacement in 16 ms with ctrl[5], got ${(cutOn.ctrlDepth * 100).toFixed(1)}%`
  );
  assert.ok(
    cutOff.ctrlDepth >= 0.27 && cutOff.ctrlDepth <= 0.33,
    `Expected ~30% displacement in 16 ms without ctrl[5], got ${(cutOff.ctrlDepth * 100).toFixed(1)}%`
  );
});

// 13. 20/20 Predictive Gain Sharing at 100% immersion on a 0 dBFS climax + Original Crest Factor tracking
test("13. Predictive multi-band Gain Sharing yields immersion headroom on 0 dBFS climaxes without squashing direct signal", () => {
  const Cls = loadWorkletClass();
  const proc = new Cls();
  // Direct unit check on _gainShare: when direct signal is near ceiling (0.92) and added immersion is 0.35,
  // _gainShare scales the added immersion down to fit ceiling (0.965) without compressing direct
  const share = proc._gainShare(0.92, 0.90, 0.35, -0.35, 0.965);
  assert.ok(
    share > 0.10 && share < 0.16 && Math.abs(0.92 + share * 0.35 - 0.965) < 1e-4,
    `Expected _gainShare to allocate exact remaining headroom (0.045 / 0.35 ≈ 0.1286), got ${share.toFixed(4)}`
  );

  // Full climax test at 100% immersion (1.5 internal) with 0.95 peak climax bursts
  const n = Math.floor(FS * 1.2);
  const inL = new Float32Array(n);
  const inR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const climaxEnv = t > 0.4 && t < 0.9 ? 0.92 : 0.22;
    const mid = climaxEnv * 0.7 * Math.sin(2 * Math.PI * 440 * t);
    const side = climaxEnv * 0.45 * Math.sin(2 * Math.PI * 820 * t + 0.7);
    inL[i] = mid + side;
    inR[i] = mid - side;
  }
  const res = runWorklet({
    inL,
    inR,
    calMode: "next",
    immersion: 1.5,
    reflections: 0.45,
    abMatch: false,
  });
  assert.ok(
    res.proc.inCrestDb > 2.5 && res.proc.outCrestDb > 2.5,
    `Expected original and output Crest Factor tracking in dB (in=${res.proc.inCrestDb.toFixed(2)} dB, out=${res.proc.outCrestDb.toFixed(2)} dB)`
  );
  assert.ok(
    res.proc.limHi >= 0.97,
    `Expected scene bus limiter limHi to remain essentially untouched (>= 0.97) thanks to predictive gain sharing, got ${res.proc.limHi.toFixed(4)}`
  );
});

// 14. 20/20 Anti-Riser impact discriminator + independent impactAttack & impactBody controls
test("14. Anti-Riser impact discriminator triggers on true percussive hits while rejecting slow risers, with separate Attack/Body controls", () => {
  const Cls = loadWorkletClass();

  // A) Slow 450 ms synth riser (steady ramp from 0.02 baseline to 0.55)
  const nRiser = Math.floor(FS * 0.5);
  const riserL = new Float32Array(nRiser);
  const riserR = new Float32Array(nRiser);
  for (let i = 0; i < nRiser; i++) {
    const t = i / FS;
    // Steady baseline for first 60 ms so envelopes settle, then smooth 440 ms riser
    const u = t < 0.06 ? 0 : (t - 0.06) / 0.44;
    const amp = 0.025 * Math.pow(20, u * u);
    const s = amp * (0.65 * Math.sin(2 * Math.PI * 95 * t) + 0.35 * Math.sin(2 * Math.PI * 340 * t));
    riserL[i] = s;
    riserR[i] = s;
  }

  // B) Sharp percussive impact hit after quiet bed
  const hitL = new Float32Array(nRiser);
  const hitR = new Float32Array(nRiser);
  for (let i = 0; i < nRiser; i++) {
    const t = i / FS;
    const isHit = t >= 0.25 && t < 0.285;
    const amp = isHit ? 0.62 * Math.exp(-(t - 0.25) / 0.015) : 0.025;
    const s = amp * (0.7 * Math.sin(2 * Math.PI * 95 * t) + 0.3 * Math.sin(2 * Math.PI * 340 * t));
    hitL[i] = s;
    hitR[i] = s;
  }

  const runPeakTdA = (L, R, calExtra = {}) => {
    const p = new Cls();
    p.port.onmessage({ data: { cal: { mode: "next", ...calExtra } } });
    const params = {
      immersion: new Float32Array([0.75]),
      voice: new Float32Array([0.6]),
      bloom: new Float32Array([0.7]),
      reflections: new Float32Array([0.14]),
      subBody: new Float32Array([0.28]),
      speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.6]),
      lookMode: new Float32Array([2]),
    };
    let maxTdA = 0;
    const startMeas = Math.floor(0.08 * FS);
    for (let off = 0; off + 128 <= L.length; off += 128) {
      const bOutL = new Float32Array(128);
      const bOutR = new Float32Array(128);
      p.process([[L.subarray(off, off + 128), R.subarray(off, off + 128)]], [[bOutL, bOutR]], params);
      if (off >= startMeas && p.tdA > maxTdA) maxTdA = p.tdA;
    }
    return { p, maxTdA };
  };

  const riserRes = runPeakTdA(riserL, riserR);
  const hitRes = runPeakTdA(hitL, hitR);
  assert.ok(
    hitRes.maxTdA > 0.35 && hitRes.maxTdA > riserRes.maxTdA * 1.45,
    `Expected true percussive impact tdA (${hitRes.maxTdA.toFixed(3)}) to strongly exceed slow riser tdA (${riserRes.maxTdA.toFixed(3)})`
  );

  // Verify separate impactAttack and impactBody scaling
  const highAtk = runPeakTdA(hitL, hitR, { impactAttack: 1.6, impactBody: 0.7 }).p;
  const highBody = runPeakTdA(hitL, hitR, { impactAttack: 0.7, impactBody: 1.6 }).p;
  assert.ok(
    highAtk.tdAdb > highBody.tdAdb * 1.8 && highBody.tBassBody > highAtk.tBassBody * 1.8,
    `Expected independent impactAttack/impactBody controls (tdAdb: ${highAtk.tdAdb.toFixed(2)} vs ${highBody.tdAdb.toFixed(2)}, tBassBody: ${highBody.tBassBody.toFixed(3)} vs ${highAtk.tBassBody.toFixed(3)})`
  );
});

// 15. 20/20 Speaker-Change detection, Head-Pose XTC, 3 HRTF profiles, Strict Reference Bypass & Objective Telemetry
test("15. Speaker-change tracking, personalized Head-Pose XTC, 3 HRTF profiles, Strict Reference Bypass & Objective Telemetry", () => {
  const Cls = loadWorkletClass();

  // A) Verify Strict Reference Bypass is 100% bit-exact (delayed by exact STFT latency vfN = 512 samples)
  const procRef = new Cls();
  procRef.port.onmessage({ data: { refBypass: true } });
  const nRef = 128 * 10;
  const refInL = new Float32Array(nRef);
  const refInR = new Float32Array(nRef);
  for (let i = 0; i < nRef; i++) {
    refInL[i] = Math.sin(i * 0.13) * 0.42;
    refInR[i] = Math.cos(i * 0.17) * 0.37;
  }
  const refOutL = new Float32Array(nRef);
  const refOutR = new Float32Array(nRef);
  const params = {
    immersion: new Float32Array([0.75]),
    voice: new Float32Array([0.6]),
    bloom: new Float32Array([0.7]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.24]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([0]),
  };
  for (let off = 0; off + 128 <= nRef; off += 128) {
    const bL = new Float32Array(128);
    const bR = new Float32Array(128);
    procRef.process([[refInL.subarray(off, off + 128), refInR.subarray(off, off + 128)]], [[bL, bR]], params);
    refOutL.set(bL, off);
    refOutR.set(bR, off);
  }
  const lat = procRef.vfN;
  for (let i = lat; i < nRef; i++) {
    assert.equal(refOutL[i], refInL[i - lat], `Strict reference bypass L mismatch at ${i}`);
    assert.equal(refOutR[i], refInR[i - lat], `Strict reference bypass R mismatch at ${i}`);
  }

  // B) Verify Speaker-Change tracking + Personalized Head-Pose XTC + Objective Telemetry
  const nSpk = Math.floor(FS * 1.3);
  const spkL = new Float32Array(nSpk);
  const spkR = new Float32Array(nSpk);
  let phase = 0;
  for (let i = 0; i < nSpk; i++) {
    const t = i / FS;
    // Speaker 1 (baritone ~118 Hz) for 0..0.6s, then Speaker 2 (alto ~215 Hz) for 0.6..1.3s
    const f0 = t < 0.6 ? 118 + 10 * Math.sin(2 * Math.PI * 3 * t) : 215 + 16 * Math.sin(2 * Math.PI * 3.4 * t);
    phase += (2 * Math.PI * f0) / FS;
    const v = 0.22 * (0.6 * Math.sin(phase) + 0.4 * Math.sin(2 * phase) + 0.25 * Math.sin(3 * phase));
    const ambL = 0.06 * Math.sin(2 * Math.PI * 640 * t);
    const ambR = 0.06 * Math.cos(2 * Math.PI * 640 * t);
    spkL[i] = v + ambL;
    spkR[i] = v + ambR;
  }

  const procPose = new Cls();
  procPose.port.onmessage({
    data: {
      cal: { mode: "next", dialoguePriority: true, hrtfProfile: 2 },
      pose: { x: 0.09, d: 0.52 },
      hudOpen: true,
    },
  });
  for (let off = 0; off + 128 <= nSpk; off += 128) {
    const bL = new Float32Array(128);
    const bR = new Float32Array(128);
    procPose.process([[spkL.subarray(off, off + 128), spkR.subarray(off, off + 128)]], [[bL, bR]], params);
  }
  assert.ok(
    procPose.speakerCount >= 1 && procPose.ptF0Hz > 170,
    `Expected speaker-change detector to register transition to 215 Hz speaker (speakerCount=${procPose.speakerCount}, ptF0Hz=${procPose.ptF0Hz.toFixed(1)} Hz)`
  );
  assert.ok(
    procPose.xtcTapFL > procPose.xtcTapFR && procPose.xtcIldL < procPose.xtcIldR,
    `Expected head-pose offset x=+0.09m to create asymmetric XTC delays & ILD (tapFL=${procPose.xtcTapFL.toFixed(2)}, tapFR=${procPose.xtcTapFR.toFixed(2)})`
  );
  const msg = procPose._lastMsg;
  assert.ok(
    msg &&
      Number.isFinite(msg.lufsIn) &&
      Number.isFinite(msg.lufsOut) &&
      Number.isFinite(msg.truePeakDb) &&
      msg.truePeakDb <= 0.0 &&
      Number.isFinite(msg.correlation) &&
      Number.isFinite(msg.stereoWidth),
    `Expected complete 20/20 objective telemetry in diagnostic message, got ${JSON.stringify(msg)}`
  );
});

// 16. Étalonnage sonore (Sound Look) wiring in Cinema/Aura3D build() + contrast preserved under BS.1770 A/B matching
test("16. Sound Look works in Cinema/Aura3D build() and keeps distinct character under BS.1770 abMatch=true", () => {
  const hudSrc = moduleSources[4];
  const buildBody = hudSrc.slice(hudSrc.indexOf("function build("));
  assert.ok(
    buildBody.includes("lookStage(ac)") &&
      buildBody.includes("currentLook()") &&
      buildBody.includes("look.set("),
    "build() (Cinema & Aura 3D modes) must wire lookStage(ac) and apply currentLook()"
  );

  const { L, R } = makeStereoComplex(3.0);
  const baseRes = runWorklet({ inL: L, inR: R, calMode: "next", lookMode: 0, abMatch: true });
  const emoRes = runWorklet({ inL: L, inR: R, calMode: "next", lookMode: 3, abMatch: true });
  const voiceRes = runWorklet({ inL: L, inR: R, calMode: "next", lookMode: 4, abMatch: true });
  const actionRes = runWorklet({ inL: L, inR: R, calMode: "next", lookMode: 2, abMatch: true });

  const diffEmo = maxDiff(baseRes.outL, emoRes.outL);
  const diffVoice = maxDiff(baseRes.outL, voiceRes.outL);
  const diffAction = maxDiff(baseRes.outL, actionRes.outL);
  assert.ok(
    diffEmo > 0.025 && diffVoice > 0.025 && diffAction > 0.015,
    `Sound Looks must produce strong audible deltas under abMatch=true (emo=${diffEmo.toFixed(4)}, voice=${diffVoice.toFixed(4)}, action=${diffAction.toFixed(4)})`
  );

  const emoLufs = kWeightedLufs(emoRes.outL, emoRes.outR, 1.5, 2.9);
  const voiceLufs = kWeightedLufs(voiceRes.outL, voiceRes.outR, 1.5, 2.9);
  assert.ok(
    emoLufs > voiceLufs + 1.0,
    `EMOTION must retain richer loudness/scale vs VOICE night mode under abMatch=true (emo=${emoLufs.toFixed(2)} LU, voice=${voiceLufs.toFixed(2)} LU)`
  );
});

// 17. Vocal character preserved above bass & dense music + articulated bass punch vs sustained mud
test("17. Voices retain expressive clarity over bass/music across Emotion & Concert looks while bass stays tight", () => {
  const n = Math.floor(FS * 2.2);
  const mixL = new Float32Array(n);
  const mixR = new Float32Array(n);
  let ph = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 3.9 * t)), 2);
    const f0 = 148 + 20 * Math.sin(2 * Math.PI * 3.0 * t);
    ph += (2 * Math.PI * f0) / FS;
    const voice =
      0.16 *
      syll *
      (0.5 * Math.sin(ph) + 0.4 * Math.sin(2 * ph) + 0.32 * Math.sin(2 * Math.PI * 1850 * t) + 0.24 * Math.sin(2 * Math.PI * 2400 * t));
    // Heavy 65 Hz sub sustain + stereo music bed
    const subBed = 0.20 * Math.sin(2 * Math.PI * 65 * t);
    const musL = 0.08 * Math.sin(2 * Math.PI * 420 * t);
    const musR = -0.08 * Math.sin(2 * Math.PI * 420 * t);
    mixL[i] = voice + subBed + musL;
    mixR[i] = voice + subBed + musR;
  }

  // Verify EMOTION & CONCERT do NOT bury vocal formants compared to v66 Pur
  const v66Ref = runWorklet({ inL: mixL, inR: mixR, calMode: "v66", speakerMode: 1, s8uCal: false, abMatch: false });
  const measureVocalEdge = (res) => {
    let e = 0;
    // 1st-diff of mid weights upper vocal edge (1.8-2.4 kHz) strongly over 65 Hz sub
    for (let i = Math.floor(0.5 * FS); i < n; i++) {
      const mNow = 0.5 * (res.outL[i] + res.outR[i]);
      const mPrev = 0.5 * (res.outL[i - 1] + res.outR[i - 1]);
      const d = mNow - mPrev;
      e += d * d;
    }
    return 10 * Math.log10(e / (n - Math.floor(0.5 * FS)) + 1e-12);
  };
  const v66Edge = measureVocalEdge(v66Ref);
  for (const lookMode of [0, 3, 5]) {
    const res = runWorklet({ inL: mixL, inR: mixR, calMode: "next", speakerMode: 1, s8uCal: true, abMatch: false, lookMode });
    const edge = measureVocalEdge(res);
    assert.ok(
      edge > v66Edge + 0.4,
      `Look ${lookMode} must keep expressive vocal clarity above heavy bass & music (> v66 +0.4 dB: got ${(edge - v66Edge).toFixed(2)} dB)`
    );
  }

  // Verify transient kick articulation triggers strong bAtt without elevating steady drone bAtt
  const nBass = Math.floor(FS * 1.0);
  const kickL = new Float32Array(nBass);
  const kickR = new Float32Array(nBass);
  for (let i = 0; i < nBass; i++) {
    const t = i / FS;
    const isHit = t >= 0.45 && t < 0.52;
    const amp = isHit ? 0.55 * Math.exp(-(t - 0.45) / 0.025) : 0.08;
    const s = amp * Math.sin(2 * Math.PI * 72 * t);
    kickL[i] = s;
    kickR[i] = s;
  }
  const Cls = loadWorkletClass();
  const p = new Cls();
  p.port.onmessage({ data: { cal: { mode: "next" }, s8uCal: true, landscape: true } });
  const params = {
    immersion: new Float32Array([0.75]),
    voice: new Float32Array([0.6]),
    bloom: new Float32Array([0.7]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.28]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([3]),
  };
  let steadyBAtt = 0;
  let hitBAtt = 0;
  for (let off = 0; off + 128 <= nBass; off += 128) {
    const bOutL = new Float32Array(128);
    const bOutR = new Float32Array(128);
    p.process([[kickL.subarray(off, off + 128), kickR.subarray(off, off + 128)]], [[bOutL, bOutR]], params);
    const t = off / FS;
    if (t >= 0.25 && t <= 0.40) steadyBAtt = Math.max(steadyBAtt, p.bAtt);
    if (t >= 0.45 && t <= 0.56) hitBAtt = Math.max(hitBAtt, p.bAtt);
  }
  assert.ok(
    hitBAtt > 0.35 && hitBAtt > steadyBAtt * 2.5,
    `Expected transient bass kick articulation (bAtt=${hitBAtt.toFixed(3)}) to strongly dominate steady bass sustain (${steadyBAtt.toFixed(3)})`
  );
});

// 18. Expanded 3D holographic projection (XTC + Blauert rear wrap + vertical dome) with intact <210 Hz bass & centered dialogue
test("18. Expanded 3D module widens holographic stage & overhead lift without thining <200 Hz bass or coloring centered speech", () => {
  const n = Math.floor(FS * 2.2);
  const inL = new Float32Array(n);
  const inR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const sub65 = 0.22 * Math.sin(2 * Math.PI * 65 * t);
    const voiceCenter = 0.14 * Math.sin(2 * Math.PI * 480 * t) + 0.11 * Math.sin(2 * Math.PI * 1850 * t);
    // Wide diffuse ambient sparkle (out-of-phase L/R at 1.1 kHz + 5.2 kHz overhead sparkle)
    const wideMid = 0.08 * Math.sin(2 * Math.PI * 1100 * t);
    const wideHigh = 0.07 * Math.sin(2 * Math.PI * 5200 * t);
    inL[i] = sub65 + voiceCenter + wideMid + wideHigh;
    inR[i] = sub65 + voiceCenter - wideMid - wideHigh;
  }

  const measureSideRms = (res) => {
    let e = 0;
    const s0 = Math.floor(0.8 * FS);
    for (let i = s0; i < n; i++) {
      const s = 0.5 * (res.outL[i] - res.outR[i]);
      e += s * s;
    }
    return Math.sqrt(e / (n - s0));
  };
  const measureMidBand = (res, fHz) => {
    let c = 0, s = 0;
    const s0 = Math.floor(0.8 * FS);
    for (let i = s0; i < n; i++) {
      const m = 0.5 * (res.outL[i] + res.outR[i]);
      const ph = (2 * Math.PI * fHz * i) / FS;
      c += m * Math.cos(ph);
      s += m * Math.sin(ph);
    }
    return Math.hypot(c, s) / (n - s0);
  };

  const nextRes = runWorklet({
    inL,
    inR,
    calMode: "next",
    immersion: 0.90,
    speakerMode: 1,
    s8uCal: false,
    abMatch: false,
  });
  const v66Res = runWorklet({
    inL,
    inR,
    calMode: "v66",
    immersion: 0.90,
    speakerMode: 1,
    s8uCal: false,
    abMatch: false,
  });

  const sideNext = measureSideRms(nextRes);
  const sideV66 = measureSideRms(v66Res);
  assert.ok(
    sideNext > sideV66 * 1.12 && nextRes.proc.gXtc > 0.15 && nextRes.proc.gRear > 0.05 && nextRes.proc.gDome > 0.02,
    `Expected stronger 3D holographic projection in Next (sideNext=${sideNext.toFixed(4)} vs sideV66=${sideV66.toFixed(4)}, gXtc=${nextRes.proc.gXtc.toFixed(3)}, gRear=${nextRes.proc.gRear.toFixed(3)}, gDome=${nextRes.proc.gDome.toFixed(3)})`
  );

  // Verify 65 Hz sub & centered speech (480 / 1850 Hz) remain intact and un-scooped by 3D expansion
  const subNext = measureMidBand(nextRes, 65);
  const subV66 = measureMidBand(v66Res, 65);
  const vocNext = measureMidBand(nextRes, 1850);
  const vocV66 = measureMidBand(v66Res, 1850);
  assert.ok(
    subNext >= subV66 * 0.92 && vocNext >= vocV66 * 1.04,
    `Expected 65 Hz bass & 1850 Hz centered voice preserved under deep 3D (sub: ${subNext.toFixed(4)} vs ${subV66.toFixed(4)}, voc: ${vocNext.toFixed(4)} vs ${vocV66.toFixed(4)})`
  );
});

// 19. Sustained 3.5s speech does not collapse mid-phrase from floor creep or get pulled down by BS.1770
test("19. Sustained 3.5s dialogue maintains stable dlgConf and level under BS.1770 abMatch=true", () => {
  const n = Math.floor(FS * 3.5);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  let ph = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.45 + 0.55 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 3.4 * t)), 2);
    const f0 = 155 + 18 * Math.sin(2 * Math.PI * 2.5 * t);
    ph += (2 * Math.PI * f0) / FS;
    const v =
      0.16 *
      syll *
      (0.55 * Math.sin(ph) + 0.45 * Math.sin(2 * ph) + 0.32 * Math.sin(6 * ph) + 0.25 * Math.sin(11 * ph));
    const ambL = 0.04 * Math.sin(2 * Math.PI * 520 * t);
    const ambR = -0.04 * Math.sin(2 * Math.PI * 520 * t);
    L[i] = v + ambL;
    R[i] = v + ambR;
  }
  const res = runWorklet({ inL: L, inR: R, calMode: "next", abMatch: true, s8uCal: true });
  assert.ok(
    res.proc.dlgConf > 0.50,
    `Expected dlgConf > 0.50 after 3.5s sustained speech (got ${res.proc.dlgConf.toFixed(3)})`
  );
  const earlyLufs = kWeightedLufs(res.outL, res.outR, 0.5, 1.3);
  const lateLufs = kWeightedLufs(res.outL, res.outR, 2.6, 3.4);
  assert.ok(
    lateLufs >= earlyLufs - 1.2,
    `Expected late phrase loudness (${lateLufs.toFixed(2)} LU) not to drop > 1.2 LU below early phrase (${earlyLufs.toFixed(2)} LU)`
  );
});

// 20. Smooth raised-cosine Bark weights prevent staircase frequency steps across 800/1250/1900 Hz boundaries
test("20. Bark STFT side weights transition smoothly without brick-wall jumps across band borders", () => {
  const Cls = loadWorkletClass();
  const proc = new Cls();
  const binHz = FS / proc.vfN;
  const kLow = Math.round(740 / binHz);
  const kHigh = Math.round(860 / binHz);
  // Simulate uniform barkDuck gradient across bands 2 -> 3 (border 800 Hz)
  proc.barkDuck[2] = 0.60;
  proc.barkDuck[3] = 0.10;
  const effAt = (k) => {
    const b0 = proc.barkLo[k],
      b1 = proc.barkHi[k];
    return (b0 >= 0 ? proc.barkDuck[b0] * proc.barkWLo[k] : 0) + (b1 >= 0 ? proc.barkDuck[b1] * proc.barkWHi[k] : 0);
  };
  let maxStep = 0;
  for (let k = kLow; k < kHigh; k++) {
    const s = Math.abs(effAt(k + 1) - effAt(k));
    if (s > maxStep) maxStep = s;
  }
  assert.ok(maxStep < 0.25, `Expected smooth inter-bin Bark step < 0.25 across 800 Hz border, got ${maxStep.toFixed(3)}`);
});

// 21. No post-transient high-bus dip pumping after sharp percussive hits
test("21. Sharp transient hit causes zero post-hit dip pumping in high/mid bus", () => {
  const n = Math.floor(FS * 1.0);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const hit = t >= 0.40 && t < 0.43 ? 0.55 * Math.exp(-(t - 0.40) / 0.008) : 0;
    const pad = 0.10 * Math.sin(2 * Math.PI * 1600 * t);
    L[i] = hit * Math.sin(2 * Math.PI * 110 * t) + pad;
    R[i] = hit * Math.sin(2 * Math.PI * 110 * t) + pad;
  }
  const Cls = loadWorkletClass();
  const p = new Cls();
  p.port.onmessage({ data: { cal: { mode: "next" }, abMatch: false } });
  const params = {
    immersion: new Float32Array([0.75]),
    voice: new Float32Array([0.6]),
    bloom: new Float32Array([0.7]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.28]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([2]),
  };
  let minTdBuf = 1.0;
  for (let off = 0; off + 128 <= n; off += 128) {
    const bL = new Float32Array(128);
    const bR = new Float32Array(128);
    p.process([[L.subarray(off, off + 128), R.subarray(off, off + 128)]], [[bL, bR]], params);
    for (let j = 0; j < p.tdBuf.length; j++) {
      if (p.tdBuf[j] < minTdBuf) minTdBuf = p.tdBuf[j];
    }
  }
  assert.ok(minTdBuf >= 0.9999, `Expected zero post-transient dip (< 1.0) in tdBuf, got ${minTdBuf.toFixed(5)}`);
});

// 22. Web speaker dialogue stability & Anti-Riser protection in Current and v66 Pure
test("22. Current and v66 Pure keep sustained dialogue level stable under BS.1770 and reject slow swells (no pumping)", () => {
  const n = Math.floor(FS * 3.5);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  let ph = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.45 + 0.55 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 3.4 * t)), 2);
    const f0 = 152 + 18 * Math.sin(2 * Math.PI * 2.5 * t);
    ph += (2 * Math.PI * f0) / FS;
    const v = 0.16 * syll * (0.55 * Math.sin(ph) + 0.45 * Math.sin(2 * ph) + 0.30 * Math.sin(6 * ph));
    const ambL = 0.05 * Math.sin(2 * Math.PI * 520 * t);
    const ambR = -0.05 * Math.sin(2 * Math.PI * 520 * t);
    L[i] = v + ambL;
    R[i] = v + ambR;
  }
  for (const mode of ["v66", "current"]) {
    const res = runWorklet({ inL: L, inR: R, calMode: mode, speakerMode: 1, abMatch: true, s8uCal: true });
    const earlyLufs = kWeightedLufs(res.outL, res.outR, 0.5, 1.3);
    const lateLufs = kWeightedLufs(res.outL, res.outR, 2.6, 3.4);
    assert.ok(
      lateLufs >= earlyLufs - 1.0,
      `${mode}: expected sustained dialogue not to drop > 1.0 LU (early=${earlyLufs.toFixed(2)}, late=${lateLufs.toFixed(2)})`
    );
  }

  // Slow 450 ms swell vs sharp hit in Current mode -> Anti-Riser must suppress swell pumping
  const nSw = Math.floor(FS * 0.5);
  const swellL = new Float32Array(nSw);
  const swellR = new Float32Array(nSw);
  const hitL = new Float32Array(nSw);
  const hitR = new Float32Array(nSw);
  for (let i = 0; i < nSw; i++) {
    const t = i / FS;
    const u = t < 0.06 ? 0 : (t - 0.06) / 0.44;
    const ampSw = 0.025 * Math.pow(20, u * u);
    swellL[i] = swellR[i] = ampSw * (0.65 * Math.sin(2 * Math.PI * 95 * t) + 0.35 * Math.sin(2 * Math.PI * 340 * t));
    const ampHit = t >= 0.25 && t < 0.285 ? 0.62 * Math.exp(-(t - 0.25) / 0.015) : 0.025;
    hitL[i] = hitR[i] = ampHit * (0.70 * Math.sin(2 * Math.PI * 95 * t) + 0.30 * Math.sin(2 * Math.PI * 340 * t));
  }
  const measureMaxTdA = (inL, inR) => {
    const Cls = loadWorkletClass();
    const p = new Cls();
    p.port.onmessage({ data: { cal: { mode: "current" } } });
    const params = {
      immersion: new Float32Array([0.75]),
      voice: new Float32Array([0.6]),
      bloom: new Float32Array([0.7]),
      reflections: new Float32Array([0.14]),
      subBody: new Float32Array([0.28]),
      speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.6]),
      lookMode: new Float32Array([2]),
    };
    let maxA = 0;
    const startMeas = Math.floor(0.08 * FS);
    for (let off = 0; off + 128 <= inL.length; off += 128) {
      p.process([[inL.subarray(off, off + 128), inR.subarray(off, off + 128)]], [[new Float32Array(128), new Float32Array(128)]], params);
      if (off >= startMeas && p.tdA > maxA) maxA = p.tdA;
    }
    return maxA;
  };
  const swTdA = measureMaxTdA(swellL, swellR);
  const hitTdA = measureMaxTdA(hitL, hitR);
  assert.ok(
    hitTdA > 0.30 && hitTdA > swTdA * 1.45,
    `Current mode Anti-Riser must reject slow swells (${swTdA.toFixed(3)}) vs true hits (${hitTdA.toFixed(3)})`
  );
});

// 23. Cinema bass impact delivers punch without crushing or pumping simultaneous dialogue in Current & v66 Pure
test("23. Cinema bass hits punch cleanly while leaving simultaneous centered voice un-pumped in Current & v66", () => {
  const n = Math.floor(FS * 1.6);
  const inL = new Float32Array(n);
  const inR = new Float32Array(n);
  const baseL = new Float32Array(n);
  const baseR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const voice = 0.14 * Math.sin(2 * Math.PI * 1150 * t);
    const impact = t >= 0.80 && t < 0.92 ? 0.56 * Math.exp(-(t - 0.80) / 0.032) * Math.sin(2 * Math.PI * 68 * t) : 0;
    baseL[i] = voice;
    baseR[i] = voice;
    inL[i] = voice + impact;
    inR[i] = voice + impact;
  }
  const voiceToneAmp = (res, s0, s1) => {
    let c = 0, s = 0;
    const i0 = Math.floor(s0 * FS), i1 = Math.floor(s1 * FS);
    for (let i = i0; i < i1; i++) {
      const m = 0.5 * (res.outL[i] + res.outR[i]);
      const ph = (2 * Math.PI * 1150 * i) / FS;
      c += m * Math.cos(ph);
      s += m * Math.sin(ph);
    }
    return Math.hypot(c, s) / (i1 - i0);
  };
  for (const mode of ["v66", "current"]) {
    const resBase = runWorklet({ inL: baseL, inR: baseR, calMode: mode, speakerMode: 1, abMatch: false, lookMode: 2 });
    const resHit = runWorklet({ inL, inR, calMode: mode, speakerMode: 1, abMatch: false, lookMode: 2 });
    const vPre = voiceToneAmp(resBase, 0.82, 0.92);
    const vDuring = voiceToneAmp(resHit, 0.82, 0.92);
    const vAfter = voiceToneAmp(resHit, 0.93, 1.05);
    assert.ok(
      vDuring >= vPre * 0.94 && vAfter >= vPre * 0.95 && resHit.proc.limFin >= 0.92,
      `${mode}: expected voice tone during/after cinema bass hit to stay un-pumped (during/pre=${(vDuring / vPre).toFixed(3)}, after/pre=${(vAfter / vPre).toFixed(3)}, limFin=${resHit.proc.limFin.toFixed(3)})`
    );
  }
});

// 24. Anti-fatigue spectral shield and post-stage coordination prevent shrill/stacked vocal & speaker glare
test("24. Anti-fatigue shield tames harsh 3.45 kHz dialogue peaks and Web player post-stage avoids 1.8 kHz / 98 Hz stacking", () => {
  const n = Math.floor(FS * 1.4);
  const shrillL = new Float32Array(n);
  const shrillR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.3 + 0.7 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.0 * t)), 2);
    const s = syll * (0.14 * Math.sin(2 * Math.PI * 220 * t) + 0.14 * Math.sin(2 * Math.PI * 3450 * t) + 0.08 * Math.sin(2 * Math.PI * 6800 * t));
    shrillL[i] = s;
    shrillR[i] = s;
  }
  for (const mode of ["v66", "current"]) {
    const res = runWorklet({ inL: shrillL, inR: shrillR, calMode: mode, speakerMode: 1, abMatch: false });
    assert.ok(
      res.proc.cHarshCut > 0.08 && res.proc.cSibCut > 0.08,
      `${mode}: expected anti-fatigue shield active on harsh dialogue (cHarshCut=${res.proc.cHarshCut.toFixed(3)}, cSibCut=${res.proc.cSibCut.toFixed(3)})`
    );
  }
  const hudSrc = moduleSources[4];
  assert.ok(
    /calState\.mode\s*===\s*"v66"\s*\?\s*0\.12\s*:\s*0/.test(hudSrc),
    "buildLight must avoid 0.48x 1.8 kHz msStage vocal stacking when TraverseeImmersionWorklet runs in v66 Pure"
  );
  assert.ok(
    /var\s+postBassScale\s*=[\s\S]{0,240}\?\s*0\.45\s*:\s*0\.55/.test(hudSrc),
    "buildLight must coordinate post-stage 98 Hz bass headroom across Current and v66 Pure on speakers"
  );
  const motionSrc = moduleSources[1];
  assert.ok(
    /tgt\s*<\s*0\.76\s*\?\s*0\.76/.test(motionSrc),
    "AuraLimit slow level compensator must keep >= 0.76 floor to avoid dragging dialogue down"
  );
});

// 25. Caractère Voix works across v66, Actuel & Aura Next with adaptive vocal level + BS.1770 compensation & zero music leak
test("25. Caractère Voix 160% boosts centered speech (incl. quieter dialogue) across v66/Actuel/Next without music leak", () => {
  const n = Math.floor(FS * 2.2);
  // A) Recessed / quieter syllabic centered speech
  const spL = new Float32Array(n);
  const spR = new Float32Array(n);
  let ph0 = 0;
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.1 * t)), 2);
    const f0 = 156 + 22 * Math.sin(2 * Math.PI * 3.0 * t);
    ph0 += (2 * Math.PI * f0) / FS;
    const s =
      0.085 *
      syll *
      (0.52 * Math.sin(ph0) +
        0.42 * Math.sin(2 * ph0) +
        0.34 * Math.sin(2 * Math.PI * 1120 * t) +
        0.22 * Math.sin(2 * Math.PI * 2100 * t));
    spL[i] = s;
    spR[i] = s;
  }
  // B) Wide decorrelated non-vocal stereo music
  const musL = new Float32Array(n);
  const musR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    musL[i] = 0.16 * Math.sin(2 * Math.PI * 240 * t) + 0.11 * Math.sin(2 * Math.PI * 820 * t) + 0.07 * Math.sin(2 * Math.PI * 2400 * t);
    musR[i] = -0.16 * Math.sin(2 * Math.PI * 240 * t) + 0.11 * Math.cos(2 * Math.PI * 820 * t) - 0.07 * Math.cos(2 * Math.PI * 2400 * t);
  }

  for (const mode of ["v66", "current", "next"]) {
    const baseDlg = runWorklet({ inL: spL, inR: spR, calMode: mode, voiceBody: 1.0, abMatch: true });
    const boostDlg = runWorklet({ inL: spL, inR: spR, calMode: mode, voiceBody: 1.6, abMatch: true });
    const dlgGainDb =
      kWeightedLufs(boostDlg.outL, boostDlg.outR, 0.5, 2.1) -
      kWeightedLufs(baseDlg.outL, baseDlg.outR, 0.5, 2.1);
    assert.ok(
      dlgGainDb >= 0.85,
      `${mode}: expected Caractère Voix 160% with abMatch=true to lift quieter speech >= +0.85 LU, got ${dlgGainDb.toFixed(2)} LU`
    );

    const baseMus = runWorklet({ inL: musL, inR: musR, calMode: mode, voiceBody: 1.0, abMatch: false });
    const boostMus = runWorklet({ inL: musL, inR: musR, calMode: mode, voiceBody: 1.6, abMatch: false });
    const musDeltaDb = Math.abs(
      kWeightedLufs(boostMus.outL, boostMus.outR, 0.5, 2.1) -
      kWeightedLufs(baseMus.outL, baseMus.outR, 0.5, 2.1)
    );
    assert.ok(
      musDeltaDb < 0.08,
      `${mode}: expected Caractère Voix 160% to leave non-vocal stereo music untouched (< 0.08 LU), got ${musDeltaDb.toFixed(4)} LU`
    );
  }
});

// 26. Traversée HUD pill exposes Caractère Voix and preserves active mode without forcing Aura Next
test("26. Traversée HUD pill displays Caractère Voix, stays active in all modes, and never forces mode switch", () => {
  const hudSrc = moduleSources[4];
  assert.ok(
    hudSrc.includes('voiceBassTitle.textContent = "Caractère Voix"'),
    "HUD pill must display 'Caractère Voix'"
  );
  assert.ok(
    /voiceBassInput\.addEventListener\("input"[\s\S]{0,220}applyCalState\(Object\.assign\(\{\},\s*calState,\s*\{\s*voiceBody:\s*nextVal\s*\}\)/.test(hudSrc),
    "HUD Caractère Voix slider must preserve calState.mode without forcing 'next'"
  );
  assert.ok(
    hudSrc.includes('voiceBassWrap.style.opacity = "1"') && hudSrc.includes("voicePresNode"),
    "HUD Caractère Voix pill must remain full opacity in all modes and Cinema chain must wire voicePresNode"
  );
});

// 27. Auto-calibration xtcCalUs & headOffset bridge forwarding + Aura Next XTC trim application
test("27. Bridge forwards xtcCalUs & headOffset and worklet applies acoustic XTC trim in Aura Next", () => {
  const bridgeSrc = moduleSources[0];
  const hudSrc = moduleSources[4];
  assert.ok(
    bridgeSrc.includes("settings.headOffset") && bridgeSrc.includes("settings.xtcCalUs"),
    "01-bridge-core.js calWizSig must track settings.headOffset and settings.xtcCalUs"
  );
  assert.ok(
    hudSrc.includes("s.headOffset") && hudSrc.includes("xtcCalUs: xtcCalUsVal"),
    "05-hud-and-shield.js must forward headOffset fallback and xtcCalUs to immersionNode"
  );

  const Cls = loadWorkletClass();
  const baseProc = new Cls();
  const trimProc = new Cls();
  baseProc.port.onmessage({ data: { cal: { mode: "next" }, dist: 0.55, spkHalf: 0.159, xtcCalUs: 0 } });
  trimProc.port.onmessage({ data: { cal: { mode: "next" }, dist: 0.55, spkHalf: 0.159, xtcCalUs: 40 } });

  const { L, R } = makeStereoComplex(0.2);
  const params = {
    immersion: new Float32Array([0.75]),
    voice: new Float32Array([0.55]),
    bloom: new Float32Array([0.7]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.22]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([0]),
  };
  for (let off = 0; off + 128 <= L.length; off += 128) {
    baseProc.process([[L.subarray(off, off + 128), R.subarray(off, off + 128)]], [[new Float32Array(128), new Float32Array(128)]], params);
    trimProc.process([[L.subarray(off, off + 128), R.subarray(off, off + 128)]], [[new Float32Array(128), new Float32Array(128)]], params);
  }
  assert.ok(
    trimProc.xtcTapFL > baseProc.xtcTapFL + 1.5 && trimProc.xtcTapFR > baseProc.xtcTapFR + 1.5,
    `Expected xtcCalUs=+40 us to shift XTC fractional taps by ~1.92 samples at 48 kHz (base=${baseProc.xtcTapFL.toFixed(2)}, trim=${trimProc.xtcTapFL.toFixed(2)})`
  );
});

// 28. 5-band Room Auto-EQ cuts 320 Hz resonance on speakers, 0-diff bypassed on headphones or OFF, and wired in bridge/HUD
test("28. 5-band Room Auto-EQ shapes speakers, bypasses headphones/off with 0-diff, and is wired in bridge & HUD", () => {
  const bridgeSrc = moduleSources[0];
  const hudSrc = moduleSources[4];
  assert.ok(
    bridgeSrc.includes("settings.roomEqOn") &&
      bridgeSrc.includes("settings.roomEq") &&
      bridgeSrc.includes("settings.liveHeadTrack") &&
      bridgeSrc.includes("settings.respiration"),
    "01-bridge-core.js must track roomEqOn, roomEq, liveHeadTrack, and respiration"
  );
  assert.ok(
    hudSrc.includes("roomEqOn:") &&
      hudSrc.includes("roomEq:") &&
      hudSrc.includes("respiration:") &&
      hudSrc.includes('bridge.report("headtrack"') &&
      hudSrc.includes('bridge.report("respiration"'),
    "05-hud-and-shield.js must forward Room Auto-EQ / Respiration and expose discrete HUD toggles"
  );

  const n = Math.floor(FS * 1.2);
  const tL = new Float32Array(n);
  const tR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const s = 0.28 * Math.sin((2 * Math.PI * 320 * i) / FS);
    tL[i] = s;
    tR[i] = s;
  }

  const runWithRoomEq = (speakerMode, roomEqOn, roomEq) => {
    const Cls = loadWorkletClass();
    const p = new Cls();
    p.port.onmessage({ data: { cal: { mode: "next" }, s8uCal: false, abMatch: false, roomEqOn, roomEq } });
    const outL = new Float32Array(n);
    const outR = new Float32Array(n);
    const params = {
      immersion: new Float32Array([0.6]),
      voice: new Float32Array([0.5]),
      bloom: new Float32Array([0.5]),
      reflections: new Float32Array([0.12]),
      subBody: new Float32Array([0.2]),
      speakerMode: new Float32Array([speakerMode]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.6]),
      lookMode: new Float32Array([0]),
    };
    for (let off = 0; off + 128 <= n; off += 128) {
      const bL = new Float32Array(128);
      const bR = new Float32Array(128);
      p.process([[tL.subarray(off, off + 128), tR.subarray(off, off + 128)]], [[bL, bR]], params);
      outL.set(bL, off);
      outR.set(bR, off);
    }
    return { outL, outR };
  };

  const sliceRmsDb = (buf, s, e) => {
    let acc = 0;
    for (let i = s; i < e; i++) acc += buf[i] * buf[i];
    return 10 * Math.log10(acc / Math.max(1, e - s) + 1e-12);
  };
  const cutBands = [0, -3.5, 0, 0, 0];
  const spkOff = runWithRoomEq(1, false, cutBands);
  const spkOn = runWithRoomEq(1, true, cutBands);
  const spkDeltaDb = sliceRmsDb(spkOn.outL, Math.floor(0.35 * FS), n) - sliceRmsDb(spkOff.outL, Math.floor(0.35 * FS), n);
  assert.ok(
    spkDeltaDb <= -2.2 && spkDeltaDb >= -4.2,
    `Expected Room Auto-EQ -3.5 dB at 320 Hz to cut speakers cleanly (-4.2..-2.2 dB), got ${spkDeltaDb.toFixed(2)} dB`
  );

  const hpOff = runWithRoomEq(0, false, cutBands);
  const hpOn = runWithRoomEq(0, true, cutBands);
  const hpDiff = maxDiff(hpOff.outL, hpOn.outL);
  assert.equal(hpDiff, 0, `Expected 0-diff bypass on headphones for Room Auto-EQ, got ${hpDiff}`);
});

// 29. Dynamic Scene Respiration expands stereo stage on wide action/music without pumping centered dialogue
test("29. Dynamic Scene Respiration SPECTACULAR > NATURAL > OFF on wide stereo while centered dialogue stays rock-solid", () => {
  const n = Math.floor(FS * 1.6);
  const actL = new Float32Array(n);
  const actR = new Float32Array(n);
  const vocL = new Float32Array(n);
  const vocR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const mid = 0.08 * Math.sin(2 * Math.PI * 180 * t);
    const side = 0.16 * Math.sin(2 * Math.PI * 440 * t) + 0.12 * Math.sin(2 * Math.PI * 1350 * t);
    actL[i] = mid + side;
    actR[i] = mid - side;

    const syll = 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4 * t)), 2);
    const v = 0.14 * syll * (0.55 * Math.sin(2 * Math.PI * 175 * t) + 0.45 * Math.sin(2 * Math.PI * 950 * t) + 0.28 * Math.sin(2 * Math.PI * 2100 * t));
    vocL[i] = v;
    vocR[i] = v;
  }

  const runResp = (inL, inR, respiration) => {
    const Cls = loadWorkletClass();
    const p = new Cls();
    p.port.onmessage({ data: { cal: { mode: "next" }, s8uCal: false, abMatch: false, respiration } });
    const outL = new Float32Array(n);
    const outR = new Float32Array(n);
    const params = {
      immersion: new Float32Array([0.75]),
      voice: new Float32Array([0.55]),
      bloom: new Float32Array([0.65]),
      reflections: new Float32Array([0.16]),
      subBody: new Float32Array([0.24]),
      speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.6]),
      lookMode: new Float32Array([0]),
    };
    for (let off = 0; off + 128 <= n; off += 128) {
      const bL = new Float32Array(128);
      const bR = new Float32Array(128);
      p.process([[inL.subarray(off, off + 128), inR.subarray(off, off + 128)]], [[bL, bR]], params);
      outL.set(bL, off);
      outR.set(bR, off);
    }
    return { outL, outR };
  };

  const start = Math.floor(0.5 * FS);
  const sideRms = (res) => {
    let s = 0;
    for (let i = start; i < n; i++) {
      const d = 0.5 * (res.outL[i] - res.outR[i]);
      s += d * d;
    }
    return Math.sqrt(s / (n - start));
  };

  const wOff = sideRms(runResp(actL, actR, 0));
  const wNat = sideRms(runResp(actL, actR, 1));
  const wSpect = sideRms(runResp(actL, actR, 2));
  assert.ok(
    wSpect > wNat && wNat > wOff * 1.03,
    `Expected wide stereo stage SPECTACULAR (${wSpect.toFixed(4)}) > NATURAL (${wNat.toFixed(4)}) > OFF (${wOff.toFixed(4)})`
  );

  const sliceRmsDb = (buf, s, e) => {
    let acc = 0;
    for (let i = s; i < e; i++) acc += buf[i] * buf[i];
    return 10 * Math.log10(acc / Math.max(1, e - s) + 1e-12);
  };
  const vOff = runResp(vocL, vocR, 0);
  const vSpect = runResp(vocL, vocR, 2);
  const vocDelta = Math.abs(sliceRmsDb(vSpect.outL, start, n) - sliceRmsDb(vOff.outL, start, n));
  assert.ok(
    vocDelta < 0.25,
    `Expected centered dialogue level to remain stable across Scene Respiration modes (< 0.25 dB), got ${vocDelta.toFixed(3)} dB`
  );
});

// 30. Dual-Band Holographic Off-Screen XTC widens both low-mid (420 Hz) and presence (3.2 kHz) in Aura Next & 0-diff bypasses headphones
test("30. Dual-Band Holographic XTC widens low-mid (420 Hz) and presence (3.2 kHz) off-screen in Aura Next with 0-diff headphone bypass", () => {
  const n = Math.floor(FS * 1.4);
  const start = Math.floor(0.45 * FS);
  const makeWide = (fSide) => {
    const l = new Float32Array(n);
    const r = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const mid = 0.05 * Math.sin(2 * Math.PI * 140 * t);
      const side = 0.14 * Math.sin(2 * Math.PI * fSide * t);
      l[i] = mid + side;
      r[i] = mid - side;
    }
    return { l, r };
  };

  const runDual = (sig, { mode, spk, poseX = 0 }) => {
    const Cls = loadWorkletClass();
    const p = new Cls();
    p.port.onmessage({
      data: { cal: { mode }, s8uCal: false, abMatch: false, respiration: 0, poseX, landscape: true },
    });
    const outL = new Float32Array(n);
    const outR = new Float32Array(n);
    const params = {
      immersion: new Float32Array([0.82]),
      voice: new Float32Array([0.55]),
      bloom: new Float32Array([0.65]),
      reflections: new Float32Array([0.14]),
      subBody: new Float32Array([0.20]),
      speakerMode: new Float32Array([spk]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.65]),
      lookMode: new Float32Array([0]),
    };
    for (let off = 0; off + 128 <= n; off += 128) {
      const bL = new Float32Array(128);
      const bR = new Float32Array(128);
      p.process([[sig.l.subarray(off, off + 128), sig.r.subarray(off, off + 128)]], [[bL, bR]], params);
      outL.set(bL, off);
      outR.set(bR, off);
    }
    return { outL, outR };
  };

  const sideRms = (res) => {
    let s = 0;
    for (let i = start; i < n; i++) {
      const d = 0.5 * (res.outL[i] - res.outR[i]);
      s += d * d;
    }
    return Math.sqrt(s / (n - start));
  };

  const lowSig = makeWide(420);
  const hiSig = makeWide(3200);

  const loV66 = sideRms(runDual(lowSig, { mode: "v66", spk: 1 }));
  const loNext = sideRms(runDual(lowSig, { mode: "next", spk: 1 }));
  assert.ok(
    loNext > loV66 * 1.15,
    `Expected Dual-Band XTC low-mid (420 Hz) wider in Aura Next (${loNext.toFixed(4)}) vs v66 (${loV66.toFixed(4)})`
  );

  const hiV66 = sideRms(runDual(hiSig, { mode: "v66", spk: 1 }));
  const hiNext = sideRms(runDual(hiSig, { mode: "next", spk: 1 }));
  assert.ok(
    hiNext > hiV66 * 1.15,
    `Expected Dual-Band XTC high-presence (3.2 kHz) wider in Aura Next (${hiNext.toFixed(4)}) vs v66 (${hiV66.toFixed(4)})`
  );

  // Headphones: 0-diff bypass regardless of head poseX
  const hp0 = runDual(hiSig, { mode: "next", spk: 0, poseX: 0 });
  const hp1 = runDual(hiSig, { mode: "next", spk: 0, poseX: 0.14 });
  const hpDiff = maxDiff(hp0.outL, hp1.outL);
  assert.equal(hpDiff, 0, `Expected 0-diff headphone bypass for Dual-Band XTC, got ${hpDiff}`);
});

// 31. Full-spectrum speaker refinements: zero vocal compression, 3.5 kHz fatigue shield, <55 Hz excursion guard & mono symmetry
test("31. Full-spectrum speaker refinements preserve 20 dB vocal dynamics, tame sustained 3.5 kHz glare, and guard <55 Hz excursion", () => {
  const n = Math.floor(FS * 1.6);
  const start = Math.floor(0.55 * FS);
  const rmsDb = (bufL, bufR, s0, s1) => {
    let acc = 0;
    for (let i = s0; i < s1; i++) acc += 0.5 * (bufL[i] * bufL[i] + bufR[i] * bufR[i]);
    return 10 * Math.log10(acc / Math.max(1, s1 - s0) + 1e-18);
  };

  // A) Zero vocal dynamic compression: -28 dBFS whisper vs -8 dBFS shout (+20.0 dB) must stay within ±0.5 dB
  const makeVoice = (amp) => {
    const l = new Float32Array(n);
    const r = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const v =
        amp *
        (0.50 * Math.sin(2 * Math.PI * 210 * t) +
          0.38 * Math.sin(2 * Math.PI * 420 * t) +
          0.32 * Math.sin(2 * Math.PI * 1150 * t) +
          0.22 * Math.sin(2 * Math.PI * 2400 * t) +
          0.12 * Math.sin(2 * Math.PI * 9200 * t));
      l[i] = v;
      r[i] = v;
    }
    return { l, r };
  };
  const wSig = makeVoice(0.032);
  const sSig = makeVoice(0.320);
  const wOut = runWorklet({ inL: wSig.l, inR: wSig.r, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const sOut = runWorklet({ inL: sSig.l, inR: sSig.r, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const inRatio = rmsDb(sSig.l, sSig.r, start, n) - rmsDb(wSig.l, wSig.r, start, n);
  const outRatio = rmsDb(sOut.outL, sOut.outR, start, n) - rmsDb(wOut.outL, wOut.outR, start, n);
  assert.ok(
    outRatio >= inRatio - 0.5 && outRatio <= inRatio + 0.85,
    `Expected zero vocal dynamic compression (inRatio=${inRatio.toFixed(2)} dB, outRatio=${outRatio.toFixed(2)} dB)`
  );

  // Centered mono voice symmetry (zero leak from lateral >1.2 kHz all-pass diffusion)
  let maxAsym = 0;
  for (let i = start; i < n; i++) {
    const d = Math.abs(wOut.outL[i] - wOut.outR[i]);
    if (d > maxAsym) maxAsym = d;
  }
  assert.ok(maxAsym < 1e-4, `Expected lateral micro-diffusion to preserve mono vocal symmetry, maxAsym=${maxAsym}`);

  // B) Dynamic 3.5 kHz ear-fatigue shield
  const nH = Math.floor(FS * 2.2);
  const sH = Math.floor(1.4 * FS);
  const makeTone = (fHz, amp, len) => {
    const l = new Float32Array(len);
    const r = new Float32Array(len);
    for (let i = 0; i < len; i++) {
      const v = amp * Math.sin((2 * Math.PI * fHz * i) / FS);
      l[i] = v;
      r[i] = v;
    }
    return { l, r };
  };
  const soft3k5 = makeTone(3500, 0.045, nH);
  const loud3k5 = makeTone(3500, 0.360, nH);
  const outSoft = runWorklet({ inL: soft3k5.l, inR: soft3k5.r, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const outLoud = runWorklet({ inL: loud3k5.l, inR: loud3k5.r, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const gSoft = rmsDb(outSoft.outL, outSoft.outR, sH, nH) - rmsDb(soft3k5.l, soft3k5.r, sH, nH);
  const gLoud = rmsDb(outLoud.outL, outLoud.outR, sH, nH) - rmsDb(loud3k5.l, loud3k5.r, sH, nH);
  assert.ok(
    gLoud < gSoft - 0.5,
    `Expected dynamic 3.5 kHz fatigue shield to damp sustained harshness (softGain=${gSoft.toFixed(2)} dB, loudGain=${gLoud.toFixed(2)} dB)`
  );

  // C) < 55 Hz speaker excursion guard trims excessive 38 Hz cone rumble in Aura Next vs v66
  const infra38 = makeTone(38, 0.48, n);
  const infNext = runWorklet({ inL: infra38.l, inR: infra38.r, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false, subBody: 0.36 });
  const infV66 = runWorklet({ inL: infra38.l, inR: infra38.r, calMode: "v66", speakerMode: 1, abMatch: false, s8uCal: false, subBody: 0.36 });
  const dft38 = (res) => {
    let c = 0, s = 0;
    for (let i = start; i < n; i++) {
      const m = 0.5 * (res.outL[i] + res.outR[i]);
      const a = (2 * Math.PI * 38 * i) / FS;
      c += m * Math.cos(a);
      s += m * Math.sin(a);
    }
    return (2 * Math.hypot(c, s)) / (n - start);
  };
  const aNext = dft38(infNext);
  const aV66 = dft38(infV66);
  assert.ok(
    aNext < aV66 * 0.92,
    `Expected <55 Hz excursion guard to trim 38 Hz cone rumble in Aura Next (${aNext.toFixed(4)}) vs v66 (${aV66.toFixed(4)})`
  );
});

// ---------------------------------------------------------------------------
// Test 32: True Peak 4x real polyphase (-1.0 dBTP, 1.50 ms lookahead, latency-compensated strictRef)
// ---------------------------------------------------------------------------
test("32. True Peak 4x real polyphase (-1.0 dBTP, 1.50 ms lookahead, exact strictRef alignment)", () => {
  const Cls = loadWorkletClass();
  const proc = new Cls();
  assert.strictEqual(proc.laLen, Math.round(0.0015 * FS), "Expected 1.50 ms lookahead (72 samples @ 48 kHz)");
  assert.ok(Math.abs(proc.tpCeil - 0.8912509381337456) < 1e-6, "Expected -1.0 dBTP ceiling");

  // A) Quarter-phase asymmetric fs/4 hot burst capped strictly <= -0.90 dBTP
  const n = Math.floor(FS * 1.2);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const s =
      i >= Math.floor(0.35 * FS) && i < Math.floor(0.75 * FS)
        ? 1.18 * Math.sin(2 * Math.PI * (FS / 4) * t + (3 * Math.PI) / 8)
        : 0.06 * Math.sin(2 * Math.PI * 440 * t);
    L[i] = s;
    R[i] = s;
  }
  const res = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  let maxOut = 0;
  for (let i = 0; i < n; i++) {
    const a = Math.max(Math.abs(res.outL[i]), Math.abs(res.outR[i]));
    if (a > maxOut) maxOut = a;
  }
  assert.ok(maxOut <= 0.91, `Expected 1.50 ms 4x True-Peak limiter to cap output <= 0.91 (got ${maxOut.toFixed(4)})`);
  assert.ok(
    Number.isFinite(res.proc.truePeakDb) && res.proc.truePeakDb <= -0.9,
    `Expected real 4x polyphase telemetry truePeakDb <= -0.9 dBTP (got ${res.proc.truePeakDb})`
  );

  // B) strictRef aligns to exact vfN + laLen (512 + 72 = 584 samples) in Aura Next
  const procSr = new Cls();
  procSr.port.onmessage({ data: { cal: { mode: "next" }, strictRef: true, abMatch: false, s8uCal: false } });
  const params = {
    immersion: new Float32Array([0.75]),
    voice: new Float32Array([0.6]),
    bloom: new Float32Array([0.7]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.24]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([0]),
  };
  const nSr = 128 * 96;
  const srInL = new Float32Array(nSr);
  const srInR = new Float32Array(nSr);
  const srOutL = new Float32Array(nSr);
  const srOutR = new Float32Array(nSr);
  for (let i = 0; i < nSr; i++) {
    srInL[i] = 0.25 * Math.sin((2 * Math.PI * 523 * i) / FS);
    srInR[i] = 0.22 * Math.cos((2 * Math.PI * 784 * i) / FS);
  }
  for (let off = 0; off + 128 <= nSr; off += 128) {
    const bL = new Float32Array(128);
    const bR = new Float32Array(128);
    procSr.process([[srInL.subarray(off, off + 128), srInR.subarray(off, off + 128)]], [[bL, bR]], params);
    srOutL.set(bL, off);
    srOutR.set(bR, off);
  }
  const totalLat = procSr.vfN + procSr.laLen;
  let maxErr = 0;
  for (let i = totalLat + 8000; i < nSr; i++) {
    const e = Math.max(Math.abs(srOutL[i] - srInL[i - totalLat]), Math.abs(srOutR[i] - srInR[i - totalLat]));
    if (e > maxErr) maxErr = e;
  }
  assert.ok(maxErr < 1e-4, `Expected strictRef exact latency vfN + laLen (${totalLat}), maxErr=${maxErr}`);
});

// ---------------------------------------------------------------------------
// Test 33: Adaptive bass harmonic self-backoff & freed cinema ambience behind dialogues
// ---------------------------------------------------------------------------
test("33. Adaptive bass harmonic self-backoff, freed <340 Hz / >3.2 kHz ambience & musical depth", () => {
  const n = Math.floor(FS * 1.4);
  const start = Math.floor(0.5 * FS);

  // A) Harmonic self-backoff: rich natural 122 Hz bass reduces synthetic harmonics vs pure 52 Hz sub
  const pureL = new Float32Array(n);
  const pureR = new Float32Array(n);
  const richL = new Float32Array(n);
  const richR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const p52 = 0.22 * Math.sin(2 * Math.PI * 52 * t);
    const rMix = p52 + 0.28 * Math.sin(2 * Math.PI * 122 * t);
    pureL[i] = pureR[i] = p52;
    richL[i] = richR[i] = rMix;
  }
  const resPure = runWorklet({ inL: pureL, inR: pureR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false, subBody: 0.36 });
  const resRich = runWorklet({ inL: richL, inR: richR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false, subBody: 0.36 });
  assert.ok(
    resPure.proc.harmBackoff > 0.85 && resRich.proc.harmBackoff < resPure.proc.harmBackoff - 0.15,
    `Expected harmonic self-backoff on naturally rich mid-bass (pure=${resPure.proc.harmBackoff.toFixed(3)}, rich=${resRich.proc.harmBackoff.toFixed(3)})`
  );

  // B) Freed <340 Hz warmth & >3.2 kHz air behind active dialogue: speech-triggered ducking focuses on 900 Hz vocal core
  const dL = new Float32Array(n);
  const dR = new Float32Array(n);
  const sOnlyL = new Float32Array(n);
  const sOnlyR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.30 + 0.70 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.2 * t)), 2);
    const voice =
      0.24 *
      syll *
      (0.50 * Math.sin(2 * Math.PI * 195 * t) +
        0.40 * Math.sin(2 * Math.PI * 580 * t) +
        0.32 * Math.sin(2 * Math.PI * 1420 * t) +
        0.20 * Math.sin(2 * Math.PI * 2450 * t));
    const side =
      0.08 * Math.sin(2 * Math.PI * 210 * t) +
      0.08 * Math.sin(2 * Math.PI * 900 * t) +
      0.08 * Math.sin(2 * Math.PI * 6200 * t);
    dL[i] = voice + side;
    dR[i] = voice - side;
    sOnlyL[i] = side;
    sOnlyR[i] = -side;
  }
  const resDlg = runWorklet({ inL: dL, inR: dR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const resNoDlg = runWorklet({ inL: sOnlyL, inR: sOnlyR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: false });
  const sideBinDb = (lArr, rArr, fHz) => {
    let c = 0, s = 0;
    for (let i = start; i < n; i++) {
      const sd = 0.5 * (lArr[i] - rArr[i]);
      const a = (2 * Math.PI * fHz * i) / FS;
      c += sd * Math.cos(a);
      s += sd * Math.sin(a);
    }
    return 20 * Math.log10((2 * Math.hypot(c, s)) / (n - start) + 1e-12);
  };
  const duck210 = sideBinDb(resDlg.outL, resDlg.outR, 210) - sideBinDb(resNoDlg.outL, resNoDlg.outR, 210);
  const duck900 = sideBinDb(resDlg.outL, resDlg.outR, 900) - sideBinDb(resNoDlg.outL, resNoDlg.outR, 900);
  const duck6200 = sideBinDb(resDlg.outL, resDlg.outR, 6200) - sideBinDb(resNoDlg.outL, resNoDlg.outR, 6200);
  assert.ok(
    duck210 > duck900 + 0.5 && duck6200 > duck900 + 0.12,
    `Expected surgical vocal mask to keep 210 Hz (${duck210.toFixed(2)} dB) & 6.2 kHz (${duck6200.toFixed(2)} dB) freer than 900 Hz (${duck900.toFixed(2)} dB)`
  );
});

// ---------------------------------------------------------------------------
// Test 34: Stereo traversal refinements (slow camera-pan rejection & brief occlusion coasting)
// ---------------------------------------------------------------------------
test("34. Stereo traversal refinements (slow pan cameraLike + brief occlusion coasting + AuraScene band-selective duck)", () => {
  const bridgeSrc = moduleSources[0];
  const motionSrc = moduleSources[1];

  assert.ok(
    bridgeSrc.includes("const slowPan = activeRegions >= 5") && bridgeSrc.includes("const cameraLike = slowPan ||"),
    "Expected slow camera-pan discrimination in 01-bridge-core.js"
  );
  assert.ok(
    motionSrc.includes("this.act * this.speechBand[k]"),
    "Expected band-selective dialogue unmasking in AuraScene.place"
  );
  assert.ok(
    motionSrc.includes("age < .21") && motionSrc.includes("const coastDecay = Math.max(.38, 1 - Math.max(0, age) * 2.8)"),
    "Expected extended brief occlusion coasting (0.21s) with smooth confidence decay"
  );
  assert.ok(
    motionSrc.includes("this.panTime - heard.time <= .048") && motionSrc.includes("heard.pan * motion.x > 0"),
    "Expected refined A/V temporal coherence window (48 ms) with directional agreement"
  );
});

// ---------------------------------------------------------------------------
// Test 35: Startup 2x catch-up guard + musical tablet bass under dialogue + lateral SFX separation
// ---------------------------------------------------------------------------
test("35. Startup 2x catch-up guard, continuous musical bass under dialogue, and lateral SFX articulation", () => {
  const graphSrc = moduleSources[3];
  const shieldSrc = moduleSources[4];

  // A) Startup 2x catch-up prevention: defer createMediaElementSource until AudioContext is running,
  //    then attach immediately via pass-through without blocking on worklet load.
  assert.ok(
    shieldSrc.includes("var pendingAttach =") &&
      shieldSrc.includes('ac.state === "running"') &&
      shieldSrc.includes("runOpen()") &&
      shieldSrc.includes('ac.addEventListener("statechange", onRunning)'),
    "Expected suspended-AudioContext attach deferral in 05-hud-and-shield.js"
  );
  assert.ok(
    graphSrc.includes("normalOut.gain.setValueAtTime(0, tAttach)") &&
      graphSrc.includes("normalOut.gain.linearRampToValueAtTime(1, tAttach + 0.018)"),
    "Expected click-free 18 ms live-attach fade-in in 04-audio-graph.js"
  );

  // B) Continuous musical bass (82 Hz) stays warm & full behind active centered dialogue on Tab S8 Ultra speakers
  const n = FS * 2;
  const start = FS;
  const bassOnlyL = new Float32Array(n);
  const bassOnlyR = new Float32Array(n);
  const bassDlgL = new Float32Array(n);
  const bassDlgR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const bass82 = 0.24 * Math.sin(2 * Math.PI * 82 * t);
    const syll = 0.30 + 0.70 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.3 * t)), 2);
    const voice =
      0.24 *
      syll *
      (0.48 * Math.sin(2 * Math.PI * 200 * t) +
        0.42 * Math.sin(2 * Math.PI * 620 * t) +
        0.34 * Math.sin(2 * Math.PI * 1480 * t) +
        0.20 * Math.sin(2 * Math.PI * 2400 * t));
    bassOnlyL[i] = bassOnlyR[i] = bass82;
    bassDlgL[i] = bassDlgR[i] = bass82 + voice;
  }
  const resBassOnly = runWorklet({ inL: bassOnlyL, inR: bassOnlyR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, subBody: 0.36 });
  const resBassDlg = runWorklet({ inL: bassDlgL, inR: bassDlgR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, subBody: 0.36 });

  const midBinDb = (lArr, rArr, fHz) => {
    let c = 0, s = 0;
    for (let i = start; i < n; i++) {
      const m = 0.5 * (lArr[i] + rArr[i]);
      const a = (2 * Math.PI * fHz * i) / FS;
      c += m * Math.cos(a);
      s += m * Math.sin(a);
    }
    return 20 * Math.log10((2 * Math.hypot(c, s)) / (n - start) + 1e-12);
  };
  const dry82Db = midBinDb(bassOnlyL, bassOnlyR, 82);
  const only82Db = midBinDb(resBassOnly.outL, resBassOnly.outR, 82);
  const dlg82Db = midBinDb(resBassDlg.outL, resBassDlg.outR, 82);
  assert.ok(
    only82Db > dry82Db + 0.6 && dlg82Db > dry82Db + 0.2 && (only82Db - dlg82Db) < 2.2,
    `Expected full musical 82 Hz tablet bass to remain solid under dialogue (dry=${dry82Db.toFixed(2)}, solo=${only82Db.toFixed(2)}, withDlg=${dlg82Db.toFixed(2)} dB)`
  );

  // C) Lateral percussive SFX (1.8 kHz panned plucks) stays articulated during active centered speech
  const sfxDlgL = new Float32Array(n);
  const sfxDlgR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const syll = 0.32 + 0.68 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.0 * t)), 2);
    const voice =
      0.24 *
      syll *
      (0.50 * Math.sin(2 * Math.PI * 210 * t) +
        0.40 * Math.sin(2 * Math.PI * 640 * t) +
        0.32 * Math.sin(2 * Math.PI * 1500 * t));
    const phase = (i % Math.round(FS * 0.25)) / FS;
    const pluckEnv = Math.exp(-phase / 0.012);
    const pluck = 0.14 * pluckEnv * Math.sin(2 * Math.PI * 1850 * t);
    sfxDlgL[i] = voice + pluck;
    sfxDlgR[i] = voice - pluck;
  }
  const resSfxDlg = runWorklet({ inL: sfxDlgL, inR: sfxDlgR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true });
  let drySideRms = 0, wetSideRms = 0;
  for (let i = start; i < n; i++) {
    const ds = 0.5 * (sfxDlgL[i] - sfxDlgR[i]);
    const ws = 0.5 * (resSfxDlg.outL[i] - resSfxDlg.outR[i]);
    drySideRms += ds * ds;
    wetSideRms += ws * ws;
  }
  const sideRatioDb = 10 * Math.log10((wetSideRms + 1e-12) / (drySideRms + 1e-12));
  assert.ok(
    sideRatioDb > -2.5 && isFinite(sideRatioDb),
    `Expected lateral percussive SFX to stay articulated during active dialogue (sideRatio=${sideRatioDb.toFixed(2)} dB)`
  );
});

// ---------------------------------------------------------------------------
// Test 36: Low-volume 15-25% ISO 226 lift, Night Mode, zero idle aheadDelay, designTone cache
// ---------------------------------------------------------------------------
test("36. Low-volume 15-25% lift, Night Mode, zero idle aheadDelay, designTone cache & v66/Actuel invariance", () => {
  const graphSrc = moduleSources[3];
  const shieldSrc = moduleSources[4];

  // A) Startup & lip-sync optimizations present
  assert.ok(
    graphSrc.includes("aheadDelay.delayTime.value = 0") &&
      graphSrc.includes("onAheadChange") &&
      graphSrc.includes("designToneCache") &&
      graphSrc.includes("eqFitPrepCache"),
    "Expected zero-idle aheadDelay, onAheadChange callback, and designTone/eqFit caches in 04-audio-graph.js"
  );
  assert.ok(
    graphSrc.includes("el.paused ? 1000 : 450"),
    "Expected faster 450 ms bootTimer when playing in 04-audio-graph.js"
  );
  assert.ok(
    shieldSrc.includes("nightBtn") &&
      shieldSrc.includes("lowVolMarginScale") &&
      shieldSrc.includes('bridge.report("nightMode"'),
    "Expected nightBtn HUD wiring and lowVolMarginScale postMarginDb relaxation in 05-hud-and-shield.js"
  );

  // B) Complex scene at low volume (volNorm=0.20) vs high volume (volNorm=0.80) in NEXT speakers
  const { L, R } = makeStereoComplex(1.0);
  const start = Math.floor(FS * 0.5);
  const end = L.length;
  const bandEnergyDb = (oL, oR, fn, sIdx = start, eIdx = end) => {
    let acc = 0;
    for (let i = sIdx; i < eIdx; i++) {
      const v = fn(oL[i], oR[i]);
      acc += v * v;
    }
    return 10 * Math.log10(acc / (eIdx - sIdx) + 1e-12);
  };
  const goertzelDb = (oL, oR, fHz, side = false) => {
    let c = 0, s = 0;
    for (let i = start; i < end; i++) {
      const x = side ? 0.5 * (oL[i] - oR[i]) : 0.5 * (oL[i] + oR[i]);
      const a = (2 * Math.PI * fHz * i) / FS;
      c += x * Math.cos(a);
      s += x * Math.sin(a);
    }
    return 20 * Math.log10((2 * Math.hypot(c, s)) / (end - start) + 1e-12);
  };

  const resLow = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, volNorm: 0.20 });
  const resHigh = runWorklet({ inL: L, inR: R, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, volNorm: 0.80 });
  const lowTot = bandEnergyDb(resLow.outL, resLow.outR, (l, r) => 0.5 * (l + r));
  const highTot = bandEnergyDb(resHigh.outL, resHigh.outR, (l, r) => 0.5 * (l + r));
  const low95 = goertzelDb(resLow.outL, resLow.outR, 95);
  const high95 = goertzelDb(resHigh.outL, resHigh.outR, 95);
  const low210 = goertzelDb(resLow.outL, resLow.outR, 210);
  const high210 = goertzelDb(resHigh.outL, resHigh.outR, 210);
  const lowAir = goertzelDb(resLow.outL, resLow.outR, 3200, true);
  const highAir = goertzelDb(resHigh.outL, resHigh.outR, 3200, true);

  assert.ok(
    low95 > high95 + 0.3 && low210 > high210 + 0.2 && lowAir > highAir + 0.2 && lowTot > highTot + 0.1,
    `Expected low-volume (0.20) NEXT lift across bass/chest/air (95Hz: ${(low95 - high95).toFixed(2)} dB, 210Hz: ${(low210 - high210).toFixed(2)} dB, 3.2kHz side: ${(lowAir - highAir).toFixed(2)} dB, tot: ${(lowTot - highTot).toFixed(2)} dB)`
  );

  // C) v66 Pur and Actuel strictly invariant under nightMode=true vs false
  for (const mode of ["v66", "current"]) {
    const a = runWorklet({ inL: L, inR: R, calMode: mode, speakerMode: 1, abMatch: false, s8uCal: true, volNorm: 0.20, nightMode: false });
    const b = runWorklet({ inL: L, inR: R, calMode: mode, speakerMode: 1, abMatch: false, s8uCal: true, volNorm: 0.20, nightMode: true });
    let maxDiff = 0;
    for (let i = 0; i < end; i++) {
      maxDiff = Math.max(maxDiff, Math.abs(a.outL[i] - b.outL[i]), Math.abs(a.outR[i] - b.outR[i]));
    }
    assert.strictEqual(maxDiff, 0, `Expected ${mode} to be bit-exact invariant under nightMode (maxDiff=${maxDiff})`);
  }

  // D) Night Mode in NEXT lifts quiet modulated dialogue and tames loud peaks while respecting -1.0 dBTP
  const nQ = Math.floor(FS * 1.5);
  const nL = FS;
  const qL = new Float32Array(nQ);
  const qR = new Float32Array(nQ);
  const loudL = new Float32Array(nL);
  const loudR = new Float32Array(nL);
  for (let i = 0; i < nQ; i++) {
    const t = i / FS;
    const syll = 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.2 * t)), 2);
    const sp = syll * (0.48 * Math.sin(2 * Math.PI * 210 * t) + 0.42 * Math.sin(2 * Math.PI * 620 * t) + 0.36 * Math.sin(2 * Math.PI * 1480 * t) + 0.22 * Math.sin(2 * Math.PI * 2400 * t));
    qL[i] = qR[i] = 0.045 * sp;
  }
  for (let i = 0; i < nL; i++) {
    const t = i / FS;
    const v = 0.55 * Math.sin(2 * Math.PI * 220 * t) + 0.45 * Math.sin(2 * Math.PI * 1450 * t);
    loudL[i] = loudR[i] = 0.65 * v;
  }
  const qOff = runWorklet({ inL: qL, inR: qR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, nightMode: false });
  const qOn = runWorklet({ inL: qL, inR: qR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, nightMode: true });
  const lOff = runWorklet({ inL: loudL, inR: loudR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, nightMode: false });
  const lOn = runWorklet({ inL: loudL, inR: loudR, calMode: "next", speakerMode: 1, abMatch: false, s8uCal: true, nightMode: true });
  const qGainDb = bandEnergyDb(qOn.outL, qOn.outR, (l, r) => 0.5 * (l + r), Math.floor(FS * 0.75), nQ) -
    bandEnergyDb(qOff.outL, qOff.outR, (l, r) => 0.5 * (l + r), Math.floor(FS * 0.75), nQ);
  const lGainDb = bandEnergyDb(lOn.outL, lOn.outR, (l, r) => 0.5 * (l + r), start, nL) -
    bandEnergyDb(lOff.outL, lOff.outR, (l, r) => 0.5 * (l + r), start, nL);
  let maxPeak = 0;
  for (let i = 0; i < nL; i++) {
    maxPeak = Math.max(maxPeak, Math.abs(lOn.outL[i]), Math.abs(lOn.outR[i]));
  }
  assert.ok(
    qGainDb > 0.1 && lGainDb < -0.1 && maxPeak <= 0.892,
    `Expected Night Mode to lift quiet speech (${qGainDb.toFixed(2)} dB), tame loud (${lGainDb.toFixed(2)} dB), peak=${maxPeak.toFixed(4)}`
  );

  // E) Pure mono stays strictly zero-leak at low volume + Night Mode
  let monoSideMax = 0;
  for (let i = 0; i < nQ; i++) {
    monoSideMax = Math.max(monoSideMax, Math.abs(qOn.outL[i] - qOn.outR[i]));
  }
  assert.ok(monoSideMax < 1e-6, `Expected zero mono stereo leak with Night Mode (maxSide=${monoSideMax})`);
});

// ---------------------------------------------------------------------------
// Test 37: Boost+ 4 Pillars (Dynamic Stage Bloom, Cinema Punch 65-130Hz+H2,
//          Orchestral Tape H2 Luster, Silence Floor & Micro-Attack Contrast)
// ---------------------------------------------------------------------------
test("37. Boost+ 4 pillars: Dynamic Stage Bloom, Cinema Punch, Orchestral H2 & Micro-Attack Contrast preserve all invariants", () => {
  const Cls = loadWorkletClass();

  // A) Dynamic Stage Bloom opens on rising orchestral music (streamAdapt/heritage) & retreats on dialogue
  const runBloom = (mode, heritage, streamAdapt) => {
    const proc = new Cls({ processorOptions: { heritage } });
    proc.port.onmessage({ data: { cal: { mode }, dist: 0.55, landscape: true, s8uCal: true, abMatch: false, streamAdapt } });
    const params = {
      immersion: new Float32Array([0.85]), voice: new Float32Array([0.65]), bloom: new Float32Array([0.75]),
      reflections: new Float32Array([0.16]), subBody: new Float32Array([0.24]), speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]), volNorm: new Float32Array([0.65]), lookMode: new Float32Array([0]),
    };
    const bL = new Float32Array(128), bR = new Float32Array(128), oL = new Float32Array(128), oR = new Float32Array(128);
    let maxBloomMusic = 0, bloomAfterDlg = 0, maxOrchComplex = 0;
    const totalSec = 7.5, nBlks = Math.floor((totalSec * FS) / 128);
    for (let blk = 0; blk < nBlks; blk++) {
      for (let i = 0; i < 128; i++) {
        const idx = blk * 128 + i, t = idx / FS;
        if (t < 5.2) {
          const ramp = 0.08 + 0.42 * Math.min(1, t / 4.8);
          const bass = 0.28 * Math.sin(2 * Math.PI * 130.8 * t) + 0.24 * Math.sin(2 * Math.PI * 196 * t) + 0.20 * Math.sin(2 * Math.PI * 293.7 * t) + 0.16 * Math.sin(2 * Math.PI * 392 * t);
          const sL = 0.22 * Math.sin(2 * Math.PI * 523.2 * t + 0.3) + 0.16 * Math.sin(2 * Math.PI * 1046.5 * t + 1.1) + 0.10 * Math.sin(2 * Math.PI * 2093 * t);
          const sR = 0.22 * Math.sin(2 * Math.PI * 524.1 * t + 1.9) + 0.16 * Math.sin(2 * Math.PI * 1045.2 * t + 2.7) + 0.10 * Math.sin(2 * Math.PI * 2090 * t + 1.4);
          bL[i] = ramp * (bass + sL);
          bR[i] = ramp * (bass + sR);
        } else {
          const syl = Math.max(0, Math.sin(2 * Math.PI * 4.0 * t));
          const v = 0.22 * syl * (0.50 * Math.sin(2 * Math.PI * 185 * t) + 0.45 * Math.sin(2 * Math.PI * 620 * t) + 0.38 * Math.sin(2 * Math.PI * 1680 * t) + 0.24 * Math.sin(2 * Math.PI * 2650 * t));
          bL[i] = v; bR[i] = v;
        }
      }
      proc.process([[bL, bR]], [[oL, oR]], params);
      const tNow = (blk * 128) / FS;
      if (tNow < 5.2) {
        if (proc.stageBloom > maxBloomMusic) maxBloomMusic = proc.stageBloom;
        if (proc.orchComplex > maxOrchComplex) maxOrchComplex = proc.orchComplex;
      } else if (tNow > 7.1) {
        bloomAfterDlg = proc.stageBloom;
      }
    }
    return { maxBloomMusic, bloomAfterDlg, maxOrchComplex };
  };
  const blCust = runBloom("custom", false, true);
  const blHer = runBloom("next", true, true);
  const blNextPlain = runBloom("next", false, false);
  const blV66 = runBloom("v66", false, true);
  assert.ok(
    blCust.maxBloomMusic > 0.15 && blCust.bloomAfterDlg < blCust.maxBloomMusic * 0.35 && blCust.maxOrchComplex > 0.30,
    `Expected Sur-Mesure Dynamic Stage Bloom & orchComplex on rising orchestra and retreat on dialogue (got ${JSON.stringify(blCust)})`
  );
  assert.ok(
    blHer.maxBloomMusic > 0.15 && blHer.bloomAfterDlg < blHer.maxBloomMusic * 0.35,
    `Expected Next 11 Heritage Dynamic Stage Bloom & retreat on dialogue (got ${JSON.stringify(blHer)})`
  );
  assert.ok(
    blNextPlain.maxBloomMusic > 0.15 && blNextPlain.bloomAfterDlg < blNextPlain.maxBloomMusic * 0.35,
    `Expected plain Next Dynamic Stage Bloom parity & retreat on dialogue (got ${JSON.stringify(blNextPlain)})`
  );
  assert.strictEqual(blV66.maxBloomMusic, 0, "v66 stageBloom must remain strictly 0");
  assert.strictEqual(blV66.maxOrchComplex, 0, "v66 orchComplex must remain strictly 0");

  // B) Cinema Punch triggers on true percussive hit (40-70 ms envelope), rejects slow risers, and stays 0 on v66
  const nHit = Math.floor(FS * 0.6);
  const hitL = new Float32Array(nHit), riserL = new Float32Array(nHit);
  for (let i = 0; i < nHit; i++) {
    const t = i / FS;
    const u = t < 0.08 ? 0 : (t - 0.08) / 0.52;
    riserL[i] = 0.02 * Math.pow(20, u * u) * Math.sin(2 * Math.PI * 90 * t);
    const amp = t >= 0.25 && t < 0.32 ? 0.55 * Math.exp(-(t - 0.25) / 0.020) : 0.02;
    hitL[i] = amp * (0.65 * Math.sin(2 * Math.PI * 92 * t) + 0.35 * Math.sin(2 * Math.PI * 2800 * t));
  }
  const runPunch = (sig, mode) => {
    const proc = new Cls();
    proc.port.onmessage({ data: { cal: { mode }, dist: 0.55, abMatch: false, s8uCal: true } });
    const params = {
      immersion: new Float32Array([0.75]), voice: new Float32Array([0.6]), bloom: new Float32Array([0.7]),
      reflections: new Float32Array([0.14]), subBody: new Float32Array([0.30]), speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([2]),
    };
    const oL = new Float32Array(128), oR = new Float32Array(128);
    let maxCp = 0, maxPk = 0;
    for (let off = 0; off + 128 <= nHit; off += 128) {
      proc.process([[sig.subarray(off, off + 128), sig.subarray(off, off + 128)]], [[oL, oR]], params);
      if (off > FS * 0.12 && proc.cinemaPunchEnv > maxCp) maxCp = proc.cinemaPunchEnv;
      for (let k = 0; k < 128; k++) maxPk = Math.max(maxPk, Math.abs(oL[k]), Math.abs(oR[k]));
    }
    return { maxCp, maxPk };
  };
  const cpHit = runPunch(hitL, "next");
  const cpRiser = runPunch(riserL, "next");
  const cpV66 = runPunch(hitL, "v66");
  assert.ok(
    cpHit.maxCp > 0.35 && cpRiser.maxCp < 0.08 && cpHit.maxPk <= 0.876 && cpV66.maxCp === 0,
    `Expected Cinema Punch on true hit (${cpHit.maxCp.toFixed(3)}), veto on riser (${cpRiser.maxCp.toFixed(3)}), peak <= 0.876 (${cpHit.maxPk.toFixed(4)}), v66=0 (${cpV66.maxCp})`
  );

  // C) Pure sine rejection across 225 Hz & 1 kHz (orchComplex == 0, micro-attack == 0)
  const nSin = FS;
  const s225 = new Float32Array(nSin);
  for (let i = 0; i < nSin; i++) s225[i] = 0.25 * Math.sin((2 * Math.PI * 225 * i) / FS);
  const resSin225 = runWorklet({ inL: s225, inR: s225, calMode: "next", speakerMode: 1, abMatch: false });
  assert.ok(resSin225.proc.orchComplex < 1e-4, `Pure 225 Hz sine must keep orchComplex == 0 (got ${resSin225.proc.orchComplex})`);
  assert.ok(resSin225.proc.mAttEnvL < 1e-4, `Pure 225 Hz sine must keep mAttEnvL == 0 (got ${resSin225.proc.mAttEnvL})`);

  // D) Acoustic micro-attack (2.4 kHz violin/piano over 440 Hz pad, no <160 Hz thud) triggers cleanly in Next & stays 0 in v66
  const nAtt = FS;
  const attL = new Float32Array(nAtt), attR = new Float32Array(nAtt);
  for (let i = 0; i < nAtt; i++) {
    const t = i / FS;
    const pad = 0.04 * (Math.sin(2 * Math.PI * 440 * t) + 0.5 * Math.sin(2 * Math.PI * 880 * t));
    const dt = (t - 0.35) % 0.35;
    const tr = t >= 0.35 && dt < 0.12 ? 0.16 * (1 - Math.exp(-dt / 0.0015)) * Math.exp(-dt / 0.018) * Math.sin(2 * Math.PI * 2400 * t) : 0;
    attL[i] = pad + tr;
    attR[i] = pad * 0.9 + tr * 0.8;
  }
  const runAtt = (mode) => {
    const proc = new Cls();
    proc.port.onmessage({ data: { cal: { mode }, dist: 0.55, abMatch: false, s8uCal: true } });
    const params = {
      immersion: new Float32Array([0.75]), voice: new Float32Array([0.6]), bloom: new Float32Array([0.7]),
      reflections: new Float32Array([0.14]), subBody: new Float32Array([0.24]), speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]), volNorm: new Float32Array([0.6]), lookMode: new Float32Array([0]),
    };
    const oL = new Float32Array(128), oR = new Float32Array(128);
    let maxMA = 0;
    for (let off = 0; off + 128 <= nAtt; off += 128) {
      proc.process([[attL.subarray(off, off + 128), attR.subarray(off, off + 128)]], [[oL, oR]], params);
      if (off > FS * 0.30 && proc.mAttEnvL > maxMA) maxMA = proc.mAttEnvL;
    }
    return maxMA;
  };
  const maNext = runAtt("next");
  const maV66 = runAtt("v66");
  assert.ok(maNext > 0.35 && maV66 === 0, `Expected acoustic micro-attack > 0.35 in Next (${maNext.toFixed(3)}) and 0 in v66 (${maV66})`);
});

test("Shared dsp-constants.json matches TraverseeImmersionWorklet.TUNING (Option B parity)", () => {
  const Cls = loadWorkletClass(48000);
  const T = Cls.TUNING;
  const spec = JSON.parse(fs.readFileSync(path.join(ROOT, "app/src/main/assets/aura/dsp-constants.json"), "utf8"));
  const l1 = spec.loops.L1_floorAndVocal;
  const l4 = spec.loops.L4_subBassAndExcursion;
  const l5 = spec.loops.L5_sideAndSpatial;
  assert.strictEqual(T.v5Comfort.grainMixNext, l1.grainMixBase, "grainMixNext mismatch");
  assert.strictEqual(T.v5Comfort.grainMixHeritage, l1.grainMixHeritage, "grainMixHeritage mismatch");
  assert.strictEqual(T.v5Comfort.grainMixHp, l1.grainMixHp, "grainMixHp mismatch");
  assert.strictEqual(T.orchGrain.mixNext, l1.orchGrainMixNext, "orchGrain.mixNext mismatch");
  assert.strictEqual(T.orchGrain.mixHeritage, l1.orchGrainMixHeritage, "orchGrain.mixHeritage mismatch");
  assert.strictEqual(T.orchGrain.mixHp, l1.orchGrainMixHp, "orchGrain.mixHp mismatch");
  assert.strictEqual(T.cinemaPunch.fundMix, l4.cinemaPunchFundMix, "cinemaPunch.fundMix mismatch");
  assert.strictEqual(T.cinemaPunch.h2Mix, l4.cinemaPunchH2Mix, "cinemaPunch.h2Mix mismatch");
  assert.strictEqual(T.cinemaPunch.decSec * 1000, l4.cinemaPunchDecayMs, "cinemaPunch.decSec mismatch");
  assert.strictEqual(T.microAtt.maxGain, l1.microAttMaxGain, "microAtt.maxGain mismatch");
  assert.strictEqual(T.microAtt.decSec * 1000, l1.microAttDecayMs, "microAtt.decSec mismatch");
  assert.strictEqual(T.s8uEq.midDb, l5.s8uWarmMidDb, "s8uEq.midDb mismatch");
  assert.strictEqual(T.stageBloom.riseTcSec, l5.stageBloomRiseTcSec, "stageBloom.riseTcSec mismatch");
  assert.strictEqual(T.stageBloom.fallTcSec, l5.stageBloomFallTcSec, "stageBloom.fallTcSec mismatch");
  assert.strictEqual(T.stageBloom.dlgFallTcSec, l5.stageBloomDlgFallTcSec, "stageBloom.dlgFallTcSec mismatch");
  assert.strictEqual(T.stageBloom.plan3Max, l5.stageBloomPlan3Max, "stageBloom.plan3Max mismatch");
  assert.strictEqual(T.stageBloom.domeMax, l5.stageBloomDomeMax, "stageBloom.domeMax mismatch");
  assert.strictEqual(T.floor.softVocLiftMaxDb, l1.softVocLiftMaxDb, "floor.softVocLiftMaxDb mismatch");
  assert.strictEqual(T.abMatch.quietReliefMax, spec.loops.L6_bs1770Match.quietReliefMax, "abMatch.quietReliefMax mismatch");
  const l8 = spec.loops.L8_streamAdapt;
  assert.strictEqual(T.streamAdapt.actFloorDb, l8.actFloorDb, "streamAdapt.actFloorDb mismatch");
  assert.strictEqual(T.streamAdapt.lufsTcSec, l8.lufsTcSec, "streamAdapt.lufsTcSec mismatch");
  assert.strictEqual(T.streamAdapt.macroMaxDb, l8.macroMaxDb, "streamAdapt.macroMaxDb mismatch");
  assert.strictEqual(T.streamAdapt.vocLiftMaxDb, l8.vocLiftMaxDb, "streamAdapt.vocLiftMaxDb mismatch");
  assert.strictEqual(T.streamAdapt.widthOpenMax, l8.widthOpenMax, "streamAdapt.widthOpenMax mismatch");
  assert.strictEqual(T.streamAdapt.dynLiftMax, l8.dynLiftMax, "streamAdapt.dynLiftMax mismatch");
  assert.strictEqual(T.streamAdapt.demudMaxCut, l8.demudMaxCut, "streamAdapt.demudMaxCut mismatch");
  const l9 = spec.loops.L9_musicPure;
  assert.strictEqual(T.musicPure.riseTcSec, l9.riseTcSec, "musicPure.riseTcSec mismatch");
  assert.strictEqual(T.musicPure.fallTcSec, l9.fallTcSec, "musicPure.fallTcSec mismatch");
  assert.strictEqual(T.musicPure.barkDuckEase, l9.barkDuckEase, "musicPure.barkDuckEase mismatch");
  assert.strictEqual(T.musicPure.harmExciterEase, l9.harmExciterEase, "musicPure.harmExciterEase mismatch");
  assert.strictEqual(T.musicPure.xtcHiEase, l9.xtcHiEase, "musicPure.xtcHiEase mismatch");
  const l10 = spec.loops.L10_neural4Stem;
  assert.strictEqual(T.neural4Stem.simultBlend, l10.simultBlend, "neural4Stem.simultBlend mismatch");
  assert.strictEqual(T.neural4Stem.voiceBattleBoost, l10.voiceBattleProtectBoost, "neural4Stem.voiceBattleBoost mismatch");
  assert.strictEqual(T.neural4Stem.voiceMicroErBoost, l10.voiceMicroErBoost, "neural4Stem.voiceMicroErBoost mismatch");
  assert.strictEqual(T.neural4Stem.sfxXtcProjBoost, l10.sfxXtcProjBoost, "neural4Stem.sfxXtcProjBoost mismatch");
  assert.strictEqual(T.neural4Stem.sfxLateralErBoost, l10.sfxLateralErBoost, "neural4Stem.sfxLateralErBoost mismatch");
  assert.strictEqual(T.neural4Stem.musicWidthFreeBoost, l10.musicWidthFreeBoost, "neural4Stem.musicWidthFreeBoost mismatch");
  assert.strictEqual(T.neural4Stem.musicGrainFreeBoost, l10.musicGrainFreeBoost, "neural4Stem.musicGrainFreeBoost mismatch");
  assert.strictEqual(T.neural4Stem.musicStageBloomBoost, l10.musicStageBloomBoost, "neural4Stem.musicStageBloomBoost mismatch");
  assert.strictEqual(T.neural4Stem.ambFdnRouteBoost, l10.ambFdnRouteBoost, "neural4Stem.ambFdnRouteBoost mismatch");
  assert.strictEqual(T.neural4Stem.ambDomeRouteBoost, l10.ambDomeRouteBoost, "neural4Stem.ambDomeRouteBoost mismatch");
  assert.strictEqual(T.neural4Stem.cleanBassFundGain, l10.cleanBassFundGain, "neural4Stem.cleanBassFundGain mismatch");
  assert.strictEqual(T.neural4Stem.antiMudSideCutMax, l10.antiMudSideCutMax, "neural4Stem.antiMudSideCutMax mismatch");
  assert.strictEqual(T.neural4Stem.antiMudMidCutMax, l10.antiMudMidCutMax, "neural4Stem.antiMudMidCutMax mismatch");
  assert.strictEqual(T.neural4Stem.voiceDemaskMaxGain, l10.voiceDemaskMaxGain, "neural4Stem.voiceDemaskMaxGain mismatch");
  const proc = new Cls();
  assert.strictEqual(proc.fdnPreTap, Math.round((l5.fdnPreDelayMs / 1000) * 48000), "fdnPreTap mismatch");
  const expectedFastAlpha = 1 - Math.exp(-1 / ((spec.loops.L7_headroomAndFatigue.limFastRelMs / 1000) * 48000));
  assert.ok(Math.abs(proc.aLimFinFast - expectedFastAlpha) < 1e-9, "aLimFinFast mismatch");
});

// 38. Sequential drama voice consistency (Loud Music -> Warm Male -> Soft Female + Tonal Strings -> Soft Breathy Female)
test("38. Soft-voice consistency lift, light-underscore dialogue lock & BS.1770 quiet relief work in Next with strict v66 & silence isolation", () => {
  const Cls = loadWorkletClass();
  const segLen = Math.floor(FS * 1.4);
  const total = segLen * 4;
  const sL = new Float32Array(total);
  const sR = new Float32Array(total);
  for (let i = 0; i < total; i++) {
    const t = i / FS;
    const seg = Math.floor(i / segLen);
    if (seg === 0) {
      const env = 0.8 + 0.2 * Math.sin(2 * Math.PI * 2.2 * t);
      sL[i] = env * (0.14 * Math.sin(2 * Math.PI * 110 * t) + 0.12 * Math.sin(2 * Math.PI * 330 * t + 0.5) + 0.08 * Math.sin(2 * Math.PI * 660 * t + 1.2) + 0.05 * Math.sin(2 * Math.PI * 1320 * t));
      sR[i] = env * (0.14 * Math.sin(2 * Math.PI * 110 * t + 0.4) + 0.12 * Math.sin(2 * Math.PI * 330 * t + 2.1) + 0.08 * Math.sin(2 * Math.PI * 660 * t + 2.6) + 0.05 * Math.sin(2 * Math.PI * 1320 * t + 1.7));
    } else if (seg === 1) {
      const syll = Math.max(0, Math.sin(2 * Math.PI * 3.8 * t));
      const v = (0.08 + 0.92 * syll * syll) * 0.095 * (0.55 * Math.sin(2 * Math.PI * 125 * t) + 0.45 * Math.sin(2 * Math.PI * 250 * t) + 0.30 * Math.sin(2 * Math.PI * 500 * t) + 0.22 * Math.sin(2 * Math.PI * 1250 * t) + 0.14 * Math.sin(2 * Math.PI * 2250 * t));
      sL[i] = v;
      sR[i] = v;
    } else if (seg === 2) {
      const syll = Math.max(0, Math.sin(2 * Math.PI * 4.2 * t));
      const v = (0.06 + 0.94 * syll * syll) * 0.030 * (0.45 * Math.sin(2 * Math.PI * 230 * t) + 0.42 * Math.sin(2 * Math.PI * 460 * t) + 0.35 * Math.sin(2 * Math.PI * 920 * t) + 0.28 * Math.sin(2 * Math.PI * 1840 * t) + 0.20 * Math.sin(2 * Math.PI * 2760 * t));
      sL[i] = v + 0.011 * Math.sin(2 * Math.PI * 330 * t) + 0.006 * Math.sin(2 * Math.PI * 880 * t + 0.4);
      sR[i] = v + 0.011 * Math.sin(2 * Math.PI * 330 * t + 1.4) + 0.006 * Math.sin(2 * Math.PI * 880 * t + 1.9);
    } else {
      const syll = Math.max(0, Math.sin(2 * Math.PI * 4.0 * t));
      const v = (0.05 + 0.95 * syll * syll) * 0.022 * (0.42 * Math.sin(2 * Math.PI * 245 * t) + 0.38 * Math.sin(2 * Math.PI * 490 * t) + 0.30 * Math.sin(2 * Math.PI * 1470 * t) + 0.24 * Math.sin(2 * Math.PI * 2695 * t));
      sL[i] = v;
      sR[i] = v;
    }
  }
  const params = {
    immersion: new Float32Array([0.75]),
    voice: new Float32Array([0.55]),
    bloom: new Float32Array([0.70]),
    reflections: new Float32Array([0.14]),
    subBody: new Float32Array([0.22]),
    speakerMode: new Float32Array([1]),
    dolby20: new Float32Array([0]),
    volNorm: new Float32Array([0.6]),
    lookMode: new Float32Array([0]),
  };
  const runDrama = (mode) => {
    const p = new Cls();
    p.port.onmessage({ data: { cal: { mode }, abMatch: true } });
    const oL = new Float32Array(total);
    const oR = new Float32Array(total);
    const dlg = [0, 0, 0, 0];
    const lift = [0, 0, 0, 0];
    const abR = [0, 0, 0, 0];
    const nb = [0, 0, 0, 0];
    for (let i = 0; i < total; i += 128) {
      const seg = Math.floor(i / segLen);
      p.process([[sL.subarray(i, i + 128), sR.subarray(i, i + 128)]], [[oL.subarray(i, i + 128), oR.subarray(i, i + 128)]], params);
      if (i - seg * segLen >= FS * 0.45) {
        dlg[seg] += p.dlgConf || 0;
        lift[seg] += p.softVocLiftDb || 0;
        abR[seg] += p.abQuietRelief || 0;
        nb[seg]++;
      }
    }
    const deltaDb = [0, 1, 2, 3].map((s) => {
      let eI = 0;
      let eO = 0;
      const a = s * segLen + Math.floor(FS * 0.45);
      const b = (s + 1) * segLen;
      for (let i = a; i < b; i++) {
        eI += 0.5 * (sL[i] * sL[i] + sR[i] * sR[i]);
        eO += 0.5 * (oL[i] * oL[i] + oR[i] * oR[i]);
      }
      return 10 * Math.log10((eO + 1e-12) / (eI + 1e-12));
    });
    return {
      deltaDb,
      dlg: dlg.map((v, s) => v / nb[s]),
      lift: lift.map((v, s) => v / nb[s]),
      abR: abR.map((v, s) => v / nb[s]),
    };
  };

  const r = runDrama("next");
  assert.ok(
    r.lift[0] < 0.05 && r.abR[0] < 0.05,
    `next: wide music must not trigger softVocLift (${r.lift[0].toFixed(3)}) or abQuietRelief (${r.abR[0].toFixed(3)})`
  );
  assert.ok(
    r.dlg[1] >= 0.45,
    `next: warm baritone male dialogue must lock cleanly (dlg=${r.dlg[1].toFixed(2)})`
  );
  assert.ok(
    r.deltaDb[2] >= 0.8 && r.dlg[2] >= 0.50 && r.lift[2] >= 0.50 && r.abR[2] >= 0.45,
    `next: soft female over tonal strings must stay lifted & relieved (delta=${r.deltaDb[2].toFixed(2)}dB, dlg=${r.dlg[2].toFixed(2)}, lift=${r.lift[2].toFixed(2)}dB, abRel=${r.abR[2].toFixed(2)})`
  );
  assert.ok(
    r.deltaDb[3] >= 1.2 && r.dlg[3] >= 0.65,
    `next: soft breathy female must stay consistent after loud music (delta=${r.deltaDb[3].toFixed(2)}dB, dlg=${r.dlg[3].toFixed(2)})`
  );

  const rV66 = runDrama("v66");
  assert.ok(
    rV66.lift.every((v) => v === 0) && rV66.abR.every((v) => v === 0),
    `v66: strict isolation requires zero softVocLift & zero abQuietRelief`
  );

  // Silence isolation (-66 dBFS black silence must keep softVocLiftDb === 0 and abQuietRelief === 0)
  const nSil = Math.floor(FS * 0.5);
  const sil = new Float32Array(nSil);
  for (let i = 0; i < nSil; i++) sil[i] = 0.0005 * Math.sin((2 * Math.PI * 300 * i) / FS);
  const resSil = runWorklet({ inL: sil, inR: sil, calMode: "next", speakerMode: 1, abMatch: true });
  assert.ok(
    resSil.proc.softVocLiftDb < 1e-4 && resSil.proc.abQuietRelief < 1e-4,
    `Black silence must freeze softVocLift (${resSil.proc.softVocLiftDb}) and abQuietRelief (${resSil.proc.abQuietRelief})`
  );
});

// 42. Neural Engine v2 (Clean Deep Tablet Bass, Spectral De-Masker, Bridge Forwarding & 2.0 s Minimalist Fullscreen HUD)
test("42. Neural Engine v2 forwards remix controls, lifts clean tablet bass with 0.00e+0 v66 isolation, and enforces 2.0 s fullscreen HUD", () => {
  const bridgeSrc = moduleSources[0];
  const graphSrc = moduleSources[3];
  const hudSrc = moduleSources[4];

  assert.ok(
    bridgeSrc.includes("settings.neuralBassDepth") && bridgeSrc.includes("settings.neuralVoiceRemix"),
    "01-bridge-core.js must track neuralBassDepth and neuralVoiceRemix in calWizSig"
  );
  assert.ok(
    hudSrc.includes("neuralBassDepth: nBassDepthVal") &&
      hudSrc.includes("neuralVoiceRemix: nVoiceRemixVal") &&
      hudSrc.includes("FS_HUD_AUTO_HIDE_MS = 2000") &&
      hudSrc.includes("wakeFullscreenHud") &&
      hudSrc.includes('bridge.report("openStudio", "1")'),
    "05-hud-and-shield.js must forward Neural v2 controls and implement 2.0 s fullscreen HUD auto-hide with Studio wake"
  );
  assert.ok(
    graphSrc.includes("isCinemaFullscreen") && graphSrc.includes("applyFullscreenHudVisibility"),
    "04-audio-graph.js refreshTrackingBadge must honor minimalist fullscreen HUD visibility"
  );

  // Verify Clean Deep Tablet Bass lift at 78 Hz on speakers while keeping 38 Hz excursion guarded & v66/current bit-identical
  const n = Math.floor(FS * 1.2);
  const st = Math.floor(FS * 0.4);
  const subL = new Float32Array(n);
  const subR = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const s = 0.24 * Math.sin(2 * Math.PI * 78 * t) + 0.08 * Math.sin(2 * Math.PI * 117 * t);
    subL[i] = s;
    subR[i] = s;
  }

  const runV2 = (mode, neuralBassDepth, neuralVoiceRemix) => {
    const Cls = loadWorkletClass();
    const p = new Cls();
    p.port.onmessage({
      data: {
        cal: { mode },
        abMatch: false,
        s8uCal: false,
        neuralBassDepth,
        neuralVoiceRemix,
      },
    });
    const outL = new Float32Array(n);
    const outR = new Float32Array(n);
    const params = {
      immersion: new Float32Array([0.7]),
      voice: new Float32Array([0.6]),
      bloom: new Float32Array([0.6]),
      reflections: new Float32Array([0.16]),
      subBody: new Float32Array([0.24]),
      speakerMode: new Float32Array([1]),
      dolby20: new Float32Array([0]),
      volNorm: new Float32Array([0.6]),
      lookMode: new Float32Array([0]),
    };
    for (let off = 0; off + 128 <= n; off += 128) {
      const oL = new Float32Array(128);
      const oR = new Float32Array(128);
      p.process([[subL.subarray(off, off + 128), subR.subarray(off, off + 128)]], [[oL, oR]], params);
      outL.set(oL, off);
      outR.set(oR, off);
    }
    return { outL, outR, p };
  };

  const magDb = (buf, hz) => {
    let re = 0, im = 0;
    for (let i = st; i < n; i++) {
      const a = (2 * Math.PI * hz * i) / FS;
      re += buf[i] * Math.cos(a);
      im += buf[i] * Math.sin(a);
    }
    return 20 * Math.log10((2 * Math.hypot(re, im)) / (n - st) + 1e-12);
  };

  const offRes = runV2("next", 0.0, 1.0);
  const onRes = runV2("next", 1.25, 1.0);
  const liftDb = magDb(onRes.outL, 78) - magDb(offRes.outL, 78);
  assert.ok(
    liftDb >= 0.45 && liftDb <= 3.6,
    `Expected Neural v2 Clean Deep Tablet Bass to lift 78 Hz cleanly by +0.45..+3.6 dB, got ${liftDb.toFixed(2)} dB`
  );

  for (const refMode of ["v66", "current"]) {
    const r0 = runV2(refMode, 0.0, 0.0);
    const r1 = runV2(refMode, 1.5, 1.5);
    let maxDiff = 0;
    for (let i = 0; i < n; i++) {
      maxDiff = Math.max(maxDiff, Math.abs(r0.outL[i] - r1.outL[i]), Math.abs(r0.outR[i] - r1.outR[i]));
    }
    assert.strictEqual(maxDiff, 0, `${refMode} must remain strictly 0.00e+0 regardless of Neural v2 controls`);
  }
});

console.log(`\nCompleted: ${passed} tests passed.\n`);
if (process.exitCode && process.exitCode !== 0) {
  process.exit(process.exitCode);
}



