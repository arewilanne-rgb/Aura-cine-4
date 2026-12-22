#!/usr/bin/env node
/**
 * prepare-real-4stem-data.mjs
 *
 * Downloads and prepares a strictly split (unseen speakers, folds, and tracks in val)
 * real-audio 4-stem corpus in /tmp/aura_real_data (outside git) for training AuraStemNet:
 *   - Stem 0 (voice)    : EARS 48 kHz studio speech (train: p001, p002, p004; val: p003, p008)
 *   - Stem 1 (sfx)      : ESC-50 16 impact/action/foley classes (train: folds 1-4; val: fold 5)
 *   - Stem 2 (music)    : MUSDB18-7-STEMS instrumental (no vocals, no drums-only) + Bach10 Sibelius
 *                         (train: MUSDB train + Bach10 01..08; val: MUSDB test + Bach10 09..10)
 *   - Stem 3 (ambience) : ESC-50 14 continuous/diffuse/crowd classes (train: folds 1-4; val: fold 5)
 *
 * Usage:
 *   node scripts/prepare-real-4stem-data.mjs [--out /tmp/aura_real_data] [--keep-raw]
 */

import { execFileSync, spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const outIdx = args.indexOf("--out");
const OUT_DIR = outIdx >= 0 && args[outIdx + 1] ? args[outIdx + 1] : "/tmp/aura_real_data";
const RAW_DIR = "/tmp/aura_real_raw";
const KEEP_RAW = args.includes("--keep-raw");

const onlyIdx = args.indexOf("--only");
const ONLY = onlyIdx >= 0 && args[onlyIdx + 1] ? new Set(args[onlyIdx + 1].split(",")) : null;
const spkIdx = args.indexOf("--speakers");
const ONLY_SPEAKERS = spkIdx >= 0 && args[spkIdx + 1] ? new Set(args[spkIdx + 1].split(",")) : null;

const EARS_TRAIN = ["p001", "p002", "p004", "p005", "p006", "p007"];
const EARS_VAL = ["p003", "p008", "p013"];
const EARS_BASE = "https://github.com/facebookresearch/ears_dataset/releases/download/dataset";
const ESC50_URL = "https://github.com/karolpiczak/ESC-50/archive/refs/heads/master.zip";
const MUSDB7_URL = "https://github.com/sigsep/sigsep-mus-db/releases/download/v0.4.0/MUSDB18-7-STEMS.zip";
const BACH10_URL = "https://zenodo.org/api/records/321361/files/Bach10%20Sibelius.tar.gz/content";

const SFX_CLASSES = new Set([
  "glass_breaking", "door_wood_knock", "door_wood_creaks", "footsteps",
  "fireworks", "clapping", "car_horn", "siren",
  "chainsaw", "hand_saw", "can_opening", "keyboard_typing",
  "mouse_click", "clock_tick", "church_bells", "thunderstorm",
]);

const AMB_CLASSES = new Set([
  "rain", "wind", "sea_waves", "pouring_water",
  "crackling_fire", "crickets", "chirping_birds", "insects",
  "water_drops", "helicopter", "airplane", "engine",
  "train", "applause",
]);

const SPEECH_INCLUDE_RE = /(?:^|\/)(emo_|freeform_|regular_|loud_|whisper_|fast_|slow_|highpitch_|lowpitch_|melodic_|sentences_|rainbow_|reading_|interjection_)/i;
const SPEECH_EXCLUDE_RE = /(cough|laugh|yawn|cry|throat|snor|sneez|pant|gasp|scream|chew|sigh|chuckle|hiccup|sing)/i;

function ensureDir(dir) {
  fs.mkdirSync(dir, { recursive: true });
}

function runCmd(cmd, cmdArgs, opts = {}) {
  const res = spawnSync(cmd, cmdArgs, { stdio: opts.stdio || "pipe", encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (res.status !== 0) {
    throw new Error(`${cmd} ${cmdArgs.join(" ")} failed (code ${res.status}):\n${res.stderr || res.stdout || ""}`);
  }
  return res.stdout || "";
}

function downloadFile(url, destPath) {
  if (fs.existsSync(destPath) && fs.statSync(destPath).size > 1024) {
    console.log(`  [cache] ${path.basename(destPath)} (${(fs.statSync(destPath).size / 1048576).toFixed(1)} MB)`);
    return;
  }
  console.log(`  [download] ${url}`);
  const tmp = destPath + ".part";
  runCmd("curl", ["-fSL", "--retry", "3", "--retry-delay", "2", "-o", tmp, url], { stdio: "inherit" });
  fs.renameSync(tmp, destPath);
  console.log(`  [done] ${path.basename(destPath)} (${(fs.statSync(destPath).size / 1048576).toFixed(1)} MB)`);
}

function convertToWav(inPath, outPath, channels = 1) {
  runCmd("ffmpeg", [
    "-y", "-hide_banner", "-loglevel", "error",
    "-i", inPath,
    "-ar", "48000",
    "-ac", String(channels),
    "-c:a", "pcm_s16le",
    outPath,
  ]);
}

function convertMp4StemFilter(inPath, outPath, filterComplex, mapOut) {
  runCmd("ffmpeg", [
    "-y", "-hide_banner", "-loglevel", "error",
    "-i", inPath,
    "-filter_complex", filterComplex,
    "-map", mapOut,
    "-ar", "48000",
    "-ac", "2",
    "-c:a", "pcm_s16le",
    outPath,
  ]);
}

function convertMp4SingleStream(inPath, outPath, streamSpec) {
  runCmd("ffmpeg", [
    "-y", "-hide_banner", "-loglevel", "error",
    "-i", inPath,
    "-map", streamSpec,
    "-ar", "48000",
    "-ac", "2",
    "-c:a", "pcm_s16le",
    outPath,
  ]);
}

function pickStratified(files, maxCount) {
  // Group by filename prefix (emo_, whisper_, regular_, freeform_, etc.)
  const groups = new Map();
  for (const f of files.slice().sort()) {
    const base = path.basename(f);
    const prefix = base.split("_")[0].toLowerCase();
    if (!groups.has(prefix)) groups.set(prefix, []);
    groups.get(prefix).push(f);
  }
  const keys = Array.from(groups.keys()).sort();
  const picked = [];
  let idx = 0;
  while (picked.length < maxCount) {
    let added = false;
    for (const k of keys) {
      const list = groups.get(k);
      if (idx < list.length) {
        // Spread selection evenly across each prefix group
        const pos = idx;
        picked.push(list[pos]);
        added = true;
        if (picked.length >= maxCount) break;
      }
    }
    if (!added) break;
    idx++;
  }
  return picked;
}

function walkFiles(dir, extFilter = null) {
  const out = [];
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...walkFiles(full, extFilter));
    } else if (!extFilter || extFilter(full)) {
      out.push(full);
    }
  }
  return out;
}

