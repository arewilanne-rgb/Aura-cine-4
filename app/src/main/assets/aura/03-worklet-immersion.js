class TraverseeImmersionWorklet extends AudioWorkletProcessor {
static get TUNING(){
if(!this._TUNING){
this._TUNING=Object.freeze({
// [LOOP 1] Plancher signal & dynamique douce
floor:Object.freeze({gateLoDb:-44,gateHiDb:-35,intimateLoDb:-26,intimateHiDb:-15,vGateLo:.00045,vGateHi:.0026,grainWhisperScale:1.25,grainShoutScale:.55}),
// [LOOP 2] Détection dialogue, anti-riser & masquage
dialogue:Object.freeze({tdDlgGuard:.90,tdActRelease:.25,percDlgGuard:.95,latPercDlgGuard:.22,bassSingProtect:.85,climaxGuardMax:.34}),
// [LOOP 4] Sub-bass, garde d'excursion & égalisation HP Tab S8 Ultra
sub:Object.freeze({excLpHz:58,excGuardMax:.90,excLo:.14,excHi:.34,harmBackoffMax:.28,subRoomBsFloor:.56,subRoomTotFloor:.58,subRoomTotLoDb:-6.5,subRoomTotHiDb:-0.5}),
s8uEq:Object.freeze({hpHz:58,lowHz:102,lowQ:1.00,lowDb:1.75,midHz:520,midQ:1.15,midDb:0.10,sideCut1Hz:1450,sideCut1Q:1.65,sideCut1Db:-0.85,sideCut2Hz:2850,sideCut2Q:1.60,sideCut2Db:-0.95,airHz:3900,airQ:1.40,airDb:0.50}),
// [LOOP 5] Espace latéral, Velvet 68/32 & protection fin de réplique intérieur
spatial:Object.freeze({tailLateCut:.68,tailFdnCut:.68,tailProtCut:.55,tailAmbCut:.70,gSidePDlgLock:.62,gSideADlgLock:.68,xtcLoTanh:.78,xtcHiTanh:.82,xtcLegacyTanh:.70,ambDriftHz:.035,ambDriftDepth:.03}),
// [LOOP 6] Alignement de sonie BS.1770 A/B (plage élargie + cibles artistiques par Look en Aura Next / Sur-Mesure)
abMatch:Object.freeze({minDb:-2.8,minDbNext:-6.8,maxDb:2.6,vManWeight:0.60,spCompWeight:0.06,lookTargetDb:Object.freeze([0.0,0.55,0.65,0.45,-1.25,0.45])}),
// [LOOP 7] Limiteur, anti-fatigue & sécurité de crête
limiter:Object.freeze({tpCeilLin:0.8912509381337456,tpCeilNextLin:0.8738,hiBusCeil:.98,hiBusDynCeilMax:1.65,climaxHeadroomBonus:.10,fatShieldMax:.38,fatLo:.115,fatHi:.25}),
// [LOOP 8] Auto-Adaptation Temps Réel de Flux (Next 11 Héritage HP & Sur-Mesure uniquement, 0 latence, zone morte cinéma)
streamAdapt:Object.freeze({actFloorDb:-42,lufsTcSec:3.6,featTcSec:2.8,vocTcSec:2.6,obsTcSec:0.85,outAtkSec:0.45,outRelSec:0.90,resetRelSec:0.14,lufsLoDead:-20.5,lufsHiDead:-15.0,lufsLoFull:-28.0,lufsHiFull:-9.5,macroMaxDb:2.2,vocLiftMaxDb:2.2,harshThrDropMax:0.24,widthInjectMax:0.38,widthOpenMax:0.30,dynLiftMax:0.20,herShareHiFloor:0.22,demudMaxCut:0.19}),
// [LOOP 9] Bascule Automatique Musique Pure & Confort V5 (Next 11 Héritage HP & Sur-Mesure uniquement)
musicPure:Object.freeze({riseTcSec:1.20,fallTcSec:0.25,barkDuckEase:0.70,harmExciterEase:0.45,xtcHiEase:0.12}),
v5Comfort:Object.freeze({biteMaxCut:0.22,doseRefLin:0.12589254117941673,doseMaxTiltCut:0.13,maxCumCutSpk:0.365,maxCumCutHp:0.288,hpFatMaxCut:0.25,hpDeessMaxCut:0.26,grainMixNext:0.022,grainMixHeritage:0.0,grainMixHp:0.0}),
// [BOOST+] Dynamic Stage Bloom, Cinema Punch (65-130 Hz + H2), Orchestral Tape H2 Luster & Micro-Attack Contrast (calMode >= 2 uniquement)
stageBloom:Object.freeze({riseTcSec:1.15,fallTcSec:0.65,dlgFallTcSec:0.35,plan3Max:0.14,domeMax:0.15}),
cinemaPunch:Object.freeze({bpHz:92,bpQ:1.45,h2BpHz:175,h2BpQ:1.10,atkSec:0.001,decSec:0.062,fundMix:0.48,h2Mix:0.18,hpScale:0.72,dlgDuck:0.62}),
orchGrain:Object.freeze({bpHz:225,bpQ:0.85,hpHz:160,mixNext:0.028,mixHeritage:0.0,mixHp:0.0}),
microAtt:Object.freeze({bpHz:2600,bpQ:0.70,atkSec:0.0008,fastRelSec:0.012,slowSec:0.038,decSec:0.018,maxGain:0.21}),
// [LOOP 10] Séparation Neuronale 4 Stems Temps Réel INT8 (AuraStemNet-v1, calMode >= 2 uniquement; 0.00e+0 sur v66/Actuel)
neural4Stem:Object.freeze({simultBlend:0.68,voiceBattleBoost:0.32,voiceMicroErBoost:0.36,sfxXtcProjBoost:0.46,sfxLateralErBoost:0.52,musicWidthFreeBoost:0.16,musicGrainFreeBoost:0.38,musicStageBloomBoost:0.24,ambFdnRouteBoost:0.44,ambDomeRouteBoost:0.48})
});
}
return this._TUNING;
}
static get NEURAL4STEM_MODEL(){
if(!this._NEURAL4STEM_MODEL){
this._NEURAL4STEM_MODEL=Object.freeze({
hidDim:48,
bandEdges:Object.freeze([40,120,220,360,540,780,1100,1500,2050,2750,3600,4700,6100,7900,10200,13000,16000]),
scales:Object.freeze([0.011693,0.003160576,0.00345148,0.002677341,0.00281622,0.006115971,0.005929241,0.004776241]),
biasScale:0.0001675677,
wB64:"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",
bB64:"gAKE/DAJqP3x/Sf6jfyaAW38EALcA8z/CwGI/p0CDwAUAoQATP1sBQX+LQWTB1AG2gA/A00FmQNCAZL9Bv8Z/Mj9LAJ/+gcCnP9I/B/6gQCDAhz9H/8UBDcDjQCaASIEnP6JWv9/W/3qKBoPS/ul9GdUOvloG7oI4Uj3/PUM5vpQOssbBTX9DNj+OvukIyRRKvIS+JlwHVzyBx90lQJj/hD+jhWyHYFz3PvWdnwMGTpUAN4UIjGvXn4E4O4LAUUaJAuX/3TsW/Wn8dIAXQILDlz+lwhL8Jr6D/lzCQcEpw0k/Zv5DPtB/fYAMgd3A5LshgZF/D38Yf2C92rqpA/dBa8GIQWn66cDbQ/77NwDtN5xAaABFQD2+tMLSRGVC6z+Vv5iAV35vvx4/NsDlgIwAssEGAjY/ur+vgicBacAifslBccGGfcn/RIGugC1+j0FiPUH/6IB/f3r/1H3HQN4AAkA/QVC+A8C7/y3BMn5KAYfAtz/CQKN/nL2lQXFAiQDgPk/AEUFOvaP+kD9Nwnq9Nf6VPUkC3j37P8E8nEJR/dWA8byTQWH+M0BOvVTBML8UgMD+fsBWvsOBlX9kP5x+8EFyv5K/wr9uwXX/w38wf5i/rACUvc2ASz98wK29mYCJwB7AQP21AIZAAABRPXbA1cAsAFb9cYDuQAkAgP12QI="
});
}
return this._NEURAL4STEM_MODEL;
}
static get PROFILES(){
if(!this._PROFILES){
const mk=(id,name,o)=>Object.freeze(Object.assign({id,name},o));
// [LOOP 3] Profils gelés par mode — v66 Pur (0) et Actuel (1) sont strictement isolés d'Aura Next (3) / Sur-Mesure (2)
const LEGACY_SHARED={isNext:false,nx:0,isCust:false,climaxGuardMax:.34,outTrimDrop:.16,subCeilBase:.76,loCeilSpk:.80,loCeilHp:.82,fKneeNext:false,vocBase:2.9,vocCap:5.4,vocLowVol:.28,vocModL:.48,vocVScaleMax:1.28,vocVfDom:.14,gChestBase:.22,gPresBase:.10,gAirCBase:.08,gAirABase:.10,ambCalmBase:.14,dlgDuckABase:.08,gAmbMin:.78,gcMaxBase:1.98,gpMin:.68,gaMin:.70,midAmbRecessMin:.52,midAmbRecessBase:.18,sideAmbOpenBase:.16,sideLatBase:.18,wsDlgMask:.92,pfSideWBase:.16,pfSideWD20:.48,velvetBase:.56,rearWantBase:.46,rearBase:.20,domeBase:.20,xtcBase:.28,xtcEmo:.24,xtcFan:.10,xtcAct:.06,xtcCon:.06,subScaleMax:1.55,harmBassBase:.64,bassBodyBase:.32,harmDlgDuck:.52,bodyDlgDuck:.48,punchDlgDuck:.52,hpSubDlgDuck:.18,bAttDlgDuck:.88,bWaveDlgDuck:.82,bGateDlgDuck:.90,tdAdbBase:2.9,detMaxBase:8.2,vAutoWeight:0.20,spCompActive:false,maxUnmaskCap:.38,maxUnmaskBase:.22,maxUnmaskMod:.16,barkMrLo:.18,barkMrHi:1.9,lvlClimbLo:.050,lvlClimbHi:.17,attScaleTdB:1.2};
const NEXT_SHARED={isNext:true,nx:1,climaxGuardMax:.18,outTrimDrop:.12,subCeilBase:.65,loCeilSpk:.67,loCeilHp:.85,fKneeNext:true,vocBase:3.05,vocCap:5.4,vocLowVol:.20,vocModL:.32,vocVScaleMax:1.22,vocVfDom:.10,gChestBase:.18,gPresBase:.33,gAirCBase:.16,gAirABase:.13,ambCalmBase:.10,dlgDuckABase:.10,gAmbMin:.74,gcMaxBase:2.45,gpMin:.68,gaMin:.70,midAmbRecessMin:.42,midAmbRecessBase:.26,sideAmbOpenBase:.28,sideLatBase:.35,wsDlgMask:.52,pfSideWBase:.64,pfSideWD20:.30,velvetBase:.66,rearWantBase:.60,rearBase:.25,domeBase:.25,xtcBase:.46,xtcEmo:.31,xtcFan:.17,xtcAct:.17,xtcCon:.13,subScaleMax:1.32,harmBassBase:.61,bassBodyBase:.44,harmDlgDuck:.22,bodyDlgDuck:.20,punchDlgDuck:.15,hpSubDlgDuck:.42,bAttDlgDuck:.28,bWaveDlgDuck:.22,bGateDlgDuck:.30,tdAdbBase:3.5,detMaxBase:4.2,vAutoWeight:0.34,spCompActive:true,maxUnmaskCap:.58,maxUnmaskBase:.38,maxUnmaskMod:.20,barkMrLo:.14,barkMrHi:1.45,lvlClimbLo:.085,lvlClimbHi:.22,attScaleTdB:.65};
this._PROFILES=Object.freeze([
mk(0,"v66",Object.assign({},LEGACY_SHARED,{isV66:true,cVoiceBase:.72,cSighFixed:.78,cPlaneFixed:0,cAmbFixed:.86,cSubFixed:.90,ambWarmLeakBase:.35,detRel:.12,modGateLo:.08,modGateHi:.24})),
mk(1,"current",Object.assign({},LEGACY_SHARED,{isV66:false,cVoiceBase:1.0,cSighFixed:null,cPlaneFixed:null,cAmbFixed:null,cSubFixed:null,ambWarmLeakBase:.18,detRel:.18,modGateLo:.065,modGateHi:.21})),
mk(2,"custom",Object.assign({},NEXT_SHARED,{isV66:false,isCust:true,cVoiceBase:1.0,cSighFixed:null,cPlaneFixed:null,cAmbFixed:null,cSubFixed:null,ambWarmLeakBase:.08,detRel:.18,modGateLo:.065,modGateHi:.21})),
mk(3,"next",Object.assign({},NEXT_SHARED,{isV66:false,isCust:false,cVoiceBase:1.0,cSighFixed:null,cPlaneFixed:null,cAmbFixed:null,cSubFixed:null,ambWarmLeakBase:.08,detRel:.18,modGateLo:.065,modGateHi:.21}))
]);
}
return this._PROFILES;
}
static get parameterDescriptors(){return[["immersion",.75,1.5],["voice",.6,1.5],["bloom",.7,1],["reflections",.14,1],["subBody",.24,.5],["speakerMode",1,1],["dolby20",0,1],["volNorm",.6,1],["lookMode",0,5]].map(([name,defaultValue,maxValue])=>({name,defaultValue,minValue:0,maxValue,automationRate:"k-rate"}));}
constructor(options){
super();
// Héritage is opt-in per graph. Direct worklet clients retain the Next 10 contract.
this.useHeritage=!!(options&&options.processorOptions&&options.processorOptions.heritage);
this.useStreamAdapt=!!(options&&options.processorOptions&&options.processorOptions.streamAdapt);
this.heritage=false;
this.hMotion=0;this.hDepth=0;this.hImpact=0;this.hRelSm=1;
const fs=typeof sampleRate==="number"&&sampleRate>0?sampleRate:48000;
const pS=s=>1-Math.exp(-1/(s*fs)),pHz=f=>1-Math.exp(-2*Math.PI*f/fs);
const mkAp=fc=>{const t=Math.tan(Math.PI*Math.min(fc,fs*.44)/fs);return(t-1)/(t+1);};
const T=TraverseeImmersionWorklet.TUNING;
this.tuning=T;
this.fs=fs;this.inited=false;this.byp=false;this.refBypass=false;this.disposed=false;this.idleSamples=0;this.idleCleared=false;this.idleLimit=Math.round(1.6*fs);this.diagCount=0;
this.wakeFadeLen=Math.max(1,Math.round(.024*fs));this.wakeFadeRem=0;this.wakeFadeArm=false;this.wakeTrLen=Math.max(1,Math.round(.045*fs));this.wakeTrSamples=0;this.wasDeepSilence=false;
this.calMode=3;this.prof=TraverseeImmersionWorklet.PROFILES[3];
// Registres scalaires pré-alloués pour découpage des étages temps réel (0 allocation par échantillon)
this._gPre=1;this._gPercPre=1;this._gPercPreL=1;this._gPercPreR=1;
this._loL=0;this._loR=0;this._hiL=0;this._hiR=0;this._finL=0;this._finR=0;this.vocStrictGate=0;this._gSideD20=1;this._gCocon=0;this._gAirA=0;this._sfWOpen=0;this._sideHeadroom=1;this._arcAbHeadroom=1;this._h=new Float64Array(128);
this.calVoiceBody=1;this.calSighDetail=1;this.calPlaneSep=1;this.calAmbClarity=1;this.calSubImpact=1;
this.calImpactAttack=1;this.calImpactBody=1;
this.tCalVoice=1;this.tCalSigh=1;this.tCalPlane=1;this.tCalAmb=1;this.tCalSub=1;
this.tCalImpAtk=1;this.tCalImpBody=1;
this.dialoguePriority=true;this.hrtfProfile=0;this.cpuQualityTier=2;this.tierFdnMix=1;this.tierHiMix=1;this.tierVnMidMix=1;this.tierVnLateMix=1;this.tierVnScale=1;
this.distS=.55;this.tDist=.55;this.tSpkHalf=0;this.poseX=0;this.tPoseX=0;this.xtcCalOffsetUs=0;this.xtcTauUs=137;this.xtcTapFL=6.5;this.xtcTapFR=6.5;this.xtcIldL=1;this.xtcIldR=1;
this.impactAttackMs=6.0;this.impactBodyMs=75.0;this.userCustomImpactAtk=false;this.userCustomImpactBody=false;this.effImpactAtkMs=6.0;this.effImpactBodyMs=75.0;this.strictRef=false;this.strictRefMix=0;
this.scIntime=0;this.scDlg=1;this.scMusic=0;this.scAction=0;this.scName="dialogue";
this.dolbyAssist=0;this.hudOpen=false;this.elevScore=0;this.calmBed=0;
this.climaxBonusSm=0;this.aClimaxAtk=pS(.080);this.aClimaxRel=pS(.450);
this.ambDriftPhase=0;this.ambDriftInc=2*Math.PI*T.spatial.ambDriftHz/fs;
// Calibration acoustique dédiée 4 haut-parleurs Galaxy Tab S8 Ultra (actif uniquement en Aura Next / Sur-Mesure sur HP intégrés)
this.s8uCalEnabled=true;this.isLandscape=true;this.s8uMix=0;
// Affinage naturel voix parlée (strictement isolé sur Aura Next calMode===3 + HP intégrés, transition lissée 18 ms, réversible)
this.voiceNaturalSpk=true;this.nextVoiceSpkMix=0;this.vocRichSm=0;
// Auto-EQ acoustique pièce 5 bandes mesuré au micro (140, 320, 750, 1800, 4200 Hz, ±3,5 dB max, +1,5 dB max @ 4,2 kHz, HP uniquement)
this.roomEqEnabled=false;this.roomEqNonZero=false;this.roomEqMix=0;
this.roomEqBands=new Float64Array(5);this.roomEqC=new Float64Array(25);this.roomEqSL=new Float64Array(20);this.roomEqSR=new Float64Array(20);
for(let bi=0;bi<5;bi++){this.roomEqC[bi*5]=1;}
// Respiration dynamique de scène (0: Désactivé, 1: Cinéma naturel, 2: Spectaculaire) — modulée uniquement sur l'espace, zéro pompage vocal
this.respirationMode=1;this.sceneResp=0;
// Mode Nuit doux (voix calmes relevées, pics/impacts apaisés, strictement Next/Sur-Mesure)
this.nightMode=false;this.nightS=0;
// Alignement de sonie perçue A/B en temps réel (ITU-R BS.1770 K-pondéré, anti-pompage, suivi multi-Look Next/Custom)
this.abMatch=1;this.abLock=false;this.abExtDb=0;this.abSettleBlk=Math.max(4,Math.round(.14*fs/128));this.abPrevLookId=0;
this.abModeDelta=new Float64Array([0.0,0.0,1.2,1.2]);
this.abInPwrM=new Float64Array(4);this.abOutPwrM=new Float64Array(4);this.abModeInit=new Float64Array(4);
this.abLookDelta=new Float64Array(12);this.abLookInPwr=new Float64Array(12);this.abLookOutPwr=new Float64Array(12);this.abLookInit=new Float64Array(12);
this.abInKwRing=new Float64Array(16);this.abInKwW=0;
this.abGainDb=0;this.abGainLin=1;this.abGainTgt=1;this.abLockedDb=0;this.abAlphaLin=pS(.040);this.abAlphaNext=pS(.180);
this.abLastDelta=0;
// Métriques objectives temps réel (Facteur de crête entrée/sortie, True-Peak 4x, LUFS, Corrélation, Largeur stéréo, Gain-Sharing)
this.inPkFast=0;this.inPwrSlow=1e-9;this.inCrestLin=1.6;this.inCrestDb=4.1;
this.outPkFast=0;this.outPwrSlow=1e-9;this.outCrestLin=1.6;this.outCrestDb=4.1;
this.aPkAtk=pS(.0004);this.aPkRel=pS(.520);this.aPwrSlow=pS(.160);
this.tpMax=0;this.tpPrev1L=0;this.tpPrev2L=0;this.tpPrev1R=0;this.tpPrev2R=0;this.truePeakDb=-96;
this.corrSumLR=0;this.corrSumLL=1e-12;this.corrSumRR=1e-12;this.corrSumMid=1e-12;this.corrSumSide=0;
this.correlation=1;this.stereoWidth=0;this.lufsIn=-24;this.lufsOut=-24;
this.shareLo=1;this.shareHi=1;this.shareMinHi=1;this.aShareAtk=pS(.0004);this.aShareRel=pS(.032);
// [LOOP 8] États scalaires du Profileur de Flux Temps Réel (0 allocation, actif uniquement Next 11 Héritage & Sur-Mesure)
this.sfConf=0;this.sfLufsSlow=-18;this.sfCrestSlow=11;this.sfPeakSlow=0;this.sfWidthSlow=.28;this.sfWidthObs=0;this.sfVocBrightSlow=.32;this.sfVocMaskSlow=.5;this.sfVocObs=0;this.sfHarshSlow=.08;
this.sfMacroGainDb=0;this.sfVoiceLift=0;this.sfVoiceDark=0;this.sfHarshAssist=0;this.sfWidthBoost=0;this.sfDynLift=0;this.sfResetRem=0;this.sfTrimLin=1;
if(this.port){this.port.onmessage=e=>{const d=e.data;if(!d)return;if(d.dispose)this.disposed=true;if(d.streamAdapt!==undefined){const prevSa=this.useStreamAdapt;this.useStreamAdapt=!!d.streamAdapt;if(!this.useStreamAdapt&&prevSa&&!this.heritage)this._resetStreamProfiler(true);}if(d.streamReset)this._resetStreamProfiler(false);if(d.refBypass!==undefined)this.refBypass=!!d.refBypass;if(d.strictRef!==undefined)this.strictRef=!!d.strictRef;if(isFinite(+d.dist))this.tDist=Math.max(.30,Math.min(1.10,+d.dist));if(isFinite(+d.spkHalf))this.tSpkHalf=+d.spkHalf>.05?Math.max(.10,Math.min(.22,+d.spkHalf)):0;if(isFinite(+d.impactAttackMs)){this.userCustomImpactAtk=true;this.impactAttackMs=Math.max(3,Math.min(10,+d.impactAttackMs));this.effImpactAtkMs=this.impactAttackMs;this.tdDecA=Math.exp(-1/((.0055*this.impactAttackMs)*this.fs));}if(isFinite(+d.impactBodyMs)){this.userCustomImpactBody=true;this.impactBodyMs=Math.max(40,Math.min(120,+d.impactBodyMs));this.effImpactBodyMs=this.impactBodyMs;this.bDec=Math.exp(-1/((this.impactBodyMs*.00072)*this.fs));}if(isFinite(+d.poseX))this.tPoseX=Math.max(-.28,Math.min(.28,+d.poseX));if(d.pose&&typeof d.pose==="object"){if(isFinite(+d.pose.d))this.tDist=Math.max(.30,Math.min(1.10,+d.pose.d));if(isFinite(+d.pose.x))this.tPoseX=Math.max(-.28,Math.min(.28,+d.pose.x));}if(isFinite(+d.xtcCalUs))this.xtcCalOffsetUs=Math.max(-60,Math.min(60,+d.xtcCalUs));if(d.dialoguePriority!==undefined)this.dialoguePriority=!!d.dialoguePriority;if(isFinite(+d.hrtfProfile))this.hrtfProfile=Math.max(0,Math.min(2,Math.round(+d.hrtfProfile)));if(isFinite(+d.cpuQualityTier))this.cpuQualityTier=Math.max(0,Math.min(2,Math.round(+d.cpuQualityTier)));if(d.dolbyAssist!==undefined)this.dolbyAssist=d.dolbyAssist?1:0;if(d.hudOpen!==undefined)this.hudOpen=!!d.hudOpen;if(d.s8uCal!==undefined)this.s8uCalEnabled=!!d.s8uCal;if(d.voiceNaturalSpk!==undefined)this.voiceNaturalSpk=!!d.voiceNaturalSpk;if(d.roomEqOn!==undefined)this.roomEqEnabled=!!d.roomEqOn;if(Array.isArray(d.roomEq)&&d.roomEq.length===5)this.setRoomEq(d.roomEq);if(isFinite(+d.respiration))this.respirationMode=Math.max(0,Math.min(2,Math.round(+d.respiration)));if(d.nightMode!==undefined)this.nightMode=!!d.nightMode;if(d.landscape!==undefined)this.isLandscape=!!d.landscape;if(d.abMatch!==undefined)this.abMatch=d.abMatch?1:0;if(d.abLock!==undefined){const wantLk=!!d.abLock;if(wantLk&&!this.abLock)this.abLockedDb=this.abGainDb;this.abLock=wantLk;}if(isFinite(+d.abExtDb))this.abExtDb=Math.max(-4,Math.min(6,+d.abExtDb));if(d.cal){const c=d.cal,prevM=this.calMode;if(c.mode==="ref"){this.refBypass=true;}else{if(d.refBypass===undefined)this.refBypass=false;if(c.mode==="v66"||c.mode===0)this.calMode=0;else if(c.mode==="current"||c.mode===1)this.calMode=1;else if(c.mode==="custom"||c.mode===2)this.calMode=2;else this.calMode=3;}this.prof=TraverseeImmersionWorklet.PROFILES[this.calMode&3];if(this.calMode!==prevM){this.abSettleBlk=Math.max(4,Math.round(.14*this.fs/128));if(this.calMode<2)this._resetStreamProfiler(true);}if(isFinite(+c.voiceBody))this.tCalVoice=Math.max(.5,Math.min(1.8,+c.voiceBody));if(isFinite(+c.sighDetail))this.tCalSigh=Math.max(.4,Math.min(1.8,+c.sighDetail));if(isFinite(+c.planeSep))this.tCalPlane=Math.max(.5,Math.min(1.8,+c.planeSep));if(isFinite(+c.ambClarity))this.tCalAmb=Math.max(.5,Math.min(1.8,+c.ambClarity));if(isFinite(+c.subImpact))this.tCalSub=Math.max(.5,Math.min(1.8,+c.subImpact));if(isFinite(+c.impactAttack))this.tCalImpAtk=Math.max(.5,Math.min(1.8,+c.impactAttack));if(isFinite(+c.impactBody))this.tCalImpBody=Math.max(.5,Math.min(1.8,+c.impactBody));if(c.dialoguePriority!==undefined)this.dialoguePriority=!!c.dialoguePriority;if(isFinite(+c.hrtfProfile))this.hrtfProfile=Math.max(0,Math.min(2,Math.round(+c.hrtfProfile)));}};}
this.finalLimitSamples=0;
// Coefficients K-weighting ITU-R BS.1770-4 (pré-filtre +4 dB @ 1,68 kHz + passe-haut RLB @ 38 Hz, exact @ fs)
{const K1=Math.tan(Math.PI*1681.974450955533/fs),Vh=1.584864701130855,Vb=Math.pow(Vh,0.4996667741545416),Q1=0.7071752369554196,d1=1+K1/Q1+K1*K1;
this.kw1=[((Vh+Vb*K1/Q1+K1*K1)/d1),(2*(K1*K1-Vh)/d1),((Vh-Vb*K1/Q1+K1*K1)/d1),(2*(K1*K1-1)/d1),((1-K1/Q1+K1*K1)/d1)];
const K2=Math.tan(Math.PI*38.13547087602444/fs),Q2k=0.5003270373238773,d2=1+K2/Q2k+K2*K2;
this.kw2=[1/d2,-2/d2,1/d2,(2*(K2*K2-1)/d2),((1-K2/Q2k+K2*K2)/d2)];
this.kwS=new Float64Array(32);}
// Banc biquad dédié 4 haut-parleurs Samsung Galaxy Tab S8 Ultra (coefficients centralisés dans TUNING.s8uEq)
this.s8uC=new Float64Array(30);this.s8uSL=new Float64Array(24);this.s8uSR=new Float64Array(24);
{const eq=T.s8uEq,mkPk=(idx,fc,q,db)=>{const w=2*Math.PI*Math.min(fc,fs*.44)/fs,cs=Math.cos(w),A=Math.pow(10,db/40),al=Math.sin(w)/(2*q),a0=1+al/A,o=idx*5;this.s8uC[o]=(1+al*A)/a0;this.s8uC[o+1]=-2*cs/a0;this.s8uC[o+2]=(1-al*A)/a0;this.s8uC[o+3]=-2*cs/a0;this.s8uC[o+4]=(1-al/A)/a0;};
const wHp=2*Math.PI*Math.min(eq.hpHz,fs*.44)/fs,cHp=Math.cos(wHp),aHp=Math.sin(wHp)/(2*.7071067811865476),a0Hp=1+aHp;
this.s8uC[0]=(1+cHp)/(2*a0Hp);this.s8uC[1]=-(1+cHp)/a0Hp;this.s8uC[2]=this.s8uC[0];this.s8uC[3]=-2*cHp/a0Hp;this.s8uC[4]=(1-aHp)/a0Hp;
mkPk(1,eq.lowHz,eq.lowQ,eq.lowDb);mkPk(2,eq.midHz,eq.midQ,eq.midDb);mkPk(3,eq.sideCut1Hz,eq.sideCut1Q,eq.sideCut1Db);mkPk(4,eq.sideCut2Hz,eq.sideCut2Q,eq.sideCut2Db);mkPk(5,eq.airHz,eq.airQ,eq.airDb);}
// 60 biquads Float64 propres (0-41 historiques inchangés + 42-53 V5 + 54-59 Boost+ isolés calMode>=2) :
this.bqC=new Float64Array(300);this.bqS=new Float64Array(240);
const Q2=.7071067811865476,QB1=.541196100146197,QB2=1.3065629648763766;
[[0,250,Q2],[1,1500,Q2],[1,1500,Q2],[1,210,Q2],[1,210,Q2],[1,210,Q2],[1,210,Q2],[0,210,Q2],[0,210,Q2],[0,210,Q2],[0,210,Q2],[0,50,QB1],[0,50,QB2],[0,50,QB1],[0,50,QB2],[2,46,1.55],[2,74,1.75],[2,96,1.08],[2,88,.98],[2,760,.75],[2,1150,.90],[1,95,Q2],[2,94,1.12],[2,1150,.90],[2,162,.95],[2,2750,1.35],[2,2750,1.35],[1,140,Q2],[0,210,Q2],[0,210,Q2]].forEach((a,i)=>this.setF(i,a[0],a[1],a[2],fs));
this.setPk(30,3650,1.50,-2.0,fs);this.setPk(31,3650,1.50,-2.0,fs);this.xtcRegHz=3650;
this.setF(32,2,245,1.10,fs);this.setF(33,0,120,Q2,fs);
this.setF(34,0,1200,Q2,fs);this.setAp(35,3200,.70,fs);this.setAp(36,4800,.70,fs);
this.setF(37,1,48,Q2,fs);
this.setF(38,2,3050,1.00,fs);this.setF(39,2,3050,1.00,fs);
this.setF(40,2,285,1.0,fs);
this.setF(41,2,122,.95,fs);
// Slots V5 isolés (jamais utilisés sur v66/Actuel)
this.setF(42,2,5000,1.40,fs);this.setF(43,2,5000,1.40,fs);
this.setF(44,2,235,1.15,fs);this.setF(45,2,235,1.15,fs);
this.setF(46,2,6600,2.10,fs);this.setF(47,2,6600,2.10,fs);
this.setF(48,2,1950,1.65,fs);this.setF(49,2,1950,1.65,fs);
this.setF(50,2,620,.70,fs);this.setF(51,2,620,.70,fs);
this.setF(52,2,3400,1.10,fs);this.setF(53,2,3400,1.10,fs);
// Slots Boost+ isolés (jamais utilisés sur v66/Actuel): 54-55 Cinema Punch, 56-57 Orchestral Tape H2, 58-59 Micro-Attack
this.setF(54,2,T.cinemaPunch.bpHz,T.cinemaPunch.bpQ,fs);this.setF(55,2,T.cinemaPunch.h2BpHz,T.cinemaPunch.h2BpQ,fs);
this.setF(56,2,T.orchGrain.bpHz,T.orchGrain.bpQ,fs);this.setF(57,0,T.orchGrain.hpHz,Q2,fs);
this.setF(58,2,T.microAtt.bpHz,T.microAtt.bpQ,fs);this.setF(59,2,T.microAtt.bpHz,T.microAtt.bpQ,fs);
this.cinemaPunchEnv=0;this.cpSigEnv=0;this.aCpAtk=pS(T.cinemaPunch.atkSec);this.cpDec=Math.exp(-1/(T.cinemaPunch.decSec*fs));this.aCpSigAtk=pS(.004);this.aCpSigRel=pS(.050);
this.orchComplex=0;this.orchGrainEnv=0;this.orchSideEnv=0;this.sigFloorGateSm=0;this.lastRiserVeto=1;this.pureRiserVeto=1;this.sbMusicScore=0;
this.mAttFL=0;this.mAttSL=0;this.mAttEnvL=0;this.mAttFR=0;this.mAttSR=0;this.mAttEnvR=0;
this.aMAttFA=pS(T.microAtt.atkSec);this.aMAttFR=pS(T.microAtt.fastRelSec);this.aMAttS=pS(T.microAtt.slowSec);this.mAttDec=Math.exp(-1/(T.microAtt.decSec*fs));
this.grainEnv=0;this.grainMidEnv=0;this.aGrainAtk=pS(.012);this.aGrainRel=pS(.090);
this.subFundEnv=0;this.midBassEnv=0;this.harmBackoff=1;this.aBassSenseAtk=pS(.012);this.aBassSenseRel=pS(.085);
this.musDepth=0;
this.excEnv=0;this.excOutEnv=0;this.excLpL=0;this.excLpR=0;this.excLpA=pHz(T.sub.excLpHz);this.aExcAtk=pS(.008);this.aExcRel=pS(.095);
this.fatFastEnv=0;this.fatSlowEnv=0;this.fatShieldSm=0;
this.fatHpFastEnv=0;this.fatHpSlowEnv=0;this.fatHpShieldSm=0;
this.deessEnvL=0;this.deessEnvR=0;this.deessDuckL=0;this.deessDuckR=0;this.aDeessAtk=pS(.0025);this.aDeessRel=pS(.042);
this.aFatFA=pS(.025);this.aFatFR=pS(.140);this.aFatSA=pS(1.600);this.aFatSR=pS(.800);
this.biteEnv=0;this.biteMidEnv=0;this.biteMidEnvL=0;this.biteMidEnvR=0;this.biteCutSm=0;this.aBiteAtk=pS(.035);this.aBiteRel=pS(.160);
this.deboxEnv=0;this.deboxBodyEnv=0;this.deboxCutSm=0;this.aDeboxAtk=pS(.045);this.aDeboxRel=pS(.240);
this.fatDose=0;this.aDoseUp=pS(30.0);this.aDoseDn=pS(18.0);this.doseLpL=0;this.doseLpR=0;this.doseLpA=pHz(3000);
this.erAirLpL=0;this.erAirLpR=0;this.erAirLpA=pHz(5200);
this.midEarlyLpL=0;this.midEarlyLpR=0;this.midEarlyLpA=pHz(3900);
// Déphaseurs 90° exacts (v66/Actuel fixe + Hilbert large-bande 8e ordre 35-105 Hz @ 90°±1,5° pour Aura Next)
this.apB1=mkAp(46);this.apB1X=0;this.apB1Y=0;
this.apB2=mkAp(74);this.apB2X=0;this.apB2Y=0;
this.apTV=mkAp(480);this.apTVX=0;this.apTVY=0;
this.hC0=new Float64Array([mkAp(3.4),mkAp(34),mkAp(340),mkAp(3400)]);
this.hC1=new Float64Array([mkAp(10.75),mkAp(107.5),mkAp(1075),mkAp(10750)]);
this.hX0=new Float64Array(4);this.hY0=new Float64Array(4);this.hX1=new Float64Array(4);this.hY1=new Float64Array(4);
this.h3X0=new Float64Array(4);this.h3Y0=new Float64Array(4);this.h3X1=new Float64Array(4);this.h3Y1=new Float64Array(4);
this.hfLp2k=0;this.hfLp2kA=pHz(2000);this.hfEnvF=0;this.hfEnvS=0;
// Paramètres lissés + contrôle motionBus (6 ch : depth, music, voiceG, lat, shot, sceneCut)
this.aPar=pS(.018);this.aCtrl=pS(.045);this.aCtrlCut=pS(.009);this.cutRelSamples=0;this.cutRelLen=Math.round(.048*fs);this.cutPend=false;
this.immS=.75;this.voiceS=.6;this.bloomS=.7;this.reflS=.14;this.subS=.24;this.spkMix=1;this.d20Mix=0;this.volS=.6;
this.wFan=0;this.wAct=0;this.wEmo=0;this.wVoi=0;this.wCon=0;this.activeDrive=1;
this.ctrlDepth=0;this.ctrlMusic=0;this.ctrlVoiceG=0;this.ctrlLat=0;this.ctrlShot=0;
// Pitch-glide tracker + suivi fondamental f0 & détection changement de locuteur (speakerChange)
this.ptDec=Math.max(1,Math.round(fs/8000));this.ptFd=fs/this.ptDec;this.ptPh=0;this.ptCnt=0;
this.ptHop=Math.max(1,Math.round(.01*this.ptFd));this.ptW=Math.round(.03*this.ptFd);
this.ptLmin=Math.max(2,Math.floor(this.ptFd/444));this.ptLmax=Math.ceil(this.ptFd/84);
this.ptBuf=new Float32Array(1024);this.ptWr=0;this.ptC=new Float64Array(this.ptLmax+3);this.ptLin=new Float64Array(this.ptW+this.ptLmax+4);this.ptMaxE=1e-9;
this.ptRn=0;this.ptRS=0;this.ptRT=0;this.ptRTT=0;this.ptRTY=0;this.ptRMin=0;this.ptRMax=0;this.ptPrev=0;
this.ptGl=0;this.ptSd=0;this.ptCs=0;this.ptSn=0;this.ptCw=0;this.ptDk=Math.exp(-.01/1.4);this.ptDk3=Math.exp(-.01/3);
this.pConfT=0;this.pConf=0;this.tuneSing=0;this.ptTPen=0;
this.ptF0Hz=0;this.ptLastVoicedS=0;this.speakerChange=0;this.speakerCount=0;
// STFT 3-Flux Orthogonale (512 @ 44.1/48k, 1024 @ 88.2/96k, 2048 @ 192k -> latence exacte vfN)
const N=fs>96000?2048:fs>50000?1024:512,H=N>>1;
this.vfN=N;this.vfH=H;this.vfNM=N-1;this.inW=0;this.hopCnt=0;
this.inL=new Float32Array(N);this.inR=new Float32Array(N);
this.accL=new Float64Array(N);this.accR=new Float64Array(N);this.accS=new Float64Array(N);this.accW=new Float64Array(N);
this.re=new Float64Array(N);this.im=new Float64Array(N);this.re2=new Float64Array(N);this.im2=new Float64Array(N);
this.win=new Float64Array(N);for(let j=0;j<N;j++)this.win[j]=Math.sqrt(.5*(1-Math.cos(2*Math.PI*j/N)));
this.br=new Uint16Array(N);{let bits=0;while((1<<bits)<N)bits++;for(let j=0;j<N;j++){let x=j,y=0;for(let b=0;b<bits;b++){y=(y<<1)|(x&1);x>>=1;}this.br[j]=y;}}
this.cosT=new Float64Array(H);this.sinT=new Float64Array(H);for(let j=0;j<H;j++){this.cosT[j]=Math.cos(2*Math.PI*j/N);this.sinT[j]=Math.sin(2*Math.PI*j/N);}
// Anticipateur d'impacts Lookahead + Discriminateur Anti-Riser/Swell (tdM 14 ms)
const tdLen=N*2;this.tdMask=tdLen-1;this.tdBuf=new Float32Array(tdLen).fill(1);this.tdBufP=new Float32Array(tdLen).fill(1);this.tdBufPL=new Float32Array(tdLen).fill(1);this.tdBufPR=new Float32Array(tdLen).fill(1);this.tdW=0;this.tdOff=N-(N>>3);
this.tdLp=0;this.tdB=0;this.tdF=0;this.tdM=0;this.tdS=0;this.tdA=0;this.tdSu=0;this.tdAdb=2.5;this.tdSdb=1.2;
this.riserRamp=0;this.aRiserUp=pS(.024);this.aRiserDn=pS(.060);
this.tdLpA=pHz(160);this.tdAF=pS(.0005);this.tdRF=pS(.014);this.tdAM=pS(.014);this.tdRM=pS(.045);this.tdAS=pS(.050);this.tdRS=pS(.38);
this.tdDecA=Math.exp(-1/(.044*fs));this.tdSuUp=pS(.022);this.tdSuDn=pS(.18);
this.pLp=0;this.pLpA=pHz(220);this.pF=0;this.pS=0;this.pAtt=0;this.pAdb=1.35;
this.pLpL=0;this.pEnvFL=0;this.pEnvSL=0;this.pAttL=0;this.pLpR=0;this.pEnvFR=0;this.pEnvSR=0;this.pAttR=0;
this.pFA=pS(.0006);this.pFR=pS(.013);this.pSA=pS(.045);this.pSR=pS(.18);this.pDec=Math.exp(-1/(.024*fs));
// Tables spectrales pré-calculées (v66 + bande soupirs 8,2 kHz + indices Pinna profondeur avant/arrière & HRTF casque Aura Next)
const binHz=fs/N,hopS=H/fs;this.hopS=hopS;
this.kLo=Math.max(2,Math.round(180/binHz));this.kVocLo=Math.max(1,Math.round(95/binHz));this.kHi=Math.min(H-1,Math.round(14500/binHz));
this.barkIdx=new Int8Array(H).fill(-1);
this.barkLo=new Int8Array(H).fill(-1);this.barkHi=new Int8Array(H).fill(-1);this.barkWLo=new Float32Array(H);this.barkWHi=new Float32Array(H);
this.wVoc=new Float32Array(H);this.wVocMask=new Float32Array(H);this.wChest=new Float32Array(H);this.wVocSub=new Float32Array(H);this.wLowMid=new Float32Array(H);this.wPres=new Float32Array(H);this.wAir=new Float32Array(H);
this.wHarsh=new Float32Array(H);this.wSib=new Float32Array(H);this.wChas=new Float32Array(H);this.wSide=new Float32Array(H);
this.wWarm=new Float32Array(H);this.wCoc=new Float32Array(H);this.wDet=new Float32Array(H);
this.wPinnaFar=new Float32Array(H);this.wFrontNear=new Float32Array(H);
this.wElevUp=new Float32Array(H);this.wElevDip=new Float32Array(H);this.wElevAir=new Float32Array(H);
this.wV66Pres=new Float32Array(H);this.wS8uComp=new Float32Array(H);
this.wHrtfConcha=new Float32Array(H);this.wHrtfNotch=new Float32Array(H);this.wVocDetail=new Float32Array(H);
this.speechPrior=new Float32Array(H);
const bEdges=[180,310,500,800,1250,1900,2800,4000,5500];
const bMids=[245,405,650,1025,1575,2350,3400,4750];
const bell=(f,fc,bw)=>{const d=(f-fc)/bw;return Math.exp(-.5*d*d);};
for(let k=1;k<H;k++){
const f=k*binHz;
for(let b=0;b<8;b++)if(f>=bEdges[b]&&f<bEdges[b+1]){this.barkIdx[k]=b;break;}
if(f>bEdges[0]&&f<bEdges[8]){
if(f<=bMids[0]){
this.barkLo[k]=0;this.barkWLo[k]=.5-.5*Math.cos(Math.PI*(f-bEdges[0])/(bMids[0]-bEdges[0]));
}else if(f>=bMids[7]){
this.barkLo[k]=7;this.barkWLo[k]=.5-.5*Math.cos(Math.PI*(bEdges[8]-f)/(bEdges[8]-bMids[7]));
}else{
for(let b=0;b<7;b++)if(f>=bMids[b]&&f<=bMids[b+1]){
const t=.5-.5*Math.cos(Math.PI*(f-bMids[b])/(bMids[b+1]-bMids[b]));
this.barkLo[k]=b;this.barkHi[k]=b+1;this.barkWLo[k]=1-t;this.barkWHi[k]=t;
break;
}
}
}
this.wVoc[k]=f<135?0:f<235?(f-135)/100:f<=2750?1:f<=3400?1-.50*(f-2750)/650:f<=5000?.50*(5000-f)/1600:0;
this.wVocMask[k]=f<240?0:f<340?(f-240)/100:f<=3200?1:f<3800?(3800-f)/600:0;
this.wChest[k]=bell(f,215,105);
this.wVocSub[k]=bell(f,152,68);
this.wLowMid[k]=bell(f,335,115);
this.wPres[k]=bell(f,2100,680);
this.wV66Pres[k]=bell(f,1800,920);
this.wS8uComp[k]=.185*bell(f,1450,340)+.170*bell(f,2850,560);
this.wHrtfConcha[k]=bell(f,2750,620);
this.wHrtfNotch[k]=bell(f,7600,1050);
this.wAir[k]=f<6200?0:f<8200?(f-6200)/2000:f<=13500?1:Math.max(0,(16000-f)/2500);
this.wHarsh[k]=bell(f,3450,700);
this.wSib[k]=bell(f,6800,1300);
this.wChas[k]=bell(f,455,65);
this.wSide[k]=f<220?0:f<310?(f-220)/90:f<=7200?1:Math.max(0,(9600-f)/2400);
this.wWarm[k]=f<140?0:f<240?(f-140)/100:f<=780?1:Math.max(0,(1080-f)/300);
this.wCoc[k]=bell(f,460,220);
this.wDet[k]=f<140?0:f<260?(f-140)/120:f<=5200?1:Math.max(0,(8200-f)/3000);
this.wPinnaFar[k]=bell(f,3400,750);
this.wFrontNear[k]=bell(f,2850,580);
this.wElevUp[k]=bell(f,8200,1450);
this.wElevDip[k]=bell(f,1150,320);
this.wElevAir[k]=f<4200?0:f<5800?(f-4200)/1600:f<=13500?1:Math.max(0,(16000-f)/2500);
this.wVocDetail[k]=f<3000?0:Math.min(1,(f-3000)/750)*Math.min(1,.36*bell(f,3950,680)+1.00*bell(f,6000,1550)+.42*bell(f,9200,2200));
}
// États spectraux STFT (exact v66 + lissage spectral spRs pour netteté des arrière-plans)
this.PLL=new Float64Array(H);this.PRR=new Float64Array(H);this.PLRr=new Float64Array(H);this.PLRi=new Float64Array(H);
this.PMC=new Float64Array(H);this.flC=new Float64Array(H).fill(1);this.bgC=new Float64Array(H);
this.PMR=new Float64Array(H);this.bgR=new Float64Array(H);
this.spC=new Float32Array(H);this.spCs=new Float32Array(H);this.dmC=new Float32Array(H);this.dmCs=new Float32Array(H);this.spR=new Float32Array(H);this.spRs=new Float32Array(H);
this.cRe=new Float64Array(H);this.cIm=new Float64Array(H);this.rlRe=new Float64Array(H);this.rlIm=new Float64Array(H);this.rrRe=new Float64Array(H);this.rrIm=new Float64Array(H);this.aFr=new Float32Array(H);this.wOffPan=new Float32Array(H);
this.eBarkC=new Float64Array(8);this.eBarkBg=new Float64Array(8);this.barkDuck=new Float64Array(8);
this.aCoh=Math.exp(-hopS/.032);this.aFlM=Math.exp(-hopS/.018);this.flRise=Math.pow(10,2.5*hopS/10);
this.aBgF=1-Math.exp(-hopS/.10);this.aBgM=1-Math.exp(-hopS/.26);this.aBgS=1-Math.exp(-hopS/.88);
this.aSpRel=1-Math.exp(-hopS/.145);this.aBarkUp=1-Math.exp(-hopS/.026);this.aBarkDn=1-Math.exp(-hopS/.220);
this.eNorm=4/(N*N);
// Enveloppes globales (187,5 Hz) + Modulation d'enveloppe anti-souffle (eDetF vs eDetS)
this.aSwS=1-Math.exp(-hopS/.28);this.aSwL=1-Math.exp(-hopS/3.4);this.aEmoUp=1-Math.exp(-hopS/.078);this.aEmoDn=1-Math.exp(-hopS/1.35);
this.aDlgUp=1-Math.exp(-hopS/.018);this.aDlgDn=1-Math.exp(-hopS/.32);this.aSingUp=1-Math.exp(-hopS/.12);this.aSingDn=1-Math.exp(-hopS/.45);
this.aCrest=1-Math.exp(-hopS/4.0);this.aRefDk=Math.pow(10,-hopS/4);
this.aDetF=1-Math.exp(-hopS/.025);this.aDetS=1-Math.exp(-hopS/.280);
const sa=T.streamAdapt;
this.aSfLufs=1-Math.exp(-hopS/sa.lufsTcSec);this.aSfFeat=1-Math.exp(-hopS/sa.featTcSec);this.aSfVoc=1-Math.exp(-hopS/sa.vocTcSec);
this.aSfObs=1-Math.exp(-hopS/sa.obsTcSec);this.aSfAtk=1-Math.exp(-hopS/sa.outAtkSec);this.aSfRel=1-Math.exp(-hopS/sa.outRelSec);
this.aSfRst=1-Math.exp(-hopS/sa.resetRelSec);this.sfResetHops=Math.max(4,Math.round(sa.resetRelSec/hopS));
this.aSfPkAtk=1-Math.exp(-(128/fs)/.035);this.aSfPkRel=1-Math.exp(-(128/fs)/12.0);
this.aMusPureUp=1-Math.exp(-hopS/T.musicPure.riseTcSec);this.aMusPureDn=1-Math.exp(-hopS/T.musicPure.fallTcSec);
this.musicPureScore=0;
this.stageBloom=0;this.aStageBloomUp=1-Math.exp(-hopS/T.stageBloom.riseTcSec);this.aStageBloomDn=1-Math.exp(-hopS/T.stageBloom.fallTcSec);this.aStageBloomDlgDn=1-Math.exp(-hopS/T.stageBloom.dlgFallTcSec);
this._initNeuralStem4(fs,N,H,hopS);
this.arcCrescendo=0;this.aArcCresc=1-Math.exp(-hopS/2.5);
this.aSyllOscDk=Math.exp(-hopS/.48);this.aSyllF=1-Math.exp(-hopS/.018);this.aSyllS=1-Math.exp(-hopS/.18);this.aSyllUp=1-Math.exp(-hopS/.045);this.aSyllDn=1-Math.exp(-hopS/.25);
this.eSwS=0;this.eSwL=0;this.prevSw=0;this.swellEdge=0;this.cSwell=0;this.cMedR=.05;this.eRef=6.3e-3;this.eDetF=0;this.eDetS=0;this.crestAvg=1.6;this.cUnsq=0;
this.vEnvF=0;this.vEnvS=0;this.tEnvF=0;this.tEnvS=0;this.syllRise=0;this.syllFall=0;this.syllMod=0;this.fEnvF=0;this.fEnvS=0;this.fSyllRise=0;this.fSyllFall=0;this.singScore=0;this.emoBloom=0;this.emoCtx=0;this.cDiffUp=0;this.panAbs=0;this.centerLock=1;
this.dlgFast=0;this.dlgConf=0;this.dlgHold=0;this.dlgHoldMax=Math.round(.44/hopS);this.cHarshCut=0;this.cSibCut=0;this.cChasCut=0;this.detGain=0;this.vfDom=0;this.totDb=-60;
this.nightGain=1;this.aNightA=1-Math.exp(-hopS/.012);this.aNightR=1-Math.exp(-hopS/.28);
// Gains temporels lissés
this.gVelvet=0;this.gRear=0;this.gDome=0;this.gXtc=0;this.gTriode=0;this.gHarmBass=0;this.gBassBody=0;this.gBassPunch=0;this.gVocLowChest=0;this.gHpSub=0;this.gXfeed=0;this.velPole=pHz(4800);
this.tVelvet=0;this.tRear=0;this.tDome=0;this.tXtc=0;this.tTriode=0;this.tHarmBass=0;this.tBassBody=0;this.tBassPunch=0;this.tVocLowChest=0;this.tHpSub=0;this.tXfeed=0;this.tVelPole=pHz(4800);
// Velvet-Noise Spatial Decorrelator (16 taps creux ±1, répartition exacte 68 % premières réflexions / 32 % tardives à niveau égal + témoin v66 78/22)
const vnLen=fs>96000?16384:fs>50000?8192:4096;
this.vnMask=vnLen-1;this.vnBuf=new Float32Array(vnLen);this.vnW=0;
const vnMsL=[9.1,11.3,13.7,15.9,18.4,20.6,22.9,25.1,27.8,30.2,32.7,35.4,38.1,40.9,43.8,46.7];
const vnMsR=[9.8,12.1,14.5,16.8,19.2,21.7,24.1,26.5,29.1,31.6,34.2,36.9,39.5,42.3,45.2,48.1];
this.vnL=new Int32Array(16);this.vnR=new Int32Array(16);this.vnOriginalL=new Int32Array(16);this.vnOriginalR=new Int32Array(16);
this.vnWgt=new Float32Array(16);this.vnWgtR=new Float32Array(16);this.vnWgtV66=new Float32Array(16);
let wSqV66=0,earlySq=0,lateSq=0;
for(let j=0;j<16;j++){
this.vnL[j]=Math.max(1,Math.min(vnLen-8,Math.round(vnMsL[j]*.001*fs)));
this.vnR[j]=Math.max(1,Math.min(vnLen-8,Math.round(vnMsR[j]*.001*fs)));
this.vnOriginalL[j]=this.vnL[j];this.vnOriginalR[j]=this.vnR[j];
if((j&1)===1){const tap=this.vnL[j];this.vnL[j]=this.vnR[j];this.vnR[j]=tap;}
const sgn=(j&1)?-1:1,envV66=Math.exp(-(vnMsL[j]-9)/24),envNext=Math.exp(-(vnMsL[j]-9)/34.15);
this.vnWgtV66[j]=sgn*envV66;wSqV66+=envV66*envV66;
this.vnWgt[j]=sgn*envNext;
this.vnWgtR[j]=((0x47f0&(1<<j))?-sgn:sgn)*envNext;
if(j<8)earlySq+=envNext*envNext;else lateSq+=envNext*envNext;
}
const vnNormV66=1/Math.sqrt(wSqV66),vnNormEarly=Math.sqrt(.68/Math.max(1e-12,earlySq)),vnNormLate=Math.sqrt(.32/Math.max(1e-12,lateSq));
let earlyEnergy=0,lateEnergy=0;
for(let j=0;j<16;j++){
this.vnWgtV66[j]*=vnNormV66;
const scVn=j<8?vnNormEarly:vnNormLate;
this.vnWgt[j]*=scVn;this.vnWgtR[j]*=scVn;
if(j<8)earlyEnergy+=this.vnWgt[j]*this.vnWgt[j];else lateEnergy+=this.vnWgt[j]*this.vnWgt[j];
}
this.vnEarlyEnergy=earlyEnergy;this.vnLateEnergy=lateEnergy;this.vnEnergyRatio=lateEnergy/Math.max(1e-12,earlyEnergy);
// Historique de l'énergie directe et du champ diffus + dynamique post-coupe v68 (protection des fins de réplique en intérieur)
this.roomSpread=0;this.targetSpread=0;
this.tailShort=Math.max(1,Math.round(.044/hopS));this.tailLong=Math.max(this.tailShort+1,Math.round(.107/hopS));
this.tailHistory=new Float32Array(2*(this.tailLong+1));this.tailWrite=0;
this.tailDry=0;this.tailDiffuse=0;this.mixTail=0;this.tailDamping=0;this.tailDampingSmooth=0;
this.tailEnergyRate=1-Math.exp(-hopS/.017);this.tailAttack=1-Math.exp(-hopS/.041);this.tailRelease=1-Math.exp(-hopS/.35);
this.cutHops=0;this.cutWindow=Math.max(1,Math.round(.117/hopS));this.cutSettle=0;this.cutBefore=0;this.cutAfter=0;this.cutCount=0;
this.cutRelease=1-Math.exp(-hopS/.077);
this.tRear1=Math.max(1,Math.min(vnLen-8,Math.round(.0197*fs)));this.tRear2=Math.max(1,Math.min(vnLen-8,Math.round(.0293*fs)));
this.tRear3=Math.max(1,Math.min(vnLen-8,Math.round(.0231*fs)));this.tRear4=Math.max(1,Math.min(vnLen-8,Math.round(.0337*fs)));
// Premières réflexions hors-tablette (Haas 13,2–25,8 ms) + halo vocal linéaire figure-fond (HP uniquement)
this.tGeoL1=Math.max(1,Math.min(vnLen-8,Math.round(.0132*fs)));this.tGeoL2=Math.max(1,Math.min(vnLen-8,Math.round(.0204*fs)));
this.tGeoR1=Math.max(1,Math.min(vnLen-8,Math.round(.0151*fs)));this.tGeoR2=Math.max(1,Math.min(vnLen-8,Math.round(.0237*fs)));
const vhLen=fs>96000?4096:fs>50000?4096:2048;this.vocHaloMask=vhLen-1;this.vocHaloBuf=new Float32Array(vhLen);this.vocHaloW=0;
this.vocHaloTapL=Math.max(32,Math.min(vhLen-8,Math.round(.0158*fs)));this.vocHaloTapR=Math.max(32,Math.min(vhLen-8,Math.round(.0218*fs)));
this.midEarlyTapL=Math.max(24,Math.min(vhLen-8,Math.round(.0068*fs)));this.midEarlyTapR=Math.max(24,Math.min(vhLen-8,Math.round(.0114*fs)));
this.vocHaloHp=0;this.vocHaloLpL=0;this.vocHaloLpR=0;this.vocHaloHpA=pHz(280);this.vocHaloLpA=pHz(2900);
// Micro-FDN 8x8 Sylvester-Hadamard modulée + pré-délai 22 ms + absorption air dynamique 3,3-6,4 kHz (Plan 3 Next/Custom/Héritage)
const fdnPreLen=fs>96000?4096:fs>50000?4096:2048;
this.fdnPreBuf=new Float32Array(fdnPreLen);this.fdnPreMask=fdnPreLen-1;this.fdnPreW=0;
this.fdnPreTap=Math.max(64,Math.min(fdnPreLen-8,Math.round(.022*fs)));
this.fdnAirLp=0;this.fdnAirLpA=pHz(6000);this.fdnAirLpMinA=pHz(3300);this.fdnAirLpMaxA=pHz(6400);
const fdnLen=fs>96000?8192:fs>50000?4096:4096;
this.fdnMask=fdnLen-1;this.fdnW=0;
this.fdnBuf0=new Float32Array(fdnLen);this.fdnBuf1=new Float32Array(fdnLen);
this.fdnBuf2=new Float32Array(fdnLen);this.fdnBuf3=new Float32Array(fdnLen);
this.fdnBuf4=new Float32Array(fdnLen);this.fdnBuf5=new Float32Array(fdnLen);
this.fdnBuf6=new Float32Array(fdnLen);this.fdnBuf7=new Float32Array(fdnLen);
const fScale=fs/48000;
this.fdnD0=Math.max(32,Math.min(fdnLen-8,Math.round(547*fScale)));
this.fdnD1=Math.max(32,Math.min(fdnLen-8,Math.round(739*fScale)));
this.fdnD2=Math.max(32,Math.min(fdnLen-8,Math.round(953*fScale)));
this.fdnD3=Math.max(32,Math.min(fdnLen-8,Math.round(1187*fScale)));
this.fdnD4=Math.max(32,Math.min(fdnLen-8,Math.round(1451*fScale)));
this.fdnD5=Math.max(32,Math.min(fdnLen-8,Math.round(1747*fScale)));
this.fdnD6=Math.max(32,Math.min(fdnLen-8,Math.round(2063*fScale)));
this.fdnD7=Math.max(32,Math.min(fdnLen-8,Math.round(2381*fScale)));
this.fdnLp0=0;this.fdnLp1=0;this.fdnLp2=0;this.fdnLp3=0;
this.fdnLp4=0;this.fdnLp5=0;this.fdnLp6=0;this.fdnLp7=0;
this.fdnDiffX1=0;this.fdnDiffY1=0;this.fdnModPhase=0;
this.fdnModInc=2*Math.PI*0.35/fs;this.fdnModDepth=0.00025*fs;
this.thiranS=new Float64Array(16);
this.fdnLpA=pHz(3400);
// Micro-réflexions plafond Dôme Vertical 3D Aura Next (3,7–8,3 ms, filtrées > 2,8 kHz, zéro fuite grave/voix)
this.tDome1=Math.max(1,Math.min(vnLen-8,Math.round(.0037*fs)));this.tDome2=Math.max(1,Math.min(vnLen-8,Math.round(.0049*fs)));
this.tDome3=Math.max(1,Math.min(vnLen-8,Math.round(.0071*fs)));this.tDome4=Math.max(1,Math.min(vnLen-8,Math.round(.0083*fs)));
this.domeLpL=0;this.domeLpR=0;this.domeHpA=pHz(3100);this.domeHpASpk=pHz(3800);this.domeHpANext=pHz(4200);
this.domeElevLoL=0;this.domeElevLoR=0;this.domeElevTopL=0;this.domeElevTopR=0;this.domeElevLoA=pHz(6800);this.domeElevTopA=pHz(11000);
this.vnAirL=0;this.vnAirR=0;this.rearLp=0;this.rearLpR=0;this.rearLpA=pHz(2950);this.rearLpASpk=pHz(2450);
// Stereo-Dipole XTC Récursif (v66 fixe 195 µs + Aura Next Bi-Bande Holographique 200-950 Hz diffraction / 950-6000 Hz ombre de tête)
const xtcLen=fs>96000?128:64;this.xtcMask=xtcLen-1;this.xtcBuf=new Float32Array(xtcLen);this.xtcLoBuf=new Float32Array(xtcLen);this.xtcW=0;
this.xtcTap=Math.max(1,Math.min(xtcLen-4,Math.round(.000195*fs)));this.xtcTapF=Math.max(1,Math.min(xtcLen-4,.000137*fs));
this.xtcTapFL=this.xtcTapF;this.xtcTapFR=this.xtcTapF;this.xtcTapLoFL=Math.min(xtcLen-4,this.xtcTapF*1.12);this.xtcTapLoFR=this.xtcTapLoFL;
this.xtcLp=0;this.xtcLpR=0;this.xtcLoLp=0;this.xtcLoLpR=0;this.xtcSplitLp=0;this.xtcSplitA=pHz(950);
this.xtcPresHp1=0;this.xtcPresHp2=0;this.xtcPresAir1=0;this.xtcPresAir2=0;this.xtcPresHpA=pHz(2000);this.xtcPresAirA=pHz(5500);
this.xtcLpA=pHz(2800);this.xtcLpANext=pHz(2850);this.xtcLoLpA=pHz(1050);this.xtcLoLpANext=pHz(880);this.xtcHiLpANext=pHz(3500);
this.xtcIldL=1;this.xtcIldR=1;this.xtcIldLoL=1;this.xtcIldLoR=1;this.xtcIldHiL=1;this.xtcIldHiR=1;
// Crossfeed Casque / Bluetooth & 3 profils HRTF (0: Studio Neutre 240 µs, 1: Cinéma Large 310 µs, 2: Binaural Proche 205 µs)
const xfLen=fs>96000?128:64;this.xfMask=xfLen-1;this.xfBufL=new Float32Array(xfLen);this.xfBufR=new Float32Array(xfLen);this.xfW=0;
this.xfTap=Math.max(1,Math.min(xfLen-4,Math.round(.00026*fs)));
this.xfTaps=[
Math.max(1,Math.min(xfLen-4,Math.round(.00024*fs))),
Math.max(1,Math.min(xfLen-4,Math.round(.00031*fs))),
Math.max(1,Math.min(xfLen-4,Math.round(.000205*fs)))
];
this.xfLpL=0;this.xfLpR=0;this.xfLpA=pHz(720);
this.xfMidLpL=0;this.xfMidLpR=0;this.xfMidLpA=pHz(1850);
// Basse Note-par-Note v66 + Enveloppe Vague Cinéma bWave Aura Next + Anti-Riser Grave bM + Pan Grave + Limiteurs Haute Marge
this.bF=0;this.bM=0;this.bS=0;this.bAtt=0;this.bWave=0;this.bRiserRamp=0;
this.bFA=pS(.0018);this.bFR=pS(.026);this.bMA=pS(.016);this.bMR=pS(.052);this.bSA=pS(.058);this.bSR=pS(.23);this.bDec=Math.exp(-1/(.052*fs));this.bWaveA=pS(.055);this.bWaveR=pS(.32);
this.loEL=1e-9;this.loER=1e-9;this.aLoPan=pS(.035);
this.aSubP=pS(.2083);this.subPeakDk=Math.exp(-1/(15*fs));this.aSubLullAtk=pS(.060);this.aSubLullRel=pS(.004);
this.subPreP=0;this.subLowP=0;this.subPeakHist=0;this.subLowPeakHist=0;this.subLullRed=0;
this.limLo=1;this.limHi=1;this.limFin=1;this.aLimLoR=pS(.058);this.aLimHiR=pS(.042);this.aLimFinR=pS(.055);
this.aLimFinFast=pS(.020);this.aLimFinSlow=pS(.250);this.limHoldTrans=.015*fs;this.limGrHold=0;
// Limiteur prédictif True-Peak 4x réel (FIR polyphase 8 taps phases 0.25/0.50/0.75, anticipation 1,50 ms compensée, cible -1,0 dBTP)
this.tpCeil=0.8912509381337456;
{const mkTp=(ph)=>{const k=new Float64Array(8);let sum=0;for(let i=0;i<8;i++){const x=(3-i)+ph;const s=Math.abs(x)<1e-12?1:Math.sin(Math.PI*x)/(Math.PI*x);const w=.5-.5*Math.cos(2*Math.PI*(i+.5)/8);k[i]=s*w;sum+=k[i];}for(let i=0;i<8;i++)k[i]/=sum;return k;};
this.tpC25=mkTp(.25);this.tpC50=mkTp(.50);this.tpC75=mkTp(.75);}
this.laHistL=new Float64Array(8);this.laHistR=new Float64Array(8);this.laHistW=0;
this.tpHistL=new Float64Array(8);this.tpHistR=new Float64Array(8);this.tpHistW=0;
this.laLen=Math.max(12,Math.round(.0015*fs));
{let sz=1;while(sz<this.laLen+16)sz<<=1;this.laMask=sz-1;
this.laBufL=new Float32Array(sz);this.laBufR=new Float32Array(sz);
this.laRefL=new Float32Array(sz);this.laRefR=new Float32Array(sz);
this.laTgt=new Float32Array(sz).fill(1);
this.dqSample=new Int32Array(sz);this.dqGain=new Float32Array(sz);
this.laW=0;this.dqHead=0;this.dqTail=0;this.laCnt=0;}
this.laPrev1L=0;this.laPrev2L=0;this.laPrev1R=0;this.laPrev2R=0;this.laHold=1;this.laAtk=1-Math.exp(-4.5/Math.max(4,this.laLen-4));
// Bloqueur DC 6 Hz
this.pDc=pHz(6);this.dcOutL=0;this.dcOutR=0;
}
_gp(P,k,d){const a=P[k],v=a&&a.length?a[0]:d;return v===v&&v>-1e6&&v<1e6?v:d;}
_readThiran(buf,w,mask,delayF,stIdx){
const intD=Math.max(1,Math.floor(delayF)),frac=delayF-intD;
let eta=(1-frac)/(1+frac);if(eta<-.98)eta=-.98;else if(eta>.98)eta=.98;
const x=buf[(w-intD)&mask],S=this.thiranS,si=stIdx*2;
let y=eta*(x-S[si+1])+S[si];if(y>-1e-24&&y<1e-24)y=0;
S[si]=x;S[si+1]=y;return y;
}
// Interpolateur cubique Hermite 4 points (Catmull-Rom) sans état : 0 clic pendant le suivi de tête dynamique, réponse aiguë préservée
_readHermite4(buf,w,mask,delayF){
const safeD=delayF<2?2:delayF,ti=Math.floor(safeD),t=safeD-ti;
const xm1=buf[(w-ti+1)&mask],x0=buf[(w-ti)&mask],x1=buf[(w-ti-1)&mask],x2=buf[(w-ti-2)&mask];
const c1=.5*(x1-xm1),c2=xm1-2.5*x0+2*x1-.5*x2,c3=.5*(x2-xm1)+1.5*(x0-x1);
return((c3*t+c2)*t+c1)*t+x0;
}
setRoomEq(bands){const freqs=[140,320,750,1800,4200];let any=false;const fs=this.fs||48000;for(let i=0;i<5;i++){const maxB=i===4?1.5:3.5;const db=isFinite(+bands[i])?Math.max(-3.5,Math.min(maxB,+bands[i])):0;this.roomEqBands[i]=db;if(Math.abs(db)>=.15)any=true;const o=i*5;if(Math.abs(db)<.05){this.roomEqC[o]=1;this.roomEqC[o+1]=0;this.roomEqC[o+2]=0;this.roomEqC[o+3]=0;this.roomEqC[o+4]=0;}else{const w=2*Math.PI*Math.min(freqs[i],fs*.44)/fs,cs=Math.cos(w),A=Math.pow(10,db/40),al=Math.sin(w)/(2*1.15),a0=1+al/A;this.roomEqC[o]=(1+al*A)/a0;this.roomEqC[o+1]=-2*cs/a0;this.roomEqC[o+2]=(1-al*A)/a0;this.roomEqC[o+3]=-2*cs/a0;this.roomEqC[o+4]=(1-al/A)/a0;}}this.roomEqNonZero=any;}
setF(id,t,fc,q,fs){const w=2*Math.PI*Math.min(fc,fs*.44)/fs,c=Math.cos(w),a=Math.sin(w)/(2*q),a0=1+a,ci=id*5,C=this.bqC;if(t===0){C[ci]=(1+c)/(2*a0);C[ci+1]=-(1+c)/a0;C[ci+2]=C[ci];}else if(t===1){C[ci]=(1-c)/(2*a0);C[ci+1]=(1-c)/a0;C[ci+2]=C[ci];}else{C[ci]=a/a0;C[ci+1]=0;C[ci+2]=-a/a0;}C[ci+3]=-2*c/a0;C[ci+4]=(1-a)/a0;}
setAp(id,fc,q,fs){const w=2*Math.PI*Math.min(fc,fs*.44)/fs,c=Math.cos(w),a=Math.sin(w)/(2*q),a0=1+a,ci=id*5,C=this.bqC;C[ci]=(1-a)/a0;C[ci+1]=-2*c/a0;C[ci+2]=(1+a)/a0;C[ci+3]=-2*c/a0;C[ci+4]=(1-a)/a0;}
setPk(id,fc,q,db,fs){const w=2*Math.PI*Math.min(fc,fs*.44)/fs,cs=Math.cos(w),A=Math.pow(10,db/40),al=Math.sin(w)/(2*q),a0=1+al/A,ci=id*5,C=this.bqC;C[ci]=(1+al*A)/a0;C[ci+1]=-2*cs/a0;C[ci+2]=(1-al*A)/a0;C[ci+3]=-2*cs/a0;C[ci+4]=(1-al/A)/a0;}
// Martin Vicanek (2016) analog-matched peaking EQ (exact parity with Kotlin DspFilters.computeVicanekPeaking: 0 dB DC, exact gain at fc, exact analog Nyquist, exact boost/cut inversion)
setPkAnalog(id,fc,q,db,fs){
const ci=id*5,C=this.bqC;
if(Math.abs(db)<1e-6){C[ci]=1;C[ci+1]=0;C[ci+2]=0;C[ci+3]=0;C[ci+4]=0;return;}
const f=Math.max(18,Math.min(fs*.48,fc)),qSafe=Math.max(.12,q),isCut=db<0;
const gLin=Math.pow(10,Math.abs(db)/20),gSqrt=Math.sqrt(gLin),w0=2*Math.PI*f/fs;
const inv2Q=.5/(qSafe*gSqrt),r=Math.exp(-w0*inv2Q),a2B=r*r;
const a1B=inv2Q<=1?(-2*r*Math.cos(w0*Math.sqrt(1-inv2Q*inv2Q))):(-2*r*Math.cosh(w0*Math.sqrt(inv2Q*inv2Q-1)));
const sH=Math.sin(.5*w0),phi1=sH*sH,phi0=1-phi1,phi2=4*phi0*phi1;
const A0=(1+a1B+a2B)*(1+a1B+a2B),A1=(1-a1B+a2B)*(1-a1B+a2B),A2=-4*a2B;
const u=Math.PI/w0,omU2=(1-u*u)*(1-u*u),u2Q2=(u*u)/(qSafe*qSafe);
const gNyqSq=(omU2+gLin*u2Q2)/(omU2+u2Q2/gLin);
const dW0=A0*phi0+A1*phi1+A2*phi2,B0=A0,B1=gNyqSq*A1,B2=(gLin*gLin*dW0-B0*phi0-B1*phi1)/Math.max(1e-12,phi2);
const s0=Math.sqrt(Math.max(1e-18,B0)),s1=Math.sqrt(Math.max(1e-18,B1)),wSum=.5*(s0+s1);
const disc=Math.max(0,wSum*wSum+B2),b0B=.5*(wSum+Math.sqrt(disc)),b2B=.5*(wSum-Math.sqrt(disc)),b1B=.5*(s0-s1);
if(!isFinite(b0B)||!isFinite(b1B)||!isFinite(b2B)||b0B<1e-12){this.setPk(id,fc,q,db,fs);return;}
if(!isCut){C[ci]=b0B;C[ci+1]=b1B;C[ci+2]=b2B;C[ci+3]=a1B;C[ci+4]=a2B;}
else{const invB0=1/b0B;C[ci]=invB0;C[ci+1]=a1B*invB0;C[ci+2]=a2B*invB0;C[ci+3]=b1B*invB0;C[ci+4]=b2B*invB0;}
}
bq(id,x){const ci=id*5,si=id*4,C=this.bqC,S=this.bqS;let y=C[ci]*x+C[ci+1]*S[si]+C[ci+2]*S[si+1]-C[ci+3]*S[si+2]-C[ci+4]*S[si+3];if(y>-1e-24&&y<1e-24)y=0;S[si+1]=S[si];S[si]=x;S[si+3]=S[si+2];S[si+2]=y;return y;}
fastTanh(x){if(x>3)return 1;if(x<-3)return-1;const x2=x*x;return x*(27+x2)/(27+9*x2);}
ss(a,b,x){if(x<=a)return 0;if(x>=b)return 1;const t=(x-a)/(b-a);return t*t*(3-2*t);}
_resetStreamProfiler(hard){
this.sfConf=0;this.sfLufsSlow=-18;this.sfCrestSlow=11;this.sfPeakSlow=0;this.sfWidthSlow=.28;this.sfWidthObs=0;this.sfVocBrightSlow=.32;this.sfVocMaskSlow=.5;this.sfVocObs=0;this.sfHarshSlow=.08;
if(hard){this.sfMacroGainDb=0;this.sfVoiceLift=0;this.sfVoiceDark=0;this.sfHarshAssist=0;this.sfWidthBoost=0;this.sfDynLift=0;this.sfResetRem=0;this.sfTrimLin=1;this.musicPureScore=0;this.sbMusicScore=0;this.stageBloom=0;}
else{this.sfResetRem=this.sfResetHops;}
}
_initNeuralStem4(fs,N,H,hopS){
const M=TraverseeImmersionWorklet.NEURAL4STEM_MODEL;
const decB64=s=>{const lut=new Int8Array(128).fill(-1);const alpha="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";for(let i=0;i<64;i++)lut[alpha.charCodeAt(i)]=i;let pad=0;if(s.endsWith("=="))pad=2;else if(s.endsWith("="))pad=1;const out=new Uint8Array(((s.length*3)>>2)-pad);let p=0;for(let i=0;i<s.length;i+=4){const a=lut[s.charCodeAt(i)],b=lut[s.charCodeAt(i+1)],c=lut[s.charCodeAt(i+2)],d=lut[s.charCodeAt(i+3)];const v=(a<<18)|(b<<12)|((c<0?0:c)<<6)|(d<0?0:d);if(p<out.length)out[p++]=(v>>16)&255;if(p<out.length)out[p++]=(v>>8)&255;if(p<out.length)out[p++]=v&255;}return out;};
const rawW=decB64(M.wB64),rawB=decB64(M.bB64),sc=M.scales,bSc=M.biasScale;
let wOff=0;const takeW=(cnt,si)=>{const s=sc[si],arr=new Float32Array(cnt);for(let i=0;i<cnt;i++){const u=rawW[wOff+i];arr[i]=(u>127?u-256:u)*s;}wOff+=cnt;return arr;};
let bOff=0;const takeB=cnt=>{const arr=new Float32Array(cnt);for(let i=0;i<cnt;i++){let u=rawB[bOff]|(rawB[bOff+1]<<8);if(u>32767)u-=65536;arr[i]=u*bSc;bOff+=2;}return arr;};
const hd=M.hidDim||32;this.nsHidDim=hd;
this.nsWin=takeW(56*hd,0);this.nsWz=takeW(hd*hd,1);this.nsUz=takeW(hd*hd,2);this.nsWr=takeW(hd*hd,3);this.nsUr=takeW(hd*hd,4);this.nsWn=takeW(hd*hd,5);this.nsUn=takeW(hd*hd,6);this.nsWout=takeW(hd*64,7);
this.nsBin=takeB(hd);this.nsBz=takeB(hd);this.nsBr=takeB(hd);this.nsBn=takeB(hd);this.nsBout=takeB(64);
this.nsBinBand=new Int8Array(H).fill(-1);
const binHz=fs/N,edges=M.bandEdges;
for(let k=1;k<H;k++){const f=k*binHz;for(let b=0;b<16;b++){if(f>=edges[b]&&f<edges[b+1]){this.nsBinBand[k]=b;break;}}}
this.nsBandE=new Float64Array(16);this.nsBandInPh=new Float64Array(16);this.nsPrevBandE=new Float64Array(16);
this.nsFeat=new Float32Array(56);this.nsX1=new Float32Array(hd);this.nsZ=new Float32Array(hd);this.nsR=new Float32Array(hd);this.nsRh=new Float32Array(hd);this.nsH=new Float32Array(hd);
this.nsLogits=new Float32Array(64);this.nsMasks=new Float32Array(64);
this.nsBandV=new Float32Array(16);this.nsBandX=new Float32Array(16);this.nsBandM=new Float32Array(16);this.nsBandA=new Float32Array(16);
this.aNsEnvF=1-Math.exp(-hopS/.008);this.aNsEnvS=1-Math.exp(-hopS/.110);
this.aNsVocAtk=1-Math.exp(-hopS/.016);this.aNsSfxAtk=1-Math.exp(-hopS/.0055);
this.aNsMusAtk=1-Math.exp(-hopS/.022);this.aNsAmbAtk=1-Math.exp(-hopS/.024);
this.aNsPostRel=1-Math.exp(-hopS/.042);this.aNsBandRel=1-Math.exp(-hopS/.038);
this.aNsPost=this.aNsVocAtk;
this._resetNeuralStem4();
}
_resetNeuralStem4(){
if(this.nsH)this.nsH.fill(0);
if(this.nsPrevBandE)this.nsPrevBandE.fill(0);
if(this.nsMasks)this.nsMasks.fill(0);
if(this.nsBandV){this.nsBandV.fill(0);this.nsBandX.fill(0);this.nsBandM.fill(0);this.nsBandA.fill(0);}
this.nsHasPrev=false;this.nsEnvFast=0;this.nsEnvSlow=0;
this.stemVoice=0;this.stemSfx=0;this.stemMusic=0;this.stemAmb=0;
this.nsVoiceMaskMid=0;this.nsSfxMaskHi=0;this.nsMusicMaskFull=0;this.nsAmbMaskDiffuse=0;this.nsAmbMaskDome=0;
this.nsVoicePure=0;this.nsSfxPure=0;this.nsMusicPure=0;this.nsAmbPure=0;
this.nsSfxSimult=0;this.nsAmbDomeSimult=0;this.nsAmbDiffSimult=0;this.nsMusicSimult=0;
}
_runNeuralStem4(eTot,norm,eL,eR,eMid,eDiff,eSub,eHi,tonalPeak,tonalSum,tonalCnt,syllMod,floorGate){
const nsTotE=eTot+1e-18,nsRms=Math.sqrt(nsTotE*norm);
if(!this.nsHasPrev){this.nsEnvFast=nsRms;this.nsEnvSlow=nsRms;}
else{this.nsEnvFast+=this.aNsEnvF*(nsRms-this.nsEnvFast);this.nsEnvSlow+=this.aNsEnvS*(nsRms-this.nsEnvSlow);}
const bE=this.nsBandE,bIn=this.nsBandInPh,pE=this.nsPrevBandE,feat=this.nsFeat;
let geoLog=0,activeBroad=0;const invLn10=.4342944819032518;
for(let b=0;b<16;b++){
const eb=bE[b],share=(eb+1e-18)/nsTotE;
if(b>=2&&b<=14&&share>.008)activeBroad++;
let ls=(Math.log(share)*invLn10+3)/3;ls=ls<0?0:ls>1?1:ls;
let coh=bIn[b]/(eb+1e-18);coh=coh<-1?-1:coh>1?1:coh;
let flux=0;if(this.nsHasPrev){const df=(eb-pE[b])/(eb+pE[b]+1e-18);flux=df>0?(df*2>1?1:df*2):0;}
const fi=b*3;feat[fi]=ls;feat[fi+1]=coh;feat[fi+2]=flux;
pE[b]=eb;geoLog+=Math.log(eb+1e-18);
}
this.nsHasPrev=true;
const arithMean=nsTotE/16,geomMean=Math.exp(geoLog/16);
const flat=Math.max(0,Math.min(1,geomMean/(arithMean+1e-18)));
const p2m=tonalPeak/(tonalSum/Math.max(1,tonalCnt)+1e-18);
const harm=Math.max(0,Math.min(1,this.ss(2.2,8.5,p2m)*(1-.65*flat)));
const panA=Math.max(0,Math.min(1,Math.abs(eL-eR)/(eL+eR+1e-18)));
const diffR=Math.max(0,Math.min(1,eDiff/(eMid+eDiff+1e-18)));
const subR=Math.max(0,Math.min(1,eSub/nsTotE));
const hfR=Math.max(0,Math.min(1,eHi/nsTotE));
const trC=Math.max(0,Math.min(1,(this.nsEnvFast/(this.nsEnvSlow+1e-5)-1.05)/1.4));
feat[48]=harm;feat[49]=Math.max(0,Math.min(1,syllMod));feat[50]=flat;feat[51]=panA;feat[52]=diffR;feat[53]=subR;feat[54]=hfR;feat[55]=trC;
const wIn=this.nsWin,bInW=this.nsBin,wZ=this.nsWz,uZ=this.nsUz,bZ=this.nsBz,wR=this.nsWr,uR=this.nsUr,bR=this.nsBr,wN=this.nsWn,uN=this.nsUn,bN=this.nsBn,wOut=this.nsWout,bOut=this.nsBout;
const hd=this.nsHidDim||32,x1=this.nsX1,zG=this.nsZ,rG=this.nsR,rh=this.nsRh,hS=this.nsH,lg=this.nsLogits,mk=this.nsMasks;
for(let c=0;c<hd;c++){let s=bInW[c],wi=c;for(let r=0;r<56;r++){s+=feat[r]*wIn[wi];wi+=hd;}x1[c]=Math.tanh(s);}
for(let c=0;c<hd;c++){let sz=bZ[c],sr=bR[c],wi=c;for(let r=0;r<hd;r++){const xv=x1[r],hv=hS[r];sz+=xv*wZ[wi]+hv*uZ[wi];sr+=xv*wR[wi]+hv*uR[wi];wi+=hd;}const zg=1/(1+Math.exp(-sz)),rg=1/(1+Math.exp(-sr));zG[c]=zg;rG[c]=rg;rh[c]=rg*hS[c];}
for(let c=0;c<hd;c++){let sn=bN[c],wi=c;for(let r=0;r<hd;r++){sn+=x1[r]*wN[wi]+rh[r]*uN[wi];wi+=hd;}const nc=Math.tanh(sn),zg=zG[c];hS[c]=(1-zg)*hS[c]+zg*nc;}
for(let c=0;c<64;c++){let s=bOut[c],wi=c;for(let r=0;r<hd;r++){s+=hS[r]*wOut[wi];wi+=64;}lg[c]=s;}
const bV=this.nsBandV,bX=this.nsBandX,bM=this.nsBandM,bA=this.nsBandA;
const aVA=this.aNsVocAtk,aXA=this.aNsSfxAtk,aMA=this.aNsMusAtk,aAA=this.aNsAmbAtk,aPR=this.aNsPostRel,aBR=this.aNsBandRel;
const fg=this.ss(.0020,.0079,nsRms);
let wSum=1e-18,s0=0,s1=0,s2=0,s3=0,mV=0,mX=0,mM=0,mA=0,mD=0;
let midHiE=1e-18,sxNum=0,adNum=0,adDen=0,afNum=0,msNum=0;
for(let b=0;b<16;b++){
const o=b*4;let mx=lg[o];if(lg[o+1]>mx)mx=lg[o+1];if(lg[o+2]>mx)mx=lg[o+2];if(lg[o+3]>mx)mx=lg[o+3];
const e0=Math.exp(lg[o]-mx),e1=Math.exp(lg[o+1]-mx),e2=Math.exp(lg[o+2]-mx),e3=Math.exp(lg[o+3]-mx),inv=1/(e0+e1+e2+e3+1e-12);
const p0=e0*inv,p1=e1*inv,p2=e2*inv,p3=e3*inv;
mk[o]=p0;mk[o+1]=p1;mk[o+2]=p2;mk[o+3]=p3;
const rV=p0*fg,rX=p1*fg,rM=p2*fg,rA=p3*fg;
bV[b]+=(rV>bV[b]?aVA:aBR)*(rV-bV[b]);
bX[b]+=(rX>bX[b]?aXA:aBR)*(rX-bX[b]);
bM[b]+=(rM>bM[b]?aMA:aBR)*(rM-bM[b]);
bA[b]+=(rA>bA[b]?aAA:aBR)*(rA-bA[b]);
const w=bE[b]+1e-12;wSum+=w;s0+=w*p0;s1+=w*p1;s2+=w*p2;s3+=w*p3;
if(b>=1)midHiE+=w;
if(b>=3&&b<=14){const dx=p1-.45*p0-.40*p2;if(dx>0)sxNum+=w*dx;}
if(b>=10&&b<=15){const dd=p3-.40*p0-.45*p2;if(dd>0)adNum+=w*dd;adDen+=w;}
if(b>=4&&b<=13){const df=p3-.58*p0-.50*p2;if(df>0)afNum+=w*df;}
if(b>=1&&b<=13){const dm=p2-.60*p0;if(dm>0)msNum+=w*dm;}
if(b>=2&&b<=9)mV+=p0;
if(b>=5&&b<=14)mX+=p1;
if(b>=1&&b<=12)mM+=p2;
if(b>=3&&b<=13)mA+=p3;
if(b>=10&&b<=15)mD+=p3;
}
const tV=(s0/wSum)*fg,tX=(s1/wSum)*fg,tM=(s2/wSum)*fg,tA=(s3/wSum)*fg;
this.stemVoice+=(tV>this.stemVoice?aVA:aPR)*(tV-this.stemVoice);
this.stemSfx+=(tX>this.stemSfx?aXA:aPR)*(tX-this.stemSfx);
this.stemMusic+=(tM>this.stemMusic?aMA:aPR)*(tM-this.stemMusic);
this.stemAmb+=(tA>this.stemAmb?aAA:aPR)*(tA-this.stemAmb);
const broadG=this.ss(2,4,activeBroad);
const tvM=(mV/8)*fg,txH=(mX/10)*fg,tmF=(mM/12)*fg,taD=(mA/11)*fg*broadG,taO=(mD/6)*fg*broadG;
this.nsVoiceMaskMid+=(tvM>this.nsVoiceMaskMid?aVA:aPR)*(tvM-this.nsVoiceMaskMid);
this.nsSfxMaskHi+=(txH>this.nsSfxMaskHi?aXA:aPR)*(txH-this.nsSfxMaskHi);
this.nsMusicMaskFull+=(tmF>this.nsMusicMaskFull?aMA:aPR)*(tmF-this.nsMusicMaskFull);
this.nsAmbMaskDiffuse+=(taD>this.nsAmbMaskDiffuse?aAA:aPR)*(taD-this.nsAmbMaskDiffuse);
this.nsAmbMaskDome+=(taO>this.nsAmbMaskDome?aAA:aPR)*(taO-this.nsAmbMaskDome);
this.nsVoicePure=this.stemVoice*(1-.70*this.stemMusic)*this.nsVoiceMaskMid*floorGate;
this.nsSfxPure=this.ss(.18,.45,this.stemSfx)*this.stemSfx*(1-.85*this.stemVoice)*(1-.90*this.stemMusic)*this.nsSfxMaskHi*floorGate;
this.nsMusicPure=this.ss(.20,.48,this.stemMusic)*this.stemMusic*(1-.85*this.stemVoice)*this.nsMusicMaskFull*floorGate;
this.nsAmbPure=this.ss(.20,.48,this.stemAmb)*this.stemAmb*(1-.80*this.stemVoice)*(1-.90*this.stemMusic)*floorGate;
const stereoSfxG=this.ss(.06,.22,Math.max(panA,diffR)),stereoAmbG=this.ss(.08,.28,diffR),simGate=fg*broadG*floorGate;
const tSfxSim=Math.min(1,2.2*(sxNum/midHiE))*simGate*stereoSfxG;
const tAmbDomeSim=(adNum/(adDen+.12*midHiE+1e-18))*simGate*stereoAmbG;
const tAmbDiffSim=Math.min(1,1.8*(afNum/midHiE))*simGate*stereoAmbG;
const tMusSim=Math.min(1,1.6*(msNum/midHiE))*simGate*stereoAmbG;
this.nsSfxSimult+=(tSfxSim>this.nsSfxSimult?aXA:aPR)*(tSfxSim-this.nsSfxSimult);
this.nsAmbDomeSimult+=(tAmbDomeSim>this.nsAmbDomeSimult?aAA:aPR)*(tAmbDomeSim-this.nsAmbDomeSimult);
this.nsAmbDiffSimult+=(tAmbDiffSim>this.nsAmbDiffSimult?aAA:aPR)*(tAmbDiffSim-this.nsAmbDiffSimult);
this.nsMusicSimult+=(tMusSim>this.nsMusicSimult?aMA:aPR)*(tMusSim-this.nsMusicSimult);
}
// Suréchantillonnage 4x réel (FIR sinc fenêtré Hann 8 taps sur les 3 sous-phases 0.25, 0.50, 0.75 + échantillons entiers encadrants)
_evalTp4x(hist,latestIdx){
const c25=this.tpC25,c50=this.tpC50,c75=this.tpC75;
let p25=0,p50=0,p75=0;
for(let i=0;i<8;i++){const s=hist[(latestIdx-i)&7];p25+=c25[i]*s;p50+=c50[i]*s;p75+=c75[i]*s;}
const a0=Math.abs(hist[(latestIdx-3)&7]),a1=Math.abs(hist[(latestIdx-4)&7]);
const a25=p25<0?-p25:p25,a50=p50<0?-p50:p50,a75=p75<0?-p75:p75;
let m=a0>a1?a0:a1;if(a25>m)m=a25;if(a50>m)m=a50;if(a75>m)m=a75;
return m;
}
// Gain Sharing Intelligent Multi-Bandes : le renfort (addL/addR) ne consomme que la marge que le plafond (ceil) peut absorber sans tasser le signal direct (dirL/dirR)
_gainShare(dirL,dirR,addL,addR,ceil){
const totL=Math.abs(dirL+addL),totR=Math.abs(dirR+addR);
if(totL<=ceil&&totR<=ceil)return 1;
let sL=1,sR=1;
if(totL>ceil){
const dA=Math.abs(dirL),aA=Math.abs(addL);
if(aA>1e-9&&totL>dA){const room=ceil>dA?ceil-dA:0;sL=room/aA;}
}
if(totR>ceil){
const dA=Math.abs(dirR),aA=Math.abs(addR);
if(aA>1e-9&&totR>dA){const room=ceil>dA?ceil-dA:0;sR=room/aA;}
}
const s=sL<sR?sL:sR;
return s<0?0:s>1?1:s;
}
fft(re,im,inv){const N=this.vfN,br=this.br,cs=this.cosT,sn=this.sinT;
for(let i=0;i<N;i++){const j=br[i];if(j>i){let t=re[i];re[i]=re[j];re[j]=t;t=im[i];im[i]=im[j];im[j]=t;}}
for(let size=2,step=N>>1;size<=N;size<<=1,step>>=1){const half=size>>1;for(let s0=0;s0<N;s0+=size){for(let k=0,tw=0;k<half;k++,tw+=step){const a=s0+k,b=a+half,wr=cs[tw],wi=inv?sn[tw]:-sn[tw],xr0=re[b],xi0=im[b],xr=xr0*wr-xi0*wi,xi=xr0*wi+xi0*wr;re[b]=re[a]-xr;im[b]=im[a]-xi;re[a]+=xr;im[a]+=xi;}}}}
ptEnd(){if(this.ptRn>=5){const n=this.ptRn,den=n*this.ptRTT-this.ptRT*this.ptRT,sl=den>0?(n*this.ptRTY-this.ptRT*this.ptRS)/den*100:0,rg=this.ptRMax-this.ptRMin;if(sl>7.5||sl<-7.5||(rg>1.3&&n<42))this.ptGl+=n;else this.ptSd+=n;}this.ptRn=0;}
ptFrame(){const B=this.ptBuf,W=this.ptW,Lmax=this.ptLmax,Lmin=this.ptLmin,lin=this.ptLin,span=W+Lmax+2,c=this.ptC;
let p=(this.ptWr-span)&1023;for(let j=0;j<span;j++){lin[j]=B[p];p=(p+1)&1023;}
const st=Lmax+2;let e0=0;for(let j=st;j<span;j++){const v=lin[j];e0+=v*v;}
this.ptMaxE=Math.max(1e-12,e0>this.ptMaxE*.9977?e0:this.ptMaxE*.9977);
const L0=Lmin-1,W4=W-3;let eL=0;for(let j=st-L0;j<st-L0+W;j++){const v=lin[j];eL+=v*v;}
let cmax=0,lmax=0;
for(let L=L0;L<=Lmax+1;L++){if(L>L0){const out=lin[st-L+W],inn=lin[st-L];eL+=inn*inn-out*out;}let acc=0,j=0;const o=st-L;for(;j<W4;j+=4)acc+=lin[st+j]*lin[o+j]+lin[st+j+1]*lin[o+j+1]+lin[st+j+2]*lin[o+j+2]+lin[st+j+3]*lin[o+j+3];for(;j<W;j++)acc+=lin[st+j]*lin[o+j];const cc=eL>1e-12&&e0>1e-12?acc/Math.sqrt(e0*eL):0;c[L]=cc;if(L>=Lmin&&L<=Lmax&&cc>cmax){cmax=cc;lmax=L;}}
let sel=lmax;for(let L=Lmin;L<lmax;L++){if(c[L]>=.86*cmax&&c[L]>=c[L-1]&&c[L]>=c[L+1]){sel=L;break;}}
const voiced=sel>0&&c[sel]>=.68&&e0>W*1e-8&&e0>this.ptMaxE*3.2e-5;
const dk=this.ptDk,dk3=this.ptDk3;this.ptGl*=dk;this.ptSd*=dk;this.ptCs*=dk3;this.ptSn*=dk3;this.ptCw*=dk3;
this.speakerChange*=.92;if(this.speakerChange<1e-4)this.speakerChange=0;
if(this.ptCw<1e-6){this.ptCs=0;this.ptSn=0;this.ptCw=0;}if(this.ptGl<1e-6)this.ptGl=0;if(this.ptSd<1e-6)this.ptSd=0;
if(voiced){const y0=c[sel-1],y1=c[sel],y2=c[sel+1],den=y0-2*y1+y2,dl=den<0?Math.max(-.5,Math.min(.5,.5*(y0-y2)/den)):0,lagF=Math.max(1,sel+dl),f0=this.ptFd/lagF,s=12*Math.log2(f0/100);
this.ptF0Hz+=.38*(f0-this.ptF0Hz);
if(this.ptRn>0&&(s-this.ptPrev>=1.2||this.ptPrev-s>=1.2)){
this.ptEnd();
if(Math.abs(s-this.ptLastVoicedS)>=1.5){this.speakerChange=1;this.speakerCount++;}
}else if(this.ptRn===0&&this.ptLastVoicedS!==0&&Math.abs(s-this.ptLastVoicedS)>=1.6){
this.speakerChange=1;this.speakerCount++;
}
this.ptLastVoicedS=s;
const t=this.ptRn;if(t===0){this.ptRS=0;this.ptRT=0;this.ptRTT=0;this.ptRTY=0;this.ptRMin=s;this.ptRMax=s;}
this.ptRS+=s;this.ptRT+=t;this.ptRTT+=t*t;this.ptRTY+=t*s;if(s<this.ptRMin)this.ptRMin=s;if(s>this.ptRMax)this.ptRMax=s;this.ptRn++;this.ptPrev=s;if(this.ptRn>=60)this.ptEnd();
const ph=6.283185307179586*s;this.ptCs+=Math.cos(ph);this.ptSn+=Math.sin(ph);this.ptCw+=1;}else{if(this.ptRn>0)this.ptEnd();this.ptF0Hz*=.92;}
const ratio=this.ptGl/(this.ptGl+this.ptSd+10),ev=Math.min(1,Math.max(0,(this.ptGl-1.2)/5.5)),evSing=Math.min(1,Math.max(0,(this.ptGl+this.ptSd-3)/14)),tune=this.ptCw>8?Math.sqrt(this.ptCs*this.ptCs+this.ptSn*this.ptSn)/this.ptCw:0,tPen=Math.min(1,Math.max(0,(tune-.32)/.20));
this.ptTPen+=(tPen>this.ptTPen?.08:.03)*(tPen-this.ptTPen);this.pConfT=Math.min(1,Math.max(0,(ratio-.05)/.13))*ev*(1-tPen);this.tuneSing=tPen*evSing;}
measureMixTail(direct,diffuse,musicHold,noiseGate){
const history=this.tailHistory,n=history.length>>1,cursor=this.tailWrite;
this.tailDry+=this.tailEnergyRate*(direct-this.tailDry);
this.tailDiffuse+=this.tailEnergyRate*(diffuse-this.tailDiffuse);
const short=2*((cursor+n-this.tailShort)%n),long=2*((cursor+n-this.tailLong)%n);
const shortDirect=history[short],longDirect=history[long];
const shortDiffuse=history[short+1],longDiffuse=history[long+1];
history[2*cursor]=this.tailDry;history[2*cursor+1]=this.tailDiffuse;
this.tailWrite=(cursor+1)%n;
const origin=Math.max(shortDirect,longDirect),diffuseBefore=Math.max(shortDiffuse,.48*longDiffuse);
const stopped=1-this.ss(.34,.75,this.tailDry/(origin+1e-12));
const tailRatio=this.tailDiffuse/(diffuseBefore+1e-12);
const decay=this.ss(.055,.20,tailRatio)*(1-this.ss(.73,.97,tailRatio));
const linked=this.ss(.024,.135,diffuseBefore/(origin+1e-12))*this.ss(.033,.26,this.tailDiffuse/(this.tailDry+this.tailDiffuse+1e-12));
const level=this.ss(.00016,.0016,origin)*this.ss(.000006,.000052,this.tailDiffuse);
const evidence=stopped*decay*linked*level*(1-.91*musicHold)*noiseGate;
this.mixTail+=(evidence>this.mixTail?this.tailAttack:this.tailRelease)*(evidence-this.mixTail);
}
stftHop(){
this._stftPass1Bins();
this._stftAnalyzeScene();
this._stftComputeGains();
this._stftPass2Synthesize();
this._stftUpdateTargets();
}
_stftPass1Bins(){
const N=this.vfN,H=this.vfH,NM=this.vfNM,w=this.win,re=this.re,im=this.im,iL=this.inL,iR=this.inR,o=this.inW;
this.accL.copyWithin(0,H);this.accL.fill(0,H);this.accR.copyWithin(0,H);this.accR.fill(0,H);
this.accS.copyWithin(0,H);this.accS.fill(0,H);this.accW.copyWithin(0,H);this.accW.fill(0,H);
for(let j=0;j<N;j++){const p=(o+j)&NM,wj=w[j];re[j]=iL[p]*wj;im[j]=iR[p]*wj;}
this.fft(re,im,false);
// === PASS 1 : Décomposition STFT 3-Flux WIENER EXACTE v66 + Speech Prior Harmonique/Formantique par bande ===
const PLL=this.PLL,PRR=this.PRR,PLRr=this.PLRr,PLRi=this.PLRi,PMC=this.PMC,flC=this.flC,bgC=this.bgC,PMR=this.PMR,bgR=this.bgR,spC=this.spC,dmC=this.dmC,spR=this.spR,speechPrior=this.speechPrior;
const cRe=this.cRe,cIm=this.cIm,rlRe=this.rlRe,rlIm=this.rlIm,rrRe=this.rrRe,rrIm=this.rrIm,aFr=this.aFr,wOffPan=this.wOffPan;
const isNextOrCustHop=this.calMode>=2;
const bLo=this.barkLo,bHi=this.barkHi,bWLo=this.barkWLo,bWHi=this.barkWHi,wVoc=this.wVoc,wHarsh=this.wHarsh,wSib=this.wSib,wChas=this.wChas,wDet=this.wDet,wElevAir=this.wElevAir;
const eBarkC=this.eBarkC,eBarkBg=this.eBarkBg;eBarkC.fill(0);eBarkBg.fill(0);
const nsBinBand=this.nsBinBand,nsBandE=this.nsBandE,nsBandInPh=this.nsBandInPh;
if(isNextOrCustHop){nsBandE.fill(0);nsBandInPh.fill(0);}
const aCoh=this.aCoh,bCoh=1-aCoh,aFlM=this.aFlM,bFlM=1-aFlM,flRise=this.flRise,aSpRel=this.aSpRel,bgF=this.aBgF,bgM=this.aBgM,bgS=this.aBgS;
let eVocLo120=1e-20,eVocMid500=1e-20,eVocBodyC=1e-20,eVocPresC=1e-20,eUp=1e-20,eVocTot=1e-20,eTot=1e-20,eL=1e-20,eR=1e-20,eMidU=1e-20,eDiffU=1e-20,eSideU=1e-20,eElevA=1e-20,eVoc=1e-20,eVocFl=1e-20,eFormant=1e-20,eNoiseHi=1e-20,vocBinMax=0,vocBinSum=1e-20,vocBinCnt=0,eMidVocSal=1e-20,eDiffVocSal=1e-20,eHarsh=1e-20,eSib=1e-20,eChas=1e-20,eDet=1e-20,originalStage=0,tailDiffuse=0,speechPriorSum=0,speechPriorW=1e-12,eOrchBody=1e-20,eOrchUpper=1e-20,orchTop1=0,orchTop2=0,nsEMid=1e-20,nsEDiff=1e-20,nsSubE=1e-20,nsHiE=1e-20,nsTonalPeak=0,nsTonalSum=1e-20,nsTonalCnt=0;
const kLo=this.kLo,kHi=this.kHi,binHz=this.fs/N,f0Now=this.ptF0Hz,hasF0=f0Now>=68&&f0Now<=450,spkChg=this.speakerChange;
for(let k=1;k<H;k++){
const kn=N-k,zr=re[k],zi=im[k],nr=re[kn],ni=im[kn];
const xlr=.5*(zr+nr),xli=.5*(zi-ni),xrr=.5*(zi+ni),xri=.5*(nr-zr);
const pl=xlr*xlr+xli*xli,pr=xrr*xrr+xri*xri;
const pll=aCoh*PLL[k]+bCoh*pl+1e-24,prr=aCoh*PRR[k]+bCoh*pr+1e-24;
let plr=aCoh*PLRr[k]+bCoh*(xlr*xrr+xli*xri),pli=aCoh*PLRi[k]+bCoh*(xli*xrr-xlr*xri);
if(plr>-1e-24&&plr<1e-24)plr=0;if(pli>-1e-24&&pli<1e-24)pli=0;
PLL[k]=pll;PRR[k]=prr;PLRr[k]=plr;PLRi[k]=pli;
const denLR=Math.sqrt(pll*prr)+1e-20,coher=Math.min(1,Math.sqrt(plr*plr+pli*pli)/denLR);
const inPh=plr>0?Math.min(1,plr/(.5*(pll+prr)+1e-20)):0,bal=Math.abs(pll-prr)/(pll+prr+1e-20);
// Estimateur de Wiener exact : wC = 2*inPh/(1+inPh)*(1-balMask), wA <= 1-wC, wP = 1-wC-wA (partition exacte = 1!)
const wC=(2*inPh/(1+inPh))*(1-this.ss(.18,.58,bal));
// Détection vocale étendue +/-35% hors-centre en phase cohérente (Next/Custom/Héritage uniquement, zéro fuite musique stéréo)
const wVocOff=isNextOrCustHop?Math.max(wC,(2*inPh/(1+inPh))*(1-this.ss(.48,.84,bal))*this.ss(.86,.96,coher)):wC;
wOffPan[k]=isNextOrCustHop&&(wVocOff>wC)?(wVocOff-wC):0;
const wA=Math.min(1-wC,(1-this.ss(.35,.82,coher))*(1-this.ss(.28,.72,bal)));
const wP=Math.max(0,1-wC-wA);
const mr=.5*(xlr+xrr),mi=.5*(xli+xri);
const cr=wC*mr,ci=wC*mi,rlr=xlr-cr,rli=xli-ci,rrr=xrr-cr,rri=xri-ci,af=wA/(wP+wA+1e-12);
cRe[k]=cr;cIm[k]=ci;rlRe[k]=rlr;rlIm[k]=rli;rrRe[k]=rrr;rrIm[k]=rri;aFr[k]=af;
const pmc=cr*cr+ci*ci;
const pmcDet=isNextOrCustHop?(wVocOff*wVocOff*(mr*mr+mi*mi)):pmc;
const pmS=aFlM*PMC[k]+bFlM*pmcDet+1e-24;PMC[k]=pmS;
const voiceHold=(this.dlgConf>.22||this.pConf>.25)&&(isNextOrCustHop?wVocOff>.35:wC>.45)&&wVoc[k]>0;
const fl=voiceHold?flC[k]:flC[k]*flRise;flC[k]=fl<pmS*.46?fl:pmS*.46;
let bg=bgC[k];if(bg<=1e-18)bg=pmS;else if(pmS<.25*bg)bg+=bgF*(pmS-bg);else if(pmS>2.2*bg)bg+=(spkChg>.25?bgM:bgS)*(pmS-bg);else bg+=bgM*(pmS-bg);bgC[k]=bg;
const pmr=.5*(rlr*rlr+rli*rli+rrr*rrr+rri*rri),prS=aFlM*PMR[k]+bFlM*pmr+1e-24;PMR[k]=prS;
let bgr=bgR[k];if(bgr<=1e-18)bgr=prS;else if(prS<.25*bgr)bgr+=bgF*(prS-bgr);else if(prS>2.2*bgr)bgr+=bgS*(prS-bgr);else bgr+=bgM*(prS-bgr);bgR[k]=bgr;
const sp=Math.max(0,Math.min(1,(pmS/(flC[k]+1e-20)-1.50)/4.4));
const spD=Math.max(0,Math.min(1,(pmS/(bg+1e-20)-1.55)/3.4));
const spr=Math.max(0,Math.min(1,(prS/(bgr+1e-20)-1.45)/3.2));
spC[k]+=(sp>spC[k]?.46:aSpRel)*(sp-spC[k]);
spR[k]+=(spr>spR[k]?.40:aSpRel)*(spr-spR[k]);
const dm=Math.min(sp,spD)*wDet[k];dmC[k]+=(dm>dmC[k]?.48:aSpRel)*(dm-dmC[k]);
// Speech Prior harmonique & formantique par bande (comb désaliasé <= 8*f0)
const wv=wVoc[k];
if(wv>0){
const freq=k*binHz;
let hComb=.72;
if(hasF0&&freq<=8*f0Now){
const hRatio=freq/f0Now,hDist=Math.abs(hRatio-Math.round(hRatio));
const rawComb=Math.max(.45,1-.85*hDist);
const fade=freq<=6*f0Now?1:1-(freq-6*f0Now)/(2*f0Now);
hComb=.72+fade*(rawComb-.72);
}
const priorK=wv*this.ss(.25,.78,isNextOrCustHop?wVocOff:wC)*(.42+.58*spC[k])*hComb;
speechPrior[k]+=.38*(priorK-speechPrior[k]);
speechPriorSum+=speechPrior[k]*pmcDet;speechPriorW+=pmcDet*wv;
}else{speechPrior[k]=0;}
const eBin=.5*(pl+pr);eTot+=eBin;eL+=pl;eR+=pr;
const fkN=k*binHz;if(fkN>=120&&fkN<250)eVocLo120+=pmS;else if(fkN>=450&&fkN<2400)eVocMid500+=pmS;
if(isNextOrCustHop&&fkN>=120&&fkN<=3200){
if(fkN<=400)eOrchBody+=eBin;else if(fkN>=450)eOrchUpper+=eBin;
if(eBin>=orchTop1){orchTop2=orchTop1;orchTop1=eBin;}else if(eBin>orchTop2){orchTop2=eBin;}
}
if(isNextOrCustHop){
const nb=nsBinBand[k];
if(nb>=0){const sCoh=Math.max(-1,Math.min(1,plr/(.5*(pll+prr)+1e-20)));nsBandE[nb]+=eBin;nsBandInPh[nb]+=eBin*sCoh*(1-.45*bal);}
nsEMid+=mr*mr+mi*mi;nsEDiff+=.25*((xlr-xrr)*(xlr-xrr)+(xli-xri)*(xli-xri))*(1-.5*coher);
if(fkN<165)nsSubE+=eBin;
if(fkN>=4000)nsHiE+=eBin;
if(fkN>=450&&fkN<=2800){nsTonalSum+=eBin;nsTonalCnt++;if(eBin>nsTonalPeak)nsTonalPeak=eBin;}
}
const fgS=pmS>flC[k]?pmS-flC[k]:0;
if(fkN>=180&&fkN<680)eVocBodyC+=fgS;else if(fkN>=1350&&fkN<=4200)eVocPresC+=fgS;
if(k>=kLo&&k<=kHi){
eMidU+=pmc;eDiffU+=pmr*af;eSideU+=.25*((xlr-xrr)*(xlr-xrr)+(xli-xri)*(xli-xri));
const freq=k*binHz;
if(freq>=680&&freq<=3600)eFormant+=pmS;
if(freq>=4800&&freq<=14500)eNoiseHi+=pmS;
if(freq>=250&&freq<=3600){vocBinSum+=pmS;vocBinCnt++;if(pmS>vocBinMax)vocBinMax=pmS;}
if(freq>=300&&freq<=5500){
const side=.25*((xlr-xrr)*(xlr-xrr)+(xli-xri)*(xli-xri));
originalStage+=eBin;
tailDiffuse+=side*(1-.65*spC[k])*(1-this.ss(.40,.81,bal));
}
if(wElevAir[k]>.05){
const sideE=.25*((xlr-xrr)*(xlr-xrr)+(xli-xri)*(xli-xri));
eElevA+=(pmr*af+(!this.heritage&&this.calMode>=2?.55*sideE*(1-this.ss(.40,.81,bal)):0))*wElevAir[k];
}
if(wv>0){const vSalW=spC[k]*wv;eMidVocSal+=pmcDet*vSalW;eDiffVocSal+=pmr*vSalW;}
eUp+=eBin;if(wv>0){eVoc+=pmS*wv;eVocTot+=pmcDet*wv;eVocFl+=flC[k]*wv;}
if(wHarsh[k]>.05)eHarsh+=eBin*wHarsh[k];
if(wSib[k]>.05)eSib+=pmc*wSib[k];
if(wChas[k]>.05)eChas+=eBin*wChas[k];
if(wDet[k]>.05)eDet+=pmS*wDet[k];
const b0=bLo[k],b1=bHi[k];
if(b0>=0){const w0=bWLo[k];eBarkC[b0]+=Math.max(0,pmS-flC[k])*wv*w0;eBarkBg[b0]+=(pmr+flC[k])*w0;}
if(b1>=0){const w1=bWHi[k];eBarkC[b1]+=Math.max(0,pmS-flC[k])*wv*w1;eBarkBg[b1]+=(pmr+flC[k])*w1;}
}
}
const h=this._h;
h[0]=eVocLo120;h[1]=eVocMid500;h[2]=eVocBodyC;h[3]=eVocPresC;h[4]=eUp;h[5]=eVocTot;h[6]=eTot;h[7]=eL;h[8]=eR;h[9]=eMidU;h[10]=eDiffU;h[11]=eSideU;h[12]=eElevA;h[13]=eVoc;h[14]=eVocFl;h[15]=eFormant;h[16]=eNoiseHi;h[17]=vocBinMax;h[18]=vocBinSum;h[19]=vocBinCnt;h[20]=eMidVocSal;h[21]=eDiffVocSal;h[22]=eHarsh;h[23]=eSib;h[24]=eChas;h[25]=eDet;h[26]=originalStage;h[27]=tailDiffuse;h[28]=speechPriorSum;h[29]=speechPriorW;h[30]=eOrchBody;h[31]=eOrchUpper;h[32]=orchTop1;h[33]=orchTop2;h[34]=nsEMid;h[35]=nsEDiff;h[36]=nsSubE;h[37]=nsHiE;h[38]=nsTonalPeak;h[39]=nsTonalSum;h[40]=nsTonalCnt;h[41]=spkChg;
}
_stftAnalyzeScene(){
const h=this._h,eBarkC=this.eBarkC,eBarkBg=this.eBarkBg;
const eVocBodyC=h[2],eVocPresC=h[3],eUp=h[4],eVocTot=h[5],eTot=h[6],eL=h[7],eR=h[8],eMidU=h[9],eDiffU=h[10],eSideU=h[11],eVoc=h[13],eVocFl=h[14],eFormant=h[15],eNoiseHi=h[16],vocBinMax=h[17],vocBinSum=h[18],vocBinCnt=h[19],eMidVocSal=h[20],eDiffVocSal=h[21],eHarsh=h[22],eSib=h[23],eChas=h[24],speechPriorSum=h[28],speechPriorW=h[29],eOrchBody=h[30],eOrchUpper=h[31],orchTop1=h[32],orchTop2=h[33],nsEMid=h[34],nsEDiff=h[35],nsSubE=h[36],nsHiE=h[37],nsTonalPeak=h[38],nsTonalSum=h[39],nsTonalCnt=h[40],spkChg=h[41];
// === DÉCISIONS GLOBALES & BARK (187,5 Hz) ===
const norm=this.eNorm,eTotN=eTot*norm,eUpN=eUp*norm,rmsTot=Math.sqrt(eTotN),rmsVoc=Math.sqrt(eVoc*norm),rmsVocTot=Math.sqrt(eVocTot*norm),rmsFormant=Math.sqrt(eFormant*norm);
if(this.eSwL<=1e-12&&eUpN>1e-9){this.eSwS=eUpN;this.eSwL=eUpN;}else{this.eSwS+=this.aSwS*(eUpN-this.eSwS);this.eSwL+=this.aSwL*(eUpN-this.eSwL);}
if(this.cutHops>0){
this.cutAfter+=eUpN;
if(--this.cutHops===0){
const next=this.cutAfter/this.cutWindow;
if(this.cutBefore>.00032&&next<this.cutBefore*.25){
this.eSwS=this.eSwL=Math.max(1e-10,next);
this.prevSw=this.cSwell=0;
this.cutSettle=Math.round(.22/this.hopS);
this.cutCount++;
}
}
}
if(this.cutSettle>0)this.cutSettle--;
// [LOOP 3] Profil mode gelé (v66 / current / custom / next) + table de couplage L1..L7
const T=this.tuning,P=TraverseeImmersionWorklet.PROFILES[this.heritage?0:this.calMode&3];this.prof=P;
const isV66=P.isV66,isCust=P.isCust,isNext=P.isNext,nx=P.nx;
const swS=Math.sqrt(this.eSwS+1e-12),swL=Math.sqrt(this.eSwL+1e-10);
this.cMedR=Math.max(swS,.035);
const wFan=this.wFan,wAct=this.wAct,wEmo=this.wEmo,wVoi=this.wVoi,wCon=this.wCon,wStd=Math.max(0,1-wFan-wAct-wEmo-wVoi-wCon);
const imm=this.immS,immC=Math.min(1,imm),vAmt=this.voiceS,rAmt=this.reflS,subAmt=this.subS,spk=this.spkMix,d20=this.d20Mix,actD=this.activeDrive,lowVol=1-this.volS,hiVol=Math.max(0,(this.volS-.55)/.45);
// Compensation bas volume (15–25 % HP : volS < 0.50) & Mode Nuit doux — strictement isolés sur Next / Sur-Mesure (0.00e+0 sur v66/Actuel et à volume modéré/haut)
const isNextOrCust=(this.calMode>=2);
const deepLowVolHeadroom=(1-.80*this.ss(-14,-4,this.totDb||-40))*(1-this.ss(10.5,15.0,this.inCrestDb||8));
const deepLowVol=isNextOrCust?spk*(1-this.ss(.18,.50,this.volS))*deepLowVolHeadroom:0;
const nightAmt=isNextOrCust?this.nightS:0;
const nightPeakTame=nightAmt*this.ss(-14,-4,this.totDb||-40);
// [LOOP 1] Plancher signal strict & fenêtre d'intimité calme (bloque expansion/réverb sur le souffle < -42 dBFS)
const totDb=4.342944819*Math.log(eTotN+1e-20),sigFloorGate=this.ss(T.floor.gateLoDb,T.floor.gateHiDb,totDb);this.totDb=totDb;this.sigFloorGateSm=sigFloorGate;
if(isNextOrCust){
const orchBodyShare=this.ss(.08,.25,eOrchBody/(eTot+1e-20));
const orchUpperPres=this.ss(.15,.45,eOrchUpper/(eOrchBody+1e-20));
const orchNotPure=1-this.ss(.58,.82,(orchTop1+orchTop2)/(eOrchBody+eOrchUpper+1e-20));
const orchCplxTgt=sigFloorGate*orchBodyShare*orchUpperPres*orchNotPure;
this.orchComplex+=(orchCplxTgt>this.orchComplex?.18:.24)*(orchCplxTgt-this.orchComplex);
this._runNeuralStem4(eTot,norm,eL,eR,nsEMid,nsEDiff,nsSubE,nsHiE,nsTonalPeak,nsTonalSum,nsTonalCnt,this.syllMod,sigFloorGate);
}else{this.orchComplex=0;if(this.nsHasPrev||this.stemVoice>0||this.stemSfx>0||this.stemMusic>0||this.stemAmb>0)this._resetNeuralStem4();}
const intimate=sigFloorGate*(1-this.ss(T.floor.intimateLoDb,T.floor.intimateHiDb,totDb));
// Pan, centre & diffusion (tolérance voix +/-35% hors-centre sur Next/Custom/Héritage sans recentrage artificiel)
const rL=Math.sqrt(eL),rR=Math.sqrt(eR),panS=(rL-rR)/(rL+rR+1e-12);
this.panAbs+=.25*(Math.abs(panS)-this.panAbs);
const offPanGate=1-this.ss(.10,.26,this.cDiffUp);
const panEff=isNextOrCust?(this.panAbs+offPanGate*(Math.max(0,this.panAbs-.24)*1.35-this.panAbs)):this.panAbs;
const cLockT=Math.max(0,1-1.6*panEff)*(1-.50*Math.min(1,Math.abs(this.ctrlLat)*2.4));
this.centerLock+=.28*(cLockT-this.centerLock);
const diffInst=Math.min(1,(eDiffU/(eMidU+eDiffU+1e-18))*1.55);
this.cDiffUp+=.22*(diffInst-this.cDiffUp);
// [LOOP 2] Modulation syllabique, SNR vocal & détection parole immunisée aux explosions stéréo
if(this.vEnvS<1e-4&&rmsVoc>1.5e-3){this.vEnvF=rmsVoc;this.vEnvS=rmsVoc;}else{this.vEnvF+=this.aSyllF*(rmsVoc-this.vEnvF);this.vEnvS+=this.aSyllS*(rmsVoc-this.vEnvS);}
if(this.tEnvS<1e-4&&rmsVocTot>1.5e-3){this.tEnvF=rmsVocTot;this.tEnvS=rmsVocTot;}else{this.tEnvF+=this.aSyllF*(rmsVocTot-this.tEnvF);this.tEnvS+=this.aSyllS*(rmsVocTot-this.tEnvS);}
const dEnv=this.vEnvF-this.vEnvS,eDen=this.vEnvS+.0018,dTot=this.tEnvF-this.tEnvS,tDen=this.tEnvS+.0018;
const sMod=Math.min(1,(dEnv<0?-dEnv:dEnv)/eDen);
const sUp=dEnv>0&&dTot>0?Math.min(1,dEnv/eDen,2.5*dTot/tDen):0,sDn=dEnv<0&&dTot<0?Math.min(1,-dEnv/eDen,-2.5*dTot/tDen):0;
this.syllRise=sUp>this.syllRise?this.syllRise+.35*(sUp-this.syllRise):this.syllRise*this.aSyllOscDk;this.syllFall=sDn>this.syllFall?this.syllFall+.35*(sDn-this.syllFall):this.syllFall*this.aSyllOscDk;
const syllOsc=Math.sqrt(this.syllRise*this.syllFall);
let fSyllOsc=0;
if(isNext){
if(this.fEnvS<1e-5&&rmsFormant>5e-4){this.fEnvF=rmsFormant;this.fEnvS=rmsFormant;}else{this.fEnvF+=this.aSyllF*(rmsFormant-this.fEnvF);this.fEnvS+=this.aSyllS*(rmsFormant-this.fEnvS);}
const dfEnv=this.fEnvF-this.fEnvS,fDen=this.fEnvS+.0006;
const fUp=dfEnv>.36*fDen?Math.min(1,(dfEnv-.36*fDen)/(fDen*.64)):0,fDn=-dfEnv>.36*fDen?Math.min(1,(-dfEnv-.36*fDen)/(fDen*.64)):0;
this.fSyllRise=fUp>this.fSyllRise?this.fSyllRise+.35*(fUp-this.fSyllRise):this.fSyllRise*this.aSyllOscDk;
this.fSyllFall=fDn>this.fSyllFall?this.fSyllFall+.35*(fDn-this.fSyllFall):this.fSyllFall*this.aSyllOscDk;
fSyllOsc=Math.sqrt(this.fSyllRise*this.fSyllFall)*this.ss(.68,.92,eMidVocSal/(eMidVocSal+.45*eDiffVocSal+1e-18));
}
const syllOscNext=isNext?Math.max(syllOsc,fSyllOsc):syllOsc;
this.syllMod+=(sMod>this.syllMod?this.aSyllUp:this.aSyllDn)*(sMod-this.syllMod);
const snrVoc=4.342944819*Math.log(eVoc/(eVocFl+1e-20));
this.vfDom+=.05*(this.ss(10,25,snrVoc)-this.vfDom);
if(swS>.012){const cr=Math.min(3,Math.max(.8,(rmsTot+.004)/(swS+.004)));this.crestAvg+=this.aCrest*(cr-this.crestAvg);}
this.cUnsq=Math.max(0,Math.min(1,(1.42-this.crestAvg)/.28))*(1-.85*wVoi)*immC;
const vGate=this.ss(T.floor.vGateLo,T.floor.vGateHi,rmsVoc),vocBinPurity=eMidVocSal/(eMidVocSal+.45*eDiffVocSal+1e-18),mPurityRaw=Math.min(1,Math.max(eMidU/(eMidU+.40*eDiffU+1e-18),vocBinPurity*this.ss(1.8,7.0,snrVoc)*vGate));
const stereoBreak=diffInst>.48&&mPurityRaw<.56&&!(vocBinPurity>.55&&snrVoc>2.2&&vGate>.15);
if(stereoBreak){this.ptGl*=.60;this.pConfT*=.60;}
this.pConf+=(this.pConfT>this.pConf?.42:(stereoBreak?.32:.08))*(this.pConfT-this.pConf);
const priorConf=Math.min(1,(speechPriorSum/speechPriorW)*1.65);
const modBidirect=Math.max(syllOsc,this.pConf*this.syllMod);
const vocEvidence=priorConf*this.ss(.030,.14,modBidirect)*this.ss(2.0,7.5,snrVoc);
const pConfGate=Math.max(this.pConf,.88*vocEvidence)*this.ss(.22,.56,Math.max(mPurityRaw,.88*vocEvidence));
const syllConf=this.centerLock*this.ss(.035,.14,syllOsc)*this.ss(2.4,8.8,snrVoc)*(1-.85*this.singScore)*(1-.75*this.ptTPen),vConfEff=Math.max(pConfGate,.92*syllConf*this.ss(.20,.52,Math.max(mPurityRaw,.88*vocEvidence)));
const mPurity=Math.max(mPurityRaw,.94*vConfEff);
const subTuneGuard=(this.ptF0Hz<115&&vocBinPurity>.55)?(1-.80*this.ss(.035,.15,this.syllMod)):1;
const herSpeechSingGuard=this.heritage?(1-this.ss(.34,.44,this.syllMod)):1;
const singDiffBranch=this.cDiffUp>.24&&this.syllMod<.22?(1-this.ss(.10,.24,this.syllMod))*this.ss(.20,.50,this.cDiffUp):0;
const singTgt=Math.max(vGate*singDiffBranch,Math.min(1,vGate*1.4)*this.tuneSing*subTuneGuard*(1-.65*this.pConfT)*(isNext?(1-this.ss(.16,.32,syllOsc)):herSpeechSingGuard));
this.singScore+=(singTgt>this.singScore?this.aSingUp:this.aSingDn)*(singTgt-this.singScore);
const sFoc=this.centerLock*mPurity*Math.max(this.ss(.035,.14,modBidirect)*this.ss(.22,.56,Math.max(mPurityRaw,.82*vocEvidence)),.92*vConfEff,this.ctrlVoiceG>.08?.94*this.ctrlVoiceG:0);
const pitchHold=Math.max(this.pConf,syllOsc);
const formantRatioNext=isNext?this.ss(.015,.085,eFormant/(eVoc+1e-18)):1;
const vocPeakRatio=vocBinCnt>0?vocBinMax/(vocBinSum/vocBinCnt+1e-20):0;
const rmsNoiseHi=Math.sqrt(eNoiseHi*norm),rmsLowB=Math.sqrt(Math.max(0,eTot-eUp)*norm);
const nrHi=eNoiseHi/(eVoc+1e-18);
const explDrive=this.ss(.012,.036,Math.max(rmsLowB,.45*rmsNoiseHi*this.ss(1.25,2.20,nrHi)));
const noiseFlatRejNext=isNext?(1-.96*explDrive*this.ss(.45,1.05,nrHi)*(1-this.ss(5.2,10.5,vocPeakRatio))*(1-.85*this.pConf)):1;
const formantGateNext=isNext?(this.ss(.00035,.0014,rmsFormant)*formantRatioNext*noiseFlatRejNext):1;
const tuneRejNext=isNext?(1-.92*this.tuneSing*(1-this.ss(.14,.30,syllOsc)))*(1-.82*this.ptTPen*(1-.45*this.pConf)*(1-this.ss(.14,.30,syllOsc))):(1-.55*this.tuneSing*(1-pitchHold));
// Protection anti-baisse vocale : si une parole syllabique est déjà verrouillée, un vrai choc grave (<180 Hz) ne casse pas dlgConf
// [LOOP 10] Stem 1 (Voix pure) renforce l'ancrage vocal en bataille sans jamais fuir sur explosion pure ou musique anti-phase
const nsVocBattle=isNext?(this.stemVoice*this.ss(.10,.45,this.stemSfx)*this.centerLock*this.ss(.35,.72,mPurityRaw)*formantGateNext*sigFloorGate*(1-.88*this.singScore)*tuneRejNext):0;
const activeSpeechShield=(isNext&&this.dlgConf>.35&&syllOsc>.10&&this.tuneSing<.18&&(1-this.singScore)>.50&&rmsFormant>.0008&&vocBinPurity>.42&&this.bAtt>.18&&rmsLowB>.025)?.42:(isNext?Math.min(.55,T.neural4Stem.voiceBattleBoost*1.6*nsVocBattle):0);
const impRejNext=isNext?Math.max(activeSpeechShield,1-Math.min(1,1.35*Math.max(this.bAtt,this.tdA,.95*this.tdSu))):1;
// [LOOP 2] Détection réaliste de voix parlée sur mix cinéma/musique (strictement isolée sur Aura Next / Sur-Mesure, immunisée musique/sub/impacts)
const realMixDlgNext=isNext?(this.centerLock*vGate*formantGateNext*impRejNext*this.ss(.34,.72,vocBinPurity)*this.ss(.20,.58,priorConf)*this.ss(1.5,5.8,snrVoc)*this.ss(.042,.15,Math.max(syllOscNext,.85*this.pConf*this.syllMod))*(1-.88*this.singScore)*tuneRejNext):0;
const herFormantGuard=this.heritage?this.ss(.0009,.0068,eFormant/(eVoc+1e-18)):1;
const dFastT=isNext?Math.max(sFoc*vGate*formantGateNext*impRejNext*(1-.88*this.singScore)*tuneRejNext*(1-.48*this.ptTPen*(1-.60*this.pConf)),realMixDlgNext):Math.max(sFoc*vGate*herFormantGuard*(1-.82*this.singScore)*(1-.48*this.ptTPen*(1-pitchHold)),realMixDlgNext);
const dConfT=isNext?Math.max(sFoc*vGate*formantGateNext*impRejNext*(1-.88*this.singScore)*tuneRejNext*(.15+.85*vConfEff),.92*realMixDlgNext):Math.max(sFoc*vGate*herFormantGuard*(1-.84*this.singScore)*(1-.55*this.tuneSing*(1-pitchHold))*(.15+.85*vConfEff),.92*realMixDlgNext);
// Bascule rapide (~22 ms, 0 ms de latence audio) sur vraie coupure de plan / musique large, sans jamais couper une réplique active
const cutNow=this.cutPend;this.cutPend=false;
if(cutNow){this.panAbs*=.42;this.dlgHold=0;}
const pAttAny=Math.max(this.pAtt,this.pAttL,this.pAttR);
const speechStillPresent=isNextOrCust&&this.dlgConf>.30&&syllOsc>.10&&this.tuneSing<.18&&(1-this.singScore)>.50&&vGate>.22&&mPurityRaw>.36&&!cutNow&&!stereoBreak;
const sceneShift=dConfT<.10&&(cutNow||stereoBreak||diffInst>.34||this.tdA>.28||((!(speechStillPresent&&rmsLowB>.025))&&this.bAtt>.28)||(!speechStillPresent&&(pAttAny>.28||Math.abs(panS)>.24))||Math.abs(panS)>(isNextOrCust?.38:.24)||Math.abs(this.ctrlLat)>.14||eUpN>1.75*this.eSwS);
const aDlgAtk=Math.min(.62,this.aDlgUp*(1+.85*spkChg));
const aDlgRel=sceneShift?.34:this.aDlgDn;
this.dlgFast+=(dFastT>this.dlgFast?aDlgAtk:aDlgRel)*(dFastT-this.dlgFast);
if(dConfT>.14){this.dlgHold=this.dlgHoldMax;this.dlgConf+=aDlgAtk*(Math.min(1,dConfT*1.18)-this.dlgConf);}
else if(sceneShift){this.dlgHold=0;this.dlgConf+=.34*(dConfT-this.dlgConf);}
else if(this.dlgHold>0)this.dlgHold--;
else this.dlgConf+=this.aDlgDn*(dConfT-this.dlgConf);
// Arc émotionnel + respiration orchestrale & indices audio-visuels temps réel
const musCue=Math.max(0,Math.min(1,this.ctrlMusic)),depthCue=Math.max(0,Math.min(1,this.ctrlDepth)),latCue=Math.min(1,Math.abs(this.ctrlLat)*1.8);
const kSw=1+1.65*wEmo+.42*wFan+.34*wCon+.24*wStd-.35*wVoi;
const newSw=Math.max(-.08,Math.min(.88,(swS/(swL+1e-5)-1)*.76*kSw));
const swEdge=Math.max(0,newSw-this.prevSw)*8.2;this.prevSw=newSw;
this.swellEdge+=.22*(Math.min(1,swEdge)-this.swellEdge);
this.cSwell+=.25*(newSw-this.cSwell);const swPos=Math.max(0,this.cSwell)*sigFloorGate;
const lvlClimb=this.ss(P.lvlClimbLo,P.lvlClimbHi,swS)*this.ss(.12,.52,this.cDiffUp);
// Arc narratif lent (~2,5 s, Aura Next / Sur-Mesure uniquement) + enveloppes d'impact adaptées par Look
const arcTgt=isNext?sigFloorGate*this.ss(.05,.38,Math.max(swPos,lvlClimb*.85))*(1-.70*this.dlgConf):0;
this.arcCrescendo+=this.aArcCresc*(arcTgt-this.arcCrescendo);
if(isNext){
const wN=Math.max(0,1-(wFan+wAct+wEmo+wVoi+wCon));
const defAtk=6.0*wN+6.5*wFan+5.0*wAct+8.0*wEmo+8.5*wVoi+7.0*wCon;
const defBody=75.0*wN+95.0*wFan+90.0*wAct+60.0*wEmo+50.0*wVoi+70.0*wCon;
const tgtAtk=this.userCustomImpactAtk?this.impactAttackMs:defAtk;
const tgtBody=this.userCustomImpactBody?this.impactBodyMs:defBody;
if(Math.abs(tgtAtk-this.effImpactAtkMs)>.05){this.effImpactAtkMs=tgtAtk;this.tdDecA=Math.exp(-1/((.0055*tgtAtk)*this.fs));}
if(Math.abs(tgtBody-this.effImpactBodyMs)>.25){this.effImpactBodyMs=tgtBody;this.bDec=Math.exp(-1/((tgtBody*.00072)*this.fs));}
}else if(!this.userCustomImpactAtk&&this.effImpactAtkMs!==6.0){
this.effImpactAtkMs=6.0;this.tdDecA=Math.exp(-1/(.044*this.fs));
}else if(!this.userCustomImpactBody&&this.effImpactBodyMs!==75.0){
this.effImpactBodyMs=75.0;this.bDec=Math.exp(-1/(.052*this.fs));
}
const emoUW=Math.min(1,1.35*wEmo+.58*wStd+.52*wFan+.28*wAct+.40*wCon+.08*wVoi);
const diffEmoTerm=isNext?(.40*this.cDiffUp*(1-this.dlgFast)*this.ss(.055,.15,swS)):(.40*this.cDiffUp*(1-this.dlgFast));
const emoTrig=(this.cutSettle>0?.48:1)*sigFloorGate*Math.min(1,(swPos*(3.9+1.6*wEmo)+.92*this.swellEdge+(0.92+0.35*wEmo)*this.singScore+.98*lvlClimb+(.45+.30*wEmo)*musCue+.30*depthCue+diffEmoTerm)*(1-(.78-.24*wEmo)*this.dlgConf*(1-this.singScore)));
const aEmoAtk=sceneShift?Math.max(this.aEmoUp,.24):this.aEmoUp;
const aEmoRel=this.cutSettle>0?this.cutRelease:this.aEmoDn;
this.emoBloom+=(emoTrig>this.emoBloom?aEmoAtk:aEmoRel)*(emoTrig-this.emoBloom);
const emoU=this.emoBloom*emoUW,emoB=this.emoBloom*(1.45*wEmo+.22*wStd+.20*wFan);
const eCtxT=sigFloorGate*Math.min(1,Math.max((1.34+.28*wEmo)*emoU,.92*this.singScore,1.60*swPos,.65*musCue))*(1-.75*wAct);
this.emoCtx+=(sceneShift?.24:.12)*(eCtxT-this.emoCtx);
if(wVoi>.01){let nT=1;if(swS>.18)nT=Math.max(.50,(.18+.32*(swS-.18))/swS);else if(swS>.004&&swS<.075)nT=1+this.ss(.004,.012,swS)*Math.min(.75,(.075/Math.max(swS,.025)-1)*.48);this.nightGain+=(nT<this.nightGain?this.aNightA:this.aNightR)*(nT-this.nightGain);}else this.nightGain+=.1*(1-this.nightGain);
// === [LOOP 2] DÉMASQUAGE BARK (sélectif sur formants vocaux, renforcé en Aura Next même sous musique/décor dense) ===
const modL=Math.max(0,Math.min(1,(.80-this.volS)/.45));
const mixVocConf=isNext?(sigFloorGate*vGate*formantGateNext*impRejNext*this.centerLock*this.ss(.07,.24,Math.max(syllOscNext,.85*this.pConf*this.syllMod))*this.ss(2.4,9.5,snrVoc)*(.65+.35*priorConf)*(1-.85*this.singScore)*tuneRejNext):0;
const dlgEffNext=isNext?Math.max(this.dlgConf,.84*this.dlgFast,.90*mixVocConf):this.dlgConf;
const maxUnmask=actD*Math.min(P.maxUnmaskCap,(P.maxUnmaskBase+P.maxUnmaskMod*modL+.10*wAct+.07*wVoi+.05*wEmo)*(1-.80*wCon)*Math.min(1.28,vAmt/.62));
const streamAdaptOn=this.heritage||(this.useStreamAdapt&&isCust);
const musBarkEase=streamAdaptOn?(1-T.musicPure.barkDuckEase*this.musicPureScore):1;
for(let b=0;b<8;b++){
let tD=0;
if(dlgEffNext>.04&&eBarkC[b]*norm>1e-9){const mrB=eBarkBg[b]/(eBarkC[b]+1e-18);tD=dlgEffNext*this.ss(P.barkMrLo,P.barkMrHi,mrB)*maxUnmask*musBarkEase;}
this.barkDuck[b]+=(tD>this.barkDuck[b]?this.aBarkUp:this.aBarkDn)*(tD-this.barkDuck[b]);
}
// === [LOOP 8 + LOOP 9] PROFILEUR DE FLUX TEMPS RÉEL & BASCULE MUSIQUE PURE (Next 11 Héritage HP & Sur-Mesure uniquement) ===
let sfMacroDb=0,sfVoiceLift=0,sfVoiceDark=0,sfHarshAssist=0,sfWidthBoost=0,sfDynLift=0,vocObsGate=0;
if(streamAdaptOn){
const sa=T.streamAdapt;
const dlgNow=isNext?Math.max(this.dlgConf,.84*this.dlgFast):Math.max(this.dlgConf,.65*this.dlgFast);
const instVoc=Math.max(dFastT,sFoc*vGate*(1-.82*this.singScore)*(1-.80*Math.max(this.bAtt,this.tdA)));
vocObsGate=Math.max(dlgNow,instVoc);
if(this.sfResetRem>0){
this.sfResetRem--;
const ar=this.aSfRst;
this.sfMacroGainDb+=ar*(0-this.sfMacroGainDb);this.sfVoiceLift+=ar*(0-this.sfVoiceLift);this.sfVoiceDark+=ar*(0-this.sfVoiceDark);
this.sfHarshAssist+=ar*(0-this.sfHarshAssist);this.sfWidthBoost+=ar*(0-this.sfWidthBoost);this.sfDynLift+=ar*(0-this.sfDynLift);
}else{
if(totDb>sa.actFloorDb){
const lufsSample=Math.max(-36,Math.min(-4,this.lufsIn));
if(this.sfConf<1e-3){this.sfLufsSlow=lufsSample;this.sfCrestSlow=Math.max(4,Math.min(20,this.inCrestDb));}
else{this.sfLufsSlow+=this.aSfLufs*(lufsSample-this.sfLufsSlow);}
this.sfConf=Math.min(1,this.sfConf+this.aSfObs*(1-this.sfConf));
if(totDb>-36){
this.sfCrestSlow+=this.aSfFeat*(Math.max(3.5,Math.min(20,this.inCrestDb))-this.sfCrestSlow);
const harshFrac=eHarsh/(eUp+1e-18);
this.sfHarshSlow+=this.aSfFeat*(Math.min(.65,harshFrac)-this.sfHarshSlow);
}
if(totDb>-38&&dlgNow<.35){
const sideFrac=eSideU/(eMidU+eSideU+1e-18);
if(this.sfWidthObs<1e-3)this.sfWidthSlow=sideFrac;
else this.sfWidthSlow+=this.aSfFeat*(sideFrac-this.sfWidthSlow);
this.sfWidthObs=Math.min(1,this.sfWidthObs+this.aSfObs*(1-this.sfWidthObs));
}
if(instVoc>.24&&snrVoc>3.5&&syllOsc>.04&&totDb>-38&&this.centerLock>.55&&mPurity>.45&&eVocBodyC*norm>1e-8){
const presRatio=Math.min(2.0,eVocPresC/(eVocBodyC+1e-18));
let bC=0,bBg=0;for(let b=0;b<8;b++){bC+=eBarkC[b];bBg+=eBarkBg[b];}
const maskRatio=Math.min(6.0,bBg/(bC+1e-18));
if(this.sfVocObs<1e-3){this.sfVocBrightSlow=presRatio;this.sfVocMaskSlow=maskRatio;}
else{this.sfVocBrightSlow+=this.aSfVoc*(presRatio-this.sfVocBrightSlow);this.sfVocMaskSlow+=this.aSfVoc*(maskRatio-this.sfVocMaskSlow);}
this.sfVocObs=Math.min(1,this.sfVocObs+this.aSfObs*1.4*(1-this.sfVocObs));
}else if(instVoc<.12&&dlgNow<.12&&this.sfVocObs>1e-4){
this.sfVocObs=Math.max(0,this.sfVocObs-this.aSfObs*.85*this.sfVocObs);
}
}
const cW=this.ss(.10,.65,this.sfConf);
const quietNeed=1-this.ss(sa.lufsLoFull,sa.lufsLoDead,this.sfLufsSlow);
const headroomGuard=(1-this.ss(.18,.36,this.sfPeakSlow))*(1-this.ss(13.5,17.5,this.sfCrestSlow));
const loudNeed=this.ss(sa.lufsHiDead,sa.lufsHiFull,this.sfLufsSlow);
const tMacro=cW*sa.macroMaxDb*(quietNeed*headroomGuard-loudNeed);
const tHarsh=cW*this.ss(.17,.34,this.sfHarshSlow);
const vocObsW=this.ss(.08,.55,this.sfVocObs);
const tDark=cW*vocObsW*(1-this.ss(.05,.20,this.sfVocBrightSlow))*(1-.85*tHarsh);
const tBury=cW*vocObsW*this.ss(2.60,5.20,this.sfVocMaskSlow)*(1-.85*tHarsh);
const tVoc=Math.min(1,Math.max(tDark,.65*tBury))*(1-.70*this.musicPureScore);
const tWidth=cW*this.ss(.08,.55,this.sfWidthObs)*(1-this.ss(.03,.18,this.sfWidthSlow));
const tDyn=cW*(1-this.ss(5.2,9.2,this.sfCrestSlow))*this.ss(-34,-22,this.sfLufsSlow);
this.sfMacroGainDb+=(Math.abs(tMacro)>Math.abs(this.sfMacroGainDb)?this.aSfAtk:this.aSfRel)*(tMacro-this.sfMacroGainDb);
this.sfHarshAssist+=(tHarsh>this.sfHarshAssist?this.aSfAtk:this.aSfRel)*(tHarsh-this.sfHarshAssist);
this.sfVoiceDark+=(tDark>this.sfVoiceDark?this.aSfAtk:this.aSfRel)*(tDark-this.sfVoiceDark);
this.sfVoiceLift+=(tVoc>this.sfVoiceLift?this.aSfAtk:this.aSfRel)*(tVoc-this.sfVoiceLift);
this.sfWidthBoost+=(tWidth>this.sfWidthBoost?this.aSfAtk:this.aSfRel)*(tWidth-this.sfWidthBoost);
this.sfDynLift+=(tDyn>this.sfDynLift?this.aSfAtk:this.aSfRel)*(tDyn-this.sfDynLift);
// [LOOP 9] Bascule Automatique Musique Pure (montée 1,2 s, repli rapide 250 ms sur parole sèche)
const mpSideFrac=eSideU/(eMidU+eSideU+1e-18);
const mpMidPres=this.ss(.005,.020,Math.sqrt(eMidU*norm));
const mpNotSp=(1-this.ss(.16,.44,dlgNow))*(1-this.ss(.20,.42,syllOsc*this.centerLock));
const mpCue=Math.min(1,.88*this.ss(.06,.24,mpSideFrac)+.65*this.ss(.10,.45,Math.max(this.singScore,this.scMusic,musCue)));
const mpCrestG=1-this.ss(15.5,18.0,this.inCrestDb);
const mpTgt=this.ss(sa.actFloorDb,-34,totDb)*mpMidPres*mpNotSp*mpCue*mpCrestG;
this.musicPureScore+=(mpTgt>this.musicPureScore?this.aMusPureUp:this.aMusPureDn)*(mpTgt-this.musicPureScore);
this.sbMusicScore=this.musicPureScore;
}
sfMacroDb=this.sfMacroGainDb;sfVoiceLift=this.sfVoiceLift;sfVoiceDark=this.sfVoiceDark;sfHarshAssist=this.sfHarshAssist;sfWidthBoost=this.sfWidthBoost;sfDynLift=this.sfDynLift;
}else{
if(this.sfConf>0||Math.abs(this.sfMacroGainDb)>1e-4||this.sfVoiceLift>1e-4||this.sfHarshAssist>1e-4||this.sfWidthBoost>1e-4||this.sfDynLift>1e-4||this.musicPureScore>1e-4){
this._resetStreamProfiler(true);
}
if(isNextOrCust){
const dlgSb=Math.max(this.dlgConf,.84*this.dlgFast);
const sbSideFrac=eSideU/(eMidU+eSideU+1e-18);
const sbMidPres=this.ss(.005,.020,Math.sqrt(eMidU*norm));
const sbNotSp=(1-this.ss(.16,.44,dlgSb))*(1-this.ss(.20,.42,syllOsc*this.centerLock));
const sbCue=Math.min(1,.88*this.ss(.06,.24,sbSideFrac)+.65*this.ss(.10,.45,Math.max(this.singScore,this.scMusic,musCue))+.35*this.nsMusicPure*(1-d20));
const sbCrestG=1-this.ss(15.5,18.0,this.inCrestDb);
const sbMpTgt=this.ss(T.streamAdapt.actFloorDb,-34,totDb)*sbMidPres*sbNotSp*sbCue*sbCrestG;
this.sbMusicScore+=(sbMpTgt>this.sbMusicScore?this.aMusPureUp:this.aMusPureDn)*(sbMpTgt-this.sbMusicScore);
}else{this.sbMusicScore=0;}
}
// === [LOOP 7] BOUCLIER ANTI-FATIGUE SPECTRAL (douceur v66 + marge ouverte anti-tassement sur scènes chargées) ===
const rmsH=Math.sqrt(eHarsh*norm),rmsSib=Math.sqrt(eSib*norm),rmsCh=Math.sqrt(eChas*norm);
const hMul=(1-.18*wVoi-.26*wEmo-.12*wFan-.08*wAct)*(1-T.streamAdapt.harshThrDropMax*sfHarshAssist),hThr=((isNext?.042:.056)-.012*hiVol)*hMul;
const hT=rmsH>hThr?Math.min(.36+.16*wEmo+.06*wFan+.08*sfHarshAssist,(rmsH-hThr)/(rmsH+(isNext?.044:.055)))*Math.max(spk,.78):0;
const sibRel=rmsSib/(rmsVoc+.006),sT=Math.min(.62,Math.max(this.ss(.032,.092,rmsSib),rmsSib>.004?this.ss(isNext?.38:.28,isNext?.80:.72,sibRel)*Math.max(.38,this.dlgFast,this.dlgConf):0));
const chT=spk>.05&&rmsCh>.075?Math.min(.26,(rmsCh-.075)/(rmsCh+.095))*(.45+.55*hiVol)*spk:0;
this.cHarshCut+=(hT>this.cHarshCut?.46:.14)*(hT-this.cHarshCut);
this.cSibCut+=(sT>this.cSibCut?.54:.16)*(sT-this.cSibCut);
this.cChasCut+=(chT>this.cChasCut?.44:.15)*(chT-this.cChasCut);
h[42]=sigFloorGate;h[43]=intimate;h[44]=deepLowVol;h[45]=nightAmt;h[46]=nightPeakTame;h[47]=totDb;h[48]=diffInst;h[49]=syllOsc;h[50]=syllOscNext;h[51]=vGate;h[52]=vocBinPurity;h[53]=mPurityRaw;h[54]=mPurity;h[55]=formantGateNext;h[56]=tuneRejNext;h[57]=snrVoc;h[58]=pAttAny;h[59]=sceneShift?1:0;h[60]=musCue;h[61]=depthCue;h[62]=latCue;h[63]=swPos;h[64]=lvlClimb;h[65]=emoU;h[66]=emoB;h[67]=modL;h[68]=dlgEffNext;h[69]=streamAdaptOn?1:0;h[70]=sfVoiceLift;h[71]=sfVoiceDark;h[72]=sfWidthBoost;h[73]=sfDynLift;h[74]=vocObsGate;h[75]=rmsSib;
}
_stftComputeGains(){
const h=this._h,T=this.tuning,P=this.prof,norm=this.eNorm,eBarkC=this.eBarkC,eBarkBg=this.eBarkBg;
const isV66=P.isV66,isCust=P.isCust,isNext=P.isNext,nx=P.nx,isNextOrCust=this.calMode>=2;
const wFan=this.wFan,wAct=this.wAct,wEmo=this.wEmo,wVoi=this.wVoi,wCon=this.wCon;
const imm=this.immS,immC=Math.min(1,imm),vAmt=this.voiceS,rAmt=this.reflS,subAmt=this.subS,spk=this.spkMix,d20=this.d20Mix,actD=this.activeDrive,lowVol=1-this.volS;
const eVocLo120=h[0],eVocMid500=h[1],eUp=h[4],eSideU=h[11],eElevA=h[12],eDet=h[25],originalStage=h[26],tailDiffuse=h[27];
const sigFloorGate=h[42],intimate=h[43],deepLowVol=h[44],nightAmt=h[45],nightPeakTame=h[46],totDb=h[47],diffInst=h[48],syllOsc=h[49],syllOscNext=h[50],vGate=h[51],vocBinPurity=h[52],mPurityRaw=h[53],mPurity=h[54],formantGateNext=h[55],tuneRejNext=h[56],snrVoc=h[57],pAttAny=h[58],sceneShift=h[59]>.5,musCue=h[60],depthCue=h[61],latCue=h[62],swPos=h[63],lvlClimb=h[64],emoU=h[65],emoB=h[66],modL=h[67],dlgEffNext=h[68],sfVoiceLift=h[70],sfVoiceDark=h[71],sfWidthBoost=h[72],vocObsGate=h[74],rmsSib=h[75];
// === [LOOP 3] CALIBRAGE TEMPS RÉEL 4 MODES (profils gelés v66 / current / custom / next) ===
const tgtV=this.tCalVoice,tgtS=isCust?this.tCalSigh:1,tgtP=isCust?this.tCalPlane:1,tgtA=isCust?this.tCalAmb:1,tgtB=isCust?this.tCalSub:1;
this.calVoiceBody+=.34*(tgtV-this.calVoiceBody);this.calSighDetail+=.34*(tgtS-this.calSighDetail);this.calPlaneSep+=.34*(tgtP-this.calPlaneSep);this.calAmbClarity+=.34*(tgtA-this.calAmbClarity);this.calSubImpact+=.34*(tgtB-this.calSubImpact);
this.calImpactAttack+=.34*((isNext?this.tCalImpAtk:1)-this.calImpactAttack);
this.calImpactBody+=.34*((isNext?this.tCalImpBody:1)-this.calImpactBody);
const cSigh=P.cSighFixed!==null?P.cSighFixed:this.calSighDetail,cPlane=P.cPlaneFixed!==null?P.cPlaneFixed:this.calPlaneSep,cAmb=P.cAmbFixed!==null?P.cAmbFixed:this.calAmbClarity,cSub=P.cSubFixed!==null?P.cSubFixed:this.calSubImpact;
const cImpAtk=isV66?1:this.calImpactAttack,cImpBody=isV66?1:this.calImpactBody;
// Calibrage géométrique XTC personnalisé (dissocié du timbre Héritage : actif sur Next, Custom ET Next 11 Héritage)
const useGeo3D=isNext||this.heritage;
this.distS+=.18*(this.tDist-this.distS);
this.poseX+=.18*(this.tPoseX-this.poseX);
const dCl=Math.max(.30,Math.min(1.10,this.distS)),hx=(useGeo3D&&spk>.5)?this.poseX:0;
const spkHalf=this.tSpkHalf>.05?this.tSpkHalf:((useGeo3D&&this.s8uCalEnabled&&this.isLandscape)?.159:.155);
const rLNear=Math.hypot(Math.max(.02,spkHalf+hx-.0875),dCl),rRFar=Math.hypot(spkHalf-hx+.0875,dCl);
const rRNear=Math.hypot(Math.max(.02,spkHalf-hx-.0875),dCl),rLFar=Math.hypot(spkHalf+hx+.0875,dCl);
const calOffS=(useGeo3D?this.xtcCalOffsetUs:0)*1e-6;
const xtcTauL=Math.max(.00007,Math.min(.00042,(rLFar-rLNear)/343+calOffS));
const xtcTauR=Math.max(.00007,Math.min(.00042,(rRFar-rRNear)/343+calOffS));
const xtcTau=.5*(xtcTauL+xtcTauR);
this.xtcTauUs=xtcTau*1e6;
this.xtcTapF=Math.max(1,Math.min(this.xtcMask-3,xtcTau*this.fs));
this.xtcTapFL=Math.max(1,Math.min(this.xtcMask-3,xtcTauL*this.fs));
this.xtcTapFR=Math.max(1,Math.min(this.xtcMask-3,xtcTauR*this.fs));
// Facteur de diffraction sphérique basse fréquence de Woodworth (~1,12x sous 950 Hz) + ILD différenciée par bande
this.xtcTapLoFL=Math.max(1,Math.min(this.xtcMask-3,Math.min(.00046,xtcTauL*1.12)*this.fs));
this.xtcTapLoFR=Math.max(1,Math.min(this.xtcMask-3,Math.min(.00046,xtcTauR*1.12)*this.fs));
const headIld=(useGeo3D&&spk>.5)?Math.max(-.12,Math.min(.12,hx*.45)):0;
this.xtcIldL=1-headIld;this.xtcIldR=1+headIld;
const headIldLo=Math.max(-.07,Math.min(.07,headIld*.48)),headIldHi=Math.max(-.16,Math.min(.16,headIld*1.35));
this.xtcIldLoL=1-headIldLo;this.xtcIldLoR=1+headIldLo;
this.xtcIldHiL=1-headIldHi;this.xtcIldHiR=1+headIldHi;
const distFac=Math.max(0,Math.min(1,(.85-dCl)/.50));
const xtcFc=(useGeo3D&&this.s8uCalEnabled&&this.isLandscape?2450:2350)+950*distFac;
this.xtcLpANext=this.fs>0?(1-Math.exp(-2*Math.PI*xtcFc/this.fs)):this.xtcLpA;
const xtcHiShadowFc=(this.isLandscape?2850:2450)+450*distFac;
this.xtcHiLpANext=this.fs>0?(1-Math.exp(-2*Math.PI*xtcHiShadowFc/this.fs)):this.xtcLpANext;
if(useGeo3D&&this.fs>0){
const combHz=Math.max(1100,Math.min(6500,1/(2*xtcTau)));
const dReg=combHz-this.xtcRegHz;
if(Math.abs(dReg)>45){this.xtcRegHz+=Math.max(-180,Math.min(180,dReg));this.setPkAnalog(30,this.xtcRegHz,1.50,-2.0,this.fs);this.setPkAnalog(31,this.xtcRegHz,1.50,-2.0,this.fs);}
}
// Mise à jour dynamique des réflexions précoces hors-tablette (Haas 13-26 ms) selon distS et poseX
if(useGeo3D){
const geoScale=Math.max(.65,Math.min(1.45,dCl/.55)),asym=1+.35*hx;
const maxTap=this.vnMask-8;
this.tGeoL1=Math.max(1,Math.min(maxTap,Math.round(.0132*geoScale*asym*this.fs)));
this.tGeoL2=Math.max(1,Math.min(maxTap,Math.round(.0204*geoScale*asym*this.fs)));
this.tGeoR1=Math.max(1,Math.min(maxTap,Math.round(.0151*geoScale*(2-asym)*this.fs)));
this.tGeoR2=Math.max(1,Math.min(maxTap,Math.round(.0237*geoScale*(2-asym)*this.fs)));
}
// === [LOOP 1] LOUPE À SOUPIRS PAR MODULATION D'ENVELOPPE (0 dB sur bruit continu, micro-articulation douce) ===
const eBand=eDet*norm,rmsBand=Math.sqrt(eBand+1e-20);
this.eDetF+=this.aDetF*(rmsBand-this.eDetF);this.eDetS+=this.aDetS*(rmsBand-this.eDetS);
const envMod=Math.abs(this.eDetF-this.eDetS)/(this.eDetS+1e-6);
const modGate=this.ss(P.modGateLo,P.modGateHi,envMod);
// === CERVEAU DE SCÈNE AUTO-ADAPTATIF (~20 ms, 0 ms de latence audio : Intime / Dialogue / Musique / Action) ===
const rawAct=sigFloorGate*Math.min(1,1.05*this.tdA+.95*this.bAtt+1.05*pAttAny+.88*this.panAbs*(1-this.dlgConf))*(1-.65*intimate);
const rawInt=sigFloorGate*intimate*(1-.72*diffInst)*(1-.75*rawAct)*(.48+.52*Math.max(this.dlgFast,modGate));
const rawDlg=sigFloorGate*Math.max(this.dlgConf,.72*this.dlgFast)*(1-.62*intimate)*(1-.72*this.singScore)*(1-.55*rawAct);
const rawMus=sigFloorGate*Math.min(1,Math.max(this.singScore,.92*this.cDiffUp*(1-.80*this.dlgConf),.80*musCue,.70*emoU))*(1-.75*intimate*(1-diffInst))*(1-.60*rawAct)*(1-.55*this.panAbs);
const rawSum=rawInt+rawDlg+rawMus+rawAct+1e-6,aSc=sceneShift?.34:.14;
const tScInt=sigFloorGate>.05?rawInt/rawSum:0,tScDlg=sigFloorGate>.05?rawDlg/rawSum:1,tScMus=sigFloorGate>.05?rawMus/rawSum:0,tScAct=sigFloorGate>.05?rawAct/rawSum:0;
this.scIntime+=aSc*(tScInt-this.scIntime);this.scDlg+=aSc*(tScDlg-this.scDlg);this.scMusic+=aSc*(tScMus-this.scMusic);
this.scAction+=(tScAct>this.scAction?.36:.06)*(tScAct-this.scAction);
if(this.scAction>=this.scIntime&&this.scAction>=this.scMusic&&this.scAction>=this.scDlg&&this.scAction>.26)this.scName="action";
else if(this.scIntime>=this.scMusic&&this.scIntime>=this.scDlg&&this.scIntime>.26)this.scName="intime";
else if(this.scMusic>=this.scDlg&&this.scMusic>.26)this.scName="music";
else this.scName="dialogue";
const scInt=nx*this.scIntime,scMus=nx*this.scMusic,scAct=nx*this.scAction,lvNext=nx*sigFloorGate*lowVol,d20Syn=nx*d20;
// Respiration dynamique de scène (0: Désactivé, 1: Cinéma naturel, 2: Spectaculaire) — contraste orthogonal espace uniquement
const respMode=this.respirationMode|0;
let respSideMul=1,respAmbMul=1,respXtcMul=1;
if(respMode>0){
const sideShare=eSideU/(eUp+1e-18);
const sideBreadth=this.ss(.14,.48,Math.max(diffInst,this.cDiffUp,sideShare));
const calmFocus=sigFloorGate*Math.max(this.scIntime,this.scDlg*(1-.68*this.scMusic)*(1-.75*this.scAction))*(1-.82*sideBreadth);
const wideDrive=sigFloorGate*Math.min(1,1.18*this.scAction+.98*this.scMusic+.45*this.emoBloom+.90*sideBreadth);
const respTgt=Math.max(-.85,Math.min(1,wideDrive-.55*calmFocus));
const aRespAtk=respMode===2?.20:.085,aRespRel=respMode===2?.065:.045;
this.sceneResp+=(respTgt>this.sceneResp?aRespAtk:aRespRel)*(respTgt-this.sceneResp);
const rS=this.sceneResp;
if(respMode===2){
respSideMul=Math.max(.80,Math.min(1.32,1+.28*rS));
respAmbMul=Math.max(.72,Math.min(1.52,1+.44*rS));
respXtcMul=Math.max(.80,Math.min(1.30,1+.26*rS));
}else{
respSideMul=Math.max(.86,Math.min(1.22,1+.18*rS));
respAmbMul=Math.max(.80,Math.min(1.32,1+.28*rS));
respXtcMul=Math.max(.86,Math.min(1.20,1+.16*rS));
}
}else{
this.sceneResp+=.12*(0-this.sceneResp);
}
// Retenue du fond calme pré-impact (Aura Next / Sur-Mesure) : préserve un vrai silence d'attente avant les frappes, relâche en ~8 ms sur impact/voix
const shotW=Math.max(0,this.ctrlShot),dlgAny=isNext?dlgEffNext:Math.max(this.dlgConf,.65*this.dlgFast),conGuard=1-(isNext?.24:.34)*wCon;
const impactNow=Math.min(1,1.85*this.tdA+1.85*this.bAtt+1.65*pAttAny);
const calmTgt=nx*sigFloorGate*(1-this.ss(-19.5,-10.5,totDb))*(1-impactNow)*(1-.88*dlgAny)*(1-.68*this.singScore)*(1-.58*Math.min(1,2.4*swPos+1.5*this.swellEdge))*(1-.45*wCon);
this.calmBed+=(calmTgt<this.calmBed?.62:.12)*(calmTgt-this.calmBed);
const calmBed=nx*this.calmBed*(1-.62*wEmo);
// [LOOP 5] Détection de fin de réplique en intérieur (v68 measureMixTail) : protège la fin des phrases contre le brouillage des réflexions tardives
const roomDrive=spk*actD*sigFloorGate*immC*(1-.9*wVoi);
const musicHold=Math.max(this.ss(.19,.57,this.scMusic),this.ss(.36,.86,this.tuneSing));
const dialogueTail=this.ss(.14,.55,Math.max(this.dlgConf,dlgAny));
this.measureMixTail(Math.max(0,originalStage-tailDiffuse)*norm,tailDiffuse*norm,musicHold,sigFloorGate*dialogueTail);
this.tailDamping=roomDrive*this.ss(.035,.42,this.mixTail);
// Détecteur Dôme Vertical 3D (énergie diffuse & latérale > 4,2 kHz sur A/Side uniquement, 0 dB sur souffle & sibilances vocales)
const elevRatio=eElevA/(eUp+1e-18);
const elevTgt=sigFloorGate*Math.min(1,this.ss(.006,.075,elevRatio)*(.65+.35*diffInst)+.45*this.cDiffUp*(1-.75*this.dlgConf)*(.45+.55*Math.max(emoU,scMus,wFan,wCon)))*(1-.90*this.cSibCut)*(1-.45*this.dlgConf);
this.elevScore+=(elevTgt>this.elevScore?.24:.06)*(elevTgt-this.elevScore);
const domeAmt=nx*actD*cAmb*immC*this.elevScore*(1-.45*calmBed);
if(eBand>this.eRef)this.eRef+=.25*(eBand-this.eRef);else this.eRef=Math.max(6.3e-3,this.eRef*this.aRefDk);
const lvlDb=4.342944819*Math.log(eBand+1e-20),relDb=4.342944819*Math.log((eBand+1e-20)/this.eRef);
const quietWindow=isV66?this.ss(4.8,14.5,-relDb):isNext?Math.max(this.ss(5.4,15.5,-relDb),.36*dlgAny*(1-this.ss(-32,-23,lvlDb))):Math.max(this.ss(4.2,13.5,-relDb),.75*(1-this.ss(-26,-16,lvlDb)));
const detVocGate=isNext?Math.max(dlgAny,.22*this.centerLock*formantGateNext*this.ss(.55,.82,mPurityRaw)*intimate*this.ss(.05,.18,this.syllMod)*(1-.88*calmBed)):1;
const uDet=modGate*detVocGate*(isV66?this.ss(-55,-43,lvlDb)*(1-this.ss(-25,-15,lvlDb))*quietWindow:isNext?this.ss(-56,-43,lvlDb)*(1-this.ss(-30,-21,lvlDb))*quietWindow:this.ss(-56,-43,lvlDb)*Math.min(1-this.ss(-23,-13,lvlDb),quietWindow));
const vScale=Math.min(1.60,vAmt/.62);
const nsMusSingGuard=1-.90*this.ss(.38,.72,this.stemMusic)*(1-this.ss(.28,.55,this.stemVoice));
const detMaxDb=actD*cSigh*(1+.14*scInt)*Math.max(0,(P.detMaxBase+.85*this.nextVoiceSpkMix*dlgAny*formantGateNext*(1-.88*this.cSibCut)*(1-.88*this.singScore)*nsMusSingGuard+2.2*wEmo+.8*wFan+.5*wAct+(isNext?.4:1.0)*intimate-3.2*wCon)*Math.min(1.22,vScale));
const detT=uDet>1e-3?Math.exp(.11512925*detMaxDb*uDet)-1:0;
if(detT<this.detGain)this.detGain+=P.detRel*(detT-this.detGain);else this.detGain+=.38*(detT-this.detGain);
// === [LOOP 2/3] GAINS ORTHOGONAUX PAR FLUX (C / P / A) & SIGNATURE VOCALE ISOLÉE SUR LE CENTRE COHÉRENT ===
const hissSteady=actD*(1-sigFloorGate)*(1-modGate),hissAtt=1-.16*hissSteady;
const climaxGuard=1-P.climaxGuardMax*this.ss(-4.5,0.0,totDb)*this.ss(2.2,4.8,this.inCrestLin);
const macroBreath=1+actD*sigFloorGate*climaxGuard*((.20+.36*emoU+.08*wFan+.06*wCon)*this.swellEdge+.095*emoU*this.ss(.06,.30,swPos));
// Besoin réel de soutien vocal (Aura Next) : plein soutien sur voix douce ou masquée, léger sur dialogue clair déjà fort
let barkCSum=0,barkBgSum=0;
if(isNext){for(let b=0;b<8;b++){barkCSum+=eBarkC[b];barkBgSum+=eBarkBg[b];}}
const bgMaskNeed=isNext?this.ss(.35,2.2,barkBgSum/(barkCSum+1e-18)):1;
const vocAdapt=isNext?(.86+.72*bgMaskNeed):1;
// Verrou 1 : Gating vocal strict (0.0 sur musique/décor stéréo large sans dialogue centré, ~1.0 sur parole centrée)
const cVoiceBase=P.cVoiceBase;
const vCharDelta=this.calVoiceBody-1.0;
const vBassDelta=vCharDelta;
const vocStrictGate=sigFloorGate*dlgAny*this.centerLock*this.ss(.26,.60,mPurity)*(1-.85*this.singScore)*(1-.36*scMus);
this.vocStrictGate=vocStrictGate;
const cVoiceVoc=Math.max(.36,cVoiceBase*(1+vCharDelta*vocStrictGate));
const vBassBoost=Math.max(0,vCharDelta)*vocStrictGate;
const vCharSigned=vCharDelta*vocStrictGate;
// 1. Centre Direct (C - Premier Plan)
const singOverlap=this.singScore*this.dlgConf;
const singCenterEase=isNext?(1-.22*singOverlap):1;
const vocDrive=(isNext?Math.max(dlgEffNext,.18*this.tuneSing*(1-.60*scMus)):Math.max(this.dlgConf,.62*this.dlgFast,.32*this.tuneSing))*singCenterEase;
const vocBase=P.vocBase+1.5*wEmo+1.6*wAct+1.0*wFan+2.0*wVoi;
const vocDb=actD*conGuard*Math.min(P.vocCap,vocBase*(1+P.vocLowVol*lowVol)+P.vocModL*modL)*Math.min(P.vocVScaleMax,vScale)*(1-P.vocVfDom*this.vfDom)*vocDrive*vocAdapt;
const gVocLift=vocDb>.05?Math.exp(.11512925*vocDb)-1:0;
const vCharQuietW=(1+.42*intimate+.28*(1-this.ss(-26,-13,totDb)))*(1-.55*this.ss(-11,-3,totDb));
const vCharLvlDb=actD*conGuard*(vCharDelta>=0?(2.65*vBassBoost*vCharQuietW):(2.10*vCharSigned));
const gVocChar=Math.abs(vCharLvlDb)>.02?(Math.exp(.11512925*vCharLvlDb)-1):0;
// Affinage naturel voix parlée (Aura Next HP uniquement : désempilement adaptatif 120-250 Hz + souffles/fins de mots 4,5-8 kHz)
const nvs=this.nextVoiceSpkMix;
let nvsLoCut=0,nvsDetBoost=0,nvsSibEase=0;
if(nvs>1e-4){
const vocLoRatio=eVocLo120/(eVocMid500+1e-18);
const richTgt=this.ss(.09,.44,vocLoRatio)*dlgAny*this.centerLock*(1-.58*bgMaskNeed);
this.vocRichSm+=(richTgt>this.vocRichSm?.28:.12)*(richTgt-this.vocRichSm);
const vocSpeakGuard=(1-.95*this.singScore)*(1-.85*this.tuneSing)*this.ss(.035,.14,Math.max(syllOscNext,this.syllMod))*nsMusSingGuard;
nvsLoCut=nvs*this.ss(-32,-24,totDb)*Math.min(1,this.vocRichSm)*(1-.52*bgMaskNeed)*vocSpeakGuard;
const vocNatGate=nvs*actD*sigFloorGate*this.ss(-46,-34,totDb)*dlgAny*formantGateNext*this.centerLock*this.ss(.26,.60,mPurity)*vocSpeakGuard*(1-.55*scMus)*(1-.92*this.cSibCut)*(1-.85*this.cHarshCut)*(1-.70*this.fatShieldSm);
nvsDetBoost=vocNatGate*(Math.exp(.11512925*1.55)-1);
nvsSibEase=.07*nvs*dlgAny*formantGateNext*vocSpeakGuard*(1-this.ss(.038,.085,rmsSib));
}else{this.vocRichSm*=.9;}
const nightQuietLift=nightAmt*(1-this.ss(-18,-8,totDb))*sigFloorGate;
const sfxDom=isNext?this.ss(.20,.65,this.nsSfxPure)*(1-.55*this.nsVoicePure):0;
const gChest=actD*cVoiceVoc*(1+1.35*vBassBoost)*conGuard*((P.gChestBase+.26*wEmo+.12*wVoi+.10*wAct+(isNext?.05:.10)*lowVol+.04*deepLowVol+.09*nightQuietLift+(isNext?.05:.09)*intimate)*(1+.10*scInt)+.03*lvNext)*dlgAny*Math.min(1.32,vScale)*(1-.26*nvsLoCut)*(1-.62*sfxDom);
const vocSubBase=nx*(.09+.16*wEmo+.08*wVoi+.03*lowVol+.04*intimate)+(1-nx)*.20*vBassBoost;
const gVocSub=actD*cVoiceVoc*(1+(isNext?1.45:.45)*vBassBoost)*conGuard*sigFloorGate*vocSubBase*dlgAny*this.centerLock*Math.min(1.32,vScale)*(1-.88*nvsLoCut)*(1-.70*sfxDom);
const sfVocAct=Math.max(dlgAny,vocObsGate,this.ss(.04,.16,Math.max(syllOsc,this.pConf*this.syllMod))*vGate*this.ss(.20,.50,mPurity));
const sfDarkGate=sfVoiceDark>1e-4?Math.max(vocStrictGate,sfVocAct*this.centerLock*(1-.85*this.singScore)):0;
const gLowMid=actD*conGuard*sigFloorGate*Math.max(-.22,((isNext?.02:0)+.78*vCharDelta)*vocStrictGate)*Math.min(1.35,vScale)*(1-.50*sfxDom);
const vCharPres=Math.max(-.16,.24*vCharSigned)*(1-.55*this.cHarshCut)*(1-.45*this.cSibCut);
const densePresEase=isNext?(1-.18*this.ss(-15,-7,totDb)*(1-.88*dlgAny)):1;
const sfVocPresEase=isCust?(1-.55*dlgAny):1;
const sfVocPresAdd=sfVoiceLift>1e-4?(Math.exp(.11512925*T.streamAdapt.vocLiftMaxDb*sfVoiceLift)-1)*actD*conGuard*sfVocAct*this.centerLock*sfVocPresEase*(1-.85*this.cHarshCut)*(1-.85*this.cSibCut)*(1-.65*this.singScore):0;
const sfVocAirAdd=.62*sfVocPresAdd;
const gPres=actD*vScale*conGuard*((P.gPresBase+.13*wAct+.14*wVoi+.14*wEmo+.07*wFan+.06*wCon+(isNext?.06:.06)*lowVol+.04*deepLowVol+.07*nightQuietLift)*Math.max(dlgAny,(isNext?.38:.42)*this.singScore)*singCenterEase*densePresEase*vocAdapt+vCharPres);
const s8uActiveNow=(isNext&&this.s8uCalEnabled&&this.spkMix>.5)?(this.isLandscape?1:.82):0;
const centerCohGate=nx*actD*sigFloorGate*this.centerLock*this.ss(.24,.60,mPurity);
const v66VocGate=centerCohGate*Math.max(dlgAny,.65*formantGateNext*this.ss(.34,.72,vocBinPurity)*this.ss(.04,.18,Math.max(syllOscNext,.85*this.pConf*this.syllMod))*this.ss(2.0,8.0,snrVoc)*(1-.85*this.singScore)*tuneRejNext,.52*formantGateNext*this.ss(.55,.85,vocBinPurity)*this.ss(.42,.72,mPurityRaw)*(1-.90*calmBed));
const gV66PresMul=v66VocGate*(.22+.10*Math.min(1.32,vScale))*conGuard*singCenterEase*vocAdapt*(1-.45*sfxDom);
const gS8uShieldMul=s8uActiveNow*.28*Math.max(v66VocGate,.25*centerCohGate*this.singScore*(1-.70*scMus));
const spkNextHop=isNext&&spk>.5;
const vocBreathSpk=spkNextHop?.10*dlgAny*(1-.58*this.ss(-14,-5,totDb))*(1-.82*this.cSibCut):0;
const gAirC=actD*sigFloorGate*(P.gAirCBase+.08*wFan+.12*wEmo+.05*wCon+(isNext?.05:.06)*lowVol+.04*deepLowVol+.05*intimate+vocBreathSpk)*(1-.88*this.cSibCut)*(1-.45*calmBed);
// 2. Espace Dolby Atmos & Diffus Ambiance (A - Arrière-Plan)
const speechBlockD20=Math.min(1,Math.max((isNext?.75:.80)*this.dlgFast*(1-.85*this.tuneSing),isNext?dlgEffNext*.82:this.dlgConf));
const d20Free=sigFloorGate*d20*spk*(1-.62*wAct)*(1-.82*wVoi)*(1-speechBlockD20)*(1-.76*calmBed);
const ambCalm=(P.ambCalmBase+.34*wEmo+.20*wFan+.16*wCon-.14*wVoi+.18*scMus-.06*scInt)*sigFloorGate*(1-.65*calmBed);
const ambSwell=sigFloorGate*climaxGuard*((.66+.98*emoB+.34*wFan+.28*wCon)*emoU+(.48*swPos+.16*shotW+.16*depthCue))*(1-.65*calmBed);
const dlgDuckA=(isNext?dlgAny*bgMaskNeed:this.dlgConf)*(P.dlgDuckABase+.08*modL+.06*wVoi)*(1-.75*wCon);
const calmAmbCut=actD*(isNext?.16:.10)*calmBed;
const gAmb=Math.max(P.gAmbMin,Math.min(2.65,1+actD*cAmb*imm*((ambCalm+ambSwell+.88*d20Free)*(1-(isNext?.38:.48)*dlgAny)-dlgDuckA)-calmAmbCut));
// Keep the v66 centre. Only the residual stereo signal follows lateral cues.
if(this.heritage){
 const free=sigFloorGate*(1-musicHold)*(1-dlgAny)*actD;
 const motion=free*Math.max(latCue,this.ss(.045,.38,this.panAbs));
 const depth=free*Math.max(depthCue,this.ss(.06,.38,this.cDiffUp))*(1-this.tailDamping);
 const impact=free*Math.max(this.bAtt,this.tdA);
 this.hMotion+=(motion>this.hMotion?.32:.09)*(motion-this.hMotion);
 this.hDepth+=(depth>this.hDepth?.12:.045)*(depth-this.hDepth);
 this.hImpact+=(impact>this.hImpact?.32:.085)*(impact-this.hImpact);
}else{this.hMotion=this.hDepth=this.hImpact=0;}
const sfWOpen=T.streamAdapt.widthOpenMax*sfWidthBoost*(1-Math.min(1,dlgAny*1.35));
const gSideD20=1+actD*immC*(.86*d20Free+(this.heritage?.12*this.hMotion+sfWOpen:0)+.14*emoU*this.ss(.06,.35,swPos)*(1-.72*dlgAny));
const gCocon=actD*cAmb*sigFloorGate*immC*(1-.25*d20Syn)*(1-.68*calmBed)*(.09+.38*emoU+.28*wEmo+.09*wFan+.07*wCon+.12*scMus-.08*wAct-.10*wVoi)*(1-(isNext?.55:.80)*dlgAny);
const silkAirSpk=spkNextHop?.09*(1-.78*this.ss(-15,-5,totDb)):0;
const gAirA=actD*cAmb*sigFloorGate*immC*(1-.50*calmBed)*(P.gAirABase+.12*wFan+.16*emoU+.08*wCon+.05*lowVol+.06*deepLowVol+.06*nightAmt+.10*scMus+silkAirSpk)*(1-.88*this.cSibCut)*(1-(isNext?.28:.35)*dlgAny);
h[76]=cSigh;h[77]=cPlane;h[78]=cAmb;h[79]=cSub;h[80]=cImpAtk;h[81]=cImpBody;h[82]=useGeo3D?1:0;h[83]=scInt;h[84]=scMus;h[85]=scAct;h[86]=lvNext;h[87]=d20Syn;h[88]=respSideMul;h[89]=respAmbMul;h[90]=respXtcMul;h[91]=shotW;h[92]=dlgAny;h[93]=conGuard;h[94]=calmBed;h[95]=roomDrive;h[96]=domeAmt;h[97]=vScale;h[98]=hissAtt;h[99]=climaxGuard;h[100]=macroBreath;h[101]=bgMaskNeed;h[102]=cVoiceBase;h[103]=vCharDelta;h[104]=vBassDelta;h[105]=cVoiceVoc;h[106]=vBassBoost;h[107]=singCenterEase;h[108]=gVocLift;h[109]=gVocChar;h[110]=nvsLoCut;h[111]=nvsDetBoost;h[112]=nvsSibEase;h[113]=gChest;h[114]=gVocSub;h[115]=sfDarkGate;h[116]=gLowMid;h[117]=densePresEase;h[118]=sfVocPresAdd;h[119]=sfVocAirAdd;h[120]=gPres;h[121]=gV66PresMul;h[122]=gS8uShieldMul;h[123]=spkNextHop?1:0;h[124]=gAirC;h[125]=speechBlockD20;h[126]=d20Free;h[127]=gAmb;
this._gSideD20=gSideD20;this._gCocon=gCocon;this._gAirA=gAirA;this._sfWOpen=sfWOpen;
}
_stftPass2Synthesize(){
const h=this._h,T=this.tuning,P=this.prof,N=this.vfN,H=this.vfH,w=this.win,re=this.re,im=this.im,re2=this.re2,im2=this.im2;
const isV66=P.isV66,isNext=P.isNext,nx=P.nx,isNextOrCust=this.calMode>=2;
const spk=this.spkMix,actD=this.activeDrive,immC=Math.min(1,this.immS),wFan=this.wFan,wAct=this.wAct,wEmo=this.wEmo,wCon=this.wCon;
const cRe=this.cRe,cIm=this.cIm,rlRe=this.rlRe,rlIm=this.rlIm,rrRe=this.rrRe,rrIm=this.rrIm,aFr=this.aFr,wOffPan=this.wOffPan,spC=this.spC,dmC=this.dmC,spR=this.spR,speechPrior=this.speechPrior;
const bLo=this.barkLo,bHi=this.barkHi,bWLo=this.barkWLo,bWHi=this.barkWHi,wVoc=this.wVoc,wHarsh=this.wHarsh,wSib=this.wSib,wChas=this.wChas,kLo=this.kLo;
const sigFloorGate=h[42],intimate=h[43],nightPeakTame=h[46],totDb=h[47],depthCue=h[61],latCue=h[62],swPos=h[63],emoU=h[65],sfVoiceDark=h[71],sfWidthBoost=h[72],vocObsGate=h[74];
const cPlane=h[77],scInt=h[83],scMus=h[84],scAct=h[85],lvNext=h[86],respSideMul=h[88],shotW=h[91],dlgAny=h[92],calmBed=h[94],domeAmt=h[96],vScale=h[97],hissAtt=h[98],climaxGuard=h[99],macroBreath=h[100],bgMaskNeed=h[101],cVoiceBase=h[102],vCharDelta=h[103],vBassDelta=h[104],cVoiceVoc=h[105],vBassBoost=h[106],singCenterEase=h[107],gVocLift=h[108],gVocChar=h[109],nvsLoCut=h[110],nvsDetBoost=h[111],nvsSibEase=h[112],gChest=h[113],gVocSub=h[114],sfDarkGate=h[115],gLowMid=h[116],densePresEase=h[117],sfVocPresAdd=h[118],sfVocAirAdd=h[119],gPres=h[120],gV66PresMul=h[121],gS8uShieldMul=h[122],spkNextHop=h[123]>.5,gAirC=h[124],speechBlockD20=h[125],d20Free=h[126],gAmb=h[127];
const gSideD20=this._gSideD20,gCocon=this._gCocon,gAirA=this._gAirA,sfWOpen=this._sfWOpen,vocStrictGate=this.vocStrictGate;
// === [LOOP 5] PASS 2 : Recombinaison Spectrale Orthogonale (Dialogue Priority Temps-Fréquence + HRTF Casque 3 profils + Axe Z) ===
const spCs=this.spCs,dmCs=this.dmCs,spRs=this.spRs;spRs[0]=spR[0];spRs[H-1]=spR[H-1];
for(let k=1;k<H-1;k++){spCs[k]=.2*spC[k-1]+.6*spC[k]+.2*spC[k+1];dmCs[k]=.2*dmC[k-1]+.6*dmC[k]+.2*dmC[k+1];spRs[k]=.2*spR[k-1]+.6*spR[k]+.2*spR[k+1];}
re2[0]=0;im2[0]=0;re2[H]=0;im2[H]=0;
const wChest=this.wChest,wVocSub=this.wVocSub,wLowMid=this.wLowMid,wPres=this.wPres,wV66Pres=this.wV66Pres,wS8uComp=this.wS8uComp,wHrtfConcha=this.wHrtfConcha,wHrtfNotch=this.wHrtfNotch,wAir=this.wAir,wSide=this.wSide,wWarm=this.wWarm,wCoc=this.wCoc,wPinnaFar=this.wPinnaFar,wFrontNear=this.wFrontNear,wElevUp=this.wElevUp,wElevDip=this.wElevDip,barkDuck=this.barkDuck;
const auxSideBase=actD*immC*sigFloorGate*(1-.30*calmBed),auxWarmMul=actD*(cVoiceBase+.42*vBassDelta*vocStrictGate)*sigFloorGate*(1-.26*calmBed*(1-dlgAny))*((isNext?.78:.66)+.24*wEmo+.18*intimate+.24*dlgAny+.14*scInt+.10*lvNext);
const midAmbRecess=Math.max(P.midAmbRecessMin,1-actD*cPlane*immC*(P.midAmbRecessBase+.18*this.emoCtx+.14*depthCue+(isNext?.28:.08)*dlgAny+.06*nx+.06*calmBed));
const sideHeadroom=isNext?Math.max(.76,1-.24*this.ss(-6.0,-1.0,totDb)):1;
const arcAbHeadroom=isNext?(1-.65*this.ss(4.6,5.75,-this.abGainDb)):1;
const arcCrescMul=1+.07*nx*this.arcCrescendo*climaxGuard*sideHeadroom*arcAbHeadroom-.05*nx*scInt*sigFloorGate;
const sideAmbOpen=(1+sideHeadroom*actD*immC*(.78*d20Free+sfWOpen+cPlane*(P.sideAmbOpenBase+.34*emoU+.24*depthCue+.20*shotW+.34*scMus+.16*wFan+.16*wCon)*(1-(isNext?.14:0)*dlgAny)*(1-.26*calmBed)+.24*emoU*this.ss(.06,.35,swPos)*(1-.32*calmBed)))*arcCrescMul*(isNextOrCust?(1+T.neural4Stem.musicWidthFreeBoost*this.nsMusicPure*(1-.85*d20Free)*(1-this.ss(-19,-13,totDb))*(1-this.ss(.32,.62,this.cDiffUp))*(1-.85*dlgAny)*sideHeadroom*arcAbHeadroom):1);
const sideLatBase=sideHeadroom*actD*cPlane*immC*(P.sideLatBase+.26*wAct+.28*latCue+.34*scAct+.20*scMus)*(1-(isNext?.12:0)*dlgAny)*(1-.22*calmBed);
const pinnaRearCut=nx*actD*Math.min(1.35,cPlane)*immC*.24,frontNearBoost=nx*actD*sigFloorGate*.10*Math.max(dlgAny,.45*this.singScore)*singCenterEase*densePresEase*Math.min(1.35,vScale);
const elevUpGain=(isNext?.24:.20)*domeAmt,elevDipCut=(isNext?.13:.10)*domeAmt;
const ambWarmLeak=P.ambWarmLeakBase/Math.max(1,1+.55*vBassBoost);
const kVocLo=this.kVocLo,calmPanCut=1,calmCenterBgCut=0;
const hpActive=isNext?(1-spk)*actD*sigFloorGate:0;
const hrtfConchaGain=hpActive*(this.hrtfProfile===1?.22:this.hrtfProfile===2?.28:.16);
const hrtfPinnaNotch=hpActive*immC*(this.hrtfProfile===1?.30:this.hrtfProfile===2?.36:.22);
const useDlgPrio=isNext&&this.dialoguePriority;
const gcMax=isNext?P.gcMaxBase:((vBassBoost>0||sfVocPresAdd>1e-4)?2.45:P.gcMaxBase);
const gpMin=P.gpMin,gaMin=P.gaMin,gSidePLk=isNext?(.42+.24*bgMaskNeed):T.spatial.gSidePDlgLock,gSideALk=isNext?(.46+.24*bgMaskNeed):T.spatial.gSideADlgLock,tailLateCut=T.spatial.tailLateCut;
const nsBB=this.nsBinBand,nsBV=this.nsBandV,nsBX=this.nsBandX,nsBM=this.nsBandM,nsBA=this.nsBandA;
const nsIrmOn=isNextOrCust&&sigFloorGate>1e-3,nsHotKeep=nsIrmOn?(1-this.ss(-10,-3.5,totDb))*sideHeadroom*arcAbHeadroom:0;
const nsAmbKeep=nsHotKeep*(1-this.tailDampingSmooth),nsVocConG=nsIrmOn?(1-this.cHarshCut)*(1-this.cSibCut)*h[93]:0;
for(let k=1;k<H;k++){
const kn=N-k,cr=cRe[k],ci=cIm[k],rlr=rlRe[k],rli=rlIm[k],rrr=rrRe[k],rri=rrIm[k],af=aFr[k],pf=1-af;
let ylr,yli,yrr,yri;
if(k<kLo){
const gLoCalm=1;
if((isNext||vBassBoost>1e-3)&&k>=kVocLo&&gVocSub>1e-3){
const spSub=Math.max(spCs[k],(.48-.34*nvsLoCut)*dlgAny);
const gSubC=Math.min(2.25,1+gVocSub*spSub*wVocSub[k]);
const subMudCarve=vBassBoost>0?Math.min(.20,.24*vBassBoost*spSub*wVocSub[k]):0;
const gSubBg=Math.max(.66,1-.22*dlgAny*cPlane-subMudCarve)*gLoCalm;
ylr=(gSubC*cr+gSubBg*rlr)*hissAtt;yli=(gSubC*ci+gSubBg*rli)*hissAtt;yrr=(gSubC*cr+gSubBg*rrr)*hissAtt;yri=(gSubC*ci+gSubBg*rri)*hissAtt;
}else{
ylr=(cr+rlr)*hissAtt*gLoCalm;yli=(ci+rli)*hissAtt*gLoCalm;yrr=(cr+rrr)*hissAtt*gLoCalm;yri=(ci+rri)*hissAtt*gLoCalm;
}
re2[k]=0;im2[k]=0;re2[kn]=0;im2[kn]=0;
}else{
const b0=bLo[k],b1=bHi[k],bDk=(b0>=0?barkDuck[b0]*bWLo[k]:0)+(b1>=0?barkDuck[b1]*bWHi[k]:0),spK=spCs[k],dmK=dmCs[k],spRk=spRs[k];
const vProt=1-.42*spK*dlgAny;
const vProtChas=vProt*(1-Math.min(.75,vBassBoost));
const cFloorDuck=spK<.06?bDk*.22*(1-spK*16.6)*wVoc[k]:0;
const gDetK=this.detGain*dmK,binHiss=gDetK>.05?1:hissAtt;
const spChest=(isNext||vBassBoost>0||sfVoiceDark>.05)?Math.max(spK,.58*Math.max(dlgAny,sfVoiceDark>.05?.70*vocObsGate:0)):spK;
const cCalmTrim=isNext?(1-calmCenterBgCut*(1-.75*spK)):1;
const sibDepth=(spkNextHop?.78:.68)-nvsSibEase;
const spPresW=sfVocPresAdd>1e-4?Math.max(spK,.82):((isNext||vCharDelta!==0)?Math.max(spK,.38*dlgAny):spK);
const spAirW=sfVocAirAdd>1e-4?Math.max(spK,.72):spK;
const specFatCap=isNextOrCust?(spk>.5?T.v5Comfort.maxCumCutSpk:T.v5Comfort.maxCumCutHp):1;
let specHarshSib=actD*(this.cHarshCut*vProt*wHarsh[k]+sibDepth*this.cSibCut*wSib[k]);
if(isNextOrCust&&specHarshSib>specFatCap)specHarshSib=specFatCap;
let gc=macroBreath*(1-.16*nightPeakTame)*binHiss*cCalmTrim*(1-cFloorDuck+(gVocLift*(isNext?Math.max(spK,.42*dlgAny):spK)+gVocChar*Math.max(spK,.48*vocStrictGate))*wVoc[k]+gDetK*(1+.32*cVoiceVoc*wChest[k])+gVocSub*spChest*wVocSub[k]+gChest*spChest*wChest[k]+gLowMid*spChest*wLowMid[k]+gPres*((isNext||vCharDelta!==0)?Math.max(spK,.38*dlgAny):spK)*wPres[k]+frontNearBoost*Math.max(spK,.38*dlgAny)*wFrontNear[k]+gAirC*spK*wAir[k]+nvsDetBoost*spK*this.wVocDetail[k]-specHarshSib-actD*this.cChasCut*vProtChas*wChas[k]);
if(sfVocPresAdd>1e-4||sfVoiceDark>1e-4){
gc*=1+sfVocPresAdd*spPresW*wPres[k]+sfVocAirAdd*spAirW*this.wVocDetail[k]-.16*actD*sigFloorGate*sfVoiceDark*sfDarkGate*Math.max(spK,.75)*wLowMid[k];
}
if(isNext){
const v66BinW=Math.max(spK,.65*dlgAny);
gc*=1+v66BinW*gV66PresMul*wV66Pres[k]+gS8uShieldMul*wS8uComp[k]+hrtfConchaGain*spK*wHrtfConcha[k];
}
let irmV=0,irmX=0,irmM=0,irmA=0;
if(nsIrmOn){
const nb=nsBB[k];
if(nb>=0){
const bv=nsBV[nb],bx=nsBX[nb],bm=nsBM[nb],ba=nsBA[nb];
const vRaw=bv-.35*bm-.25*bx;if(vRaw>0)irmV=vRaw*spK*wVoc[k];
const xRaw=nb>=3?(bx-.45*bv-.40*bm):0;if(xRaw>0)irmX=xRaw*nsHotKeep*(1-.85*Math.min(1,spK*wVoc[k]*1.6));
const mRaw=nb>=1?(bm-.75*bv):0;if(mRaw>0){const vNot=1-Math.min(1,spK*wVoc[k]*1.8);irmM=mRaw*vNot*nsHotKeep*(1-d20Free)*(1-.55*this.cDiffUp);}
const aRaw=nb>=10?(ba-.40*bv-.45*bm):(nb>=4?(ba-.65*bv-.58*bm):0);if(aRaw>0)irmA=aRaw*(1-Math.min(1,spK*wVoc[k]*1.4))*nsAmbKeep;
}
}
if(irmV>0)gc*=1+.10*irmV*nsVocConG;
if(gc<.50)gc=.50;else if(gc>gcMax)gc=gcMax;
const vocMaskK=isNext?this.wVocMask[k]:1;
const tfDlgPrio=useDlgPrio?Math.min(1,dlgAny*speechPrior[k]*(.35+.65*this.ss(.10,.48,spK))*1.20)*vocMaskK:0;
const bDkAmb=bDk*vocMaskK;
const mudCarve=vBassBoost>0?Math.min(.22,.24*vBassBoost*spChest*(wChest[k]+.85*wLowMid[k])):0;
let gp=macroBreath*hissAtt*calmPanCut*(1-bDkAmb*(isNext?.38:.44))*(1-mudCarve)*(1-(isNext?.28:.32)*tfDlgPrio)*(1+gAirA*(.32+.48*spRk)*wAir[k]-actD*.58*this.cHarshCut*wHarsh[k]);
if(gp<gpMin)gp=gpMin;else if(gp>1.65)gp=1.65;
const gAmbEff=1+(gAmb-1)*(.68+.18*this.emoCtx*(gAmb<1?0:1)+(.32-.18*this.emoCtx*(gAmb<1?0:1))*spRk);
let ga=macroBreath*hissAtt*(gAmbEff+gCocon*(.40+.60*spRk)*wCoc[k]+gAirA*(.38+.62*spRk)*wAir[k]+elevUpGain*wElevUp[k]-elevDipCut*wElevDip[k]-pinnaRearCut*wPinnaFar[k]-hrtfPinnaNotch*wHrtfNotch[k]-actD*.62*this.cHarshCut*wHarsh[k])*(1-bDkAmb*(isNext?.42:.52))*(1-mudCarve)*(1-(isNext?.32:.44)*tfDlgPrio);
if(irmA>0)ga*=1+.12*irmA;
if(ga<gaMin)ga=gaMin;else if(ga>2.50)ga=2.50;
const vForm=Math.min(1,spK*1.45)*wVoc[k],vBinLock=isV66?this.dlgConf:Math.max(this.dlgConf*(.22+.78*vForm)*vocMaskK,tfDlgPrio);
// Détachement vocal +/-35% hors-centre sans recentrage artificiel (gain symétrique L/R sur la composante résiduelle en phase)
const wOffK=wOffPan[k];
const offPanLift=(isNextOrCust&&wOffK>0.01&&dlgAny>0.12&&wVoc[k]>0&&gc>1.0)?(1+Math.min(.52,(gc-1.0)*.72*wOffK*dlgAny*wVoc[k])):1;
if(isV66){
const gRem=(pf*gp+af*ga)*offPanLift,mRemR=.5*(rlr+rrr)*gRem,mRemI=.5*(rli+rri)*gRem,sRemR=.5*(rlr-rrr)*gRem*gSideD20,sRemI=.5*(rli-rri)*gRem*gSideD20;
const cD20Trim=1-.14*d20Free*(1-spK*dlgAny);
ylr=gc*cD20Trim*cr+mRemR+sRemR;yli=gc*cD20Trim*ci+mRemI+sRemI;yrr=gc*cD20Trim*cr+mRemR-sRemR;yri=gc*cD20Trim*ci+mRemI-sRemI;
}else{
const gMidA=Math.min(ga,midAmbRecess)*(1-(isNext?.12:.08)*bDkAmb)*(1-(isNext?.22:.36)*tfDlgPrio);
const mD20Trim=1-.14*d20Free*(1-this.panAbs);
const spForm=isNext?(this.ss(.20,.62,spK)*wVoc[k]):(spK*wVoc[k]);
const mNoiseRecess=isNext?(1-.12*(1-this.ss(.08,.28,spK))*vocStrictGate):1;
const mVocRec=(1+(isNext?.16:.32)*cPlane*gVocLift*spForm*dlgAny)*mNoiseRecess;
const irmBleedCut=irmV>0?(1-.18*irmV*dlgAny):1;
const irmSfxCenterCut=irmX>0?(1-.14*irmX*(1-Math.min(1,spK*wVoc[k]*1.6))):1;
const gRemMid=(pf*gp+af*gMidA)*mD20Trim*mVocRec*offPanLift*irmBleedCut*irmSfxCenterCut;
// Band-selective vocal pocket: carve 340Hz-3.2kHz behind actors, keep orchestral warmth & air wide in a U-arc
const vSideLk=isNext?vBinLock*(.22+.78*vocMaskK):vBinLock;
const gSideP=1+(sideLatBase+.28*actD*cPlane*immC*spRk)*(1-gSidePLk*vSideLk);
const gSideA=1+(sideAmbOpen-1)*(1-gSideALk*vSideLk);
const sBarkKeep=isNext?(1-.16*bDkAmb*vocMaskK):1;
const aBarkKeep=isNext?(1-.18*bDkAmb*vocMaskK):1;
const lowMidDeCong=isNext?(1-.08*dlgAny*wLowMid[k]):1;
let gRemSide=(pf*gp*sBarkKeep*gSideP+af*ga*aBarkKeep*gSideA)*lowMidDeCong*(1+(respSideMul-1)*(1-.52*vSideLk))*offPanLift*irmBleedCut*(1+.34*irmX+.24*irmM);
if(isNext&&this.tailDamping>0&&gRemSide>1){
const keep=1-(1-1/gRemSide)*tailLateCut*this.tailDamping*af*(1-spK);
gRemSide*=keep;
}
const mRemR=.5*(rlr+rrr)*gRemMid,mRemI=.5*(rli+rri)*gRemMid,sRemR=.5*(rlr-rrr)*gRemSide,sRemI=.5*(rli-rri)*gRemSide;
const cD20Trim=1-.14*d20Free*(1-Math.min(1,(isNext?1.5:1)*spK*dlgAny))*(1-.06*irmA);
ylr=gc*cD20Trim*cr+mRemR+sRemR;yli=gc*cD20Trim*ci+mRemI+sRemI;yrr=gc*cD20Trim*cr+mRemR-sRemR;yri=gc*cD20Trim*ci+mRemI-sRemI;
}
const panCenterG=(1-this.panAbs)*(1-this.panAbs);
const d20Hall=.36*d20Free*panCenterG*(1-Math.min(1,speechBlockD20*2.5));
const sfWidthHall=sfWidthBoost>1e-4?(T.streamAdapt.widthInjectMax*sfWidthBoost*auxSideBase*(1-Math.min(1,dlgAny*1.45))*(1-.55*calmBed)*(1-.75*dlgAny*spK*wVoc[k])):0;
const pfSideW=P.pfSideWBase+P.pfSideWD20*d20Free;
const ws=wSide[k]*auxSideBase*(1-P.wsDlgMask*vBinLock)*(af+pfSideW*(1-.45*spRk)*pf*panCenterG)*(1+.28*irmX+.08*irmA);
const asr=.5*(rlr-rrr)*ws+cr*wSide[k]*(d20Hall+sfWidthHall),asi=.5*(rli-rri)*ws+ci*wSide[k]*(d20Hall+sfWidthHall);
const ww=wWarm[k]*auxWarmMul*(isV66?1+.22*gDetK:1+.45*gDetK+.28*spK*dlgAny),awr=(cr+ambWarmLeak*af*.5*(rlr+rrr))*ww,awi=(ci+ambWarmLeak*af*.5*(rli+rri))*ww;
re2[k]=asr-awi;im2[k]=asi+awr;re2[kn]=asr+awi;im2[kn]=awr-asi;
}
re[k]=ylr-yri;im[k]=yli+yrr;re[kn]=ylr+yri;im[kn]=yrr-yli;
}
this.fft(re,im,true);this.fft(re2,im2,true);
const sc=1/N,accL=this.accL,accR=this.accR,accS=this.accS,accW=this.accW;
for(let j=0;j<N;j++){const wsc=w[j]*sc;accL[j]+=re[j]*wsc;accR[j]+=im[j]*wsc;accS[j]+=re2[j]*wsc;accW[j]+=im2[j]*wsc;}
this._sideHeadroom=sideHeadroom;this._arcAbHeadroom=arcAbHeadroom;
}
_stftUpdateTargets(){
const h=this._h,T=this.tuning,P=this.prof;
const isV66=P.isV66,isNext=P.isNext,nx=P.nx,isNextOrCust=this.calMode>=2;
const imm=this.immS,immC=Math.min(1,imm),rAmt=this.reflS,subAmt=this.subS,spk=this.spkMix,d20=this.d20Mix,actD=this.activeDrive,lowVol=1-this.volS;
const wFan=this.wFan,wAct=this.wAct,wEmo=this.wEmo,wVoi=this.wVoi,wCon=this.wCon;
const sigFloorGate=h[42],intimate=h[43],deepLowVol=h[44],nightAmt=h[45],nightPeakTame=h[46],totDb=h[47],depthCue=h[61],latCue=h[62],swPos=h[63],lvlClimb=h[64],emoU=h[65],streamAdaptOn=h[69]>.5,sfDynLift=h[73];
const cAmb=h[78],cSub=h[79],cImpAtk=h[80],cImpBody=h[81],useGeo3D=h[82]>.5,scInt=h[83],scMus=h[84],scAct=h[85],d20Syn=h[87],respAmbMul=h[89],respXtcMul=h[90],dlgAny=h[92],conGuard=h[93],calmBed=h[94],roomDrive=h[95],domeAmt=h[96],vScale=h[97],climaxGuard=h[99],cVoiceBase=h[102],vBassDelta=h[104],cVoiceVoc=h[105],vBassBoost=h[106],nvsLoCut=h[110],speechBlockD20=h[125],d20Free=h[126];
const sfWOpen=this._sfWOpen,vocStrictGate=this.vocStrictGate,sideHeadroom=this._sideHeadroom,arcAbHeadroom=this._arcAbHeadroom;
// === [LOOP 4/5] GAINS TEMPORELS (voix nettes, salle vivante & bus grave préservé sous dialogues) ===
const musDepth=isNext?(1-this.dlgConf)*Math.max(scMus,this.emoCtx*.72):0;
this.musDepth=musDepth;
this.targetSpread=isNext?Math.max(0,Math.min(.52,(.42*roomDrive*this.ss(.10,.42,this.cDiffUp)+.14*cAmb*immC)*(1-.52*dlgAny)+.20*emoU+.08*musDepth)):0;
const panGuard=(1-this.panAbs)*(1-this.panAbs),voiceDry=1-.54*this.dlgConf,vocChestLock=isV66?0:dlgAny*this.centerLock*cVoiceVoc;
const sideAmbVoiceKeep=isNext?((1-.42*this.dlgConf)*(1-T.spatial.tailAmbCut*this.tailDampingSmooth)):voiceDry;
const arcAmbMul=1+.10*nx*this.arcCrescendo*climaxGuard*sideHeadroom*arcAbHeadroom-.08*nx*scInt*sigFloorGate;
// [BOOST+ Piste 1] Dynamic Stage Bloom : élargit progressivement Plan 3 (diffus) et dôme aérien (+10..15%) sur climax musicaux hors dialogue, puis referme au retour des dialogues (actif sur tout calMode >= 2)
let stageBloomPlan3Mul=1,stageBloomDomeMul=1;
if(isNextOrCust){
const sbMusSrc=streamAdaptOn?this.musicPureScore:this.sbMusicScore;
const sbMus=this.ss(.28,.72,sbMusSrc);
const sbRise=this.ss(.04,.34,Math.max(swPos,lvlClimb*.85,this.arcCrescendo,this.swellEdge*.45));
const sbNotDlg=1-this.ss(.14,.45,dlgAny);
const sbCrestG=1-this.ss(14.5,17.5,this.inCrestDb||8);
const sbTgt=sigFloorGate*sbMus*sbRise*sbNotDlg*sbCrestG*climaxGuard*sideHeadroom*arcAbHeadroom;
const aSb=sbTgt>this.stageBloom?this.aStageBloomUp:(dlgAny>.22?this.aStageBloomDlgDn:this.aStageBloomDn);
this.stageBloom+=aSb*(sbTgt-this.stageBloom);
const sbHotGuard=1-.45*this.ss(-10,-3,totDb);
const sbNs=T.neural4Stem.simultBlend;
const nsMusBloomEff=Math.max(this.nsMusicPure,.50*sbNs*this.nsMusicSimult);
const nsBloomFree=1+T.neural4Stem.musicStageBloomBoost*nsMusBloomEff*(1-.85*d20Free)*(1-this.ss(-19,-14,totDb))*(1-this.ss(.55,.85,this.cDiffUp));
stageBloomPlan3Mul=1+T.stageBloom.plan3Max*this.stageBloom*sbHotGuard*nsBloomFree;
stageBloomDomeMul=1+T.stageBloom.domeMax*this.stageBloom*nsBloomFree;
}else{this.stageBloom=0;}
// [LOOP 10] Routage dédié Stems 2 & 4 (SFX purs -> XTC hors-écran + ER latérales même pendant dialogue; Ambiance/Pluie/Foule -> Dôme vertical & FDN)
const nsSfxEff=isNextOrCust?Math.max(this.nsSfxPure,T.neural4Stem.simultBlend*this.nsSfxSimult):0;
const nsAmbDomeEff=isNextOrCust?Math.max(this.nsAmbPure*this.nsAmbMaskDome,T.neural4Stem.simultBlend*this.nsAmbDomeSimult):0;
const nsAmbDomeMul=isNextOrCust?(1+T.neural4Stem.ambDomeRouteBoost*nsAmbDomeEff*(1-this.tailDampingSmooth)):1;
const nsSfxXtcMul=isNextOrCust?(1+T.neural4Stem.sfxXtcProjBoost*nsSfxEff*(1-this.ss(-8,-2,totDb))):1;
const sfxErDrive=isNext?actD*sigFloorGate*immC*this.ss(.14,.50,nsSfxEff)*(1-this.ss(-6,-1,totDb)):0;
const ambAntiPhaseGuard=isNext?(1-.42*this.ss(.55,.92,this.nsAmbPure)*(1-this.dlgConf)):1;
this.tVelvet=actD*cAmb*sigFloorGate*rAmt*(1-.22*calmBed)*(P.velvetBase+1.08*emoU+.36*wFan+.32*wCon+.55*d20Free+1.35*sfWOpen-.26*wAct-.40*wVoi)*(.45+.55*imm)*(1-.22*scInt+.18*scMus+.16*musDepth)*sideAmbVoiceKeep*respAmbMul*arcAmbMul*stageBloomPlan3Mul;
const rearWant=Math.max(d20*(1-.58*calmBed),P.rearWantBase*(emoU+.38*wEmo+wFan+wCon+.48*depthCue+.44*scMus+.36*this.cDiffUp+1.35*sfWOpen)*(1-.36*calmBed));
this.tRear=Math.max(actD*cAmb*sigFloorGate*rearWant*immC*(P.rearBase+(this.heritage?.20*this.hDepth:0)+.95*sfWOpen+.54*d20Free+.56*emoU+.24*depthCue+.20*wFan+.16*wCon+.16*wAct+.18*scMus-.22*wVoi)*(1+.18*musDepth)*sideAmbVoiceKeep*(1-speechBlockD20)*respAmbMul*arcAmbMul*stageBloomPlan3Mul*ambAntiPhaseGuard,.28*sfxErDrive*(1-.35*this.dlgConf));
this.tDome=domeAmt*(P.domeBase+.18*d20+.18*scMus+.24*wEmo+.14*wFan+.12*wCon)*(1-.85*this.cSibCut)*(isNext?(1-.22*this.dlgConf):voiceDry)*respAmbMul*stageBloomDomeMul*nsAmbDomeMul*ambAntiPhaseGuard;
const s8uPortraitGuard=(useGeo3D&&this.s8uCalEnabled&&!this.isLandscape)?.56:1;
const xtcBaseEff=this.heritage?.52:P.xtcBase;
this.tXtc=actD*sigFloorGate*spk*immC*panGuard*s8uPortraitGuard*(1-.68*d20)*(1-.26*calmBed)*(xtcBaseEff+P.xtcEmo*emoU+P.xtcFan*wFan+P.xtcAct*wAct+P.xtcCon*wCon+.20*nx*(scMus+scAct)+.45*sfWOpen-.22*wVoi)*(useGeo3D?(1-.18*this.dlgConf):voiceDry)*respXtcMul*nsSfxXtcMul*ambAntiPhaseGuard*(1+.08*deepLowVol+.05*nightAmt);
const triodeFocus=isNext?(.10+.90*Math.max(dlgAny,intimate)):1;
this.tTriode=actD*(cVoiceBase+.35*vBassDelta*vocStrictGate)*sigFloorGate*triodeFocus*(1-.55*calmBed*(1-dlgAny))*((.026+.028*wEmo+.012*wFan+.014*wVoi+(isNext?.008:.012)*lowVol+.022*emoU+.018*intimate+(isNext?.018:.014)*vocChestLock)*(1+.14*scInt))*(1-.40*wAct);
// [LOOP 4] Bus Grave : Assise musicale continue (<160 Hz) préservée sous dialogues & chant + impact cinéma serré
const subScale=Math.min(P.subScaleMax,subAmt/.18)*cSub,lowBassGain=(isNext?(1+(.14+.14*wEmo+.06*wVoi)*lowVol):(1+(.16+.12*wEmo+.08*wVoi)*lowVol))*(1+.12*deepLowVol);
const calmBasMul=1-.30*calmBed;
const bassDlgDuck=this.dlgConf*(1-T.dialogue.bassSingProtect*this.singScore);
const sfDynMul=1+T.streamAdapt.dynLiftMax*sfDynLift;
this.tHarmBass=actD*sigFloorGate*spk*subScale*cImpBody*lowBassGain*calmBasMul*(1+.16*scMus)*(P.harmBassBase+.36*wEmo+.24*wAct+.16*wFan-.42*wVoi-.14*wCon)*(1+(isNext?.18:.24)*emoU)*(1-P.harmDlgDuck*bassDlgDuck);
this.tBassBody=actD*sigFloorGate*spk*subScale*cImpBody*lowBassGain*calmBasMul*(1+.16*scMus)*(1-.20*nightPeakTame)*(P.bassBodyBase+(this.heritage?.14*this.hImpact*sfDynMul:0)+.26*wEmo+.18*wAct+.12*wFan-.24*wVoi+(isNext?0:.10*vocChestLock))*(1+(isNext?.18:.24)*emoU)*(1-P.bodyDlgDuck*bassDlgDuck*(1-.5*wAct));
this.tBassPunch=actD*sigFloorGate*spk*subScale*cImpAtk*sfDynMul*lowBassGain*(1-.22*nightPeakTame)*(1+(isNext?.34:.24)*scAct)*(.86+.62*wAct+.44*wEmo+.20*wFan-.28*wVoi)*(1-P.punchDlgDuck*bassDlgDuck*(1-.45*wAct)+(isNext?0:.16*vocChestLock));
const sfxDomLow=isNext?this.ss(.20,.65,this.nsSfxPure)*(1-.55*this.nsVoicePure):0;
const vocLowChestBase=nx*(.12+.14*wEmo+.08*wVoi+.03*lowVol+.04*intimate)+(this.heritage?(.10+.06*wEmo+.03*wVoi):0)+(1-nx)*.18*vBassBoost;
this.tVocLowChest=actD*sigFloorGate*cVoiceVoc*(1+(isNext?1.40:.40)*vBassBoost)*conGuard*Math.min(1.32,vScale)*vocLowChestBase*dlgAny*this.centerLock*(1-.88*nvsLoCut)*(1-.72*sfxDomLow);
this.tHpSub=actD*sigFloorGate*(1-spk)*subScale*cImpBody*lowBassGain*calmBasMul*(1+.10*scMus)*(.54+.95*wEmo+.38*wAct+.22*wFan+.14*wCon-.32*wVoi+(isNext?0:.14*vocChestLock))*(1+.48*emoU)*(1-P.hpSubDlgDuck*this.dlgConf);
const hrtfXfMul=isNext?(this.hrtfProfile===1?1.32:this.hrtfProfile===2?1.48:1.15)*(1+.14*wEmo):1;
this.tXfeed=actD*(1-spk)*immC*hrtfXfMul*((isNext?.16:.12)+.045*wCon+.065*emoU+.035*wFan);
this.tVelPole=this.fs>0?(1-Math.exp(-2*Math.PI*(3300-850*wEmo+650*wFan+300*wCon)/this.fs)):.29;
this.tdAdb=actD*cSub*cImpAtk*sfDynMul*(1+(isNext?.30:.22)*scAct)*Math.max(0,P.tdAdbBase+(this.heritage?.5*this.hImpact:0)+1.9*wAct+1.0*wFan+1.65*wEmo-1.5*wCon-.8*wVoi);
this.tdSdb=actD*1.35*Math.max(0,.90+1.3*wAct+.6*wFan+.45*wEmo-.6*wCon);
const dolbyImpactGuard=1-.32*d20Syn*this.dolbyAssist*latCue;
this.pAdb=actD*cSub*cImpAtk*sfDynMul*(1+.26*scAct)*dolbyImpactGuard*Math.max(0,1.35+.85*wAct+.45*wFan+.85*wEmo-1.0*wCon-.9*wVoi);
}
// === [LOOP 2] STAGE A : Anticipateur d'impacts Anti-Riser & micro-définition percussions (0 allocation) ===
_updateImpactDetectors(l,r,moIn,wakeTrGuard,isNextP,P,T){
let gPre=1,gPercPre=1,gPercPreL=1,gPercPreR=1;
if(this.activeDrive>1e-4&&(this.tdAdb>.01||this.tdSdb>.01||this.pAdb>.01)){
const amo=moIn<0?-moIn:moIn;this.tdLp+=this.tdLpA*(moIn-this.tdLp);const ax=this.tdLp<0?-this.tdLp:this.tdLp;
this.tdB+=(amo>this.tdB?this.tdAF:this.tdRF)*(amo-this.tdB);
this.tdF+=(ax>this.tdF?this.tdAF:this.tdRF)*(ax-this.tdF);
this.tdM+=(ax>this.tdM?this.tdAM:this.tdRM)*(ax-this.tdM);
this.tdS+=(ax>this.tdS?this.tdAS:this.tdRS)*(ax-this.tdS);
// Discriminateur Anti-Riser / Anti-Swell + Vérificateur front large > 2 kHz
this.hfLp2k+=this.hfLp2kA*(moIn-this.hfLp2k);
const aHf=Math.abs(moIn-this.hfLp2k);
this.hfEnvF+=(aHf>this.hfEnvF?this.tdAF:this.tdRF)*(aHf-this.hfEnvF);
this.hfEnvS+=(aHf>this.hfEnvS?this.tdAS:this.tdRS)*(aHf-this.hfEnvS);
const hfFront=this.ss(1.12,1.48,this.hfEnvF/(Math.max(this.hfEnvS,.006)+.002));
const midOverSlow=this.tdM/(Math.max(this.tdS,.006)+.0025),fastOverMid=this.tdF/(Math.max(this.tdM,.006)+.0025);
const isRamping=(midOverSlow>1.08&&fastOverMid<(isNextP?1.90:1.38))?Math.min(1,(midOverSlow-1.08)/.28):0;
if(fastOverMid>(isNextP?2.15:1.55)&&(!isNextP||midOverSlow<1.30))this.riserRamp*=.35;
else this.riserRamp+=(isRamping>this.riserRamp?(isNextP?this.aRiserUp*1.45:this.aRiserUp):this.aRiserDn)*(isRamping-this.riserRamp);
const onsetSharp=isNextP?this.ss(1.30,1.62,fastOverMid):this.ss(1.16,1.52,fastOverMid);
const pureRiserVeto=1-(isNextP?.96:.88)*this.ss(isNextP?.07:.14,isNextP?.34:.52,this.riserRamp);
this.pureRiserVeto=pureRiserVeto;
const riserVeto=onsetSharp*pureRiserVeto*(.35+.65*hfFront);
this.lastRiserVeto=riserVeto;
let st=(this.tdF/(Math.max(this.tdS,.008)+.003)-1.45)/1.9;st=st<0?0:st>1?1:st;
const sh=this.tdF/(this.tdB+1e-4);st*=sh<.22?0:sh>.48?1:(sh-.22)/.26;
st*=riserVeto*wakeTrGuard*(1-T.dialogue.tdDlgGuard*Math.min(1,this.dlgConf)*(1-T.dialogue.tdActRelease*this.wAct));
this.tdA=st>this.tdA?st:this.tdA*this.tdDecA;this.tdSu+=(this.tdA>this.tdSu?this.tdSuUp:this.tdSuDn)*(this.tdA-this.tdSu);
const attScale=1/(1+P.attScaleTdB*this.tdB);
gPre=Math.exp(.11512925464970229*(this.tdAdb*attScale*this.tdA));
// Micro-définition percussions & bruitages (> 220 Hz) : centre protégé pendant la parole + latéral G/D libéré
const percGuard=riserVeto*wakeTrGuard*(1-T.dialogue.percDlgGuard*Math.min(1,Math.max(this.dlgConf,.85*this.dlgFast))*(1-.20*this.wAct))*(1-.80*this.cSibCut);
const latPercGuard=riserVeto*wakeTrGuard*(1-T.dialogue.latPercDlgGuard*Math.min(1,this.dlgConf)*(1-.45*this.wAct))*(1-.72*this.cSibCut);
this.pLp+=this.pLpA*(moIn-this.pLp);const pHi=moIn-this.pLp,aHi=pHi<0?-pHi:pHi;
this.pF+=(aHi>this.pF?this.pFA:this.pFR)*(aHi-this.pF);this.pS+=(aHi>this.pS?this.pSA:this.pSR)*(aHi-this.pS);
let spH=(this.pF/(Math.max(this.pS,.008)+.005)-1.65)/1.75;spH=spH<0?0:spH>1?1:spH;
spH*=Math.min(1,Math.max(0,(this.pF-.014)/.022))*percGuard;
this.pAtt=spH>this.pAtt?spH:this.pAtt*this.pDec;
const pScale=1/(1+1.4*this.pF);
gPercPre=Math.exp(.11512925464970229*(this.pAdb*pScale*this.pAtt));
if(isNextP){
const sInL=(l-moIn)+.32*l,sInR=(r-moIn)+.32*r;
this.pLpL+=this.pLpA*(sInL-this.pLpL);const pHiL=sInL-this.pLpL,aHiL=pHiL<0?-pHiL:pHiL;
this.pEnvFL+=(aHiL>this.pEnvFL?this.pFA:this.pFR)*(aHiL-this.pEnvFL);this.pEnvSL+=(aHiL>this.pEnvSL?this.pSA:this.pSR)*(aHiL-this.pEnvSL);
let spHL=(this.pEnvFL/(Math.max(this.pEnvSL,.006)+.004)-1.50)/1.65;spHL=spHL<0?0:spHL>1?1:spHL;
spHL*=Math.min(1,Math.max(0,(this.pEnvFL-.008)/.018))*latPercGuard;
this.pAttL=spHL>this.pAttL?spHL:this.pAttL*this.pDec;
gPercPreL=Math.exp(.11512925464970229*(this.pAdb*1.20*(1/(1+.80*this.pEnvFL))*this.pAttL));
this.pLpR+=this.pLpA*(sInR-this.pLpR);const pHiR=sInR-this.pLpR,aHiR=pHiR<0?-pHiR:pHiR;
this.pEnvFR+=(aHiR>this.pEnvFR?this.pFA:this.pFR)*(aHiR-this.pEnvFR);this.pEnvSR+=(aHiR>this.pEnvSR?this.pSA:this.pSR)*(aHiR-this.pEnvSR);
let spHR=(this.pEnvFR/(Math.max(this.pEnvSR,.006)+.004)-1.50)/1.65;spHR=spHR<0?0:spHR>1?1:spHR;
spHR*=Math.min(1,Math.max(0,(this.pEnvFR-.008)/.018))*latPercGuard;
this.pAttR=spHR>this.pAttR?spHR:this.pAttR*this.pDec;
gPercPreR=Math.exp(.11512925464970229*(this.pAdb*1.20*(1/(1+.80*this.pEnvFR))*this.pAttR));
}else{gPercPreL=gPercPre;gPercPreR=gPercPre;}
}
this._gPre=gPre;this._gPercPre=gPercPre;this._gPercPreL=gPercPreL;this._gPercPreR=gPercPreR;
}
// === [LOOP 4] STAGE B : Bus Grave (< 210 Hz), Hilbert 8e ordre, auto-dosage & garde excursion (0 allocation) ===
_processSubBassBus(lowL0,lowR0,gTd,spkMix,hpMix,isNextP,spkNextP,wakeTrGuard,P,T,v5Web){
this.loEL+=this.aLoPan*(lowL0*lowL0-this.loEL);this.loER+=this.aLoPan*(lowR0*lowR0-this.loER);
const rLoL=Math.sqrt(this.loEL+1e-12),rLoR=Math.sqrt(this.loER+1e-12),panLow=(rLoL-rLoR)/(rLoL+rLoR+1e-9);
const lowM=.5*(lowL0+lowR0);
const spkLoL=spkMix>1e-4?this.bq(12,this.bq(11,lowL0)):0,spkLoR=spkMix>1e-4?this.bq(14,this.bq(13,lowR0)):0;
const bodySrc=spkNextP?.5*(spkLoL+spkLoR):lowM;
const b1x=this.bq(15,lowM),b2x=this.bq(16,lowM);
const bassBody=this.bq(18,bodySrc),bassPunch=this.bq(22,bodySrc),hpSubSig=hpMix>1e-4?this.bq(21,lowM):0;
let r1,r2,harmRaw,phaseLock,h2Broad=0,h3Deep=0;
if(isNextP){
const subSum=b1x+b2x;
let p0=subSum,p1=subSum;
const hC0=this.hC0,hC1=this.hC1,hX0=this.hX0,hY0=this.hY0,hX1=this.hX1,hY1=this.hY1;
for(let st=0;st<4;st++){let y0=hC0[st]*p0+hX0[st]-hC0[st]*hY0[st];if(y0>-1e-24&&y0<1e-24)y0=0;hX0[st]=p0;hY0[st]=y0;p0=y0;let y1=hC1[st]*p1+hX1[st]-hC1[st]*hY1[st];if(y1>-1e-24&&y1<1e-24)y1=0;hX1[st]=p1;hY1[st]=y1;p1=y1;}
const rHsq=p0*p0+p1*p1,rH=Math.sqrt(rHsq+1e-10),gHn=rH/(rH+.0045);
h2Broad=gHn*(p0*p0-p1*p1)/rH;
let q0=b1x,q1=b1x;
const h3X0=this.h3X0,h3Y0=this.h3Y0,h3X1=this.h3X1,h3Y1=this.h3Y1;
for(let st=0;st<4;st++){let y0=hC0[st]*q0+h3X0[st]-hC0[st]*h3Y0[st];if(y0>-1e-24&&y0<1e-24)y0=0;h3X0[st]=q0;h3Y0[st]=y0;q0=y0;let y1=hC1[st]*q1+h3X1[st]-hC1[st]*h3Y1[st];if(y1>-1e-24&&y1<1e-24)y1=0;h3X1[st]=q1;h3Y1[st]=y1;q1=y1;}
const rTsq=q0*q0+q1*q1,rT=Math.sqrt(rTsq+1e-10),gTn=rT/(rT+.0045);
h3Deep=gTn*q0*(q0*q0-3*q1*q1)/(rTsq+1e-10);
r1=rT;r2=rH;phaseLock=.22*gHn*p0;
harmRaw=.82*h2Broad+.36*h3Deep+phaseLock;
}else{
const apB1=this.apB1,apB2=this.apB2;
let b1y=apB1*b1x+this.apB1X-apB1*this.apB1Y;if(b1y>-1e-24&&b1y<1e-24)b1y=0;this.apB1X=b1x;this.apB1Y=b1y;
const r1sq=b1x*b1x+b1y*b1y;r1=Math.sqrt(r1sq+1e-10);const g1n=r1/(r1+.0015);
const h1_2=g1n*(b1x*b1x-b1y*b1y)/r1,h1_3=g1n*b1x*(b1x*b1x-3*b1y*b1y)/(r1sq+1e-10);
let b2y=apB2*b2x+this.apB2X-apB2*this.apB2Y;if(b2y>-1e-24&&b2y<1e-24)b2y=0;this.apB2X=b2x;this.apB2Y=b2y;
const r2sq=b2x*b2x+b2y*b2y;r2=Math.sqrt(r2sq+1e-10);const g2n=r2/(r2+.0015);
const h2_2=g2n*(b2x*b2x-b2y*b2y)/r2,h2_3=g2n*b2x*(b2x*b2x-3*b2y*b2y)/(r2sq+1e-10);
phaseLock=0;harmRaw=.76*h1_2+.26*h1_3+.52*h2_2+(.18-.13*this.spkMix)*h2_3;
}
const aBass=r1+r2+.55*(bassBody<0?-bassBody:bassBody);
this.bF+=(aBass>this.bF?this.bFA:this.bFR)*(aBass-this.bF);
this.bM+=(aBass>this.bM?this.bMA:this.bMR)*(aBass-this.bM);
this.bS+=(aBass>this.bS?this.bSA:this.bSR)*(aBass-this.bS);
const bMidSlow=this.bM/(this.bS+.002),bFastMid=this.bF/(this.bM+.002);
const bRamp=(bMidSlow>1.08&&bFastMid<1.22)?Math.min(1,(bMidSlow-1.08)/.28):0;
if(bFastMid>1.32)this.bRiserRamp*=.35;
else this.bRiserRamp+=(bRamp>this.bRiserRamp?this.aRiserUp:this.aRiserDn)*(bRamp-this.bRiserRamp);
const bRiserVeto=1-.86*this.ss(.18,.56,this.bRiserRamp);
const singProt=1-T.dialogue.bassSingProtect*this.singScore;
let sb=(this.bF/(Math.max(this.bS,.008)+.002)-1.10)/.42;sb=sb<0?0:sb>1?1:sb;sb*=bRiserVeto*wakeTrGuard*Math.min(1,Math.max(0,(this.bF-.005)/.01))*(1-P.bAttDlgDuck*this.dlgConf*singProt);
this.bAtt=sb>this.bAtt?sb:this.bAtt*this.bDec;
const bWaveT=Math.min(1,Math.max(0,(this.bS-.010)/.065))*Math.max(this.emoCtx,this.scMusic,this.bAtt,this.cSwell>0?this.cSwell*2:0)*(1-P.bWaveDlgDuck*this.dlgConf*singProt);
this.bWave+=(bWaveT>this.bWave?this.bWaveA:this.bWaveR)*(bWaveT-this.bWave);
const bGate=isNextP?(1-P.bGateDlgDuck*this.dlgConf*singProt):(1-P.bGateDlgDuck*this.dlgConf),eC=this.emoCtx;
const bImpact=Math.max(this.bAtt,.65*this.tdA);
const eCBas=isNextP?eC*Math.max(this.scMusic,this.singScore,this.cSwell>0?Math.min(1,this.cSwell*2.5):0,.42):eC*Math.max(this.scMusic,this.singScore,.35);
let subLullKeep=1,bAttEff=this.bAtt;
if(spkNextP||this.heritage){
const lowPwr=.5*(lowL0*lowL0+lowR0*lowR0);
this.subLowP+=this.aSubP*(lowPwr-this.subLowP);
const lpDk=this.subLowPeakHist*this.subPeakDk;
this.subLowPeakHist=this.subLowP>lpDk?this.subLowP:lpDk;
// Contrôle de contraste grave invariant au niveau (accalmies post-impact uniquement, zéro déclenchement sur silence/musique tenue, 100 % attaque préservée)
const peakRef=this.subPeakHist>this.subLowPeakHist?this.subPeakHist:this.subLowPeakHist;
const validPeak=this.ss(2e-5,2.0e-4,peakRef);
const relPre=this.subPreP/(this.subPeakHist+1e-12);
const relLow=this.subLowP/(peakRef+1e-12);
const preLull=1-this.ss(.055,.26,relPre);
const lowLull=1-this.ss(.040,.22,relLow);
const musCalmProt=1-.78*this.ss(.28,.68,Math.max(this.scMusic,this.singScore));
const realHit=Math.max(this.tdA,this.ss(.30,.62,this.bAtt));
const hitWake=1-this.ss(.10,.36,realHit);
const lullTgt=.54*validPeak*preLull*lowLull*musCalmProt*hitWake;
this.subLullRed+=(lullTgt<this.subLullRed?this.aSubLullRel:this.aSubLullAtk)*(lullTgt-this.subLullRed);
subLullKeep=1-this.subLullRed;
bAttEff=this.bAtt*(subLullKeep+(1-subLullKeep)*this.ss(.24,.48,Math.max(this.bAtt,this.tdA)));
}else{
this.subLowP*=.995;this.subLowPeakHist*=.995;this.subLullRed*=.98;
}
const artEnv=isNextP
?((1+bGate*(-.12*(1-eCBas)*(1-.65*this.bWave)+.36*eCBas+.38*this.bWave))*subLullKeep+bGate*(3.40-.16*eCBas)*bAttEff)
:(1+bGate*((2.85-.18*eCBas)*this.bAtt-.48*(1-eCBas)*(1-.40*this.bWave)+.22*eCBas+.22*this.bWave));
let harmBackoff=1,doubleBassW=0,rumbleW=0,explosionW=0;
if(isNextP){
const aSubF=Math.abs(b1x+b2x);
const natMid=this.bq(41,lowM),aMidB=natMid<0?-natMid:natMid;
this.subFundEnv+=(aSubF>this.subFundEnv?this.aBassSenseAtk:this.aBassSenseRel)*(aSubF-this.subFundEnv);
this.midBassEnv+=(aMidB>this.midBassEnv?this.aBassSenseAtk:this.aBassSenseRel)*(aMidB-this.midBassEnv);
const natRich=this.ss(.38,1.10,this.midBassEnv/(this.subFundEnv+.004))*this.ss(.014,.058,this.midBassEnv);
harmBackoff=1-T.sub.harmBackoffMax*natRich;
this.harmBackoff=harmBackoff;
const infSub=this.bq(37,lowM),aInf=infSub<0?-infSub:infSub;
this.excEnv+=(aInf>this.excEnv?this.aExcAtk:this.aExcRel)*(aInf-this.excEnv);
const hfFrontBass=this.ss(1.12,1.50,this.hfEnvF/(Math.max(this.hfEnvS,.006)+.002));
explosionW=bImpact*bRiserVeto*(.35+.65*hfFrontBass);
rumbleW=this.ss(.56,.88,this.excEnv/(this.subFundEnv+.003))*(1-.80*explosionW)*(1-.70*this.bAtt)*this.ss(.020,.082,this.excEnv);
doubleBassW=(1-explosionW)*(1-rumbleW)*this.ss(.010,.048,this.bS)*Math.max(.35,this.scMusic,eCBas);
const h2W=.84+.14*doubleBassW+.10*explosionW;
const h3W=.36*(1-.55*doubleBassW);
harmRaw=h2W*h2Broad+h3W*h3Deep+phaseLock;
}else{this.excEnv*=.98;this.harmBackoff=1;}
let harmClean=this.bq(27,this.bq(17,harmRaw*(1+.18*eCBas)))*artEnv*harmBackoff;
if(spkNextP){
const excG=this.ss(.16,.42,this.excEnv);
if(excG>1e-4){harmClean*=1+.28*excG*harmBackoff;}
}
if(v5Web&&this.musicPureScore>1e-4){
harmClean*=1-T.musicPure.harmExciterEase*this.musicPureScore*(.45+.55*(1-harmBackoff));
}
const vocChestIn=spkMix*.5*(spkLoL+spkLoR)+hpMix*lowM;
const vocLowChestSig=this.gVocLowChest>1e-4?this.gVocLowChest*this.bq(24,vocChestIn):0;
const spkRumbleTrim=isNextP?(1-.12*rumbleW):1;
const imdGuard=spkNextP?this.ss(.14,.36,this.excEnv)*this.ss(.20,.65,this.dlgConf||0):0;
const expBodyBoost=isNextP?(1+.30*explosionW):1;
const subRoom=isNextP?Math.max(T.sub.subRoomBsFloor,1-(1-T.sub.subRoomBsFloor)*this.ss(.62,.96,this.bS))*Math.max(T.sub.subRoomTotFloor,1-(1-T.sub.subRoomTotFloor)*this.ss(T.sub.subRoomTotLoDb,T.sub.subRoomTotHiDb,this.totDb)):1;
const subAddSpkRaw=spkMix>1e-4?(isNextP
?(this.gHarmBass*subRoom*(1+.16*imdGuard)*harmClean+this.gBassBody*((.46+.24*eCBas+.34*this.bWave)*subRoom*subLullKeep+2.45*bAttEff)*expBodyBoost*spkRumbleTrim*bassBody+this.gBassPunch*(.06*subLullKeep+4.10*bGate*bAttEff)*(1+.20*explosionW)*bassPunch)
:(this.gHarmBass*harmClean+this.gBassBody*((.22+.24*eCBas+.20*this.bWave+(this.heritage?.24*this.hImpact:0))*subLullKeep+2.10*bAttEff)*bassBody+this.gBassPunch*(.04+3.45*bGate*this.bAtt)*bassPunch)):0;
const subAddHpRaw=hpMix>1e-4?(isNextP
?(this.gHpSub*((.24+.32*eCBas+.28*this.bWave)*subRoom+1.35*this.bAtt)*expBodyBoost*hpSubSig+this.gBassBody*((.06+.16*eCBas)*subRoom+.72*this.bAtt)*bassBody+this.gHarmBass*.16*subRoom*harmClean)
:(this.gHpSub*(1+.36*eC+.35*this.bAtt)*hpSubSig+this.gBassBody*(.34+.18*eC)*bassBody+this.gHarmBass*.16*harmClean)):0;
// [BOOST+ Piste 2] Impact cinéma psychoacoustique (40-70 ms autour de 65-130 Hz + pointe H2 sur vrais impacts tdA, 0 excursion <40 Hz, strictement calMode>=2)
let cinemaPunchSig=0;
if(isNextP||this.heritage){
const cp=T.cinemaPunch;
const cpBp=this.bq(54,bodySrc),absCp=cpBp<0?-cpBp:cpBp;
const cpNight=this.nightS*this.ss(-14,-4,this.totDb||-40);
const cpTrig=this.ss(.14,.45,this.tdA)*(1-cp.dlgDuck*this.dlgConf)*(1-.65*cpNight)*wakeTrGuard*this.sigFloorGateSm;
this.cinemaPunchEnv=cpTrig>this.cinemaPunchEnv?(this.cinemaPunchEnv+this.aCpAtk*(cpTrig-this.cinemaPunchEnv)):(this.cinemaPunchEnv*this.cpDec);
if(this.cinemaPunchEnv>1e-4){
this.cpSigEnv+=(absCp>this.cpSigEnv?this.aCpSigAtk:this.aCpSigRel)*(absCp-this.cpSigEnv);
const uCp=Math.max(-2,Math.min(2,cpBp/(this.cpSigEnv+1e-4)));
const cpH2=this.bq(55,(uCp*uCp-.5)*.5*this.cpSigEnv);
const cpSubScale=Math.min(1.35,this.subS/.18)*this.calSubImpact*this.calImpactAttack*(1+T.streamAdapt.dynLiftMax*this.sfDynLift);
cinemaPunchSig=this.cinemaPunchEnv*(cp.fundMix*cpBp+cp.h2Mix*cpH2)*cpSubScale*this.activeDrive;
}else{this.cpSigEnv*=.96;this.bq(55,0);}
}else{this.cinemaPunchEnv=0;this.cpSigEnv=0;}
const subAddSpk=subAddSpkRaw+(spkMix>1e-4?cinemaPunchSig:0);
const subAddHp=subAddHpRaw+(hpMix>1e-4?T.cinemaPunch.hpScale*cinemaPunchSig:0);
const subCeil=P.subCeilBase+.34*bImpact;
// Additional post-impact release only on the synthesized contribution (smoothed to prevent 1-sample step clicks).
// Keep low-level mixes, sustained notes and new attacks on Next's normal release.
if(this.heritage){
 const hRelTgt=1-.70*this.ss(.006,.024,this.subPeakHist)*
  (1-this.ss(.018,.28,this.subLowP/(this.subPeakHist+1e-12)))*
  (1-this.ss(.1,.36,bImpact))*(1-this.ss(.22,.62,Math.max(this.scMusic,this.singScore)))*(1-this.dlgConf);
 this.hRelSm+=(hRelTgt>this.hRelSm?this.aSubLullRel:this.aSubLullAtk)*(hRelTgt-this.hRelSm);
}else{this.hRelSm=1;}
const subAdd=this.hRelSm*this.fastTanh((spkMix*subAddSpk+hpMix*subAddHp)/subCeil)*subCeil;
const loArt=isNextP?(1+(.36+.80*this.wAct)*bGate*this.bAtt):(1+(.26+.82*this.wAct)*bGate*this.bAtt);
const loCeil=(spkMix*(spkNextP?P.loCeilSpk:.80)+hpMix*P.loCeilHp)+.34*bImpact;
const spkRumbleConeTrim=spkNextP?(1-.20*rumbleW)*(1-.22*imdGuard):1;
const dirLoL=(spkMix*spkLoL*spkRumbleConeTrim+hpMix*lowL0)*loArt*gTd+vocLowChestSig;
const dirLoR=(spkMix*spkLoR*spkRumbleConeTrim+hpMix*lowR0)*loArt*gTd+vocLowChestSig;
const addLoL=subAdd*(1+panLow)*gTd,addLoR=subAdd*(1-panLow)*gTd;
const sLoTgt=this._gainShare(dirLoL,dirLoR,addLoL,addLoR,loCeil*.98);
const loShareRel=isNextP?this.aShareRel*1.65:this.aShareRel;
this.shareLo+=(sLoTgt<this.shareLo?this.aShareAtk:loShareRel)*(sLoTgt-this.shareLo);
let loL=dirLoL+this.shareLo*addLoL,loR=dirLoR+this.shareLo*addLoR;
// Dé-bouage tablette 235 Hz V5 uniquement sur flux compressés (sfDynLift) ou forte excursion (0,00 dB à 82 Hz)
if(v5Web&&spkMix>.5){
const dmDrv=Math.max(this.sfDynLift,this.ss(.18,.40,this.excEnv)*.65);
if(dmDrv>1e-4){const dmCut=T.streamAdapt.demudMaxCut*dmDrv*(1-.55*this.musicPureScore);loL-=dmCut*this.bq(44,lowL0);loR-=dmCut*this.bq(45,lowR0);}
}
if(this.wVoi>.01){const vLoCut=1-.12*this.wVoi*(1-.65*this.dlgConf)*this.activeDrive;loL*=vLoCut;loR*=vLoCut;}
const loPk=Math.max(Math.abs(loL),Math.abs(loR)),loTgt=loPk>loCeil?loCeil/loPk:1;
if(loTgt<this.limLo)this.limLo=loTgt;else this.limLo+=this.aLimLoR*(loTgt-this.limLo);
this._loL=loL*this.limLo;this._loR=loR*this.limLo;
}
// === [LOOP 5/7] STAGE C : Bus Voix & Scène (> 210 Hz), Velvet 68/32, Micro-FDN, XTC bi-bande & Gain Sharing (0 allocation) ===
_processSpatialBus(auxS,auxW,hiL,hiR,loL,loR,gTd,gPerc,gPercL,gPercR,spkMix,hpMix,isNextP,isV66P,spkNextP,outTrim,fCeil,vnTapCount,vnTierScale,T,v5Web){
const aPar=this.aPar,vnMask=this.vnMask,vnBuf=this.vnBuf,vnL=this.vnL,vnR=this.vnR,vnOrigL=this.vnOriginalL,vnOrigR=this.vnOriginalR,vnWgt=this.vnWgt,vnWgtR=this.vnWgtR,vnWgtV66=this.vnWgtV66;
const fdnMask=this.fdnMask,fdnBuf0=this.fdnBuf0,fdnBuf1=this.fdnBuf1,fdnBuf2=this.fdnBuf2,fdnBuf3=this.fdnBuf3,fdnD0=this.fdnD0,fdnD1=this.fdnD1,fdnD2=this.fdnD2,fdnD3=this.fdnD3,fdnLpA=this.fdnLpA;
const xtcMask=this.xtcMask,xtcTap=this.xtcTap,xtcLpA=this.xtcLpA,xfMask=this.xfMask,xfTap=this.xfTap,xfLpA=this.xfLpA;
const vnW=this.vnW;vnBuf[vnW]=auxS;
this.roomSpread+=aPar*(this.targetSpread-this.roomSpread);
this.tailDampingSmooth+=aPar*(this.tailDamping-this.tailDampingSmooth);
const vG=this.gVelvet;
if(vG>1e-5){
let vnSumL=0,vnSumR=0;
if(isV66P){
for(let t=0;t<16;t++){const wg=vnWgtV66[t];vnSumL+=wg*vnBuf[(vnW-vnOrigL[t])&vnMask];vnSumR+=wg*vnBuf[(vnW-vnOrigR[t])&vnMask];}
}else{
const lateWeight=1+this.roomSpread;
const earlyWeight=Math.sqrt(Math.max(.25,1-this.vnEnergyRatio*(lateWeight*lateWeight-1)));
const protectedLate=lateWeight*(1-T.spatial.tailLateCut*this.tailDampingSmooth);
const vnMidTgt=this.cpuQualityTier>=1?1:0,vnLateTgt=this.cpuQualityTier>=2?1:0;
this.tierVnMidMix+=aPar*(vnMidTgt-this.tierVnMidMix);
this.tierVnLateMix+=aPar*(vnLateTgt-this.tierVnLateMix);
this.tierVnScale+=aPar*(vnTierScale-this.tierVnScale);
if(vnMidTgt===0&&this.tierVnMidMix<1e-4)this.tierVnMidMix=0;else if(vnMidTgt===1&&this.tierVnMidMix>.9999)this.tierVnMidMix=1;
if(vnLateTgt===0&&this.tierVnLateMix<1e-4)this.tierVnLateMix=0;else if(vnLateTgt===1&&this.tierVnLateMix>.9999)this.tierVnLateMix=1;
const effVnTaps=this.tierVnLateMix>1e-4?16:(this.tierVnMidMix>1e-4?12:8);
const vnSc=this.tierVnScale;
for(let t=0;t<effVnTaps;t++){
const tierW=t<8?1:(t<12?this.tierVnMidMix:this.tierVnLateMix);
const weight=(t<8?earlyWeight:protectedLate)*vnSc*tierW;
if(spkMix>=.999){
vnSumL+=weight*vnWgt[t]*vnBuf[(vnW-vnL[t])&vnMask];
vnSumR+=weight*vnWgtR[t]*vnBuf[(vnW-vnR[t])&vnMask];
}else{
const left=vnWgt[t]*vnBuf[(vnW-vnOrigL[t])&vnMask],right=vnWgtR[t]*vnBuf[(vnW-vnOrigR[t])&vnMask];
vnSumL+=weight*(left+spkMix*(vnWgt[t]*vnBuf[(vnW-vnL[t])&vnMask]-left));
vnSumR+=weight*(right+spkMix*(vnWgtR[t]*vnBuf[(vnW-vnR[t])&vnMask]-right));
}
}
}
this.vnAirL+=this.velPole*(vnSumL-this.vnAirL);this.vnAirR+=this.velPole*(vnSumR-this.vnAirR);
}else if(this.vnAirL||this.vnAirR){this.vnAirL*=1-this.velPole;this.vnAirR*=1-this.velPole;if(this.vnAirL>-1e-18&&this.vnAirL<1e-18)this.vnAirL=0;if(this.vnAirR>-1e-18&&this.vnAirR<1e-18)this.vnAirR=0;}
let rearSigL=0,rearSigR=0,haloSigL=0,haloSigR=0;
const useOutOfBox=isNextP||(this.heritage&&spkMix>.5);
const spkOutOfBox=spkNextP||(this.heritage&&spkMix>.5);
const tailProtGlobal=1-T.spatial.tailProtCut*this.tailDampingSmooth;
const fdnW=this.fdnW;
if(this.gRear>1e-4){
const actRearA=spkOutOfBox?this.rearLpASpk:this.rearLpA;
const rRawL=.62*vnBuf[(vnW-this.tRear1)&vnMask]-.42*vnBuf[(vnW-this.tRear2)&vnMask];
this.rearLp+=actRearA*(rRawL-this.rearLp);
if(isNextP||v5Web){
let fdnOutL=0,fdnOutR=0;
const fdnTierTgt=this.cpuQualityTier>=1?1:0;
this.tierFdnMix+=aPar*(fdnTierTgt-this.tierFdnMix);
const effMusDepth=v5Web?Math.max(this.musDepth,this.musicPureScore*.90):this.musDepth;
if(this.tierFdnMix>1e-4){
// Plan 3 diffus (Next / Sur-Mesure / Next 11 Héritage) : pré-délai 22 ms + absorption air dynamique 3,3-6,4 kHz + FDN 8x8 Sylvester-Hadamard (1/sqrt(8)) modulée
this.fdnPreBuf[this.fdnPreW]=auxS;
const fdnPre=this.fdnPreBuf[(this.fdnPreW-this.fdnPreTap)&this.fdnPreMask];
this.fdnPreW=(this.fdnPreW+1)&this.fdnPreMask;
const fdnAirOpen=Math.max(0,Math.min(1,.45+.55*Math.max(this.arcCrescendo||0,effMusDepth)-.55*(this.dlgConf||0)*(1-effMusDepth)));
const dynFdnAirA=isNextP?(this.fdnAirLpMinA+fdnAirOpen*(this.fdnAirLpMaxA-this.fdnAirLpMinA)):this.fdnAirLpA;
this.fdnAirLp+=dynFdnAirA*(fdnPre-this.fdnAirLp);
const fdnIn=this.fdnAirLp;
const diffY=-.45*fdnIn+this.fdnDiffX1+.45*this.fdnDiffY1;this.fdnDiffX1=fdnIn;this.fdnDiffY1=diffY;
this.fdnModPhase+=this.fdnModInc;if(this.fdnModPhase>=6.283185307179586)this.fdnModPhase-=6.283185307179586;
const modOff=Math.sin(this.fdnModPhase)*this.fdnModDepth;
const d0=fdnBuf0[(fdnW-fdnD0)&fdnMask],d1=fdnBuf1[(fdnW-fdnD1)&fdnMask];
const d2=this._readThiran(fdnBuf2,fdnW,fdnMask,fdnD2+modOff,0);
const d3=fdnBuf3[(fdnW-fdnD3)&fdnMask],d4=this.fdnBuf4[(fdnW-this.fdnD4)&fdnMask];
const d5=this._readThiran(this.fdnBuf5,fdnW,fdnMask,this.fdnD5-modOff,1);
const d6=this.fdnBuf6[(fdnW-this.fdnD6)&fdnMask],d7=this.fdnBuf7[(fdnW-this.fdnD7)&fdnMask];
this.fdnLp0+=fdnLpA*(d0-this.fdnLp0);this.fdnLp1+=fdnLpA*(d1-this.fdnLp1);
this.fdnLp2+=fdnLpA*(d2-this.fdnLp2);this.fdnLp3+=fdnLpA*(d3-this.fdnLp3);
this.fdnLp4+=fdnLpA*(d4-this.fdnLp4);this.fdnLp5+=fdnLpA*(d5-this.fdnLp5);
this.fdnLp6+=fdnLpA*(d6-this.fdnLp6);this.fdnLp7+=fdnLpA*(d7-this.fdnLp7);
const a0=this.fdnLp0+this.fdnLp1,a1=this.fdnLp0-this.fdnLp1,a2=this.fdnLp2+this.fdnLp3,a3=this.fdnLp2-this.fdnLp3;
const a4=this.fdnLp4+this.fdnLp5,a5=this.fdnLp4-this.fdnLp5,a6=this.fdnLp6+this.fdnLp7,a7=this.fdnLp6-this.fdnLp7;
const b0=a0+a2,b1=a1+a3,b2=a0-a2,b3=a1-a3,b4=a4+a6,b5=a5+a7,b6=a4-a6,b7=a5-a7;
const h0=b0+b4,h1=b1+b5,h2=b2+b6,h3=b3+b7,h4=b0-b4,h5=b1-b5,h6=b2-b6,h7=b3-b7;
const nsAmbDiffEff=this.calMode>=2?Math.max(this.nsAmbPure*this.nsAmbMaskDiffuse,.55*T.neural4Stem.simultBlend*this.nsAmbDiffSimult):0;
const nsMusHallEff=this.calMode>=2?Math.max(this.nsMusicPure,.50*T.neural4Stem.simultBlend*this.nsMusicSimult):0;
const nsHallOpen=this.calMode>=2?Math.min(1,effMusDepth+.65*nsAmbDiffEff+.40*nsMusHallEff)*(1-this.ss(.18,.55,this.dlgConf||0)):effMusDepth;
const fb8=(.21+.10*nsHallOpen+.04*this.wEmo+.03*this.wFan+.03*this.wCon)*(1-T.spatial.tailFdnCut*this.tailDampingSmooth)*.3535533905932738;
fdnBuf0[fdnW]=.66*diffY+h0*fb8;fdnBuf1[fdnW]=.54*diffY+h1*fb8;
fdnBuf2[fdnW]=-.54*diffY+h2*fb8;fdnBuf3[fdnW]=-.66*diffY+h3*fb8;
this.fdnBuf4[fdnW]=.60*diffY+h4*fb8;this.fdnBuf5[fdnW]=-.60*diffY+h5*fb8;
this.fdnBuf6[fdnW]=.50*diffY+h6*fb8;this.fdnBuf7[fdnW]=-.50*diffY+h7*fb8;
const fdnClimaxGuard=1-.10*this.ss(-8,-1,this.totDb);
const nsAmbFdnMul=this.calMode>=2?(1+T.neural4Stem.ambFdnRouteBoost*nsAmbDiffEff*(1-this.tailDampingSmooth)*(1-this.ss(-7,-1.5,this.totDb||-40))):1;
const fdnSc=(.21+.05*nsHallOpen)*this.tierFdnMix*fdnClimaxGuard*nsAmbFdnMul;
fdnOutL=fdnSc*(this.fdnLp0+this.fdnLp2+this.fdnLp4+this.fdnLp6);
fdnOutR=fdnSc*(this.fdnLp1+this.fdnLp3+this.fdnLp5+this.fdnLp7);
}else if(this.tierFdnMix>0){
this.tierFdnMix=0;fdnBuf0[fdnW]=0;fdnBuf1[fdnW]=0;fdnBuf2[fdnW]=0;fdnBuf3[fdnW]=0;
this.fdnBuf4[fdnW]=0;this.fdnBuf5[fdnW]=0;this.fdnBuf6[fdnW]=0;this.fdnBuf7[fdnW]=0;
}
if(useOutOfBox){
const rRawR=.62*vnBuf[(vnW-this.tRear3)&vnMask]-.42*vnBuf[(vnW-this.tRear4)&vnMask];
this.rearLpR+=actRearA*(rRawR-this.rearLpR);
const rawGeoL=.48*vnBuf[(vnW-this.tGeoL1)&vnMask]-.28*vnBuf[(vnW-this.tGeoL2)&vnMask];
const rawGeoR=.48*vnBuf[(vnW-this.tGeoR1)&vnMask]-.28*vnBuf[(vnW-this.tGeoR2)&vnMask];
let geoErL=rawGeoL,geoErR=rawGeoR;
if(spkOutOfBox){this.erAirLpL+=this.erAirLpA*(rawGeoL-this.erAirLpL);this.erAirLpR+=this.erAirLpA*(rawGeoR-this.erAirLpR);geoErL=this.bq(35,this.erAirLpL);geoErR=this.bq(36,this.erAirLpR);}
const nsSfxErEff=this.calMode>=2?Math.max(this.nsSfxPure,T.neural4Stem.simultBlend*this.nsSfxSimult):0;
const nsSfxErMul=this.calMode>=2?(1+T.neural4Stem.sfxLateralErBoost*nsSfxErEff):1;
const erMixL=.64*this.rearLp+.42*geoErL*nsSfxErMul*tailProtGlobal;
const erMixR=.64*this.rearLpR+.42*geoErR*nsSfxErMul*tailProtGlobal;
if(isNextP){
// Keep Sylvester-Hadamard 8x8 FDN orthogonal (L/R uncorrelated, NOT inverted -0.89 anti-phase hole!)
const fdnT=tailProtGlobal;
rearSigL=this.gRear*(erMixL+.58*this.bq(20,erMixL)+fdnOutL*fdnT);
rearSigR=this.gRear*(-erMixR-.58*this.bq(23,erMixR)+fdnOutR*fdnT);
}else{
const mixL=erMixL+fdnOutL*tailProtGlobal;
const mixR=erMixR+fdnOutR*tailProtGlobal;
rearSigL=this.gRear*(mixL+.58*this.bq(20,mixL));
rearSigR=-this.gRear*(mixR+.58*this.bq(23,mixR));
}
if(useOutOfBox){
this.ambDriftPhase+=this.ambDriftInc;if(this.ambDriftPhase>=6.283185307179586)this.ambDriftPhase-=6.283185307179586;
const ambDr=T.spatial.ambDriftDepth*Math.sin(this.ambDriftPhase)*this.ss(.0002,.0025,auxS<0?-auxS:auxS);
rearSigL*=1+ambDr;rearSigR*=1-ambDr;
}
}else{
// Next 11 Héritage HP : halo FDN 8x8 modulé dosé avec conservation exacte de la signature chaude
const baseRear=this.rearLp+.42*this.bq(20,this.rearLp);
rearSigL=this.gRear*(.84*baseRear+.26*fdnOutL*tailProtGlobal);
rearSigR=this.gRear*(-.84*baseRear+.26*fdnOutR*tailProtGlobal);
}
}else{
rearSigL=this.gRear*(this.rearLp+.42*this.bq(20,this.rearLp));
rearSigR=-rearSigL;
}
}else if(isNextP||v5Web){
fdnBuf0[fdnW]=0;fdnBuf1[fdnW]=0;fdnBuf2[fdnW]=0;fdnBuf3[fdnW]=0;
if(v5Web){this.fdnBuf4[fdnW]=0;this.fdnBuf5[fdnW]=0;this.fdnBuf6[fdnW]=0;this.fdnBuf7[fdnW]=0;}
}
this.fdnW=(fdnW+1)&fdnMask;
if(spkOutOfBox&&(this.gRear>1e-4||this.reflS>.005)){
const mVoc=.5*(hiL+hiR);
this.vocHaloHp+=this.vocHaloHpA*(mVoc-this.vocHaloHp);
this.vocHaloBuf[this.vocHaloW]=mVoc-this.vocHaloHp;
const hTapL=this.vocHaloBuf[(this.vocHaloW-this.vocHaloTapL)&this.vocHaloMask];
const hTapR=this.vocHaloBuf[(this.vocHaloW-this.vocHaloTapR)&this.vocHaloMask];
const hSym=.5*(hTapL+hTapR),hSide=this.ss(.0002,.0025,auxS<0?-auxS:auxS);
const hRawL=hSym+hSide*(hTapL-hSym);
const hRawR=hSym+hSide*(-hTapR-hSym);
this.vocHaloLpL+=this.vocHaloLpA*(hRawL-this.vocHaloLpL);
this.vocHaloLpR+=this.vocHaloLpA*(hRawR-this.vocHaloLpR);
const haloLvBoost=this.calMode>=2?(1+.14*(1-this.ss(.18,.50,this.volS))*(1-this.ss(10.5,15.0,this.inCrestDb||8))):1;
const haloFloorG=this.calMode>=2?this.sigFloorGateSm:1;
const nsVocErMul=this.calMode>=2?(1+T.neural4Stem.voiceMicroErBoost*this.nsVoicePure):1;
const hGain=.095*haloLvBoost*haloFloorG*nsVocErMul*(.35+.65*(this.vocStrictGate||0))*tailProtGlobal*Math.min(1,this.gRear*2.4);
const mTapL=this.vocHaloBuf[(this.vocHaloW-this.midEarlyTapL)&this.vocHaloMask];
const mTapR=this.vocHaloBuf[(this.vocHaloW-this.midEarlyTapR)&this.vocHaloMask];
// Plan 1 ancrage pièce : micro-réflexions précoces 6,8/11,4 ms amorties >3,9 kHz, plancher 12-17 %, 0 % FDN tardive sur voix (0 fuite mono)
this.midEarlyLpL+=this.midEarlyLpA*((.60*mTapL+.40*mTapR)-this.midEarlyLpL);
this.midEarlyLpR+=this.midEarlyLpA*((.40*mTapL+.60*mTapR)-this.midEarlyLpR);
const roomPres=Math.min(1,Math.max(this.reflS/.10,this.gRear*4.0));
const mFloor=(.12+.05*Math.min(1,this.reflS/.25))*haloLvBoost;
const mDG=mFloor*haloFloorG*nsVocErMul*(.35+.65*Math.max(this.vocStrictGate||0,this.dlgConf||0))*hSide*roomPres*tailProtGlobal;
haloSigL=hGain*this.vocHaloLpL+mDG*this.midEarlyLpL;
haloSigR=hGain*this.vocHaloLpR+mDG*this.midEarlyLpR;
}else{
this.vocHaloBuf[this.vocHaloW]=0;
this.vocHaloHp*=.98;this.vocHaloLpL*=.96;this.vocHaloLpR*=.96;this.midEarlyLpL*=.96;this.midEarlyLpR*=.96;
}
this.vocHaloW=(this.vocHaloW+1)&this.vocHaloMask;
let domeSigL=0,domeSigR=0;
if(this.gDome>1e-5){
// Plan 4 : Dôme vertical > 4,2 kHz + signature Blauert d'élévation (bosse 6,8-11 kHz douce, zéro traction voix vers le haut)
const actDomeA=useOutOfBox?this.domeHpANext:(spkOutOfBox?this.domeHpASpk:this.domeHpA);
const dRawL=.68*vnBuf[(vnW-this.tDome1)&vnMask]-.32*vnBuf[(vnW-this.tDome3)&vnMask];
const dRawR=.68*vnBuf[(vnW-this.tDome2)&vnMask]-.32*vnBuf[(vnW-this.tDome4)&vnMask];
this.domeLpL+=actDomeA*(dRawL-this.domeLpL);this.domeLpR+=actDomeA*(dRawR-this.domeLpR);
let dHpL=dRawL-this.domeLpL,dHpR=dRawR-this.domeLpR;
if(isNextP||v5Web){
this.domeElevLoL+=this.domeElevLoA*(dHpL-this.domeElevLoL);this.domeElevLoR+=this.domeElevLoA*(dHpR-this.domeElevLoR);
this.domeElevTopL+=this.domeElevTopA*(dHpL-this.domeElevTopL);this.domeElevTopR+=this.domeElevTopA*(dHpR-this.domeElevTopR);
dHpL+=.58*(this.domeElevTopL-this.domeElevLoL)-.22*(dHpL-this.domeElevTopL);
dHpR+=.58*(this.domeElevTopR-this.domeElevLoR)-.22*(dHpR-this.domeElevTopR);
}
domeSigL=this.gDome*dHpL;domeSigR=this.gDome*dHpR;
}
this.vnW=(vnW+1)&vnMask;
let xtcFbL=0,xtcFbR=0,xtcFb=0;
if(this.gXtc>1e-5){
if(useOutOfBox){
const auxAl=this.bq(29,this.bq(28,auxS));
this.xtcSplitLp+=this.xtcSplitA*(auxAl-this.xtcSplitLp);
const sLo=this.xtcSplitLp,sHi=auxAl-sLo;
// Interpolation cubique Hermite 4 points sur XTC bi-bande (zéro clic suivi tête, zéro perte d'aigus)
const dLoL=this._readHermite4(this.xtcLoBuf,this.xtcW,xtcMask,this.xtcTapLoFL);
const dLoR=this._readHermite4(this.xtcLoBuf,this.xtcW,xtcMask,this.xtcTapLoFR);
const activeLoA=useOutOfBox?this.xtcLoLpANext:this.xtcLoLpA;
this.xtcLoLp+=activeLoA*(dLoL-this.xtcLoLp);
this.xtcLoLpR+=activeLoA*(dLoR-this.xtcLoLpR);
const gLo=Math.min(.66,this.gXtc*.96),xLoLim=T.spatial.xtcLoTanh;
const satLoL=this.fastTanh((gLo*this.xtcIldLoL*this.xtcLoLp)/xLoLim)*xLoLim;
const satLoR=this.fastTanh((gLo*this.xtcIldLoR*this.xtcLoLpR)/xLoLim)*xLoLim;
this.xtcLoBuf[this.xtcW]=sLo+.5*(satLoL+satLoR);
const loRec=(v5Web?(.28+.02*(1-this.ss(-11,-4,this.totDb))):.28)*this.gXtc*sLo;
const bandLoL=satLoL+loRec*this.xtcIldLoL,bandLoR=satLoR+loRec*this.xtcIldLoR;
const dHiL=this._readHermite4(this.xtcBuf,this.xtcW,xtcMask,this.xtcTapFL);
const dHiR=this._readHermite4(this.xtcBuf,this.xtcW,xtcMask,this.xtcTapFR);
this.xtcLp+=this.xtcHiLpANext*(dHiL-this.xtcLp);
this.xtcLpR+=this.xtcHiLpANext*(dHiR-this.xtcLpR);
const regHiL=this.bq(30,this.xtcLp),regHiR=this.bq(31,this.xtcLpR);
const hiFadeTgt=this.cpuQualityTier===0?.45:1;
this.tierHiMix+=aPar*(hiFadeTgt-this.tierHiMix);
const musXtcEase=v5Web?(1-T.musicPure.xtcHiEase*this.musicPureScore):1;
const hiFade=this.tierHiMix*musXtcEase;
const gHi=Math.min(.42,this.gXtc*.62)*hiFade,xHiLim=T.spatial.xtcHiTanh;
const satHiL=this.fastTanh((gHi*this.xtcIldHiL*regHiL)/xHiLim)*xHiLim;
const satHiR=this.fastTanh((gHi*this.xtcIldHiR*regHiR)/xHiLim)*xHiLim;
this.xtcBuf[this.xtcW]=sHi+.5*(satHiL+satHiR);
this.xtcPresHp1+=this.xtcPresHpA*(sHi-this.xtcPresHp1);const xpHp1=sHi-this.xtcPresHp1;
this.xtcPresHp2+=this.xtcPresHpA*(xpHp1-this.xtcPresHp2);const xpHp2=xpHp1-this.xtcPresHp2;
this.xtcPresAir1+=this.xtcPresAirA*(xpHp2-this.xtcPresAir1);
this.xtcPresAir2+=this.xtcPresAirA*(this.xtcPresAir1-this.xtcPresAir2);
const sfxCrackEff=this.calMode>=2?Math.max(this.nsSfxPure,T.neural4Stem.simultBlend*this.nsSfxSimult):0;
const sfxCrackBoost=this.calMode>=2?(1+.78*sfxCrackEff*(.60+.40*(this.nsSfxMaskCrack||0))):1;
const hiProj=.80*sfxCrackBoost*this.gXtc*hiFade*this.xtcPresAir2+.20*this.gXtc*hiFade*sHi;
xtcFbL=bandLoL+satHiL+hiProj*this.xtcIldHiL;
xtcFbR=bandLoR+satHiR+hiProj*this.xtcIldHiR;
xtcFb=.5*(xtcFbL+xtcFbR);
}else{
const dXtc=v5Web?this._readThiran(this.xtcBuf,this.xtcW,xtcMask,this.xtcTapF,4):this.xtcBuf[(this.xtcW-xtcTap)&xtcMask];
this.xtcLp+=xtcLpA*(dXtc-this.xtcLp);
const xLegLim=T.spatial.xtcLegacyTanh;
const musXtcEase=v5Web?(1-T.musicPure.xtcHiEase*this.musicPureScore):1;
xtcFb=this.fastTanh((this.gXtc*musXtcEase*this.xtcLp)/xLegLim)*xLegLim;
xtcFbL=xtcFb;xtcFbR=xtcFb;
this.xtcBuf[this.xtcW]=auxS+xtcFb;
}
}else{
if(this.xtcLp||this.xtcLpR||this.xtcLoLp||this.xtcLoLpR){this.xtcLp*=.98;this.xtcLpR*=.98;this.xtcLoLp*=.98;this.xtcLoLpR*=.98;this.xtcSplitLp*=.98;if(this.xtcLp>-1e-18&&this.xtcLp<1e-18)this.xtcLp=0;if(this.xtcLpR>-1e-18&&this.xtcLpR<1e-18)this.xtcLpR=0;if(this.xtcLoLp>-1e-18&&this.xtcLoLp<1e-18)this.xtcLoLp=0;if(this.xtcLoLpR>-1e-18&&this.xtcLoLpR<1e-18)this.xtcLoLpR=0;}
this.xtcBuf[this.xtcW]=0;this.xtcLoBuf[this.xtcW]=0;
}
this.xtcW=(this.xtcW+1)&xtcMask;
let triode=0;
if(this.gTriode>1e-5){
const apTV=this.apTV;
let tvY=apTV*auxW+this.apTVX-apTV*this.apTVY;if(tvY>-1e-24&&tvY<1e-24)tvY=0;this.apTVX=auxW;this.apTVY=tvY;
const tvR=Math.sqrt(auxW*auxW+tvY*tvY+1e-10),tvRef=.065+.45*this.cMedR;
triode=this.gTriode*this.bq(19,(auxW*auxW-tvY*tvY)/(tvR+tvRef));
}else{this.apTVX=auxW;this.apTVY*=0.98;}
const gHiBase=1+(1-.92*this.dlgConf)*(gTd>1?.26*(gTd-1):0);
let vocalGrain=0,orchGrain=0,lmCutSide=0,microAttL=0,microAttR=0;
// Grain harmonique organique cinéma (triode pair 150-450 Hz, invariant au niveau, 0,00% THD @ 1 kHz, actif sur Next, Sur-Mesure, Héritage & doux au casque)
if(isNextP||this.heritage){
const mHi=.5*(hiL+hiR),absMHi=mHi<0?-mHi:mHi,gSig=this.bq(32,mHi),absG=gSig<0?-gSig:gSig;
this.grainEnv+=(absG>this.grainEnv?this.aGrainAtk:this.aGrainRel)*(absG-this.grainEnv);
this.grainMidEnv+=(absMHi>this.grainMidEnv?this.aGrainAtk:this.aGrainRel)*(absMHi-this.grainMidEnv);
const uG=Math.max(-2,Math.min(2,gSig/(this.grainEnv+1e-4)));
const evG=this.bq(33,(uG*uG-.5)*.5*this.grainEnv);
const lowMidPres=this.ss(.34,.56,this.grainEnv/(this.grainMidEnv+.004));
const gFloor=this.ss(.0015,.0050,this.grainEnv)*lowMidPres;
const gDyn=T.floor.grainWhisperScale-(T.floor.grainWhisperScale-T.floor.grainShoutScale)*this.ss(.025,.14,this.grainEnv);
const gMix=this.heritage?T.v5Comfort.grainMixHeritage:(spkMix>.5?T.v5Comfort.grainMixNext:T.v5Comfort.grainMixHp);
const gGate=Math.max(this.vocStrictGate||0,(this.heritage?this.dlgConf||0:0),.36*(this.musicPureScore||0));
vocalGrain=gMix*gDyn*gGate*gFloor*evG;
// [BOOST+ Piste 3] Grain analogique bande/console subtil H2 sur corps orchestral (120-400 Hz), homothétique en niveau, strictement coupé sur sons purs/sinusoïdaux
const mFull=.5*(loL+loR+hiL+hiR),oSig=this.bq(56,mFull),absO=oSig<0?-oSig:oSig;
const absAuxS=auxS<0?-auxS:auxS;
this.orchGrainEnv+=(absO>this.orchGrainEnv?this.aGrainAtk:this.aGrainRel)*(absO-this.orchGrainEnv);
this.orchSideEnv+=(absAuxS>this.orchSideEnv?this.aGrainAtk:this.aGrainRel)*(absAuxS-this.orchSideEnv);
if(this.orchComplex>1e-3&&this.orchGrainEnv>1e-4){
const uO=Math.max(-2,Math.min(2,oSig/(this.orchGrainEnv+1e-6)));
const evO=this.bq(57,(uO*uO-.5)*.5*this.orchGrainEnv);
const oSideG=this.ss(.0004,.0040,this.orchSideEnv);
const oNotDlg=1-this.ss(.18,.52,this.dlgConf||0);
const oFloor=this.ss(.0012,.0045,this.orchGrainEnv)*this.sigFloorGateSm;
const oMix=this.heritage?T.orchGrain.mixHeritage:(spkMix>.5?T.orchGrain.mixNext:T.orchGrain.mixHp);
const nsMusGrainMul=this.calMode>=2?(1+T.neural4Stem.musicGrainFreeBoost*this.nsMusicPure):1;
orchGrain=oMix*nsMusGrainMul*this.orchComplex*oSideG*oNotDlg*oFloor*evO;
}else{this.bq(57,0);}
// [BOOST+ Piste 4] Micro-contraste d'attaques acoustiques (cordes/piano/pas 1,2-6 kHz, 0 sur sinusoïdes, 0 sur crêtes chaudes, 0 sur silence)
const aBpL=this.bq(58,hiL),aBpR=this.bq(59,hiR);
const aaL=aBpL<0?-aBpL:aBpL,aaR=aBpR<0?-aBpR:aBpR;
this.mAttFL+=(aaL>this.mAttFL?this.aMAttFA:this.aMAttFR)*(aaL-this.mAttFL);
this.mAttSL+=this.aMAttS*(aaL-this.mAttSL);
this.mAttFR+=(aaR>this.mAttFR?this.aMAttFA:this.aMAttFR)*(aaR-this.mAttFR);
this.mAttSR+=this.aMAttS*(aaR-this.mAttSR);
const mAttQuietG=Math.max(this.sigFloorGateSm,this.ss(.0020,.0079,Math.max(this.mAttFL,this.mAttFR)));
const mAttGuard=this.pureRiserVeto*mAttQuietG*(1-.85*this.cSibCut)*(1-.85*this.cHarshCut)*(1-this.ss(-12,-4,this.totDb||-40))*this.activeDrive;
let rML=(this.mAttFL/(Math.max(this.mAttSL,.0025)+.0015)-1.48)/1.55;rML=rML<0?0:rML>1?1:rML;
const trML=rML*this.ss(.0018,.010,this.mAttFL)*mAttGuard;
this.mAttEnvL=trML>this.mAttEnvL?trML:this.mAttEnvL*this.mAttDec;
let rMR=(this.mAttFR/(Math.max(this.mAttSR,.0025)+.0015)-1.48)/1.55;rMR=rMR<0?0:rMR>1?1:rMR;
const trMR=rMR*this.ss(.0018,.010,this.mAttFR)*mAttGuard;
this.mAttEnvR=trMR>this.mAttEnvR?trMR:this.mAttEnvR*this.mAttDec;
microAttL=T.microAtt.maxGain*this.mAttEnvL*aBpL;
microAttR=T.microAtt.maxGain*this.mAttEnvR*aBpR;
if(spkNextP&&!this.heritage){
const lm285=this.bq(40,auxS);
lmCutSide=.04*(.45+.55*(this.vocStrictGate||0))*lm285;
}
}else{this.grainEnv*=.98;this.grainMidEnv*=.98;this.orchGrainEnv*=.98;this.orchSideEnv*=.98;this.mAttEnvL*=.96;this.mAttEnvR*=.96;}
let dirHiL,dirHiR;
if(isNextP||this.heritage){
if(this.heritage){
 const sideMix=Math.max(this.hMotion,this.hImpact);
 gPercL=gPerc+sideMix*(gPercL-gPerc);
 gPercR=gPerc+sideMix*(gPercR-gPerc);
}
const mHiDir=.5*(hiL+hiR)*gHiBase*gPerc,sHiDir=.5*(hiL-hiR)*gHiBase;
dirHiL=mHiDir+sHiDir*gPercL+triode+vocalGrain+orchGrain+microAttL;
dirHiR=mHiDir-sHiDir*gPercR+triode+vocalGrain+orchGrain+microAttR;
}else{
dirHiL=hiL*gHiBase*gPercL+triode+vocalGrain;dirHiR=hiR*gHiBase*gPercR+triode+vocalGrain;
}
const addHiL=vG*this.vnAirL+rearSigL+haloSigL+domeSigL+(useOutOfBox?xtcFbL:xtcFb)-lmCutSide;
const addHiR=vG*this.vnAirR+rearSigR+haloSigR+domeSigR-(useOutOfBox?xtcFbR:xtcFb)+lmCutSide;
const chainG=Math.max(.45,outTrim*this.abGainLin);
const predFinCeil=(fCeil/chainG)*.985;
const dynHiBus=isNextP||this.heritage;
if(dynHiBus){
const clTgt=Math.max(this.ss(1.06,1.35,gTd),this.arcCrescendo);
this.climaxBonusSm+=(clTgt>this.climaxBonusSm?this.aClimaxAtk:this.aClimaxRel)*(clTgt-this.climaxBonusSm);
}else{this.climaxBonusSm=0;}
const hiBusHeadroomRatio=this.prof.isCust?(.82-.08*this.ss(4.8,5.75,-this.abGainDb)):.84;
const hiBusDynCeil=dynHiBus?Math.min(T.limiter.hiBusDynCeilMax,Math.max(T.limiter.hiBusCeil,predFinCeil*hiBusHeadroomRatio*(1+T.limiter.climaxHeadroomBonus*this.climaxBonusSm))):T.limiter.hiBusCeil;
const hotShareTaper=dynHiBus?(1-.18*this.ss(-8.0,-1.5,this.totDb)):1;
const sHi1Ceil=dynHiBus?Math.min(predFinCeil*.95,Math.max(.965,hiBusDynCeil*.94*hotShareTaper)):.965;
const sHi1=this._gainShare(dirHiL,dirHiR,addHiL,addHiR,sHi1Ceil);
const sHi2=this._gainShare(loL*.78+dirHiL,loR*.78+dirHiR,addHiL,addHiR,predFinCeil);
const sHiRaw=sHi1<sHi2?sHi1:sHi2;
const sHiFloor=isNextP?(.24*(1-this.ss(-3.5,-0.5,this.totDb))):(this.heritage?(T.streamAdapt.herShareHiFloor*(1-this.ss(-4.5,-1.0,this.totDb))):0);
const sHiTgt=sHiRaw<sHiFloor?sHiFloor:sHiRaw;
this.shareHi+=(sHiTgt<this.shareHi?this.aShareAtk:this.aShareRel)*(sHiTgt-this.shareHi);
if(this.shareHi<this.shareMinHi)this.shareMinHi=this.shareHi;
hiL=dirHiL+this.shareHi*addHiL;
hiR=dirHiR+this.shareHi*addHiR;
if(this.gXfeed>1e-4){
this.xfBufL[this.xfW]=hiL;this.xfBufR[this.xfW]=hiR;
if(isNextP){
const pIdx=this.hrtfProfile;
const tapH=this.xfTaps[pIdx]||xfTap;
const xfdL=this.xfBufL[(this.xfW-tapH)&xfMask],xfdR=this.xfBufR[(this.xfW-tapH)&xfMask];this.xfW=(this.xfW+1)&xfMask;
this.xfLpL+=xfLpA*(xfdL-this.xfLpL);this.xfLpR+=xfLpA*(xfdR-this.xfLpR);
this.xfMidLpL+=this.xfMidLpA*(xfdL-this.xfMidLpL);this.xfMidLpR+=this.xfMidLpA*(xfdR-this.xfMidLpR);
const conchaL=this.bq(25,xfdL),conchaR=this.bq(26,xfdR);
const ildMid=pIdx===1?.35:pIdx===2?.42:.26;
const pinnaPin=pIdx===2?.24:pIdx===1?.20:.16;
hiL+=this.gXfeed*((this.xfLpR-this.xfLpL)+ildMid*(this.xfMidLpR-this.xfMidLpL))+hpMix*pinnaPin*(conchaL-.35*conchaR);
hiR+=this.gXfeed*((this.xfLpL-this.xfLpR)+ildMid*(this.xfMidLpL-this.xfMidLpR))+hpMix*pinnaPin*(conchaR-.35*conchaL);
}else{
const xfdL=this.xfBufL[(this.xfW-xfTap)&xfMask],xfdR=this.xfBufR[(this.xfW-xfTap)&xfMask];this.xfW=(this.xfW+1)&xfMask;
this.xfLpL+=xfLpA*(xfdL-this.xfLpL);this.xfLpR+=xfLpA*(xfdR-this.xfLpR);
hiL+=this.gXfeed*(this.xfLpR-this.xfLpL);hiR+=this.gXfeed*(this.xfLpL-this.xfLpR);
}
}
if(this.wVoi>.01){const nM=1+this.wVoi*this.activeDrive*(this.nightGain-1);hiL*=nM;hiR*=nM;loL*=nM;loR*=nM;this._loL=loL;this._loR=loR;}
const hiCeil=hiBusDynCeil,hiPk=Math.max(Math.abs(hiL),Math.abs(hiR)),hiTgt=hiPk>hiCeil?hiCeil/hiPk:1;
if(hiTgt<this.limHi)this.limHi=hiTgt;else this.limHi+=this.aLimHiR*(hiTgt-this.limHi);
this._hiL=hiL*this.limHi;this._hiR=hiR*this.limHi;
}
// === [LOOP 4/6/7] STAGE D : Sommation, EQ Tab S8U / Pièce, Garde Excursion/Fatigue, Limiteur TP 4x & K-weighting (0 allocation) ===
_processOutputAndLimiter(loL,loR,hiL,hiR,refAlignL,refAlignR,isNextP,spkNextP,sumA,outTrim,fCeil,fKnee,fHead,T,v5Web){
const aPar=this.aPar,kw1=this.kw1,kw2=this.kw2,kwS=this.kwS;
let preL=(loL+hiL)*outTrim,preR=(loR+hiR)*outTrim;
const s8uTgt=(!this.heritage&&isNextP&&this.s8uCalEnabled&&this.spkMix>.5)?(this.isLandscape?1:.82)*this.activeDrive:0;
this.s8uMix+=aPar*(s8uTgt-this.s8uMix);
const nvsTgt=(this.voiceNaturalSpk&&!this.heritage&&isNextP&&!this.prof.isCust&&this.spkMix>.5)?this.activeDrive:0;
this.nextVoiceSpkMix+=aPar*(nvsTgt-this.nextVoiceSpkMix);
if(this.s8uMix>1e-4){
const sC=this.s8uC,sL=this.s8uSL,sR=this.s8uSR;
let yL=preL,yR=preR;
for(let st=0;st<6;st++){
if(st===3||st===4)continue;
const ci=st*5,si=st*4;
let o1=sC[ci]*yL+sC[ci+1]*sL[si]+sC[ci+2]*sL[si+1]-sC[ci+3]*sL[si+2]-sC[ci+4]*sL[si+3];
if(o1>-1e-24&&o1<1e-24)o1=0;
sL[si+1]=sL[si];sL[si]=yL;sL[si+3]=sL[si+2];sL[si+2]=o1;yL=o1;
let o2=sC[ci]*yR+sC[ci+1]*sR[si]+sC[ci+2]*sR[si+1]-sC[ci+3]*sR[si+2]-sC[ci+4]*sR[si+3];
if(o2>-1e-24&&o2<1e-24)o2=0;
sR[si+1]=sR[si];sR[si]=yR;sR[si+3]=sR[si+2];sR[si+2]=o2;yR=o2;
}
// Nettoyage 1450/2850 Hz isolé sur Side uniquement (jamais sur la voix centrée)
const yM=.5*(yL+yR);let yS=.5*(yL-yR);
for(let st=3;st<=4;st++){
const ci=st*5,si=st*4;
let oS=sC[ci]*yS+sC[ci+1]*sL[si]+sC[ci+2]*sL[si+1]-sC[ci+3]*sL[si+2]-sC[ci+4]*sL[si+3];
if(oS>-1e-24&&oS<1e-24)oS=0;
sL[si+1]=sL[si];sL[si]=yS;sL[si+3]=sL[si+2];sL[si+2]=oS;yS=oS;
}
yL=yM+yS;yR=yM-yS;
preL+=this.s8uMix*(yL-preL);preR+=this.s8uMix*(yR-preR);
}
const roomEqTgt=(this.roomEqEnabled&&this.roomEqNonZero&&this.spkMix>.5)?this.activeDrive:0;
this.roomEqMix+=aPar*(roomEqTgt-this.roomEqMix);
if(this.roomEqMix>1e-4){
const rC=this.roomEqC,rL=this.roomEqSL,rR=this.roomEqSR;
let qL=preL,qR=preR;
for(let st=0;st<5;st++){
const ci=st*5,si=st*4;
let o1=rC[ci]*qL+rC[ci+1]*rL[si]+rC[ci+2]*rL[si+1]-rC[ci+3]*rL[si+2]-rC[ci+4]*rL[si+3];
if(o1>-1e-24&&o1<1e-24)o1=0;
rL[si+1]=rL[si];rL[si]=qL;rL[si+3]=rL[si+2];rL[si+2]=o1;qL=o1;
let o2=rC[ci]*qR+rC[ci+1]*rR[si]+rC[ci+2]*rR[si+1]-rC[ci+3]*rR[si+2]-rC[ci+4]*rR[si+3];
if(o2>-1e-24&&o2<1e-24)o2=0;
rR[si+1]=rR[si];rR[si]=qR;rR[si+3]=rR[si+2];rR[si+2]=o2;qR=o2;
}
preL+=this.roomEqMix*(qL-preL);preR+=this.roomEqMix*(qR-preR);
}
// [LOOP 7] Suite Confort Longue Durée (Next / Sur-Mesure / Héritage uniquement; 0.00e+0 sur v66/Actuel)
// Plafond cumulé strict sur 2,5-7 kHz (STFT + Stage D unifié) : <= -4,0 dB (0,369) sur HP, <= -3,0 dB (0,292) au casque.
if(isNextP||v5Web){
const bL=this.bq(42,preL),bR=this.bq(43,preR),bMid=.5*(bL+bR);
const bAbs=spkNextP?Math.max(bMid<0?-bMid:bMid,.72*Math.max(bL<0?-bL:bL,bR<0?-bR:bR)):Math.max(bL<0?-bL:bL,bR<0?-bR:bR);
const pMid=.5*(preL+preR),pMidAbs=pMid<0?-pMid:pMid,pAbsL=preL<0?-preL:preL,pAbsR=preR<0?-preR:preR;
this.biteEnv+=(bAbs>this.biteEnv?this.aBiteAtk:this.aBiteRel)*(bAbs-this.biteEnv);
this.biteMidEnv+=(pMidAbs>this.biteMidEnv?this.aBiteAtk:this.aBiteRel)*(pMidAbs-this.biteMidEnv);
this.biteMidEnvL+=(pAbsL>this.biteMidEnvL?this.aBiteAtk:this.aBiteRel)*(pAbsL-this.biteMidEnvL);
this.biteMidEnvR+=(pAbsR>this.biteMidEnvR?this.aBiteAtk:this.aBiteRel)*(pAbsR-this.biteMidEnvR);
const bRat=this.biteEnv/(this.biteMidEnv+.006);
const bLo=spkNextP?.115:.075,bHi=spkNextP?.24:.18,bMax=T.v5Comfort.biteMaxCut;
const bTgt=bMax*this.ss(.46,.92,bRat)*this.ss(bLo,bHi,this.biteEnv);
this.biteCutSm+=(bTgt>this.biteCutSm?this.aBiteAtk:this.aBiteRel)*(bTgt-this.biteCutSm);
const dExc=Math.max(this.fatSlowEnv,this.fatHpSlowEnv,this.biteEnv*.90);
const dRef=spkNextP?T.v5Comfort.doseRefLin*1.45:T.v5Comfort.doseRefLin;
const dTgt=this.ss(dRef,dRef*2.4,dExc);
this.fatDose+=(dTgt>this.fatDose?this.aDoseUp:this.aDoseDn)*(dTgt-this.fatDose);
const fusedDose=Math.min(1,this.fatDose+.35*this.sfHarshAssist);
const doseThrScale=1-.16*fusedDose;
const harshAssistScale=1-.20*this.sfHarshAssist;
const rawDoseCut=(spkNextP?.06:T.v5Comfort.doseMaxTiltCut)*fusedDose;
if(spkNextP){
this.excLpL+=this.excLpA*(preL-this.excLpL);this.excLpR+=this.excLpA*(preR-this.excLpR);
const excA=Math.max(this.excLpL<0?-this.excLpL:this.excLpL,this.excLpR<0?-this.excLpR:this.excLpR);
this.excOutEnv+=(excA>this.excOutEnv?this.aExcAtk:this.aExcRel)*(excA-this.excOutEnv);
const excT=T.sub.excGuardMax*this.ss(T.sub.excLo,T.sub.excHi,Math.max(this.excOutEnv,this.excEnv));
if(excT>1e-4){preL-=excT*this.excLpL;preR-=excT*this.excLpR;}
const fL=this.bq(38,preL),fR=this.bq(39,preR),fMid=.5*(fL+fR),fAbs=Math.max(fMid<0?-fMid:fMid,.72*Math.max(fL<0?-fL:fL,fR<0?-fR:fR));
this.fatFastEnv+=(fAbs>this.fatFastEnv?this.aFatFA:this.aFatFR)*(fAbs-this.fatFastEnv);
this.fatSlowEnv+=(fAbs>this.fatSlowEnv?this.aFatSA:this.aFatSR)*(fAbs-this.fatSlowEnv);
const fDrv=Math.max(this.fatFastEnv*.75,this.fatSlowEnv*1.15);
const fLoEff=T.limiter.fatLo*doseThrScale*harshAssistScale,fHiEff=T.limiter.fatHi*doseThrScale*(1-.15*this.sfHarshAssist);
const shTgt=T.limiter.fatShieldMax*this.ss(fLoEff,fHiEff,fDrv);
this.fatShieldSm+=(shTgt>this.fatShieldSm?this.aFatFA:this.aFatFR)*(shTgt-this.fatShieldSm);
// Budget cumulé unifié STFT + Stage D strict <= -4,00 dB (0,365) sur 2,5-7 kHz HP
const maxSpk=T.v5Comfort.maxCumCutSpk;
const specUsedSpk=Math.min(maxSpk,this.activeDrive*Math.max(this.cHarshCut+.05*this.cSibCut,this.cSibCut*.78+.05*this.cHarshCut));
const remSpk=Math.max(0,1-(1-maxSpk)/Math.max(1-maxSpk,1-specUsedSpk));
let dL=0,dR=0;
if(v5Web){
// Dé-box adaptatif tablette 1,95 kHz avec protection des voix claires (évite les baisses inégales sur voix féminines/aiguës)
dL=this.bq(48,preL);dR=this.bq(49,preR);const dMid=.5*(dL+dR);
const dAbs=Math.max(dMid<0?-dMid:dMid,.72*Math.max(dL<0?-dL:dL,dR<0?-dR:dR));
const dbL=this.bq(50,preL),dbR=this.bq(51,preR),dbMid=.5*(dbL+dbR);
const dbAbs=Math.max(dbMid<0?-dbMid:dbMid,.72*Math.max(dbL<0?-dbL:dbL,dbR<0?-dbR:dbR));
this.deboxEnv+=(dAbs>this.deboxEnv?this.aDeboxAtk:this.aDeboxRel)*(dAbs-this.deboxEnv);
this.deboxBodyEnv+=(dbAbs>this.deboxBodyEnv?this.aDeboxAtk:this.aDeboxRel)*(dbAbs-this.deboxBodyEnv);
const deboxRat=this.deboxEnv/(this.deboxBodyEnv+.006);
const deboxSpEase=1-.65*(this.dlgConf||0)*(1-this.ss(.14,.28,this.deboxEnv));
const deboxTgt=.17*deboxSpEase*this.ss(.82,1.30,deboxRat)*this.ss(.035,.095,this.deboxEnv);
this.deboxCutSm+=(deboxTgt>this.deboxCutSm?this.aDeboxAtk:this.aDeboxRel)*(deboxTgt-this.deboxCutSm);
}else if(this.deboxEnv>1e-6){this.deboxEnv*=.98;this.deboxBodyEnv*=.98;this.deboxCutSm*=.98;}
const deboxSkirt=v5Web?.55*this.deboxCutSm:0;
const cumSpk=this.fatShieldSm+this.biteCutSm+rawDoseCut+deboxSkirt;
const spkBdg=cumSpk>remSpk?(remSpk/(cumSpk+1e-12)):1;
const effFat=this.fatShieldSm*spkBdg,effBite=this.biteCutSm*spkBdg,effDose=rawDoseCut*spkBdg,effDebox=v5Web?(this.deboxCutSm*spkBdg):0;
if(effFat>1e-4){preL-=effFat*fL;preR-=effFat*fR;}
if(effBite>1e-4){preL-=effBite*bL;preR-=effBite*bR;}
if(effDebox>1e-4){preL-=effDebox*dL;preR-=effDebox*dR;}
this.doseLpL+=this.doseLpA*(preL-this.doseLpL);this.doseLpR+=this.doseLpA*(preR-this.doseLpR);
if(effDose>1e-4){preL-=effDose*(preL-this.doseLpL);preR-=effDose*(preR-this.doseLpR);}
this.fatHpFastEnv*=.98;this.fatHpSlowEnv*=.98;this.fatHpShieldSm*=.98;
this.deessEnvL*=.98;this.deessEnvR*=.98;this.deessDuckL*=.98;this.deessDuckR*=.98;
}else{
// Mode Casque : 3,4 kHz (-2,5 dB max) + 5 kHz + de-esser L/R 6,6 kHz + dose 30 s sous plafond unifié STFT+StageD <= -3,0 dB
const hpL=this.bq(52,preL),hpR=this.bq(53,preR),hpAbs=Math.max(hpL<0?-hpL:hpL,hpR<0?-hpR:hpR);
this.fatHpFastEnv+=(hpAbs>this.fatHpFastEnv?this.aFatFA:this.aFatFR)*(hpAbs-this.fatHpFastEnv);
this.fatHpSlowEnv+=(hpAbs>this.fatHpSlowEnv?this.aFatSA:this.aFatSR)*(hpAbs-this.fatHpSlowEnv);
const hpDrv=Math.max(this.fatHpFastEnv*.56,this.fatHpSlowEnv*1.24);
const hpTgt=T.v5Comfort.hpFatMaxCut*this.ss(T.limiter.fatLo*1.26*doseThrScale*harshAssistScale,T.limiter.fatHi*1.26*doseThrScale*harshAssistScale,hpDrv);
this.fatHpShieldSm+=(hpTgt>this.fatHpShieldSm?this.aFatFA:this.aFatFR)*(hpTgt-this.fatHpShieldSm);
const sL=this.bq(46,preL),sR=this.bq(47,preR),asL=sL<0?-sL:sL,asR=sR<0?-sR:sR;
this.deessEnvL+=(asL>this.deessEnvL?this.aDeessAtk:this.aDeessRel)*(asL-this.deessEnvL);
this.deessEnvR+=(asR>this.deessEnvR?this.aDeessAtk:this.aDeessRel)*(asR-this.deessEnvR);
const dTgtL=T.v5Comfort.hpDeessMaxCut*this.ss(.45,.95,this.deessEnvL/(this.biteMidEnvL+.006))*this.ss(.014,.048,this.deessEnvL);
const dTgtR=T.v5Comfort.hpDeessMaxCut*this.ss(.45,.95,this.deessEnvR/(this.biteMidEnvR+.006))*this.ss(.014,.048,this.deessEnvR);
this.deessDuckL+=(dTgtL>this.deessDuckL?this.aDeessAtk:this.aDeessRel)*(dTgtL-this.deessDuckL);
this.deessDuckR+=(dTgtR>this.deessDuckR?this.aDeessAtk:this.aDeessRel)*(dTgtR-this.deessDuckR);
const maxHp=T.v5Comfort.maxCumCutHp;
const specUsedHp=Math.min(maxHp,this.activeDrive*Math.max(this.cHarshCut+.05*this.cSibCut,this.cSibCut*.68+.05*this.cHarshCut));
const remHp=Math.max(0,1-(1-maxHp)/Math.max(1-maxHp,1-specUsedHp));
const cumHpL=this.fatHpShieldSm+this.biteCutSm+this.deessDuckL+rawDoseCut;
const cumHpR=this.fatHpShieldSm+this.biteCutSm+this.deessDuckR+rawDoseCut;
const hpBdgL=cumHpL>remHp?(remHp/(cumHpL+1e-12)):1;
const hpBdgR=cumHpR>remHp?(remHp/(cumHpR+1e-12)):1;
const effFatHpL=this.fatHpShieldSm*hpBdgL,effFatHpR=this.fatHpShieldSm*hpBdgR;
const effBiteHpL=this.biteCutSm*hpBdgL,effBiteHpR=this.biteCutSm*hpBdgR;
const effDeessL=this.deessDuckL*hpBdgL,effDeessR=this.deessDuckR*hpBdgR;
const effDoseHpL=rawDoseCut*hpBdgL,effDoseHpR=rawDoseCut*hpBdgR;
if(effFatHpL>1e-4)preL-=effFatHpL*hpL;
if(effFatHpR>1e-4)preR-=effFatHpR*hpR;
if(effBiteHpL>1e-4)preL-=effBiteHpL*bL;
if(effBiteHpR>1e-4)preR-=effBiteHpR*bR;
if(effDeessL>1e-4)preL-=effDeessL*sL;
if(effDeessR>1e-4)preR-=effDeessR*sR;
this.doseLpL+=this.doseLpA*(preL-this.doseLpL);this.doseLpR+=this.doseLpA*(preR-this.doseLpR);
if(effDoseHpL>1e-4)preL-=effDoseHpL*(preL-this.doseLpL);
if(effDoseHpR>1e-4)preR-=effDoseHpR*(preR-this.doseLpR);
this.excLpL*=.98;this.excLpR*=.98;this.excOutEnv*=.98;this.fatFastEnv*=.98;this.fatSlowEnv*=.98;this.fatShieldSm*=.98;
this.deboxEnv*=.98;this.deboxBodyEnv*=.98;this.deboxCutSm*=.98;
}
}else{
this.excLpL*=.98;this.excLpR*=.98;this.excOutEnv*=.98;this.fatFastEnv*=.98;this.fatSlowEnv*=.98;this.fatShieldSm*=.98;
this.fatHpFastEnv*=.98;this.fatHpSlowEnv*=.98;this.fatHpShieldSm*=.98;this.deessEnvL*=.98;this.deessEnvR*=.98;this.deessDuckL*=.98;this.deessDuckR*=.98;
if(this.biteEnv>1e-6||this.fatDose>1e-6||this.deboxEnv>1e-6){
this.biteEnv*=.98;this.biteMidEnv*=.98;this.biteMidEnvL*=.98;this.biteMidEnvR*=.98;this.biteCutSm*=.98;this.fatDose*=.995;this.deboxEnv*=.98;this.deboxBodyEnv*=.98;this.deboxCutSm*=.98;
}
}
const abAlphaEff=isNextP?(this.abSettleBlk>0?this.abAlphaLin:this.abAlphaNext):this.abAlphaLin;
this.abGainLin+=abAlphaEff*(this.abGainTgt-this.abGainLin);
let oL=preL*this.abGainLin,oR=preR*this.abGainLin;
let refLatL=refAlignL,refLatR=refAlignR;
const dcG=sumA<.05?20*sumA:1;
if(isNextP){
// Aura Next / Sur-Mesure : blocage DC AVANT le limiteur 4x True-Peak pour garantir <= -1,0 dBTP même sans A/B
this.dcOutL+=this.pDc*(oL-this.dcOutL);this.dcOutR+=this.pDc*(oR-this.dcOutR);
if(this.dcOutL>-1e-24&&this.dcOutL<1e-24)this.dcOutL=0;if(this.dcOutR>-1e-24&&this.dcOutR<1e-24)this.dcOutR=0;
oL-=dcG*this.dcOutL;oR-=dcG*this.dcOutR;
const hw=this.laHistW;
this.laHistL[hw]=oL;this.laHistR[hw]=oR;
const tp4x=Math.max(this._evalTp4x(this.laHistL,hw),this._evalTp4x(this.laHistR,hw));
this.laHistW=(hw+1)&7;
const tp4xTgt=tp4x>fCeil?fCeil/tp4x:1;
const instPk=Math.max(oL<0?-oL:oL,oR<0?-oR:oR);
const instTgt=instPk>fCeil?fCeil/instPk:1;
const laW=this.laW,laMask=this.laMask,laCnt=this.laCnt;
this.laBufL[laW]=oL;this.laBufR[laW]=oR;
this.laRefL[laW]=refAlignL;this.laRefR[laW]=refAlignR;
this.laTgt[laW]=instTgt;
if(tp4xTgt<1){
const b0=(laW-3)&laMask,b1=(laW-4)&laMask;
if(tp4xTgt<this.laTgt[b0])this.laTgt[b0]=tp4xTgt;
if(tp4xTgt<this.laTgt[b1])this.laTgt[b1]=tp4xTgt;
}
const pushG=instTgt<tp4xTgt?instTgt:tp4xTgt;
while(this.dqHead!==this.dqTail&&this.dqGain[(this.dqTail-1)&laMask]>=pushG)this.dqTail=(this.dqTail-1)&laMask;
this.dqSample[this.dqTail]=laCnt;this.dqGain[this.dqTail]=pushG;
this.dqTail=(this.dqTail+1)&laMask;
const winStart=laCnt-this.laLen;
while(this.dqHead!==this.dqTail&&this.dqSample[this.dqHead]<winStart)this.dqHead=(this.dqHead+1)&laMask;
const winMin=this.dqHead!==this.dqTail?this.dqGain[this.dqHead]:1;
const readIdx=(laW-this.laLen)&laMask;
const hardClamp=this.laTgt[readIdx];
let relAlpha=this.aLimFinR;
if(isNextP){
if(winMin<.995)this.limGrHold=Math.min(this.limGrHold+1,this.limHoldTrans*3);
else this.limGrHold=Math.max(0,this.limGrHold-2);
const sB=this.ss(this.limHoldTrans*.5,this.limHoldTrans*2,this.limGrHold);
relAlpha=this.aLimFinFast+sB*(this.aLimFinSlow-this.aLimFinFast);
}
if(winMin<this.limFin)this.limFin+=this.laAtk*(winMin-this.limFin);
else this.limFin+=relAlpha*(winMin-this.limFin);
if(this.limFin>hardClamp)this.limFin=hardClamp;
if(this.limFin<.96)this.finalLimitSamples++;
oL=this.laBufL[readIdx]*this.limFin;
oR=this.laBufR[readIdx]*this.limFin;
refLatL=this.laRefL[readIdx];
refLatR=this.laRefR[readIdx];
this.laW=(laW+1)&laMask;
this.laCnt=laCnt+1;
}else{
const mTpL=.5*(this.laPrev1L+oL)+.125*(2*this.laPrev1L-this.laPrev2L-oL);
const mTpR=.5*(this.laPrev1R+oR)+.125*(2*this.laPrev1R-this.laPrev2R-oR);
const inTp=Math.max(Math.abs(oL),Math.abs(oR),Math.abs(mTpL),Math.abs(mTpR));
const tpTgt=inTp>fCeil?fCeil/inTp:1;
this.laPrev2L=this.laPrev1L;this.laPrev1L=oL;this.laPrev2R=this.laPrev1R;this.laPrev1R=oR;
if(tpTgt<this.limFin)this.limFin=tpTgt;else this.limFin+=this.aLimFinR*(tpTgt-this.limFin);
if(this.limFin<.96)this.finalLimitSamples++;
oL*=this.limFin;oR*=this.limFin;
}
if(oL>fKnee)oL=fKnee+fHead*this.fastTanh((oL-fKnee)/fHead);else if(oL<-fKnee)oL=-fKnee+fHead*this.fastTanh((oL+fKnee)/fHead);
if(oR>fKnee)oR=fKnee+fHead*this.fastTanh((oR-fKnee)/fHead);else if(oR<-fKnee)oR=-fKnee+fHead*this.fastTanh((oR+fKnee)/fHead);
const invAb=1/Math.max(.25,this.abGainLin),kwL=oL*invAb,kwR=oR*invAb;
const uL=kw1[0]*kwL+kw1[1]*kwS[16]+kw1[2]*kwS[17]-kw1[3]*kwS[18]-kw1[4]*kwS[19];kwS[17]=kwS[16];kwS[16]=kwL;kwS[19]=kwS[18];kwS[18]=uL;
const vL=kw2[0]*uL+kw2[1]*kwS[20]+kw2[2]*kwS[21]-kw2[3]*kwS[22]-kw2[4]*kwS[23];kwS[21]=kwS[20];kwS[20]=uL;kwS[23]=kwS[22];kwS[22]=vL;
const uR=kw1[0]*kwR+kw1[1]*kwS[24]+kw1[2]*kwS[25]-kw1[3]*kwS[26]-kw1[4]*kwS[27];kwS[25]=kwS[24];kwS[24]=kwR;kwS[27]=kwS[26];kwS[26]=uR;
const vR=kw2[0]*uR+kw2[1]*kwS[28]+kw2[2]*kwS[29]-kw2[3]*kwS[30]-kw2[4]*kwS[31];kwS[29]=kwS[28];kwS[28]=uR;kwS[31]=kwS[30];kwS[30]=vR;
let finL=oL,finR=oR;
if(!isNextP){
this.dcOutL+=this.pDc*(oL-this.dcOutL);this.dcOutR+=this.pDc*(oR-this.dcOutR);
if(this.dcOutL>-1e-24&&this.dcOutL<1e-24)this.dcOutL=0;if(this.dcOutR>-1e-24&&this.dcOutR<1e-24)this.dcOutR=0;
finL=oL-dcG*this.dcOutL;finR=oR-dcG*this.dcOutR;
}
const srTgt=this.strictRef?1:0;
this.strictRefMix+=aPar*(srTgt-this.strictRefMix);
if(this.strictRefMix>=.9995&&srTgt>=1){finL=refLatL;finR=refLatR;}
else if(this.strictRefMix>1e-4){finL+=this.strictRefMix*(refLatL-finL);finR+=this.strictRefMix*(refLatR-finR);}
if(this.wakeFadeArm&&(Math.abs(finL)+Math.abs(finR)>1e-7))this.wakeFadeArm=false;
if(!this.wakeFadeArm&&this.wakeFadeRem>0){
const wg=.5-.5*Math.cos(Math.PI*(1-this.wakeFadeRem/this.wakeFadeLen));
finL*=wg;finR*=wg;this.wakeFadeRem--;
}
this._finL=finL;this._finR=finR;
return vL*vL+vR*vR;
}
process(inputs,outputs,parameters){
if(this.disposed)return false;
const inp=inputs[0],out=outputs[0];if(!inp||!inp.length||!out||out.length<2)return true;
const inL=inp[0],inR=inp.length>1&&inp[1]?inp[1]:inp[0],outL=out[0],outR=out[1],n=outL.length;if(!inL||!inR||!n)return true;
const P=parameters||{};
const pImm=Math.max(0,Math.min(1.5,this._gp(P,"immersion",.75))),pVoice=Math.max(0,Math.min(1.5,this._gp(P,"voice",.6))),pBloom=Math.max(0,Math.min(1,this._gp(P,"bloom",.7))),pRefl=Math.max(0,Math.min(1,this._gp(P,"reflections",.14))),pSub=Math.max(0,Math.min(.5,this._gp(P,"subBody",.24)));
const pSpk=this._gp(P,"speakerMode",1)>=.5?1:0,pD20=this._gp(P,"dolby20",0)>=.5?1:0,pVol=Math.max(0,Math.min(1,this._gp(P,"volNorm",.6)));
const prevHer=this.heritage;
this.heritage=this.useHeritage&&this.calMode===3&&pSpk===1;
if(this.heritage!==prevHer){if(this.inited)this.abSettleBlk=Math.max(4,Math.round(.14*this.fs/128));if(this.heritage&&this.abModeInit[3]===0)this.abModeDelta[3]=0.0;this._resetStreamProfiler(!this.heritage);}
const lookId=Math.max(0,Math.min(5,Math.round(this._gp(P,"lookMode",0))));
const tFan=lookId===1?1:0,tAct=lookId===2?1:0,tEmo=lookId===3?1:0,tVoi=lookId===4?1:0,tCon=lookId===5?1:0;
if(!this.inited){this.inited=true;this.immS=pImm;this.voiceS=pVoice;this.bloomS=pBloom;this.reflS=pRefl;this.subS=pSub;this.spkMix=pSpk;this.d20Mix=pD20;this.volS=pVol;this.wFan=tFan;this.wAct=tAct;this.wEmo=tEmo;this.wVoi=tVoi;this.wCon=tCon;this.activeDrive=(pImm+pVoice+pBloom+pRefl+pSub)>0?1:0;}
if(this.refBypass||(pImm+pVoice+pBloom+pRefl+pSub===0&&this.immS+this.voiceS+this.bloomS+this.reflS+this.subS<1e-6)){
if(!this.byp){this.byp=true;this.cutHops=this.cutSettle=0;this.roomSpread=this.targetSpread=0;this.tailWrite=0;this.tailHistory.fill(0);this.tailDry=this.tailDiffuse=this.mixTail=this.tailDamping=this.tailDampingSmooth=0;this.accL.fill(0);this.accR.fill(0);this.accS.fill(0);this.accW.fill(0);this.vnBuf.fill(0);this.vocHaloBuf.fill(0);this.vocHaloW=0;this.vocHaloHp=this.vocHaloLpL=this.vocHaloLpR=0;this.deboxEnv=this.deboxBodyEnv=this.deboxCutSm=0;this.xtcBuf.fill(0);this.xtcLoBuf.fill(0);this.xtcLoLp=this.xtcLoLpR=this.xtcSplitLp=this.xtcPresHp1=this.xtcPresHp2=this.xtcPresAir1=this.xtcPresAir2=0;this.domeElevLoL=this.domeElevLoR=this.domeElevTopL=this.domeElevTopR=0;this.fdnBuf0.fill(0);this.fdnBuf1.fill(0);this.fdnBuf2.fill(0);this.fdnBuf3.fill(0);this.tdBuf.fill(1);this.tdBufP.fill(1);this.tdBufPL.fill(1);this.tdBufPR.fill(1);this.bqS.fill(0);this.hX0.fill(0);this.hY0.fill(0);this.hX1.fill(0);this.hY1.fill(0);this.h3X0.fill(0);this.h3Y0.fill(0);this.h3X1.fill(0);this.h3Y1.fill(0);this.laBufL.fill(0);this.laBufR.fill(0);this.laRefL.fill(0);this.laRefR.fill(0);this.laTgt.fill(1);this.laHistL.fill(0);this.laHistR.fill(0);this.tpHistL.fill(0);this.tpHistR.fill(0);this.laHistW=this.tpHistW=0;this.dqHead=this.dqTail=0;this.laW=0;this.laCnt=0;this.laHold=1;this.laPrev1L=this.laPrev2L=this.laPrev1R=this.laPrev2R=0;this.grainEnv=this.grainMidEnv=this.orchGrainEnv=this.orchSideEnv=this.orchComplex=this.sbMusicScore=this.stageBloom=this.cinemaPunchEnv=this.cpSigEnv=this.mAttFL=this.mAttSL=this.mAttEnvL=this.mAttFR=this.mAttSR=this.mAttEnvR=this.subFundEnv=this.midBassEnv=this.excEnv=this.excOutEnv=this.excLpL=this.excLpR=this.fatFastEnv=this.fatSlowEnv=this.fatShieldSm=this.fatHpFastEnv=this.fatHpSlowEnv=this.fatHpShieldSm=this.deessEnvL=this.deessEnvR=this.deessDuckL=this.deessDuckR=this.biteEnv=this.biteMidEnv=this.biteMidEnvL=this.biteMidEnvR=this.biteCutSm=this.fatDose=this.erAirLpL=this.erAirLpR=this.midEarlyLpL=this.midEarlyLpR=this.fdnAirLp=0;this.pureRiserVeto=1;this.lastRiserVeto=1;this.fdnPreBuf.fill(0);this.fdnPreW=0;this.fdnBuf4.fill(0);this.fdnBuf5.fill(0);this.fdnBuf6.fill(0);this.fdnBuf7.fill(0);this.fdnLp0=this.fdnLp1=this.fdnLp2=this.fdnLp3=this.fdnLp4=this.fdnLp5=this.fdnLp6=this.fdnLp7=0;this.fdnDiffX1=this.fdnDiffY1=0;this.thiranS.fill(0);this.subPreP=this.subLowP=this.subPeakHist=this.subLowPeakHist=this.subLullRed=0;this.vocRichSm=0;this.hMotion=this.hDepth=this.hImpact=0;this.hRelSm=1;this.harmBackoff=1;this._resetStreamProfiler(true);this._resetNeuralStem4();this.dcOutL=0;this.dcOutR=0;this.limLo=1;this.limHi=1;this.limFin=1;this.shareLo=1;this.shareHi=1;this.diagCount=0;this.finalLimitSamples=0;if(this.port&&this.port.postMessage&&!this.refBypass)this.port.postMessage(null);}
for(let i=0;i<n;i++){const a0=inL[i],b0=inR[i],a=a0===a0&&a0>-32&&a0<32?a0:0,b=b0===b0&&b0>-32&&b0<32?b0:0;const write=this.inW;outL[i]=this.inL[write];outR[i]=this.inR[write];this.inL[write]=a;this.inR[write]=b;this.inW=(write+1)&this.vfNM;}
return true;
}
this.byp=false;
let blkPk=0;for(let k=0;k<n;k++){const a=inL[k],b=inR[k],aa=a<0?-a:a,bb=b<0?-b:b;if(aa>blkPk)blkPk=aa;if(bb>blkPk)blkPk=bb;}
if(this.heritage||(this.useStreamAdapt&&this.calMode===2)){this.sfPeakSlow+=(blkPk>this.sfPeakSlow?this.aSfPkAtk:this.aSfPkRel)*(blkPk-this.sfPeakSlow);}
if(blkPk<1e-6){this.idleSamples+=n;this.wasDeepSilence=true;if(this.idleSamples>this.idleLimit&&Math.abs(this.vnAirL)+Math.abs(this.vnAirR)+Math.abs(this.rearLp)+Math.abs(this.rearLpR)+Math.abs(this.domeLpL)+Math.abs(this.domeLpR)+Math.abs(this.dcOutL)+Math.abs(this.dcOutR)<1e-7){if(!this.idleCleared){this.idleCleared=true;this.inL.fill(0);this.inR.fill(0);this.accL.fill(0);this.accR.fill(0);this.accS.fill(0);this.accW.fill(0);this.vnBuf.fill(0);this.vocHaloBuf.fill(0);this.vocHaloW=0;this.vocHaloHp=this.vocHaloLpL=this.vocHaloLpR=0;this.deboxEnv=this.deboxBodyEnv=this.deboxCutSm=0;this.xtcBuf.fill(0);this.xtcLoBuf.fill(0);this.xfBufL.fill(0);this.xfBufR.fill(0);this.fdnBuf0.fill(0);this.fdnBuf1.fill(0);this.fdnBuf2.fill(0);this.fdnBuf3.fill(0);this.bqS.fill(0);this.hX0.fill(0);this.hY0.fill(0);this.hX1.fill(0);this.hY1.fill(0);this.h3X0.fill(0);this.h3Y0.fill(0);this.h3X1.fill(0);this.h3Y1.fill(0);this.laBufL.fill(0);this.laBufR.fill(0);this.laRefL.fill(0);this.laRefR.fill(0);this.laTgt.fill(1);this.laHistL.fill(0);this.laHistR.fill(0);this.tpHistL.fill(0);this.tpHistR.fill(0);this.laHistW=this.tpHistW=0;this.dqHead=this.dqTail=0;this.laW=0;this.laCnt=0;this.laHold=1;this.s8uSL.fill(0);this.s8uSR.fill(0);this.tdBuf.fill(1);this.tdBufP.fill(1);this.tdBufPL.fill(1);this.tdBufPR.fill(1);this.dcOutL=this.dcOutR=0;this.vnAirL=this.vnAirR=this.rearLp=this.rearLpR=this.domeLpL=this.domeLpR=this.domeElevLoL=this.domeElevLoR=this.domeElevTopL=this.domeElevTopR=this.xtcLp=this.xtcLpR=this.xtcLoLp=this.xtcLoLpR=this.xtcSplitLp=this.xtcPresHp1=this.xtcPresHp2=this.xtcPresAir1=this.xtcPresAir2=this.xfLpL=this.xfLpR=this.xfMidLpL=this.xfMidLpR=this.erAirLpL=this.erAirLpR=0;this.grainEnv=this.grainMidEnv=this.orchGrainEnv=this.orchSideEnv=this.orchComplex=this.sbMusicScore=this.stageBloom=this.cinemaPunchEnv=this.cpSigEnv=this.mAttFL=this.mAttSL=this.mAttEnvL=this.mAttFR=this.mAttSR=this.mAttEnvR=this.subFundEnv=this.midBassEnv=this.excEnv=this.excOutEnv=this.excLpL=this.excLpR=this.fatFastEnv=this.fatSlowEnv=this.fatShieldSm=this.fatHpFastEnv=this.fatHpSlowEnv=this.fatHpShieldSm=this.deessEnvL=this.deessEnvR=this.deessDuckL=this.deessDuckR=this.biteEnv=this.biteMidEnv=this.biteMidEnvL=this.biteMidEnvR=this.biteCutSm=this.fatDose=this.midEarlyLpL=this.midEarlyLpR=this.fdnAirLp=0;this.pureRiserVeto=1;this.lastRiserVeto=1;this.fdnPreBuf.fill(0);this.fdnPreW=0;this.fdnBuf4.fill(0);this.fdnBuf5.fill(0);this.fdnBuf6.fill(0);this.fdnBuf7.fill(0);this.subPreP=this.subLowP=this.subPeakHist=this.subLowPeakHist=this.subLullRed=0;this.vocRichSm=0;this.hMotion=this.hDepth=this.hImpact=0;this.hRelSm=1;this.harmBackoff=1;this._resetStreamProfiler(true);this._resetNeuralStem4();this.fdnLp0=this.fdnLp1=this.fdnLp2=this.fdnLp3=this.fdnLp4=this.fdnLp5=this.fdnLp6=this.fdnLp7=0;this.fdnDiffX1=this.fdnDiffY1=0;this.thiranS.fill(0);this.pLpL=this.pEnvFL=this.pEnvSL=this.pAttL=this.pLpR=this.pEnvFR=this.pEnvSR=this.pAttR=0;this.apB1X=this.apB1Y=this.apB2X=this.apB2Y=this.apTVX=this.apTVY=0;this.limLo=this.limHi=this.limFin=1;this.shareLo=this.shareHi=1;}outL.fill(0);outR.fill(0);return true;}}else{this.idleSamples=0;if(this.idleCleared){this.idleCleared=false;this.wakeFadeArm=true;this.wakeFadeRem=this.wakeFadeLen;this.wakeTrSamples=this.wakeTrLen;this.tdS=Math.max(this.tdS,.018);this.tdB=Math.max(this.tdB,.025);this.tdM=Math.max(this.tdM,.018);this.tdF=Math.max(this.tdF,.018);this.pS=Math.max(this.pS,.018);this.pEnvSL=Math.max(this.pEnvSL,.014);this.pEnvSR=Math.max(this.pEnvSR,.014);this.bS=Math.max(this.bS,.018);this.bM=Math.max(this.bM,.018);this.hfEnvS=Math.max(this.hfEnvS,.018);this.tdA=0;this.pAtt=0;this.pAttL=0;this.pAttR=0;this.bAtt=0;this.subPreP=this.subLowP=this.subPeakHist=this.subLowPeakHist=this.subLullRed=0;this.hMotion=this.hDepth=this.hImpact=0;this.hRelSm=1;this._resetStreamProfiler(true);this.inPwrSlow=Math.max(this.inPwrSlow,1e-4);}}
const ctrl=inputs[1],hasCtrl=!!(ctrl&&ctrl.length>=5&&ctrl[0]&&ctrl[1]&&ctrl[2]&&ctrl[3]&&ctrl[4]&&ctrl[0].length>=n);
const cDepth=hasCtrl?ctrl[0]:null,cMusic=hasCtrl?ctrl[1]:null,cVoiceG=hasCtrl?ctrl[2]:null,cLat=hasCtrl?ctrl[3]:null,cShot=hasCtrl?ctrl[4]:null;
const cCut=(hasCtrl&&ctrl.length>=6&&ctrl[5]&&ctrl[5].length>=n)?ctrl[5]:null;
const T=this.tuning,prof=TraverseeImmersionWorklet.PROFILES[this.calMode&3];this.prof=prof;
const aPar=this.aPar,aCtrl=this.aCtrl,aCtrlCut=this.aCtrlCut,vfNM=this.vfNM,vfH=this.vfH;
const tdBuf=this.tdBuf,tdBufP=this.tdBufP,tdBufPL=this.tdBufPL,tdBufPR=this.tdBufPR,tdMask=this.tdMask,tdOff=this.tdOff;
const isNextP=prof.isNext,isV66P=prof.isV66;
const bassProfile=this.heritage?TraverseeImmersionWorklet.PROFILES[0]:prof;
const kw1=this.kw1,kw2=this.kw2,kwS=this.kwS;
const aPkAtk=this.aPkAtk,aPkRel=this.aPkRel,aPwrSlow=this.aPwrSlow;
const vnTapCount=(isV66P||this.heritage)?16:(this.cpuQualityTier===0?8:(this.cpuQualityTier===1?12:16));
const vnTierScale=vnTapCount===8?1.212678:vnTapCount===12?1.069045:1;
let blkInKw=0,blkOutKw=0;
for(let i=0;i<n;i++){
this.immS+=aPar*(pImm-this.immS);this.voiceS+=aPar*(pVoice-this.voiceS);this.bloomS+=aPar*(pBloom-this.bloomS);this.reflS+=aPar*(pRefl-this.reflS);this.subS+=aPar*(pSub-this.subS);
this.spkMix+=aPar*(pSpk-this.spkMix);this.d20Mix+=aPar*(pD20-this.d20Mix);this.volS+=aPar*(pVol-this.volS);this.nightS+=aPar*((this.nightMode?1:0)-this.nightS);
this.wFan+=aPar*(tFan-this.wFan);this.wAct+=aPar*(tAct-this.wAct);this.wEmo+=aPar*(tEmo-this.wEmo);this.wVoi+=aPar*(tVoi-this.wVoi);this.wCon+=aPar*(tCon-this.wCon);
const sumA=Math.min(1,this.immS)+this.voiceS+this.bloomS+this.reflS+this.subS;
this.activeDrive=sumA<.25?4*sumA:1;
if(cCut&&cCut[i]>.5){
this.cutRelSamples=this.cutRelLen;this.cutPend=true;
if(pSpk&&this.cutHops===0){this.cutHops=this.cutWindow;this.cutAfter=0;this.cutBefore=this.eSwS;}
}
const aPos=this.cutRelSamples>0?aCtrlCut:aCtrl;
if(this.cutRelSamples>0)this.cutRelSamples--;
if(hasCtrl){this.ctrlDepth+=aPos*(cDepth[i]-this.ctrlDepth);this.ctrlMusic+=aCtrl*(cMusic[i]-this.ctrlMusic);this.ctrlVoiceG+=aPos*(cVoiceG[i]-this.ctrlVoiceG);this.ctrlLat+=aPos*(cLat[i]-this.ctrlLat);this.ctrlShot+=aPos*(cShot[i]-this.ctrlShot);}
else if(this.ctrlDepth||this.ctrlMusic||this.ctrlVoiceG||this.ctrlLat||this.ctrlShot){this.ctrlDepth*=.999;this.ctrlMusic*=.999;this.ctrlVoiceG*=.999;this.ctrlLat*=.999;this.ctrlShot*=.999;}
this.gVelvet+=aPar*(this.tVelvet-this.gVelvet);this.gRear+=aPar*(this.tRear-this.gRear);this.gDome+=aPar*(this.tDome-this.gDome);this.gXtc+=aPar*(this.tXtc-this.gXtc);this.gTriode+=aPar*(this.tTriode-this.gTriode);
this.gHarmBass+=aPar*(this.tHarmBass-this.gHarmBass);this.gBassBody+=aPar*(this.tBassBody-this.gBassBody);this.gBassPunch+=aPar*(this.tBassPunch-this.gBassPunch);this.gVocLowChest+=aPar*(this.tVocLowChest-this.gVocLowChest);
this.gHpSub+=aPar*(this.tHpSub-this.gHpSub);this.gXfeed+=aPar*(this.tXfeed-this.gXfeed);this.velPole+=aPar*(this.tVelPole-this.velPole);
const lR=inL[i],rR=inR[i],l=lR===lR&&lR>-32&&lR<32?lR:lR>32?32:lR<-32?-32:0,r=rR===rR&&rR>-32&&rR<32?rR:rR>32?32:rR<-32?-32:0;
const inAbs=Math.max(l<0?-l:l,r<0?-r:r),inPwr=.5*(l*l+r*r);
if(inPwr<2.5e-6&&this.inPwrSlow<2.5e-6){this.wasDeepSilence=true;}
else if(this.wasDeepSilence&&inAbs>.018){this.wasDeepSilence=false;this.wakeTrSamples=this.wakeTrLen;this.tdS=Math.max(this.tdS,.018);this.tdB=Math.max(this.tdB,.025);this.tdM=Math.max(this.tdM,.018);this.tdF=Math.max(this.tdF,.018);this.pS=Math.max(this.pS,.018);this.pEnvSL=Math.max(this.pEnvSL,.014);this.pEnvSR=Math.max(this.pEnvSR,.014);this.bS=Math.max(this.bS,.018);this.bM=Math.max(this.bM,.018);this.hfEnvS=Math.max(this.hfEnvS,.018);this.tdA=0;this.pAtt=0;this.pAttL=0;this.pAttR=0;this.bAtt=0;this.subPreP=this.subLowP=this.subPeakHist=this.subLowPeakHist=this.subLullRed=0;this.inPwrSlow=Math.max(this.inPwrSlow,inPwr);}
if(isNextP){this.subPreP+=this.aSubP*(inPwr-this.subPreP);const phDk=this.subPeakHist*this.subPeakDk;this.subPeakHist=this.subPreP>phDk?this.subPreP:phDk;}
const wakeTrGuard=this.wakeTrSamples>0?(1-this.wakeTrSamples/this.wakeTrLen):1;
if(this.wakeTrSamples>0)this.wakeTrSamples--;
this.inPkFast+=(inAbs>this.inPkFast?aPkAtk:aPkRel)*(inAbs-this.inPkFast);
this.inPwrSlow+=aPwrSlow*(inPwr-this.inPwrSlow);
{const uL=kw1[0]*l+kw1[1]*kwS[0]+kw1[2]*kwS[1]-kw1[3]*kwS[2]-kw1[4]*kwS[3];kwS[1]=kwS[0];kwS[0]=l;kwS[3]=kwS[2];kwS[2]=uL;
const vL=kw2[0]*uL+kw2[1]*kwS[4]+kw2[2]*kwS[5]-kw2[3]*kwS[6]-kw2[4]*kwS[7];kwS[5]=kwS[4];kwS[4]=uL;kwS[7]=kwS[6];kwS[6]=vL;
const uR=kw1[0]*r+kw1[1]*kwS[8]+kw1[2]*kwS[9]-kw1[3]*kwS[10]-kw1[4]*kwS[11];kwS[9]=kwS[8];kwS[8]=r;kwS[11]=kwS[10];kwS[10]=uR;
const vR=kw2[0]*uR+kw2[1]*kwS[12]+kw2[2]*kwS[13]-kw2[3]*kwS[14]-kw2[4]*kwS[15];kwS[13]=kwS[12];kwS[12]=uR;kwS[15]=kwS[14];kwS[14]=vR;
blkInKw+=vL*vL+vR*vR;}
const moIn=.5*(l+r);
{const px=this.bq(2,this.bq(1,this.bq(0,moIn)));if(++this.ptPh>=this.ptDec){this.ptPh=0;this.ptBuf[this.ptWr]=px;this.ptWr=(this.ptWr+1)&1023;if(++this.ptCnt>=this.ptHop){this.ptCnt=0;this.ptFrame();}}}
// STAGE A : Anticipateur d'impacts Anti-Riser & percussions
this._updateImpactDetectors(l,r,moIn,wakeTrGuard,isNextP,prof,T);
tdBuf[this.tdW]=this._gPre;tdBufP[this.tdW]=this._gPercPre;tdBufPL[this.tdW]=this._gPercPreL;tdBufPR[this.tdW]=this._gPercPreR;
const tdIdx=(this.tdW-tdOff)&tdMask;const gTd=tdBuf[tdIdx],gPerc=tdBufP[tdIdx],gPercL=isNextP?tdBufPL[tdIdx]:gPerc,gPercR=isNextP?tdBufPR[tdIdx]:gPerc;this.tdW=(this.tdW+1)&tdMask;
// 1) STFT 3-Flux Orthogonale (capture refAlignL/R à latence exacte vfN)
const refAlignL=this.inL[this.inW],refAlignR=this.inR[this.inW];
this.inL[this.inW]=l;this.inR[this.inW]=r;this.inW=(this.inW+1)&vfNM;
const yL=this.accL[this.hopCnt],yR=this.accR[this.hopCnt],auxS=this.accS[this.hopCnt],auxW=this.accW[this.hopCnt];
if(++this.hopCnt>=vfH){this.hopCnt=0;this.stftHop();}
// 2) CROSSOVER LINKWITZ-RILEY 4E ORDRE (210 Hz)
const lowL0=this.bq(4,this.bq(3,yL)),lowR0=this.bq(6,this.bq(5,yR));
const hiL0=this.bq(8,this.bq(7,yL)),hiR0=this.bq(10,this.bq(9,yR));
const spkMix=this.spkMix,hpMix=1-spkMix,spkNextP=isNextP&&spkMix>.5;
const v5Web=this.heritage||(this.useStreamAdapt&&this.calMode===2);
// 3) STAGE B : Bus Grave (< 210 Hz)
this._processSubBassBus(lowL0,lowR0,gTd,spkMix,hpMix,isNextP&&!this.heritage,spkNextP&&!this.heritage,wakeTrGuard,bassProfile,T,v5Web);
const outTrim=1-(this.heritage?.16:prof.outTrimDrop)*this.activeDrive;
const fBoost=.06*Math.max(this.bAtt,this.tdA);
const fCeil=isNextP?T.limiter.tpCeilNextLin:((this.d20Mix>.5?.85:.88)+fBoost);
const fKnee=prof.fKneeNext?.8740:((this.d20Mix>.5?.82:.85)+fBoost),fHead=prof.fKneeNext?.006:.032;
// 4) STAGE C : Bus Voix & Scène (> 210 Hz)
this._processSpatialBus(auxS,auxW,hiL0,hiR0,this._loL,this._loR,gTd,gPerc,gPercL,gPercR,spkMix,hpMix,isNextP&&!this.heritage,isV66P||this.heritage,spkNextP&&!this.heritage,outTrim,fCeil,vnTapCount,vnTierScale,T,v5Web);
// 5) STAGE D : Sommation, EQ, Garde Excursion/Fatigue, Limiteur TP 4x & K-weighting
blkOutKw+=this._processOutputAndLimiter(this._loL,this._loR,this._hiL,this._hiR,refAlignL,refAlignR,isNextP,spkNextP,sumA,outTrim,fCeil,fKnee,fHead,T,v5Web);
const finL=this._finL,finR=this._finR;
outL[i]=finL;outR[i]=finR;
const outAbs=Math.max(finL<0?-finL:finL,finR<0?-finR:finR),outPwr=.5*(finL*finL+finR*finR);
this.outPkFast+=(outAbs>this.outPkFast?aPkAtk:aPkRel)*(outAbs-this.outPkFast);
this.outPwrSlow+=aPwrSlow*(outPwr-this.outPwrSlow);
const tw=this.tpHistW;
this.tpHistL[tw]=finL;this.tpHistR[tw]=finR;
const tpInst=Math.max(outAbs,this._evalTp4x(this.tpHistL,tw),this._evalTp4x(this.tpHistR,tw));
this.tpHistW=(tw+1)&7;
if(tpInst>this.tpMax)this.tpMax=tpInst;
this.corrSumLR+=finL*finR;this.corrSumLL+=finL*finL;this.corrSumRR+=finR*finR;
const mS=.5*(finL+finR),sS=.5*(finL-finR);
this.corrSumMid+=mS*mS;this.corrSumSide+=sS*sS;
}
this.inCrestLin=Math.min(8,Math.max(1,this.inPkFast/Math.sqrt(this.inPwrSlow+1e-12)));
this.inCrestDb=8.685889638*Math.log(this.inCrestLin);
this.outCrestLin=Math.min(8,Math.max(1,this.outPkFast/Math.sqrt(this.outPwrSlow+1e-12)));
this.outCrestDb=8.685889638*Math.log(this.outCrestLin);
// [LOOP 6] Intégration énergétique K-pondérée BS.1770-4 par mode A/B (anti-pompage, compensation vocale & spatiale)
{const mIdx=this.calMode&3,inMeanRaw=blkInKw/n;
this.abInKwRing[this.abInKwW]=inMeanRaw;
const delayBlks=isNextP?Math.min(15,Math.max(1,Math.round((this.vfN+this.laLen)/n))):0;
const inMean=isNextP?this.abInKwRing[(this.abInKwW-delayBlks)&15]:inMeanRaw;
this.abInKwW=(this.abInKwW+1)&15;
const vMan=(this.calVoiceBody>1.0)?T.abMatch.vManWeight*(this.calVoiceBody-1.0)*Math.max(this.vocStrictGate||0,(isNextP?this.scDlg:this.dlgConf)*.65):0;
const saAbOn=this.heritage||(this.useStreamAdapt&&mIdx===2);
const sfVComp=saAbOn?0.14*this.sfVoiceLift*Math.max(this.dlgConf||0,this.dlgFast||0):0;
const vAuto=(this.heritage?.20:prof.vAutoWeight)*Math.max(this.vocStrictGate||0,isNextP&&!this.heritage?0:this.dlgConf*.75)+sfVComp;
const spComp=prof.spCompActive&&!this.heritage?T.abMatch.spCompWeight*Math.max(this.scMusic,this.scAction,this.emoBloom*.85)*Math.min(1,this.immS):0;
const vBoostComp=1/(1+vMan+vAuto+spComp);
const outMean=(blkOutKw/n)*vBoostComp;
const lInDb=-0.691+4.342944819*Math.log(inMean+1e-12);
const lOutDb=-0.691+4.342944819*Math.log((blkOutKw/n)*this.abGainLin*this.abGainLin+1e-12);
this.lufsIn+=.08*(Math.max(-70,lInDb)-this.lufsIn);
this.lufsOut+=.08*(Math.max(-70,lOutDb)-this.lufsOut);
if(isNextP&&lookId!==this.abPrevLookId){this.abPrevLookId=lookId;this.abSettleBlk=Math.max(2,Math.round(.06*this.fs/128));}
if(this.abSettleBlk>0){this.abSettleBlk--;}
else if(!this.abLock&&(lookId===0||isNextP)&&lInDb>Math.max(isNextP?-40:-48,this.lufsIn-10)&&this.activeDrive>.5){
const extPwr=Math.pow(10,this.abExtDb*0.1);
const outMeanExt=outMean*extPwr;
const aSlow=1-Math.exp(-n/((saAbOn?10.0:(isNextP?6.5:4.5))*this.fs));
if(lookId===0){
const cnt=++this.abModeInit[mIdx];
const aAdapt=Math.max(aSlow,1/(cnt+(isNextP?44:42)));
this.abInPwrM[mIdx]+=aAdapt*(inMean-this.abInPwrM[mIdx]);
this.abOutPwrM[mIdx]+=aAdapt*(outMeanExt-this.abOutPwrM[mIdx]);
const intDelta=4.342944819*Math.log((this.abOutPwrM[mIdx]+1e-12)/(this.abInPwrM[mIdx]+1e-12));
this.abModeDelta[mIdx]=Math.max(-5.5,Math.min(6.5,intDelta));
this.abLastDelta=this.abModeDelta[mIdx];
}else{
const lSlot=(mIdx===2?0:6)+lookId;
const cnt=++this.abLookInit[lSlot];
const aAdapt=Math.max(aSlow,1/(cnt+(saAbOn?64:24)));
this.abLookInPwr[lSlot]+=aAdapt*(inMean-this.abLookInPwr[lSlot]);
this.abLookOutPwr[lSlot]+=aAdapt*(outMeanExt-this.abLookOutPwr[lSlot]);
const intDelta=4.342944819*Math.log((this.abLookOutPwr[lSlot]+1e-12)/(this.abLookInPwr[lSlot]+1e-12));
this.abLookDelta[lSlot]=Math.max(-5.5,Math.min(8.5,intDelta));
this.abLastDelta=this.abLookDelta[lSlot];
}
}
const activeDelta=(isNextP&&lookId>0)?this.abLookDelta[(mIdx===2?0:6)+lookId]:this.abModeDelta[mIdx];
const lookTgtDb=(isNextP&&lookId>0)?T.abMatch.lookTargetDb[lookId]:0;
const sfMacroEff=((this.heritage||(this.useStreamAdapt&&mIdx===2))&&this.abMatch&&!this.abLock)?this.sfMacroGainDb:0;
const minAbDb=isNextP?T.abMatch.minDbNext:T.abMatch.minDb;
const rawComp=this.abMatch?(this.abLock?this.abLockedDb:Math.max(minAbDb,Math.min(T.abMatch.maxDb,lookTgtDb+sfMacroEff-activeDelta))):0;
this.abGainDb=rawComp*this.activeDrive;
this.abGainTgt=Math.pow(10,this.abGainDb/20);}
this.diagCount+=n;
const diagPeriod=this.hudOpen?(this.fs>>2):this.fs;
if(this.diagCount>=diagPeriod){
 this.truePeakDb=this.tpMax>1e-6?Math.round(86.85889638*Math.log(this.tpMax))/10:-96;
 this.correlation=Math.round(100*Math.max(-1,Math.min(1,this.corrSumLR/Math.sqrt(this.corrSumLL*this.corrSumRR+1e-18))))/100;
 this.stereoWidth=Math.round(100*Math.sqrt(this.corrSumSide/(this.corrSumMid+this.corrSumSide+1e-18)))/100;
 if(this.port&&this.port.postMessage)this.port.postMessage({
  crest:this.crestAvg,unsq:this.cUnsq,
  inCrestDb:Math.round(this.inCrestDb*10)/10,
  outCrestDb:Math.round(this.outCrestDb*10)/10,
  lufsIn:Math.round(this.lufsIn*10)/10,
  lufsOut:Math.round(this.lufsOut*10)/10,
  truePeakDb:this.truePeakDb,
  correlation:this.correlation,
  stereoWidth:this.stereoWidth,
  gainShareMin:Math.round(this.shareMinHi*100),
  speakerChanges:this.speakerCount,
  finalLimitFraction:this.finalLimitSamples/this.diagCount,
  emotion:this.emoBloom,
  scene:this.scName,
  dome:Math.round(this.elevScore*100),
  xtcUs:Math.round(this.xtcTauUs),
  dolbySync:(isNextP&&this.d20Mix>.5)?1:0,
  calMode:this.calMode,
  abGainDb:Math.round(this.abGainDb*10)/10,
  abDeltaDb:Math.round(this.abModeDelta[this.calMode&3]*10)/10,
  abMatch:this.abMatch?(this.abLock?2:1):0,
  s8uCal:this.s8uMix>.2?1:0,
  sfGainDb:Math.round(this.sfMacroGainDb*10)/10,
  sfVoice:Math.round(this.sfVoiceLift*100),
  sfHarsh:Math.round(this.sfHarshAssist*100),
  sfWidth:Math.round(this.sfWidthBoost*100),
  sfDyn:Math.round(this.sfDynLift*100),
  stemVoice:Math.round(this.stemVoice*100),
  stemSfx:Math.round(this.stemSfx*100),
  stemMusic:Math.round(this.stemMusic*100),
  stemAmb:Math.round(this.stemAmb*100)
 });
 this.diagCount=0;
 this.finalLimitSamples=0;
 this.tpMax*=.5;
 this.shareMinHi=1;
 this.corrSumLR=0;this.corrSumLL=1e-12;this.corrSumRR=1e-12;this.corrSumMid=1e-12;this.corrSumSide=0;
}
return true;
}
}
registerProcessor("traversee-immersion", TraverseeImmersionWorklet);

`;
