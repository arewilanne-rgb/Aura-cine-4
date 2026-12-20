const fs=require('node:fs'),assert=require('node:assert/strict'),path=require('node:path');
const asset=name=>fs.readFileSync(path.join(__dirname,'../app/src/main/assets/aura',name),'utf8');
assert.match(asset('05-hud-and-shield.js'),/makeProcessor\("traversee-immersion", \{ processorOptions:\{heritage:true\}/);
const code=asset('03-worklet-immersion.js').split('registerProcessor("traversee-immersion"')[0];
class Stub{constructor(){this.port={postMessage(){}}}}
for(const rate of [44100,48000,96000]){
 const DSP=Function('sampleRate','AudioWorkletProcessor',code+';return TraverseeImmersionWorklet')(rate,Stub);
 for(const [mode,spk] of [['v66',1],['current',1],['custom',1],['next',0],['next',1]]){
  const pair=[false,true].map(heritage=>new DSP({processorOptions:{heritage}}));
  const active=mode==='next'&&spk===1;
  for(const w of pair)w.port.onmessage({data:{cal:{mode,voiceBody:1,sighDetail:1,planeSep:1,ambClarity:1,subImpact:1},dist:.55,landscape:true,s8uCal:true}});
  const block=()=>new Float32Array(128),ctrl=Array.from({length:6},block);
  const a=block(),b=block(),outs=pair.map(()=>[block(),block()]);
  let diff=0,peak=0,motion=0;
  for(let j=0;j<Math.ceil(rate*.65/128);j++){
   ctrl[3].fill(j<80?-.55:.6);ctrl[5].fill(j===80?1:0);
   for(let i=0;i<128;i++){
    const t=(128*j+i)/rate,x=.32*Math.sin(4400*t)+.64*Math.sin(415*t)*Math.exp(-20*(t%.18));
    a[i]=x*(j<80?.94:.23);b[i]=x*(j<80?.25:.92);
   }
   pair.forEach((w,k)=>w.process([[a,b],ctrl],[outs[k]],{speakerMode:[spk],dolby20:[1]}));
   for(let c=0;c<2;c++)for(let i=0;i<128;i++){
    diff=Math.max(diff,Math.abs(outs[1][c][i]-outs[0][c][i]));
    peak=Math.max(peak,Math.abs(outs[1][c][i]));
   }
   motion=Math.max(motion,pair[1].hMotion);
  }
  assert.equal(pair[1].heritage,active);assert(peak>0&&peak<=1);
  if(active){assert(diff>1e-4&&motion>0);assert.equal(pair[1].nextVoiceSpkMix,0)}
  else assert.equal(diff,0);
  console.log(rate,mode,spk,{peak,diff,motion});
 }
}