function wavDurationSec(wavPath) {
  const buf = Buffer.alloc(128);
  const fd = fs.openSync(wavPath, "r");
  const bytesRead = fs.readSync(fd, buf, 0, 128, 0);
  fs.closeSync(fd);
  if (bytesRead < 44) return 0;
  const st = fs.statSync(wavPath);
  const sr = buf.readUInt32LE(24);
  const byteRate = buf.readUInt32LE(28);
  if (!sr || !byteRate) return 0;
  return Math.max(0, (st.size - 44) / byteRate);
}

function safeName(str) {
  return str.replace(/[^a-zA-Z0-9._-]+/g, "_").replace(/^_+|_+$/g, "");
}

function prepareEars() {
  console.log("\n=== 1/4 EARS 48 kHz Studio Speech ===");
  const all = [
    ...EARS_TRAIN.map((id) => ({ id, split: "train", maxFiles: 120 })),
    ...EARS_VAL.map((id) => ({ id, split: "val", maxFiles: 55 })),
  ].filter((sp) => !ONLY_SPEAKERS || ONLY_SPEAKERS.has(sp.id));
  for (const sp of all) {
    const destDir = path.join(OUT_DIR, sp.split, "voice");
    ensureDir(destDir);
    const existing = fs.readdirSync(destDir).filter((f) => f.startsWith(`${sp.id}__`) && f.endsWith(".wav"));
    if (existing.length >= Math.min(sp.maxFiles, 20)) {
      console.log(`  [skip] ${sp.id} (${sp.split}): already has ${existing.length} wavs`);
      continue;
    }
    const zipPath = path.join(RAW_DIR, `${sp.id}.zip`);
    downloadFile(`${EARS_BASE}/${sp.id}.zip`, zipPath);
    const listing = runCmd("unzip", ["-Z1", zipPath])
      .split(/\r?\n/)
      .filter((line) => line.toLowerCase().endsWith(".wav"));
    const speechFiles = listing.filter((f) => {
      const b = path.basename(f);
      return SPEECH_INCLUDE_RE.test(b) && !SPEECH_EXCLUDE_RE.test(b);
    });
    const picked = pickStratified(speechFiles, sp.maxFiles);
    console.log(`  [${sp.id}/${sp.split}] total=${listing.length} speech=${speechFiles.length} picked=${picked.length}`);
    const tmpSub = path.join(RAW_DIR, `ears_${sp.id}`);
    ensureDir(tmpSub);
    // Unzip only picked files in batches
    const batchSize = 40;
    for (let i = 0; i < picked.length; i += batchSize) {
      const batch = picked.slice(i, i + batchSize);
      runCmd("unzip", ["-q", "-o", zipPath, ...batch, "-d", tmpSub]);
    }
    for (const rel of picked) {
      const src = path.join(tmpSub, rel);
      if (!fs.existsSync(src)) continue;
      const outName = `${sp.id}__${safeName(path.basename(rel))}`;
      convertToWav(src, path.join(destDir, outName), 1);
    }
    fs.rmSync(tmpSub, { recursive: true, force: true });
    if (!KEEP_RAW) fs.rmSync(zipPath, { force: true });
  }
}

