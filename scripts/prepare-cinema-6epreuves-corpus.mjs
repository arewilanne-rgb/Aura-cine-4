#!/usr/bin/env node
/**
 * prepare-cinema-6epreuves-corpus.mjs
 *
 * Extracts a compact, strictly held-out 48 kHz studio validation corpus into
 * /tmp/aura_cinema_corpus/wav/ (outside Git) for the 6-criteria cinema benchmark:
 *   - EARS 48 kHz Studio Speech (unseen speakers p003 & p008: whisper, emo, regular, freeform, loud)
 *   - ESC-50 (fold 5 validation, resampled to 48 kHz mono/stereo via ffmpeg)
 *   - MUSDB18-7-STEMS (test split instrumental stems, no vocals, resampled to 48 kHz stereo)
 */

import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const CORPUS_DIR = process.argv[2] || "/tmp/aura_cinema_corpus";
const RAW_DIR = path.join(CORPUS_DIR, "raw");
const WAV_DIR = path.join(CORPUS_DIR, "wav");

const ESC_CATS = new Set([
  "rain", "wind", "thunderstorm", "fireworks", "footsteps",
  "door_wood_creaks", "car_horn", "siren", "helicopter", "engine",
  "applause", "crickets", "chirping_birds", "glass_breaking",
  "water_drops", "can_opening",
]);

function ensureDir(d) {
  fs.mkdirSync(d, { recursive: true });
}

function run(cmd, args) {
  const res = spawnSync(cmd, args, { encoding: "utf8", maxBuffer: 64 * 1024 * 1024 });
  if (res.status !== 0) {
    throw new Error(`${cmd} ${args.join(" ")} failed:\n${res.stderr || res.stdout}`);
  }
  return res.stdout || "";
}

function toWav48k(src, dst, ch = 1) {
  if (fs.existsSync(dst) && fs.statSync(dst).size > 1000) return;
  run("ffmpeg", [
    "-y", "-hide_banner", "-loglevel", "error",
    "-i", src,
    "-ar", "48000",
    "-ac", String(ch),
    "-c:a", "pcm_s16le",
    dst,
  ]);
}

function extractEarsSpeaker(spkId, manifest) {
  const zipPath = path.join(RAW_DIR, `${spkId}.zip`);
  if (!fs.existsSync(zipPath)) {
    throw new Error(`Missing ${zipPath}`);
  }
  const listing = run("unzip", ["-Z1", zipPath])
    .split(/\r?\n/)
    .filter((f) => f.toLowerCase().endsWith(".wav"));
  const prefixes = ["whisper_", "emo_", "regular_", "freeform_", "loud_"];
  const picked = [];
  for (const pre of prefixes) {
    const matches = listing
      .filter((f) => path.basename(f).toLowerCase().startsWith(pre) && !/(sing|laugh|cough|cry|scream)/i.test(f))
      .sort();
    // Pick up to 2 takes per category for rich voice variety
    picked.push(...matches.slice(0, pre === "emo_" || pre === "whisper_" ? 3 : 2));
  }
  const tmpSub = path.join(RAW_DIR, `ears_${spkId}`);
  const outSub = path.join(WAV_DIR, "voice", spkId);
  ensureDir(tmpSub);
  ensureDir(outSub);
  run("unzip", ["-q", "-o", zipPath, ...picked, "-d", tmpSub]);
  manifest.voice[spkId] = {};
  for (const rel of picked) {
    const src = path.join(tmpSub, rel);
    if (!fs.existsSync(src)) continue;
    const base = path.basename(rel);
    const dst = path.join(outSub, base);
    toWav48k(src, dst, 1);
    const cat = base.split("_")[0].toLowerCase();
    if (!manifest.voice[spkId][cat]) manifest.voice[spkId][cat] = [];
    manifest.voice[spkId][cat].push(path.relative(CORPUS_DIR, dst));
  }
  fs.rmSync(tmpSub, { recursive: true, force: true });
  console.log(`  EARS ${spkId}: extracted ${picked.length} studio takes`);
}

