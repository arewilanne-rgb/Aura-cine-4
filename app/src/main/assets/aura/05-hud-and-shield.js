  function containsWithinRoot(root, node) {
    if (!root || !node) return false;
    if (root === node || (root.contains && root.contains(node))) return true;
    var cur = node;
    while (cur) {
      if (cur === root) return true;
      var next = cur.parentNode || cur.host;
      if (!next && cur.ownerDocument && cur.ownerDocument.defaultView) {
        try { next = cur.ownerDocument.defaultView.frameElement; } catch (e) { next = null; }
      }
      cur = next;
    }
    return false;
  }
  function activeVideoEntry(entries) {
    var chosen = null, best = 0, nowRect = Date.now(), iw = window.innerWidth || 0, ih = window.innerHeight || 0;
    for (var i = 0; i < entries.length; i++) {
      var entry = entries[i], video = entry.video;
      if (video.paused || video.ended || video.muted || video.mediaKeys || video.isConnected === false ||
          !video.videoWidth) continue;
      var fullscreen = document.fullscreenElement;
      if (fullscreen && !containsWithinRoot(fullscreen, video)) continue;
      var w, h;
      if (fullscreen === video) {
        w = iw; h = ih;
      } else {
        var rc = entry._rectCache;
        if (rc && (nowRect - rc.at) < 3000 && rc.vw === video.videoWidth && rc.iw === iw && rc.ih === ih) {
          w = rc.w; h = rc.h;
        } else {
          var size = getVideoVisibleSize(video);
          w = size.w; h = size.h;
          entry._rectCache = { w: w, h: h, vw: video.videoWidth, iw: iw, ih: ih, at: nowRect };
        }
      }
      var area = w * h;
      if (w >= 160 && h >= 90 && area > best) { best = area; chosen = entry; }
    }
    return chosen;
  }
  var persistedCalOpen = false, persistedDetailsOpen = false;
  var lastHudMotionEntry = null, lastHudTrackEntry = null, lastHudSeenAt = 0;
  var FS_HUD_AUTO_HIDE_MS = 2000;
  var fsHudRevealed = false, fsAutoHideTimer = 0, lastWasCinemaFs = false;
  function activeFullscreenEl() {
    return document.fullscreenElement || document.webkitFullscreenElement || null;
  }
  function isCinemaFullscreen() {
    return !!activeFullscreenEl();
  }
  function applyFullscreenHudVisibility() {
    if (!trackingBadge || !trackingBadge.host) return;
    var hEl = trackingBadge.host;
    if (isCinemaFullscreen()) {
      hEl.style.transition = "opacity 180ms ease";
      hEl.style.opacity = fsHudRevealed ? "1" : "0";
      hEl.style.pointerEvents = fsHudRevealed ? "auto" : "none";
    } else {
      hEl.style.transition = "";
      hEl.style.opacity = "1";
      hEl.style.pointerEvents = "auto";
    }
  }
  function wakeFullscreenHud() {
    if (!isCinemaFullscreen()) return;
    fsHudRevealed = true;
    applyFullscreenHudVisibility();
    if (fsAutoHideTimer) { clearTimeout(fsAutoHideTimer); fsAutoHideTimer = 0; }
    fsAutoHideTimer = setTimeout(function () {
      fsAutoHideTimer = 0;
      if (!isCinemaFullscreen()) return;
      fsHudRevealed = false;
      applyFullscreenHudVisibility();
    }, FS_HUD_AUTO_HIDE_MS);
  }
  function updateTrackingControl() {
    var allowed = !document.hidden && settings.on && !settings.blocked && !settings.test;
    var activeMotion = allowed ? activeVideoEntry(motionControls) : null;
    var activeTrack = allowed && !settings.external && !advancedSelected() &&
      !activeMotion ? activeVideoEntry(trackingControls) : null;
    var nowMs = Date.now();
    if (activeMotion || activeTrack) {
      motionBadgeEntry = activeMotion;
      trackingBadgeEntry = activeTrack;
      lastHudMotionEntry = activeMotion;
      lastHudTrackEntry = activeTrack;
      lastHudSeenAt = nowMs;
    } else {
      // Fenêtre de grâce anti-clignotement (micro-pause, ajustement volume, buffering) : conserve la pilule stable
      var withinGrace = (nowMs - lastHudSeenAt < 1800);
      var keepMotion = allowed && withinGrace && lastHudMotionEntry && lastHudMotionEntry.video && lastHudMotionEntry.video.isConnected !== false && !lastHudMotionEntry.video.ended;
      var keepTrack = allowed && withinGrace && !keepMotion && lastHudTrackEntry && lastHudTrackEntry.video && lastHudTrackEntry.video.isConnected !== false && !lastHudTrackEntry.video.ended;
      motionBadgeEntry = keepMotion ? lastHudMotionEntry : null;
      trackingBadgeEntry = keepTrack ? lastHudTrackEntry : null;
    }
    trackingControls.forEach(function (entry) { entry.select(entry === trackingBadgeEntry); });
    motionControls.forEach(function (entry) { entry.select(entry === motionBadgeEntry); });
    var chosen = motionBadgeEntry || trackingBadgeEntry;
    if (!chosen || document.fullscreenElement === chosen.video) { clearTrackingBadge(); return; }
    if (!trackingBadge && document.body) {
      var host = document.createElement("aside");
      host.setAttribute("data-aura","commandes-audio");
      host.style.cssText = "position:fixed;z-index:2147483646;right:12px;top:12px;max-height:calc(100vh - 24px)";
      var shadow = host.attachShadow ? host.attachShadow({mode:"closed"}) : host;
      var style = document.createElement("style");
      style.textContent = "button[aria-pressed=true]{background:#f9bf78!important;color:#11181f!important;border-color:#f9bf78!important}[hidden]{display:none!important}";
      var bar = document.createElement("div");
      bar.style.cssText = "display:inline-flex;align-items:center;gap:6px;flex-wrap:wrap;justify-content:flex-end;background:rgba(17,24,31,0.86);backdrop-filter:blur(12px);border:1px solid rgba(249,191,120,0.42);border-radius:999px;padding:5px 8px;max-width:calc(100vw - 24px);box-shadow:0 6px 20px rgba(0,0,0,0.45)";
      function pillButton(text, action) {
        var element = document.createElement("button");
        element.type = "button";
        element.textContent = text;
        element.style.cssText = "border:1px solid rgba(249,191,120,0.65);border-radius:999px;background:#172128;color:#fff;min-height:36px;padding:6px 11px;font:600 12px system-ui;cursor:pointer;white-space:nowrap";
        element.addEventListener("click", action);
        bar.appendChild(element);
        return element;
      }
      var trackingSwitch = pillButton("● Traversée", function () {
        if (motionBadgeEntry) motionBadgeEntry.toggle("mixed");
        else if (trackingBadgeEntry) trackingBadgeEntry.toggle();
      });
      trackingSwitch.setAttribute("role","switch");
      trackingSwitch.title = "Activer ou couper la Traversée audio spatiale";
      var abQuickBtn = pillButton("A↔B · Next", function () {
        quickToggleAB();
        if (isCinemaFullscreen()) wakeFullscreenHud();
      });
      abQuickBtn.title = "Basculer instantanément A/B à sonie perçue égale (BS.1770)";
      var studioBtn = pillButton("Studio", function () {
        if (isCinemaFullscreen()) wakeFullscreenHud();
        try { bridge.report("openStudio", "1"); } catch (e) {}
      });
      studioBtn.title = "Ouvrir Aura Studio (Remix Neuronal v2 & calibration)";
      studioBtn.style.borderColor = "rgba(131,218,207,0.65)";
      studioBtn.hidden = true;
      var proBtn = pillButton("Pro ▾", function () {
        trackingProOpen = !trackingProOpen;
        try { window.sessionStorage.setItem("auracine.trackingProOpen", trackingProOpen ? "1" : "0"); }
        catch (e) {}
        refreshTrackingBadge();
      });
      proBtn.title = "Afficher ou masquer les réglages Pro (Suivi, Respiration, Nuit, Objets 4D)";
      proBtn.setAttribute("aria-expanded", String(!!trackingProOpen));
      var headTrackBtn = pillButton("◎ Suivi", function () {
        var next = !settings.liveHeadTrack;
        settings.liveHeadTrack = next;
        try { bridge.report("headtrack", next ? "1" : "0"); } catch (e) {}
        syncSceneBadge();
      });
      headTrackBtn.title = "Suivi de tête XTC en direct par caméra frontale (~6 Hz)";
      var respBtn = pillButton("Resp · Nat.", function () {
        var cur = isFinite(+settings.respiration) ? Math.max(0, Math.min(2, Math.round(+settings.respiration))) : 1;
        var next = (cur + 1) % 3;
        settings.respiration = next;
        try { bridge.report("respiration", String(next)); } catch (e) {}
        syncSceneBadge();
      });
      respBtn.title = "Respiration dynamique de scène (Désactivé / Cinéma naturel / Spectaculaire)";
      var nightBtn = pillButton("Nuit", function () {
        var next = !settings.nightMode;
        settings.nightMode = next;
        try { bridge.report("nightMode", next ? "1" : "0"); } catch (e) {}
        syncSceneBadge();
      });
      nightBtn.title = "Mode Nuit doux (chuchotements relevés, impacts apaisés à bas volume)";
      var objects4dBtn = pillButton("○ Objets 4D", function () {
        trackingObjects4dOn = !trackingObjects4dOn;
        try { window.sessionStorage.setItem("auracine.objects4dHud", trackingObjects4dOn ? "1" : "0"); }
        catch (e) {}
        refreshTrackingBadge();
      });
      objects4dBtn.title = "Afficher ou masquer l'indicateur discret des 4 objets 3D (Voix, SFX, Musique, Ambiance)";
      var objects4dWrap = document.createElement("div");
      objects4dWrap.setAttribute("aria-label", "Objets 4D en direct");
      objects4dWrap.title = "Objets 3D actifs en temps réel : Voix · SFX · Musique · Ambiance";
      objects4dWrap.style.cssText = "display:inline-flex;align-items:center;gap:6px;background:rgba(23,33,40,0.92);border:1px solid rgba(131,218,207,0.38);padding:4px 9px;border-radius:999px;min-height:36px;box-sizing:border-box;white-space:nowrap";
      var objects4dBars = [];
      var objects4dSpec = [
        { k: "stemVoice", l: "V", c: "#F5B762" },
        { k: "stemSfx",   l: "X", c: "#F87171" },
        { k: "stemMusic", l: "M", c: "#7EB4E8" },
        { k: "stemAmb",   l: "A", c: "#4ADE80" }
      ];
      for (var oi = 0; oi < objects4dSpec.length; oi++) {
        var os = objects4dSpec[oi];
        var cell = document.createElement("span");
        cell.style.cssText = "display:inline-flex;align-items:flex-end;gap:3px";
        var track = document.createElement("span");
        track.style.cssText = "display:inline-flex;align-items:flex-end;width:4px;height:16px;border-radius:2px;background:rgba(255,255,255,0.14);overflow:hidden";
        var fill = document.createElement("span");
        fill.style.cssText = "display:block;width:100%;height:12%;border-radius:2px;background:" + os.c + ";transition:height 140ms ease-out";
        track.appendChild(fill);
        var lbl = document.createElement("span");
        lbl.textContent = os.l;
        lbl.style.cssText = "font:700 10px ui-monospace,monospace;color:" + os.c + ";line-height:1";
        cell.appendChild(track);
        cell.appendChild(lbl);
        objects4dWrap.appendChild(cell);
        objects4dBars.push({ key: os.k, fill: fill });
      }
      bar.appendChild(objects4dWrap);
      var voiceBassWrap = document.createElement("label");
      voiceBassWrap.style.cssText = "display:inline-flex;align-items:center;gap:6px;background:rgba(23,33,40,0.92);border:1px solid rgba(131,218,207,0.42);color:#e6eef2;padding:4px 10px;border-radius:999px;min-height:36px;box-sizing:border-box;font:600 12px system-ui;white-space:nowrap";
      voiceBassWrap.title = "Caractère & présence des voix (coffre, clarté douce anti-fatigue et volume adaptatif isolés sur le dialogue, actif dans tous les modes)";
      var voiceBassTitle = document.createElement("span");
      voiceBassTitle.textContent = "Caractère Voix";
      voiceBassTitle.style.cssText = "color:#83dacf;font:600 11px system-ui";
      var voiceBassInput = document.createElement("input");
      voiceBassInput.type = "range";
      voiceBassInput.min = "50";
      voiceBassInput.max = "180";
      voiceBassInput.step = "5";
      voiceBassInput.style.cssText = "width:84px;accent-color:#f9bf78;margin:0;cursor:pointer";
      voiceBassInput.setAttribute("aria-label", "Caractère et présence des voix (50 % à 180 %)");
      var voiceBassValue = document.createElement("span");
      voiceBassValue.style.cssText = "font:700 11px ui-monospace,monospace;color:#f9bf78;min-width:38px;text-align:right;cursor:pointer";
      voiceBassValue.title = "Toucher pour remettre Caractère Voix à 100 %";
      voiceBassInput.addEventListener("input", function () {
        var nextVal = Number(voiceBassInput.value) / 100;
        voiceBassValue.textContent = Math.round(nextVal * 100) + "%";
        applyCalState(Object.assign({}, calState, { voiceBody: nextVal }), false);
      });
      voiceBassValue.addEventListener("click", function (ev) {
        ev.preventDefault();
        ev.stopPropagation();
        voiceBassInput.value = "100";
        voiceBassValue.textContent = "100%";
        applyCalState(Object.assign({}, calState, { voiceBody: 1.00 }), false);
      });
      voiceBassWrap.appendChild(voiceBassTitle);
      voiceBassWrap.appendChild(voiceBassInput);
      voiceBassWrap.appendChild(voiceBassValue);
      bar.appendChild(voiceBassWrap);
      var collapse = pillButton("›", function () {
        trackingPanelCollapsed = !trackingPanelCollapsed;
        try { window.sessionStorage.setItem("auracine.trackingPanelCollapsed", trackingPanelCollapsed ? "1" : "0"); }
        catch (e) {}
        refreshTrackingBadge();
      });
      collapse.style.cssText += ";width:36px;height:36px;min-height:36px;padding:0;font-size:18px;line-height:1;opacity:.9";
      function syncSceneBadge() {
        var st = lastImmersionStats;
        var gDb = st && isFinite(+st.abGainDb) ? +st.abGainDb : 0;
        var isRefB = calState.mode === "v66" || calState.mode === "current";
        var curShort = calState.mode === "v66" ? "B·v66" : calState.mode === "current" ? "B·Actuel" : calState.mode === "custom" ? "A·Mesure" : "A·Next";
        var matchTag = abState.match ? (" " + (gDb >= 0 ? "+" : "") + gDb.toFixed(1) + " dB") : "";
        abQuickBtn.textContent = "A↔B · " + curShort + matchTag;
        abQuickBtn.style.borderColor = isRefB ? "#f9bf78" : "#83dacf";
        abQuickBtn.style.color = isRefB ? "#f9d6a7" : "#83dacf";
        var htOn = !!settings.liveHeadTrack && !settings.external;
        headTrackBtn.setAttribute("aria-pressed", String(htOn));
        if (htOn && settings.pose && settings.pose.live && isFinite(+settings.pose.x)) {
          var xCm = Math.round(+settings.pose.x * 100);
          headTrackBtn.textContent = "● Suivi " + (xCm === 0 ? "0" : (xCm > 0 ? "+" + xCm : String(xCm))) + "cm";
        } else {
          headTrackBtn.textContent = (htOn ? "● " : "◎ ") + "Suivi";
        }
        var rMode = isFinite(+settings.respiration) ? Math.max(0, Math.min(2, Math.round(+settings.respiration))) : 1;
        respBtn.textContent = rMode === 0 ? "Resp · Off" : (rMode === 2 ? "Resp · Spect." : "Resp · Nat.");
        respBtn.style.borderColor = rMode === 2 ? "#f9bf78" : (rMode === 1 ? "#83dacf" : "rgba(255,255,255,0.28)");
        respBtn.style.color = rMode === 2 ? "#f9bf78" : (rMode === 1 ? "#83dacf" : "#b8c7cf");
        var ntOn = !!settings.nightMode;
        nightBtn.setAttribute("aria-pressed", String(ntOn));
        nightBtn.textContent = ntOn ? "● Nuit" : "○ Nuit";
        nightBtn.style.borderColor = ntOn ? "#f9bf78" : "rgba(255,255,255,0.28)";
        nightBtn.style.color = ntOn ? "#11181f" : "#b8c7cf";
        var o4On = !!trackingObjects4dOn;
        objects4dBtn.setAttribute("aria-pressed", String(o4On));
        objects4dBtn.textContent = o4On ? "● Objets 4D" : "○ Objets 4D";
        objects4dBtn.style.borderColor = o4On ? "#83dacf" : "rgba(255,255,255,0.28)";
        objects4dBtn.style.color = o4On ? "#11181f" : "#b8c7cf";
        objects4dWrap.hidden = trackingPanelCollapsed || !o4On || isRefB;
        if (!objects4dWrap.hidden && st) {
          for (var bi = 0; bi < objects4dBars.length; bi++) {
            var bItem = objects4dBars[bi];
            var rawVal = isFinite(+st[bItem.key]) ? +st[bItem.key] : 0;
            var pctVal = Math.max(12, Math.min(100, Math.round(rawVal)));
            bItem.fill.style.height = pctVal + "%";
          }
        }
      }
      function syncCalUi() {
        syncSceneBadge();
        var effMult = isFinite(+calState.voiceBody) ? +calState.voiceBody : 1.00;
        var pct = Math.round(Math.max(50, Math.min(180, effMult * 100)));
        if (voiceBassInput.value !== String(pct)) voiceBassInput.value = String(pct);
        voiceBassValue.textContent = pct + "%";
        voiceBassWrap.style.opacity = "1";
      }
      shadow.appendChild(style);
      shadow.appendChild(bar);
      (activeFullscreenEl() || document.body).appendChild(host);
      trackingBadge = {
        host: host,
        bar: bar,
        abQuickBtn: abQuickBtn,
        studioBtn: studioBtn,
        proBtn: proBtn,
        headTrackBtn: headTrackBtn,
        respBtn: respBtn,
        nightBtn: nightBtn,
        objects4dBtn: objects4dBtn,
        objects4dWrap: objects4dWrap,
        switch: trackingSwitch,
        voiceBassWrap: voiceBassWrap,
        voiceBassInput: voiceBassInput,
        voiceBassValue: voiceBassValue,
        collapse: collapse,
        syncCalUi: syncCalUi,
        syncSceneBadge: syncSceneBadge,
        calOpen: false,
        detailsOpen: false
      };
      clearTrackingBadge = function () {
        if (fsAutoHideTimer) { clearTimeout(fsAutoHideTimer); fsAutoHideTimer = 0; }
        fsHudRevealed = false;
        if (trackingBadge) { trackingBadge.host.remove(); trackingBadge = null; }
      };
    } else if (trackingBadge) {
      // Auto-réparation DOM (« Self-Healing ») si un script tiers altère ou détache le HUD Aura
      var hEl = trackingBadge.host;
      var intentionallyHiddenFs = isCinemaFullscreen() && !fsHudRevealed;
      if (hEl.hasAttribute("data-aura-ad-nuked")) hEl.removeAttribute("data-aura-ad-nuked");
      if (!intentionallyHiddenFs && (hEl.style.display === "none" || hEl.style.visibility === "hidden" || hEl.style.opacity === "0" || hEl.style.pointerEvents === "none")) {
        hEl.style.cssText = "position:fixed;z-index:2147483646;right:12px;top:12px;max-height:calc(100vh - 24px)";
      }
      var fsEl = activeFullscreenEl();
      var parent = (fsEl && fsEl.tagName !== "VIDEO") ? fsEl : document.body;
      if (parent && (!hEl.isConnected || parent !== hEl.parentNode)) parent.appendChild(hEl);
    }
    var nowFs = isCinemaFullscreen();
    if (nowFs && !lastWasCinemaFs) {
      wakeFullscreenHud();
    } else if (!nowFs && lastWasCinemaFs) {
      if (fsAutoHideTimer) { clearTimeout(fsAutoHideTimer); fsAutoHideTimer = 0; }
      fsHudRevealed = false;
    }
    lastWasCinemaFs = nowFs;
    refreshTrackingBadge();
  }
  function onFsUserWake() {
    if (isCinemaFullscreen() && trackingBadge) wakeFullscreenHud();
  }
  document.addEventListener("pointerdown", onFsUserWake, { passive: true, capture: true });
  document.addEventListener("touchstart", onFsUserWake, { passive: true, capture: true });
  document.addEventListener("visibilitychange", updateTrackingControl);
  document.addEventListener("fullscreenchange", updateTrackingControl);
  document.addEventListener("webkitfullscreenchange", updateTrackingControl);

  // 18.1 : retard et gain par voie, pour recentrer l'image sur la tête (espace Dolby).
  function recentre(ac) {
    var split = ac.createChannelSplitter(2), merge = ac.createChannelMerger(2), input = gain(ac, 1);
    input.channelCount = 2; input.channelCountMode = "explicit";
    var dl = ac.createDelay(0.01), dr = ac.createDelay(0.01), gl = gain(ac, 1), gr = gain(ac, 1);
    input.connect(split); split.connect(dl, 0); split.connect(dr, 1);
    dl.connect(gl); dr.connect(gr); gl.connect(merge, 0, 0); gr.connect(merge, 0, 1);
    return { input: input, output: merge, set: function (pose, spk) {
      var tl = 0, tr = 0, kl = 1, kr = 1;
      if (pose) {
        var x = Math.max(-0.3, Math.min(0.3, +pose.x || 0)), d = Math.max(0.25, Math.min(1.2, +pose.d || 0.55));
        var L = Math.hypot(spk + x, d), R = Math.hypot(spk - x, d), lag = Math.min(0.0015, Math.abs(L - R) / 343);
        if (R < L) { tr = lag; kr = R / L; } else { tl = lag; kl = L / R; }
      }
      glide(ac, dl.delayTime, tl); glide(ac, dr.delayTime, tr); glide(ac, gl.gain, kl); glide(ac, gr.gain, kr);
    } };
  }

  function buildLight(el, binding, protectEnvelope) {
    var ac = ctx, src = binding.src;
    var stereo = gain(ac, 1);
    stereo.channelCount = 2; stereo.channelCountMode = "explicit";
    stereo.channelInterpretation = "speakers";
    var protector = protectEnvelope ? binding.makeProcessor("aura-envelope-headroom", { numberOfInputs:3, numberOfOutputs:1, outputChannelCount:[2], channelCount:1, channelCountMode:"explicit", channelInterpretation:"speakers" }) : null;
    var immersionNode = protectEnvelope ? binding.makeProcessor("traversee-immersion", { processorOptions:{heritage:true}, numberOfInputs:2, numberOfOutputs:1, outputChannelCount:[2], channelCount:2, channelCountMode:"max", channelInterpretation:"discrete" }) : null;
    if (immersionNode) immersionNode.port.onmessage = function (event) {
      binding.immersionStats = event.data;
      binding.immersionStatsTime = ac.currentTime;
      if (event.data) {
        lastImmersionStats = event.data;
        reportAbTelemetry(event.data);
        if (trackingBadge && trackingBadge.syncSceneBadge) trackingBadge.syncSceneBadge();
      }
    };
    binding.immersionNode = immersionNode;
    var speech = msStage(ac), wide = widener(ac, protector);
    binding.envelopeMix = wide.envelopeMix;
    // 17.6 : vrai 5.1 + Dolby Atmos de la tablette : encodage Lt/Rt (arrières en opposition de phase)
    // au lieu de la réduction simple, pour que le Dolby puisse les rendre derrière.
    var autoIn = gain(ac, 1), ltIn = gain(ac, 0), surLtGain = gain(ac, 0), split6 = ac.createChannelSplitter(6); src.connect(autoIn); autoIn.connect(stereo); src.connect(split6);
    var ltL = gain(ac, 1), ltR = gain(ac, 1), ltM = ac.createChannelMerger(2); split6.connect(ltL, 0); route(ac, split6, 2, 0.7071, ltL); split6.connect(ltR, 1); route(ac, split6, 2, 0.7071, ltR); ltL.connect(ltM, 0, 0); ltR.connect(ltM, 0, 1); ltM.connect(ltIn); ltIn.connect(stereo);
    function computeLightLatencyFrames(sampleRate, hasImmersion, mode, hasProtector) {
      var sr = (isFinite(+sampleRate) && +sampleRate > 0) ? +sampleRate : 48000;
      var baseImm = hasImmersion ? (sr > 96000 ? 2048 : sr > 50000 ? 1024 : 512) : 0;
      var isNextMode = hasImmersion && (mode === "next" || mode === "custom");
      var laFrames = isNextMode ? Math.max(12, Math.round(0.0015 * sr)) : 0;
      var envFrames = hasProtector ? Math.max(1, Math.round(0.004 * sr)) : 0;
      return baseImm + laFrames + envFrames;
    }
    var sceneLatencyFrames = computeLightLatencyFrames(ac.sampleRate, !!immersionNode, calState.mode, !!protector);
    var sceneLatency = sceneLatencyFrames / ac.sampleRate;
    var surL = gain(ac, 1), surR = gain(ac, 1), surM = ac.createChannelMerger(2), surAlign = ac.createDelay(.1); route(ac, split6, 4, -0.6164, surL); route(ac, split6, 5, -0.3464, surL); route(ac, split6, 4, 0.3464, surR); route(ac, split6, 5, 0.6164, surR); surL.connect(surM, 0, 0); surR.connect(surM, 0, 1); surAlign.delayTime.value = sceneLatency; surM.connect(surAlign); surAlign.connect(surLtGain);
    var filmInput = gain(ac, 1); stereo.connect(filmInput); var look = lookStage(ac); if (immersionNode) { filmInput.connect(immersionNode, 0, 0); immersionNode.connect(look.input); look.output.connect(speech.input); speech.output.connect(wide.input); } else { filmInput.connect(speech.input); speech.output.connect(look.input); look.output.connect(wide.input); } if (el.tagName === "VIDEO") installTrackingControl(el, binding, ac, stereo, filmInput);
    var rumble = filt(ac, "highpass", 52), bass = filt(ac, "peaking", 160); rumble.Q.value = -3.0103; bass.Q.value = 0.85; bass.gain.value = 0; wide.output.connect(rumble); surLtGain.connect(rumble); rumble.connect(bass);
    var lastEQ = "", lastSettings = "", output = bass, cachedTonePdb = 0, cachedTonePeakDb = 0, lastTrimGain = -1;
    var eq = EQ_BANDS.map(function (band) {
      var filter = filt(ac, band.type, band.f);
      if (band.q) filter.Q.value = band.q;
      filter.gain.value = 0;
      output.connect(filter); output = filter;
      return filter;
    });
    var on = settings.on && !settings.blocked;
    var dry = gain(ac, on ? 0 : 1), processed = gain(ac, on ? 1 : 0);
    var ceiling = ac.createWaveShaper(); ceiling.curve = ceilingCurve; ceiling.oversample = "4x";
    var centre = recentre(ac);
    // 20.0 : lorsque TraverseeImmersionWorklet est actif, son limiteur interne 4x + coupe-crête -1 dBTP évitent toute saturation post-EQ.
    var peakTrim = gain(ac, 1), peakLim = null;
    binding.peakInput = centre.output;
    peakTrim.gain.value = 0.9958;
    output.connect(centre.input);
    if (immersionNode) {
      binding.peakReducer = null;
      centre.output.connect(peakTrim);
      peakTrim.connect(ceiling);
      binding.latency = sceneLatency;
    } else {
      peakLim = ac.createDynamicsCompressor();
      binding.peakReducer = peakLim;
      peakLim.threshold.value = -0.2; peakLim.knee.value = 3.0; peakLim.ratio.value = 4.0; peakLim.attack.value = 0.002; peakLim.release.value = 0.040;
      centre.output.connect(peakLim); peakLim.connect(peakTrim); peakTrim.connect(ceiling);
      binding.latency = sceneLatency + .006;
    }
    ceiling.connect(processed); processed.connect(binding.output);
    var dryAlignment = ac.createDelay(.1); dryAlignment.delayTime.value = binding.latency; src.connect(dryAlignment); dryAlignment.connect(dry);
    dry.connect(binding.output);
    var lastAlignedFrames = sceneLatencyFrames;
    var lastWetActive = on;

    var monitor = mediaMonitor(ac, el, src, split6);
    var lastStreamSrc = "", lastStreamDur = 0;
    function checkStreamChange(forceReset) {
      if (!immersionNode) return;
      var sSrc = (el && (el.currentSrc || el.src)) || "";
      var sDur = (el && isFinite(el.duration) && el.duration > 0) ? Math.round(el.duration) : 0;
      var changed = false;
      if (forceReset && (lastStreamSrc || lastStreamDur > 0)) {
        changed = true;
      } else if (sSrc && lastStreamSrc && sSrc !== lastStreamSrc) {
        changed = true;
      } else if (sDur > 0 && lastStreamDur > 0 && Math.abs(sDur - lastStreamDur) >= 5) {
        changed = true;
      }
      if (changed) {
        try { immersionNode.port.postMessage({ streamReset: true }); } catch (e) {}
      }
      if (sSrc) lastStreamSrc = sSrc;
      if (sDur > 0) lastStreamDur = sDur;
    }
    var chain = {
      mode: "ms",
      watch: function () {
        checkStreamChange(false);
        monitor.watch();
      },
      resetStream: function () {
        checkStreamChange(true);
      },
      test: function () {},
      apply: function () {
        checkStreamChange(false);
        var s = settings;
        var pose = s.pose && s.pose.d > 0 ? s.pose : null;
        var distVal = Math.max(0.30, Math.min(1.10, (pose && isFinite(+pose.d) ? +pose.d : +s.dist) || 0.55));
        var poseXVal = pose && isFinite(+pose.x) ? Math.max(-0.28, Math.min(0.28, +pose.x)) : (isFinite(+s.headOffset) ? Math.max(-0.28, Math.min(0.28, +s.headOffset)) : 0);
        var xtcCalUsVal = isFinite(+s.xtcCalUs) ? Math.max(-60, Math.min(60, +s.xtcCalUs)) : 0;
        var rawHrtf = isFinite(+s.hrtfProfile) ? Math.round(+s.hrtfProfile) : -1;
        var hrtfProf = (rawHrtf >= 0 && rawHrtf <= 2) ? rawHrtf : (s.space === "aura" ? 2 : (s.cinema ? 1 : 0));
        var dAssist = (dolbyFit || dolbySteer) ? 1 : 0;
        var hOpen = !!(trackingBadge && trackingBadge.calOpen);
        var on = s.on && !s.blocked, imm = Math.max(0, Math.min(1, s.immersion || 0));
        var envDbNow = dolbyEnvelopeDb(s, on);
        var speechAmtNow = (immersionNode ? (calState.mode === "v66" ? 0.12 : 0) : 0.48) * Math.max(0, Math.min(1, s.voice || 0));
        var s8uCalOn = s.s8uCal !== false;
        var isLandNow = s.landscape !== false;
        var isNextOrCustomLight = calState.mode === "next" || calState.mode === "custom";
        var rawBassGain = 1.45 * Math.max(0, Math.min(1, s.bass || 0)) + (on ? currentLook().bass : 0);
        var postBassScale = (immersionNode && !s.external && rawBassGain > 0) ? (isNextOrCustomLight ? 0.25 : (calState.mode === "current" ? 0.45 : 0.55)) : 1.0;
        var appliedBassDb = rawBassGain * postBassScale;
        var spkHalfVal = isFinite(+s.spkHalf) && +s.spkHalf > 0.05 ? Math.max(0.10, Math.min(0.22, +s.spkHalf)) : 0;
        var impAtkMs = isFinite(+s.impactAttackMs) ? Math.max(3.0, Math.min(10.0, +s.impactAttackMs)) : 6.0;
        var impBodyMs = isFinite(+s.impactBodyMs) ? Math.max(40.0, Math.min(120.0, +s.impactBodyMs)) : 75.0;
        var strictRefOn = !!(s.ab && s.ab.strictRef);
        var roomEqOnVal = !!s.roomEqOn;
        var rEqSrc = Array.isArray(s.roomEq) && s.roomEq.length === 5 ? s.roomEq : null;
        var rEq0 = rEqSrc && isFinite(+rEqSrc[0]) ? Math.round(+rEqSrc[0] * 10) / 10 : 0;
        var rEq1 = rEqSrc && isFinite(+rEqSrc[1]) ? Math.round(+rEqSrc[1] * 10) / 10 : 0;
        var rEq2 = rEqSrc && isFinite(+rEqSrc[2]) ? Math.round(+rEqSrc[2] * 10) / 10 : 0;
        var rEq3 = rEqSrc && isFinite(+rEqSrc[3]) ? Math.round(+rEqSrc[3] * 10) / 10 : 0;
        var rEq4 = rEqSrc && isFinite(+rEqSrc[4]) ? Math.round(+rEqSrc[4] * 10) / 10 : 0;
        var respModeVal = isFinite(+s.respiration) ? Math.max(0, Math.min(2, Math.round(+s.respiration))) : 1;
        var nightModeOn = !!s.nightMode;
        var nBassDepthVal = isFinite(+s.neuralBassDepth) ? Math.max(0, Math.min(1.5, +s.neuralBassDepth)) : 1.0;
        var nVoiceRemixVal = isFinite(+s.neuralVoiceRemix) ? Math.max(0, Math.min(1.5, +s.neuralVoiceRemix)) : 1.0;
        var hearSig = s.hear ? ((+s.hear.lo || 0) + "," + (+s.hear.mid || 0) + "," + (+s.hear.hi || 0) + "," + (+s.hear.air || 0)) : "";
        var toneKey = (s.external ? "1" : "0") + "|" + (s.loud === false ? "0" : "1") + "|" + (isNextOrCustomLight ? "N" : "R") + "|" + Math.round((+s.vol || 0) * 2) + "|" + Math.round((+s.voice || 0) * 10) + "|" + hearSig;
        if (lastEQ !== toneKey) {
          lastEQ = toneKey;
          try {
            var tone = designTone(s, ac.sampleRate, calState.mode);
            if (!tone.g.every(isFinite)) throw new Error("courbe non calculable");
            cachedTonePdb = isFinite(tone.pdb) ? tone.pdb : 0;
            cachedTonePeakDb = (tone.resp && tone.resp.length) ? Math.max(0, Math.max.apply(null, tone.resp)) : Math.max(0, cachedTonePdb);
            eq.forEach(function (filter, i) { glide(ac, filter.gain, tone.g[i], 0.3); });
            bridge.report("eq", "Stéréo légère · " + tone.txt);
          } catch (error) { fault("timbre", error); }
        }
        // À volume bas (15–25 %, volDb <= -18 dB), ne pas écraser voix/air/espace avec une baisse plate
        // sur toute la bande : on garde la protection statique pleine à volume fort et on laisse le limiteur -1 dBTP gérer les crêtes.
        var volDbNow = isFinite(+s.vol) ? +s.vol : -6;
        var lowVolMarginScale = (isNextOrCustomLight && !s.external)
          ? Math.max(0.22, Math.min(1.0, (volDbNow + 30) / 20))
          : 1.0;
        var postMarginDb = (immersionNode && on && !strictRefOn)
          ? (isNextOrCustomLight
              ? Math.max(0, Math.min(8.5, Math.max(0, cachedTonePeakDb) * 0.65 * lowVolMarginScale + Math.max(0, appliedBassDb) * 0.55 + (imm > 0 ? 0.30 : 0)))
              : Math.max(0, Math.min(9.5, Math.max(0, cachedTonePeakDb) * 0.78 + Math.max(0, appliedBassDb) * 0.78 + (imm > 0 ? 0.55 : 0))))
          : 0;
        var tgtTrimGain = Math.min(0.9958, Math.pow(10, -postMarginDb / 20));
        if (Math.abs(tgtTrimGain - lastTrimGain) > 0.002) {
          lastTrimGain = tgtTrimGain;
          glide(ac, peakTrim.gain, tgtTrimGain, 0.25);
        }
        var extOffsetDb = Math.round((speechAmtNow * 3.1 + envDbNow * 0.28 + Math.max(0, appliedBassDb) * 0.22 - Math.min(3.5, postMarginDb)) * 100) / 100;
        var cpuTierNow = (typeof cpuGov !== "undefined" && cpuGov) ? (cpuGov.tier | 0) : 2;
        var calSig = calState.mode + "|" + (+calState.voiceBody || 1) + "|" + (+calState.sighDetail || 1) + "|" + (+calState.planeSep || 1) + "|" + (+calState.ambClarity || 1) + "|" + (+calState.subImpact || 1) + "|" + (+calState.impactAttack || 1) + "|" + (+calState.impactBody || 1) + "|" + (calState.dialoguePriority === false ? 0 : 1) + "|" + (+calState.hrtfProfile || 0) + "|" + Math.round(distVal * 100) + "|" + Math.round(spkHalfVal * 1000) + "|" + Math.round(poseXVal * 200) + "|" + Math.round(xtcCalUsVal) + "|" + hrtfProf + "|" + Math.round(impAtkMs * 10) + "|" + Math.round(impBodyMs) + "|" + dAssist + "|" + (hOpen ? 1 : 0) + "|" + (abState.match ? 1 : 0) + "|" + (abState.lock ? 1 : 0) + "|" + (strictRefOn ? 1 : 0) + "|" + extOffsetDb + "|" + (s8uCalOn ? 1 : 0) + "|" + (isLandNow ? 1 : 0) + "|" + (roomEqOnVal ? 1 : 0) + "|" + rEq0 + "," + rEq1 + "," + rEq2 + "," + rEq3 + "," + rEq4 + "|" + respModeVal + "|" + (nightModeOn ? 1 : 0) + "|" + cpuTierNow + "|" + Math.round(nBassDepthVal * 100) + "|" + Math.round(nVoiceRemixVal * 100);
        var key = lookName + "|" + dolbyEnv + "|" + dolbyFit + "|" + dolbySteer + "|" + tuneEnvOverride + "|" + userTune.env + "|" + s.rearCue + "|" + (s.on ? 1 : 0) + "|" + (s.blocked ? 1 : 0) + "|" + (s.landscape ? 1 : 0) + "|" + (s.external ? 1 : 0) + "|" + s.voice + "|" + s.immersion + "|" + s.bass + "|" + s.punch + "|" + s.room + "|" + (s.loud === false ? 0 : 1) + "|" + s.vol + "|" + hearSig + "|" + s.space + "|" + (monitor.surround ? 1 : 0) + "|" + (pose ? Math.round(200 * (+pose.x || 0)) + ":" + Math.round(20 * pose.d) : "") + "|" + calSig;
        if (key === lastSettings) return;
        lastSettings = key;
        centre.set(on && !strictRefOn && s.landscape && !s.external && s.space === "dolby" ? pose : null, spkHalfVal > 0.05 ? spkHalfVal : (s.geo && s.geo.spk > 0 ? +s.geo.spk : 0.155));
        var matrix = on && !strictRefOn && monitor.surround && s.landscape && !s.external && s.space === "dolby";
        glide(ac, autoIn.gain, matrix ? 0 : 1); glide(ac, ltIn.gain, matrix ? 1 : 0); glide(ac, surLtGain.gain, matrix ? 1 : 0);
        var wetActive = on && !strictRefOn;
        if (immersionNode) {
          var targetFrames = computeLightLatencyFrames(ac.sampleRate, true, calState.mode, !!protector);
          if (targetFrames !== lastAlignedFrames) {
            lastAlignedFrames = targetFrames;
            var targetLatSec = targetFrames / ac.sampleRate;
            binding.latency = targetLatSec;
            glide(ac, surAlign.delayTime, targetLatSec, 0.025);
            if (wetActive && lastWetActive) {
              dryAlignment.delayTime.setValueAtTime(targetLatSec, ac.currentTime);
            } else {
              glide(ac, dryAlignment.delayTime, targetLatSec, 0.025);
            }
          }
        }
        lastWetActive = wetActive;
        glide(ac, processed.gain, wetActive ? 1 : 0);
        glide(ac, dry.gain, wetActive ? 0 : 1);
        speech.set(speechAmtNow);
        // Évite le double plateau aigu +4 dB sur les côtés par-dessus l'élargissement HF déjà intégré au worklet.
        wide.set(s.landscape && !s.external ? imm * (immersionNode ? 0.25 : 1) : 0, s.external ? Math.pow(10, 4 * imm / 20) : 1);
        wide.envelop(envDbNow);
        wide.rearCue(null);   // 19.8 : la couleur « derrière » est posée dans le worklet, hors des impacts
        glide(ac, rumble.frequency, s.external ? 12 : (immersionNode ? 42 : 62));
        glide(ac, bass.frequency, s.external ? 76 : 104); bass.Q.value = s.external ? 0.85 : 0.85;
        glide(ac, bass.gain, appliedBassDb);
        var lkNow = on ? currentLook() : LOOKS.none;
        if (immersionNode && on && isNextOrCustomLight) {
          // Aura Next / Sur-Mesure gère déjà intégralement la signature Look avant son limiteur 4x True-Peak :
          // on neutralise l'étage Look post-worklet pour éviter double EQ et saturation de crête.
          look.set({ warm: 0, harsh: 0, pres: 0, air: 0 });
        } else {
          look.set(lkNow);
        }
        if (immersionNode) {
          if (immersionNode._calSig !== calSig) {
            immersionNode._calSig = calSig;
            try { immersionNode.port.postMessage({ cal: calState, dist: distVal, spkHalf: spkHalfVal, poseX: poseXVal, xtcCalUs: xtcCalUsVal, hrtfProfile: hrtfProf, impactAttackMs: impAtkMs, impactBodyMs: impBodyMs, strictRef: strictRefOn, dolbyAssist: dAssist, hudOpen: hOpen, abMatch: abState.match, abLock: abState.lock, abExtDb: extOffsetDb, s8uCal: s8uCalOn, landscape: isLandNow, roomEqOn: roomEqOnVal, roomEq: [rEq0, rEq1, rEq2, rEq3, rEq4], respiration: respModeVal, nightMode: nightModeOn, cpuQualityTier: cpuTierNow, neuralBassDepth: nBassDepthVal, neuralVoiceRemix: nVoiceRemixVal, streamAdapt: true }); } catch (e) {}
          }
          // Mode haut-parleurs actif en portrait ET paysage ; géométrie Dolby 2.0 dédiée au paysage.
          var spk = !s.external ? 1 : 0, immVal = on ? imm : 0, voiceVal = on ? Math.max(0, Math.min(1, s.voice || 0)) : 0, d20 = on && spk && s.landscape && s.space === "dolby" && !monitor.surround ? 1 : 0, volN = Math.max(0, Math.min(1, ((+s.vol || 0) + 36) / 36));
          var punchScale = 0.6 + 0.8 * Math.max(0, Math.min(1, s.punch === undefined ? 0.5 : +s.punch));
          var roomScale = 0.2 + 1.6 * Math.max(0, Math.min(1, s.room === undefined ? 0.5 : +s.room));
          var lk = lookName === "concert" ? { id: 5, imm: 1.18, bloom: 0.78, refl: 0.19, voice: 0.90, sub: 1.02 } : lookName === "voice" ? { id: 4, imm: 0.58, bloom: 0.20, refl: 0.02, voice: 1.38, sub: 0.52 } : lookName === "emotion" ? { id: 3, imm: 1.40, bloom: 0.96, refl: 0.26, voice: 1.32, sub: 1.24 } : lookName === "action" ? { id: 2, imm: 1.16, bloom: 0.72, refl: 0.07, voice: 1.18, sub: 1.20 } : lookName === "fantasy" ? { id: 1, imm: 1.24, bloom: 0.84, refl: 0.24, voice: 1.18, sub: 1.12 } : { id: 0, imm: 1.08, bloom: 0.70, refl: 0.14, voice: 1.12, sub: 1.08 };
          var lp = immersionNode._lp || (immersionNode._lp = [-1,-1,-1,-1,-1,-1,-1,-1,-1]);
          var v0 = Math.max(0, Math.min(1.5, immVal * lk.imm)), v1 = Math.max(0, Math.min(1.44, voiceVal * lk.voice)), v2 = Math.max(0, Math.min(1, on ? lk.bloom * punchScale * Math.min(1, immVal * 1.4) : 0)), v3 = Math.max(0, Math.min(1, on ? lk.refl * roomScale * immVal : 0)), v4 = Math.max(0, Math.min(0.5, on ? (spk ? 0.28 : 0.22) * lk.sub * Math.max(0, Math.min(1, s.bass || 0)) : 0)), v8 = on ? lk.id : 0;
          var pImm = immersionNode.parameters.get("immersion"), pVoice = immersionNode.parameters.get("voice"), pBloom = immersionNode.parameters.get("bloom"), pRefl = immersionNode.parameters.get("reflections"), pSub = immersionNode.parameters.get("subBody"), pSpk = immersionNode.parameters.get("speakerMode"), pD20 = immersionNode.parameters.get("dolby20"), pVol = immersionNode.parameters.get("volNorm"), pLk = immersionNode.parameters.get("lookMode");
          if (pImm && Math.abs(v0 - lp[0]) > 1e-4) { lp[0] = v0; glide(ac, pImm, v0, 0.05); } if (pVoice && Math.abs(v1 - lp[1]) > 1e-4) { lp[1] = v1; glide(ac, pVoice, v1, 0.05); } if (pBloom && Math.abs(v2 - lp[2]) > 1e-4) { lp[2] = v2; glide(ac, pBloom, v2, 0.05); } if (pRefl && Math.abs(v3 - lp[3]) > 1e-4) { lp[3] = v3; glide(ac, pRefl, v3, 0.05); } if (pSub && Math.abs(v4 - lp[4]) > 1e-4) { lp[4] = v4; glide(ac, pSub, v4, 0.05); } if (pSpk && spk !== lp[5]) { lp[5] = spk; pSpk.setValueAtTime(spk, ac.currentTime); } if (pD20 && d20 !== lp[6]) { lp[6] = d20; pD20.setValueAtTime(d20, ac.currentTime); } if (pVol && Math.abs(volN - lp[7]) > 1e-4) { lp[7] = volN; glide(ac, pVol, volN, 0.10); } if (pLk && v8 !== lp[8]) { lp[8] = v8; pLk.setValueAtTime(v8, ac.currentTime); }
        }
      }
    };
    chain.apply();
    return chain;
  }

  // Limitation douce stricte à -1,0 dBTP (0,89125) des crêtes post-EQ, sans anticipation.
  var ceilingCurve = new Float32Array(4097);
  for (var ci = 0; ci < ceilingCurve.length; ci++) {
    var x = ci / 2048 - 1, magnitude = Math.abs(x);
    ceilingCurve[ci] = Math.sign(x) * (magnitude < 0.880 ? magnitude : 0.880 + 0.01125 * Math.tanh((magnitude - 0.880) / 0.01125));
  }

  function build(el, useWorklet, binding) {
    var ac = ctx, src = binding.src;
    // Films en 5.1 : réduction stéréo standard (centre et arrières inclus) AVANT le traitement.
    // Sans ça, le traitement ne lisait que l'avant gauche et l'avant droit : le canal central
    // des dialogues et l'ambiance arrière disparaissaient.
    var stereoIn = ac.createGain();
    stereoIn.channelCount = 2; stereoIn.channelCountMode = "explicit"; stereoIn.channelInterpretation = "speakers";
    // Réduction automatique (autoIn) ; ou, en Aura 3D sur un vrai 5.1, réduction de l'avant seul
    // (manIn : G + 0,707 C, D + 0,707 C) pendant que les arrières vont sur la couche arrière.
    var autoIn = gain(ac, 1), manIn = gain(ac, 0), ltIn = gain(ac, 0);
    src.connect(autoIn); autoIn.connect(stereoIn); manIn.connect(stereoIn);
    // Canal des basses (LFE, 4e canal en 5.1) : la réduction standard le jette ; on le récupère
    // pour nourrir le grave reconstitué (explosions, musique). Silencieux sur une source stéréo.
    var split6 = ac.createChannelSplitter(6), lfe = gain(ac, 0.7);
    src.connect(split6); split6.connect(lfe, 3);
    // Détection d'une vraie piste 5.1 : le canal central (3e canal) n'est pas silencieux
    var fl = gain(ac, 1), fr = gain(ac, 1), front = ac.createChannelMerger(2);
    split6.connect(fl, 0); split6.connect(fr, 1); route(ac, split6, 2, 0.7071, fl); route(ac, split6, 2, 0.7071, fr);
    fl.connect(front, 0, 0); fr.connect(front, 0, 1); front.connect(manIn);
    // 17.6 : encodage Lt/Rt (Dolby Surround) d'un vrai 5.1 pour le Dolby Atmos de la tablette.
    // Lt = G + 0,707 C − 0,707 (0,872 AG + 0,490 AD) ; Rt = D + 0,707 C + 0,707 (0,490 AG + 0,872 AD)
    var ltL = gain(ac, 1), ltR = gain(ac, 1), ltM = ac.createChannelMerger(2);
    split6.connect(ltL, 0); route(ac, split6, 2, 0.7071, ltL); route(ac, split6, 4, -0.6164, ltL); route(ac, split6, 5, -0.3464, ltL);
    split6.connect(ltR, 1); route(ac, split6, 2, 0.7071, ltR); route(ac, split6, 4, 0.3464, ltR); route(ac, split6, 5, 0.6164, ltR);
    ltL.connect(ltM, 0, 0); ltR.connect(ltM, 0, 1); ltM.connect(ltIn); ltIn.connect(stereoIn);
    var surIn = ac.createChannelMerger(2), surConv = ac.createConvolver(), surOut = gain(ac, 0);
    split6.connect(surIn, 4, 0); split6.connect(surIn, 5, 1);
    // Le module « scène » retarde le son de 1 023 échantillons (analyse fréquentielle) : tout ce qui le
    // contourne (arrières 5.1, échos de la salle, harmoniques du grave) doit être retardé d'autant,
    // sinon il arrive AVANT le son direct (échos en avance, « punch » qui précède l'impact).
    var wlat = useWorklet ? 1023 / ac.sampleRate : 0;
    var surDelay = ac.createDelay(0.1); surDelay.delayTime.value = wlat;
    var gSur = gain(ac, 1);
    surConv.normalize = false; surConv.buffer = surroundIR(ac); surIn.connect(surDelay); surDelay.connect(surConv); surConv.connect(gSur); gSur.connect(surOut);

    var bed = ac.createGain();                  // lit stéréo : dialogues + directs + ambiance
    var setScene, rearMix = null;

    if (useWorklet) {
      var scene = binding.makeProcessor("aura-scene", { numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [6] });
      stereoIn.connect(scene);
      var split = ac.createChannelSplitter(6), direct = ac.createChannelMerger(2), amb = ac.createChannelMerger(2);
      // Ambiance arrière (Aura 3D) : retardée de 26 ms à gauche et 34 ms à droite, elle arrive après
      // celle des côtés et forme une couche à part, derrière toi (comme les enceintes arrière d'une salle)
      var rearL = gain(ac, 0), rearR = gain(ac, 0), rdl = ac.createDelay(0.05), rdr = ac.createDelay(0.05);
      rearMix = ac.createChannelMerger(2);
      rdl.delayTime.value = 0.026; rdr.delayTime.value = 0.034;
      scene.connect(split);
      split.connect(direct, 0, 0); split.connect(direct, 1, 1);
      var ambL = gain(ac, 1), ambR = gain(ac, 1), delay = ac.createDelay(0.05);
      split.connect(ambL, 2); split.connect(ambR, 3); ambR.connect(delay);
      split.connect(rearL, 4); split.connect(rearR, 5); rearL.connect(rdl); rearR.connect(rdr);
      rdl.connect(rearMix, 0, 0); rdr.connect(rearMix, 0, 1);
      ambL.connect(amb, 0, 0); delay.connect(amb, 0, 1);
      direct.connect(bed); amb.connect(bed);
      setScene = function (voice, imm, expand, external, rnd) {
        // Aura 3D : ambiance placée autour de toi, renforcée de +3 à +9 dB selon l'Immersion, et un peu
        // repoussée au fond quand la Salle est présente (-1,5 dB à fond : plus loin = moins fort)
        var gdb = rnd ? 1.5 + 4 * imm - (rnd.room || 0) : 4.5 * imm;
        if (rnd) rnd.dg = 1 / Math.pow(10, gdb / 20);          // le diffus arrière n'est pas renforcé
        scene.port.postMessage({ tablet: !external && settings.on && !settings.blocked, voice: voice, ambience: imm > 0.001 || !!rnd, expand: !!expand, render: rnd || null });
        var ga = Math.pow(10, gdb / 20);
        glide(ac, ambL.gain, ga); glide(ac, ambR.gain, ga);
        glide(ac, rearL.gain, rnd ? ga : 0); glide(ac, rearR.gain, rnd ? ga : 0);
        // Plus de décalage de l'ambiance droite (9 ms au casque) : la détection d'ambiance compte aussi
        // une part des sons placés d'un côté (et les attaques après un silence) ; décalée, cette part
        // creusait leur timbre (filtre en peigne) et faisait perdre jusqu'à 2,7 dB au côté le plus faible.
        delay.delayTime.setTargetAtTime(0, ac.currentTime, 0.05);
      };
    } else {
      var ms = msStage(ac);
      stereoIn.connect(ms.input); ms.output.connect(bed);
      setScene = function (voice) { ms.set(voice); };
    }

    var wide = widener(ac);
    binding.envelopeMix = wide.envelopeMix;
    var voiceChestNode = filt(ac, "peaking", 175), voiceWarmNode = filt(ac, "peaking", 290), voicePresNode = filt(ac, "peaking", 2050);
    voiceChestNode.Q.value = 0.95; voiceChestNode.gain.value = 0;
    voiceWarmNode.Q.value = 1.15; voiceWarmNode.gain.value = 0;
    voicePresNode.Q.value = 0.95; voicePresNode.gain.value = 0;
    bed.connect(voiceChestNode); voiceChestNode.connect(voiceWarmNode); voiceWarmNode.connect(voicePresNode); voicePresNode.connect(wide.input);

    // ---------------- Mode Cinéma
    var hall = ac.createConvolver(); hall.normalize = true; hall.buffer = hallIR(ac);
    // Plan du fond (Aura 3D) : réverbération lointaine de l'ambiance (jamais des voix), à niveau
    // maîtrisé (réponse ramenée à une énergie de 1, pas de normalisation automatique)
    var farIn = gain(ac, 0), farHp = filt(ac, "highpass", 200), far = ac.createConvolver(), farOut = gain(ac, 1);
    far.normalize = false;
    far.buffer = hallIRNormalized(ac);
    farIn.connect(farHp); farHp.connect(far); far.connect(farOut);
    var hallSend = gain(ac, 0), hallHp = filt(ac, "highpass", 200), hallOut = gain(ac, 1);
    hallSend.connect(hallHp); hallHp.connect(hall); hall.connect(hallOut);
    var bin = gain(ac, 0), wideOut = gain(ac, 1);
    wide.output.connect(wideOut);
    function speaker(azimuth) {      // enceinte virtuelle pour la spatialisation 3D au casque
      var p = ac.createPanner();
      p.panningModel = "HRTF"; p.distanceModel = "inverse"; p.refDistance = 1;
      var r = azimuth * Math.PI / 180;
      if (p.positionX) { p.positionX.value = Math.sin(r); p.positionY.value = 0; p.positionZ.value = -Math.cos(r); }
      else p.setPosition(Math.sin(r), 0, -Math.cos(r));
      p.connect(bin);
      return p;
    }
    if (useWorklet) {
      var sd = ac.createChannelSplitter(2), sa = ac.createChannelSplitter(2);
      direct.connect(sd); amb.connect(sa);
      sd.connect(speaker(-30), 0); sd.connect(speaker(30), 1);       // gauche/droite devant toi
      sa.connect(speaker(-110), 0); sa.connect(speaker(110), 1);     // ambiance autour
      amb.connect(hallSend);                                         // la salle ne reçoit pas les voix
      amb.connect(farIn);                                            // plan du fond : l'ambiance seulement
    } else {
      var sb = ac.createChannelSplitter(2); bed.connect(sb);
      sb.connect(speaker(-30), 0); sb.connect(speaker(30), 1);
      var bedToHall = ac.createGain();
      route(ac, sb, 0, 0.35, bedToHall);
      route(ac, sb, 1, -0.35, bedToHall);
      bedToHall.connect(hallSend);
    }
    var cineLevel = 0, lastOn = null, lastApplied = null;

    // Grave reconstitué : grave mono -> harmoniques (selon les chocs si possible) -> 150-600 Hz
    // Grave reconstitué en stéréo (avant : en mono, ce qui ramenait tout le bas de l'image au centre)
    var mono = ac.createGain(); mono.channelCount = 2; mono.channelCountMode = "explicit"; mono.channelInterpretation = "speakers";
    var lp1 = filt(ac, "lowpass", 120), lp2 = filt(ac, "lowpass", 120), hp = filt(ac, "highpass", 150), lp3 = filt(ac, "lowpass", 600);
    stereoIn.connect(mono); lfe.connect(mono); mono.connect(lp1); lp1.connect(lp2);
    var bassOut = gain(ac, 1), setBass;
    if (useWorklet) {
      var punch = binding.makeProcessor("aura-punch", { numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [2] });
      lp2.connect(punch); punch.connect(hp);
      setBass = function (bass, p) { punch.port.postMessage({ tablet: !settings.external, base: bass * 1.5, punch: p * 1.2 }); };
    } else {
      var shaper = ac.createWaveShaper(); shaper.curve = absCurve();
      var bg = gain(ac, 0); lp2.connect(shaper); shaper.connect(bg); bg.connect(hp);
      setBass = function (bass) { glide(ac, bg.gain, bass * 1.5); };
    }
    hp.connect(lp3); lp3.connect(bassOut);

    var sum = ac.createGain();
    // Espace sur haut-parleurs (Aura 3D) : scène et salle y passent ; le reste est retardé d'autant
    var space = speakerSpace(ac), align = ac.createDelay(0.02);
    // Salle virtuelle (Aura 3D) : échos des murs, du plafond, du sol et du fond, rendus pour chaque
    // oreille. Plans en profondeur : les voix (centre) n'y entrent qu'à moitié, elles restent au
    // premier plan, nettes ; les bruitages y entrent en entier (plan du milieu).
    var refl = ac.createConvolver(); refl.normalize = false; refl.buffer = roomIR(ac);
    var reflOut = gain(ac, 0);
    // L'ambiance arrive déjà alignée par la FFT. Le signal direct garde son attaque.
    if (useWorklet) amb.connect(refl);
    refl.connect(reflOut); reflOut.connect(space.input);
    align.delayTime.value = Math.round(XTC_DELAY * ac.sampleRate) / ac.sampleRate;
    var hallDirect = gain(ac, 1), hallRear = ac.createConvolver(), hallUp = ac.createConvolver(), hallRearOut = gain(ac, 0), hallUpOut = gain(ac, 0);
    hallRear.normalize = false; hallRear.buffer = hallRearIR(ac); hallUp.normalize = false; hallUp.buffer = hallHeightIR(ac);
    hallOut.connect(hallDirect); hallOut.connect(hallRear); hallOut.connect(hallUp);
    // portes de sortie des réponses qui changent avec les indices derrière / au-dessus
    var gRear = gain(ac, 1), gUp = gain(ac, 1);
    hallRear.connect(gRear); gRear.connect(hallRearOut); hallUp.connect(gUp); gUp.connect(hallUpOut);
    function swapIRs() {
      [gRear, gUp, gSur].forEach(function (g) { glide(ac, g.gain, 0, 0.01); });
      setTimeout(function () {
        if (binding.closed) return;
        hallRear.buffer = hallRearIR(ac); hallUp.buffer = hallHeightIR(ac); surConv.buffer = surroundIR(ac);
        setTimeout(function () { [gRear, gUp, gSur].forEach(function (g) { glide(ac, g.gain, 1, 0.05); }); }, 80);
      }, 60);
    }
    wideOut.connect(space.input); hallDirect.connect(space.input); hallRearOut.connect(space.input); hallUpOut.connect(space.input);
    surOut.connect(space.input); if (rearMix) rearMix.connect(space.input); farOut.connect(space.input); space.output.connect(sum);
    // grave virtuel : ses harmoniques mettent ≈ 15 ms de plus à s'établir (bandes étroites) -> avancé d'autant
    var bassDelay = ac.createDelay(0.1); bassDelay.delayTime.value = useWorklet ? Math.max(0, wlat - 0.015) : 0;
    bin.connect(align); bassOut.connect(bassDelay); bassDelay.connect(align); align.connect(sum);
    


    var limiter = ac.createDynamicsCompressor();
    // Sécurité seulement : n'agit que sur les crêtes au-dessus de -0,3 dB (pas de compression audible)
    limiter.threshold.value = -1; limiter.knee.value = 0; limiter.ratio.value = 20; limiter.attack.value = 0.001; limiter.release.value = 0.05;
    // Écrêteur doux final : le limiteur du navigateur peut laisser passer de courtes crêtes ;
    // ici rien ne dépasse 0,98, et au-dessus de 0,8 la courbe s'arrondit au lieu de grésiller.
    var pre = gain(ac, 0.5), clip = ac.createWaveShaper(), post = gain(ac, 1);
    var curve = new Float32Array(4096);
    for (var ci = 0; ci < 4096; ci++) {
      var x = (ci / 2047.5 - 1) * 2, ax = Math.abs(x);
      curve[ci] = (x < 0 ? -1 : 1) * (ax < 0.85 ? ax : 0.85 + 0.04125 * Math.tanh((ax - 0.85) / 0.04125));
    }
    clip.curve = curve; clip.oversample = "4x";
    // Timbre (son plein à bas volume, écoute personnelle) : égaliseur lisse sur tout le son traité
    var eqNodes = EQ_BANDS.map(function (b) { var n = filt(ac, b.type, b.f); if (b.q) n.Q.value = b.q; n.gain.value = 0; return n; });
    for (var en = 1; en < eqNodes.length; en++) eqNodes[en - 1].connect(eqNodes[en]);
    // Sur tablette, libérer de la marge dans l’infragrave, après la dérivation des harmoniques.
    // La sortie externe conserve le registre grave du programme.
    var rumble = filt(ac, "highpass", settings.external ? 12 : 52);
    rumble.Q.value = -3.0103; // Web Audio exprime le Q du passe-haut en dB.
    var look = lookStage(ac);
    // Calibration acoustique 4 HP Galaxy Tab S8 Ultra (série, zéro filtrage en peigne, actif uniquement en Next/Sur-Mesure sur HP)
    var s8uDefs = [
      { f: 96, q: 1.25, db: 1.0 },
      { f: 520, q: 1.20, db: 0.6 },
      { f: 1450, q: 2.20, db: -1.4 },
      { f: 2850, q: 2.00, db: -1.3 },
      { f: 3900, q: 1.50, db: 0.9 }
    ];
    var s8uNodes = s8uDefs.map(function (d) {
      var n = filt(ac, "peaking", d.f);
      n.Q.value = d.q;
      n.gain.value = 0;
      return n;
    });
    for (var s8i = 1; s8i < s8uNodes.length; s8i++) s8uNodes[s8i - 1].connect(s8uNodes[s8i]);
    sum.connect(rumble); rumble.connect(look.input); look.output.connect(s8uNodes[0]); s8uNodes[s8uNodes.length - 1].connect(eqNodes[0]);
    var lfeFilter = filt(ac, "lowpass", 110), lfeDirect = gain(ac, 0);
    lfeFilter.Q.value = -3.0103;
    var lfeAlign = ac.createDelay(0.1);
    lfeAlign.delayTime.value = wlat;
    lfe.connect(lfeFilter); lfeFilter.connect(lfeAlign); lfeAlign.connect(lfeDirect); lfeDirect.connect(align);
    var eqOut = eqNodes[eqNodes.length - 1], lastTone = "", vbMul = 1;
    // le même égaliseur sur le son d'origine qui sert d'étalon à la compensation de niveau : elle ne
    // voit ainsi pas le timbre (sinon elle baissait tout le son, voix comprises, pour compenser un renfort)
    var refEq = EQ_BANDS.map(function (b) { var n = filt(ac, b.type, b.f); if (b.q) n.Q.value = b.q; n.gain.value = 0; return n; });
    for (var rq = 1; rq < refEq.length; rq++) refEq[rq - 1].connect(refEq[rq]);
    var lim = null, limLatency = 0, lastLow = 0;
    binding.peakInput = eqOut;
    binding.peakReducer = useWorklet ? null : limiter;
    if (useWorklet) {
      // Limiteur à deux bandes avec anticipation (voir AuraLimit)
      lim = binding.makeProcessor("aura-limit", { numberOfInputs: 2, numberOfOutputs: 1, outputChannelCount: [2] });
      eqOut.connect(lim, 0, 0); lim.connect(post);
      // 2e entrée : le son d'origine (réduit en stéréo, passé par le même timbre), pour la compensation de niveau
      var refIn = ac.createGain(); refIn.channelCount = 2; refIn.channelCountMode = "explicit"; refIn.channelInterpretation = "speakers";
      src.connect(refIn); refIn.connect(refEq[0]); refEq[refEq.length - 1].connect(lim, 0, 1);
      limLatency = 2 * Math.max(16, Math.round(0.004 * ac.sampleRate));
    } else {
      eqOut.connect(limiter);
      limiter.connect(pre); pre.connect(clip); clip.connect(post);
      limLatency = Math.round(0.006 * ac.sampleRate);
    }
    // « Son normal » = le son d'origine : voie directe sans aucun traitement, retardée du même temps
    // que le traitement pour que la comparaison ne saute pas.
    var wetOut = gain(ac, settings.on ? 1 : 0), dryOut = gain(ac, settings.on ? 0 : 1), dryDelay = ac.createDelay(0.1);
    // 1 023 échantillons : le retard exact du module « scène » (mesuré ; 1 024 décalait d'un échantillon)
    dryDelay.delayTime.value = ((useWorklet ? 1023 : 0) + limLatency + Math.round(XTC_DELAY * ac.sampleRate)) / ac.sampleRate;
    binding.latency = dryDelay.delayTime.value;
    post.connect(wetOut); wetOut.connect(binding.output);
    src.connect(dryDelay); dryDelay.connect(dryOut); dryOut.connect(binding.output);

    var monitor = mediaMonitor(ac, el, src, split6);

    var testSrc = null, testMode = null, tourBufs = {}, tourWait = false, lastCue = cueSel.rear + ":" + cueSel.up;
    var roomEstimate = 0, earlySend = 0, farSend = 0, lateSend = 0;
    function blendRoom() {
      var tablet = !settings.external && useWorklet;
      var scale = tablet ? (1 - 0.82 * roomEstimate) / Math.max(1, (earlySend + farSend + lateSend) / 0.42) : 1;
      glide(ac, reflOut.gain, earlySend * scale, 0.12);
      glide(ac, farIn.gain, farSend * scale, 0.18);
      glide(ac, hallSend.gain, lateSend * scale, 0.18);
    }
    if (useWorklet) scene.port.onmessage = function (event) {
      if (binding.closed || settings.external || !settings.on || settings.blocked) return;
      roomEstimate = event.data.room;
      blendRoom();
      punch.port.postMessage({ vocal: event.data.voice });
    };
    var chain = {
      mode: useWorklet ? "center" : "ms",
      test: function (on, mode) {
        mode = mode === "tour" || cueTest(mode) ? mode : "lr";
        var key = mode === "tour" ? "tour" + cueSel.rear + cueSel.up : mode;
        if (testSrc && (!on || key !== testMode)) { try { testSrc.stop(); } catch (e) {} testSrc.disconnect(); testSrc = null; }
        if (!on || testSrc) return;
        if (ac.state !== "running") ac.resume().catch(function () {});
        if (mode !== "lr" && !tourBufs[key]) {
          if (!tourWait) { tourWait = true; tourBuffer(ac, mode === "tour" ? null : cueTest(mode)).then(function (b) { tourBufs[key] = b; tourWait = false; }); }
          return;                                 // prêt dans un instant : la prochaine passe le jouera
        }
        testMode = key;
        testSrc = ac.createBufferSource(); testSrc.buffer = mode === "lr" ? testBuffer(ac) : tourBufs[key]; testSrc.loop = true;
        testSrc.connect(space.input); testSrc.start(); report(mode === "lr" ? "test" : "tour");
      },
      apply: function () {
        var on = settings.on && !settings.blocked, s = settings;
        var s8uCalOn = s.s8uCal !== false;
        var isNextOrCustom = calState.mode === "next" || calState.mode === "custom";
        var isCustomCal = calState.mode === "custom";
        var stamp = JSON.stringify([s, lookName, monitor.surround, dolbyEnv, tuneEnvOverride, userTune.env, s8uCalOn, calState.mode, calState.voiceBody, calState.planeSep, calState.ambClarity, calState.subImpact]);
        if (stamp === lastApplied && cineLevel === (s.cinema ? 1 : 0)) return;
        // Ouverture progressive du Mode Cinéma (≈ 2 s) ; « son normal » coupe et rétablit d'un coup.
        cineLevel += ((s.cinema ? 1 : 0) - cineLevel) * 0.5;
        if (Math.abs(cineLevel - (s.cinema ? 1 : 0)) < 0.02) cineLevel = s.cinema ? 1 : 0;
        var k = on ? cineLevel : 0;
        var tc = on !== lastOn ? 0.02 : 0.25; lastOn = on;
        function mix(user, cine) { return user + (cine - user) * k; }
        function to(param, v) { param.setTargetAtTime(v, ac.currentTime, tc); }
        // « Son normal » / « Aura : non » en premier : voie directe, aucun traitement. Rien de ce qui
        // suit ne peut empêcher ce passage.
        to(wetOut.gain, on ? 1 : 0); to(dryOut.gain, on ? 0 : 1);

        var vCharRaw = Math.max(0.50, Math.min(1.80, +calState.voiceBody || 1.0));
        var vCharDelta = on ? (vCharRaw - 1.0) : 0.0;
        var calVoiceMul = on ? Math.max(0.75, Math.min(1.38, 1.0 + 0.32 * vCharDelta)) : 1.0;
        var calSepMul = (on && isCustomCal) ? (0.75 + 0.25 * calState.planeSep) : 1.0;
        var calAmbMul = (on && isCustomCal) ? (0.70 + 0.30 * calState.ambClarity) : 1.0;
        var calSubMul = (on && isCustomCal) ? (0.65 + 0.35 * calState.subImpact) : 1.0;
        var vBodyDelta = on ? (vCharDelta + (calState.mode === "v66" ? -0.18 : 0.0)) : 0.0;
        glide(ac, voiceChestNode.gain, on ? Math.max(-3.2, Math.min(3.8, 3.8 * vBodyDelta)) : 0, 0.05);
        glide(ac, voiceWarmNode.gain, on ? Math.max(-2.4, Math.min(2.8, 2.8 * vBodyDelta)) : 0, 0.05);
        glide(ac, voicePresNode.gain, on ? Math.max(-1.8, Math.min(2.2, 2.4 * vCharDelta)) : 0, 0.05);

        var lkDef = on ? currentLook() : LOOKS.none;
        look.set(lkDef);
        var lookVoiceScale = on ? (lookName === "voice" ? 1.24 : lookName === "concert" ? 0.90 : lookName === "action" ? 1.14 : lookName === "emotion" ? 1.20 : 1.04) : 1.0;
        var lookRoomScale = on ? (lookName === "voice" ? 0.25 : lookName === "action" ? 0.65 : lookName === "emotion" ? 1.25 : lookName === "fantasy" ? 1.20 : lookName === "concert" ? 1.28 : 1.0) : 1.0;
        var lookWideScale = (on ? (lookName === "voice" ? 0.65 : lookName === "emotion" ? 1.20 : lookName === "concert" ? 1.16 : lookName === "fantasy" ? 1.12 : 1.0) : 1.0) * calSepMul;
        var lookPunchScale = on ? (lookName === "voice" ? 0.52 : lookName === "action" ? 1.36 : lookName === "emotion" ? 1.22 : lookName === "fantasy" ? 1.12 : 1.0) : 1.0;
        var lookBassShift = on ? Math.max(-0.22, Math.min(0.28, (lkDef.bass || 0) * 0.08)) : 0;

        var imm = on ? Math.max(0, Math.min(1.15, mix(s.immersion || 0, 1) * (lookName === "voice" ? 0.68 : 1.0))) : 0;
        // « Comparer sans Aura 3D » (pendant le réglage) : le même son d'essai, haut-parleurs nus
        var speakers = on && s.landscape && !s.external, aura3d = speakers && s.space === "aura" && !(s.test && s.cmpOff);
        // Position de la tête : suivie par la caméra quand elle te voit, sinon distance réglée
        var pz = s.pose && s.pose.d > 0 ? { x: +s.pose.x || 0, d: +s.pose.d } : { x: 0, d: +s.dist || 0.55 };
        var render = aura3d && useWorklet;
        var rc = s.rearCue >= 0 && s.rearCue <= 3 ? s.rearCue : -1, uc = s.upCue >= 0 && s.upCue <= 3 ? s.upCue : -1;
        var testCue = s.test ? /^(rear|up)([0-3])$/.exec(s.testMode || "") : null;
        if (testCue && testCue[1] === "rear") rc = +testCue[2];
        if (testCue && testCue[1] === "up") uc = +testCue[2];
        var rearOn = render && rc >= 0, upOn = render && uc >= 0;
        var ck = Math.max(rc, 0) + ":" + Math.max(uc, 0);
        if (ck !== lastCue) {                    // indices changés : réponses de la salle et du 5.1 refaites
          lastCue = ck; cueSel.rear = Math.max(rc, 0); cueSel.up = Math.max(uc, 0);
          swapIRs();
        }
        var layers = 2 + (rearOn ? 1 : 0) + (upOn ? 1 : 0);
        var rearAmt = rearOn ? 0.6 + 0.4 * imm : 0, upAmt = upOn ? 0.5 + 0.5 * imm : 0;
        setScene(on ? Math.max(0, Math.min(1.30, (s.voice || 0) * lookVoiceScale * calVoiceMul)) : 0, useWorklet ? imm : 0, on && k > 0.5, !!s.external,
          render ? { spread: 1.3 + 2.7 * imm * lookWideScale, gamma: 1 - 0.35 * imm, exag: 0.8 * imm * lookWideScale, amb: (80 + 25 * imm) * Math.PI / 180, x: pz.x, d: pz.d,
                     rear: rearAmt, height: upAmt, rearAmb: rearOn ? 0.35 + 0.2 * imm : 0,
                     rearCue: REAR_CUES[cueSel.rear], upCue: UP_CUES[cueSel.up], room: s.room >= 0 && s.room <= 1 ? s.room : 0.5 } : null);
        var sur = rearOn && monitor.surround;
        // 17.6 : Dolby Atmos de la tablette + vrai 5.1 : stéréo encodée Lt/Rt (arrières en opposition de phase).
        var matrix = !sur && monitor.surround && speakers && !aura3d && s.space === "dolby";
        to(autoIn.gain, sur || matrix ? 0 : 1); to(manIn.gain, sur ? 1 : 0); to(surOut.gain, sur ? 1 : 0);
        to(ltIn.gain, matrix ? 1 : 0);
        // Salle (curseur « Salle ») : échos de -12 dB (Salle 50 %, Immersion 50 %) à -3 dB (tout à fond)
        var room = s.room >= 0 && s.room <= 1 ? s.room : 0.5;
        earlySend = speakers && useWorklet ? room * imm * lookRoomScale * calAmbMul * (render ? 0.48 : 0.38) : 0;
        // Haut-parleurs à l'horizontale : espace « Dolby » (Dolby Atmos spatialise ; on ouvre juste
        // un peu les côtés) ou « Aura 3D » (annulation de diaphonie, Dolby Atmos coupé).
        // Casque : pas de diaphonie à compenser, on ouvre simplement les côtés (jusqu'à +4 dB).
        var rawHrtfB = isFinite(+s.hrtfProfile) ? Math.round(+s.hrtfProfile) : -1;
        var hrtfProfB = (rawHrtfB >= 0 && rawHrtfB <= 2) ? rawHrtfB : (s.space === "aura" ? 2 : (s.cinema ? 1 : 0));
        var hrtfWideMul = (on && s.external && isNextOrCustom) ? (hrtfProfB === 2 ? 1.24 : (hrtfProfB === 1 ? 1.12 : 0.94)) : 1.0;
        wide.set(speakers && !aura3d ? imm * lookWideScale : 0, on && s.external ? Math.pow(10, 4 * imm * lookWideScale * hrtfWideMul / 20) : 1);
        wide.envelop(dolbyEnvelopeDb(s, on));
        // Rendu 3D : le son est déjà calculé pour chaque oreille, l'annulation doit être complète.
        // Sans modules (repli) : annulation dosée par l'Immersion ; son d'essai : effet franc.
        var spkHalfB = isFinite(+s.spkHalf) && +s.spkHalf > 0.05 ? Math.max(0.10, Math.min(0.22, +s.spkHalf)) : (s.geo && s.geo.spk > 0 ? +s.geo.spk : 0.155);
        var geo = { spk: spkHalfB, head: s.geo && s.geo.head > 0 ? +s.geo.head : 0.0875 };
        if (aura3d) space.setPose(pz, geo);
        space.set(aura3d ? (render ? 1 : (s.test ? Math.max(imm, 0.85) : imm)) : 0, tc);
        // Calibration 4 HP Tab S8 Ultra (actif en Next/Sur-Mesure sur haut-parleurs, portrait 0.82x, paysage 1.0x)
        var s8uActive = on && !s.external && s8uCalOn && isNextOrCustom;
        var s8uMix = s8uActive ? (s.landscape === false ? 0.82 : 1.0) : 0;
        for (var s8j = 0; s8j < s8uNodes.length; s8j++) {
          glide(ac, s8uNodes[s8j].gain, s8uDefs[s8j].db * s8uMix, 0.06);
        }
        // Confinement des harmoniques de grave reconstitué sous 250 Hz sur HP en Next/Sur-Mesure pour ne pas voiler les voix
        glide(ac, hp.frequency, s8uActive ? 112 : 150, 0.06);
        glide(ac, lp3.frequency, s8uActive ? 250 : 600, 0.06);
        // Plafond du grave : sur haut-parleurs, ce que la tablette ne peut pas reproduire ne doit
        // pas faire baisser le reste ; au casque, le grave a plus de place.
        to(rumble.frequency, s.external ? 12 : (s8uActive ? 68 : 52));
        to(lfeDirect.gain, on && s.external ? 0.5 : 0);
        var low = s.external ? 0.84 : 0.485;
        if (lim && low !== lastLow) { lastLow = low; lim.port.postMessage({ low: low }); }
        // Timbre : refait seulement quand le volume, la sortie ou ta correction changent. En cas
        // d'erreur : égaliseur à plat (son sans timbre), le reste du réglage continue.
        var tk = [s.external ? 1 : 0, s.loud === false ? 0 : 1, Math.round((+s.vol || 0) * 2) / 2, JSON.stringify(s.hear || null)].join("|");
        if (tk !== lastTone) {
          lastTone = tk;
          try {
            var tn = designTone(s, ac.sampleRate);
            if (!tn.g.every(isFinite) || !isFinite(tn.pdb) || !isFinite(tn.vb)) throw new Error("courbe non calculable");
            eqNodes.concat(refEq).forEach(function (nd, i) { nd.gain.cancelScheduledValues(ac.currentTime); nd.gain.setTargetAtTime(tn.g[i % tn.g.length], ac.currentTime, 0.3); });
            vbMul = Math.pow(10, tn.vb / 20);
            try { bridge.report("eq", tn.txt); } catch (e) {}
          } catch (e) {
            fault("timbre", e);
            eqNodes.concat(refEq).forEach(function (nd) { nd.gain.cancelScheduledValues(ac.currentTime); nd.gain.setTargetAtTime(0, ac.currentTime, 0.05); });
            vbMul = 1;
          }
        }
        var bassScale = vbMul * (s.external ? 0.18 : 1) * calSubMul;
        var bassDrive = Math.max(0, Math.min(1.25, mix(s.bass, Math.max(s.bass, 0.65)) + lookBassShift));
        var punchDrive = Math.max(0, Math.min(1.35, mix(s.punch || 0, 0.85) * lookPunchScale));
        setBass(on ? bassDrive * bassScale : 0, on ? punchDrive * bassScale : 0);
        // Plus aucune compression : elle écrasait la dynamique du film (impression de son
        // « compressé »). Le compresseur reste neutre ; seule la sécurité anti-saturation agit.


        // Salle virtuelle, et au casque : spatialisation 3D à la place de l'élargissement simple.
        // Aura 3D : un peu de salle en permanence (nourrie par l'ambiance, jamais par les voix), sa queue
        // répartie derrière toi et au-dessus ; ailleurs : seulement en Mode Cinéma, comme avant.
        // Plan du fond : l'ambiance a sa réverbération lointaine (jamais les voix), d'autant plus que la
        // Salle est présente ; elle est aussi un peu baissée (plus loin = moins fort, voir setScene).
        // réverbération lointaine de l'ambiance : de -14 dB (Salle 50 %, Immersion 50 %) à -6 dB (à fond)
        farSend = render ? room * imm * 0.16 * lookRoomScale * calAmbMul : 0;
        lateSend = Math.max(rearOn || upOn ? 0.05 + 0.12 * imm : 0, 0.25 * k) * lookRoomScale * calAmbMul;
        if (!s.external && useWorklet) lateSend *= room;
        blendRoom();
        to(hallDirect.gain, rearOn || upOn ? 0 : 1);
        to(hallRearOut.gain, rearOn ? (upOn ? 0.85 : 1) : 0);
        to(hallUpOut.gain, upOn ? (rearOn ? 0.55 : 1) : 0);
        var b = on && s.external ? k : 0;
        to(bin.gain, b); to(wideOut.gain, 1 - b);
        var abEstDb = (on && isNextOrCustom && abState.match) ? Math.max(-4.5, Math.min(1.5, -(0.65 * imm + 0.35 * Math.max(0, vBodyDelta)))) : 0;
        lastImmersionStats = { abGainDb: Math.round(abEstDb * 10) / 10, scene: s.space === "aura" ? "Aura 3D" : "Cinéma" };
        reportAbTelemetry(lastImmersionStats);
        if (trackingBadge && trackingBadge.syncSceneBadge) trackingBadge.syncSceneBadge();
        lastApplied = stamp;
      },
      watch: monitor.watch
    };
    chain.apply();
    return chain;
  }

  function mediaMonitor(ac, el, src, split) {
    if (!split) { split = ac.createChannelSplitter(6); src.connect(split); }
    var meters = [];
    for (var channel = 0; channel < 6; channel++) {
      var meter = ac.createAnalyser();
      meter.fftSize = 2048;
      split.connect(meter, channel);
      meters.push(meter);
    }
    var probeC = meters[2], bufC = new Float32Array(2048), buf = new Float32Array(2048);
    var watchedSource = null, silentChecks = 0, lastTime = -1, heard = false, surroundTicks = 0;
    function hasSignal(samples, threshold) {
      for (var i = 0; i < samples.length; i++) {
        if (Math.abs(samples[i]) >= threshold) return true;
      }
      return false;
    }
    var monitor = {
      surround: false,
      watch: function () {
        var current = el.currentSrc || el.src || "";
        if (current !== watchedSource) {
          watchedSource = current; monitor.surround = false; heard = false; silentChecks = 0; lastTime = -1; surroundTicks = 0;
        }
        if (el.paused || el.muted || el.volume === 0 || el.currentTime === lastTime) { lastTime = el.currentTime; silentChecks = 0; return; }
        if (ac.state !== "running") {
          ac.resume().catch(function () {});
          lastTime = el.currentTime;
          silentChecks = 0;
          return;
        }
        lastTime = el.currentTime;
        // Ne lire meters[0] qu'une fois tant que du son est détecté (évite de scanner jusqu'à 6 AnalyserNode toutes les 500 ms).
        meters[0].getFloatTimeDomainData(buf);
        var active = hasSignal(buf, 1e-5);
        var checkedC = false;
        if (!active && (!heard || silentChecks >= 37)) {
          for (var channel = 1; channel < meters.length && !active; channel++) {
            var samples = channel === 2 ? bufC : buf;
            meters[channel].getFloatTimeDomainData(samples);
            if (channel === 2) checkedC = true;
            active = hasSignal(samples, 1e-5);
          }
        }
        // Son bloqué par le site : la source ne donne que des zéros DÈS le début. Un silence du film
        // (générique, écran noir) après du vrai son n'est pas une alerte : il faut alors 20 s de rien.
        if (active) { heard = true; silentChecks = 0; }
        else if (++silentChecks === (heard ? 40 : 12)) {
          if (!heard && safe(el) === "cors" && current.indexOf("http") === 0 && (!triedShare || triedShare.get(el) !== current)) {
            report("asking");
            tryShare(el, function (ok) {
              if (!ok) {
                report("silent");
                try { bridge.report("cors", mediaHost(el)); } catch (e) {}
              }
            });
          } else {
            report("silent");
          }
        }
        if (!monitor.surround) {
          if (checkedC) {
            if (hasSignal(bufC, 1e-4)) { monitor.surround = true; report("surround"); }
          } else if (surroundTicks < 6 || (surroundTicks & 3) === 0) {
            probeC.getFloatTimeDomainData(bufC);
            if (hasSignal(bufC, 1e-4)) { monitor.surround = true; report("surround"); }
          }
          surroundTicks++;
        }
      }
    };
    return monitor;
  }

  // Ne brancher que ce que le navigateur nous laissera entendre.
  function safe(el) {
    if (el.mediaKeys) return "drm";
    var s = el.currentSrc || el.src || "";
    if (!s) return null;
    if (s.indexOf("blob:") === 0 || s.indexOf("data:") === 0) return "ok";   // lecteurs modernes (MSE)
    try { if (new URL(s, location.href).origin === location.origin) return "ok"; } catch (e) { return "cors"; }
    if (el.crossOrigin && el.readyState >= 2) return "ok";
    return "cors";
  }

  var seen = typeof WeakSet === "function" ? new WeakSet() : null;
  function mediaHost(el) {
    try { return new URL(el.currentSrc || el.src, location.href).hostname; } catch (e) { return host; }
  }

  /**
   * Vidéo servie par un autre site sans autorisation de partage : on demande au serveur s'il
   * l'accepte (petite requête de 2 octets). Si oui, on recharge la vidéo en mode « partage
   * autorisé » et on reprend au même instant ; le son devient alors traitable. Si le serveur
   * refuse, ou si la vidéo ne se recharge pas, on remet tout comme avant : jamais de vidéo cassée.
   */
  var triedShare = typeof WeakMap === "function" ? new WeakMap() : null;
  function reloadMediaElementSource(el, srcUrl, hadDirectSrcAttr) {
    if (hadDirectSrcAttr || !el.querySelector || !el.querySelector("source")) {
      el.src = srcUrl;
    } else {
      el.removeAttribute("src");
      try { el.load(); } catch (e) { el.src = srcUrl; }
    }
  }
  function tryShare(el, done) {
    var s = el.currentSrc || el.src;
    if (!s || !window.fetch || s.indexOf("http") !== 0) return done(false);
    if (el.readyState === 0 && el.networkState === 0) return done(false);
    // Ne jamais retenter un rechargement CORS deux fois sur la même vidéo (évite toute boucle pause/start)
    if (triedShare) {
      var prevTried = triedShare.get(el);
      if (prevTried === s) return done(false);
      triedShare.set(el, s);
    }
    var hadDirectSrc = !!(el.getAttribute && el.getAttribute("src"));
    var isManifest = /\.(m3u8|mpd)(\?|#|$)/i.test(s);
    var probeCtrl = typeof AbortController === "function" ? new AbortController() : null;
    var probeTimer = probeCtrl ? setTimeout(function () { try { probeCtrl.abort(); } catch (e) {} }, 1800) : 0;
    var fetchOpts = { method: "GET", mode: "cors", credentials: "omit", cache: "no-store", headers: { Range: "bytes=0-1" } };
    if (probeCtrl) fetchOpts.signal = probeCtrl.signal;
    fetch(s, fetchOpts)
      .then(function (r) {
        if (probeTimer) clearTimeout(probeTimer);
        try { if (r.body && r.body.cancel) r.body.cancel(); } catch (e) {}
        return r.ok || r.status === 206;
      }, function () {
        if (probeTimer) clearTimeout(probeTimer);
        return false;
      })
      .then(function (allowed) {
        // Pour un flux HLS/DASH natif sans CORS serveur, ne pas réécrire el.src : les segments multi-CDN casseraient en boucle.
        if (!allowed && isManifest) return done(false);
        // Serveur fermé : on demande à l'application de relayer la vidéo en ajoutant l'autorisation.
        var relayed = false, mh = mediaHost(el);
        if (!allowed) {
          try { relayed = bridge.unlockMedia(mh); } catch (e) {}
          if (!relayed) return done(false);
        }
        var t = Math.max(0, el.currentTime || 0), playing = !el.paused, wasMuted = !!el.muted, finished = false, timer = 0;
        if (t >= 0.80 && !wasMuted) { try { el.muted = true; } catch (e) {} }
        function restore() {                 // retour à l'état d'origine
          if (finished) return; finished = true;
          clearTimeout(timer);
          if (relayed) { try { bridge.lockMedia(mh); } catch (e) {} }   // plus jamais de relais pour ce serveur
          el.removeEventListener("loadedmetadata", ready); el.removeEventListener("error", restore);
          el.removeAttribute("crossorigin"); reloadMediaElementSource(el, s, hadDirectSrc);
          el.addEventListener("loadedmetadata", function back() {
            el.removeEventListener("loadedmetadata", back);
            if (t >= 0.35) { syncSeekByUs(); try { el.currentTime = t; } catch (e) {} }
            try { el.muted = wasMuted; } catch (e) {}
            if (playing && el.paused) el.play().catch(function () {});
          });
          done(false);
        }
        function ready() {
          if (finished) return; finished = true;
          clearTimeout(timer);
          el.removeEventListener("loadedmetadata", ready); el.removeEventListener("error", restore);
          if (t >= 0.35) { syncSeekByUs(); try { el.currentTime = t; } catch (e) {} }
          try { el.muted = wasMuted; } catch (e) {}
          if (playing && el.paused) el.play().catch(function () {});
          // Si la lecture casse plus tard (données relayées illisibles), on revient à l'original
          // à l'endroit atteint, et le relais est abandonné pour ce serveur.
          if (relayed) el.addEventListener("error", function late() {
            el.removeEventListener("error", late);
            try { bridge.lockMedia(mh); } catch (e) {}
            var at = Math.max(0, el.currentTime || 0);
            el.removeAttribute("crossorigin"); reloadMediaElementSource(el, s, hadDirectSrc);
            el.addEventListener("loadedmetadata", function back() {
              el.removeEventListener("loadedmetadata", back);
              if (at >= 0.35) { syncSeekByUs(); try { el.currentTime = at; } catch (e) {} }
              if (el.paused) el.play().catch(function () {});
            });
            report("relayfail");
          });
          done(true);
        }
        el.addEventListener("loadedmetadata", ready);
        el.addEventListener("error", restore);
        timer = setTimeout(restore, 2800);
        el.crossOrigin = "anonymous";
        reloadMediaElementSource(el, s, hadDirectSrc);
      });
  }

  var pendingAttach = typeof WeakSet === "function" ? new WeakSet() : null;
  function attach(el) {
    var ac;
    try { ac = context(); } catch (e) { fault("contexte audio", e); }
    if (!ac) { report("noaudio"); return; }
    if (settings.blocked || (el.isConnected === false && el.paused)) { seen.delete(el); return; }
    if (pendingAttach && pendingAttach.has(el)) {
      if (ac.state === "suspended") ac.resume().catch(function () {});
      return;
    }
    var runOpen = function () {
      if (pendingAttach) pendingAttach.delete(el);
      if (settings.blocked || (el.isConnected === false && el.paused)) { seen.delete(el); return; }
      try { openGraph(el); } catch (e) { fault("source audio", e); report("error"); }
    };
    // Capture immédiate dès que l'AudioContext tourne : openGraph assure déjà un passThrough direct sans clic
    // pendant la fin éventuelle du chargement des worklets (évite le décrochage / rattrapage ×2 en cours de lecture).
    if (ac.state === "running") {
      runOpen();
      return;
    }
    if (pendingAttach) pendingAttach.add(el);
    var resumed = false;
    var onRunning = function () {
      if (resumed) return;
      if (ac.state !== "running") return;
      resumed = true;
      try { ac.removeEventListener("statechange", onRunning); } catch (e) {}
      runOpen();
    };
    try { ac.addEventListener("statechange", onRunning); } catch (e) {}
    ac.resume().then(onRunning, function () {
      // Si l'autoplay empêche resume() avant un geste, on laisse la vidéo jouer librement sans tampon bloqué
      // et on raccrochera automatiquement au premier geste via statechange -> running.
    });
  }

  function sourceKind(el) {
    var s = el.currentSrc || el.src || "";
    if (s.indexOf("blob:") === 0) return "flux du lecteur (blob)";
    if (/\.m3u8(\?|$)/i.test(s)) return "HLS direct";
    if (/\.mp4(\?|$)/i.test(s)) return "MP4 direct";
    return "fichier direct";
  }

  function consider(el) {
    if (settings.blocked || !seen || seen.has(el)) return;
    var verdict = safe(el);
    if (verdict === null) return;
    seen.add(el);
    try { bridge.report("src", sourceKind(el) + " · " + mediaHost(el)); } catch (e) {}
    if (verdict === "cors") {
      report("asking");
      tryShare(el, function (ok) { if (ok) attach(el); else { try { bridge.report("cors", mediaHost(el)); } catch (e) {} } });
      return;
    }
    if (verdict !== "ok") { report(verdict); return; }
    attach(el);
  }

  // Préchauffage silencieux dès le chargement + déblocage audio au premier geste (auto-nettoyé dès que le moteur tourne).
  var gestureEvents = ["pointerdown", "touchstart", "click", "keydown"];
  function onUserAudioGesture() {
    idleSuspendTicks = 0;
    warmAudioEngine(true);
    if (audioWarmed && ctx && ctx.state === "running") {
      gestureEvents.forEach(function (evName) {
        document.removeEventListener(evName, onUserAudioGesture, { capture: true });
      });
    }
  }
  gestureEvents.forEach(function (evName) {
    document.addEventListener(evName, onUserAudioGesture, { capture: true, passive: true });
  });
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", function () { warmAudioEngine(false); }, { once: true });
  } else {
    warmAudioEngine(false);
  }
  function onMediaActive(e) {
    var t = e && e.target;
    if (!t || (t.tagName !== "VIDEO" && t.tagName !== "AUDIO")) return;
    idleSuspendTicks = 0;
    if (e.type === "loadedmetadata" || e.type === "loadeddata" || e.type === "canplay") {
      if (e.type === "loadedmetadata" && typeof chains !== "undefined") {
        for (var ci = 0; ci < chains.length; ci++) {
          if (chains[ci] && chains[ci].el === t && chains[ci].resetStream) {
            try { chains[ci].resetStream(); } catch (err) {}
          }
        }
      }
      warmAudioEngine(false);
      // Pré-attachement propre dès que le contexte tourne (avant même le premier échantillon joué -> zéro bascule à chaud).
      if (!t.paused || (ctx && ctx.state === "running" && safe(t) === "ok")) consider(t);
      return;
    }
    warmAudioEngine(true);
    consider(t);
    if (e.type === "play" || e.type === "playing") report("playing");
    if (ctx && ctx.state === "suspended") ctx.resume().catch(function () {});
  }
  function onMediaPause(e) {
    var t = e && e.target;
    if (t && (t.tagName === "VIDEO" || t.tagName === "AUDIO")) report("paused");
  }
  function onMediaEncrypted(e) {
    if (seen && e && e.target) { seen.add(e.target); report("drm"); }
  }
  var hookedRoots = typeof WeakSet === "function" ? new WeakSet() : null;
  function hookMediaRoot(root) {
    if (!root || !root.addEventListener || (hookedRoots && hookedRoots.has(root))) return;
    if (hookedRoots) hookedRoots.add(root);
    try {
      root.addEventListener("encrypted", onMediaEncrypted, true);
      root.addEventListener("play", onMediaActive, true);
      root.addEventListener("playing", onMediaActive, true);
      root.addEventListener("loadedmetadata", onMediaActive, true);
      root.addEventListener("loadeddata", onMediaActive, true);
      root.addEventListener("canplay", onMediaActive, true);
      root.addEventListener("pause", onMediaPause, true);
    } catch (e) {}
  }
  window.__auraHookMediaRoot = hookMediaRoot;
  hookMediaRoot(document);

  function collectMediaElements(tagName) {
    var out = [];
    var visitedEls = typeof WeakSet === "function" ? new WeakSet() : null;
    function pushAll(list) {
      if (!list) return;
      for (var i = 0; i < list.length; i++) {
        var item = list[i];
        if (!item) continue;
        if (visitedEls) {
          if (visitedEls.has(item)) continue;
          visitedEls.add(item);
        } else if (out.indexOf(item) >= 0) {
          continue;
        }
        out.push(item);
      }
    }
    try {
      if (document.getElementsByTagName) pushAll(document.getElementsByTagName(tagName));
    } catch (e) {}
    // 1) Shadow DOMs (Web Components: <mux-player>, <shaka-player>, <media-chrome>, etc.)
    try {
      var sList = window.__auraShadowList;
      if (sList && sList.length) {
        for (var s = 0; s < sList.length; s++) {
          var sr = sList[s] && sList[s].root;
          if (!sr) continue;
          hookMediaRoot(sr);
          if (sr.querySelectorAll) pushAll(sr.querySelectorAll(tagName));
        }
      }
    } catch (e) {}
    // 2) Same-origin <iframe> players
    try {
      var iframes = document.getElementsByTagName ? document.getElementsByTagName("iframe") : [];
      var maxFrames = Math.min(iframes.length, 16);
      for (var f = 0; f < maxFrames; f++) {
        var fDoc = null;
        try { fDoc = iframes[f].contentDocument; } catch (e) { fDoc = null; }
        if (!fDoc) continue;
        hookMediaRoot(fDoc);
        if (fDoc.getElementsByTagName) pushAll(fDoc.getElementsByTagName(tagName));
      }
    } catch (e) {}
    return out;
  }

  // ---------------------------------------------------------------- Bouclier Publicitaire Strict (Cosmétique + Pubs Vidéo + Popups + Modales Vignette/ShadowDOM + Calques Piégés)
  var AD_POPUP_RE = /(doubleclick|googlesyndication|popads|popcash|propellerads|propu\.sh|exoclick|exosrv|realsrv|adsterra|clickadu|hilltopads|adcash|trafficjunky|juicyads|monetag|alwingulla|admaven|popunder|clickunder|onclickalgo|deloplen|dolohen|taboola|outbrain|mgid|revcontent|adf\.ly|linkvertise|1xbet|bet365|stripchat|chaturbate|clickadilla|galaksion|inpagepush|pushground|richads|mybid|kulroakonsu|gloaphoo|gizokraijaw|choupsee|woakoo|upskittyan|thubanoa|al5sm|fpyf8|zoneid=|clickid=|aff_id=|vignette=)/i;
  var POPUP_DISMISS_RE = /\b(fermer|close|ignorer|plus tard|non merci|dismiss|refuser|bloquer|later|no thanks|skip|cancel|annuler)\b/i;
  var POPUP_PROMO_RE = /\b(en savoir plus|learn more|d[ée]couvr(?:ez|ir)|voir plus|continuer|continue|ouvrir|open|installer|install|t[ée]l[ée]charger|download|profiter|visiter|visit|acheter|shop now|claim|essayer|try now|autoriser|allow|cliquez|click here|meubles|sur mesure|promo|offre|bonus|casino|vpn|antivirus)\b/i;
  var PLAYER_UI_RE = /\b(qualit[ée]|quality|sous-titres|subtitles|vitesse|speed|[ée]pisode|episode|saison|season|serveur|server|audio|piste|track|playlist|chapitre|chapter|connexion|login|sign in)\b/i;

  // Capture des ShadowRoot (y compris mode: "closed") si le script précoce n'a pas déjà installé le capteur
  try {
    var shadowList = window.__auraShadowList || (window.__auraShadowList = []);
    if (!window.__auraShadowPatched && Element.prototype.attachShadow) {
      window.__auraShadowPatched = true;
      var origAttachShadow = Element.prototype.attachShadow;
      Element.prototype.attachShadow = function (init) {
        var root = origAttachShadow.call(this, init);
        try {
          if (!(this.hasAttribute && this.hasAttribute("data-aura"))) {
            shadowList.push({ host: this, root: root });
            if (shadowList.length > 160) shadowList.shift();
            hookMediaRoot(root);
          }
        } catch (e) {}
        return root;
      };
    }
  } catch (e) {}

  try {
    var origOpen = window.open;
    if (typeof origOpen === "function") {
      window.open = function (u) {
        if (settings.adBlock !== false) {
          var sUrl = typeof u === "string" ? u.trim() : "";
          if (!sUrl || sUrl === "about:blank" || AD_POPUP_RE.test(sUrl)) {
            try { bridge.report("adskip", "popup"); } catch (e) {}
            return null;
          }
          try {
            var parsedOpen = new URL(sUrl, location.href);
            if (parsedOpen.origin !== location.origin) {
              try { bridge.report("adskip", "popup"); } catch (e) {}
              return null;
            }
          } catch (e) {
            return null;
          }
        }
        return origOpen.apply(this, arguments);
      };
    }
  } catch (e) {}

  try {
    if (!window.__auraAnchorPatched && HTMLAnchorElement.prototype.click) {
      window.__auraAnchorPatched = true;
      var origAnchorClick = HTMLAnchorElement.prototype.click;
      HTMLAnchorElement.prototype.click = function () {
        if (settings.adBlock !== false) {
          try {
            var ah = this.getAttribute && this.getAttribute("href") || "";
            var at = (this.getAttribute && this.getAttribute("target") || "").toLowerCase();
            if (ah && (AD_POPUP_RE.test(ah) || at === "_blank" || !this.isConnected)) {
              var pu = new URL(ah, location.href);
              if (pu.origin !== location.origin) {
                try { bridge.report("adskip", "popup"); } catch (e) {}
                return;
              }
            }
          } catch (e) {}
        }
        return origAnchorClick.apply(this, arguments);
      };
    }
  } catch (e) {}

  try {
    if (window.Notification && typeof Notification.requestPermission === "function") {
      Notification.requestPermission = function () { return Promise.resolve("denied"); };
    }
  } catch (e) {}

  function isAuraOwnNode(node) {
    if (!node || node.nodeType !== 1) return false;
    try {
      if (node.hasAttribute && node.hasAttribute("data-aura")) return true;
      if (node.closest && node.closest("[data-aura]")) return true;
      if (trackingBadge && node === trackingBadge.host) return true;
      if (calibrationPanel && node === calibrationPanel.host) return true;
      if (typeof dolbyBenchPanel !== "undefined" && dolbyBenchPanel && node === dolbyBenchPanel.host) return true;
      if (typeof tuningPanel !== "undefined" && tuningPanel && node === tuningPanel.host) return true;
    } catch (e) {}
    return false;
  }

  function neutralizeAdNode(node, reason) {
    if (!node || node.nodeType !== 1 || node.hasAttribute("data-aura-ad-nuked") || isAuraOwnNode(node)) return;
    try {
      node.setAttribute("data-aura-ad-nuked", "1");
      node.style.setProperty("display", "none", "important");
      node.style.setProperty("visibility", "hidden", "important");
      node.style.setProperty("opacity", "0", "important");
      node.style.setProperty("pointer-events", "none", "important");
      if (node.tagName === "DIALOG" && typeof node.close === "function") {
        try { node.close(); } catch (e) {}
      }
      if (node.parentNode) node.parentNode.removeChild(node);
    } catch (e) {}
    var nowN = Date.now();
    if (nowN - lastOverlayBlockAt > 900) {
      lastOverlayBlockAt = nowN;
      try { bridge.report("adskip", reason || "popup"); } catch (e) {}
    }
  }

  function hasExternalAdLink(rootEl) {
    if (!rootEl || !rootEl.querySelectorAll) return false;
    var links = rootEl.querySelectorAll("a[href]");
    for (var i = 0; i < links.length; i++) {
      var h = links[i].getAttribute("href") || "";
      if (!h || h.indexOf("#") === 0 || h.indexOf("javascript:") === 0) continue;
      if (AD_POPUP_RE.test(h)) return true;
      try {
        var u = new URL(h, location.href);
        if (u.origin !== location.origin && (u.protocol === "http:" || u.protocol === "https:")) return true;
      } catch (e) {}
    }
    return false;
  }

  function isVignetteOrAdPopup(el, hasVideoOnPage, rootForText) {
    if (!el || el.nodeType !== 1 || el.hasAttribute("data-aura-ad-nuked") || isAuraOwnNode(el)) return false;
    var tag = el.tagName;
    if (tag === "HTML" || tag === "HEAD" || tag === "BODY" || tag === "VIDEO" || tag === "AUDIO" || tag === "SCRIPT" || tag === "STYLE") return false;
    // Ne jamais supprimer un conteneur qui héberge la vidéo ou un formulaire de connexion
    if (el.querySelector && el.querySelector("video,input[type='password'],[data-aura]")) return false;
    var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
    if (!st || st.display === "none" || st.visibility === "hidden") return false;
    var pos = st.position;
    var z = parseInt(st.zIndex, 10) || 0;
    var isTopLayer = tag === "DIALOG" || el.hasAttribute("popover");
    var isOverlayPos = pos === "fixed" || pos === "absolute" || isTopLayer;
    if (!isOverlayPos && !rootForText) return false;

    // 1) Iframe publicitaire en surcouche
    if (tag === "IFRAME") {
      var src = el.getAttribute("src") || "";
      if (AD_POPUP_RE.test(src)) return true;
      if ((pos === "fixed" || z >= 999) && (!src || src === "about:blank")) return true;
      return false;
    }

    var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
    if (!rect || rect.width < 40 || rect.height < 30) return false;
    var vw = window.innerWidth || 1000, vh = window.innerHeight || 600;

    // 2) Calque invisible piégé (click-hijack) couvrant une grande surface au-dessus de la vidéo
    if (isOverlayPos && z >= 50 && rect.width >= vw * 0.45 && rect.height >= vh * 0.35) {
      var op = parseFloat(st.opacity);
      var bg = st.backgroundColor || "";
      var isTransparent = (isFinite(op) && op <= 0.08) || bg === "transparent" || bg === "rgba(0, 0, 0, 0)";
      var ownTxt = (el.innerText || "").trim();
      var hasMedia = !!(el.querySelector && el.querySelector("video,iframe,canvas"));
      if (isTransparent && ownTxt.length <= 2 && !hasMedia) return true;
    }

    // 3) Modale publicitaire Vignette / In-Page Push (ex: carte blanche "FERMER / EN SAVOIR PLUS")
    var scanRoot = rootForText || el;
    var txt = "";
    try { txt = (scanRoot.innerText || scanRoot.textContent || "").replace(/\s+/g, " ").trim(); } catch (e) {}
    if (txt.length >= 12 && txt.length <= 420 && !PLAYER_UI_RE.test(txt)) {
      var hasDismiss = POPUP_DISMISS_RE.test(txt);
      var hasPromo = POPUP_PROMO_RE.test(txt);
      if (hasDismiss && hasPromo && (z >= 100 || pos === "fixed" || isTopLayer || !!rootForText || !!document.fullscreenElement)) {
        return true;
      }
      // Carte compacte flottante contenant un lien externe publicitaire sur une page vidéo
      var isFloatingCard = rect.width <= Math.max(560, vw * 0.65) && rect.height <= Math.max(440, vh * 0.65);
      if (hasVideoOnPage && (z >= 999 || pos === "fixed" || isTopLayer || !!rootForText) && isFloatingCard && hasExternalAdLink(scanRoot)) {
        return true;
      }
      // Fond sombre plein écran contenant une petite carte publicitaire centrée (backdrop + card)
      if (hasVideoOnPage && (z >= 999 || pos === "fixed" || isTopLayer) && rect.width >= vw * 0.8 && rect.height >= vh * 0.8) {
        if ((hasDismiss && hasPromo) || hasExternalAdLink(scanRoot)) {
          return true;
        }
      }
    }
    return false;
  }

  function sweepPopupModals() {
    if (settings.adBlock === false) return;
    try {
      var vids = collectMediaElements("video");
      var hasVideo = vids && vids.length > 0;
      // 1) Inspecte les ShadowRoot capturés (Monetag / PropellerAds / Galaksion cachent leurs modales en Shadow DOM fermé)
      var sList = window.__auraShadowList;
      if (sList && sList.length) {
        for (var s = sList.length - 1; s >= 0; s--) {
          var entry = sList[s];
          if (!entry || !entry.host || entry.host.isConnected === false) {
            sList.splice(s, 1);
            continue;
          }
          if (isAuraOwnNode(entry.host)) continue;
          if (isVignetteOrAdPopup(entry.host, hasVideo, entry.root)) {
            neutralizeAdNode(entry.host, "popup");
            sList.splice(s, 1);
          }
        }
      }
      // 2) Inspecte les enfants directs de body, html, fullscreenElement et les dialogs / iframes / overlays haute priorité
      var roots = [];
      if (document.fullscreenElement) roots.push(document.fullscreenElement);
      if (document.body) roots.push(document.body);
      if (document.documentElement) roots.push(document.documentElement);
      for (var r = 0; r < roots.length; r++) {
        var children = roots[r].children;
        if (!children) continue;
        for (var c = children.length - 1; c >= 0; c--) {
          var ch = children[c];
          if (isVignetteOrAdPopup(ch, hasVideo, null)) {
            neutralizeAdNode(ch, "popup");
          } else if (ch && ch.shadowRoot && isVignetteOrAdPopup(ch, hasVideo, ch.shadowRoot)) {
            neutralizeAdNode(ch, "popup");
          }
        }
      }
      // 3) Balaye aussi les <dialog>, [popover] et conteneurs position:fixed/z-index élevé imbriqués (évite les scans lourds en lecture active)
      if (!activePlaybackFlag || !document.fullscreenElement) {
        var candidates = document.querySelectorAll(activePlaybackFlag ? "dialog,[popover],iframe[style*='fixed']" : "dialog,[popover],iframe[style*='fixed'],div[style*='2147483'],div[style*='99999'],div[style*='position: fixed'],div[style*='position:fixed']");
        var limitC = Math.min(candidates.length, 48);
        for (var k = 0; k < limitC; k++) {
          var el = candidates[k];
          if (isVignetteOrAdPopup(el, hasVideo, null)) {
            neutralizeAdNode(el, "popup");
          }
        }
      }
    } catch (e) {}
  }

  var activePlaybackFlag = false;
  var popupSweepQueued = false;
  function schedulePopupSweep() {
    if (popupSweepQueued || settings.adBlock === false) return;
    popupSweepQueued = true;
    setTimeout(function () {
      popupSweepQueued = false;
      sweepPopupModals();
    }, activePlaybackFlag ? 1200 : 500);
  }
  var isLocalOfflinePageEarly = (location.hostname || "") === "aura.local";
  if (!isLocalOfflinePageEarly) {
    try {
      if (typeof MutationObserver === "function") {
        var adMo = new MutationObserver(function (mutations) {
          if (settings.adBlock === false || document.hidden) return;
          for (var i = 0; i < mutations.length; i++) {
            var mut = mutations[i];
            if (!mut.addedNodes || mut.addedNodes.length === 0) continue;
            if (activePlaybackFlag) {
              var tgt = mut.target;
              if (tgt && tgt !== document.body && tgt !== document.documentElement && tgt !== document.fullscreenElement) {
                var suspicious = false;
                for (var n = 0; n < mut.addedNodes.length; n++) {
                  var an = mut.addedNodes[n];
                  if (an && an.nodeType === 1 && (an.tagName === "IFRAME" || an.tagName === "DIALOG")) { suspicious = true; break; }
                }
                if (!suspicious) continue;
              }
            }
            schedulePopupSweep();
            break;
          }
        });
        adMo.observe(document.documentElement || document, { childList: true, subtree: true });
      }
    } catch (e) {}
    document.addEventListener("fullscreenchange", schedulePopupSweep, true);
    document.addEventListener("webkitfullscreenchange", schedulePopupSweep, true);
  }

  // Neutralisation en phase capture des calques invisibles piégés au-dessus des lecteurs vidéo
  var lastOverlayBlockAt = 0;
  function guardClickHijack(ev) {
    if (settings.adBlock === false || !ev || !ev.target || ev.target.nodeType !== 1) return;
    if (isAuraOwnNode(ev.target)) return;
    try {
      var target = ev.target;
      var anchor = target.closest ? target.closest("a[href]") : null;
      if (anchor) {
        var href = anchor.getAttribute("href") || "";
        if (AD_POPUP_RE.test(href)) {
          ev.preventDefault();
          ev.stopImmediatePropagation();
          var nowA = Date.now();
          if (nowA - lastOverlayBlockAt > 1200) {
            lastOverlayBlockAt = nowA;
            try { bridge.report("adskip", "popup"); } catch (e) {}
          }
          return;
        }
      }
      // Détecte un calque fixe/absolu transparent couvrant une grande zone ou un lecteur vidéo
      if (target.tagName === "VIDEO" || target.tagName === "BUTTON" || target.tagName === "INPUT") return;
      var style = window.getComputedStyle ? window.getComputedStyle(target) : null;
      if (!style) return;
      var pos = style.position;
      if (pos !== "fixed" && pos !== "absolute") return;
      var z = parseInt(style.zIndex, 10) || 0;
      if (z < 50) return;
      var rect = target.getBoundingClientRect ? target.getBoundingClientRect() : null;
      if (!rect || rect.width < window.innerWidth * 0.45 || rect.height < window.innerHeight * 0.35) return;
      var op = parseFloat(style.opacity);
      var bg = style.backgroundColor || "";
      var isTransparent = (isFinite(op) && op <= 0.08) || bg === "transparent" || bg === "rgba(0, 0, 0, 0)";
      var hasOwnText = (target.innerText || "").trim().length > 2;
      var hasMediaInside = !!(target.querySelector && target.querySelector("video,iframe,canvas"));
      if (isTransparent && !hasOwnText && !hasMediaInside) {
        ev.preventDefault();
        ev.stopImmediatePropagation();
        neutralizeAdNode(target, "overlay");
      }
    } catch (e) {}
  }
  if (!isLocalOfflinePageEarly) {
    document.addEventListener("click", guardClickHijack, true);
    document.addEventListener("pointerdown", guardClickHijack, true);
  }

  var lastAdBlockCss = null;
  var AD_COSMETIC_CSS = [
    "ins.adsbygoogle,.adsbygoogle,[id^='google_ads_iframe'],[id^='div-gpt-ad'],",
    ".ytp-ad-overlay-container,.ytp-ad-text-overlay,.ytp-ad-image-overlay,#player-ads,",
    "ytd-ad-slot-renderer,ytd-promoted-sparkles-web-renderer,ytd-display-ad-renderer,",
    "ytd-banner-promo-renderer,ytd-in-feed-ad-layout-renderer,ytd-action-companion-ad-renderer,",
    "ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,ytm-promoted-video-renderer,",
    "ad-slot-renderer,.ad-banner,.ad-slot,.ad-leaderboard,.sponsored-ad,",
    "[data-ad-slot],[data-google-query-id],.taboola-container,#taboola-below-article-thumbnails,",
    ".OUTBRAIN,.outbrain-widget,.mgbox,.exo-native-widget,",
    "[id*='popunder' i],[class*='popunder' i],[class*='vignette' i],[id*='vignette' i],",
    "a[href*='exoclick'],a[href*='adsterra'],a[href*='clickadu'],a[href*='popads'],",
    "a[href*='popcash'],a[href*='hilltopads'],a[href*='monetag'],a[href*='galaksion']",
    "{display:none !important;visibility:hidden !important;pointer-events:none !important;height:0 !important;min-height:0 !important;}"
  ].join("");

  function applyAdBlockCss(enabled) {
    if (enabled === lastAdBlockCss) return;
    lastAdBlockCss = enabled;
    var st = document.getElementById("__aura_adblock");
    if (!enabled) {
      if (st && st.parentNode) st.parentNode.removeChild(st);
      return;
    }
    if (!st) {
      st = document.createElement("style");
      st.id = "__aura_adblock";
      (document.head || document.documentElement).appendChild(st);
    }
    st.textContent = AD_COSMETIC_CSS;
  }

  var lastAdSkipAt = 0;
  var lastPeriodicPopupSweepAt = 0;
  var lastAdScanAt = 0;
  function sweepVideoAds(anyPlaying) {
    if (settings.adBlock === false) return;
    var nowPop = Date.now();
    var popupCadenceMs = anyPlaying ? 12000 : 1500;
    if (nowPop - lastPeriodicPopupSweepAt >= popupCadenceMs) {
      lastPeriodicPopupSweepAt = nowPop;
      sweepPopupModals();
    }
    if (anyPlaying && (nowPop - lastAdScanAt) < 2000) return;
    lastAdScanAt = nowPop;
    try {
      var skipSel = ".ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,button[class*='skip-ad' i],[class*='ad-skip' i] button,.videoAdUiSkipButton";
      var skipBtns = document.querySelectorAll(skipSel);
      for (var i = 0; i < skipBtns.length; i++) {
        var btn = skipBtns[i];
        if (btn && btn.offsetParent !== null) {
          btn.click();
          var nowSkip = Date.now();
          if (nowSkip - lastAdSkipAt > 2500) {
            lastAdSkipAt = nowSkip;
            try { bridge.report("adskip", "skip"); } catch (e) {}
          }
        }
      }
      var adPlayers = document.querySelectorAll(".ad-showing,.ad-interrupting");
      var inAd = adPlayers.length > 0;
      if (inAd) lastAdScanAt = 0;
      var vids = collectMediaElements("video");
      for (var v = 0; v < vids.length; v++) {
        var vid = vids[v];
        var isAdVid = inAd && (vid.closest ? !!(vid.closest(".ad-showing,.ad-interrupting")) : false);
        if (isAdVid) {
          if (!vid.hasAttribute("data-aura-ad-active")) {
            vid.setAttribute("data-aura-ad-active", "1");
            vid.setAttribute("data-aura-was-muted", vid.muted ? "1" : "0");
            var savedRate = (isFinite(vid.playbackRate) && vid.playbackRate >= 0.25 && vid.playbackRate <= 3) ? vid.playbackRate : 1;
            vid.setAttribute("data-aura-was-rate", String(savedRate));
            var nowAd = Date.now();
            if (nowAd - lastAdSkipAt > 2500) {
              lastAdSkipAt = nowAd;
              try { bridge.report("adskip", "video"); } catch (e) {}
            }
          }
          vid.muted = true;
          if (isFinite(vid.duration) && vid.duration > 0.4 && vid.duration < 300) {
            if (vid.currentTime < vid.duration - 0.15) {
              try { vid.currentTime = vid.duration - 0.1; } catch (e) {}
            }
          } else if (vid.playbackRate < 8) {
            try { vid.playbackRate = 16; } catch (e) {}
          }
        } else if (vid.hasAttribute("data-aura-ad-active")) {
          var wasMuted = vid.getAttribute("data-aura-was-muted") === "1";
          var wasRate = parseFloat(vid.getAttribute("data-aura-was-rate") || "1");
          if (!isFinite(wasRate) || wasRate < 0.25 || wasRate > 3) wasRate = 1;
          vid.removeAttribute("data-aura-ad-active");
          vid.removeAttribute("data-aura-was-muted");
          vid.removeAttribute("data-aura-was-rate");
          vid.muted = wasMuted;
          if (Math.abs((vid.playbackRate || 1) - wasRate) > 0.05) {
            try { vid.playbackRate = wasRate; } catch (e) {}
          }
        }
      }
    } catch (e) {}
  }

  // ---------------------------------------------------------------- Éclat (image)
  // Adresse directe d'une vidéo (fichier ou flux HLS) : l'app propose « Lire en HDR ».
  var announced = {};
  function announce(url) {
    if (!url || !/^https?:/i.test(url) || announced[url]) return;
    announced[url] = true;
    try { bridge.found(url, location.href); } catch (e) {}
  }
  // « Rehausser » : contraste et couleurs relevés dans la page (vidéos non extractibles).
  // Rehaussement volontairement discret : au-delà, l'image paraît vite artificielle sur un écran
  // AMOLED déjà vif (avant : saturation +16 % / +32 %).
  var ENHANCE = ["", "contrast(1.05) saturate(1.04) brightness(1.02)", "contrast(1.10) saturate(1.08) brightness(1.04)"];
  var lastEnhance = -1, lastPause = null;
  var videoRateState = typeof WeakMap === "function" ? new WeakMap() : null;
  function updateEnhanceBypass(vids, active) {
    if (!vids) return;
    var now = performance.now();
    for (var i = 0; i < vids.length; i++) {
      var v = vids[i];
      if (!active) {
        if (v.hasAttribute("data-aura-no-filter")) v.removeAttribute("data-aura-no-filter");
        continue;
      }
      var is4k = (v.videoWidth | 0) >= 3840 || (v.videoHeight | 0) >= 2160;
      var highFps = false;
      if (!is4k && videoRateState && !v.paused && typeof v.getVideoPlaybackQuality === "function") {
        try {
          var q = v.getVideoPlaybackQuality();
          var src = v.currentSrc || v.src || "";
          var st = videoRateState.get(v);
          if (!st || st.src !== src || q.totalVideoFrames < st.frames) {
            st = {src: src, frames: q.totalVideoFrames, time: now, highFps: false};
            videoRateState.set(v, st);
          } else if (now - st.time >= 900) {
            var fps = (q.totalVideoFrames - st.frames) * 1000 / Math.max(1, (now - st.time) * (v.playbackRate || 1));
            st.highFps = fps >= 48;
            st.frames = q.totalVideoFrames;
            st.time = now;
          }
          highFps = st.highFps;
        } catch (e) {}
      }
      if (is4k || highFps) {
        if (!v.hasAttribute("data-aura-no-filter")) v.setAttribute("data-aura-no-filter", "1");
      } else if (v.hasAttribute("data-aura-no-filter")) {
        v.removeAttribute("data-aura-no-filter");
      }
    }
  }
  function enhance(level, bright) {
    var key = level + ":" + bright;
    if (key === lastEnhance) return;
    lastEnhance = key;
    var st = document.getElementById("__aura_eclat");
    if (!st) {
      st = document.createElement("style"); st.id = "__aura_eclat";
      (document.head || document.documentElement).appendChild(st);
    }
    // « Maximum + image » : éclaircit la vidéo ; contraste relevé un peu pour ne pas la délaver.
    var f = (ENHANCE[level] + (bright >= 2 ? " brightness(1.10)" : "")).trim();
    // Le calque d'upscaling (canvas[data-aura]) recouvre la vidéo : il reçoit le même rendu,
    // sinon l'upscaling masquerait le rehaussement et la luminosité.
    // Les vidéos 4K / 60 fps (data-aura-no-filter) conservent l'overlay matériel Android.
    st.textContent = f ? "video:not([data-aura-no-filter]),canvas[data-aura]{filter:" + f + " !important}" : "";
  }

  var isLocalOfflinePage = (location.hostname || "") === "aura.local";
  readSettings();
  if (!isLocalOfflinePage) applyAdBlockCss(settings.adBlock !== false);

  // Réveil instantané du contexte audio à la reprise de lecture (0 ms de retard)
  document.addEventListener("play", function () {
    idleSuspendTicks = 0;
    if (ctx && ctx.state === "suspended") ctx.resume().catch(function () {});
  }, true);

  var lastVideoSrc = typeof WeakMap === "function" ? new WeakMap() : null;
  var idleSuspendTicks = 0;
  var hiddenSuspendTicks = 0;
  var cachedDomVids = [];
  var cachedDomAuds = [];
  var lastMediaScanAt = 0;
  // Gouverneur adaptatif cpuQualityTier (2: Plein, 1: Eco-1 12 taps, 0: Eco-0 8 taps + FDN off)
  // Hystérésis double seuil + maintien anti-oscillation : jamais de toucher aux voix, latence ou limiteur.
  var cpuGov = {
    tier: 2,
    downTicks: 0,
    upTicks: 0,
    cooldownTicks: 0,
    lastTickAt: 0,
    prevCtxTime: -1,
    prevDropped: 0,
    prevTotal: 0,
    prevVid: null,
    prevSrc: ""
  };
  function updateCpuQualityGovernor(vids, anyPlaying) {
    var now = performance.now();
    var elapsed = cpuGov.lastTickAt > 0 ? (now - cpuGov.lastTickAt) : 500;
    cpuGov.lastTickAt = now;
    if (!anyPlaying || document.hidden) {
      cpuGov.downTicks = 0;
      cpuGov.upTicks = 0;
      cpuGov.prevVid = null;
      cpuGov.prevCtxTime = -1;
      return;
    }
    var jankMs = Math.max(0, elapsed - 500);
    var dropRatio = 0;
    var activeVid = null;
    for (var vi = 0; vi < vids.length; vi++) {
      if (!vids[vi].paused && !vids[vi].ended) { activeVid = vids[vi]; break; }
    }
    if (activeVid && typeof activeVid.getVideoPlaybackQuality === "function") {
      try {
        var q = activeVid.getVideoPlaybackQuality();
        var vSrc = activeVid.currentSrc || activeVid.src || "";
        var tot = q.totalVideoFrames | 0;
        var drp = q.droppedVideoFrames | 0;
        if (activeVid !== cpuGov.prevVid || vSrc !== cpuGov.prevSrc || tot < cpuGov.prevTotal) {
          cpuGov.prevVid = activeVid;
          cpuGov.prevSrc = vSrc;
          cpuGov.prevTotal = tot;
          cpuGov.prevDropped = drp;
        } else {
          var dTot = tot - cpuGov.prevTotal;
          var dDrp = Math.max(0, drp - cpuGov.prevDropped);
          if (dTot >= 8) {
            dropRatio = dDrp / dTot;
            cpuGov.prevTotal = tot;
            cpuGov.prevDropped = drp;
          }
        }
      } catch (e) {}
    }
    // Dissocier la latence de sortie fixe (Bluetooth 150-250 ms) d'une surcharge réelle :
    // seul un vrai glissement d'horloge audio (underrun), des pertes d'images ou un jank persistant réduisent le palier.
    var audioSlipMs = 0;
    if (ctx && ctx.state === "running" && isFinite(ctx.currentTime)) {
      if (cpuGov.prevCtxTime >= 0 && elapsed >= 250 && elapsed <= 2500) {
        var dAudioMs = (ctx.currentTime - cpuGov.prevCtxTime) * 1000;
        if (dAudioMs >= 0 && dAudioMs < elapsed + 200) {
          audioSlipMs = Math.max(0, elapsed - dAudioMs);
        }
      }
      cpuGov.prevCtxTime = ctx.currentTime;
    } else {
      cpuGov.prevCtxTime = -1;
    }
    var heavy = dropRatio >= 0.08 || jankMs >= 260 || audioSlipMs >= 140;
    var mild = dropRatio >= 0.03 || jankMs >= 130 || audioSlipMs >= 70;
    var calm = dropRatio <= 0.008 && jankMs <= 55 && audioSlipMs <= 25;
    if (cpuGov.cooldownTicks > 0) {
      cpuGov.cooldownTicks--;
      return;
    }
    var nextTier = cpuGov.tier;
    if ((cpuGov.tier === 2 && (mild || heavy)) || (cpuGov.tier === 1 && heavy)) {
      cpuGov.downTicks++;
      cpuGov.upTicks = 0;
      var neededDown = heavy ? 3 : 4;
      if (cpuGov.downTicks >= neededDown) {
        nextTier = Math.max(0, cpuGov.tier - 1);
        cpuGov.downTicks = 0;
        cpuGov.cooldownTicks = 8;
      }
    } else if (cpuGov.tier < 2 && calm) {
      cpuGov.upTicks++;
      cpuGov.downTicks = 0;
      if (cpuGov.upTicks >= 24) {
        nextTier = Math.min(2, cpuGov.tier + 1);
        cpuGov.upTicks = 0;
        cpuGov.cooldownTicks = 8;
      }
    } else {
      cpuGov.downTicks = Math.max(0, cpuGov.downTicks - 1);
      cpuGov.upTicks = 0;
    }
    if (nextTier !== cpuGov.tier) {
      cpuGov.tier = nextTier;
      for (var ci = 0; ci < chains.length; ci++) {
        try { if (chains[ci] && chains[ci].apply) chains[ci].apply(); } catch (e) {}
      }
    }
  }
  setInterval(function () {
    // Éco-batterie : en arrière-plan sans lecture active, suspend le moteur audio après courte grâce (évite les rattrapages ×2 sur bascule rapide)
    var nowTick = performance.now();
    var boundActive = chains.length > 0 && hasActiveBoundMedia();
    var needScan = !boundActive || (nowTick - lastMediaScanAt >= 2000) || cachedDomVids.length === 0;
    var vids, auds;
    if (needScan) {
      vids = collectMediaElements("video");
      auds = collectMediaElements("audio");
      cachedDomVids = vids;
      cachedDomAuds = auds;
      lastMediaScanAt = nowTick;
    } else {
      vids = cachedDomVids;
      auds = cachedDomAuds;
    }
    var anyPlaying = false;
    for (var pv = 0; pv < vids.length; pv++) { if (!vids[pv].paused && !vids[pv].ended) { anyPlaying = true; break; } }
    if (!anyPlaying) { for (var pa = 0; pa < auds.length; pa++) { if (!auds[pa].paused && !auds[pa].ended) { anyPlaying = true; break; } } }
    activePlaybackFlag = anyPlaying;
    if (document.hidden && !anyPlaying && !settings.test) {
      hiddenSuspendTicks++;
      // Grâce de 8 s en arrière-plan pour éviter toute suspension pendant un basculement plein écran ou barre de notif.
      if (hiddenSuspendTicks >= 16 && ctx && ctx.state === "running") {
        ctx.suspend().catch(function () {});
      }
      return;
    }
    hiddenSuspendTicks = 0;
    readSettings();
    if (!isLocalOfflinePage) {
      applyAdBlockCss(settings.adBlock !== false);
      sweepVideoAds(anyPlaying);
    }
    if (vids.length > 0) warmAudioEngine();
    for (var v = 0; v < vids.length; v++) {
      var vid = vids[v];
      if (!vid.paused) {
        consider(vid);
        if (ctx && ctx.state === "suspended") ctx.resume().catch(function () {});
      }
      var vSrc = vid.currentSrc || vid.src || "";
      var prevSrc = lastVideoSrc ? lastVideoSrc.get(vid) : undefined;
      if (prevSrc !== vSrc) {
        if (lastVideoSrc) lastVideoSrc.set(vid, vSrc);
        if (vSrc && !isLocalOfflinePage) announce(vSrc);
        if (!isLocalOfflinePage) {
          var srcs = vid.getElementsByTagName ? vid.getElementsByTagName("source") : [];
          for (var k = 0; k < srcs.length; k++) announce(srcs[k].src);
        }
      }
    }
    for (var a = 0; a < auds.length; a++) if (!auds[a].paused) consider(auds[a]);
    if (settings.test && !chains.length) {
      var foundFallback = false;
      for (var fv = 0; fv < vids.length; fv++) {
        if (sources.has(vids[fv])) { consider(vids[fv]); foundFallback = true; break; }
      }
      if (!foundFallback) {
        for (var fa = 0; fa < auds.length; fa++) {
          if (sources.has(auds[fa])) { consider(auds[fa]); break; }
        }
      }
    }
    for (var j = chains.length - 1; j >= 0; j--) {
      var player = chains[j].el;
      var chain = chains[j];
      // Laisser la calibration utiliser son lecteur de référence à l'arrêt.
      var idle = !settings.test && (player.paused || player.ended);
      // Ne démonter la chaîne que si le lecteur quitte réellement le DOM (le worklet passe en veille 0% CPU automatiquement après 1,6 s de silence).
      if (player.isConnected === false && idle) {
        chain.stop();
        seen.delete(player);
        continue;
      }
      if (idle) {
        chain.test(false);
        continue;
      }
      if (ctx && ctx.state === "suspended") ctx.resume().catch(function () {});
      try { chain.apply(); } catch (e) { fault("réglage", e); }
      try { chains[j].watch(); } catch (e) { fault("surveillance", e); }
      try { chains[j].test(j === 0 && !settings.blocked && !!settings.test, settings.testMode); } catch (e) { fault("son d'essai", e); }
    }
    // Veille matérielle AudioContext uniquement en arrière-plan ou après ~60 s sur une page sans aucune vidéo ni chaîne
    // (évite le rattrapage ×2 / décrochage à la reprise d'une pause ou au lancement vidéo sur WebView Chromium).
    var anyBusy = false;
    if (!anyPlaying) {
      for (var bv = 0; bv < vids.length; bv++) {
        if (vids[bv].seeking || (!vids[bv].ended && vids[bv].networkState === 2 && vids[bv].readyState < 3)) { anyBusy = true; break; }
      }
    }
    if (!anyPlaying && !anyBusy && !settings.test && (document.hidden || (chains.length === 0 && vids.length === 0 && auds.length === 0))) {
      idleSuspendTicks++;
      var suspendLimit = document.hidden ? 16 : 120;
      if (idleSuspendTicks >= suspendLimit && ctx && ctx.state === "running") {
        ctx.suspend().catch(function () {});
      }
    } else {
      idleSuspendTicks = 0;
    }
    if (!anyPlaying && !settings.test) {
      syncState = null;
    } else {
      syncWatch();
    }
    var enhanceLevel = settings.enhance || 0, brightLevel = settings.bright || 0;
    enhance(enhanceLevel, brightLevel);
    updateEnhanceBypass(vids, enhanceLevel > 0 || brightLevel >= 2);
    updateCpuQualityGovernor(vids, anyPlaying);
    updateTrackingControl();
    // L'app ouvre le lecteur HDR : la vidéo de la page se met en pause.
    if (lastPause === null) lastPause = settings.pause || 0;
    else if ((settings.pause || 0) !== lastPause) {
      lastPause = settings.pause || 0;
      for (var p = 0; p < vids.length; p++) try { vids[p].pause(); } catch (e) {}
    }
  }, 500);
})();
