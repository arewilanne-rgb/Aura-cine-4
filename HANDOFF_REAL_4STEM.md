# Handoff — Real-Audio Dual-Resolution Training of `AuraStemNet` (`v2.0.0-real`)

> **Date**: 2026-12-21  
> **Base commit**: `aa4e11c` (`origin/main`, Option B « Cinéma Organique Ultime »)  
> **Goal**: Re-train `AuraStemNet` (causal INT8 4-stem separator: Voice, SFX, Orchestra/Music, Ambience) on real recordings while keeping the exact same architecture (`56 -> 32 tanh -> GRU(32) -> 64`, 9,984 INT8 weights + 192 INT16 biases, ONNX IR v9 / Opset 15 QDQ = 13,367 bytes, +0 ms latency, zero `V66`/`CURRENT` drift).

## 1. What Is Already Done & Committed Here

1. **Real-audio corpus builder** — `scripts/prepare-real-4stem-data.mjs`
   - Downloads & decodes 48 kHz PCM16 WAVs into `/tmp/aura_real_data` (kept outside git) with strict speaker / fold / track / chorale isolation between `train` and `val`:
     - **Voice (EARS 48 kHz studio speech)**: train `p001, p002, p004` (159 files) / val `p003, p008` (80 files).
     - **SFX (ESC-50 impact/action/foley)**: train folds 1–4 (512 files) / val fold 5 (128 files).
     - **Music (MUSDB18-7 instrumental + Bach10 chorales)**: train `train/` + chorales `01..08` (503 files: 282 main, 93 bass, 128 solo) / val `test/` + chorales `09..10` (232 files: 150 main, 50 bass, 32 solo).
     - **Ambience (ESC-50 13 continuous/crowd classes, decorrelated stereo L/R pairs)**: train folds 1–4 (412 files) / val fold 5 (104 files).
   - Fixes the Bach10 regex to match basename `^(0[1-9]|10)-` (so parent folder `"Bach10"` never routes all files to `val`).

2. **Hybrid real-audio + dual-resolution STFT trainer** — `scripts/train-neural-4stem.mjs`
   - Streaming WAV indexer & cinema spatializer (`--real-data <dir>`, `--eval-json <path>`, `--resume-json <path>`, `--epochs <N>`, `--lr <float>`).
   - **69% real / 31% acoustic anchor** hybrid curriculum (1,080 real + 480 anchor sequences/epoch).
   - **Dual-resolution STFT training**: alternates `STFT_512` (512/256, matches WebView Worklet) and `STFT_1024` (1024/512, matches Android Kotlin `StftDialogueAnalyzer` @ 48 kHz).
   - Adds `isPureSfx` (`sfxVar = 5` cinema sub-drop+crack at 0.40), `isPureMusic` (`musVar = 8` mono bass at 0.28), `isPureBassPair` (32% of `Voice+Music` pairs), `absHallW = 0.78`, `stemRecallW = [1.48, 1.24, 1.05, 0.82]`.

3. **Two real DSP parity bugs found & fixed**
   - `app/src/main/java/com/example/player/dsp/SidePlane.kt` (line 201): gated `neuralMusicPure` by `maxOf(frame.stemVoice, vocGate)` (matching `Spatial.kt:871` and `03-worklet-immersion.js`). Previously, loud music during active dialogue could relax its own Bark ducking cradle once the real-trained model accurately detected `stemMusic`. `HeritageParityTest` now passes 100%.
   - `app/src/main/java/com/example/player/dsp/StftDialogueAnalyzer.kt` (lines 397, 473, 726): added instantaneous `nsSubE` (`fHz < 165.0`) and used `nsSubE / nsTotE` for `nsSubRatio` instead of time-smoothed `eSubLow / nsTotE` (exact parity with `03-worklet-immersion.js:732` and `train-neural-4stem.mjs`).

4. **Synchronized exported weights (all 4 targets updated from latest 16-epoch dual-res run)**
   - `app/src/main/assets/aura/aura_stem4_int8.onnx` (13,367 bytes)
   - `app/src/main/assets/aura/aura_stem4_int8.json` (13,312 b64 chars)
   - `app/src/main/java/com/example/player/dsp/AuraStemNetWeights.kt`
   - `app/src/main/assets/aura/03-worklet-immersion.js` (`NEURAL4STEM_MODEL`)

## 2. Measured Metrics (BEFORE `v1.0.0` Synthetic vs AFTER `v2.0.0-real` Dual-Res)

