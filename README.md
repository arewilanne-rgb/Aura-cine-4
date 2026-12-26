# Aura Ciné

Lecteur cinéma Android (Jetpack Compose + Media3 + WebView AudioWorklet) optimisé pour les **haut-parleurs intégrés de tablette en paysage** (ex. Galaxy Tab S8 Ultra) et l’écoute casque.

## Architecture audio double moteur
- **Moteur natif Kotlin** (`app/src/main/java/com/example/player/dsp/`) : chaîne temps réel zéro-allocation (`StftDialogueAnalyzer` → `VocalPlane` → `SidePlane` → `SubBass` → `Spatial` → `Limiter`), FDN 8×8 Sylvester-Hadamard modulée (`accAmb` jusqu'à `92 %`), XTC Hybride Bi-Bande (dipôle Woodworth `200–850 Hz` + **Bond #2 XTC FIR 2×2 causal régularisé 32 taps** `> 850 Hz`), basses psychoacoustiques `accBass` H2/H3 non vocales (`165 Hz BP`), **Transient Shaper physique `stemSfx` (`< 140 Hz` + `1,2–6 kHz`)**, **chaleur H2 douce voix intimes / `stemMusic`**, **contour Fletcher-Munson à volume réel (`fmContour`)**, `abMatch` assoupli sur crescendos/impacts, égalisation analog-matched Vicanek, limiteur True-Peak 4× polyphase et dithering TPDF 16-bit.
- **Moteur WebView** (`app/src/main/assets/aura/`) : `AudioWorklet` modulaire 5 fichiers en parité stricte avec `dsp-constants.json` (81 constantes), **Bond #2 XTC FIR 2×2 causal régularisé** (`32` taps @ `<= 50 kHz`, `64` taps @ `> 50 kHz`), et voicing cinéma Tab S8 Ultra (`herSoloEase = 0,64`, `vocLowChestBase = 0,20`, freins spatiaux relâchés, `fmContour`, Transient Shaper `stemSfx` `< 140 Hz` + `1,2–6 kHz`, chaleur H2 `stemMusic`/voix intimes y compris sur Héritage HP, `abMatch` assoupli sur Héritage avec garde crête).
- **Séparation neurale 4-stems (`AuraStemNet-v4`, Palier 1B) + Palier 1A STFT** : noyau causal INT8 GRU-96 déterministe (`IN=152, HID=96, OUT=96`, `79 104` MACs/hop, `83,9 Ko` ONNX INT8 `AuraStemNetV4_CausalInt8`) sur **24 bandes ERB sans bande morte** (`40..16 000 Hz`, cosinus surélevé + lissage 3-bins) entraîné sur corpus studio 48 kHz disjoint (EARS, ESC-50 folds 1–3, MUSDB18-7 train) avec curriculum baryton vs basse (`85 Hz`: `99,7 %`, contrebasse `82 Hz`: `100,0 %`), reconstruit en bus temporels séparés (`accAmb` FDN 8×8, `accBass` grave non vocal `40–240 Hz` H2/H3).
- **Suivi de tête & calibration** : `LiveHeadTracker` via détecteur visage matériel Camera2 (0 Mo ML embarqué) ; `AcousticRoomCalibrator` en mode micro interne mono symétrique (140–750 Hz, zéro décalage Haas G/D).

## Invariants stricts
- Modes de référence `v66 Pur` et `Actuel` figés (`0.00e+0` WebView, `<= 1e-5` Natif).
- Bypass casque (`Next-HP`) strict (`0.00e+0`).
- Plafond True-Peak `<= -1.16 dBTP`, 0 allocation tas sur le thread audio.
- HUD plein écran minimaliste avec disparition automatique après `2,0 s`.

## Vérification
```bash
node scripts/check-immersion.cjs
node scripts/test-heritage.cjs
node scripts/dsp-impact-report.mjs --strict
node scripts/bench-stream-adapt.mjs --assert
node scripts/bench-neural-4stem.mjs --assert
node scripts/bench-7points.mjs --assert
node scripts/bench-audit9.mjs --assert
node scripts/bench-voice-audit.mjs --assert
node scripts/test-web-dsp.mjs
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
