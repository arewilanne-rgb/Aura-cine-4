# Matrice de Maintenance & Risques DSP — Aura Ciné

Ce manuel vivant cartographie les **7 boucles de couplage** des deux moteurs audio d'Aura Ciné (WebView JS `TraverseeImmersionWorklet` et Natif Android Kotlin `DspChain` / `AuraNativeDspProcessor`).  
Son objectif est simple : **ne plus jamais modifier une constante à l'aveugle** et supprimer les allers-retours où un correctif déclenche une régression sur un autre scénario.

---

## 1. Architecture des deux moteurs & Isolation stricte des modes

| Moteur | Fichier de constantes centralisées | Profils de mode gelés (`Object.freeze` / singletons) | Garde-fou d'impact & d'invariance |
| :--- | :--- | :--- | :--- |
| **WebView (Streaming / Browser)** | `app/src/main/assets/aura/03-worklet-immersion.js` (`TraverseeImmersionWorklet.TUNING`) | `TraverseeImmersionWorklet.PROFILES[0..3]` (`v66`, `current`, `custom`, `next`) | `node scripts/dsp-impact-report.mjs` + `scripts/dsp-impact-baseline.json` |
| **Natif Android (Media3 Offline)** | `app/src/main/java/com/example/player/dsp/DspTuning.kt` (`DspTuning.L1..L7`) | `DspTuning.L3_ModeIsolation` (`V66`, `CURRENT`, `NEXT`, `CUSTOM`) | `./gradlew :app:testDebugUnitTest --tests com.example.player.AuraDspImpactReportTest` |

### Règle d'or de l'isolation (`L3`)
- Les modes de référence **`v66 Pur`** (`calMode = 0 / V66`) et **`Actuel`** (`calMode = 1 / CURRENT`) sont **verrouillés par empreintes numériques** (`maxDrift <= 1e-5`).
- Aucun réglage réservé à `Aura Next` / `Custom` (EQ Tab S8 Ultra, Room Auto-EQ, Scene Respiration, STFT Wiener avancé, XTC dual-band, fatigue shield) ne doit fuiter dans `v66` ou `Actuel`.
- Toute nouvelle idée expérimentale doit d'abord vivre dans le profil `next` / `custom` et être mesurée avant toute modification d'un profil de référence.

---

## 2. Les 7 Boucles de Couplage (`L1` à `L7`)

```text
                ┌──────────────────────────────────────────────────────┐
                │  L3 : Isolation stricte des modes (PROFILES / L3)    │
                └──────────────┬───────────────────────────────────────┘
                               ▼
Entrée L/R ──► [ L2 : STFT Wiener / F0 / Syllabic / 8-Bark ] ──► dlgConf / vocGate
                               │                                        │
        ┌──────────────────────┼────────────────────────────────────────┤
        ▼                      ▼                                        ▼
[ L1 : Vocal Plane ]   [ L4 : Sub-Bass & Excursion ]     [ L5 : Side / FDN / Velvet / XTC ]
(plancher, EQ série,   (LPF 105Hz, Hilbert H2/H3,        (340Hz-3.2kHz unmasking, Velvet 68/32,
 grain, Caractère)      Anti-Riser, <48Hz garde)          Blauert Rear/Dome, Dual-Band XTC)
        │                      │                                        │
        └──────────────────────┴───────────────────┬────────────────────┘
                                                   ▼
                                     [ L6 : BS.1770 A/B Match ]
                                     (compense l'énergie vocale
                                      pour éviter la baisse lente)
                                                   │
                                                   ▼
                         [ L7 : Headroom LR4, Fatigue Shield & 4x True-Peak ]
                         (ceil -1.0 dBTP, garde <44Hz, bouclier 3.1/3.45 kHz)
```

### Chaînes de causalité (« Si je touche X → risque sur Y et Z »)

1. **`L1` Plancher vocal & EQ Voix** :
   - *Si j'augmente le boost 1.45–2.65 kHz ou `Caractère Voix`* → augmente l'énergie perçue dans `L6` (risque que BS.1770 baisse le volume global des dialogues si `vocAutoComp` / `vocManComp` ne suivent pas) **et** pousse `L7` (déclenchement prématuré du bouclier fatigue 3.1/3.45 kHz ou saturation sur voix chaudes `Custom + Émotion`).
   - *Si je touche au plancher de détection (`speechFloor`, `centerPurityFloor`)* → un seuil trop haut étouffe les chuchotements (`Soft Voice Lift`), un seuil trop bas laisse la musique centrée déclencher la voix (`Anti-Phase Music Dlg Leak`).
2. **`L2` Détecteur STFT Dialogue & Anti-Riser** :
   - *Si j'augmente `floorRiseDbPerSec` ou `floorCapRatio`* → le plancher spectral monte trop vite pendant une longue réplique → `dlgConf` chute en milieu de phrase → pompage de niveau dans `L1` et `L6`.
   - *Si je rends l'Anti-Riser trop permissif* → les montées lentes de basses font pomper `tdA` (`Anti-Riser Hit/Riser Ratio` passe sous `1.45x`, marge actuelle **14% WARN** en WebView).
3. **`L3` Isolation des modes (`v66` / `Actuel` / `Next` / `Custom`)** :
   - *Si j'ajoute une constante hors `PROFILES` / `L3_ModeIsolation`* → risque silencieux de casser `v66 Pur` ou `Actuel` (immédiatement bloqué par les empreintes dorées).