function prepareEsc50() {
  console.log("\n=== 2/4 ESC-50 (SFX + Ambience, folds 1-4 train / fold 5 val) ===");
  const zipPath = path.join(RAW_DIR, "esc50.zip");
  const extractDir = path.join(RAW_DIR, "esc50");
  const csvPath = path.join(extractDir, "ESC-50-master", "meta", "esc50.csv");
  if (!fs.existsSync(csvPath)) {
    downloadFile(ESC50_URL, zipPath);
    ensureDir(extractDir);
    runCmd("unzip", ["-q", "-o", zipPath, "-d", extractDir]);
    if (!KEEP_RAW) fs.rmSync(zipPath, { force: true });
  }
  const lines = fs.readFileSync(csvPath, "utf8").trim().split(/\r?\n/);
  const header = lines[0].split(",");
  const fnIdx = header.indexOf("filename");
  const foldIdx = header.indexOf("fold");
  const catIdx = header.indexOf("category");
  let sfxTr = 0, sfxVa = 0, ambTr = 0, ambVa = 0;
  for (let i = 1; i < lines.length; i++) {
    const cols = lines[i].split(",");
    if (cols.length < 4) continue;
    const filename = cols[fnIdx];
    const fold = Number(cols[foldIdx]);
    const cat = cols[catIdx];
    const isSfx = SFX_CLASSES.has(cat);
    const isAmb = AMB_CLASSES.has(cat);
    if (!isSfx && !isAmb) continue;
    const split = fold === 5 ? "val" : "train";
    const stem = isSfx ? "sfx" : "ambience";
    const destDir = path.join(OUT_DIR, split, stem);
    ensureDir(destDir);
    const src = path.join(extractDir, "ESC-50-master", "audio", filename);
    const outPath = path.join(destDir, `${cat}__${filename.replace(/\.wav$/i, "")}.wav`);
    if (!fs.existsSync(outPath)) {
      convertToWav(src, outPath, 1);
    }
    if (isSfx && split === "train") sfxTr++;
    if (isSfx && split === "val") sfxVa++;
    if (isAmb && split === "train") ambTr++;
    if (isAmb && split === "val") ambVa++;
  }
  console.log(`  ESC-50 decoded: sfx(train=${sfxTr}, val=${sfxVa}), ambience(train=${ambTr}, val=${ambVa})`);
  if (!KEEP_RAW) fs.rmSync(extractDir, { recursive: true, force: true });
}

