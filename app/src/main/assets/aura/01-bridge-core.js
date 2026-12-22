/* Ciné HiFi. Trained audiovisual confidence gate and conservative spatial correction. */
(function (root) {
  "use strict";
  const model = {"mean":[0.9975603,0.0026859,0.0283564,0.0726265,0.921372,0.3932585,0.9887424,0.5659886,0.2345663,0.0724863],"std":[0.0204011,0.023177,0.0132509,0.0221149,0.141765,0.2897664,0.0217484,0.1160328,0.0985058,0.0298745],"weights":[[0.1455708,0.1973043,0.2494601,-0.4469674,0.6919281,-0.1849895,0.4797353,0.3071532,-0.989566,0.3114522],[-0.7042029,0.5238631,-0.0336113,-0.3186062,0.9948745,-0.394886,-2.7379695,-0.3452463,1.2033786,0.2913754],[-0.8942025,0.8335641,-0.9426934,-0.0081317,0.0123053,0.2015359,-0.3144773,0.9911667,1.3040252,-1.2121909],[-0.2202714,-0.3501211,0.6138771,-1.1011583,0.6925035,1.6147833,-0.9556269,-0.5684059,1.4747933,0.6742209],[-0.593341,0.5993818,-0.1174876,0.2153981,-0.1511515,0.0677142,-0.0515035,-0.0388837,0.3202437,0.0351624],[-0.5881519,0.6886062,-1.5981809,-0.2491991,0.3669571,0.8609667,0.5367653,-0.5075731,0.5919827,1.2924786],[-0.3445039,-0.2857785,-0.3312421,-0.0155186,0.3437292,1.4537204,-0.3557345,-0.1562657,-1.2608703,0.5839556],[0.2406863,0.2321193,-0.1382549,0.4433201,-0.0546706,-1.4701752,-1.0381927,0.083284,0.4542452,-0.6271884],[0.0144911,0.1162929,0.4541377,0.1646183,-0.0358493,-1.7903341,-0.5311787,0.1863258,0.5505214,0.5937328],[0.2223596,-0.5109908,0.7891314,0.2173306,-0.3020877,-0.0396724,1.1104126,-0.3194982,-0.0258915,-0.0700684],[0.2747239,-0.1268531,0.6480218,-0.3167728,-0.4754627,-0.2098029,0.2879738,-0.1874418,-0.882189,-1.5148577],[0.0667698,0.0063105,-0.2300396,0.3618821,0.0185839,-1.7300882,-0.6117716,-0.4817465,-0.3818903,0.2921938]],"bias":[0.9270158,-0.7639625,-0.3450833,-0.9076001,-0.7084224,-0.6888198,1.0987971,-0.815762,-1.2725933,-0.0843729,-0.143091,-1.173804],"readout":[-1.7376573,1.6219062,1.7791277,-1.347643,0.7341438,-1.5725113,2.2694857,-1.7781062,-1.4772696,1.354084,1.0435835,-1.1888561],"offset":-0.2960896377479204,"threshold":0.95};
  const width = 96, height = 54, cellsX = 8, cellsY = 6;
  const limit = (x, a, b) => Math.min(b, Math.max(a, x));

  function confidence(features) {
    const scaled = features.map((x, i) => (x - model.mean[i]) / model.std[i]);
    let score = model.offset;
    for (let i = 0; i < model.weights.length; i++) {
      let sum = model.bias[i];
      for (let j = 0; j < scaled.length; j++) sum += model.weights[i][j] * scaled[j];
      score += model.readout[i] * Math.tanh(sum);
    }
    return 1 / (1 + Math.exp(-score));
  }

  // Estimate dominant translation over the whole sampled image. Winsorizing
  // the differences prevents a single moving object from moving the reference.
  function align(previous, frame) {
    let best = Infinity, dx = 0, dy = 0;
    function evaluate(xOffset, yOffset) {
      let error = 0;
      for (let y = 9; y < height - 9; y += 3) {
        const row = y * width, oldRow = (y - yOffset) * width;
        for (let x = 12; x < width - 12; x += 3) {
          error += Math.min(44, Math.abs(frame[row + x] - previous[oldRow + x - xOffset]));
        }
        // Every term is nonnegative. Once this candidate cannot win, the
        // remaining rows cannot affect the result or its tie-breaking.
        if (error >= best) return;
      }
      if (error < best) { best = error; dx = xOffset; dy = yOffset; }
    }
    evaluate(0, 0);
    if (best !== 0) {
      for (let y = -6; y <= 6; y += 3) for (let x = -9; x <= 9; x += 3) {
        if (x || y) evaluate(x, y);
      }
      const coarseX = dx, coarseY = dy;
      for (let y = coarseY - 1; y <= coarseY + 1; y++) for (let x = coarseX - 1; x <= coarseX + 1; x++) {
        if (x !== coarseX || y !== coarseY) evaluate(x, y);
      }
    }
    return { dx, dy, error: best / 288 };
  }

  // Consult both edge strips when the full-frame estimate reports camera
  // motion. A subject in the middle of the image cannot vote in this check.
  function verifyTranslation(previous, frame, initial) {
    const estimate = (from,to) => {
      let dx=0,dy=0,best=Infinity,second=Infinity;
      const score = (u,v) => {
        let e=0;
        for (let y=9;y<45;y+=6) for (let x=from;x<=to;x+=3)
          e+=Math.min(44,Math.abs(frame[y*width+x]-previous[(y-v)*width+x-u]));
        return e;
      };
      const check = (u,v) => {
        const error=score(u,v);
        if (error < best) { second=best;best=error;dx=u;dy=v; }
        else if (error < second) second=error;
      };
      check(0,0);
      for (let v=-6;v<=6;v+=3) for (let u=-9;u<=9;u+=3) {
        if (u || v) check(u,v);
      }
      const coarseX=dx,coarseY=dy;
      for (let v=coarseY-1;v<=coarseY+1;v++) for (let u=coarseX-1;u<=coarseX+1;u++) {
        if (u!==coarseX || v!==coarseY) check(u,v);
      }
      return {dx,dy,error:best/42,margin:(second-best)/42,old:score(initial.dx,initial.dy)/42};
    };
    const left=estimate(12,30), right=estimate(67,85);
    if (left.dx!==right.dx || left.dy!==right.dy || Math.min(left.margin,right.margin)<.55 ||
        Math.max(left.error,right.error)>7 ||
        Math.min(left.old-left.error,right.old-right.error)<2.8) return initial;
    return {dx:left.dx,dy:left.dy,error:initial.error};
  }

  // Compare textured patches on a sparse grid. The same measurements test
  // whether the candidate moves differently from the surrounding image.
  function relativeMotion(previous, frame, candidates, camera, focus) {
    const points = [];
    function error(ax, ay, bx, by, ceiling = Infinity) {
      let sum = 0;
      for (let y = -2; y <= 2; y++) {
        for (let x = -2; x <= 2; x++) {
          sum += Math.abs(previous[(ay+y)*width+ax+x]-frame[(by+y)*width+bx+x]);
        }
        if (sum > ceiling) break;
      }
      return sum;
    }
    for (let y=9; y<=44; y+=5) for (let x=12; x<=83; x+=6) {
      // Retain background anchors in all sectors. On the reduced profiles, spend
      // the remaining patch comparisons near a current or predicted source.
      if (focus && ((x+y)%4 !== 0) && !focus.some(zone =>
        Math.abs((x-48)/48-zone.x) < zone.rx+.18 && Math.abs((y-27)/27-zone.y) < zone.ry+.20)) continue;
      const center = previous[y*width+x];
      const texture = Math.abs(previous[y*width+x+2]-center)+Math.abs(previous[y*width+x-2]-center)+
        Math.abs(previous[(y+2)*width+x]-center)+Math.abs(previous[(y-2)*width+x]-center);
      if (texture < 46) continue;
      let best = 210, second = Infinity, bx = x, by = y;
      for (let dy=-3; dy<=3; dy++) for (let dx=-4; dx<=4; dx++) {
        const xx = x+camera.dx+dx, yy = y+camera.dy+dy;
        if (xx<2 || xx>93 || yy<2 || yy>51) continue;
        const cost = error(x,y,xx,yy,best+36);
        if (cost < best) { second=best; best=cost; bx=xx; by=yy; }
        else if (cost<second) second=cost;
      }
      if (best > 165 || second-best < 28) continue;
      let reciprocal = true;
      for (let dy=-2; dy<=2 && reciprocal; dy++) for (let dx=-2; dx<=2; dx++) {
        if (error(x+dx,y+dy,bx,by,best) < best) { reciprocal=false; break; }
      }
      if (reciprocal) points.push({x,y,dx:bx-x,dy:by-y});
    }
    let background = null, support = 0;
    for (const scale of [0,-.035,.035,-.07,.07,-.105,.105]) {
      for (let dy=camera.dy-1; dy<=camera.dy+1; dy++) for (let dx=camera.dx-1; dx<=camera.dx+1; dx++) {
        let score = 0;
        for (const p of points) {
          const residual = Math.abs(p.dx-dx-scale*(p.x-48))+Math.abs(p.dy-dy-scale*(p.y-27));
          score += Math.max(0,1-residual/2.4);
        }
        if (score>support) { support=score; background={dx,dy,scale}; }
      }
    }
    if (support < Math.max(11,points.length*.36)) return null;
    const {dx,dy,scale} = background;
    const residuals = points.map(p=>({...p,u:p.dx-dx-scale*(p.x-48),v:p.dy-dy-scale*(p.y-27)}));
    const backgroundSectors = new Set(residuals.filter(p=>Math.abs(p.u)+Math.abs(p.v)<1.6)
      .map(p=>Math.floor(p.x/32)+3*Number(p.y>=27)));
    if (backgroundSectors.size<4) return null;
    const sources = candidates.flatMap(candidate=>{
      const within = residuals.filter(p=>Math.abs((p.x+p.dx)/48-1-candidate.x)<=candidate.rx+.10 &&
        Math.abs((p.y+p.dy)/27-1-candidate.y)<=candidate.ry+.12);
      const moving = within.filter(p=>Math.hypot(p.u,p.v)>=1.6);
      let group = [];
      for (const anchor of moving) {
        const matches = moving.filter(p=>Math.abs(p.x-anchor.x)<=18 && Math.abs(p.y-anchor.y)<=14 &&
          Math.abs(p.u-anchor.u)+Math.abs(p.v-anchor.v)<=2);
        if (matches.length>group.length) group=matches;
      }
      const mean = (list, key) => list.reduce((sum,p)=>sum+p[key],0)/list.length;
      if (group.length>=4) {
        const x = mean(group,"x"), y = mean(group,"y");
        const u = mean(group,"u"), v = mean(group,"v");
        const spread = Math.max(...group.map(p=>Math.hypot(p.x-x,p.y-y)));
        const rivals = moving.filter(p=>Math.hypot(p.x-x,p.y-y)>spread+5 ||
          Math.abs(p.u-u)+Math.abs(p.v-v)>2.4);
        if (spread<=21 && rivals.length<=group.length*.9) {
          const rx = Math.max(6,...group.map(p=>Math.abs(p.x-x)+3))/48;
          const ry = Math.max(5,...group.map(p=>Math.abs(p.y-y)+3))/27;
          return [{...candidate,x:(x+mean(group,"dx"))/48-1,y:(y+mean(group,"dy"))/27-1,rx,ry,
            relativeX:u/48,relativeY:v/27, previousX:x/48-1,previousY:y/27-1,
            refined:true}];
        }
      }
      // A broad candidate whose measurable points move with the background
      // is a camera artifact. Keep the original path when evidence is sparse.
      if (within.length>=12 && moving.length<=within.length*.15 &&
          (Math.abs(scale)>=.035 || Math.abs(dx)+Math.abs(dy)>=1)) return [];
      return [candidate];
    });
    return {sources,scale};
  }

  function motion(previous, frame, scratch) {
    const keepCandidates = !!scratch;
    // 16.1 : un éclair (explosion, flash) décale toute l'image. On compare après avoir retiré
    // ce décalage moyen, sinon l'image est prise pour une coupe au moment même du choc.
    let flash = 0;
    if (scratch?.fine) {
      let sum = 0, count = 0;
      for (let i = 0; i < frame.length; i += 37) { sum += frame[i] - previous[i]; count++; }
      const bias = Math.round(sum / count);
      if (Math.abs(bias) >= 6) {
        const adjusted = scratch.adjusted || (scratch.adjusted = new Uint8Array(previous.length));
        for (let i = 0; i < previous.length; i++) adjusted[i] = Math.max(0, Math.min(255, previous[i] + bias));
        previous = adjusted;
        flash = bias;
      }
    }
    const result = motionCore(previous, frame, scratch, keepCandidates);
    if (flash) result.flash = flash;
    return result;
  }

  function motionCore(previous, frame, scratch, keepCandidates) {
    let camera = align(previous, frame);
    if (camera.error > 21) return { reset: "Coupe ou changement de plan" };
    if (keepCandidates && camera.error >= 6 && Math.abs(camera.dx)+Math.abs(camera.dy) >= 2)
      camera = verifyTranslation(previous,frame,camera);
    const weights = scratch ? scratch.weights : new Float32Array(cellsX * cellsY);
    const moments = scratch ? scratch.moments : new Float32Array(weights.length);
    const verticalMoments = scratch?.vertical;
    const regions = scratch?.regions;
    const squares = scratch?.fine ? scratch.squares : null, squaresY = scratch?.fine ? scratch.squaresY : null;
    if (scratch) {
      weights.fill(0); moments.fill(0); verticalMoments.fill(0); regions.fill(0);
      if (squares) { squares.fill(0); squaresY.fill(0); }
    }
    const threshold = Math.max(scratch?.threshold || 19, camera.error * 1.8);
    let hot = 0, eligible = 0;
    for (let y = 2; y < height - 2; y++) {
      const py = y - camera.dy;
      if (py < 0 || py >= height) continue;
      for (let x = 2; x < width - 2; x++) {
        const px = x - camera.dx;
        if (px < 0 || px >= width) continue;
        eligible++;
        const difference = Math.abs(frame[y * width + x] - previous[py * width + px]);
        if (difference < threshold) continue;
        if (regions) regions[(y >= 27 ? 3 : 0) + Math.floor(x / 32)]++;
        hot++;
        const cell = Math.floor(y / 9) * cellsX + Math.floor(x / 12);
        const weight = Math.min(1.5, difference / 44);
        weights[cell] += weight; moments[cell] += (x + .5) * weight;
        if (verticalMoments) verticalMoments[cell] += (y + .5) * weight;
        if (squares) { squares[cell] += (x + .5) * (x + .5) * weight; squaresY[cell] += (y + .5) * (y + .5) * weight; }
      }
    }
    const area = hot / Math.max(1, eligible);
    if (area > .27) return { reset: "Mouvement global ou montage rapide" };
    const clusters = [];
    let total = 0;
    for (let i = 0; i < weights.length; i++) {
      if (weights[i] < 4.5) continue;
      const stack = scratch ? scratch.stack : [];
      stack.push(i);
      let mass = 0, horizontal = 0, vertical = 0, minX = cellsX, maxX = 0, minY = cellsY, maxY = 0, xx = 0, yy = 0;
      while (stack.length) {
        const j = stack.pop(), weight = weights[j];
        if (weight < 4.5) continue;
        weights[j] = 0;
        mass += weight; horizontal += moments[j];
        if (squares) { xx += squares[j]; yy += squaresY[j]; }
        if (verticalMoments) {
          vertical += verticalMoments[j];
          const x = j % cellsX, y = Math.floor(j / cellsX);
          minX = Math.min(minX,x); maxX = Math.max(maxX,x);
          minY = Math.min(minY,y); maxY = Math.max(maxY,y);
        }
        if (j % cellsX > 0) stack.push(j - 1);
        if (j % cellsX < cellsX - 1) stack.push(j + 1);
        if (j >= cellsX) stack.push(j - cellsX);
        if (j < weights.length - cellsX) stack.push(j + cellsX);
      }
      total += mass;
      const cluster = { mass, x: 2 * horizontal / (mass * width) - 1, y: 2 * vertical / (mass * height) - 1, rx:(maxX-minX+1)/cellsX, ry:(maxY-minY+1)/cellsY };
      if (squares) {
        // Taille continue (écart type des pixels qui changent) au lieu de cases de 12 × 9 pixels.
        const mx = horizontal / mass, my = vertical / mass;
        const sx = Math.sqrt(Math.max(1, xx / mass - mx * mx)), sy = Math.sqrt(Math.max(1, yy / mass - my * my));
        cluster.spread = 3.46 * Math.sqrt((sx / width) * (sy / height));
      }
      clusters.push(cluster);
    }
    clusters.sort((a, b) => b.mass - a.mass);
    if (!clusters.length || area < .006 || clusters[0].mass < 13) return { reset: "Mouvement isolé introuvable" };
    if (keepCandidates) {
      const activeRegions = regions.reduce((sum, count) => sum + Number(count > 55), 0);
      const slowPan = activeRegions >= 5 && Math.abs(camera.dx) + Math.abs(camera.dy) >= 1 &&
        clusters[0].mass < .62 * total;
      const cameraLike = slowPan || (activeRegions >= 4 && Math.abs(camera.dx) + Math.abs(camera.dy) >= 2 &&
        clusters[0].mass < .74 * total);
      const candidates = clusters.filter(cluster => cluster.mass >= 13).slice(0,4);
      if (slowPan || candidates.some(candidate => candidate.rx >= .625 || candidate.ry >= .833) ||
          Math.abs(camera.dx)+Math.abs(camera.dy)>=2) {
        const refined = relativeMotion(previous,frame,candidates,camera,scratch.focus);
        if (refined) return {camera,area,cameraLike,candidates:refined.sources,cameraScale:refined.scale};
      }
      return {camera,area,cameraLike,candidates};
    }
    const primary = clusters[0], secondary = clusters[1];
    const ambiguity = secondary ? secondary.mass / primary.mass : 0;
    if (ambiguity > .46) return { reset: "Plusieurs mouvements possibles" };
    return { x: primary.x, ambiguity, area, prominence: primary.mass / total, camera };
  }

  function gain(audio, value) {
    const node = audio.createGain();
    node.gain.value = value;
    return node;
  }
  function audioPath(audio, input, output) {
    const split = audio.createChannelSplitter(2), correction = audio.createChannelMerger(2);
    const taps = [];
    input.connect(split);
    correction.connect(output);
    const block = 1024;
    const read = new Float32Array(block), right = new Float32Array(block);
    function createMeter(source, out = 0) {
      const meter = audio.createAnalyser();
      meter.fftSize = block;
      source.connect(meter, out);
      return meter;
    }
    const full = [createMeter(split, 0), createMeter(split, 1)];
    // Multiple passbands replace the single 198 Hz assumption of the laboratory scene.
    const bands = [200, 365, 620, 990].map(frequency => {
      const filters = [audio.createBiquadFilter(), audio.createBiquadFilter()];
      const sum = gain(audio, .5), left = gain(audio, 0), right = gain(audio, 0);
      filters.forEach((filter, channel) => {
        filter.type = "bandpass"; filter.frequency.value = frequency; filter.Q.value = 2.6;
        split.connect(filter, channel);
        filter.connect(sum);
      });
      sum.connect(left); sum.connect(right);
      left.connect(correction, 0, 0); right.connect(correction, 0, 1);
      const band = { frequency, filters, left: left.gain, right: right.gain,
        nodes: [sum,left,right], meters: filters.map(filter => createMeter(filter)), previousPan: 0, variance: .12 };
      taps.push(band);
      return band;
    });
    function readEnergy(meters) {
      meters[0].getFloatTimeDomainData(read); meters[1].getFloatTimeDomainData(right);
      let a = 0, b = 0, cross = 0;
      for (let i = 0; i < block; i++) {
        a += read[i] * read[i]; b += right[i] * right[i]; cross += read[i] * right[i];
      }
      return { a, b, cross };
    }
    function observe() {
      const total = readEnergy(full);
      return bands.map(band => {
        const {a,b,cross} = readEnergy(band.meters), l = Math.sqrt(a), r = Math.sqrt(b);
        const pan = (r - l) / (r + l + 1e-8);
        const delta = pan - band.previousPan;
        band.variance = .73 * band.variance + .27 * Math.abs(delta);
        band.previousPan = pan;
        return { band, pan, delta, power: (a+b)/block,
          purity: limit((a+b+2*cross)/(2*(total.a+total.b)+1e-8),0,1),
          coherence: limit(cross/(l*r+1e-8),-1,1) };
      });
    }
    function set(target, selected, amount, release = .075) {
      const now = audio.currentTime;
      for (const band of bands) {
        let l = 0, r = 0;
        if (selected && band === selected.band) {
          // The correction is antisymmetric. The mono sum and the original
          // center stay intact even if the estimate is imperfect.
          const draw = amount * limit(target - selected.pan, -1.12, 1.12);
          l = -draw; r = draw;
        }
        for (const [param, value] of [[band.left,l],[band.right,r]]) {
          param.cancelScheduledValues(now);
          param.setTargetAtTime(value, now, release);
        }
      }
    }
    function disconnect() {
      input.disconnect(split);
      split.disconnect(); correction.disconnect();
      for (const band of taps) for (const node of [...band.filters,...band.nodes]) node.disconnect();
    }
    return { observe, set, disconnect };
  }

  function create(audio, video, input, destination, label) {
    const canvas = document.createElement("canvas");
    canvas.width = width; canvas.height = height;
    const ctx = canvas.getContext("2d", {willReadFrequently:true});
    if (!ctx) throw Error("Images non accessibles");
    const framesSupported = typeof video.requestVideoFrameCallback === "function" &&
      typeof video.cancelVideoFrameCallback === "function";
    const path = audioPath(audio, input, destination);
    let prev = null, track = null, epoch = 0, stamp = -Infinity, idle = -Infinity;
    let matched = null, hits = 0, cooldown = 0, frameId = null, slow = 0;
    let stopped = false, destroyed = false, next = new Uint8Array(width * height), lastLabel = "";
    let visibilityListener, watcher;

    function status(message) { if (message !== lastLabel) { lastLabel = message; label(message); } }
    function neutral(message, reset = false) {
      path.set(0,null,0,.04);
      hits = 0; matched = null;
      if (reset) { prev = null; track = null; stamp = -Infinity; }
      status(message);
    }
    function schedule() {
      if (stopped || document.hidden || frameId !== null || video.paused || video.ended || video.seeking) return;
      frameId = framesSupported ? video.requestVideoFrameCallback(process) :
        requestAnimationFrame(time => process(time, { mediaTime:video.currentTime }));
    }
    function park(message) {
      if (frameId !== null) {
        if (framesSupported) video.cancelVideoFrameCallback(frameId);
        else cancelAnimationFrame(frameId);
      }
      frameId = null;
      neutral(message,true);
      idle = -Infinity;
    }
    function disable(message) {
      if (stopped) return;
      stopped = true;
      park(message);
      clearInterval(watcher);
      Object.entries(handlers).forEach(([event,handler]) => video.removeEventListener(event,handler));
      document.removeEventListener("visibilitychange",visibilityListener);
      // Keep the fade before releasing correction nodes from the shared audio graph.
      setTimeout(() => { if (!destroyed) { destroyed = true; path.disconnect(); } }, 230);
    }
    function sample(now, time) {
      const before = performance.now();
      ctx.drawImage(video,0,0,width,height);
      const rgba = ctx.getImageData(0,0,width,height).data;
      for (let i = 0; i < next.length; i++) next[i] = (54*rgba[i*4]+183*rgba[i*4+1]+19*rgba[i*4+2]) >> 8;
      const result = prev && motion(prev,next);
      const old = prev;
      prev = next; next = old || new Uint8Array(width * height);
      const observed = path.observe();
      if (performance.now() - before > 13) slow++;
      else slow = Math.max(0, slow - 1);
      if (slow >= 3) { disable("Suivi suspendu · charge vidéo"); return; }

      if (!result) return;
      if (result.reset) {
        const upper = result.reset === "Mouvement isolé introuvable";
        if (upper && track && track.hold && now < track.hold &&
            matched && Math.abs(track.x)>.78 && track.x*track.velocity>0) {
          const sound = observed.find(o=>o.band===matched);
          if (sound && sound.pan*track.x>.11 && sound.coherence>.83 && sound.purity>.50 && sound.power>.00015) {
            path.set(Math.sign(track.x)*.96,sound,.59*limit((track.hold-now)/235,0,1));
            status("Suivi · sortie du cadre");
            return;
          }
        }
        track = null;
        if (!upper) cooldown = now + 430;
        neutral(result.reset);
        return;
      }

      if (now < cooldown) { neutral("Reprise du plan · mix d’origine"); return; }
      const previous = track;
      const measured = previous ? result.x - previous.x - 2*result.camera.dx/width : 0;
      if (!previous || Math.abs(measured) > .45) {
        track = {x:result.x,velocity:0,history:0,hold:0};
        neutral("Recherche d’une trajectoire");
        return;
      }
      const velocity = .45 * previous.velocity + .55 * measured;
      const stable = Math.abs(velocity)>.032 && Math.abs(measured)>.015 && velocity*measured>0;
      track = { x:result.x, velocity, history:limit(previous.history+(stable?1:-1),0,5), hold:previous.hold };
      if (!stable || track.history < 3) { neutral("Trajectoire à confirmer"); return; }

      const target = limit(1.53*result.x,-.96,.96);
      let best = null, second = 0;
      for (const sound of observed) {
        if (sound.power<.00015 || Math.abs(sound.pan)<.12 || sound.coherence<.8 || sound.purity<.40) continue;
        if (Math.abs(result.x)>.29 && sound.pan*result.x<=0) continue;
        if (Math.abs(sound.delta)>.045 && sound.delta*velocity<0) continue;
        const agreement = .70*limit(result.x*sound.pan*5,-1,1)+.30*limit(sound.delta*Math.sign(velocity)*10,-1,1);
        const score = confidence([result.prominence,result.ambiguity,result.area,Math.abs(velocity),
          track.history/5,agreement,sound.coherence,sound.purity,Math.abs(sound.pan),sound.band.variance]);
        if (!best || score>best.score) { if (best) second=best.score; best={sound,score}; }
        else second=Math.max(second,score);
      }
      if (!best || best.score<model.threshold || second>model.threshold && best.score-second<.10) {
        neutral("Son mêlé ou position incertaine");
        return;
      }
      if (matched!==best.sound.band) { matched=best.sound.band; hits=0; path.set(0,null,0); }
      if (++hits < 2) { status("Correspondance à confirmer"); return; }
      path.set(target,best.sound,.52+.26*best.score);
      track.hold=now+295;
      status("Suivi · bruit localisé");
    }
    function process(now, meta) {
      frameId = null;
      if (stopped || document.hidden || video.paused || video.ended || video.seeking) return;
      if (video.mediaKeys) { disable("Suivi indisponible · vidéo protégée"); return; }
      schedule();
      if (video.readyState < 2) { neutral("Lecture en attente",true); return; }
      idle = now;
      const t = meta.mediaTime;
      if (t < stamp-.08 || t - stamp > .64) { neutral("Reprise de lecture",true); }
      if (now - epoch < 120 || t - stamp < .088) return;
      if (video.currentTime - t > .23) { neutral("Images en retard · mix d’origine",true); return; }
      epoch = now; stamp = t;
      try { sample(now,t); }
      catch (error) { disable(error && error.name === "SecurityError" ?
        "Suivi indisponible · images protégées" : "Suivi indisponible · analyse interrompue"); }
    }

    const handlers = {
      playing:schedule, seeking:()=>park("Déplacement dans la vidéo"),
      seeked:schedule, pause:()=>park("En pause"), ended:()=>park("Fin de lecture"),
      waiting:()=>park("Lecture en attente"), emptied:()=>disable("Vidéo remplacée"), encrypted:()=>disable("Vidéo protégée")
    };
    Object.entries(handlers).forEach(([event,handler]) => video.addEventListener(event,handler));
    visibilityListener = () => document.hidden ? park("Analyse en pause") : schedule();
    document.addEventListener("visibilitychange",visibilityListener);
    watcher = setInterval(() => {
      if (stopped) return;
      if (video.isConnected === false) { disable("Lecteur fermé"); return; }
      if (performance.now()-idle>420 && idle!==-Infinity) {
        neutral("Pas d’image récente · mix d’origine",true); idle=-Infinity;
      }
    }, 210);
    status("Suivi activé · recherche d’une source");
    schedule();
    return {
      stop() {
        disable("Suivi désactivé");
      }
    };
  }

  root.CineHiFiTracking = {create, motion, align, confidence, threshold:model.threshold,
    _vision:{align, verifyTranslation, relativeMotion, motion, motionCore}};
})(globalThis);