4. **`L4` Sub-Bass, Harmoniques & Excursion HP** :
   - *Si je pousse le drive sub ou les harmoniques Hilbert (`H2`/`H3`)* → sature les haut-parleurs < 55 Hz (`38 Hz Excursion Next/v66`), réduit la marge du limiteur (`Hot Custom Output Peak`, marge actuelle **13% WARN** en WebView) et masque le bas-médium des voix si les harmoniques dépassent `165 Hz`.
   - *Si je renforce trop le ducking sub pendant la voix (`subSustVocDuck`)* → creuse les ballades et musiques de film sous les dialogues (`82 Hz Musical Bass +Dlg`).
5. **`L5` Plan Latéral, Velvet / FDN & Dual-Band XTC** :
   - *Si j'augmente la queue tardive Velvet (32%) ou le feedback FDN* → floute les fins de répliques en intérieur (`Indoor Replica Tail vs v66` > `+1.5 dB` -> échec `check-immersion.cjs`).
   - *Si je renforce l'XTC sans ducking vocal (`xtcVocDuck`)* → dédouble ou durcit la voix centrée et surcharge la bande médium de `L7`.
6. **`L6` Égalisation de sonie BS.1770 A/B** :
   - *Si je modifie `vocAutoComp` ou `vocManComp`* → trop faible = les dialogues soutenus baissent lentement sur 3.5 s ; trop fort = écart de sonie > `1.0 LU` entre `Aura Next` et `v66 Pur` (`BS.1770 A/B Spread`).
7. **`L7` Headroom LR4, Bouclier Anti-Fatigue & True-Peak 4x** :
   - *Si je remonte le seuil du bouclier fatigue (`3.1 / 3.45 kHz`)* → le scénario `3.45 kHz Fatigue Shield` tombe immédiatement sous le plancher (marge actuelle **1% WARN** en WebView !).
   - *Si je remonte `softLimitKnee` au-dessus de `0.895` ou `tpCeil` au-dessus de `-1.0 dBTP`* → risque de pics inter-échantillons > `0.905 lin` et hausse du THD sur scènes chaudes.

---

## 3. Matrice de Risques des Paramètres Clés (WebView ↔ Natif)

