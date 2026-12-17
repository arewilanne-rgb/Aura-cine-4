#!/usr/bin/env node
/**
 * dsp-impact-report.mjs
 *
 * Complete WebView DSP Impact, Margin Radar & Strict Mode-Isolation Guard.
 *
 * Usage:
 *   node scripts/dsp-impact-report.mjs                  # Run report & compare against saved baseline
 *   node scripts/dsp-impact-report.mjs --save-baseline  # Save current verified metrics & v66/current fingerprints
 *   node scripts/dsp-impact-report.mjs --strict         # Exit non-zero on AMBER (<15% margin) or RED or ref drift
 */

import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const ROOT = process.cwd();
const BASELINE_PATH = path.join(ROOT, "scripts/dsp-impact-baseline.json");
const MODULES = [
  "app/src/main/assets/aura/01-bridge-core.js",
  "app/src/main/assets/aura/02-worklets-motion.js",
  "app/src/main/assets/aura/03-worklet-immersion.js",
  "app/src/main/assets/aura/04-audio-graph.js",
  "app/src/main/assets/aura/05-hud-and-shield.js",
];

const FS = 48000;
const args = new Set(process.argv.slice(2));
const SAVE_BASELINE = args.has("--save-baseline");
const STRICT = args.has("--strict");

function loadWorkletClass() {
  const full = MODULES.map((rel) => fs.readFileSync(path.join(ROOT, rel), "utf8")).join("\n");
  new Function(full);

  const workletMarker = "var WORKLET = `";
  const wStart = full.indexOf(workletMarker);
  const clsStart = full.indexOf("class TraverseeImmersionWorklet");
  const regStr = 'registerProcessor("traversee-immersion", TraverseeImmersionWorklet);';
  const regEnd = full.indexOf(regStr);
  if (clsStart < 0 || regEnd < 0) throw new Error("TraverseeImmersionWorklet not found");

  // Capture any module-level constants / profile tables inside WORKLET before the class
  let prelude = "";
  if (wStart >= 0 && wStart < clsStart) {
    const rawPrefix = full.slice(wStart + workletMarker.length, clsStart);
    const immMarker = "// === TRAVERSEE_IMMERSION_SCOPE ===";
    const scopeIdx = rawPrefix.indexOf(immMarker);
    if (scopeIdx >= 0) {
      prelude = rawPrefix.slice(scopeIdx) + "\n";
    } else {
      const constLines = rawPrefix
        .split("\n")
        .filter((line) => /^\s*(const|let|var)\s+[A-Z0-9_]+\s*=/.test(line));
      if (constLines.length > 0) prelude = constLines.join("\n") + "\n";
    }
  }
  const src = prelude + full.slice(clsStart, regEnd + regStr.length);
  let Cls = null;
  const sandbox = {
    sampleRate: FS,
    F_IMM: 1,
    AudioWorkletProcessor: class {
      constructor() {
        this.port = { onmessage: null, postMessage: () => {} };
      }
    },
    registerProcessor: (name, c) => {
      if (name === "traversee-immersion") Cls = c;
    },
    Math,
    Object,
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
  if (!Cls) throw new Error("Failed to register TraverseeImmersionWorklet");
  return Cls;
}

function runWorklet(Cls, L, R, opt = {}) {
  const proc = new Cls();
  proc.port.onmessage({
    data: {
      cal: {
        mode: opt.calMode ?? "next",
        voiceBody: opt.voiceBody ?? 1.0,
        sighDetail: opt.sighDetail ?? 1.0,
        planeSep: opt.planeSep ?? 1.0,
        ambClarity: opt.ambClarity ?? 1.0,
        subImpact: opt.subImpact ?? 1.0,
      },
      abMatch: opt.abMatch ?? false,
      abLock: false,
      s8uCal: opt.s8uCal ?? true,
      landscape: opt.landscape ?? true,
      dist: 0.55,
      dolbyAssist: 1,
      hudOpen: false,
    },
  });
  const params = {
    immersion: new Float32Array([opt.immersion ?? 0.75]),
    voice: new Float32Array([opt.voice ?? 0.6]),
    bloom: new Float32Array([opt.bloom ?? 0.7]),
    reflections: new Float32Array([opt.reflections ?? 0.14]),
    subBody: new Float32Array([opt.subBody ?? 0.24]),
    speakerMode: new Float32Array([opt.speakerMode ?? 1]),
    dolby20: new Float32Array([opt.dolby20 ?? 0]),
    volNorm: new Float32Array([opt.volNorm ?? 0.6]),
    lookMode: new Float32Array([opt.lookMode ?? 0]),
  };
  const N = L.length;
  const outL = new Float32Array(N);
  const outR = new Float32Array(N);
  let maxTdA = 0;
  const tdStart = Math.floor(0.08 * FS);
  for (let off = 0; off + 128 <= N; off += 128) {
    const bL = new Float32Array(128);
    const bR = new Float32Array(128);
    proc.process([[L.subarray(off, off + 128), R.subarray(off, off + 128)]], [[bL, bR]], params);
    outL.set(bL, off);
    outR.set(bR, off);
    if (off >= tdStart && proc.tdA > maxTdA) maxTdA = proc.tdA;
  }
  return { proc, outL, outR, maxTdA };
}

function midBinDb(L, R, fHz, s, e) {
  let c = 0, sn = 0;
  for (let i = s; i < e; i++) {
    const m = 0.5 * (L[i] + R[i]);
    const a = (2 * Math.PI * fHz * i) / FS;
    c += m * Math.cos(a);
    sn += m * Math.sin(a);
  }
  return 20 * Math.log10((2 * Math.hypot(c, sn)) / (e - s) + 1e-12);
}

function midBinAmp(L, R, fHz, s, e) {
  let c = 0, sn = 0;
  for (let i = s; i < e; i++) {
    const m = 0.5 * (L[i] + R[i]);
    const a = (2 * Math.PI * fHz * i) / FS;
    c += m * Math.cos(a);
    sn += m * Math.sin(a);
  }
  return (2 * Math.hypot(c, sn)) / (e - s);
}

function rmsDb(L, R, s, e) {
  let acc = 0;
  for (let i = s; i < e; i++) acc += 0.5 * (L[i] * L[i] + R[i] * R[i]);
  return 10 * Math.log10(acc / Math.max(1, e - s) + 1e-18);
}

function calcThdPct(buf, f0, s, e) {
  const N = e - s;
  const ampAt = (f) => {
    let c = 0, sn = 0;
    for (let i = s; i < e; i++) {
      const a = (2 * Math.PI * f * i) / FS;
      c += buf[i] * Math.cos(a);
      sn += buf[i] * Math.sin(a);
    }
    return (2 * Math.hypot(c, sn)) / N;
  };
  const f1 = ampAt(f0);
  let hSq = 0;
  for (let h = 2; h <= 5; h++) {
    const a = ampAt(f0 * h);
    hSq += a * a;
  }
  return (100 * Math.sqrt(hSq)) / Math.max(1e-9, f1);
}

function kWeightedLufs(L, R, sSec, eSec) {
  const K1 = Math.tan((Math.PI * 1681.974450955533) / FS);
  const Vh = 1.584864701130855;
  const Vb = Math.pow(Vh, 0.4996667741545416);
  const Q1 = 0.7071752369554196;
  const d1 = 1 + K1 / Q1 + K1 * K1;
  const b1 = [(Vh + (Vb * K1) / Q1 + K1 * K1) / d1, (2 * (K1 * K1 - Vh)) / d1, (Vh - (Vb * K1) / Q1 + K1 * K1) / d1];
  const a1 = [(2 * (K1 * K1 - 1)) / d1, (1 - K1 / Q1 + K1 * K1) / d1];

  const K2 = Math.tan((Math.PI * 38.13547087602444) / FS);
  const Q2 = 0.5003270373238773;
  const d2 = 1 + K2 / Q2 + K2 * K2;
  const b2 = [1 / d2, -2 / d2, 1 / d2];
  const a2 = [(2 * (K2 * K2 - 1)) / d2, (1 - K2 / Q2 + K2 * K2) / d2];

  const filterCh = (x) => {
    const y = new Float64Array(x.length);
    let u1 = 0, u2 = 0, x1 = 0, x2 = 0, v1 = 0, v2 = 0, w1 = 0, w2 = 0;
    for (let i = 0; i < x.length; i++) {
      const xi = x[i];
      const u = b1[0] * xi + b1[1] * x1 + b1[2] * x2 - a1[0] * u1 - a1[1] * u2;
      x2 = x1; x1 = xi; u2 = u1; u1 = u;
      const v = b2[0] * u + b2[1] * w1 + b2[2] * w2 - a2[0] * v1 - a2[1] * v2;
      w2 = w1; w1 = u; v2 = v1; v1 = v;
      y[i] = v;
    }
    return y;
  };
  const yL = filterCh(L);
  const yR = filterCh(R);
  const s = Math.floor(sSec * FS);
  const e = Math.min(L.length, Math.floor(eSec * FS));
  let sum = 0;
  for (let i = s; i < e; i++) sum += yL[i] * yL[i] + yR[i] * yR[i];
  return -0.691 + 10 * Math.log10(sum / Math.max(1, e - s) + 1e-12);
}

function makeStereoComplex(sec) {
  const n = Math.floor(FS * sec);
  const L = new Float32Array(n);
  const R = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const t = i / FS;
    const mod = 0.4 + 0.6 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 3.7 * t)), 2);
    const voice = 0.14 * mod * (0.6 * Math.sin(2 * Math.PI * 220 * t) + 0.4 * Math.sin(2 * Math.PI * 1180 * t));
    const bass = 0.16 * Math.sin(2 * Math.PI * 64 * t);
    const ambL = 0.08 * Math.sin(2 * Math.PI * 510 * t) + 0.05 * Math.sin(2 * Math.PI * 2400 * t);
    const ambR = 0.08 * Math.cos(2 * Math.PI * 510 * t) - 0.05 * Math.cos(2 * Math.PI * 2400 * t);
    L[i] = voice + bass + ambL;
    R[i] = voice + bass + ambR;
  }
  return { L, R };
}

