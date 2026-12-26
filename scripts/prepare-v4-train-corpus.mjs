#!/usr/bin/env node
/**
 * prepare-v4-train-corpus.mjs
 *
 * Builds a strictly disjoint, verified 48 kHz PCM16 WAV training & validation corpus
 * for AuraStemNet-v4 in /tmp/aura_v4_train (outside Git):
 *
 *   /tmp/aura_v4_train/{train,val}/{voice,sfx,music,ambience}
 *
 * Sources & strict exclusions vs /tmp/aura_cinema_corpus/manifest.json:
 *   1. Voice — EARS 48 kHz studio speech (HTTP Range extraction of selected WAVs only):
 *        - train: p001, p002, p004, p005, p006, p007 (4M/2F, ages 18-55)
 *        - val  : p009, p010
 *        - EXCLUDED: p003, p008 (held out in /tmp/aura_cinema_corpus)
 *        - Filename prefix: <speaker>__<style_and_take>.wav
 *
 *   2. SFX & Ambience — ESC-50 (karolpiczak/ESC-50):
 *        - NOTE: Actual /tmp/aura_cinema_corpus/manifest.json holds 45 clips ALL from fold 4 (4-*.wav),
 *          while the Palier 1B spec also mandates excluding fold 5.
 *        - Therefore this script STRICTLY EXCLUDES BOTH fold 4 AND fold 5!
 *        - train: folds 1 & 2 (16 SFX classes, 14 Ambience classes)
 *        - val  : fold 3      (16 SFX classes, 14 Ambience classes)
 *        - Filename prefix: <category>__<orig>.wav
 *
 *   3. Music (+ stereo drums SFX) — MUSDB18-7-STEMS (sigsep/sigsep-mus-db v0.4.0):
 *        - Strictly uses ONLY train/ split tracks (ALL 50 test/ tracks excluded).
 *        - Splits selected train/ tracks disjointly into train/ (20 tracks) and val/ (5 tracks).
 *        - Filename prefixes matching train-neural-4stem.mjs loadRealSplit():
 *            music/musdb_full_inst__<track>.wav  (drums+bass+other, no vocals)
 *            music/musdb_harm_bed__<track>.wav   (bass+other, no vocals/drums)
 *            music/musdb_bass__<track>.wav       (bass only)
 *            sfx/musdb_drums__<track>.wav        (drums only, true stereo 2ch)
 *
 * Usage:
 *   node scripts/prepare-v4-train-corpus.mjs [--out /tmp/aura_v4_train] [--cinema /tmp/aura_cinema_corpus/manifest.json] [--keep-raw]
 */

import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";

const argv = process.argv.slice(2);
function getArg(flag, fallback) {
  const i = argv.indexOf(flag);
  return i >= 0 && argv[i + 1] ? argv[i + 1] : fallback;
}

const OUT_DIR = getArg("--out", "/tmp/aura_v4_train");
const CINEMA_MANIFEST_PATH = getArg("--cinema", "/tmp/aura_cinema_corpus/manifest.json");
const RAW_DIR = path.join(OUT_DIR, "_raw");
const KEEP_RAW = argv.includes("--keep-raw");

const FS = 48000;
const EARS_TRAIN = ["p001", "p002", "p004", "p005", "p006", "p007"];
const EARS_VAL = ["p009", "p010"];
const EARS_EXCLUDED = new Set(["p003", "p008"]);
const EARS_TRAIN_MAX_FILES = 24;
const EARS_VAL_MAX_FILES = 16;
const EARS_MAX_CLIP_SEC = 10;
const EARS_BASE = "https://github.com/facebookresearch/ears_dataset/releases/download/dataset";
const EARS_STATS_URL = "https://raw.githubusercontent.com/facebookresearch/ears_dataset/main/speaker_statistics.json";

const ESC50_URL = "https://github.com/karolpiczak/ESC-50/archive/refs/heads/master.zip";
const ESC_TRAIN_FOLDS = new Set([1, 2]);
const ESC_VAL_FOLDS = new Set([3]);
const ESC_EXCLUDED_FOLDS = new Set([4, 5]); // fold 4 = actual cinema corpus; fold 5 = spec exclusion

const MUSDB7_URL = "https://github.com/sigsep/sigsep-mus-db/releases/download/v0.4.0/MUSDB18-7-STEMS.zip";
const MUSDB_TRAIN_COUNT = 20;
const MUSDB_VAL_COUNT = 5;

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

// Prioritized speech style prefixes for balanced EARS selection
const EARS_STYLE_PRIORITY = [
  "regular",
  "freeform",
  "whisper",
  "emo",
  "loud",
  "slow",
  "fast",
  "highpitch",
  "lowpitch",
  "melodic",
  "sentences",
  "rainbow",
  "reading",
];
const SPEECH_EXCLUDE_RE = /(cough|laugh|yawn|cry|throat|snor|sneez|pant|gasp|scream|chew|sigh|chuckle|hiccup|sing)/i;

function ensureDir(dir) {
  fs.mkdirSync(dir, { recursive: true });
}

function safeName(str) {
  return str.replace(/[^a-zA-Z0-9._-]+/g, "_").replace(/^_+|_+$/g, "");
}