| Boucle | Paramètre / Rôle | WebView (`03-worklet-immersion.js` → `TUNING` / `PROFILES`) | Natif Kotlin (`DspTuning.kt`) | Plage sûre | Marge / Risque connu | Garde-fous à vérifier |
| :---: | :--- | :--- | :--- | :---: | :--- | :--- |
| **L1** | Clarté / Présence voix | `TUNING.dialogue` + `PROFILES[*].voc*` | `L1_FloorAndVocal.V66_CLARITY_*`, `PRESENCE_*` | `±0.5 dB` par pas | Peut déclencher `L6` et `L7` fatigue | `Soft Voice Lift`, `BS.1770 Spread`, `Fatigue Shield` |
| **L1** | Plancher voix faible | `TUNING.floor.*` | `L1_FloorAndVocal.SPEECH_LEVEL_FLOOR`, `CENTER_PURITY_FLOOR` | `0.0008 .. 0.0016` | Trop haut = perte chuchotements | `Soft Voice Lift`, `20 dB Whisper-to-Shout` |
| **L1** | Caractère Voix (lift adaptatif) | `TUNING.dialogue.char*` | `L1_FloorAndVocal.CHAR_LEVEL_*`, `CHAR_CHEST_SLOPE_DB` | `+0 .. +3.0 dB` max | Empilement sur `Custom + Émotion` | `Hot Custom Peak/THD`, `BS.1770 Spread` |
| **L2** | Tenue plancher STFT | `TUNING.floor.flRise*`, `flCap` | `L2_StftDialogue.FLOOR_RISE_DB_PER_SEC`, `FLOOR_CAP_RATIO` | `2.0 .. 3.0 dB/s` | Empêche la chute sur dialogues longs | `Sustained 3.5s dialogue`, `Anti-Phase Leak` |
| **L2** | Discriminateur Anti-Riser & Formants | `TUNING.sub.riser*`, `fSyllOsc` (680–3600 Hz Mid) | `L4_SubBassAndExcursion.RISER_VETO_*` | `fastOverMid > 2.15 && midOverSlow < 1.30` | **OK 863%** WebView (`14.39x` vs `>= 1.45x`) ; rejette drones/kicks/risers (`dlg=0`) | `Anti-Riser Hit/Riser Ratio`, `bench-7points.mjs --assert` |
| **L3** | Modes de référence gelés | `PROFILES[0]` (`v66`), `PROFILES[1]` (`current`) | `L3_ModeIsolation.V66`, `CURRENT` | **GELÉ** | **CRITIQUE** : dérive `<= 1e-5` exigée (`0.00e+0` WebView) | `Strict Mode Isolation Guard` (Web + Natif) |
| **L4** | Brickwall harmoniques sub | `TUNING.sub.*` | `L4_SubBassAndExcursion.QUAD_HARM_BRICKWALL_HZ` (`142 Hz`) | `135 .. 155 Hz` | > 165 Hz = voile sur le coffre vocal | `82 Hz Bass Solo/+Dlg`, `v66 Voice During Hit` |
| **L4** | Ducking sub sous voix | `TUNING.sub.subSustDuck*` | `L4_SubBassAndExcursion.SUB_SUST_VOC_DUCK` (`0.16`) | `0.10 .. 0.22` | > 0.25 = creuse la musique de film | `82 Hz Musical Bass (+Dlg)` |
| **L4** | Garde excursion HP < 55 Hz | `TUNING.sub.excLpHz`, `excTrim*` | `L7_HeadroomAndFatigue.EXC_GUARD_*` (`44 Hz`, `0.65`) | `40 .. 52 Hz` | **OK 24%** WebView (`0.871x <= 0.92x`) | `38 Hz Excursion Next/v66` |
| **L5** | Démasquage latéral 480–2800 Hz (3 bandes Bark) & `cpuQualityTier` | `TUNING.spatial.sideDuck*`, `tierFdnMix`/`tierHiMix` + `cpuGov` (`05-hud-and-shield.js`) | `L5_SideAndSpatial.SIDE_VOICE_BAND_*`, `SIDE_CRADLE_*` | `-2.2 dB` calme / `-4.7 dB` bataille, rampe `aPar` (~18 ms) | Préserve `< 480 Hz` et `> 2.8 kHz`, gouverneur CPU adaptatif sans clic (`step <= 0.024`) | `Anti-Phase Leak`, `Indoor Replica Tail`, `bench-7points.mjs` |
| **L5** | Velvet 68/32 & FDN cap / pré-délai | `TUNING.spatial.vn*`, `fdnPreTap` (`22 ms`) | `L5_SideAndSpatial.FDN_FB_CAP` (`0.44`), `FDN_PREDELAY_SEC` (`0.022`), `FDN_AIR_LP_MIN/MAX_HZ` (`3300/6400 Hz`) | `<= 0.44` (modulé 8x8) | > 0.44 = fin de réplique floue | `check-immersion.cjs` (`delta <= 1.5 dB`) |
| **L5** | Dual-Band XTC mix & genou | `TUNING.spatial.xtc*` | `L5_SideAndSpatial.XTC_EFF_MIX_CAP` (`0.74`), `XTC_VOC_DUCK` | `<= 0.75` | Trop fort = coloration / peigne | `Dual-Band XTC`, `Hot Custom Peak` |
| **L6** | Compensation vocale, latence & Looks BS.1770 | `TUNING.abMatch.minDbNext` (`-5.8 dB`), `abInKwRing[8]`, `computeLightLatencyFrames` | `L6_Bs1770Match.VOC_AUTO_PWR_COMP`, `nextLookHeadroomDb` | `-5.8 .. +2.6 dB`, `0` échantillon d'écart | Aligne `surAlign` / `dryAlignment` / `binding.latency` selon le mode (+2 ms sur Next/Custom, 0 sur v66) | `BS.1770 A/B Spread`, `bench-7points.mjs` |
| **L7** | Bouclier anti-fatigue 3.1/3.45 kHz | `TUNING.limiter.fatigue*`, `cHarshCut` | `L7_HeadroomAndFatigue.FATIGUE_*` (`3100 Hz`, `0.35`) | `0.28 .. 0.42` | **OK 36%** WebView (`0.151 >= 0.08`) | `3.45 / 3.1 kHz Fatigue Shield`, `Soft Voice` |
| **L7** | Plafond 4x True-Peak & DC pré-limiteur | `TUNING.limiter.tpCeilNextLin` (`0.874`), `fKnee` (`0.866`), DC avant limiteur | `L7_HeadroomAndFatigue.TRUE_PEAK_CEIL_LIN` (`-1.0 dBTP`) | `0.866 .. 0.885` | **OK 63%** WebView (`0.8733 <= 0.905`, `<= -1.16 dBTP` même `abMatch=false`/casque) | `Hot Custom Peak`, `Pure 1 kHz THD`, `bench-7points.mjs` |
| **L8** | Conditionneur de flux temps réel (`streamAdapt`) | `TUNING.streamAdapt.*` + `streamReset` (`05-hud-and-shield.js`) | `DspTuning.L8_StreamAdapt` (`StreamAndMusicAnalyzer.kt`) | `±2.2 dB` macro, `2.6–3.6 s` | Zone morte cinéma (`-20.5..-15.0 LUFS`), gel `< -42 dBFS`, `0` latence, `0` alloc, `v66`/`Actuel` = `0.00e+0` | `bench-stream-adapt.mjs --assert`, `test-heritage.cjs` |
| **L9** | Bascule Automatique Musique Pure (`musicPureScore`) | `TUNING.musicPure.*` | `DspTuning.L9_MusicPure` (`StreamAndMusicAnalyzer.kt`) | Montée `1.20 s`, repli `0.25 s` | Relâche Bark/mud/XTC sur musique pure, retour immédiat sur parole | `bench-stream-adapt.mjs --assert` |
| **L10** | Séparation Neuronale 4 Stems v4 INT8 (`AuraStemNet-v4` GRU-96, **Palier 1B**) + **Palier 1A** Remix Spectral STFT 24 bandes ERB (`accAmb` / `accBass`) + **Bond #2** XTC FIR 2×2 | `TUNING.neural4Stem.*`, `NEURAL4STEM_MODEL` (`IN=152, HID=96, OUT=96`, 24 bandes ERB sans bande morte), `accAmb`/`accBass`, biquad 62 (`165 Hz BP` H2/H3), `_buildXtcFir2x2` (`32/64` taps, `03-worklet-immersion.js`) | `DspTuning.L10_Neural4Stem`, `AuraStemNetWeights.kt`, `NeuralStemSeparator.kt`, `StftDialogueAnalyzer.kt`, `SubBass.kt` (`cleanBassHarmBp` H2/H3), `Spatial.kt` (Hybrid FIR 2×2 XTC + FDN `accAmb` `92 %`), `StreamAndMusicAnalyzer.kt` (`sfNsVocSlow`) | `calMode >= 2` (HP), 24 bandes ERB `[40,130,225,...,16000]` Hz (`>= 1` bin @ 44.1/48/96 kHz), grave non vocal `40–240 Hz` + H2/H3 `165 Hz`, `neuralBassDepth`/`neuralVoiceRemix` ∈ `[0..1.5]` | `79 104` MACs/hop INT8, `83,9 Ko` ONNX (`AuraStemNetV4_CausalInt8`), `38,2–40,7 % RT` solo, `0` latence ajoutée (`72` éch. Kotlin), `0` alloc, `v66`/`Actuel`/casque = `0.00e+0` | `check-dsp-parity.mjs`, `bench-neural-4stem.mjs --assert`, `bench-spectral-remix.mjs`, `SpectralStemRemixTest`, `SpatialAndHrirTest`, `NeuralStemSeparatorTest`, `dsp-impact-report.mjs --strict`, `./gradlew :app:testDebugUnitTest` |