function fingerprintOutput(outL, outR, startIdx) {
  let eL = 0, eR = 0, eM = 0, eS = 0, weightedSum = 0;
  const n = outL.length - startIdx;
  for (let i = startIdx; i < outL.length; i++) {
    const l = outL[i], r = outR[i];
    const m = 0.5 * (l + r), s = 0.5 * (l - r);
    eL += l * l;
    eR += r * r;
    eM += m * m;
    eS += s * s;
    weightedSum += (l - 0.7 * r) * (((i - startIdx) & 7) - 3.5);
  }
  return {
    rmsL: Number(Math.sqrt(eL / n).toFixed(7)),
    rmsR: Number(Math.sqrt(eR / n).toFixed(7)),
    rmsMid: Number(Math.sqrt(eM / n).toFixed(7)),
    rmsSide: Number(Math.sqrt(eS / n).toFixed(7)),
    checksum: Number((weightedSum / n).toFixed(7)),
  };
}

function evaluateMetric(def, value) {
  let pass = true;
  let marginPct = 100;
  let limitStr = "";

  if (def.min !== undefined && def.max !== undefined) {
    pass = value >= def.min && value <= def.max;
    const halfSpan = (def.max - def.min) / 2;
    const dist = Math.min(value - def.min, def.max - value);
    marginPct = halfSpan > 0 ? (dist / halfSpan) * 100 : pass ? 100 : -100;
    limitStr = `[${def.min}, ${def.max}] ${def.unit}`;
  } else if (def.min !== undefined) {
    pass = value >= def.min;
    const refSpan = def.span ?? Math.max(Math.abs(def.min), 1.0);
    marginPct = ((value - def.min) / refSpan) * 100;
    limitStr = `>= ${def.min} ${def.unit}`;
  } else if (def.max !== undefined) {
    pass = value <= def.max;
    const refSpan = def.span ?? Math.max(Math.abs(def.max), 1.0);
    marginPct = ((def.max - value) / refSpan) * 100;
    limitStr = `<= ${def.max} ${def.unit}`;
  }

  const status = !pass ? "RED" : marginPct < 15 ? "AMBER" : "GREEN";
  return { pass, marginPct, status, limitStr };
}