function runCmd(cmd, cmdArgs, opts = {}) {
  const res = spawnSync(cmd, cmdArgs, {
    stdio: opts.stdio || "pipe",
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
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
  const tmp = `${destPath}.part`;
  runCmd("curl", ["-fSL", "--retry", "3", "--retry-delay", "2", "-o", tmp, url], { stdio: "inherit" });
  fs.renameSync(tmp, destPath);
  console.log(`  [done] ${path.basename(destPath)} (${(fs.statSync(destPath).size / 1048576).toFixed(1)} MB)`);
}

function parseCinemaExclusions() {
  if (!fs.existsSync(CINEMA_MANIFEST_PATH)) {
    throw new Error(`Cinema manifest not found: ${CINEMA_MANIFEST_PATH}`);
  }
  const m = JSON.parse(fs.readFileSync(CINEMA_MANIFEST_PATH, "utf8"));
  const speakers = new Set(Object.keys(m.voice || {}));
  for (const s of EARS_EXCLUDED) speakers.add(s);

  const escFiles = new Set();
  const escFolds = new Set();
  for (const files of Object.values(m.esc50 || {})) {
    for (const rel of files) {
      const base = path.basename(rel);
      escFiles.add(base);
      const fold = Number(base.split("-")[0]);
      if (Number.isFinite(fold)) escFolds.add(fold);
    }
  }

  const musicTracks = new Set();
  for (const rel of m.music || []) {
    const base = path.basename(rel).replace(/__inst\.wav$/i, "");
    musicTracks.add(base);
  }
  return { raw: m, speakers, escFiles, escFolds, musicTracks };
}

// --- HTTP Range ZIP Reader (avoids downloading 4.4 GB of full EARS speaker zips) ---

async function resolveRedirectUrl(url) {
  const res = await fetch(url, { method: "HEAD", redirect: "follow" });
  if (!res.ok) throw new Error(`HEAD ${url} -> HTTP ${res.status}`);
  const len = Number(res.headers.get("content-length") || 0);
  const acceptRanges = (res.headers.get("accept-ranges") || "").toLowerCase();
  return { finalUrl: res.url, contentLength: len, acceptRanges };
}

async function fetchRange(url, start, end) {
  const res = await fetch(url, {
    headers: { Range: `bytes=${start}-${end}` },
  });
  if (res.status !== 206 && res.status !== 200) {
    throw new Error(`Range ${start}-${end} failed: HTTP ${res.status}`);
  }
  const ab = await res.arrayBuffer();
  return Buffer.from(ab);
}

async function listRemoteZipEntries(url) {
  const { finalUrl, contentLength, acceptRanges } = await resolveRedirectUrl(url);
  if (!contentLength || !acceptRanges.includes("bytes")) {
    throw new Error(`Remote zip lacks byte-range support: ${url}`);
  }
  const tailSize = Math.min(contentLength, 65536 + 22);
  const tailStart = contentLength - tailSize;
  const tail = await fetchRange(finalUrl, tailStart, contentLength - 1);

  // Locate End of Central Directory (0x06054b50)
  let eocdOff = -1;
  for (let i = tail.length - 22; i >= 0; i--) {
    if (tail.readUInt32LE(i) === 0x06054b50) {
      eocdOff = i;
      break;
    }
  }
  if (eocdOff < 0) throw new Error(`EOCD not found in ${url}`);

  let cdSize = tail.readUInt32LE(eocdOff + 12);
  let cdOffset = tail.readUInt32LE(eocdOff + 16);

  // ZIP64 check
  if (cdSize === 0xffffffff || cdOffset === 0xffffffff) {
    const locOff = eocdOff - 20;
    if (locOff >= 0 && tail.readUInt32LE(locOff) === 0x07064b50) {
      const z64EocdOffset = Number(tail.readBigUInt64LE(locOff + 8));
      const z64Buf = await fetchRange(finalUrl, z64EocdOffset, z64EocdOffset + 55);
      if (z64Buf.readUInt32LE(0) === 0x06064b50) {
        cdSize = Number(z64Buf.readBigUInt64LE(40));
        cdOffset = Number(z64Buf.readBigUInt64LE(48));
      }
    }
  }

  const cd = await fetchRange(finalUrl, cdOffset, cdOffset + cdSize - 1);
  const entries = [];
  let pos = 0;
  while (pos + 46 <= cd.length && cd.readUInt32LE(pos) === 0x02014b50) {
    const method = cd.readUInt16LE(pos + 10);
    let compSize = cd.readUInt32LE(pos + 20);
    let uncompSize = cd.readUInt32LE(pos + 24);
    const nameLen = cd.readUInt16LE(pos + 28);
    const extraLen = cd.readUInt16LE(pos + 30);
    const commentLen = cd.readUInt16LE(pos + 32);
    let localOff = cd.readUInt32LE(pos + 42);
    const name = cd.subarray(pos + 46, pos + 46 + nameLen).toString("utf8");
    const extra = cd.subarray(pos + 46 + nameLen, pos + 46 + nameLen + extraLen);

    // Parse ZIP64 extra field if needed
    if (compSize === 0xffffffff || uncompSize === 0xffffffff || localOff === 0xffffffff) {
      let ep = 0;
      while (ep + 4 <= extra.length) {
        const hdrId = extra.readUInt16LE(ep);
        const sz = extra.readUInt16LE(ep + 2);
        if (hdrId === 0x0001) {
          let p2 = ep + 4;
          if (uncompSize === 0xffffffff && p2 + 8 <= ep + 4 + sz) { uncompSize = Number(extra.readBigUInt64LE(p2)); p2 += 8; }
          if (compSize === 0xffffffff && p2 + 8 <= ep + 4 + sz) { compSize = Number(extra.readBigUInt64LE(p2)); p2 += 8; }
          if (localOff === 0xffffffff && p2 + 8 <= ep + 4 + sz) { localOff = Number(extra.readBigUInt64LE(p2)); p2 += 8; }
          break;
        }
        ep += 4 + sz;
      }
    }

    entries.push({ name, method, compSize, uncompSize, localOff });
    pos += 46 + nameLen + extraLen + commentLen;
  }
  return { finalUrl, entries };
}

async function extractRemoteZipEntry(finalUrl, entry, destPath) {
  const hdr = await fetchRange(finalUrl, entry.localOff, entry.localOff + 29);
  if (hdr.readUInt32LE(0) !== 0x04034b50) {
    throw new Error(`Invalid local file header for ${entry.name}`);
  }
  const nameLen = hdr.readUInt16LE(26);
  const extraLen = hdr.readUInt16LE(28);
  const dataStart = entry.localOff + 30 + nameLen + extraLen;
  const dataEnd = dataStart + entry.compSize - 1;
  const raw = await fetchRange(finalUrl, dataStart, dataEnd);
  let out;
  if (entry.method === 0) {
    out = raw;
  } else if (entry.method === 8) {
    out = zlib.inflateRawSync(raw);
  } else {
    throw new Error(`Unsupported zip compression method ${entry.method} for ${entry.name}`);
  }
  fs.writeFileSync(destPath, out);
}

function pickStratifiedEars(entries, maxCount) {
  const wavs = entries.filter((e) => {
    const base = path.basename(e.name);
    if (!base.toLowerCase().endsWith(".wav")) return false;
    if (SPEECH_EXCLUDE_RE.test(base)) return false;
    const prefix = base.split("_")[0].toLowerCase();
    return EARS_STYLE_PRIORITY.includes(prefix);
  });

  const groups = new Map();
  for (const e of wavs) {
    const prefix = path.basename(e.name).split("_")[0].toLowerCase();
    if (!groups.has(prefix)) groups.set(prefix, []);
    groups.get(prefix).push(e);
  }
  for (const list of groups.values()) {
    list.sort((a, b) => a.name.localeCompare(b.name));
  }

  // Round-robin across priority styles, guaranteeing regular/freeform/whisper/emo coverage
  const orderedKeys = [
    ...EARS_STYLE_PRIORITY.filter((k) => groups.has(k)),
  ];
  const picked = [];
  let idx = 0;
  while (picked.length < maxCount) {
    let added = false;
    for (const k of orderedKeys) {
      const list = groups.get(k);
      if (idx < list.length) {
        picked.push(list[idx]);
        added = true;
        if (picked.length >= maxCount) break;
      }
    }
    if (!added) break;
    idx++;
  }
  return picked;
}

function convertToWav48k(src, dst, channels = 1, maxSec = 0) {
  const ffArgs = [
    "-y", "-hide_banner", "-loglevel", "error",
    "-i", src,
  ];
  if (maxSec > 0) {
    ffArgs.push("-t", String(maxSec));
  }
  ffArgs.push(
    "-ar", String(FS),
    "-ac", String(channels),
    "-c:a", "pcm_s16le",
    dst,
  );
  runCmd("ffmpeg", ffArgs);
}

function convertMp4StemFilter(inPath, outPath, filterComplex, mapOut) {
  runCmd("ffmpeg", [
    "-y", "-hide_banner", "-loglevel", "error",
    "-i", inPath,
    "-filter_complex", filterComplex,
    "-map", mapOut,
    "-ar", String(FS),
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
    "-ar", String(FS),
    "-ac", "2",
    "-c:a", "pcm_s16le",
    outPath,
  ]);
}

function probeDurationSec(filePath) {
  const out = runCmd("ffprobe", [
    "-v", "error",
    "-show_entries", "format=duration",
    "-of", "default=noprint_wrappers=1:nokey=1",
    filePath,
  ]).trim();
  const v = Number(out);
  return Number.isFinite(v) ? v : 0;
}

function verifyWavFile(filePath, minPeakRms = 0.008) {
  const buf = fs.readFileSync(filePath);
  if (buf.length < 44) return { ok: false, reason: "too_short" };
  if (buf.toString("ascii", 0, 4) !== "RIFF" || buf.toString("ascii", 8, 12) !== "WAVE") {
    return { ok: false, reason: "bad_riff" };
  }
  let off = 12;
  let audioFmt = 0, ch = 0, sr = 0, bps = 0, dataOff = 0, dataLen = 0;
  while (off + 8 <= buf.length) {
    const id = buf.toString("ascii", off, off + 4);
    const sz = buf.readUInt32LE(off + 4);
    if (id === "fmt " && sz >= 16) {
      audioFmt = buf.readUInt16LE(off + 8);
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
  if (!dataOff || audioFmt !== 1 || bps !== 16 || sr !== FS || (ch !== 1 && ch !== 2)) {
    return { ok: false, reason: `bad_fmt(fmt=${audioFmt},sr=${sr},ch=${ch},bps=${bps})` };
  }
  const frames = Math.floor(dataLen / (ch * 2));
  if (frames < 20000) return { ok: false, reason: `too_few_frames(${frames})` };

  // Scan 50 ms windows matching indexRealWav() in train-neural-4stem.mjs
  const winFrames = 2400;
  const stepFrames = 1200;
  let peakRms = 0;
  let clipped = 0;
  for (let s = 0; s + winFrames <= frames; s += stepFrames) {
    let sq = 0;
    const base = dataOff + s * ch * 2;
    if (ch === 1) {
      for (let i = 0; i < winFrames; i++) {
        const iv = buf.readInt16LE(base + i * 2);
        if (iv === 32767 || iv === -32768) clipped++;
        const v = iv / 32768;
        sq += v * v;
      }
    } else {
      for (let i = 0; i < winFrames; i++) {
        const il = buf.readInt16LE(base + i * 4);
        const ir = buf.readInt16LE(base + i * 4 + 2);
        if (il === 32767 || il === -32768 || ir === 32767 || ir === -32768) clipped++;
        const l = il / 32768;
        const r = ir / 32768;
        sq += 0.5 * (l * l + r * r);
      }
    }
    const rms = Math.sqrt(sq / winFrames);
    if (!Number.isFinite(rms)) return { ok: false, reason: "nan_rms" };
    if (rms > peakRms) peakRms = rms;
  }
  if (peakRms < minPeakRms) {
    return { ok: false, reason: `too_quiet(peakRms=${peakRms.toFixed(5)})` };
  }
  return {
    ok: true,
    ch,
    sr,
    bps,
    frames,
    durationSec: frames / sr,
    bytes: buf.length,
    peakRms,
    clippedSamples: clipped,
  };
}

async function fetchEarsStats() {
  try {
    const res = await fetch(EARS_STATS_URL);
    if (!res.ok) return {};
    const all = await res.json();
    const out = {};
    for (const sp of [...EARS_TRAIN, ...EARS_VAL, ...EARS_EXCLUDED]) {
      if (all[sp]) {
        out[sp] = {
          gender: all[sp].gender,
          age: all[sp].age,
          ethnicity: all[sp].ethnicity,
          native_language: all[sp].native_language || all[sp].first_language || null,
        };
      }
    }
    return out;
  } catch {
    return {};
  }
}

async function prepareEars(cinemaExcl) {
  console.log("\n=== 1/3 EARS 48 kHz Studio Speech (HTTP Range selective extraction) ===");
  const speakerMeta = await fetchEarsStats();
  const plan = [
    ...EARS_TRAIN.map((id) => ({ id, split: "train", maxFiles: EARS_TRAIN_MAX_FILES })),
    ...EARS_VAL.map((id) => ({ id, split: "val", maxFiles: EARS_VAL_MAX_FILES })),
  ];

  // Double-check strict exclusion before downloading a single byte
  for (const sp of plan) {
    if (cinemaExcl.speakers.has(sp.id) || EARS_EXCLUDED.has(sp.id)) {
      throw new Error(`REFUSED: speaker ${sp.id} is held out in cinema corpus!`);
    }
  }

  const tmpDir = path.join(RAW_DIR, "ears_tmp");
  ensureDir(tmpDir);
  const styleCounts = { train: {}, val: {} };

  for (const sp of plan) {
    const destDir = path.join(OUT_DIR, sp.split, "voice");
    ensureDir(destDir);
    const existing = fs.readdirSync(destDir).filter((f) => f.startsWith(`${sp.id}__`) && f.endsWith(".wav"));
    if (existing.length >= sp.maxFiles - 4) {
      console.log(`  [skip] ${sp.id} (${sp.split}): already has ${existing.length} wavs`);
      continue;
    }
    const url = `${EARS_BASE}/${sp.id}.zip`;
    console.log(`  [${sp.id}/${sp.split}] reading remote zip central directory...`);
    const { finalUrl, entries } = await listRemoteZipEntries(url);
    const candidates = pickStratifiedEars(entries, sp.maxFiles + 8); // extra margin for quiet/short skips
    let kept = 0;
    let dlBytes = 0;
    for (const entry of candidates) {
      if (kept >= sp.maxFiles) break;
      const base = path.basename(entry.name);
      const style = base.split("_")[0].toLowerCase();
      const outName = `${sp.id}__${safeName(base)}`;
      const outPath = path.join(destDir, outName);
      if (fs.existsSync(outPath)) {
        const chk = verifyWavFile(outPath);
        if (chk.ok) {
          kept++;
          styleCounts[sp.split][style] = (styleCounts[sp.split][style] || 0) + 1;
          continue;
        }
        fs.rmSync(outPath, { force: true });
      }
      const rawPath = path.join(tmpDir, `${sp.id}_${safeName(base)}`);
      await extractRemoteZipEntry(finalUrl, entry, rawPath);
      dlBytes += entry.compSize;

      // For long recordings (e.g. freeform_speech_01 ~180s), take a mid-active 10s slice
      const dur = probeDurationSec(rawPath);
      const ffArgs = ["-y", "-hide_banner", "-loglevel", "error"];
      if (dur > EARS_MAX_CLIP_SEC + 4) {
        ffArgs.push("-ss", "2", "-i", rawPath, "-t", String(EARS_MAX_CLIP_SEC));
      } else {
        ffArgs.push("-i", rawPath, "-t", String(EARS_MAX_CLIP_SEC));
      }
      ffArgs.push("-ar", String(FS), "-ac", "1", "-c:a", "pcm_s16le", outPath);
      runCmd("ffmpeg", ffArgs);
      fs.rmSync(rawPath, { force: true });

      const chk = verifyWavFile(outPath);
      if (!chk.ok) {
        fs.rmSync(outPath, { force: true });
        continue;
      }
      kept++;
      styleCounts[sp.split][style] = (styleCounts[sp.split][style] || 0) + 1;
    }
    const meta = speakerMeta[sp.id] ? ` (${speakerMeta[sp.id].gender}, ${speakerMeta[sp.id].age})` : "";
    console.log(`  [${sp.id}/${sp.split}]${meta}: kept ${kept} clips (downloaded ${(dlBytes / 1048576).toFixed(1)} MB)`);
  }
  fs.rmSync(tmpDir, { recursive: true, force: true });
  return { speakerMeta, styleCounts };
}

function prepareEsc50(cinemaExcl) {
  console.log("\n=== 2/3 ESC-50 (train: folds 1-2, val: fold 3; EXCLUDED: folds 4 & 5) ===");
  const zipPath = path.join(RAW_DIR, "esc50.zip");
  const extractDir = path.join(RAW_DIR, "esc50");
  const csvPath = path.join(extractDir, "ESC-50-master", "meta", "esc50.csv");
  if (!fs.existsSync(csvPath)) {
    downloadFile(ESC50_URL, zipPath);
    ensureDir(extractDir);
    runCmd("unzip", [
      "-q", "-o", zipPath,
      "ESC-50-master/meta/esc50.csv",
      "ESC-50-master/audio/1-*.wav",
      "ESC-50-master/audio/2-*.wav",
      "ESC-50-master/audio/3-*.wav",
      "-d", extractDir,
    ]);
  }
  const lines = fs.readFileSync(csvPath, "utf8").trim().split(/\r?\n/);
  const hdr = lines[0].split(",");
  const fnIdx = hdr.indexOf("filename");
  const foldIdx = hdr.indexOf("fold");
  const catIdx = hdr.indexOf("category");

  const stats = {
    sfx: { train: 0, val: 0, skippedQuiet: 0 },
    ambience: { train: 0, val: 0, skippedQuiet: 0 },
  };
  for (let i = 1; i < lines.length; i++) {
    const cols = lines[i].split(",");
    if (cols.length < 4) continue;
    const filename = cols[fnIdx];
    const fold = Number(cols[foldIdx]);
    const cat = cols[catIdx];
    if (ESC_EXCLUDED_FOLDS.has(fold) || cinemaExcl.escFolds.has(fold)) continue;
    if (cinemaExcl.escFiles.has(filename)) {
      throw new Error(`REFUSED: ESC-50 file ${filename} is in cinema corpus!`);
    }
    const isSfx = SFX_CLASSES.has(cat);
    const isAmb = AMB_CLASSES.has(cat);
    if (!isSfx && !isAmb) continue;

    let split = null;
    if (ESC_TRAIN_FOLDS.has(fold)) split = "train";
    else if (ESC_VAL_FOLDS.has(fold)) split = "val";
    else continue;

    const stem = isSfx ? "sfx" : "ambience";
    const destDir = path.join(OUT_DIR, split, stem);
    ensureDir(destDir);
    const src = path.join(extractDir, "ESC-50-master", "audio", filename);
    if (!fs.existsSync(src)) continue;
    const outPath = path.join(destDir, `${cat}__${filename.replace(/\.wav$/i, "")}.wav`);
    if (!fs.existsSync(outPath)) {
      convertToWav48k(src, outPath, 1);
    }
    const chk = verifyWavFile(outPath);
    if (!chk.ok) {
      fs.rmSync(outPath, { force: true });
      stats[stem].skippedQuiet++;
      continue;
    }
    stats[stem][split]++;
  }
  console.log(
    `  ESC-50: sfx(train=${stats.sfx.train}, val=${stats.sfx.val}, skip=${stats.sfx.skippedQuiet}), ` +
    `ambience(train=${stats.ambience.train}, val=${stats.ambience.val}, skip=${stats.ambience.skippedQuiet})`
  );
  if (!KEEP_RAW) fs.rmSync(extractDir, { recursive: true, force: true });
  return stats;
}

function selectEvenly(sortedArr, count) {
  if (count >= sortedArr.length) return sortedArr.slice();
  const out = [];
  for (let i = 0; i < count; i++) {
    const idx = Math.floor((i * (sortedArr.length - 1)) / Math.max(1, count - 1));
    out.push(sortedArr[idx]);
  }
  return out;
}

function prepareMusdb7(cinemaExcl) {
  console.log("\n=== 3/3 MUSDB18-7-STEMS (STRICTLY train/ split ONLY; ALL test/ tracks excluded) ===");
  const zipPath = path.join(RAW_DIR, "musdb7.zip");
  const extractDir = path.join(RAW_DIR, "musdb7");
  downloadFile(MUSDB7_URL, zipPath);

  const listing = runCmd("unzip", ["-Z1", zipPath])
    .split(/\r?\n/)
    .filter((f) => f.endsWith(".stem.mp4"))
    .sort();
  const trainEntries = listing.filter((f) => f.startsWith("train/"));
  const testEntries = listing.filter((f) => f.startsWith("test/"));
  const testTrackNames = new Set(
    testEntries.map((f) => safeName(path.basename(f, ".stem.mp4").replace(/[^a-zA-Z0-9]+/g, "_")))
  );
  console.log(`  MUSDB18-7 archive: ${trainEntries.length} train tracks, ${testEntries.length} test tracks (ALL test excluded)`);

  const totalWant = MUSDB_TRAIN_COUNT + MUSDB_VAL_COUNT;
  const selected = selectEvenly(trainEntries, totalWant);
  // Spread val tracks evenly (every 5th track) so both splits cover alphabetical artists
  const valPickIdx = new Set([4, 9, 14, 19, 24]);
  const trainPicked = [];
  const valPicked = [];
  for (let i = 0; i < selected.length; i++) {
    const rel = selected[i];
    const baseKey = path.basename(rel, ".stem.mp4").replace(/[^a-zA-Z0-9]+/g, "_").replace(/^_|_$/g, "");
    if (cinemaExcl.musicTracks.has(baseKey) || testTrackNames.has(safeName(baseKey))) {
      throw new Error(`REFUSED: MUSDB track ${rel} overlaps test/cinema split!`);
    }
    if (valPickIdx.has(i)) valPicked.push(rel);
    else trainPicked.push(rel);
  }

  ensureDir(extractDir);
  runCmd("unzip", ["-q", "-o", zipPath, ...selected, "-d", extractDir]);

  const decodeTrack = (rel, split) => {
    const mp4 = path.join(extractDir, rel);
    const musicDir = path.join(OUT_DIR, split, "music");
    const sfxDir = path.join(OUT_DIR, split, "sfx");
    ensureDir(musicDir);
    ensureDir(sfxDir);
    const base = safeName(path.basename(rel, ".stem.mp4"));

    const outFull = path.join(musicDir, `musdb_full_inst__${base}.wav`);
    const outHarm = path.join(musicDir, `musdb_harm_bed__${base}.wav`);
    const outBass = path.join(musicDir, `musdb_bass__${base}.wav`);
    const outDrums = path.join(sfxDir, `musdb_drums__${base}.wav`);

    if (!fs.existsSync(outFull)) {
      convertMp4StemFilter(mp4, outFull, "[0:a:1][0:a:2][0:a:3]amix=inputs=3:duration=first:normalize=0[out]", "[out]");
    }
    if (!fs.existsSync(outHarm)) {
      convertMp4StemFilter(mp4, outHarm, "[0:a:2][0:a:3]amix=inputs=2:duration=first:normalize=0[out]", "[out]");
    }
    if (!fs.existsSync(outBass)) {
      convertMp4SingleStream(mp4, outBass, "0:a:2");
    }
    if (!fs.existsSync(outDrums)) {
      convertMp4SingleStream(mp4, outDrums, "0:a:1");
    }

    // Remove quiet/empty isolated stems (e.g. an acoustic track with silent bass/drums)
    for (const p of [outFull, outHarm, outBass, outDrums]) {
      const chk = verifyWavFile(p);
      if (!chk.ok) {
        console.log(`    [drop] ${path.basename(p)}: ${chk.reason}`);
        fs.rmSync(p, { force: true });
      }
    }
  };

  for (const rel of trainPicked) decodeTrack(rel, "train");
  for (const rel of valPicked) decodeTrack(rel, "val");

  if (!KEEP_RAW) fs.rmSync(extractDir, { recursive: true, force: true });
  console.log(`  MUSDB18-7 decoded: train=${trainPicked.length} tracks, val=${valPicked.length} tracks (4 stems each)`);
  return {
    trainTracks: trainPicked,
    valTracks: valPicked,
    excludedTestTrackCount: testEntries.length,
    excludedTestTracks: testEntries,
  };
}

function auditCorpusAndWriteManifest(cinemaExcl, earsInfo, escInfo, musdbInfo) {
  console.log(`\n=== Verifying Corpus & Overlap Guarantees (${OUT_DIR}) ===`);
  const splits = { train: {}, val: {} };
  const usedSpeakers = { train: new Set(), val: new Set() };
  const usedEscOrig = { train: new Set(), val: new Set() };
  const usedEscFolds = { train: new Set(), val: new Set() };
  const usedMusdbKeys = { train: new Set(), val: new Set() };

  let grandBytes = 0;
  let grandFiles = 0;
  let grandSec = 0;

  for (const split of ["train", "val"]) {
    for (const stem of ["voice", "sfx", "music", "ambience"]) {
      const dir = path.join(OUT_DIR, split, stem);
      const files = fs.existsSync(dir) ? fs.readdirSync(dir).filter((f) => f.endsWith(".wav")).sort() : [];
      let totalSec = 0;
      let totalBytes = 0;
      let channelsSet = new Set();
      let failed = 0;
      const prefixCounts = {};

      for (const f of files) {
        const full = path.join(dir, f);
        const chk = verifyWavFile(full);
        if (!chk.ok) {
          failed++;
          throw new Error(`Verification failed for ${split}/${stem}/${f}: ${chk.reason}`);
        }
        totalSec += chk.durationSec;
        totalBytes += chk.bytes;
        channelsSet.add(chk.ch);
        const prefix = f.includes("__") ? f.split("__")[0] : "default";
        prefixCounts[prefix] = (prefixCounts[prefix] || 0) + 1;

        if (stem === "voice") {
          usedSpeakers[split].add(prefix);
        } else if (stem === "ambience" || (stem === "sfx" && !f.startsWith("musdb_drums__"))) {
          const origBase = `${f.split("__").slice(1).join("__").replace(/\.wav$/i, "")}.wav`;
          const fold = Number(origBase.split("-")[0]);
          usedEscOrig[split].add(origBase);
          usedEscFolds[split].add(fold);
        } else {
          const key = f.split("__").slice(1).join("__").replace(/\.wav$/i, "").replace(/[^a-zA-Z0-9]+/g, "_").replace(/^_|_$/g, "");
          usedMusdbKeys[split].add(key);
        }
      }

      grandBytes += totalBytes;
      grandFiles += files.length;
      grandSec += totalSec;

      splits[split][stem] = {
        files: files.length,
        durationSec: Number(totalSec.toFixed(2)),
        durationMin: Number((totalSec / 60).toFixed(2)),
        sizeMB: Number((totalBytes / 1048576).toFixed(2)),
        channels: Array.from(channelsSet).sort(),
        verifiedOk: files.length - failed,
        prefixCounts,
      };
      console.log(
        `  ${split.padEnd(5)} / ${stem.padEnd(8)} : ${String(files.length).padStart(4)} files | ` +
        `${(totalSec / 60).toFixed(2).padStart(6)} min (${totalSec.toFixed(1).padStart(6)} s) | ` +
        `${(totalBytes / 1048576).toFixed(1).padStart(6)} MB | ch=${Array.from(channelsSet).join(",")}`
      );
    }
  }

  // Strict overlap assertions
  const allUsedSpk = new Set([...usedSpeakers.train, ...usedSpeakers.val]);
  const cinemaSpkOverlap = [...allUsedSpk].filter((s) => cinemaExcl.speakers.has(s) || EARS_EXCLUDED.has(s));
  const splitSpkOverlap = [...usedSpeakers.train].filter((s) => usedSpeakers.val.has(s));

  const allUsedEsc = new Set([...usedEscOrig.train, ...usedEscOrig.val]);
  const cinemaEscOverlap = [...allUsedEsc].filter((f) => cinemaExcl.escFiles.has(f));
  const allUsedEscFolds = [...new Set([...usedEscFolds.train, ...usedEscFolds.val])].sort();
  const forbiddenEscFolds = allUsedEscFolds.filter((fd) => ESC_EXCLUDED_FOLDS.has(fd) || cinemaExcl.escFolds.has(fd));
  const splitEscFoldOverlap = [...usedEscFolds.train].filter((fd) => usedEscFolds.val.has(fd));

  const testMusdbKeys = new Set(
    musdbInfo.excludedTestTracks.map((r) => path.basename(r, ".stem.mp4").replace(/[^a-zA-Z0-9]+/g, "_").replace(/^_|_$/g, ""))
  );
  const allUsedMusdb = new Set([...usedMusdbKeys.train, ...usedMusdbKeys.val]);
  const cinemaMusdbOverlap = [...allUsedMusdb].filter((k) => cinemaExcl.musicTracks.has(k));
  const testMusdbOverlap = [...allUsedMusdb].filter((k) => testMusdbKeys.has(k));
  const splitMusdbOverlap = [...usedMusdbKeys.train].filter((k) => usedMusdbKeys.val.has(k));

  const assertions = {
    voiceZeroCinemaOverlap: cinemaSpkOverlap.length === 0,
    voiceNoP003P008: !allUsedSpk.has("p003") && !allUsedSpk.has("p008"),
    voiceTrainValDisjoint: splitSpkOverlap.length === 0,
    esc50ZeroCinemaOverlap: cinemaEscOverlap.length === 0,
    esc50NoFold4: !allUsedEscFolds.includes(4),
    esc50NoFold5: !allUsedEscFolds.includes(5),
    esc50TrainValFoldDisjoint: splitEscFoldOverlap.length === 0,
    musdbZeroCinemaOverlap: cinemaMusdbOverlap.length === 0,
    musdbZeroTestSplitOverlap: testMusdbOverlap.length === 0,
    musdbTrainValDisjoint: splitMusdbOverlap.length === 0,
  };

  for (const [k, v] of Object.entries(assertions)) {
    if (!v) {
      throw new Error(`DISJOINTNESS ASSERTION FAILED: ${k}`);
    }
  }

  const manifest = {
    createdAt: new Date().toISOString(),
    corpusDir: OUT_DIR,
    cinemaManifestChecked: CINEMA_MANIFEST_PATH,
    audioFormat: { sampleRate: FS, codec: "pcm_s16le", bitDepth: 16 },
    totals: {
      files: grandFiles,
      durationSec: Number(grandSec.toFixed(2)),
      durationMin: Number((grandSec / 60).toFixed(2)),
      sizeMB: Number((grandBytes / 1048576).toFixed(2)),
    },
    sources: {
      voice: {
        dataset: "EARS 48 kHz studio speech (facebookresearch/ears_dataset)",
        trainSpeakers: EARS_TRAIN,
        valSpeakers: EARS_VAL,
        excludedSpeakers: Array.from(EARS_EXCLUDED).sort(),
        maxFilesPerSpeaker: { train: EARS_TRAIN_MAX_FILES, val: EARS_VAL_MAX_FILES },
        maxClipSec: EARS_MAX_CLIP_SEC,
        speakerDemographics: earsInfo.speakerMeta,
        styleCounts: earsInfo.styleCounts,
      },
      sfxAndAmbience: {
        dataset: "ESC-50 (karolpiczak/ESC-50)",
        trainFolds: Array.from(ESC_TRAIN_FOLDS).sort(),
        valFolds: Array.from(ESC_VAL_FOLDS).sort(),
        excludedFolds: Array.from(ESC_EXCLUDED_FOLDS).sort(),
        note: "Actual /tmp/aura_cinema_corpus/manifest.json contains 45 ESC-50 clips ALL from fold 4 (4-*.wav), so both fold 4 AND fold 5 are strictly excluded.",
        sfxClasses: Array.from(SFX_CLASSES).sort(),
        ambienceClasses: Array.from(AMB_CLASSES).sort(),
        decodeStats: escInfo,
      },
      musicAndDrums: {
        dataset: "MUSDB18-7-STEMS v0.4.0 (sigsep/sigsep-mus-db)",
        note: "Only train/ split tracks used; all 50 test/ tracks strictly excluded. Stems match train-neural-4stem.mjs prefixes: musdb_full_inst__, musdb_harm_bed__, musdb_bass__ (in music/), musdb_drums__ (in sfx/).",
        trainTracks: musdbInfo.trainTracks,
        valTracks: musdbInfo.valTracks,
        excludedTestTrackCount: musdbInfo.excludedTestTrackCount,
      },
    },
    splits,
    overlapCheck: {
      status: "PASS_ZERO_OVERLAP",
      cinemaHeldOut: {
        voiceSpeakers: Array.from(cinemaExcl.speakers).sort(),
        esc50FoldsPresent: Array.from(cinemaExcl.escFolds).sort(),
        esc50FileCount: cinemaExcl.escFiles.size,
        musicTracks: Array.from(cinemaExcl.musicTracks).sort(),
      },
      usedInV4Train: {
        voiceTrain: Array.from(usedSpeakers.train).sort(),
        voiceVal: Array.from(usedSpeakers.val).sort(),
        esc50FoldsTrain: Array.from(usedEscFolds.train).sort(),
        esc50FoldsVal: Array.from(usedEscFolds.val).sort(),
        musdbTrainCount: usedMusdbKeys.train.size,
        musdbValCount: usedMusdbKeys.val.size,
      },
      intersections: {
        cinemaVoiceOverlap: cinemaSpkOverlap,
        cinemaEsc50Overlap: cinemaEscOverlap,
        forbiddenEsc50Folds: forbiddenEscFolds,
        cinemaMusdbOverlap: cinemaMusdbOverlap,
        musdbTestOverlap: testMusdbOverlap,
      },
      assertions,
    },
  };

  const manifestPath = path.join(OUT_DIR, "manifest.json");
  fs.writeFileSync(manifestPath, JSON.stringify(manifest, null, 2));
  console.log(`\n  TOTAL: ${grandFiles} files | ${(grandSec / 60).toFixed(2)} min | ${(grandBytes / 1048576).toFixed(1)} MB`);
  console.log(`  Overlap check: PASS_ZERO_OVERLAP (all 10 assertions true)`);
  console.log(`  Saved manifest: ${manifestPath}`);
}

async function main() {
  ensureDir(RAW_DIR);
  for (const split of ["train", "val"]) {
    for (const stem of ["voice", "sfx", "music", "ambience"]) {
      ensureDir(path.join(OUT_DIR, split, stem));
    }
  }
  const cinemaExcl = parseCinemaExclusions();
  console.log(
    `Loaded cinema exclusions from ${CINEMA_MANIFEST_PATH}: ` +
    `speakers=[${[...cinemaExcl.speakers].sort().join(",")}], ` +
    `esc50Folds=[${[...cinemaExcl.escFolds].sort().join(",")}] (${cinemaExcl.escFiles.size} files), ` +
    `music=${cinemaExcl.musicTracks.size} tracks`
  );

  const earsInfo = await prepareEars(cinemaExcl);
  const escInfo = prepareEsc50(cinemaExcl);
  const musdbInfo = prepareMusdb7(cinemaExcl);

  if (!KEEP_RAW) {
    fs.rmSync(RAW_DIR, { recursive: true, force: true });
  }
  auditCorpusAndWriteManifest(cinemaExcl, earsInfo, escInfo, musdbInfo);
}

main().catch((err) => {
  console.error("ERROR:", err.message);
  process.exit(1);
});