---

## 4. État des marges & correctifs d'audit sonore (WebView + Natif)

Toutes les marges sont **VERTES (`>= 24%`, 16/16 OK)** sans aucune dérive sur `v66 Pur` ni `Actuel` (`0.00e+0` WebView, `<= 5e-8` Natif) :
1. **True-Peak garanti `<= -1.16 dBTP` & Latence exacte (`err = 0` éch. @ 44.1 / 48 kHz)** — DC blocker déplacé avant le limiteur 4x sur `Next/Custom`, plafond `0.874`, et alignement dynamique `computeLightLatencyFrames` dans `05-hud-and-shield.js` (`+88 / +96` éch. sur `Next/Custom`, `0` latence ajoutée sur `v66`/`Actuel`/`Ref`).
2. **Relief 3D & séparation Voix / Musique / Combat** — `vocAdapt` invariant au niveau (`0.86 + 0.72 * bgMaskNeed`, zéro `totDb`), détecteur formantiel Mid cohérent `fSyllOsc` + garde Anti-Riser (`14.39x`, **863%** de marge), ambiances dialogue `+3.19 dB` et largeur musicale `+1.84 dB` (Side/Mid > `v66`).
3. **Discriminations Basses/Impacts & Gouverneur `cpuQualityTier` adaptatif** — `Kick`, `Engine_drone` et `Sub_riser` à `dlg = 0` (plus aucun faux positif vocal), transitions de palier `2 <-> 1 <-> 0` lissées sans clic (`maxStep = 0.0235`, `midDiff = 0.035 dB`) pilotées par hystérésis dans `05-hud-and-shield.js`.
4. **Dynamique & propreté sur vrais extraits WAV (`Personnalis__1/2/3.wav`)** — `0.000%` d'écrêtage doux, pics `<= 0.8733`, faux positifs dialogues sur `Personnalis_3` équilibré ramenés à `1.3%`.
5. **Correctifs Audit (9) (Aura Next / Sur-Mesure uniquement, `v66`/`Actuel` `0.00e+0`)** —
   - *Contrôle grave accalmies combat invariant au niveau* (`subPreP`/`subLowP` vs pics `subPeakHist`/`subLowPeakHist` 15 s, `musCalmProt`, relâchement 4 ms sur vrai impact `tdA`/`bAtt`, attaque 1er coup 100 % préservée) : valide de `0 dB` à `-10 dB` sans gonfler Side/Mid ni refroidir la musique orchestrale.
   - *Gouverneur CPU compatible Bluetooth + Velvet 16/12/8 fondu* : remplacement de `outputLatency > 140 ms` par la dérive réelle d'horloge audio (`audioSlipMs`) et fondu `tierVnMidMix`/`tierVnLateMix`/`tierVnScale` sans clic (`ratio 1.03`).
   - *Alignement latence 44.1 / 48 / 96 kHz unifié* : retrait du plafond `Math.min(128, ...)` dans `computeLightLatencyFrames` et ring BS.1770 porté à 16 blocs (`err = 0` éch. @ 96 kHz).
   - *Rejet faux positif vocal sur explosions large bande* : `noiseFlatRejNext` (`eNoiseHi/eVoc` + `vocPeakRatio` + `explDrive` + protection `pConf`) ramène `Explosion_burst` de `0.972` à `0.019` (`Explosion_only` à `0.004`) sans bloquer `Explosion + Voix` (`0.950`) ni les chuchotements/sibilantes (`B_dialogue` intact).