function collectAllMetrics(Cls) {
  const results = {};

  // 1. Soft -29 dBFS dialogue in heavy 72 Hz sub + wide backing (Loop 1, 2, 4)
  {
    const n = FS * 2, s = FS;
    const L = new Float32Array(n), R = new Float32Array(n);
    let ph = 0;
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const syl = 0.2 + 0.8 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.0 * t)), 2);
      const f0 = 160 + 28 * Math.sin(2 * Math.PI * 3.0 * t);
      ph += (2 * Math.PI * f0) / FS;
      const dlg = 0.05 * syl * (0.45 * Math.sin(ph) + 0.35 * Math.sin(2 * Math.PI * 1450 * t) + 0.28 * Math.sin(2 * Math.PI * 2650 * t));
      const sub = 0.34 * Math.sin(2 * Math.PI * 72 * t);
      const wide = 0.22 * (0.6 * Math.sin(2 * Math.PI * 420 * t) + 0.4 * Math.sin(2 * Math.PI * 3100 * t));
      L[i] = dlg + sub + wide;
      R[i] = dlg + sub - wide;
    }
    const r = runWorklet(Cls, L, R, { calMode: "next", abMatch: true, subBody: 0.36 });
    results.soft_voice_1450_db = midBinDb(r.outL, r.outR, 1450, s, n) - midBinDb(L, R, 1450, s, n);
    results.soft_voice_2650_db = midBinDb(r.outL, r.outR, 2650, s, n) - midBinDb(L, R, 2650, s, n);
  }

  // 2. Hot Custom Emotion mix THD & True-Peak (Loop 4, 6, 7)
  {
    const n = FS * 2, s = FS;
    const L = new Float32Array(n), R = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const v = 0.42 * Math.sin(2 * Math.PI * 1000 * t) + 0.36 * Math.sin(2 * Math.PI * 85 * t);
      const w = 0.22 * Math.sin(2 * Math.PI * 550 * t);
      L[i] = v + w;
      R[i] = v - w;
    }
    const r = runWorklet(Cls, L, R, {
      calMode: "custom",
      voiceBody: 1.4,
      ambClarity: 1.3,
      subImpact: 1.3,
      lookMode: 3,
      immersion: 1.2,
      subBody: 0.36,
      abMatch: true,
    });
    let pk = 0;
    for (let i = s; i < n; i++) pk = Math.max(pk, Math.abs(r.outL[i]), Math.abs(r.outR[i]));
    results.hot_custom_thd_pct = calcThdPct(r.outL, 1000, s, n);
    results.hot_custom_peak = pk;
  }

  // 3. Pure 1 kHz sine transparency
  {
    const n = FS * 2, s = FS;
    const L = new Float32Array(n);
    for (let i = 0; i < n; i++) L[i] = 0.35 * Math.sin((2 * Math.PI * 1000 * i) / FS);
    const r = runWorklet(Cls, L, L, { calMode: "next", abMatch: true });
    results.pure_1khz_thd_pct = calcThdPct(r.outL, 1000, s, n);
  }

  // 4. 20 dB Whisper-to-Shout dynamic linearity (Loop 1)
  {
    const n = Math.floor(FS * 1.6), s = Math.floor(0.55 * FS);
    const makeV = (amp) => {
      const l = new Float32Array(n);
      for (let i = 0; i < n; i++) {
        const t = i / FS;
        l[i] = amp * (0.5 * Math.sin(2 * Math.PI * 210 * t) + 0.38 * Math.sin(2 * Math.PI * 420 * t) + 0.32 * Math.sin(2 * Math.PI * 1150 * t) + 0.22 * Math.sin(2 * Math.PI * 2400 * t) + 0.12 * Math.sin(2 * Math.PI * 9200 * t));
      }
      return l;
    };
    const w = makeV(0.032), sh = makeV(0.32);
    const wOut = runWorklet(Cls, w, w, { calMode: "next", abMatch: false, s8uCal: false });
    const sOut = runWorklet(Cls, sh, sh, { calMode: "next", abMatch: false, s8uCal: false });
    results.whisper_shout_ratio_db = rmsDb(sOut.outL, sOut.outR, s, n) - rmsDb(wOut.outL, wOut.outR, s, n);
  }

  // 5. 82 Hz musical tablet bass solo & under dialogue (Loop 4)
  {
    const n = FS * 2, s = FS;
    const bOnly = new Float32Array(n), bDlg = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const bass82 = 0.24 * Math.sin(2 * Math.PI * 82 * t);
      const syl = 0.3 + 0.7 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.3 * t)), 2);
      const v = 0.24 * syl * (0.48 * Math.sin(2 * Math.PI * 200 * t) + 0.42 * Math.sin(2 * Math.PI * 620 * t) + 0.34 * Math.sin(2 * Math.PI * 1480 * t) + 0.2 * Math.sin(2 * Math.PI * 2400 * t));
      bOnly[i] = bass82;
      bDlg[i] = bass82 + v;
    }
    const rSolo = runWorklet(Cls, bOnly, bOnly, { calMode: "next", abMatch: false, s8uCal: true, subBody: 0.36 });
    const rDlg = runWorklet(Cls, bDlg, bDlg, { calMode: "next", abMatch: false, s8uCal: true, subBody: 0.36 });
    const dry82 = midBinDb(bOnly, bOnly, 82, s, n);
    results.bass_82hz_solo_gain_db = midBinDb(rSolo.outL, rSolo.outR, 82, s, n) - dry82;
    results.bass_82hz_dlg_gain_db = midBinDb(rDlg.outL, rDlg.outR, 82, s, n) - dry82;
  }

  // 6. <55 Hz cone excursion guard ratio Next / v66 (Loop 3, 4)
  {
    const n = Math.floor(FS * 1.6), s = Math.floor(0.55 * FS);
    const L = new Float32Array(n);
    for (let i = 0; i < n; i++) L[i] = 0.48 * Math.sin((2 * Math.PI * 38 * i) / FS);
    const rN = runWorklet(Cls, L, L, { calMode: "next", abMatch: false, s8uCal: false, subBody: 0.36 });
    const rV = runWorklet(Cls, L, L, { calMode: "v66", abMatch: false, s8uCal: false, subBody: 0.36 });
    results.excursion_38hz_ratio = midBinAmp(rN.outL, rN.outR, 38, s, n) / midBinAmp(rV.outL, rV.outR, 38, s, n);
  }

  // 7. Indoor replica-ending Velvet 68/32 tail delta vs v66 (Loop 5)
  {
    const n = Math.floor(FS * 1.5);
    const L = new Float32Array(n), R = new Float32Array(n);
    let ph = 0;
    for (let i = 0; i < n; i++) {
      const t = i / FS, spk = t < 1.0;
      const syl = spk ? 0.25 + 0.75 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.5 * t)), 2) : 0;
      const f0 = 148 + 22 * Math.sin(2 * Math.PI * 3.2 * t);
      ph += (2 * Math.PI * f0) / FS;
      const dv = 0.24 * syl * (0.55 * Math.sin(ph) + 0.42 * Math.sin(2 * ph) + 0.3 * Math.sin(9 * ph) + 0.22 * Math.sin(14 * ph));
      const re = spk ? 0.045 : 0.045 * Math.exp(-(t - 1.0) / 0.055);
      L[i] = dv + re * (Math.sin(2 * Math.PI * 620 * t) + 0.6 * Math.sin(2 * Math.PI * 1850 * t));
      R[i] = dv + re * (Math.cos(2 * Math.PI * 620 * t) - 0.6 * Math.cos(2 * Math.PI * 1850 * t));
    }
    const rN = runWorklet(Cls, L, R, { calMode: "next", abMatch: true, reflections: 0.28 });
    const rV = runWorklet(Cls, L, R, { calMode: "v66", abMatch: true, reflections: 0.28 });
    let sN = 0, sV = 0;
    for (let i = Math.floor(1.025 * FS); i < Math.floor(1.16 * FS); i++) {
      const a = 0.5 * (rN.outL[i] - rN.outR[i]), b = 0.5 * (rV.outL[i] - rV.outR[i]);
      sN += a * a;
      sV += b * b;
    }
    results.indoor_tail_delta_db = 10 * Math.log10((sN + 1e-12) / (sV + 1e-12));
  }

  // 8. BS.1770 A/B spread |Next - v66| (Loop 3, 6)
  {
    const { L, R } = makeStereoComplex(4.5);
    const rN = runWorklet(Cls, L, R, { calMode: "next", abMatch: true, s8uCal: true });
    const rV = runWorklet(Cls, L, R, { calMode: "v66", abMatch: true, s8uCal: true });
    results.ab_lufs_spread_lu = Math.abs(kWeightedLufs(rN.outL, rN.outR, 2.5, 4.4) - kWeightedLufs(rV.outL, rV.outR, 2.5, 4.4));
  }

  // 9. Anti-Riser impact discriminator hitTdA & ratio (Loop 2)
  {
    const n = Math.floor(FS * 0.5);
    const riser = new Float32Array(n), hit = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const u = t < 0.06 ? 0 : (t - 0.06) / 0.44;
      riser[i] = 0.025 * Math.pow(20, u * u) * (0.65 * Math.sin(2 * Math.PI * 95 * t) + 0.35 * Math.sin(2 * Math.PI * 340 * t));
      const amp = t >= 0.25 && t < 0.285 ? 0.62 * Math.exp(-(t - 0.25) / 0.015) : 0.025;
      hit[i] = amp * (0.7 * Math.sin(2 * Math.PI * 95 * t) + 0.3 * Math.sin(2 * Math.PI * 340 * t));
    }
    const rRiser = runWorklet(Cls, riser, riser, { calMode: "next", subBody: 0.28, lookMode: 2 });
    const rHit = runWorklet(Cls, hit, hit, { calMode: "next", subBody: 0.28, lookMode: 2 });
    results.impact_hit_tda = rHit.maxTdA;
    results.impact_vs_riser_ratio = rHit.maxTdA / Math.max(1e-6, rRiser.maxTdA);
  }

  // 10. v66 voice stability during cinema bass hit (Loop 3)
  {
    const n = Math.floor(FS * 1.6);
    const base = new Float32Array(n), mix = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const v = 0.14 * Math.sin(2 * Math.PI * 1150 * t);
      const imp = t >= 0.8 && t < 0.92 ? 0.56 * Math.exp(-(t - 0.8) / 0.032) * Math.sin(2 * Math.PI * 68 * t) : 0;
      base[i] = v;
      mix[i] = v + imp;
    }
    const rB = runWorklet(Cls, base, base, { calMode: "v66", lookMode: 2, abMatch: false });
    const rH = runWorklet(Cls, mix, mix, { calMode: "v66", lookMode: 2, abMatch: false });
    const s0 = Math.floor(0.82 * FS), s1 = Math.floor(0.92 * FS);
    results.v66_voice_during_hit_ratio = midBinAmp(rH.outL, rH.outR, 1150, s0, s1) / midBinAmp(rB.outL, rB.outR, 1150, s0, s1);
  }

  // 11. Anti-phase wide music dialogue rejection (Loop 2)
  {
    const n = FS * 2;
    const L = new Float32Array(n), R = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const m = 0.25 * (Math.sin(2 * Math.PI * 320 * t) + Math.sin(2 * Math.PI * 980 * t) + Math.sin(2 * Math.PI * 2200 * t));
      L[i] = m;
      R[i] = -m;
    }
    const r = runWorklet(Cls, L, R, { calMode: "next", abMatch: false });
    results.antiphase_music_dlg_leak = r.proc.dlgConf;
  }

  // 12. Anti-fatigue 3.45 kHz shield (Loop 7)
  {
    const n = Math.floor(FS * 1.4);
    const L = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const t = i / FS;
      const syl = 0.3 + 0.7 * Math.pow(0.5 * (1 + Math.sin(2 * Math.PI * 4.0 * t)), 2);
      L[i] = syl * (0.14 * Math.sin(2 * Math.PI * 220 * t) + 0.14 * Math.sin(2 * Math.PI * 3450 * t) + 0.08 * Math.sin(2 * Math.PI * 6800 * t));
    }
    const r = runWorklet(Cls, L, L, { calMode: "next", abMatch: false });
    results.harsh_3450hz_shield = r.proc.cHarshCut;
  }

  // Strict Mode Isolation Golden Fingerprints (v66 & current on rich stereo cinema mix)
  const probe = makeStereoComplex(1.4);
  const startFp = Math.floor(0.4 * FS);
  const fpV66 = runWorklet(Cls, probe.L, probe.R, { calMode: "v66", abMatch: true, s8uCal: true });
  const fpCur = runWorklet(Cls, probe.L, probe.R, { calMode: "current", abMatch: true, s8uCal: true });
  const refFingerprints = {
    v66: fingerprintOutput(fpV66.outL, fpV66.outR, startFp),
    current: fingerprintOutput(fpCur.outL, fpCur.outR, startFp),
  };

  return { metrics: results, refFingerprints };
}

