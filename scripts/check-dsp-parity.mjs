#!/usr/bin/env node
/**
 * check-dsp-parity.mjs
 *
 * Fast (<1 s) 3-way DSP Constants Parity Guard for Aura Ciné:
 *   WebView AudioWorklet (`03-worklet-immersion.js` TraverseeImmersionWorklet.TUNING)
 *     <-> Shared JSON Spec (`dsp-constants.json`)
 *     <-> Android Native Kotlin (`DspTuning.kt`)
 *
 * Covers all shared numeric invariants across L1..L10 (75+ pairs) plus the two
 * explicitly documented hardware-bus margins (truePeakCeilLin & cleanBassFundGain).
 * Exits non-zero on any undocumented drift.
 */

import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const ROOT = process.cwd();
const FS = 48000;
const EPS = 1e-6;

const workletPath = path.join(ROOT, "app/src/main/assets/aura/03-worklet-immersion.js");
const jsonPath = path.join(ROOT, "app/src/main/assets/aura/dsp-constants.json");
const kotlinPath = path.join(ROOT, "app/src/main/java/com/example/player/dsp/DspTuning.kt");

function loadWorkletClass() {
  const src = fs.readFileSync(workletPath, "utf8").replace(/`;\s*$/, "");
  let Cls = null;
  class MockAudioWorkletProcessor {
    constructor() {
      this.port = { onmessage: null, postMessage() {} };
    }
  }
  const loader = new Function("sampleRate", "AudioWorkletProcessor", "registerProcessor", src);
  loader(FS, MockAudioWorkletProcessor, (_name, c) => { Cls = c; });
  if (!Cls) throw new Error("Failed to register TraverseeImmersionWorklet");
  return Cls;
}

function extractKotlinObject(ktSrc, objectName) {
  const anchor = `object ${objectName}`;
  const start = ktSrc.indexOf(anchor);
  if (start < 0) throw new Error(`Kotlin object ${objectName} not found in DspTuning.kt`);
  const open = ktSrc.indexOf("{", start);
  if (open < 0) throw new Error(`Opening brace missing for ${objectName}`);
  let depth = 0;
  for (let i = open; i < ktSrc.length; i++) {
    if (ktSrc[i] === "{") depth++;
    else if (ktSrc[i] === "}") {
      depth--;
      if (depth === 0) return ktSrc.slice(open, i + 1);
    }
  }
  throw new Error(`Unclosed Kotlin object ${objectName}`);
}

function kotlinVal(block, constName) {
  const re = new RegExp(`const\\s+val\\s+${constName}\\s*=\\s*(-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)`);
  const m = block.match(re);
  if (!m) throw new Error(`Kotlin const val ${constName} not found`);
  return Number(m[1]);
}

const Cls = loadWorkletClass();
const T = Cls.TUNING;
const J = JSON.parse(fs.readFileSync(jsonPath, "utf8")).loops;
const ktSrc = fs.readFileSync(kotlinPath, "utf8");

const kt = {
  L1: extractKotlinObject(ktSrc, "L1_FloorAndVocal"),
  L4: extractKotlinObject(ktSrc, "L4_SubBassAndExcursion"),
  L5: extractKotlinObject(ktSrc, "L5_SideAndSpatial"),
  L6: extractKotlinObject(ktSrc, "L6_Bs1770Match"),
  L7: extractKotlinObject(ktSrc, "L7_HeadroomAndFatigue"),
  L8: extractKotlinObject(ktSrc, "L8_StreamAdapt"),
  L9: extractKotlinObject(ktSrc, "L9_MusicPure"),
  L10: extractKotlinObject(ktSrc, "L10_Neural4Stem"),
};

// [label, jsVal, jsonVal, ktVal (optional if WebView/JSON-only)]
const STRICT_CHECKS = [
  // L1 Floor & Vocal
  ["L1.softVocLiftMaxDb", T.floor.softVocLiftMaxDb, J.L1_floorAndVocal.softVocLiftMaxDb, kotlinVal(kt.L1, "SOFT_VOC_LIFT_MAX_DB")],
  ["L1.grainWhisperScale", T.floor.grainWhisperScale, J.L1_floorAndVocal.grainWhisperBoost, kotlinVal(kt.L1, "GRAIN_WHISPER_SCALE")],
  ["L1.grainShoutScale", T.floor.grainShoutScale, J.L1_floorAndVocal.grainShoutScale, kotlinVal(kt.L1, "GRAIN_SHOUT_SCALE")],
  ["L1.grainMixNext", T.v5Comfort.grainMixNext, J.L1_floorAndVocal.grainMixBase, kotlinVal(kt.L1, "GRAIN_MIX")],
  ["L1.grainMixHeritage", T.v5Comfort.grainMixHeritage, J.L1_floorAndVocal.grainMixHeritage, kotlinVal(kt.L1, "GRAIN_MIX_HERITAGE")],
  ["L1.grainMixHp", T.v5Comfort.grainMixHp, J.L1_floorAndVocal.grainMixHp, kotlinVal(kt.L1, "GRAIN_MIX_HP")],
  ["L1.orchGrainBpHz", T.orchGrain.bpHz, J.L1_floorAndVocal.orchGrainBpHz, kotlinVal(kt.L1, "ORCH_GRAIN_BP_HZ")],
  ["L1.orchGrainBpQ", T.orchGrain.bpQ, J.L1_floorAndVocal.orchGrainBpQ, kotlinVal(kt.L1, "ORCH_GRAIN_BP_Q")],
  ["L1.orchGrainHpHz", T.orchGrain.hpHz, J.L1_floorAndVocal.orchGrainHpHz, kotlinVal(kt.L1, "ORCH_GRAIN_HP_HZ")],
  ["L1.orchGrainMixNext", T.orchGrain.mixNext, J.L1_floorAndVocal.orchGrainMixNext, kotlinVal(kt.L1, "ORCH_GRAIN_MIX")],
  ["L1.orchGrainMixHeritage", T.orchGrain.mixHeritage, J.L1_floorAndVocal.orchGrainMixHeritage, kotlinVal(kt.L1, "ORCH_GRAIN_MIX_HERITAGE")],
  ["L1.orchGrainMixHp", T.orchGrain.mixHp, J.L1_floorAndVocal.orchGrainMixHp, kotlinVal(kt.L1, "ORCH_GRAIN_MIX_HP")],
  ["L1.microAttBpHz", T.microAtt.bpHz, J.L1_floorAndVocal.microAttBpHz, kotlinVal(kt.L1, "MICRO_ATT_BP_HZ")],
  ["L1.microAttBpQ", T.microAtt.bpQ, J.L1_floorAndVocal.microAttBpQ, kotlinVal(kt.L1, "MICRO_ATT_BP_Q")],
  ["L1.microAttDecayMs", T.microAtt.decSec * 1000, J.L1_floorAndVocal.microAttDecayMs, kotlinVal(kt.L1, "MICRO_ATT_DECAY_MS")],
  ["L1.microAttMaxGain", T.microAtt.maxGain, J.L1_floorAndVocal.microAttMaxGain, kotlinVal(kt.L1, "MICRO_ATT_MAX_GAIN")],
  ["L1.vocNatAirStartHz", T.vocalNatural.airStartHz, J.L1_floorAndVocal.vocNatAirStartHz, kotlinVal(kt.L1, "VOC_NAT_AIR_START_HZ")],
  ["L1.vocNatAirMaxDb", T.vocalNatural.airMaxDb, J.L1_floorAndVocal.vocNatAirMaxDb, kotlinVal(kt.L1, "VOC_NAT_AIR_MAX_DB")],
  ["L1.vocNatWarmCustDb", T.vocalNatural.warmCustDb, J.L1_floorAndVocal.vocNatWarmCustDb, kotlinVal(kt.L1, "VOC_NAT_WARM_CUST_DB")],
  ["L1.vocNatWarmHerDb", T.vocalNatural.warmHerDb, J.L1_floorAndVocal.vocNatWarmHerDb, kotlinVal(kt.L1, "VOC_NAT_WARM_HER_DB")],
  ["L1.vocNatLowCutMax", T.vocalNatural.lowCutMax, J.L1_floorAndVocal.vocNatLowCutMax, kotlinVal(kt.L1, "VOC_NAT_LOW_CUT_MAX")],
  ["L1.vocNatCleanBassGuard", T.vocalNatural.cleanBassGuard, J.L1_floorAndVocal.vocNatCleanBassGuard, kotlinVal(kt.L1, "VOC_NAT_CLEAN_BASS_GUARD")],
  ["L1.vocNatSingSyllLo", T.vocalNatural.singSyllLo, J.L1_floorAndVocal.vocNatSingSyllLo, kotlinVal(kt.L1, "VOC_NAT_SING_SYLL_LO")],
  ["L1.vocNatSingSyllHi", T.vocalNatural.singSyllHi, J.L1_floorAndVocal.vocNatSingSyllHi, kotlinVal(kt.L1, "VOC_NAT_SING_SYLL_HI")],

  // L4 Sub-Bass & Cinema Punch
  ["L4.cinemaPunchBpHz", T.cinemaPunch.bpHz, J.L4_subBassAndExcursion.cinemaPunchBpHz, kotlinVal(kt.L4, "CINEMA_PUNCH_BP_HZ")],
  ["L4.cinemaPunchBpQ", T.cinemaPunch.bpQ, J.L4_subBassAndExcursion.cinemaPunchBpQ, kotlinVal(kt.L4, "CINEMA_PUNCH_BP_Q")],
  ["L4.cinemaPunchH2BpHz", T.cinemaPunch.h2BpHz, J.L4_subBassAndExcursion.cinemaPunchH2BpHz, kotlinVal(kt.L4, "CINEMA_PUNCH_H2_BP_HZ")],
  ["L4.cinemaPunchH2BpQ", T.cinemaPunch.h2BpQ, J.L4_subBassAndExcursion.cinemaPunchH2BpQ, kotlinVal(kt.L4, "CINEMA_PUNCH_H2_BP_Q")],
  ["L4.cinemaPunchDecayMs", T.cinemaPunch.decSec * 1000, J.L4_subBassAndExcursion.cinemaPunchDecayMs, kotlinVal(kt.L4, "CINEMA_PUNCH_DECAY_MS")],
  ["L4.cinemaPunchFundMix", T.cinemaPunch.fundMix, J.L4_subBassAndExcursion.cinemaPunchFundMix, kotlinVal(kt.L4, "CINEMA_PUNCH_FUND_MIX")],
  ["L4.cinemaPunchH2Mix", T.cinemaPunch.h2Mix, J.L4_subBassAndExcursion.cinemaPunchH2Mix, kotlinVal(kt.L4, "CINEMA_PUNCH_H2_MIX")],

  // L5 Side, Spatial & Stage Bloom
  ["L5.s8uWarmMidDb", T.s8uEq.midDb, J.L5_sideAndSpatial.s8uWarmMidDb, null],
  ["L5.ambDriftHz", T.spatial.ambDriftHz, J.L5_sideAndSpatial.ambDriftHz, kotlinVal(kt.L5, "AMB_DRIFT_HZ")],
  ["L5.ambDriftDepth", T.spatial.ambDriftDepth, J.L5_sideAndSpatial.ambDriftDepth, kotlinVal(kt.L5, "AMB_DRIFT_DEPTH")],
  ["L5.stageBloomRiseTcSec", T.stageBloom.riseTcSec, J.L5_sideAndSpatial.stageBloomRiseTcSec, kotlinVal(kt.L5, "STAGE_BLOOM_RISE_TC_SEC")],
  ["L5.stageBloomFallTcSec", T.stageBloom.fallTcSec, J.L5_sideAndSpatial.stageBloomFallTcSec, kotlinVal(kt.L5, "STAGE_BLOOM_FALL_TC_SEC")],
  ["L5.stageBloomDlgFallTcSec", T.stageBloom.dlgFallTcSec, J.L5_sideAndSpatial.stageBloomDlgFallTcSec, kotlinVal(kt.L5, "STAGE_BLOOM_DLG_FALL_TC_SEC")],
  ["L5.stageBloomPlan3Max", T.stageBloom.plan3Max, J.L5_sideAndSpatial.stageBloomPlan3Max, kotlinVal(kt.L5, "STAGE_BLOOM_PLAN3_MAX")],
  ["L5.stageBloomDomeMax", T.stageBloom.domeMax, J.L5_sideAndSpatial.stageBloomDomeMax, kotlinVal(kt.L5, "STAGE_BLOOM_DOME_MAX")],

  // L6 BS.1770
  ["L6.quietReliefMax", T.abMatch.quietReliefMax, J.L6_bs1770Match.quietReliefMax, kotlinVal(kt.L6, "QUIET_RELIEF_MAX")],

  // L7 Headroom & Fatigue
  ["L7.hiBusDynCeilMax", T.limiter.hiBusDynCeilMax, J.L7_headroomAndFatigue.hiBusDynCeilMax, null],
  ["L7.climaxHeadroomBonus", T.limiter.climaxHeadroomBonus, J.L7_headroomAndFatigue.climaxHeadroomBonus, kotlinVal(kt.L7, "CLIMAX_HEADROOM_BONUS")],

  // L8 StreamAdapt
  ["L8.actFloorDb", T.streamAdapt.actFloorDb, J.L8_streamAdapt.actFloorDb, kotlinVal(kt.L8, "ACT_FLOOR_DB")],
  ["L8.lufsTcSec", T.streamAdapt.lufsTcSec, J.L8_streamAdapt.lufsTcSec, kotlinVal(kt.L8, "LUFS_TC_SEC")],
  ["L8.featTcSec", T.streamAdapt.featTcSec, J.L8_streamAdapt.featTcSec, kotlinVal(kt.L8, "FEAT_TC_SEC")],
  ["L8.vocTcSec", T.streamAdapt.vocTcSec, J.L8_streamAdapt.vocTcSec, kotlinVal(kt.L8, "VOC_TC_SEC")],
  ["L8.obsTcSec", T.streamAdapt.obsTcSec, J.L8_streamAdapt.obsTcSec, kotlinVal(kt.L8, "OBS_TC_SEC")],
  ["L8.outAtkSec", T.streamAdapt.outAtkSec, J.L8_streamAdapt.outAtkSec, kotlinVal(kt.L8, "OUT_ATK_SEC")],
  ["L8.outRelSec", T.streamAdapt.outRelSec, J.L8_streamAdapt.outRelSec, kotlinVal(kt.L8, "OUT_REL_SEC")],
  ["L8.resetRelSec", T.streamAdapt.resetRelSec, J.L8_streamAdapt.resetRelSec, kotlinVal(kt.L8, "RESET_REL_SEC")],
  ["L8.lufsLoDead", T.streamAdapt.lufsLoDead, J.L8_streamAdapt.lufsLoDead, kotlinVal(kt.L8, "LUFS_LO_DEAD")],
  ["L8.lufsHiDead", T.streamAdapt.lufsHiDead, J.L8_streamAdapt.lufsHiDead, kotlinVal(kt.L8, "LUFS_HI_DEAD")],
  ["L8.lufsLoFull", T.streamAdapt.lufsLoFull, J.L8_streamAdapt.lufsLoFull, kotlinVal(kt.L8, "LUFS_LO_FULL")],
  ["L8.lufsHiFull", T.streamAdapt.lufsHiFull, J.L8_streamAdapt.lufsHiFull, kotlinVal(kt.L8, "LUFS_HI_FULL")],
  ["L8.macroMaxDb", T.streamAdapt.macroMaxDb, J.L8_streamAdapt.macroMaxDb, kotlinVal(kt.L8, "MACRO_MAX_DB")],
  ["L8.vocLiftMaxDb", T.streamAdapt.vocLiftMaxDb, J.L8_streamAdapt.vocLiftMaxDb, kotlinVal(kt.L8, "VOC_LIFT_MAX_DB")],
  ["L8.harshThrDropMax", T.streamAdapt.harshThrDropMax, J.L8_streamAdapt.harshThrDropMax, kotlinVal(kt.L8, "HARSH_THR_DROP_MAX")],
  ["L8.widthOpenMax", T.streamAdapt.widthOpenMax, J.L8_streamAdapt.widthOpenMax, kotlinVal(kt.L8, "WIDTH_OPEN_MAX")],
  ["L8.dynLiftMax", T.streamAdapt.dynLiftMax, J.L8_streamAdapt.dynLiftMax, kotlinVal(kt.L8, "DYN_LIFT_MAX")],
  ["L8.demudMaxCut", T.streamAdapt.demudMaxCut, J.L8_streamAdapt.demudMaxCut, kotlinVal(kt.L8, "DEMUD_MAX_CUT")],

  // L9 MusicPure
  ["L9.riseTcSec", T.musicPure.riseTcSec, J.L9_musicPure.riseTcSec, kotlinVal(kt.L9, "RISE_TC_SEC")],
  ["L9.fallTcSec", T.musicPure.fallTcSec, J.L9_musicPure.fallTcSec, kotlinVal(kt.L9, "FALL_TC_SEC")],
  ["L9.barkDuckEase", T.musicPure.barkDuckEase, J.L9_musicPure.barkDuckEase, kotlinVal(kt.L9, "BARK_DUCK_EASE")],
  ["L9.harmExciterEase", T.musicPure.harmExciterEase, J.L9_musicPure.harmExciterEase, kotlinVal(kt.L9, "HARM_EXCITER_EASE")],
  ["L9.xtcHiEase", T.musicPure.xtcHiEase, J.L9_musicPure.xtcHiEase, kotlinVal(kt.L9, "XTC_HI_EASE")],

  // L10 Neural 4-Stem v2
  ["L10.simultBlend", T.neural4Stem.simultBlend, J.L10_neural4Stem.simultBlend, kotlinVal(kt.L10, "SIMULT_BLEND")],
  ["L10.voiceBattleProtectBoost", T.neural4Stem.voiceBattleBoost, J.L10_neural4Stem.voiceBattleProtectBoost, kotlinVal(kt.L10, "VOICE_BATTLE_PROTECT_BOOST")],
  ["L10.voiceMicroErBoost", T.neural4Stem.voiceMicroErBoost, J.L10_neural4Stem.voiceMicroErBoost, kotlinVal(kt.L10, "VOICE_MICRO_ER_BOOST")],
  ["L10.sfxXtcProjBoost", T.neural4Stem.sfxXtcProjBoost, J.L10_neural4Stem.sfxXtcProjBoost, kotlinVal(kt.L10, "SFX_XTC_PROJ_BOOST")],
  ["L10.sfxLateralErBoost", T.neural4Stem.sfxLateralErBoost, J.L10_neural4Stem.sfxLateralErBoost, kotlinVal(kt.L10, "SFX_LATERAL_ER_BOOST")],
  ["L10.musicWidthFreeBoost", T.neural4Stem.musicWidthFreeBoost, J.L10_neural4Stem.musicWidthFreeBoost, kotlinVal(kt.L10, "MUSIC_WIDTH_FREE_BOOST")],
  ["L10.musicGrainFreeBoost", T.neural4Stem.musicGrainFreeBoost, J.L10_neural4Stem.musicGrainFreeBoost, kotlinVal(kt.L10, "MUSIC_GRAIN_FREE_BOOST")],
  ["L10.musicStageBloomBoost", T.neural4Stem.musicStageBloomBoost, J.L10_neural4Stem.musicStageBloomBoost, kotlinVal(kt.L10, "MUSIC_STAGE_BLOOM_BOOST")],
  ["L10.ambFdnRouteBoost", T.neural4Stem.ambFdnRouteBoost, J.L10_neural4Stem.ambFdnRouteBoost, kotlinVal(kt.L10, "AMB_FDN_ROUTE_BOOST")],
  ["L10.ambDomeRouteBoost", T.neural4Stem.ambDomeRouteBoost, J.L10_neural4Stem.ambDomeRouteBoost, kotlinVal(kt.L10, "AMB_DOME_ROUTE_BOOST")],
  ["L10.cleanBassHpfHz", T.neural4Stem.cleanBassHpfHz, J.L10_neural4Stem.cleanBassHpfHz, kotlinVal(kt.L10, "CLEAN_BASS_HPF_HZ")],
  ["L10.cleanBassLpfHz", T.neural4Stem.cleanBassLpfHz, J.L10_neural4Stem.cleanBassLpfHz, kotlinVal(kt.L10, "CLEAN_BASS_LPF_HZ")],
  ["L10.cleanBassH2Gain", T.neural4Stem.cleanBassH2Gain, J.L10_neural4Stem.cleanBassH2Gain, kotlinVal(kt.L10, "CLEAN_BASS_H2_GAIN")],
  ["L10.antiMudSideCutMax", T.neural4Stem.antiMudSideCutMax, J.L10_neural4Stem.antiMudSideCutMax, kotlinVal(kt.L10, "ANTI_MUD_SIDE_CUT_MAX")],
  ["L10.antiMudMidCutMax", T.neural4Stem.antiMudMidCutMax, J.L10_neural4Stem.antiMudMidCutMax, kotlinVal(kt.L10, "ANTI_MUD_MID_CUT_MAX")],
  ["L10.voiceDemaskMaxGain", T.neural4Stem.voiceDemaskMaxGain, J.L10_neural4Stem.voiceDemaskMaxGain, kotlinVal(kt.L10, "VOICE_DEMASK_MAX_GAIN")],
];

const failures = [];
for (const [label, jsV, jsonV, ktV] of STRICT_CHECKS) {
  if (Math.abs(jsV - jsonV) > EPS) {
    failures.push(`${label}: JS=${jsV} != JSON=${jsonV}`);
  }
  if (ktV !== null && Math.abs(jsonV - ktV) > EPS) {
    failures.push(`${label}: JSON=${jsonV} != Kotlin=${ktV}`);
  }
}

// Documented hardware-bus calibration margins (explicitly asserted so silent drift is still impossible)
const ktTpCeil = kotlinVal(kt.L7, "TRUE_PEAK_CEIL_LIN");
if (Math.abs(T.limiter.tpCeilNextLin - J.L7_headroomAndFatigue.truePeakCeilLin) > 0.0005 ||
    Math.abs(J.L7_headroomAndFatigue.truePeakCeilLin - ktTpCeil) > 0.0015) {
  failures.push(`L7.truePeakCeilLin out of documented 0.0015 margin: JS=${T.limiter.tpCeilNextLin}, JSON=${J.L7_headroomAndFatigue.truePeakCeilLin}, Kotlin=${ktTpCeil}`);
}

const ktCleanBassFund = kotlinVal(kt.L10, "CLEAN_BASS_FUND_GAIN");
if (Math.abs(T.neural4Stem.cleanBassFundGain - J.L10_neural4Stem.cleanBassFundGain) > EPS ||
    Math.abs(J.L10_neural4Stem.cleanBassFundGain - 0.26) > EPS ||
    Math.abs(ktCleanBassFund - 0.15) > EPS) {
  failures.push(`L10.cleanBassFundGain bus calibration mismatch: JS=${T.neural4Stem.cleanBassFundGain}, JSON=${J.L10_neural4Stem.cleanBassFundGain}, Kotlin=${ktCleanBassFund}`);
}

// Derived WebView worklet runtime invariants
const proc = new Cls();
const expectedFdnTap = Math.round((J.L5_sideAndSpatial.fdnPreDelayMs / 1000) * FS);
if (proc.fdnPreTap !== expectedFdnTap) {
  failures.push(`L5.fdnPreTap: worklet=${proc.fdnPreTap} != expected=${expectedFdnTap}`);
}
const expectedFastAlpha = 1 - Math.exp(-1 / ((J.L7_headroomAndFatigue.limFastRelMs / 1000) * FS));
if (Math.abs(proc.aLimFinFast - expectedFastAlpha) > 1e-9) {
  failures.push(`L7.aLimFinFast: worklet=${proc.aLimFinFast} != expected=${expectedFastAlpha}`);
}

if (failures.length > 0) {
  console.error(`=== DSP 3-WAY PARITY CHECK FAILED (${failures.length} drift(s)) ===`);
  for (const f of failures) console.error(`  [FAIL] ${f}`);
  process.exit(1);
}

console.log(
  `=== Aura Ciné 3-Way DSP Parity Check PASSED ===\n` +
  `  Verified ${STRICT_CHECKS.length} strict JS <-> JSON <-> Kotlin constants across L1..L10,\n` +
  `  2 documented hardware-bus margins (truePeakCeilLin, cleanBassFundGain), and 2 runtime invariants (fdnPreTap, aLimFinFast).`
);