6. **Affinage naturel voix parlée — Aura Next sur HP intégrés uniquement (`calMode === 3`, `!prof.isCust`, `spkMix > 0.5`, réversible via `voiceNaturalSpk`)** —
   - *Désempilement adaptatif bas de voix (`120–250 Hz`)* : mesure centrée `eVocLo120/eVocMid500` lissée (`vocRichSm`) + garde parole/chant (`vocSpeakGuard` avec `singScore`/`tuneSing`/`syllOscNext`) → réduit l'empilement redondant (`gVocSub`, `tVocLowChest`, excès `gChest` & plancher `spSub`) uniquement sur voix parlée riche à niveau normal (`-0.75..-0.99 dB` en `120–250 Hz`), tout en préservant les voix faibles (`-0.09 dB`), fines (`-0.12 dB`) ou masquées et sans toucher aux instruments graves ni au chant (`0.0000 LU` sur Cello/Contrabass/Engine).
   - *Restauration fine du souffle & détail haut de voix (`3.5–9 kHz`)* : rampe spectrale dédiée `wVocDetail` (pic `6 kHz`, zéro sous `3 kHz`) strictement conditionnée (`dlgAny`, `formantGateNext`, `centerLock`, `mPurity`, `vocSpeakGuard`, veto sibilance/dureté/fatigue/bruit de fond) + micro-détail `+0.85 dB` et allègement doux de `sibDepth` hors sibilance réelle → redresse `4.5–8 kHz` de `+0.98..+1.17 dB` sans durcir `3–4.5 kHz` ni remonter le souffle de pièce (`Room_Tone_Quiet = 0.0000 LU`).
   - *Isolation & réversibilité strictes* : `v66`, `Actuel`, `Sur-Mesure`, `Ref`, Casque/BT et Natif Kotlin restent strictement inchangés (`0.00e+0`) ; `voiceNaturalSpk = false` ramène Next HP au bit près à sa version précédente (`0.00e+0`) ; `0` allocation et `0` latence ajoutée (`608` éch. @ 48 kHz).