/*
 * Aura Ciné — traitement du son des vidéos dans le navigateur intégré.
 * Injecté au tout début de chaque page et de chaque cadre (iframe), avant les scripts du site.
 *
 * Chaîne :
 *   vidéo -> [module « scène »] -> dialogues + sons directs ─────────────┐
 *                                -> ambiance diffuse -> renfort, décalage ┴> élargissement -> somme
 *         -> grave mono -> [module « impacts »] -> harmoniques 150-600 Hz ───────────────────> somme
 *   élargissement + salle -> [espace : Aura 3D sur haut-parleurs] -> somme
 *   somme -> [compensation de niveau lente + limiteur à deux bandes, anticipation 4 ms] -> sortie
 *
 *  - Module « scène » (transformée de Fourier 1024 points) : dans chaque bande de fréquence on
 *    mesure à quel point gauche et droite se ressemblent. Très semblables = centre (dialogues),
 *    nettement différents = ambiance diffuse (réverbération, foule, pluie, nappes). Le centre est
 *    remonté dans la zone des voix (+2,0 à +2,3 dB de dialogue face à la musique, mesuré).
 *  - Immersion : l'ambiance est renforcée et décorrélée (9 ms d'un côté), puis les côtés sont
 *    élargis au-delà de la tablette en compensant ce que chaque oreille reçoit du haut-parleur
 *    opposé (tablette à l'horizontale), ou ouverts au casque. Les voix, au centre, n'y passent pas.
 *  - Impacts : le grave reconstitué suit les chocs (enveloppe rapide / enveloppe lente), avec un
 *    plafond : une explosion garde son relief sans se transformer en grondement sourd.
 *  - Espace « Aura 3D » (haut-parleurs, tablette à l'horizontale, Dolby Atmos coupé) :
 *     1. le module « scène » calcule ce que chaque oreille doit entendre : dialogues au centre de
 *        l'écran, chaque son direct replacé, fréquence par fréquence, sur une scène de 1,3 à 3,5 fois
 *        la largeur de l'écran, ambiance sur les côtés et derrière toi, réflexions latérales ; les
 *        indices sont exagérés (jusqu'à 80 %) pour compenser la fuite réelle haut-parleurs -> oreilles ;
 *     2. l'annulation de diaphonie, calculée pour la Tab S8 Ultra et la position de ta tête
 *        (distance réglée à l'oreille, ou suivie par la caméra avant), le livre à tes oreilles.
 *    Espace « Dolby » : on laisse Dolby Atmos de la tablette spatialiser, sans le contrarier.
 *  - Limiteur : le grave (< 120 Hz) a son propre plafond, pour qu'une explosion ne fasse plus
 *    « plonger » les voix et les aigus ; puis plafond général à -1 dBFS, sans écrêtage.
 *  - Mode Cinéma (un bouton) : salle virtuelle (réverbération nourrie par l'ambiance, jamais
 *    par les voix), spatialisation 3D au casque (gauche/droite devant à ±30°, ambiance à ±110°),
 *    scène et grave poussés, maximiseur de présence. S'ouvre progressivement en ≈ 2 s.
 *
 * Sécurité du son : une vidéo n'est branchée que si le navigateur nous laissera l'entendre
 * (pas de DRM, source autorisée). Sinon on n'y touche pas : brancher une source interdite
 * rendrait la vidéo muette.
 */