function prepareMusdb7() {
  console.log("\n=== 3/4 MUSDB18-7-STEMS (stereo instrumental, NO vocals, NO drums-only) ===");
  const zipPath = path.join(RAW_DIR, "MUSDB18-7-STEMS.zip");
  const extractDir = path.join(RAW_DIR, "musdb7");
  let stems = walkFiles(extractDir, (f) => f.endsWith(".stem.mp4"));
  if (stems.length === 0) {
    downloadFile(MUSDB7_URL, zipPath);
    ensureDir(extractDir);
    runCmd("unzip", ["-q", "-o", zipPath, "-d", extractDir]);
    if (!KEEP_RAW) fs.rmSync(zipPath, { force: true });
    stems = walkFiles(extractDir, (f) => f.endsWith(".stem.mp4"));
  }
  console.log(`  Found ${stems.length} .stem.mp4 files`);
  let trCnt = 0, vaCnt = 0;
  for (const mp4 of stems.sort()) {
    const isTest = mp4.split(path.sep).includes("test");
    const split = isTest ? "val" : "train";
    const destDir = path.join(OUT_DIR, split, "music");
    const sfxDir = path.join(OUT_DIR, split, "sfx");
    ensureDir(destDir);
    ensureDir(sfxDir);
    const base = safeName(path.basename(mp4, ".stem.mp4"));
    const outFull = path.join(destDir, `musdb_full_inst__${base}.wav`);
    const outHarm = path.join(destDir, `musdb_harm_bed__${base}.wav`);
    const outOther = path.join(destDir, `musdb_other__${base}.wav`);
    const outBass = path.join(destDir, `musdb_bass__${base}.wav`);
    const outDrums = path.join(sfxDir, `musdb_drums__${base}.wav`);
    if (!fs.existsSync(outFull)) {
      convertMp4StemFilter(mp4, outFull, "[0:a:1][0:a:2][0:a:3]amix=inputs=3:duration=first:normalize=0[out]", "[out]");
    }
    if (!fs.existsSync(outHarm)) {
      convertMp4StemFilter(mp4, outHarm, "[0:a:2][0:a:3]amix=inputs=2:duration=first:normalize=0[out]", "[out]");
    }
    if (!fs.existsSync(outOther)) {
      convertMp4SingleStream(mp4, outOther, "0:a:3");
    }
    if (!fs.existsSync(outBass)) {
      convertMp4SingleStream(mp4, outBass, "0:a:2");
    }
    if (!fs.existsSync(outDrums)) {
      convertMp4SingleStream(mp4, outDrums, "0:a:1");
    }
    if (isTest) vaCnt++; else trCnt++;
  }
  console.log(`  MUSDB18-7 decoded: train=${trCnt} tracks (x4 music + drums sfx), val=${vaCnt} tracks (x4 music + drums sfx)`);
  if (!KEEP_RAW) fs.rmSync(extractDir, { recursive: true, force: true });
}