const METRIC_DEFS = [
  { key: "soft_voice_1450_db", label: "Soft Voice 1.45 kHz Lift", loop: "L1/L2", min: 0.8, span: 2.0, unit: "dB" },
  { key: "soft_voice_2650_db", label: "Soft Voice 2.65 kHz Lift", loop: "L1/L2", min: 0.5, span: 2.0, unit: "dB" },
  { key: "hot_custom_thd_pct", label: "Hot Custom Emotion THD", loop: "L4/L7", max: 1.5, span: 1.5, unit: "%" },
  { key: "hot_custom_peak", label: "Hot Custom Output Peak", loop: "L4/L7", max: 0.905, span: 0.05, unit: "lin" },
  { key: "pure_1khz_thd_pct", label: "Pure 1 kHz Transparency THD", loop: "L7", max: 0.15, span: 0.15, unit: "%" },
  { key: "whisper_shout_ratio_db", label: "20 dB Whisper-to-Shout Dyn", loop: "L1", min: 19.5, max: 20.85, unit: "dB" },
  { key: "bass_82hz_solo_gain_db", label: "82 Hz Musical Bass (Solo)", loop: "L4", min: 0.6, span: 1.5, unit: "dB" },
  { key: "bass_82hz_dlg_gain_db", label: "82 Hz Musical Bass (+Dlg)", loop: "L4", min: 0.2, span: 1.5, unit: "dB" },
  { key: "excursion_38hz_ratio", label: "38 Hz Excursion Next/v66", loop: "L3/L4", max: 0.92, span: 0.2, unit: "x" },
  { key: "indoor_tail_delta_db", label: "Indoor Replica Tail vs v66", loop: "L5", max: 1.5, span: 2.0, unit: "dB" },
  { key: "ab_lufs_spread_lu", label: "BS.1770 A/B Spread", loop: "L3/L6", max: 1.0, span: 1.0, unit: "LU" },
  { key: "impact_hit_tda", label: "Percussive Impact tdA", loop: "L2", min: 0.35, span: 0.5, unit: "" },
  { key: "impact_vs_riser_ratio", label: "Anti-Riser Hit/Riser Ratio", loop: "L2", min: 1.45, span: 1.5, unit: "x" },
  { key: "v66_voice_during_hit_ratio", label: "v66 Voice During Bass Hit", loop: "L3", min: 0.94, span: 0.1, unit: "x" },
  { key: "antiphase_music_dlg_leak", label: "Anti-Phase Music Dlg Leak", loop: "L2", max: 0.02, span: 0.02, unit: "" },
  { key: "harsh_3450hz_shield", label: "3.45 kHz Fatigue Shield", loop: "L7", min: 0.08, span: 0.2, unit: "" },
];