(function () {
  if (window.__auraCine) return;
  window.__auraCine = true;
  var bridge = window.AuraBridge;
  if (!bridge) return;

  var host = location.hostname || "";
  var settings = { on: true, adBlock: true, voice: 0.6, bass: 0.55, immersion: 0.5, punch: 0.5, room: 0.5, cinema: false, space: "dolby", dist: 0.55, test: 0, rearCue: -1, upCue: -1, landscape: true, external: false, blocked: false };
  var lastBridgeDsp = "";
  function autoLookForHost() {
    return /(^|\.)(viki\.com|wetv\.vip|iq\.com|iqiyi\.com|youku\.com|mgtv\.com|bilibili\.(com|tv)|v\.qq\.com)$/.test(location.hostname || "") ? "fantasy" : "none";
  }
  var lastImmersionStats = null;
  var abState = (function () {
    try {
      var savedAb = JSON.parse(window.localStorage.getItem("auracine.abState") || "null");
      if (savedAb) {
        return {
          ref: savedAb.ref === "current" ? "current" : "v66",
          match: savedAb.match !== false,
          lock: !!savedAb.lock,
          lastA: savedAb.lastA === "custom" ? "custom" : "next"
        };
      }
    } catch (e) {}
    return { ref: "v66", match: true, lock: false, lastA: "next" };
  })();
  var lastAbReportKey = "";
  function reportAbTelemetry(st) {
    if (!st) return;
    var gDb = isFinite(+st.abGainDb) ? Math.round(+st.abGainDb * 10) / 10 : 0;
    var sc = st.scene || "";
    var isNextLike = calState.mode === "next" || calState.mode === "custom";
    var sv = isNextLike && isFinite(+st.stemVoice) ? Math.max(0, Math.min(100, Math.round(+st.stemVoice))) : 0;
    var sx = isNextLike && isFinite(+st.stemSfx) ? Math.max(0, Math.min(100, Math.round(+st.stemSfx))) : 0;
    var sm = isNextLike && isFinite(+st.stemMusic) ? Math.max(0, Math.min(100, Math.round(+st.stemMusic))) : 0;
    var sa = isNextLike && isFinite(+st.stemAmb) ? Math.max(0, Math.min(100, Math.round(+st.stemAmb))) : 0;
    var key = gDb.toFixed(1) + "|" + (st.abMatch | 0) + "|" + sc + "|" + calState.mode + "|" +
      Math.round(sv / 5) + "," + Math.round(sx / 5) + "," + Math.round(sm / 5) + "," + Math.round(sa / 5);
    if (key === lastAbReportKey) return;
    lastAbReportKey = key;
    try {
      bridge.report("ab", JSON.stringify({
        gainDb: gDb,
        match: abState.match,
        lock: abState.lock,
        ref: abState.ref,
        scene: sc,
        mode: calState.mode,
        stemVoice: sv,
        stemSfx: sx,
        stemMusic: sm,
        stemAmb: sa,
        neuralBackend: isNextLike ? "WebWorklet-INT8" : ""
      }));
    } catch (e) {}
  }
  function applyAbState(next, fromBridge) {
    if (!next) return;
    var ref = next.ref === "current" ? "current" : "v66";
    var match = next.match !== undefined ? !!next.match : abState.match;
    var lock = next.lock !== undefined ? !!next.lock : abState.lock;
    var lastA = next.lastA === "custom" ? "custom" : (next.lastA === "next" ? "next" : abState.lastA);
    var changed = abState.ref !== ref || abState.match !== match || abState.lock !== lock || abState.lastA !== lastA;
    abState = { ref: ref, match: match, lock: lock, lastA: lastA };
    try { window.localStorage.setItem("auracine.abState", JSON.stringify(abState)); } catch (e) {}
    if (!fromBridge && changed) {
      if (settings) settings.ab = Object.assign({}, abState);
      try { bridge.report("ab", JSON.stringify({ user: true, match: abState.match, lock: abState.lock, ref: abState.ref, mode: calState.mode })); } catch (e) {}
    }
    if (typeof chains !== "undefined" && chains.length) {
      for (var ciAb = 0; ciAb < chains.length; ciAb++) {
        try { chains[ciAb].apply(); } catch (e) {}
      }
    }
    if (typeof refreshTrackingBadge === "function") refreshTrackingBadge();
  }
  function quickToggleAB() {
    var cur = calState.mode;
    var targetMode;
    if (cur === "next" || cur === "custom") {
      abState.lastA = cur;
      targetMode = abState.ref === "current" ? "current" : "v66";
    } else {
      targetMode = abState.lastA === "custom" ? "custom" : "next";
    }
    try { window.localStorage.setItem("auracine.abState", JSON.stringify(abState)); } catch (e) {}
    applyCalState(Object.assign({}, calState, { mode: targetMode }), false);
  }
  var calState = (function () {
    try {
      var saved = JSON.parse(window.localStorage.getItem("auracine.calState") || "null");
      if (saved && (saved.mode === "v66" || saved.mode === "current" || saved.mode === "next" || saved.mode === "custom")) {
        return {
          mode: saved.mode,
          voiceBody: Math.max(0.50, Math.min(1.80, +saved.voiceBody || 1.00)),
          sighDetail: Math.max(0.40, Math.min(1.80, +saved.sighDetail || 1.00)),
          planeSep: Math.max(0.50, Math.min(1.80, +saved.planeSep || 1.00)),
          ambClarity: Math.max(0.50, Math.min(1.80, +saved.ambClarity || 1.00)),
          subImpact: Math.max(0.50, Math.min(1.80, +saved.subImpact || 1.00))
        };
      }
    } catch (e) {}
    return { mode: "next", voiceBody: 1.00, sighDetail: 1.00, planeSep: 1.00, ambClarity: 1.00, subImpact: 1.00 };
  })();
  function applyCalState(next, fromBridge) {
    if (!next) return;
    var mode = next.mode === "v66" || next.mode === "current" || next.mode === "custom" ? next.mode : "next";
    if (mode === "next" || mode === "custom") abState.lastA = mode;
    var vb = isFinite(+next.voiceBody) ? Math.max(0.50, Math.min(1.80, +next.voiceBody)) : calState.voiceBody;
    var sd = isFinite(+next.sighDetail) ? Math.max(0.40, Math.min(1.80, +next.sighDetail)) : calState.sighDetail;
    var ps = isFinite(+next.planeSep) ? Math.max(0.50, Math.min(1.80, +next.planeSep)) : calState.planeSep;
    var ac2 = isFinite(+next.ambClarity) ? Math.max(0.50, Math.min(1.80, +next.ambClarity)) : calState.ambClarity;
    var si = isFinite(+next.subImpact) ? Math.max(0.50, Math.min(1.80, +next.subImpact)) : calState.subImpact;
    var changed = calState.mode !== mode ||
      Math.abs(calState.voiceBody - vb) > 1e-3 ||
      Math.abs(calState.sighDetail - sd) > 1e-3 ||
      Math.abs(calState.planeSep - ps) > 1e-3 ||
      Math.abs(calState.ambClarity - ac2) > 1e-3 ||
      Math.abs(calState.subImpact - si) > 1e-3;
    calState = { mode: mode, voiceBody: vb, sighDetail: sd, planeSep: ps, ambClarity: ac2, subImpact: si };
    try { window.localStorage.setItem("auracine.calState", JSON.stringify(calState)); } catch (e) {}
    if (!fromBridge && changed) {
      if (settings) settings.cal = Object.assign({}, calState);
      try { bridge.report("cal", JSON.stringify(calState)); } catch (e) {}
    }
    if (typeof chains !== "undefined" && chains.length) {
      for (var ci2 = 0; ci2 < chains.length; ci2++) {
        try { chains[ci2].apply(); } catch (e) {}
      }
    }
    if (typeof refreshTrackingBadge === "function") refreshTrackingBadge();
  }
  function syncBridgeDsp() {
    if (!settings || typeof LOOKS === "undefined" || typeof userTune === "undefined") return;
    var t = settings.tune;
    var tGain = t && isFinite(+t.gain) ? Math.max(0.5, Math.min(1.8, +t.gain)) : null;
    var tBurst = t && isFinite(+t.burst) ? Math.max(0.4, Math.min(2.0, +t.burst)) : null;
    var tEnv = t && isFinite(+t.env) ? Math.max(0, Math.min(6.5, +t.env)) : null;
    var c = settings.cal;
    var cSig = c ? [c.mode, c.voiceBody, c.sighDetail, c.planeSep, c.ambClarity, c.subImpact] : null;
    var ab = settings.ab;
    var abSig = ab ? [ab.ref, !!ab.match, !!ab.lock] : null;
    var s8uSig = settings.s8uCal === false ? 0 : 1;
    var calWizSig = [settings.dist, settings.spkHalf, settings.headOffset, settings.xtcCalUs, settings.hrtfProfile, settings.impactAttackMs, settings.impactBodyMs, settings.deviceProfile, settings.roomEqOn, settings.roomEq, settings.liveHeadTrack, settings.respiration, settings.neuralBassDepth, settings.neuralVoiceRemix];
    var sig = JSON.stringify([settings.look, settings.reliefStrong, settings.dolbyEnv, settings.dolbyFit, settings.dolbySteer, settings.heightSound, settings.pathOn, tGain, tBurst, tEnv, cSig, abSig, s8uSig, calWizSig]);
    if (sig === lastBridgeDsp) return;
    lastBridgeDsp = sig;
    if (ab && typeof ab === "object") {
      applyAbState(ab, true);
    }
    if (c && typeof c.mode === "string") {
      applyCalState(c, true);
    }
    if (settings.look === "auto") {
      var autoLook = autoLookForHost();
      try { window.localStorage.removeItem("auracine.look"); } catch (e) {}
      if (autoLook !== lookName) {
        lookName = autoLook;
        sendTune();
      }
    } else if (typeof settings.look === "string" && LOOKS[settings.look] && settings.look !== lookName) {
      saveLook(settings.look);
    }
    if (typeof settings.reliefStrong === "boolean" && typeof saveReliefStrong === "function" && settings.reliefStrong !== reliefStrong) {
      saveReliefStrong(settings.reliefStrong);
    }
    if (typeof settings.dolbyEnv === "boolean" && typeof saveDolbyEnv === "function" && settings.dolbyEnv !== dolbyEnv) {
      saveDolbyEnv(settings.dolbyEnv);
    }
    if (typeof settings.dolbyFit === "boolean" && typeof saveDolbyFit === "function" && settings.dolbyFit !== dolbyFit) {
      saveDolbyFit(settings.dolbyFit);
    }
    if (typeof settings.dolbySteer === "boolean" && typeof saveDolbySteer === "function" && settings.dolbySteer !== dolbySteer) {
      saveDolbySteer(settings.dolbySteer);
    }
    if (typeof settings.heightSound === "boolean" && typeof saveHeightSound === "function" && settings.heightSound !== heightSound) {
      saveHeightSound(settings.heightSound);
    }
    if (typeof settings.pathOn === "boolean" && typeof savePathOn === "function" && settings.pathOn !== pathOn) {
      savePathOn(settings.pathOn);
    }
    if (tGain !== null && tBurst !== null && tEnv !== null) {
      if (Math.abs(userTune.gain - tGain) > 1e-3 || Math.abs(userTune.burst - tBurst) > 1e-3 || Math.abs(userTune.env - tEnv) > 1e-3) {
        userTune = { gain: tGain, burst: tBurst, env: tEnv };
        saveTune();
      }
    }
    if (typeof chains !== "undefined" && chains.length) {
      for (var ciSync = 0; ciSync < chains.length; ciSync++) {
        try { chains[ciSync].apply(); } catch (e) {}
      }
    }
  }
  var lastRawSettings = "";
  function readSettings() {
    var raw = "";
    try { raw = bridge.settings(host) || ""; } catch (e) {}
    if (raw && raw !== lastRawSettings) {
      lastRawSettings = raw;
      try { settings = JSON.parse(raw); } catch (e) {}
      syncBridgeDsp();
    } else if (lastBridgeDsp === "") {
      syncBridgeDsp();
    }
    if (headSeen || (settings.pose && settings.pose.d > 0)) holdHead();
  }
  // 19.2 : la caméra perd le visage dans les scènes sombres ; la tête bouge peu pendant un film.
  // La dernière position vue est gardée 60 s, puis revient doucement au centre réglé en 20 s.
  var headSeen = null, headSeenAt = 0, headStats = {seen:0, held:0, none:0}, headStatAt = 0;
  function holdHead() {
    var now = Date.now(), p = settings.pose, state;
    if (p && p.d > 0 && isFinite(p.x)) { headSeen = {x:+p.x, d:+p.d}; headSeenAt = now; state = "seen"; }
    else if (headSeen && now - headSeenAt < 80000) {
      var f = Math.max(0, Math.min(1, (now - headSeenAt - 60000) / 20000)), d0 = +settings.dist || 0.55;
      settings.pose = {x:headSeen.x * (1 - f), d:headSeen.d + (d0 - headSeen.d) * f, held:true};
      state = "held";
    } else { headSeen = null; state = "none"; }
    var playing = false;
    if (typeof chains !== "undefined" && chains.length) {
      for (var i = 0; i < chains.length; i++) {
        var pe = chains[i] && chains[i].el;
        if (pe && pe.tagName === "VIDEO" && !pe.paused) { playing = true; break; }
      }
    }
    if (playing && headStatAt) headStats[state] += Math.min(2000, now - headStatAt);
    headStatAt = now;
    var msg = null;
    var effSpk = isFinite(+settings.spkHalf) && +settings.spkHalf > 0.05 ? Math.max(0.10, Math.min(0.22, +settings.spkHalf)) : (settings.geo && settings.geo.spk > 0 ? +settings.geo.spk : 0.155);
    if (settings.pose && settings.pose.d > 0) msg = {x:+settings.pose.x || 0, d:+settings.pose.d, dist:+settings.dist || 0.55,
      spk:effSpk, head:settings.geo && settings.geo.head > 0 ? +settings.geo.head : 0.0875,
      rec:!!(settings.on && settings.landscape && !settings.external && settings.space === "dolby")};
    var key = msg ? [Math.round(400 * msg.x), Math.round(100 * msg.d), msg.rec, Math.round(1000 * msg.spk)].join() : "";
    var dSpk = !!(settings.on && settings.landscape && !settings.external && settings.space === "dolby");
    var uc = settings.upCue >= 0 && settings.upCue <= 3 ? settings.upCue : (dSpk ? 10 : -1), ucKey = uc >= 0 && uc <= 3 && dSpk ? uc + 20 : uc;
    if (ucKey !== upCueSent && typeof UP_CUES !== "undefined" && UP_CUES) { upCueSent = ucKey; upCueMsg = uc === 10 ? { b: [[8000, 0.6, 2.4], [10500, 0.25, -1.8]], lo: 0 } : uc >= 0 && UP_CUES[uc] ? (dSpk ? { b: UP_CUES[uc].b, lo: 0 } : UP_CUES[uc]) : null; if (typeof motionControls !== "undefined") motionControls.forEach(function (e) { if (e.upCue) e.upCue(upCueMsg); }); }
    var rc = typeof dolbyEnv !== "undefined" && dolbyEnv ? (settings.rearCue >= 0 && settings.rearCue <= 3 ? settings.rearCue : (dSpk ? 10 : -1)) : -1;
    if (rc !== rearCueSent && typeof REAR_CUES !== "undefined" && REAR_CUES) { rearCueSent = rc; rearCueMsg = rc === 10 ? { b: [[1000, 0.7, 1.5], [4300, 0.8, -1.8], [11000, 0.6, 0.9]] } : rc >= 0 && REAR_CUES[rc] ? REAR_CUES[rc] : null; if (typeof motionControls !== "undefined") motionControls.forEach(function (e) { if (e.rearCue) e.rearCue(rearCueMsg); }); }
    if (key !== headMsgKey) {
      headMsgKey = key;
      headMsg = msg;
      if (typeof motionControls !== "undefined") motionControls.forEach(function (e) { if (e.headPose) e.headPose(msg); });
      try { bridge.report("pose", JSON.stringify({ x: msg ? msg.x : 0, d: msg ? msg.d : 0 })); } catch (e) {}
    }
  }
  var headMsg = null, headMsgKey = "", upCueSent = -2, upCueMsg = null, rearCueSent = -2, rearCueMsg = null;
  function headText() {
    var t = headStats.seen + headStats.held + headStats.none, pc = function (v) { return t ? Math.round(100 * v / t) + " %" : "—"; };
    return "Suivi de la tête (temps de lecture) : vue " + pc(headStats.seen) + " · gardée (visage perdu) " + pc(headStats.held) + " · absente " + pc(headStats.none) +
      (t ? " sur " + Math.round(t / 1000) + " s" : "");
  }
  readSettings();
  // Traitement désactivé sur ce site : on le signale pour que l'app propose de le réactiver.
  if (settings.blocked) { try { bridge.report("blocked", host); } catch (e) {} return; }
  function report(kind) { try { bridge.report(kind, host); } catch (e) {} }
  // Erreur du script : signalée une fois par endroit (visible dans le Diagnostic), sans rien bloquer d'autre
  var faults = {};
  function fault(where, e) {
    if (faults[where]) return;
    faults[where] = true;
    try { bridge.report("fault", where + " : " + String(e && e.message || e).slice(0, 200)); } catch (x) {}
  }

  // ================================================================ modules audio programmables
  var WORKLET = String.raw`