| Metric | BEFORE (`v1.0.0` synth, 512) | AFTER (`v2.0.0-real` dual-res 512+1024) | Delta |
|---|---:|---:|---:|
| **Real-Val (320 unseen mixes) Acc** | `43.4%` `[V:57% X:25% M:37% A:63%]` | **`68.08%`** `[V:59.6% X:74.0% M:63.2% A:78.7%]` | **+24.7 pts** (`SFX +49 pts!`, `Music +26 pts!`) |
| **Real-Val MAE** | `0.2750` | **`0.18268`** | **-33.6%** |
| **Real-Val densePostMAE** | `0.2212` | **`0.14650`** | **-33.8%** |
| **Real-Val dense bias `[V,X,M,A]`** | `[+0.11, -0.15, -0.04, +0.08]` | **`[-0.003, +0.015, -0.041, +0.030]`** | balanced |
| **Synth-Val INT8 Acc** | `94.7%` | **`90.71%`** | dual-res |
| **INT8 vs FP32 `deltaMAE`** | — | **`-0.00022` (real) / `-0.00027` (synth)** | negligible |

## 3. Exact Verification Status (Current Working Tree)

- `node scripts/dsp-impact-report.mjs --strict`: **16/16 PASS, 0 WARN, 0 FAIL**, `V66` invariant `0.00e+0`, `CURRENT` invariant `0.00e+0`.
- `node scripts/bench-neural-4stem.mjs --assert`: **20/21 PASS**
  - Highlights: `Pure Voice=0.804`, `Pure SFX=0.708 (M=0.122)`, `Pure Music=0.990`, `Pure Amb=0.991`, `Centered Cello V=0.030/M=0.977`, `4-Stem Battle MAE=0.048`, `16a Pure Sub/Bass=0.01/0.00/1.00/0.00`, `16b Voice+Bass MAE=0.019`, `16e 4-Stem+Bass MAE=0.052`, `CPU=30.4% RT`.
  - **Only 1 miss**: `[FAIL] 16d. Voice + SFX + Music` — `MAE=0.053`, `GT=0.14/0.17/0.70/0.00`, `PR=0.09/0.18/0.85/0.00` (`PR[0]=0.09` vs threshold `> 0.12`, i.e., **0.03 short**; `Amb=0.00` is clean).
- `./gradlew :app:testDebugUnitTest --console=plain`: **118/119 PASS**
  - `HeritageParityTest`, `AuraDspImpactReportTest`, `Pure Sub/Bass` all **PASS**.
  - **Only 1 miss**: `NeuralStemSeparatorTest.kt:705` (`Voice+Bass+Music`) — `MAE=0.0217 (< 0.07!)`, `GT=[0.094, 0.000, 0.906, 0.000]`, `PR=[0.086, 0.012, 0.891, 0.0513]` (`prVbm[3]=0.0513` vs `< 0.05`, i.e., **0.0013 over**!).
- **Not yet re-run on these final weights**: `node scripts/test-web-dsp.mjs`, `node scripts/bench-stream-adapt.mjs --assert`, `node scripts/bench-voice-audit.mjs --assert`, APK build (`./gradlew :app:assembleDebug`).

## 4. Exact Next Steps for Next AI

1. **Rebuild real corpus if running in a fresh VM** (not in git):
   ```bash
   sudo apt-get install -y ffmpeg
   node scripts/prepare-real-4stem-data.mjs --out /tmp/aura_real_data
   ```
   *(Double-check Bach10 split counts: `train` should have ~503 music files including ~128 solo; `val` ~232 music files including ~32 solo.)*
2. **Tiny final calibration (do NOT weaken tests!)** from current `app/src/main/assets/aura/aura_stem4_int8.json`:
   - Goal: push JS `16d` `PR[0]` from `0.09` -> `>= 0.13` AND Kotlin `Voice+Bass+Music` `prVbm[3]` from `0.0513` -> `< 0.04` (while keeping `Pure Sub/Bass` `V < 0.05`, `Pure SFX > 0.60`, and `Real-Val >= 68%`).
   - Suggested tweak in `scripts/train-neural-4stem.mjs`: set `absHallW = 0.90`, `stemRecallW = [1.56, 1.24, 1.00, 0.78]` (also lowers `+0.030` Real-Val Ambience bias and lifts Voice slightly in `V+X+M`), and run `--epochs 8 --lr 0.0018 --resume-json app/src/main/assets/aura/aura_stem4_int8.json`.
   - Note: `isPureSfx` (`sfxVar=5@0.40`), `isPureMusic` (`musVar=8@0.28`), `isPureBassPair`, and dual-res `STFT_512`/`STFT_1024` are already wired in `scripts/train-neural-4stem.mjs`.
3. **Run full verification suite**:
   - `node scripts/bench-neural-4stem.mjs --assert` (21/21 PASS)
   - `./gradlew :app:testDebugUnitTest --console=plain` (119/119 PASS)
   - `node scripts/dsp-impact-report.mjs --strict` (16/16 PASS, `0.00e+0` drift)
   - `node scripts/test-web-dsp.mjs`
   - `node scripts/bench-stream-adapt.mjs --assert`
   - `node scripts/bench-voice-audit.mjs --assert`
4. **Optional cleanup & release**: delete `HANDOFF_REAL_4STEM.md` (and `/tmp/aura_real_data`), commit/push final weights, and run `./gradlew :app:assembleDebug` if the user wants an updated APK on Google Drive.