const Cls = loadWorkletClass();
const current = collectAllMetrics(Cls);

if (SAVE_BASELINE) {
  const payload = {
    savedAt: new Date().toISOString(),
    metrics: Object.fromEntries(Object.entries(current.metrics).map(([k, v]) => [k, Number(v.toFixed(6))])),
    refFingerprints: current.refFingerprints,
  };
  fs.writeFileSync(BASELINE_PATH, JSON.stringify(payload, null, 2) + "\n", "utf8");
  console.log(`Saved DSP impact baseline to ${path.relative(ROOT, BASELINE_PATH)}`);
}

const baseline = fs.existsSync(BASELINE_PATH) ? JSON.parse(fs.readFileSync(BASELINE_PATH, "utf8")) : null;

console.log("\n=== AURA CINE WEBVIEW DSP — IMPACT REPORT & MARGIN RADAR ===\n");
const pad = (s, w) => String(s).padEnd(w);
console.log(
  `${pad("Status", 8)} ${pad("Loop", 7)} ${pad("Scenario", 29)} ${pad("Value", 11)} ${pad("Limit", 18)} ${pad("Margin", 9)} ${pad("Delta vs Base", 14)}`
);
console.log("-".repeat(100));

let reds = 0;
let ambers = 0;

for (const def of METRIC_DEFS) {
  const val = current.metrics[def.key];
  const ev = evaluateMetric(def, val);
  if (ev.status === "RED") reds++;
  if (ev.status === "AMBER") ambers++;

  let deltaStr = "n/a";
  if (baseline && baseline.metrics && typeof baseline.metrics[def.key] === "number") {
    const d = val - baseline.metrics[def.key];
    deltaStr = `${d >= 0 ? "+" : ""}${d.toFixed(4)}`;
  }

  const badge = ev.status === "RED" ? "[FAIL]" : ev.status === "AMBER" ? "[WARN]" : "[ OK ]";
  console.log(
    `${pad(badge, 8)} ${pad(def.loop, 7)} ${pad(def.label, 29)} ${pad(val.toFixed(4), 11)} ${pad(ev.limitStr, 18)} ${pad(ev.marginPct.toFixed(0) + "%", 9)} ${pad(deltaStr, 14)}`
  );
}