function extractEsc50(manifest) {
  const zipPath = path.join(RAW_DIR, "esc50.zip");
  const extractDir = path.join(RAW_DIR, "esc50");
  ensureDir(extractDir);
  if (!fs.existsSync(path.join(extractDir, "ESC-50-master", "meta", "esc50.csv"))) {
    run("unzip", ["-q", "-o", zipPath, "ESC-50-master/meta/esc50.csv", "ESC-50-master/audio/5-*.wav", "ESC-50-master/audio/4-*.wav", "-d", extractDir]);
  }
  const csv = fs.readFileSync(path.join(extractDir, "ESC-50-master", "meta", "esc50.csv"), "utf8").trim().split(/\r?\n/);
  const hdr = csv[0].split(",");
  const fnIdx = hdr.indexOf("filename");
  const foldIdx = hdr.indexOf("fold");
  const catIdx = hdr.indexOf("category");
  const counts = {};
  for (let i = 1; i < csv.length; i++) {
    const cols = csv[i].split(",");
    const fn = cols[fnIdx];
    const fold = Number(cols[foldIdx]);
    const cat = cols[catIdx];
    if (!ESC_CATS.has(cat)) continue;
    if (fold !== 5 && fold !== 4) continue;
    // Prefer fold 5 (strict validation), allow fold 4 as second layer for long continuous textures
    counts[cat] = (counts[cat] || 0);
    if (counts[cat] >= 3) continue;
    const src = path.join(extractDir, "ESC-50-master", "audio", fn);
    if (!fs.existsSync(src)) continue;
    const outSub = path.join(WAV_DIR, "esc50", cat);
    ensureDir(outSub);
    const dst = path.join(outSub, fn);
    toWav48k(src, dst, 1);
    if (!manifest.esc50[cat]) manifest.esc50[cat] = [];
    manifest.esc50[cat].push(path.relative(CORPUS_DIR, dst));
    counts[cat]++;
  }
  fs.rmSync(extractDir, { recursive: true, force: true });
  console.log(`  ESC-50: extracted ${Object.values(counts).reduce((a, b) => a + b, 0)} clips across ${Object.keys(counts).length} categories`);
}

function extractMusdb(manifest) {
  const zipPath = path.join(RAW_DIR, "musdb7.zip");
  const extractDir = path.join(RAW_DIR, "musdb");
  ensureDir(extractDir);
  const picks = [
    "test/The Mountaineering Club - Mallory.stem.mp4",
    "test/Ben Carrigan - We'll Talk About It All Tonight.stem.mp4",
    "test/Nerve 9 - Pray For The Rain.stem.mp4",
    "test/Carlos Gonzalez - A Place For Us.stem.mp4",
    "test/The Sunshine Garcia Band - For I Am The Moon.stem.mp4",
  ];
  run("unzip", ["-q", "-o", zipPath, ...picks, "-d", extractDir]);
  const outSub = path.join(WAV_DIR, "music");
  ensureDir(outSub);
  for (const rel of picks) {
    const src = path.join(extractDir, rel);
    if (!fs.existsSync(src)) continue;
    const safe = path.basename(rel, ".stem.mp4").replace(/[^a-zA-Z0-9]+/g, "_").replace(/^_|_$/g, "");
    const dst = path.join(outSub, `${safe}__inst.wav`);
    if (!fs.existsSync(dst)) {
      run("ffmpeg", [
        "-y", "-hide_banner", "-loglevel", "error",
        "-i", src,
        "-filter_complex", "[0:a:1][0:a:2][0:a:3]amix=inputs=3:duration=first:normalize=0[out]",
        "-map", "[out]",
        "-ar", "48000",
        "-ac", "2",
        "-c:a", "pcm_s16le",
        dst,
      ]);
    }
    manifest.music.push(path.relative(CORPUS_DIR, dst));
  }
  fs.rmSync(extractDir, { recursive: true, force: true });
  console.log(`  MUSDB18-7: extracted ${manifest.music.length} stereo instrumental tracks`);
}

ensureDir(WAV_DIR);
const manifest = { sampleRate: 48000, voice: {}, esc50: {}, music: [] };
extractEarsSpeaker("p003", manifest);
extractEarsSpeaker("p008", manifest);
extractEsc50(manifest);
extractMusdb(manifest);
fs.writeFileSync(path.join(CORPUS_DIR, "manifest.json"), JSON.stringify(manifest, null, 2));
console.log(`Saved manifest: ${path.join(CORPUS_DIR, "manifest.json")}`);