function prepareBach10() {
  console.log("\n=== 4/4 Bach10 Sibelius (classical chamber ensemble + centered solo instruments) ===");
  const tgzPath = path.join(RAW_DIR, "bach10.tar.gz");
  const extractDir = path.join(RAW_DIR, "bach10");
  let audioFiles = walkFiles(extractDir, (f) => /\.(wav|flac|mp3|ogg)$/i.test(f));
  if (audioFiles.length === 0) {
    downloadFile(BACH10_URL, tgzPath);
    ensureDir(extractDir);
    runCmd("tar", ["-xzf", tgzPath, "-C", extractDir]);
    if (!KEEP_RAW) fs.rmSync(tgzPath, { force: true });
    audioFiles = walkFiles(extractDir, (f) => /\.(wav|flac|mp3|ogg)$/i.test(f));
  }
  console.log(`  Found ${audioFiles.length} Bach10 audio files`);
  // Inspect top-level chorale folder names to split 01..08 -> train, 09..10 -> val
  const samplePaths = audioFiles.slice(0, 12).map((p) => path.relative(extractDir, p));
  console.log("  Sample Bach10 entries:", samplePaths.join(" | "));
  let trMix = 0, vaMix = 0, trSolo = 0, vaSolo = 0;
  for (const src of audioFiles.sort()) {
    const rel = path.relative(extractDir, src);
    // Skip any macOS metadata files
    if (rel.includes("__MACOSX") || path.basename(rel).startsWith("._")) continue;
    // Detect chorale number 01..10 from basename (avoid matching "10" in "Bach10 Sibelius/")
    const m = path.basename(src).match(/^(0[1-9]|10)-/);
    const choraleNum = m ? Number(m[1]) : 1;
    const split = choraleNum >= 9 ? "val" : "train";
    const destDir = path.join(OUT_DIR, split, "music");
    ensureDir(destDir);
    const baseLower = path.basename(rel).toLowerCase();
    const isSolo = /(violin|clarinet|sax|bassoon|flute|oboe|cello|viola|horn)/.test(baseLower);
    const tag = isSolo ? "bach10_solo" : "bach10_ens";
    // Keep up to a balanced subset of tempos if there are many tempo variations
    const outName = `${tag}__${safeName(rel.replace(/\.[^.]+$/, ""))}.wav`;
    const outPath = path.join(destDir, outName);
    if (!fs.existsSync(outPath)) {
      convertToWav(src, outPath, 2);
    }
    if (split === "train") { if (isSolo) trSolo++; else trMix++; }
    else { if (isSolo) vaSolo++; else vaMix++; }
  }
  console.log(`  Bach10 decoded: train(ens=${trMix}, solo=${trSolo}), val(ens=${vaMix}, solo=${vaSolo})`);
  if (!KEEP_RAW) fs.rmSync(extractDir, { recursive: true, force: true });
}

function summarizeCorpus() {
  console.log(`\n=== Real 4-Stem Corpus Summary (${OUT_DIR}) ===`);
  for (const split of ["train", "val"]) {
    for (const stem of ["voice", "sfx", "music", "ambience"]) {
      const dir = path.join(OUT_DIR, split, stem);
      const files = fs.existsSync(dir) ? fs.readdirSync(dir).filter((f) => f.endsWith(".wav")) : [];
      let totalSec = 0;
      for (const f of files) totalSec += wavDurationSec(path.join(dir, f));
      console.log(`  ${split.padEnd(5)} / ${stem.padEnd(8)} : ${String(files.length).padStart(4)} files | ${(totalSec / 60).toFixed(2).padStart(6)} min (${totalSec.toFixed(1)} s)`);
    }
  }
}

try {
  ensureDir(RAW_DIR);
  for (const split of ["train", "val"]) {
    for (const stem of ["voice", "sfx", "music", "ambience"]) {
      ensureDir(path.join(OUT_DIR, split, stem));
    }
  }
  if (!ONLY || ONLY.has("ears")) prepareEars();
  if (!ONLY || ONLY.has("esc50")) prepareEsc50();
  if (!ONLY || ONLY.has("musdb")) prepareMusdb7();
  if (!ONLY || ONLY.has("bach10")) prepareBach10();
  if (!KEEP_RAW && !ONLY) fs.rmSync(RAW_DIR, { recursive: true, force: true });
  summarizeCorpus();
} catch (err) {
  console.error("ERROR preparing real corpus:", err.message);
  process.exit(1);
}