console.log("\n--- Strict Mode Isolation Guard (v66 Pur & Actuel Golden Fingerprints) ---");
let isoFails = 0;
for (const refMode of ["v66", "current"]) {
  const curFp = current.refFingerprints[refMode];
  const baseFp = baseline?.refFingerprints?.[refMode];
  if (!baseFp) {
    console.log(`  [INFO] ${refMode}: no baseline saved yet (rmsMid=${curFp.rmsMid}, rmsSide=${curFp.rmsSide}, chk=${curFp.checksum})`);
    continue;
  }
  const maxDrift = Math.max(
    Math.abs(curFp.rmsL - baseFp.rmsL),
    Math.abs(curFp.rmsR - baseFp.rmsR),
    Math.abs(curFp.rmsMid - baseFp.rmsMid),
    Math.abs(curFp.rmsSide - baseFp.rmsSide),
    Math.abs(curFp.checksum - baseFp.checksum)
  );
  if (maxDrift > 1e-5) {
    isoFails++;
    console.log(`  [FAIL] ${refMode.toUpperCase()} ISOLATION DRIFT DETECTED: maxDrift=${maxDrift.toExponential(3)} (> 1e-5)`);
  } else {
    console.log(`  [ OK ] ${refMode.toUpperCase()} invariant (maxDrift=${maxDrift.toExponential(2)}, rmsMid=${curFp.rmsMid}, rmsSide=${curFp.rmsSide})`);
  }
}

console.log(`\nSummary: ${METRIC_DEFS.length - reds} passed, ${ambers} narrow-margin warnings (<15%), ${reds} failures, ${isoFails} isolation violations.\n`);

if (reds > 0 || isoFails > 0 || (STRICT && ambers > 0)) {
  process.exit(1);
}