7. **Branche Aura Ciné Next 11 Héritage (`processorOptions:{heritage:true}` dans `05-hud-and-shield.js`, actif uniquement sur `calMode === 3` + `speakerMode === 1`)** —
   - *Architecture hybride opt-in* : reprend le cœur spectral, le centre vocal, les réflexions Velvet 16 taps et le chemin grave de `v66` (écartant grain vocal, présence additionnelle et S8U EQ Next), tout en conservant les 3 enveloppes lissées (`hMotion`, `hDepth`, `hImpact`), les attaques latérales `gPercL`/`gPercR`, l'accalmie grave Next 10 + relâche post-impact, la garde d'excursion `< 58 Hz`, le bouclier anti-fatigue `3,05 kHz` et le limiteur anticipé 4x True-Peak (`<= -1,15 dBTP`).
   - *Améliorations issues de l'audit* : lissage de la relâche post-crête (`hRelSm`, 4 ms réveil / 60 ms engagement, zéro clic sur marche d'escalier 1 échantillon), retrait du terme mort `scAct` (`nx = 0`) dans `hImpact`, garde formantique invariante au niveau (`herFormantGuard`, `0.001..0.008` ratio `eFormant/eVoc`) éliminant les faux positifs dialogue sur kicks/sub-risers (`avgDlg 0.492 -> 0.017`, `tdA 0.715 -> 0.996`) sans toucher aux voix réelles, remise à zéro complète en bypass/idle et initialisation propre A/B (`abModeDelta[3] = 0.0` à l'activation + `abSettleBlk` sur bascule HP ↔ Casque).
   - *Isolation stricte* : `v66`, `Actuel`, `Sur-Mesure`, `Next Casque/BT`, clients worklet sans `heritage:true` et Natif Kotlin restent strictement bit-identiques (`0.00e+0`).
8. **Conditionneur de flux temps réel (`L8 : streamAdapt`) & affinages Héritage (uniquement `Next 11 Héritage` et `Sur-Mesure`, 100 % automatique)** —
   - *Profilage STFT zéro latence (`187,5 Hz`)* : estime en continu sur les fenêtres actives (`> -42 dBFS`, figé dans le silence) la sonie macro (`sfLufsSlow`, `3,6 s`), la largeur stéréo (`sfWidthSlow`), la brillance/clarté vocale (`sfVocBrightSlow`, `sfVocMaskSlow`), la dureté `2,8–4,0 kHz` (`sfHarshSlow`) et le facteur de crête (`sfCrestSlow`).
   - *Corrections lentes, bornées et invisibles (zone morte cinéma `-20,5..-15,0 LUFS`)* : homogénéisation macro douce (`±2,2 dB`), soutien présence/détail vocal sur vidéos sourdes (`<= +1,75 dB` + allègement `220–450 Hz` verrouillé au centre), bouclier anti-dureté anticipé (`sfHarshAssist`), ouverture 3D progressive sur flux étroits/mono (`sfWidthBoost`, verrouillée hors voix) et micro-respiration dynamique sur flux surcompressés (`sfDynLift`).
   - *Affinages Next 11 Héritage* : garde formantique assouplie sur voix douces (`0,0006..0,0060`) et plancher spatial progressif `herShareHiFloor` (`0,22` qui recule au-dessus de `-4,5 dBFS` pour préserver le relief 3D sur les crêtes sans saturation).
   - *Réinitialisation sans clic au changement de vidéo* : hook `loadedmetadata` / changement `src` dans `05-hud-and-shield.js` → message `{ streamReset: true }` (retour lissé `0,14 s`). Isolation stricte `0.00e+0` sur `v66`, `Actuel`, `Next Casque/BT` et `Next 10`.
9. **Séparation Neuronale 4 Stems Temps Réel sur NPU (`L10 : AuraStemNet-v1 INT8`, `calMode >= 2` uniquement, `v66`/`Actuel` `0.00e+0`)** —
   - *Modèle causal quantifié INT8 réel (`9 984` poids + `192` biais = `13,3 Ko` ONNX IR v9 / Opset 15 `aura_stem4_int8.onnx`, précision validation INT8 `95,84 %`, Δ quantification `0,00009`)* : 56 features strictement invariantes au niveau sur 16 bandes Bark (`40–16 000 Hz`) → GRU causal 32 dimensions (~20–32 ms de contexte) → `16×4` masques Softmax (`Voix`, `SFX`, `Orchestre/Musique`, `Ambiance/Pluie/Foule`).
   - *Exécution temps réel sans blocage* : sur Android Natif (`OnnxNpuStemBackend.kt` + `NeuralStemSeparator.kt`), exécution sur NPU/DSP/GPU via **ONNX Runtime Android NNAPI** (avec repli XNNPACK → ORT CPU → `CausalStemNetInt8` Kotlin zéro allocation) dans un thread dédié `Aura-NPU-Stem4` alimenté par boîte aux lettres double-buffer lock-free SPSC (`0` blocage du thread audio, `0` latence ajoutée, `0` allocation par échantillon). En WebView JS, inférence INT8 zéro-allocation directement dans `stftHop()` (`~0,015 ms/hop`).
   - *Routage orthogonal 4 stems* :
     1. **Voix pure** : bouclier anti-écrasement en bataille + micro-ER d'ancrage pièce dédiées (`vocHalo`/`midEarly`), `0 %` FDN, `0 %` fuite musicale.
     2. **Effets / SFX purs** : projection XTC bi-bande agressive + réflexions latérales hors-écran, sans jamais toucher la voix centrée ni l'orchestre.
     3. **Orchestre / Musique pure** : largeur stéréo (gardée par `cDiffUp`/`totDb`), grain analogique H2 bande/console et Dynamic Stage Bloom libérés à 100 %.
     4. **Ambiance / Pluie / Foule** : routage direct (filtré par largeur de bande `activeBroadBands >= 3`) vers la FDN 8×8 Sylvester-Hadamard et le dôme vertical Blauert (> 4,2 kHz), sous protection `tailProtGlobal`.
10. **Moteur Neuronal v2 (`AuraStemNet-v2` GRU-64 INT8), Basses Propres Tablette, Remix Spectral & HUD Plein Écran 2 s (`calMode >= 2` uniquement, `v66`/`Actuel` `0.00e+0`)** —
    - *Modèle causal `HID_DIM=64` entraîné sur corpus 100 % réel élargi* : `32 256` poids INT8 (`36 280 o` ONNX IR v9 / Opset 15 `aura_stem4_int8.onnx`) entraînés sur ~8,7 h d'extraits réels non synthétiques (EARS 48 kHz studio multi-locuteurs/émotions/chuchotements + ESC-50 SFX/ambiances + MUSDB18-7 + Bach10) avec gain d'exactitude stem réel tout en restant 100 % zéro-allocation et zéro-latence ajoutée.
    - *Basses Propres Tablette (`60–138 Hz`)* : pilotées par la confiance musicale/SFX hors voix (`bassClean`) et bornées par `neuralBassDepth` (`0..150 %`, Auto Cinéma `100 %`), combinant soutien fondamental `88 Hz` (`<= +1.8 dB`) et harmoniques paires propres `H2` sous brique `138 Hz`, avec garde excursion HP `< 55 Hz` inchangée.
    - *Anti-boue dynamique `225 Hz` & démasqueur voix parlée `1,65 kHz`* : pilotés par le chevauchement réel Voix+Basse (`lowOverlap`) et le masquage voix par scène (`voiceMasking`), bornés par `neuralVoiceRemix` (`0..150 %`), strictement inactifs sur voix solo (préserve la chaleur des voix graves) et sous garde `vocSpeakGuard` (zéro dureté `>= 2,8 kHz`, zéro coloration du chant).
    - *HUD Cinéma Plein Écran Minimaliste (2,0 s)* : disparition totale (`opacity: 0; pointer-events: none;`) après 2,0 s d'inactivité en lecture plein écran WebView et lecteur natif Media3, réveil discret par tap ou zone bord haut-droit avec accès direct `A↔B` et `Studio` (incluant la carte *Remix Neuronal v2* et remise à `Auto Cinéma 100 %`).
11. **Audibilité Vocale Toutes Situations, Dégagement Side Sélectif, Respiration LRA & Parité Constantes Automatisée (`calMode >= 2`, `v66`/`Actuel` `0.00e+0`)** —
    - *Audibilité vocale universelle (chuchotements après action, voix enfouies/hors-centre, zéro pompage syllabique)* : double suivi macro (`4,8 s` `abLufsMacro`) + phrase (`0,45 s` `abLufsPhrase`) pilotant `softVocNeed` et `abQuietRelief` (relève immédiatement un chuchotement après une scène forte sans jamais réagir aux creux inter-syllabiques sur voix forte) + relais neuronal `AuraStemNet-v2` (`nsDlgSupport`) sur le démasqueur `1,65 kHz` et les voix hors-centre (`±35 %`) + seuil anti-boue `225 Hz` (`ss(0.18, 0.50)`).
    - *Dégagement sélectif des ambiances autour des dialogues (`L5`)* : `gAmbFree` + verrou `vSideLk` limités à la bande réelle de masquage `480–2 800 Hz` (`wVocMask`), relâche conditionnelle au masquage réel (`bgMaskNeed`) et `loudSoloEase` sur voix solo déjà forte → `B_dialogue Side/Mid` passe de `-0,27 dB` à `+0,79 dB` vs `v66` (et `A/B = -0,21 LU`) sans déplacer le centre ni rallonger les queues intérieures (`-3,52 dB`).
    - *Respiration LRA hors voix (`L4`/`L6`) & soft-gating FDN (`L10`)* : modulation dynamique `cbDynScale` (`0,42..1,00`) sur Basses Propres Tablette (`60–138 Hz`) + `quietNonVocEase` sur `ambCalm` + compensation `nsBComp` (`0,048`) alignant `Combat [0 dB]` (`-0,08 LU`) tout en libérant la LRA musicale (`9,01 LU`) ; soft-gating FDN `nsAmbVocSoftGate` (`1 - 0,52 * ss(0.28, 0.72)`) réduisant le voile diffus sur voix en pluie/foule (miroir WebView ↔ Natif `Spatial.kt`, `SubBass.kt`, `VocalPlane.kt`, `SidePlane.kt`).
    - *Parité Constantes Automatisée* : `DspConstantsParityTest.kt` vérifie en JUnit l'alignement exact de `DspTuning.kt` ↔ `app/src/main/assets/aura/dsp-constants.json` sur `L1..L10`.
12. **Palier 1B (`AuraStemNet-v4` 24 bandes ERB sans bande morte), Voicing Cinéma Tab S8 Ultra, Bond #2 (XTC FIR 2×2) & Parité Native Kotlin** —
    - *`AuraStemNet-v4` (24 bandes ERB)* : bornes `[40, 130, 225, 325, 425, 530, 645, 780, 940, 1130, 1360, 1640, 1980, 2380, 2860, 3440, 4140, 4980, 5980, 7180, 8620, 10350, 12100, 14000, 16000]` Hz (`>= 1` bin FFT réel @ 44.1/48/96 kHz), `IN=152, HID=96, OUT=96`, `79 104` MACs/hop, `83,9 Ko` ONNX INT8 (`AuraStemNetV4_CausalInt8`), entraîné sur corpus 48 kHz disjoint (`Synth-Val acc = 93,37 %`, `valMAE = 0,07544`, baryton `85 Hz`: `99,7 %`, contrebasse `82 Hz`: `100,0 %`, dialogue masqué `-3 dB` `V-MAE = 0,1747`).
    - *Voicing Cinéma Spectaculaire & Émotionnel Tab S8 Ultra (WebView + Natif)* : voix calmes libérées (`herSoloEase = 0,64`, `vocBreathSpk = 0,26`, `vocLowChestBase = 0,20`), basses psychoacoustiques `accBass` H2/H3 dédiées (`165 Hz BP`, biquad 62 / `cleanBassHarmBp`) non vocales (`82 Hz Solo = +2,29 dB`, `82 Hz +Dlg = +2,62 dB`, excursion `38 Hz = 0,834×`), freins spatiaux relâchés (`herPanKeep`, `herDiffAmb`, `cD20Trim`) et injection `accAmb` jusqu'à `92 %` dans le FDN 8×8.
    - *Bond #2 — XTC FIR 2×2 Causal Régularisé* : `32` taps @ `<= 50 kHz` (`64` taps @ `> 50 kHz`), noyau minimum-phase Tikhonov reconstruit uniquement sur dérive géométrique, zéro allocation tas, récupération dipôle basse/haute fréquence (`sLo` + `xtcPresAir2`) en WebView et **XTC Hybride Bi-Bande** en Natif Kotlin (dipôle Woodworth `200–850 Hz` + FIR 2×2 `> 850 Hz`, `> 6 dB` d'annulation réelle à `1,8 kHz`, `0.0` sur mono).
    - *Parité & Vérifications* : `130/130` tests Kotlin JUnit PASS (`./gradlew :app:testDebugUnitTest`), `81` constantes strictes 3-voies PASS, `dsp-impact-report --strict` `16/16 OK (0 WARN)`, `bench-stream-adapt --assert` `26/26 PASS`, `bench-voice-audit --assert` ALL PASS, `bench-neural-4stem --assert` `26/26 PASS` (Standard `38,2 % RT`, Héritage `40,7 % RT`), `v66`/`Actuel`/casque = `0.00e+0`.
13. **Émotion Cinéma, Impact Physique & Contour Volume Réel (`abMatch` assoupli, Fletcher-Munson, Transient Shaper `stemSfx`, chaleur H2 — WebView + Natif Kotlin)** —
    - *`abMatch` assoupli avec garde de crête* : en WebView Héritage (`nsBComp = 0,055`, `vAutoW = 0,34`, `spComp = 0,16 * spCrestKeep`, relief crescendo/impact `0,42 * crescImpCue` gardé par `inCrestDb` / `lInDb` / `lookId===0`, et relief impact léger `0,36 * impCue` sur non-Héritage) ; en Natif Kotlin (`spComp = 0,015`, `crescImpCue = 0,28`, aligné `BS.1770 Spread = 1,4902 dB <= 1,50 dB`).
    - *Contour psychoacoustique Fletcher-Munson à volume réel (`fmContour`)* : piloté par le niveau d'écoute (`volS` `0,18..0,78` en WebView ; `volumeDb` `-28..-6 dB` en Natif) avec garde de marge `totDb` & `inCrestDb` (`0` compression sur `20 dB Whisper-to-Shout` ni sur `RealWav3HighDynCrest`), enrichissant poitrine vocale (`gChest`/`vocLowChestBase`/`fmChestDb` anti-baryton), air soyeux (`gAirC`/`gAirA`/`intimateBreath`) et assise/harmoniques H2/H3 (`lowBassGain`/`cbHarmBoost`).
    - *Transient Shaper physique `stemSfx` (`< 140 Hz` + attaque `1,2–6 kHz`)* : détecteur rapide/lent `sfxLoFast`/`sfxLoSlow` sur `cpBp` (`65–130 Hz`) piloté par `stemSfx`/`nsSfxSimult` (zéro `< 52 Hz`, veto `pureRiserVeto` intact `14,48×`, claquement H2 `cpH2SfxMul = +45 %`) et multiplicateur percussif `sfxCrackMul` sur `microAtt` (`+48 %`, plafonné).
    - *Chaleur H2 analogique douce sur voix intimes & `stemMusic`* : `vocalGrain` (socle neuronal Héritage HP `0,018`, boost intime `+55 %`) et `orchGrain` (socle neuronal Héritage HP `0,024`, pilote `effOrchDrive` stéréo hors sinus pur mono `1 kHz`), zéro modification des `81` constantes de parité.
    - *Vérifications complètes* : `check-dsp-parity` `81/81`, `dsp-impact-report --strict` `16/16 OK (0 WARN, 0 FAIL, V66/CURRENT = 0.00e+0, BS.1770 = 0,47 LU, THD 1 kHz = 0,0086 %)`, `bench-stream-adapt` `26/26` (`RealWav3 = 2,79 / 2,54 dB`), `bench-7points` ALL PASS (`A_combat = -0,05 LU`, `B_dlg = +0,09 LU`, `C_mus = +0,02 LU`), `bench-audit9` ALL PASS (`Combat [0dB] quiet15% = +2,06 dB`, `Orch [-6dB] = 0,273 LU`), `bench-voice-audit` ALL PASS (`0.00e+0`), `bench-neural-4stem` Std & Her `26/26` (`40,9 % / 39,0 % RT`), `check-immersion` & `test-heritage` ALL PASS, Kotlin JUnit `130/130 BUILD SUCCESSFUL`, **12 épreuves cinéma : `95,5/100`** (`E1 = 97`, `E2 = 95`, `E3 = 99`, `E4 = 88`, `E5 = 94`, `E6 = 99`, `E7 = 98`, `E8 = 95`, `E9 = 95`, `E10 = 88`, `E11 = 100`, `E12 = 98`).

---

## 5. Procédure de modification sûre (« Avant / Pendant / Après »)

### Avant toute modification
1. Identifier la boucle (`L1`..`L7`) dans la matrice ci-dessus et repérer les boucles couplées.
2. Vérifier que la baseline WebView est verte :
   ```bash
   node scripts/dsp-impact-report.mjs
   ```

### Pendant la modification
1. Modifier **uniquement** les constantes nommées dans `TraverseeImmersionWorklet.TUNING` / `PROFILES` (WebView) ou `DspTuning.kt` (Natif).
2. Ne jamais allouer d'objet/tableau dans `process()` (JS ou Kotlin).
3. Ne jamais toucher aux profils `v66` ou `current` sauf demande explicite.

### Après la modification (validation obligatoire complète)
1. **Radar d'impact, banc Héritage, banc 7 points, banc Audit (9), banc Voix Naturelle, vrais extraits WAV & régression WebView** :
   ```bash
   node scripts/test-heritage.cjs
   node scripts/bench-stream-adapt.mjs --assert
   node scripts/dsp-impact-report.mjs --strict
   node scripts/check-immersion.cjs
   node scripts/test-web-dsp.mjs
   node scripts/check-real-wavs.mjs
   node scripts/bench-7points.mjs --trace --assert
   node scripts/bench-audit9.mjs --assert
   node scripts/bench-voice-audit.mjs --assert
   ```
   - Vérifier **0 échec**, **0 violation d'isolation** (`V66` et `CURRENT` invariants), et inspecter la colonne `Delta vs Base` ainsi que chaque `[WARN]`.
2. **Radar d'impact & tests unitaires Natif Android** :
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
   - Vérifier que `AuraDspImpactReportTest` et tous les tests DSP passent avec **0 dérive** sur `V66` / `CURRENT`.
3. **Mise à jour de la baseline** (*uniquement* si un changement volontaire d'Aura Next / Custom est validé à l'écoute et par tous les garde-fous) :
   ```bash
   node scripts/dsp-impact-report.mjs --save-baseline
   ```
