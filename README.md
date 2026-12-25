# Aura Ciné

Lecteur cinéma Android (Jetpack Compose + Media3 + WebView AudioWorklet) optimisé pour les **haut-parleurs intégrés de tablette en paysage** (ex. Galaxy Tab S8 Ultra) et l’écoute casque.

## Architecture audio double moteur
- **Moteur natif Kotlin** (`app/src/main/java/com/example/player/dsp/`) : chaîne temps réel zéro-allocation (`StftDialogueAnalyzer` → `VocalPlane` → `SidePlane` → `SubBass` → `Spatial` → `Limiter`), FDN 8×8 Sylvester-Hadamard modulée, XTC dual-band Hermite 4 points, égalisation analog-matched Vicanek, limiteur True-Peak 4× polyphase et dithering TPDF 16-bit.
- **Moteur WebView** (`app/src/main/assets/aura/`) : `AudioWorklet` modulaire 5 fichiers en parité avec `dsp-constants.json`.
- **Séparation neurale 4-stems (`AuraStemNet-v3`) + Palier 1A STFT** : noyau causal INT8 GRU-96 déterministe (`CausalStemNetInt8`, `IN=104, HID=96`, 71 424 MACs/hop sur worker lock-free triple-buffer) interpolé sur 16 bandes (cosinus surélevé + lissage 3-bins) et reconstruit en bus temporels séparés (`accAmb` ambiance pure pour le FDN 8×8, `accBass` grave non vocal 40–240 Hz pour les basses propres tablette, notch vocal `accS`) sans réentraînement.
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
