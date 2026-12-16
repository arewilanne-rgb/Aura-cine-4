var auraEarTable = null;
class AuraScene extends AudioWorkletProcessor {
  constructor() {
    super();
    var N = this.N = 1024, H = this.H = 256, i, k;
    this.win = new Float32Array(N);
    for (i = 0; i < N; i++) this.win[i] = Math.sqrt(0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
    this.inL = new Float32Array(N); this.inR = new Float32Array(N);
    this.stL = new Float32Array(H); this.stR = new Float32Array(H); this.st = 0;
    // sorties : 0/1 son direct, 2/3 ambiance (côtés), 4/5 ambiance arrière (Aura 3D)
    this.ac = []; this.q = [];
    for (i = 0; i < 6; i++) { this.ac.push(new Float32Array(N)); this.q.push(new Float32Array(8192)); }
    this.qr = 0; this.qw = 0;
    this.re = []; this.im = [];
    for (i = 0; i < 6; i++) { this.re.push(new Float32Array(N)); this.im.push(new Float32Array(N)); }
    // calcul plus léger : G et D analysés ensemble (une transformée pour deux signaux réels),
    // sorties reconstruites par paires (trois transformées inverses au lieu de six)
    this.zr = new Float32Array(N); this.zi = new Float32Array(N);
    this.sm = new Float32Array(N / 2 + 1); this.sa = new Float32Array(N / 2 + 1);
    // Statistiques intercanaux sur plusieurs trames ; distinguer largeur et diffusion.
    this.powerL = new Float32Array(N / 2 + 1);
    this.powerR = new Float32Array(N / 2 + 1);
    this.crossReal = new Float32Array(N / 2 + 1);
    this.crossImag = new Float32Array(N / 2 + 1);
    this.tablet = false; this.diffuseRoom = 0; this.tailPower = 0; this.roomClock = 0;
    this.masking = 0; this.lowVoice = 0;
    this.spatialRate = 1 - Math.exp(-H / (0.048 * sampleRate));
    this.speechBand = new Float32Array(N / 2 + 1);
    for (k = 0; k <= N / 2; k++) {
      var oct = Math.log2(Math.max(1, k * sampleRate / N) / 1700);
      this.speechBand[k] = Math.exp(-0.5 * oct * oct);
    }
    // Suivi du souffle de fond, par fréquence : énergie lissée, plancher, ouverture de l'ambiance
    this.es = new Float32Array(N / 2 + 1); this.nf = new Float32Array(N / 2 + 1).fill(-1); this.sg = new Float32Array(N / 2 + 1);
    this.g = new Float32Array(N / 2 + 1); this.gs = new Float32Array(N / 2 + 1);
    this.cos = new Float32Array(N / 2); this.sin = new Float32Array(N / 2);
    for (k = 0; k < N / 2; k++) { this.cos[k] = Math.cos(2 * Math.PI * k / N); this.sin[k] = Math.sin(2 * Math.PI * k / N); }
    this.rev = new Uint32Array(N); var bits = Math.log2(N);
    for (i = 0; i < N; i++) { var r = 0, x = i; for (var b = 0; b < bits; b++) { r = (r << 1) | (x & 1); x >>= 1; } this.rev[i] = r; }
    this.voice = 0; this.amb = false; this.expand = false; this.setGains();
    // Détection de parole : le renfort des voix n'agit que quand quelqu'un parle
    this.act = 0; this.mod = 0;
    this.kLo = Math.round(300 * N / sampleRate); this.kHi = Math.round(3400 * N / sampleRate);
    this.env = new Float32Array(12); this.envPos = 0; this.envFill = 0; this.envAcc = 0; this.envCnt = 0;
    this.ref = -120; this.eg = 1;           // expanseur : niveau de référence (dB) et gain lissé
    // ---- Rendu Aura 3D (haut-parleurs) : chaque son replacé à son angle, ambiance autour de toi.
    // Modèle de tête sphérique (rayon 8,75 cm) : écart de niveau entre les oreilles (ombre de la
    // tête, Brown et Duda) et écart de temps (Woodworth, appliqué sous 1,5 kHz seulement : au-dessus
    // l'oreille ne s'en sert pas et il ne ferait que brouiller). Normalisé en puissance : à toutes les
    // directions le timbre reste celui d'origine (pas de son « sourd »), et un son droit devant
    // ressort exactement tel quel.
    this.render = false; this.spread = 1; this.ambAng = 1.92; this.px = 0; this.pd = 0.55;
    this.gamma = 1; this.exag = 0;          // poussée vers l'extérieur ; exagération des indices
    var K = N / 2 + 1;
    // covariance lissée (≈ 25 ms) du son direct hors centre, par fréquence : position et cohérence
    this.cll = new Float32Array(K); this.crr = new Float32Array(K); this.cxr = new Float32Array(K); this.cxi = new Float32Array(K);
    this.covK = 0.15; this.qBias = 0.35;
    this.xk = new Float32Array(K); this.wk = new Float32Array(K); this.pw = new Float32Array(K);
    for (k = 0; k < K; k++) {
      var fk = k * sampleRate / N;
      this.wk[k] = 2 * Math.PI * fk; this.xk[k] = this.wk[k] * 0.0875 / (2 * 343);
      this.pw[k] = fk < 1200 ? 1 : (fk > 2000 ? 0 : 0.5 + 0.5 * Math.cos(Math.PI * (fk - 1200) / 800));
    }
    // L'exagération ne vaut qu'au-dessus de ~400 Hz : plus bas, elle demanderait aux haut-parleurs de
    // gros renforts sur les côtés (marge perdue, voix noyées) pour un effet que l'oreille y perçoit peu.
    this.exw = new Float32Array(K);
    for (k = 0; k < K; k++) { var fe = k * sampleRate / N; this.exw[k] = fe < 250 ? 0 : (fe > 500 ? 1 : (fe - 250) / 250); }
    // ---- Couches arrière et hauteur.
    // Arrière : la tête sphérique ne distingue pas devant / derrière (mêmes écarts entre oreilles) ;
    // l'oreille le fait par la couleur : bandes directionnelles de Blauert (+3 dB vers 1 kHz et
    // +2 dB vers 11 kHz, -4 dB vers 4,5 kHz pour un son derrière).
    // Hauteur : bande « au-dessus » vers 8 kHz renforcée (+5 dB), creux de l'oreille externe remonté
    // vers 10,5 kHz (-4 dB), grave allégé. Indices moyens : leur effet varie d'une personne à l'autre.
    this.rear = 0; this.height = 0;
    this.rearEq = new Float32Array(K); this.hEq = new Float32Array(K); this.hf = new Float32Array(K);
    for (k = 0; k < K; k++) {
      var fr = Math.max(k * sampleRate / N, 1);
      // part de l'ambiance envoyée en hauteur : rien sous 2 kHz, jusqu'à la moitié au-dessus de 5 kHz
      this.hf[k] = fr < 2000 ? 0 : (fr > 5000 ? 0.5 : 0.5 * (fr - 2000) / 3000);
    }
    this.cueKey = "";
    this.setCues({ b: [[1000, 0.7, 3], [4500, 0.8, -4], [11000, 0.6, 2]] }, { b: [[8000, 0.6, 5], [10500, 0.25, -4]], lo: -2 });
    this.dbg = false; this.dbgRear = 0; this.dbgE = 0;
    // sommes cumulées (par trame) de la covariance croisée : phase moyenne sur une large bande
    this.pxr = new Float64Array(K + 1); this.pxa = new Float64Array(K + 1);
    this.ambF = new Float32Array(K * 8);    // ambiance : source gauche/droite -> oreille gauche/droite
    this.ambR = new Float32Array(K * 8);    // ambiance arrière : idem, derrière toi (±140°)
    this.rearAmb = 0; this.rearDiff = 1;
    this.eo = [0, 0, 0, 0];
    var self = this;
    this.port.onmessage = function (e) {
      if (e.data.dispose) { self.disposed = true; return; }
      self.tablet = !!e.data.tablet;
      var oldVoice = self.voice;
      self.voice = e.data.voice || 0; self.amb = !!e.data.ambience; self.expand = !!e.data.expand;
      var r = e.data.render;
      self.render = !!r;
      if (r) {
        self.prepareEarTable();
        self.spread = r.spread || 1; self.px = r.x || 0; self.pd = r.d || 0.55; self.gamma = r.gamma || 1;
        self.rear = r.rear || 0; self.rearAmb = r.rearAmb || 0; self.rearDiff = r.dg || 1;
        var ex = r.exag || 0, ht = r.height || 0, ck = r.rearCue && r.upCue ? JSON.stringify([r.rearCue, r.upCue]) : "";
        var cuesChanged = ck && ck !== self.cueKey;
        if (cuesChanged) { self.cueKey = ck; self.setCues(r.rearCue, r.upCue); }
        if (cuesChanged || r.amb !== self.ambAng || Math.abs(ex - self.exag) > 0.01 || Math.abs(ht - self.height) > 0.01 || !self.ambReady) {
          self.ambAng = r.amb; self.exag = ex; self.height = ht; self.setAmbience();
        }
        self.exag = ex; self.height = ht;
      }
      if (oldVoice !== self.voice) self.setGains();
      self.active = self.amb || self.voice > 0.001;
    };
  }
  prepareEarTable() {
    if (auraEarTable) { this.tab = auraEarTable; return; }
    // table : angles de -90° à +90° par degré (calcul symétrique 0..90° pour division par 2 du temps d'init audio thread)
    var K = this.N / 2 + 1, table = new Float32Array(181 * K * 4), o = [0, 0, 0, 0];
    for (var d = 90; d < 181; d++) {
      var dMir = 180 - d;
      for (var k = 0; k < K; k++) {
        this.ear((d - 90) * Math.PI / 180, k, o);
        var lRe = o[0] * Math.cos(o[2]), lIm = o[0] * Math.sin(o[2]);
        var rRe = o[1] * Math.cos(o[3]), rIm = o[1] * Math.sin(o[3]);
        var t = (d * K + k) * 4;
        table[t] = lRe; table[t + 1] = lIm; table[t + 2] = rRe; table[t + 3] = rIm;
        if (dMir !== d) {
          var tm = (dMir * K + k) * 4;
          table[tm] = rRe; table[tm + 1] = rIm; table[tm + 2] = lRe; table[tm + 3] = lIm;
        }
      }
    }
    this.tab = auraEarTable = table;
  }
  // Couleurs « derrière » et « au-dessus » : cloches [fréquence, largeur en octaves, gain dB] et
  // grave allégé (lo dB). Choisies à l'oreille dans « Régler Aura 3D » (elles varient selon les gens).
  setCues(rs, us) {
    var K = this.N / 2 + 1;
    function col(sp, f) {
      var db = sp.lo ? sp.lo / (1 + (f / 500) * (f / 500)) : 0;
      for (var q = 0; q < sp.b.length; q++) { var u = Math.log2(f / sp.b[q][0]) / sp.b[q][1]; db += sp.b[q][2] * Math.exp(-0.5 * u * u); }
      return Math.pow(10, db / 20);
    }
    for (var k = 0; k < K; k++) { var f = Math.max(k * sampleRate / this.N, 1); this.rearEq[k] = col(rs, f); this.hEq[k] = col(us, f); }
  }
  // Une source à l'azimut th (rad, + = droite) : gains et phases pour chaque oreille, fréquence k
  ear(th, k, o) {
    var a = 0.0875, c = 343, x2 = this.xk[k] * this.xk[k];
    var tl = Math.abs(-Math.PI / 2 - th); if (tl > Math.PI) tl = 2 * Math.PI - tl;
    var tr = Math.abs(Math.PI / 2 - th); if (tr > Math.PI) tr = 2 * Math.PI - tr;
    var al = 1.05 + 0.95 * Math.cos(tl * 1.2), ar = 1.05 + 0.95 * Math.cos(tr * 1.2);
    var ml = Math.sqrt((1 + al * al * x2) / (1 + x2)), mr = Math.sqrt((1 + ar * ar * x2) / (1 + x2));
    var n = Math.sqrt(2 / (ml * ml + mr * mr));
    var dl = tl < Math.PI / 2 ? -(a / c) * Math.cos(tl) : (a / c) * (tl - Math.PI / 2);
    var dr = tr < Math.PI / 2 ? -(a / c) * Math.cos(tr) : (a / c) * (tr - Math.PI / 2);
    var dm = (dl + dr) / 2, w = this.wk[k] * this.pw[k];
    o[0] = ml * n; o[1] = mr * n; o[2] = -w * (dl - dm); o[3] = -w * (dr - dm);
  }
  // lecture de la table (gains complexes), interpolée entre deux degrés
  earAt(th, k, o) {
    var d = th * 180 / Math.PI + 90; d = d < 0 ? 0 : (d > 180 ? 180 : d);
    var d0 = Math.floor(d), f = d - d0, d1 = d0 < 180 ? d0 + 1 : 180, K = this.N / 2 + 1, tb = this.tab;
    var a = (d0 * K + k) * 4, b = (d1 * K + k) * 4;
    o[0] = tb[a] + (tb[b] - tb[a]) * f; o[1] = tb[a + 1] + (tb[b + 1] - tb[a + 1]) * f;
    o[2] = tb[a + 2] + (tb[b + 2] - tb[a + 2]) * f; o[3] = tb[a + 3] + (tb[b + 3] - tb[a + 3]) * f;
  }
  // Ambiance : gauche à -ambAng, droite à +ambAng. Au-delà de 90° (derrière), léger indice « arrière »
  // (bandes directionnelles de Blauert : un peu plus vers 1 kHz, un peu moins vers 4-5 kHz).
  setAmbience() {
    var K = this.N / 2 + 1, o = [0, 0, 0, 0], A = this.ambAng, rear = (A * 180 / Math.PI - 90) / 20;
    rear = rear < 0 ? 0 : (rear > 1 ? 1 : rear);
    for (var k = 0; k < K; k++) {
      var f = Math.max(k * sampleRate / this.N, 1);
      var b1 = Math.log2(f / 1000) / 0.7, b2 = Math.log2(f / 4500) / 0.8;
      var eqS = Math.pow(10, rear * (2 * Math.exp(-0.5 * b1 * b1) - 3 * Math.exp(-0.5 * b2 * b2)) / 20);
      // couche du haut : une part des aigus de l'ambiance (pluie, vent, oiseaux) monte au-dessus de toi
      var hs = this.height * this.hf[k], ws = Math.sqrt(1 - hs), wh = Math.sqrt(hs);
      for (var sd = 0; sd < 2; sd++) {
        this.ear(sd ? A : -A, k, o);
        // Exagération : une part de chaque côté ne va qu'à « son » oreille (indices plus forts que
        // nature, pour compenser la fuite qui subsiste en vrai entre haut-parleurs et oreilles)
        var e = this.exag * this.exw[k], gl = [o[0] * Math.cos(o[2]), o[0] * Math.sin(o[2])], gr = [o[1] * Math.cos(o[3]), o[1] * Math.sin(o[3])];
        if (sd) { gl = [gl[0] * (1 - e), gl[1] * (1 - e)]; gr = [gr[0] * (1 - e) + e * Math.SQRT2, gr[1] * (1 - e)]; }
        else { gr = [gr[0] * (1 - e), gr[1] * (1 - e)]; gl = [gl[0] * (1 - e) + e * Math.SQRT2, gl[1] * (1 - e)]; }
        var pw = Math.sqrt(2 / (gl[0] * gl[0] + gl[1] * gl[1] + gr[0] * gr[0] + gr[1] * gr[1] + 1e-12)) * eqS * ws;
        var cl = [gl[0] * pw, gl[1] * pw], cr = [gr[0] * pw, gr[1] * pw], want = 2 * eqS * eqS * ws * ws;
        if (wh > 0) {                           // hauteur : près du plan médian (±25°), indice « au-dessus »
          this.ear(sd ? 0.44 : -0.44, k, o);
          var hl = [o[0] * Math.cos(o[2]), o[0] * Math.sin(o[2])], hr = [o[1] * Math.cos(o[3]), o[1] * Math.sin(o[3])];
          var ph = Math.sqrt(2 / (hl[0] * hl[0] + hl[1] * hl[1] + hr[0] * hr[0] + hr[1] * hr[1] + 1e-12)) * this.hEq[k] * wh;
          cl[0] += hl[0] * ph; cl[1] += hl[1] * ph; cr[0] += hr[0] * ph; cr[1] += hr[1] * ph;
          want += 2 * this.hEq[k] * this.hEq[k] * wh * wh;
        }
        // 1/√2 : chaque côté atteint les deux oreilles ; l'énergie totale reste celle voulue
        var got = cl[0] * cl[0] + cl[1] * cl[1] + cr[0] * cr[0] + cr[1] * cr[1], nn = Math.SQRT1_2 * Math.sqrt(want / (got + 1e-12));
        var t = k * 8 + sd * 4;
        this.ambF[t] = cl[0] * nn; this.ambF[t + 1] = cl[1] * nn;
        this.ambF[t + 2] = cr[0] * nn; this.ambF[t + 3] = cr[1] * nn;
        // derrière toi (angle latéral ±40°, soit ±140°), couleur « derrière », exagération moitié moindre
        this.ear(sd ? 0.70 : -0.70, k, o);
        var e2 = 0.5 * e, bl = [o[0] * Math.cos(o[2]), o[0] * Math.sin(o[2])], br = [o[1] * Math.cos(o[3]), o[1] * Math.sin(o[3])];
        if (sd) { bl = [bl[0] * (1 - e2), bl[1] * (1 - e2)]; br = [br[0] * (1 - e2) + e2 * Math.SQRT2, br[1] * (1 - e2)]; }
        else { br = [br[0] * (1 - e2), br[1] * (1 - e2)]; bl = [bl[0] * (1 - e2) + e2 * Math.SQRT2, bl[1] * (1 - e2)]; }
        var pr = Math.SQRT1_2 * this.rearEq[k] * Math.sqrt(2 / (bl[0] * bl[0] + bl[1] * bl[1] + br[0] * br[0] + br[1] * br[1] + 1e-12));
        this.ambR[t] = bl[0] * pr; this.ambR[t + 1] = bl[1] * pr; this.ambR[t + 2] = br[0] * pr; this.ambR[t + 3] = br[1] * pr;
      }
    }
    this.ambReady = true;
  }
  // Exagération des indices : l'oreille la plus éloignée est encore moins servie (gains o modifiés)
  boost(o, th, k) {
    if (this.exag <= 0) return;
    var lat = Math.abs(Math.sin(th)) * this.exag * this.exw[k], nl = o[0] * o[0] + o[1] * o[1], nr = o[2] * o[2] + o[3] * o[3];
    if (nl < nr) { o[0] *= 1 - lat; o[1] *= 1 - lat; nl *= (1 - lat) * (1 - lat); } else { o[2] *= 1 - lat; o[3] *= 1 - lat; nr *= (1 - lat) * (1 - lat); }
    var kk = Math.sqrt(2 / (nl + nr + 1e-12)); o[0] *= kk; o[1] *= kk; o[2] *= kk; o[3] *= kk;
  }
  // Un couple (gauche, droite) ramené à une seule source de même énergie
  mono(lr, li, rr, ri, out) {
    var sr = lr + rr, si = li + ri, s2 = sr * sr + si * si, e2 = lr * lr + li * li + rr * rr + ri * ri;
    if (e2 < 1e-20) { out[0] = 0; out[1] = 0; return; }
    if (s2 > 0.1 * e2) { var k = Math.sqrt(e2 / 2 / s2); out[0] = sr * k; out[1] = si * k; return; }
    var l2 = lr * lr + li * li, r2 = rr * rr + ri * ri;      // gauche et droite en opposition : on suit le plus fort
    if (l2 >= r2) { var kl = Math.sqrt(e2 / 2 / l2); out[0] = lr * kl; out[1] = li * kl; }
    else { var kr = Math.sqrt(e2 / 2 / r2); out[0] = rr * kr; out[1] = ri * kr; }
  }
  setGains() {
    // Voix dégagées en renforçant le centre seulement : les côtés ne sont plus jamais baissés
    // (ça rétrécissait l'image et vidait la musique de son espace).
    var N = this.N, boost = 6 * this.voice, side = 0;
    for (var k = 0; k <= N / 2; k++) {
      var f = Math.max(k * sampleRate / N, 1), d = Math.log2(f / 1800) / 1.2, bell = Math.exp(-0.5 * d * d);
      this.g[k] = Math.pow(10, boost * bell / 20); this.gs[k] = Math.pow(10, side * bell / 20);
    }
    this.active = this.voice > 0.001 || this.amb;
  }
  /**
   * Y a-t-il quelqu'un qui parle ? Deux indices, mesurés dans la bande des voix (300-3400 Hz) :
   *  - la part de cette bande placée au centre (là où sont les dialogues d'un film) ;
   *  - la modulation syllabique : la parole monte et descend plusieurs fois par seconde
   *    (écart-type de l'enveloppe sur ≈ 0,5 s), la musique et les ambiances bien moins.
   * Le renfort s'ouvre en ≈ 50 ms et se referme en ≈ 250 ms, pour ne pas hacher les phrases.
   */
  detect(ec, en) {
    this.envAcc += ec; this.envCnt++;
    if (this.envCnt >= 8) {                       // un point d'enveloppe toutes les ≈ 40 ms
      this.env[this.envPos] = 10 * Math.log10(this.envAcc / this.envCnt + 1e-12);
      this.envPos = (this.envPos + 1) % 12; if (this.envFill < 12) this.envFill++;
      this.envAcc = 0; this.envCnt = 0;
      var n = this.envFill, mean = 0, v = 0, i;
      for (i = 0; i < n; i++) mean += this.env[i];
      mean /= n;
      for (i = 0; i < n; i++) v += (this.env[i] - mean) * (this.env[i] - mean);
      this.mod = Math.sqrt(v / n);
    }
    var share = ec / (ec + en + 1e-12);
    // Hystérésis : indices nets pour ouvrir le renfort (pas de fausse alerte sur la musique),
    // seuils plus souples pour le garder ouvert tant que la phrase continue.
    var open = this.act > 0.5;
    var s0 = open ? 0.35 : 0.45, m0 = open ? 2.5 : 3.5;
    var spectral = (share - s0) / 0.3; spectral = spectral < 0 ? 0 : (spectral > 1 ? 1 : spectral);
    var rhythm = (this.mod - m0) / 4; rhythm = rhythm < 0 ? 0 : (rhythm > 1 ? 1 : rhythm);
    var target = (ec + en) < 0.5 ? 0 : spectral * rhythm;   // silence : pas de parole
    this.act += (target - this.act) * (target > this.act ? 0.1 : 0.02);
  }
  fft(re, im, inv) {
    var N = this.N, rev = this.rev, t, i, j;
    for (i = 0; i < N; i++) { j = rev[i]; if (j > i) { t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
    for (var size = 2; size <= N; size <<= 1) {
      var half = size >> 1, step = N / size;
      for (var s = 0; s < N; s += size) for (var k = 0; k < half; k++) {
        var wr = this.cos[k * step], wi = inv ? this.sin[k * step] : -this.sin[k * step];
        var a = s + k, b = a + half, xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
        re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi;
      }
    }
  }
  /**
   * Rendu Aura 3D d'une fréquence k. Sorties = ce que chaque OREILLE doit recevoir (l'annulation
   * de diaphonie, en aval, le leur livre).
   *  - Son direct (dialogues renforcés compris) : sa part « source unique » q (0 à 1, tirée de la
   *    covariance gauche / droite) est placée à sa position du mixage, reportée sur la largeur de
   *    l'écran (x 1 à x 1,6 avec l'Immersion) et vue depuis ta tête : une voix au centre reste au
   *    centre de l'écran, exactement telle quelle. Le reste, diffus (pluie, foule, nappes, souffle),
   *    garde sa largeur : chaque côté part sur les côtés comme l'ambiance, sans renfort.
   *  - Ambiance : sur les côtés et derrière, renforcée en aval.
   *  - Priorité aux dialogues : quand quelqu'un parle, diffus et ambiance baissent jusqu'à -3 dB
   *    (davantage rendait le son terne : l'ambiance porte une bonne part des aigus).
   */
  place(k, dLr, dLi, dRr, dRi, aLr, aLi, aRr, aRi) {
    var re = this.re, im = this.im, o = this.eo, s = this.mono_ || (this.mono_ = [0, 0]), half = 0.157;
    var lr = 0, li = 0, rr = 0, ri = 0;
    var F = this.ambF, t = k * 8;
    var sm = this.covK;
    this.cll[k] += (dLr * dLr + dLi * dLi - this.cll[k]) * sm;
    this.crr[k] += (dRr * dRr + dRi * dRi - this.crr[k]) * sm;
    this.cxr[k] += (dLr * dRr + dLi * dRi - this.cxr[k]) * sm;
    this.cxi[k] += (dLi * dRr - dLr * dRi - this.cxi[k]) * sm;
    var Cl = this.cll[k], Cr = this.crr[k], tr = (Cl + Cr) / 2;
    if (tr > 1e-20) {
      // cohérence mesurée sur 3 fréquences voisines (plus d'échantillons, moins de fausse cohérence),
      // puis corrigée du biais : deux bruits indépendants donnent ≈ 0, une source seule ≈ 1
      var j0 = k > 0 ? k - 1 : k, j1 = k < this.N / 2 ? k + 1 : k, A = 0, B = 0, X = 0, Y = 0;
      for (var j = j0; j <= j1; j++) { A += this.cll[j]; B += this.crr[j]; X += this.cxr[j]; Y += this.cxi[j]; }
      var q = Math.sqrt((A - B) * (A - B) / 4 + X * X + Y * Y) / ((A + B) / 2 + 1e-30);
      q = (q - this.qBias) / (1 - this.qBias);
      q = q < 0 ? 0 : (q > 1 ? 1 : q);
      // Priorité aux dialogues chirurgicale : ne réduit le diffus que dans la bande vocale (speechBand), libérant chaleur et air
      var duck = this.tablet ? 1 : 1 - 0.22 * this.act * this.speechBand[k];
      var sl = Math.sqrt(Cl), sr = Math.sqrt(Cr), p = (sr - sl) / (sl + sr), gq = Math.sqrt(q), gd = Math.sqrt(1 - q) * duck;
      // poussée vers l'extérieur : un son à moitié sur le côté part plus loin (le centre ne bouge pas)
      if (this.gamma !== 1) p = (p < 0 ? -1 : 1) * Math.pow(p < 0 ? -p : p, this.gamma);
      // Couche arrière : un son en OPPOSITION de phase entre gauche et droite (ambiances arrière des
      // bandes-son stéréo de films, codées ainsi depuis le Dolby Surround) part derrière toi. Phase
      // moyennée sur 7 fréquences voisines : un simple décalage de temps entre micros (phase qui
      // tourne avec la fréquence) se moyenne vers 0 et reste devant.
      // Phase moyenne sur ±16 fréquences voisines (±750 Hz) : un vrai son arrière reste en opposition
      // sur toute la bande ; un décalage de temps entre micros fait tourner la phase et se moyenne.
      var wr = 0;
      if (this.rear > 0) {
        var j0 = k > 8 ? k - 8 : 0, j1 = k + 8 < this.N / 2 ? k + 8 : this.N / 2;   // 17.6 : ±8 (avant ±16)
        var y = (this.pxr[j1 + 1] - this.pxr[j0]) / (this.pxa[j1 + 1] - this.pxa[j0] + 1e-30);   // +1 en phase, -1 opposé
        wr = (-y - 0.1) / 0.4; wr = wr < 0 ? 0 : (wr > 1 ? this.rear : wr * this.rear);
      }
      this.mono(dLr * gq, dLi * gq, dRr * gq, dRi * gq, s);
      if (this.dbg) { var en = s[0] * s[0] + s[1] * s[1]; this.dbgRear += wr * en; this.dbgE += en; }
      // Un seul rendu, dont la position et la couleur glissent de l'avant (scène) vers l'arrière
      // (de plein centre derrière toi jusqu'aux côtés arrière, ±110°) : pas de doublon qui s'additionne.
      var thd = Math.atan2(p * this.spread * half - this.px, this.pd);
      if (wr > 0) thd += wr * (p * 1.22 - thd);
      this.earAt(thd, k, o); this.boost(o, thd, k);
      var col = wr > 0 ? 1 + wr * (this.rearEq[k] - 1) : 1;
      lr += col * (s[0] * o[0] - s[1] * o[1]); li += col * (s[0] * o[1] + s[1] * o[0]);
      rr += col * (s[0] * o[2] - s[1] * o[3]); ri += col * (s[0] * o[3] + s[1] * o[2]);
      // diffus : une part derrière toi (sorties 4/5, retardées en aval ; pas de renfort d'ambiance)
      var rb = this.rearAmb;
      if (rb > 0) {
        var gb = gd * Math.sqrt(rb) * this.rearDiff, B = this.ambR, tb = k * 8;
        var bLr = dLr * gb, bLi = dLi * gb, bRr = dRr * gb, bRi = dRi * gb;
        re[4][k] += bLr * B[tb] - bLi * B[tb + 1] + bRr * B[tb + 4] - bRi * B[tb + 5];
        im[4][k] += bLr * B[tb + 1] + bLi * B[tb] + bRr * B[tb + 5] + bRi * B[tb + 4];
        re[5][k] += bLr * B[tb + 2] - bLi * B[tb + 3] + bRr * B[tb + 6] - bRi * B[tb + 7];
        im[5][k] += bLr * B[tb + 3] + bLi * B[tb + 2] + bRr * B[tb + 7] + bRi * B[tb + 6];
        gd *= Math.sqrt(1 - rb);
      }
      var eLr = dLr * gd, eLi = dLi * gd, eRr = dRr * gd, eRi = dRi * gd;
      lr += eLr * F[t] - eLi * F[t + 1] + eRr * F[t + 4] - eRi * F[t + 5];
      li += eLr * F[t + 1] + eLi * F[t] + eRr * F[t + 5] + eRi * F[t + 4];
      rr += eLr * F[t + 2] - eLi * F[t + 3] + eRr * F[t + 6] - eRi * F[t + 7];
      ri += eLr * F[t + 3] + eLi * F[t + 2] + eRr * F[t + 7] + eRi * F[t + 6];
    }
    re[0][k] = lr; im[0][k] = li; re[1][k] = rr; im[1][k] = ri;
    // ambiance : chaque côté est une source placée sur les côtés / derrière (baissée pendant les dialogues)
    var dk = this.tablet ? 1 : 1 - 0.24 * this.act * this.speechBand[k];
    aLr *= dk; aLi *= dk; aRr *= dk; aRi *= dk;
    // une part de l'ambiance derrière toi (sorties 4/5) ; le reste sur les côtés
    if (this.rearAmb > 0) {
      var wb = Math.sqrt(this.rearAmb), Rb = this.ambR;
      var cLr = aLr * wb, cLi = aLi * wb, cRr = aRr * wb, cRi = aRi * wb;
      re[4][k] += cLr * Rb[t] - cLi * Rb[t + 1] + cRr * Rb[t + 4] - cRi * Rb[t + 5];
      im[4][k] += cLr * Rb[t + 1] + cLi * Rb[t] + cRr * Rb[t + 5] + cRi * Rb[t + 4];
      re[5][k] += cLr * Rb[t + 2] - cLi * Rb[t + 3] + cRr * Rb[t + 6] - cRi * Rb[t + 7];
      im[5][k] += cLr * Rb[t + 3] + cLi * Rb[t + 2] + cRr * Rb[t + 7] + cRi * Rb[t + 6];
      var wsd = Math.sqrt(1 - this.rearAmb); aLr *= wsd; aLi *= wsd; aRr *= wsd; aRi *= wsd;
    }
    re[2][k] = aLr * F[t] - aLi * F[t + 1] + aRr * F[t + 4] - aRi * F[t + 5];
    im[2][k] = aLr * F[t + 1] + aLi * F[t] + aRr * F[t + 5] + aRi * F[t + 4];
    re[3][k] = aLr * F[t + 2] - aLi * F[t + 3] + aRr * F[t + 6] - aRi * F[t + 7];
    im[3][k] = aLr * F[t + 3] + aLi * F[t + 2] + aRr * F[t + 7] + aRi * F[t + 6];
  }
  frame() {
    var N = this.N, H = this.H, w = this.win, re = this.re, im = this.im, i, k, c;
    for (i = 0; i < N; i++) {
      re[0][i] = this.inL[i] * w[i]; re[1][i] = this.inR[i] * w[i];
      im[0][i] = 0; im[1][i] = 0; re[2][i] = 0; re[3][i] = 0; im[2][i] = 0; im[3][i] = 0;
      re[4][i] = 0; re[5][i] = 0; im[4][i] = 0; im[5][i] = 0;
    }
    var nc = this.render && this.rearAmb > 0 ? 6 : 4;          // ambiance arrière : 2 sorties de plus
    if (this.active) {
      if (this.render && this.rear > 0) {
        var px = this.pxr, pa = this.pxa; px[0] = 0; pa[0] = 0;
        for (k = 0; k <= N / 2; k++) {
          px[k + 1] = px[k] + this.cxr[k];
          pa[k + 1] = pa[k] + Math.sqrt(this.cxr[k] * this.cxr[k] + this.cxi[k] * this.cxi[k]);
        }
      }
      // une seule transformée pour G et D : z = G + jD, puis séparation par symétrie
      var zr = this.zr, zi = this.zi;
      for (i = 0; i < N; i++) { zr[i] = re[0][i]; zi[i] = re[1][i]; }
      this.fft(zr, zi, false);
      for (k = 0; k < N; k++) {
        var mk = k === 0 ? 0 : N - k;
        re[0][k] = (zr[k] + zr[mk]) / 2; im[0][k] = (zi[k] - zi[mk]) / 2;
        re[1][k] = (zi[k] + zi[mk]) / 2; im[1][k] = (zr[mk] - zr[k]) / 2;
      }
      var ec = 0, en = 0, diffuse = 0, total = 0, lowCentre = 0, act = this.act;
      for (k = 0; k <= N / 2; k++) {
        var lr = re[0][k], li = im[0][k], rr = re[1][k], ri = im[1][k];
        var cr = lr * rr + li * ri, ci = li * rr - lr * ri;
        var eb = lr * lr + li * li + rr * rr + ri * ri;
        // Silence à cette fréquence (sous -110 dB) : le tri centre / ambiance n'est pas révisé. Avant,
        // il dérivait vers « tout est ambiance » pendant les silences, et l'attaque du son suivant (une
        // consonne, un impact) partait en partie dans l'ambiance.
        var live = eb > 1e-11;
        var rate = this.spatialRate;
        var previous = this.powerL[k] + this.powerR[k];
        var pL = this.powerL[k] += rate * (lr * lr + li * li - this.powerL[k]);
        var pR = this.powerR[k] += rate * (rr * rr + ri * ri - this.powerR[k]);
        var crossR = this.crossReal[k] += rate * (cr - this.crossReal[k]);
        var crossI = this.crossImag[k] += rate * (ci - this.crossImag[k]);
        var power = pL + pR + 1e-15;
        var product = pL * pR;
        var coherenceSquared = Math.min(1, (crossR * crossR + crossI * crossI) / (product + 1e-28));
        var balanceSquared = 4 * product / (power * power);
        var common = 2 * crossR / power;
        var m = Math.max(0, Math.min(1, (common - 0.65) / 0.32));
        if (live) this.sm[k] += (m - this.sm[k]) * (m > this.sm[k] ? 0.45 : 0.12);
        // Une source panoramiquée stable reste directe. Les réflexions indépendantes sont diffuses.
        var a = this.amb ? 0.58 * balanceSquared * (1 - coherenceSquared) : 0;
        if (this.tablet && k >= 2) {
          diffuse += eb * balanceSquared * (1 - coherenceSquared); total += eb;
          if (k * sampleRate / N < 320) lowCentre += eb * Math.max(0, common);
        }
        if (live) this.sa[k] += (a - this.sa[k]) * 0.15;
        a = this.amb ? this.sa[k] : 0;
        // Renfort du centre dosé par la présence de parole (0 = musique / effets : son d'origine)
        var cm = this.sm[k], g = 1 + (this.g[k] - 1) * act * (this.tablet ? 1 - 0.5 * this.masking : 1), gs = this.gs[k];
        var Cr = cm * (lr + rr) / 2, Ci = cm * (li + ri) / 2;
        var xLr = lr - Cr, xLi = li - Ci, xRr = rr - Cr, xRi = ri - Ci;           // hors centre
        if (k >= this.kLo && k <= this.kHi) {
          ec += Cr * Cr + Ci * Ci;
          en += xLr * xLr + xLi * xLi + xRr * xRr + xRi * xRi;
        }
        // Le souffle permanent (bruit de fond) ressemble à de l'ambiance : on ne renforce que ce qui
        // dépasse nettement son plancher. Le souffle reste dans le son normal, à son niveau d'origine.
        if (a > 0) {
          if (live) {
            var E = xLr * xLr + xLi * xLi + xRr * xRr + xRi * xRi;
            this.es[k] += (E - this.es[k]) * 0.15;
            var es = this.es[k], nf = this.nf[k];
            if (nf < 0) nf = es; else if (es < nf) nf += (es - nf) * 0.2; else if (!(this.act > 0.35 && this.sm[k] > 0.40)) nf *= 1.0015;
            this.nf[k] = nf;
            var over = 10 * Math.log10((es + 1e-12) / (nf + 1e-12));
            var gate = (over - 6) / 8; gate = gate < 0 ? 0 : (gate > 1 ? 1 : gate);
            this.sg[k] += (gate - this.sg[k]) * (gate > this.sg[k] ? 0.3 : 0.05);
          }
          a *= this.tablet ? (0.18 + 0.82 * this.sg[k]) * Math.min(1, 1.35 * previous / (eb + 1e-12)) : this.sg[k];
        }
        if (this.tablet) {
          // Le masque agit une seule fois sur le résidu, avant les deux chemins spatiaux.
          var relief = 1 - 0.23 * this.voice * act * this.masking * this.speechBand[k];
          xLr *= relief; xLi *= relief; xRr *= relief; xRi *= relief;
        }
        if (this.render) this.place(k, xLr * (1 - a) + g * Cr, xLi * (1 - a) + g * Ci, xRr * (1 - a) + g * Cr, xRi * (1 - a) + g * Ci,
                                    xLr * a, xLi * a, xRr * a, xRi * a);
        else {
        // canaux 0/1 : dialogues renforcés + sons directs ; canaux 2/3 : ambiance diffuse
        re[0][k] = xLr * (1 - a) * gs + g * Cr; im[0][k] = xLi * (1 - a) * gs + g * Ci;
        re[1][k] = xRr * (1 - a) * gs + g * Cr; im[1][k] = xRi * (1 - a) * gs + g * Ci;
        re[2][k] = xLr * a * gs; im[2][k] = xLi * a * gs;
        re[3][k] = xRr * a * gs; im[3][k] = xRi * a * gs;
        }
        if (k > 0 && k < N / 2) for (c = 0; c < nc; c++) { re[c][N - k] = re[c][k]; im[c][N - k] = -im[c][k]; }
      }
      // sorties par paires : y = a + jb (deux spectres symétriques) -> une transformée inverse donne a et b
      for (c = 0; c < nc; c += 2) {
        var ar = re[c], ai = im[c], br = re[c + 1], bi = im[c + 1], yr = this.zr, yi = this.zi;
        for (i = 0; i < N; i++) { yr[i] = ar[i] - bi[i]; yi[i] = ai[i] + br[i]; }
        this.fft(yr, yi, true);
        for (i = 0; i < N; i++) { ar[i] = yr[i] / N; br[i] = yi[i] / N; }
      }
      this.detect(ec, en);
      if (this.tablet) {
        // Indice de champ diffus et de décroissance, indépendant du volume de lecture.
        var fraction = diffuse / (total + 1e-9);
        var decay = Math.max(0, 1 - total / (this.tailPower + 1e-9));
        this.tailPower = Math.max(total, this.tailPower * Math.exp(-H / (0.19 * sampleRate)));
        var wet = Math.min(1, fraction * (0.95 + 0.65 * decay));
        this.diffuseRoom += (wet - this.diffuseRoom) * (wet > this.diffuseRoom ? 0.09 : 0.018);
        this.masking += (Math.min(1, en / (ec + en + 1e-8) * 1.8) - this.masking) * 0.1;
        this.lowVoice += (act * Math.min(1, 4 * lowCentre / (total + 1e-8)) - this.lowVoice) * 0.06;
        this.roomClock += H;
        if (this.roomClock >= sampleRate * 0.12) {
          this.roomClock = 0;
          this.port.postMessage({ room: this.diffuseRoom, voice: this.lowVoice });
        }
      }
    }
    for (c = 0; c < 6; c++) {
      var acc = this.ac[c], src = re[c];
      if (c < nc) for (i = 0; i < N; i++) acc[i] += src[i] * w[i] * 0.5;
    }
    for (var j = 0; j < H; j++) {
      for (c = 0; c < 6; c++) this.q[c][this.qw] = this.ac[c][j];
      this.qw = (this.qw + 1) & 8191;
    }
    for (c = 0; c < 6; c++) { this.ac[c].copyWithin(0, H); this.ac[c].fill(0, N - H); }
  }
  process(inputs, outputs) {
    if (this.disposed) return false;
    var input = inputs[0], out = outputs[0], L = input[0], R = input[1] || input[0];
    var n = out[0].length, c;
    for (var i = 0; i < n; i++) {
      this.stL[this.st] = L ? L[i] : 0; this.stR[this.st] = R ? R[i] : 0;
      if (++this.st === this.H) {
        this.st = 0;
        this.inL.copyWithin(0, this.H); this.inR.copyWithin(0, this.H);
        this.inL.set(this.stL, this.N - this.H); this.inR.set(this.stR, this.N - this.H);
        this.frame();
      }
      var no = out.length < 6 ? out.length : 6;
      if (this.qr !== this.qw) { for (c = 0; c < no; c++) out[c][i] = this.q[c][this.qr]; this.qr = (this.qr + 1) & 8191; }
      else for (c = 0; c < no; c++) out[c][i] = 0;
    }
    return true;
  }
}
registerProcessor('aura-scene', AuraScene);

// Impacts : grave virtuel. Les petits haut-parleurs ne reproduisent pas le vrai grave ; on le
// suggère par ses harmoniques, que l'oreille regroupe en « la » note grave (fondamentale absente).
// Avant : redressement (valeur absolue) -> harmoniques PAIRES seulement (x2, x4, x6) : l'oreille
// entendait la note une octave trop haut, grave mince. Maintenant : le grave est découpé en 4 bandes
// étroites (38, 55, 78, 110 Hz, résonateurs complexes d'ordre 2 : signal analytique, une note
// domine en général par bande) ; dans chacune, la phase de la note est multipliée (polynômes de
// Tchebychev) : série COMPLÈTE x2 à x6, la vraie note est reconstituée. Les bandes sont pondérées par
// leur part d'énergie. Accords (plusieurs notes dans une bande) : synthèse exacte de chaque note
// repérée par une analyse fine quand elle est sûre d'elle, redressement rapide sinon (attaques,
// chocs). Le niveau suit toujours les chocs, avec le même plafond anti-grondement.
class AuraPunch extends AudioWorkletProcessor {
  constructor() {
    super();
    var sr = sampleRate;
    this.impactLoad = 0; this.body = 0; this.vocal = 0; this.vocalTarget = 0;
    this.bodyFall = Math.exp(-1 / (0.09 * sr)); this.loadRate = 1 - Math.exp(-1 / (0.33 * sr));
    this.base = 0; this.punch = 0; this.fast = 0; this.slow = 0; this.env = 0;
    this.af = Math.exp(-1 / (0.002 * sr)); this.rf = Math.exp(-1 / (0.06 * sr));
    this.ss = Math.exp(-1 / (0.4 * sr));
    // Plafond des harmoniques : sans lui, une explosion faisait gonfler le 150-600 Hz de +18 à +21 dB.
    this.cap = 0.25; this.ea = Math.exp(-1 / (0.001 * sr)); this.er = Math.exp(-1 / (0.15 * sr));
    this.fc = [38, 55, 78, 110]; this.g1 = []; this.pr = []; this.pi = [];
    for (var b = 0; b < 4; b++) {
      var r = 1 - Math.PI * 0.8 * this.fc[b] / sr, w = 2 * Math.PI * this.fc[b] / sr;
      this.g1.push(1 - r); this.pr.push(r * Math.cos(w)); this.pi.push(r * Math.sin(w));
    }
    this.z = new Float64Array(2 * 4 * 4);              // voie x bande x (étage 1 re, im, étage 2 re, im)
    this.W = [0, 0, 0.6, 0.6, 0.5, 0.4, 0.3];          // poids des harmoniques 2 à 6
    this.norm = 0.26;                                  // même force qu'avant à réglage égal
    this.a2 = new Float64Array(4); this.cs = new Float64Array(4); this.sn = new Float64Array(4);
    // Plusieurs notes dans une même bande (accord) : la phase n'y est plus régulière, la méthode
    // « exacte » y fabriquerait des sons parasites. On mesure la régularité de la fréquence
    // instantanée (bande dominante) et on bascule en douceur vers le redressement, qui reste juste
    // sur les accords consonants (ses produits tombent près des harmoniques de l'accord).
    this.prev = new Float64Array(2 * 4 * 2); this.ifm = new Float64Array(2); this.ifv = new Float64Array(2); this.mixR = new Float64Array(2);
    this.kIf = 1 - Math.exp(-1 / (0.03 * sr)); this.kMix = 1 - Math.exp(-1 / (0.05 * sr));
    this.ifRef = 2 * Math.PI * 6 / sr;                 // 6 Hz d'écart-type = plusieurs notes
    this.rectK = 0.55;                                 // niveau du redressement pour un fondu sans saut
    // ---- Accords : analyse fine + synthèse exacte. Le grave est sous-échantillonné (≈ 1,5 kHz) et
    // analysé sur 170 ms (256 points, 5,9 Hz par case) : chaque note est repérée séparément, même à
    // 15 Hz d'écart, puis suivie dans le temps. Pour chaque note suivie, ses harmoniques exactes (x2 à
    // x6) sont fabriquées directement, phase continue : aucun produit entre notes, par construction.
    // Cette analyse a ≈ 85 ms de retard : elle ne sert que sur les accords TENUS ; attaques, chocs et
    // moments incertains restent au redressement rapide.
    this.D = Math.max(1, Math.round(sr / 1500)); this.fsd = sr / this.D; this.NA = 256; this.HA = 16;
    this.bufL = new Float32Array(this.NA); this.bufR = new Float32Array(this.NA); this.nIn = 0; this.dc = 0;
    this.sumL = 0; this.sumR = 0; this.lpL = 0; this.lpR = 0; this.lpK = 1 - Math.exp(-2 * Math.PI * 300 / sr);
    this.wa = new Float32Array(this.NA);
    for (var q = 0; q < this.NA; q++) this.wa[q] = 0.5 - 0.5 * Math.cos(2 * Math.PI * q / this.NA);
    this.twiddleRe = new Float64Array(this.NA / 2); this.twiddleIm = new Float64Array(this.NA / 2);
    for (var bin = 0; bin < this.NA / 2; bin++) {
      this.twiddleRe[bin] = Math.cos(-2 * Math.PI * bin / this.NA);
      this.twiddleIm[bin] = Math.sin(-2 * Math.PI * bin / this.NA);
    }
    this.ar = new Float32Array(this.NA); this.ai = new Float32Array(this.NA);
    this.mag = new Float64Array(this.NA / 2);
    this.magL = new Float64Array(this.NA / 2);
    this.magR = new Float64Array(this.NA / 2);
    this.peaks = [
      { f:0, a:0, gl:0, gr:0, e:0 },
      { f:0, a:0, gl:0, gr:0, e:0 },
      { f:0, a:0, gl:0, gr:0, e:0 },
      { f:0, a:0, gl:0, gr:0, e:0 }
    ];
    this.tracks = [];
    this.freeTracks = Array.from({ length: 6 }, function () {
      return { f:0, tf:0, a:0, ta:0, gl:0, gr:0, tgl:0, tgr:0, ph:0, age:0, miss:0, hit:false, stable:false, e:0, ok:false, sub:false };
    });
    this.additiveOut = new Float64Array(2);
    this.conf = 0; this.kConfUp = 1 - Math.exp(-1 / (0.08 * sr)); this.kConfDown = 1 - Math.exp(-1 / (0.01 * sr));
    this.confT = 0; this.polyT = 0; this.poly = 0;
    this.kPolyUp = 1 - Math.exp(-1 / (0.03 * sr)); this.kPolyDown = 1 - Math.exp(-1 / (0.15 * sr));

    // attaques pour l'aiguillage : crête actuelle contre les crêtes d'il y a 30 ms et avant (maintien,
    // retombée en 0,4 s). Une note tenue, et même les battements d'un accord, donnent 0 ; une note qui
    // démarre ou un choc donnent beaucoup. (Le détecteur des Impacts, crête contre moyenne, ne s'y prête pas.)
    this.pkF = 0; this.kpa = 1 - Math.exp(-1 / (0.002 * sr)); this.kpr = 1 - Math.exp(-1 / (0.06 * sr));
    this.hist = new Float32Array(24); this.hi = 0; this.hc = 0; this.hold = 0; this.holdK = Math.exp(-64 / (0.4 * sr));
    var self = this;
    this.port.onmessage = function (e) {
      if (e.data.dispose) { self.disposed = true; return; }
      if (e.data.vocal !== undefined) { self.vocalTarget = e.data.vocal; return; }
      self.tablet = !!e.data.tablet; self.base = e.data.base || 0; self.punch = e.data.punch || 0; };
  }
  // harmoniques d'un échantillon x de la voie ch
  harm(x, ch) {
    var z = this.z, W = this.W, a2 = this.a2, cs = this.cs, tot = 0, b;
    for (b = 0; b < 4; b++) {
      var o = (ch * 4 + b) * 4, g = this.g1[b], pr = this.pr[b], pi = this.pi[b];
      var r1 = g * x + pr * z[o] - pi * z[o + 1], i1 = pr * z[o + 1] + pi * z[o];
      z[o] = r1; z[o + 1] = i1;
      var r2 = g * r1 + pr * z[o + 2] - pi * z[o + 3], i2 = g * i1 + pr * z[o + 3] + pi * z[o + 2];
      z[o + 2] = r2; z[o + 3] = i2;
      a2[b] = r2 * r2 + i2 * i2; cs[b] = r2; tot += a2[b];
    }
    if (tot < 1e-24) return 0;
    var out = 0, best = 0, bi = 0;
    for (b = 0; b < 4; b++) {
      if (a2[b] > best) { best = a2[b]; bi = b; }
      if (a2[b] < 1e-24) continue;
      var A = Math.sqrt(a2[b]), c = cs[b] / A;
      var c2 = 2 * c * c - 1, c3 = 2 * c * c2 - c, c4 = 2 * c * c3 - c2, c5 = 2 * c * c4 - c3, c6 = 2 * c * c5 - c4;
      out += Math.sqrt(a2[b] / tot) * A * (W[2] * c2 + W[3] * c3 + W[4] * c4 + W[5] * c5 + W[6] * c6);
    }
    // régularité de la fréquence instantanée de la bande dominante
    var o2 = (ch * 4 + bi) * 4, p = (ch * 4 + bi) * 2, zr = z[o2 + 2], zi = z[o2 + 3], qr = this.prev[p], qi = this.prev[p + 1];
    for (b = 0; b < 4; b++) { var ob = (ch * 4 + b) * 4, pb = (ch * 4 + b) * 2; this.prev[pb] = z[ob + 2]; this.prev[pb + 1] = z[ob + 3]; }
    var dphi = (zi * qr - zr * qi) / (best + 1e-30);      // petit angle : sin ≈ angle, |z| ≈ |z précédent|
    var dm = dphi - this.ifm[ch]; this.ifm[ch] += dm * this.kIf; this.ifv[ch] += (dm * dm - this.ifv[ch]) * this.kIf;
    var poly = Math.sqrt(this.ifv[ch]) / this.ifRef - 0.5; poly = poly < 0 ? 0 : (poly > 1 ? 1 : poly);
    this.mixR[ch] += (poly - this.mixR[ch]) * this.kMix;
    return 2 * out * this.norm;
  }
  // petite transformée de Fourier (radix 2, en place)
  fftA(re, im) {
    var N = re.length;
    for (var i = 1, j = 0; i < N; i++) {
      var bit = N >> 1; for (; j & bit; bit >>= 1) j ^= bit; j ^= bit;
      if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
    }
    for (var len = 2; len <= N; len <<= 1) {
      var stride = N / len;
      for (var s0 = 0; s0 < N; s0 += len) for (var q = 0; q < len / 2; q++) {
        var wr = this.twiddleRe[q * stride], wi = this.twiddleIm[q * stride], u = s0 + q, v = u + len / 2;
        var vr = re[v] * wr - im[v] * wi, vi = re[v] * wi + im[v] * wr;
        re[v] = re[u] - vr; im[v] = im[u] - vi; re[u] += vr; im[u] += vi;
      }
    }
  }
  // Analyse fine (toutes les 16 valeurs sous-échantillonnées, ≈ 11 ms) : notes du grave et suivi
  analyse(hit) {
    var N = this.NA, re = this.ar, im = this.ai, w = this.wa, fs = this.fsd, k;
    for (k = 0; k < N; k++) { re[k] = this.bufL[k] * w[k]; im[k] = this.bufR[k] * w[k]; }
    this.fftA(re, im);                                  // G + jD ensemble, séparés par symétrie
    var lo = Math.max(2, Math.floor(25 * N / fs)), hi = Math.min(N / 2 - 2, Math.ceil(160 * N / fs));
    var mag = this.mag, ml = this.magL, mr = this.magR, tot = 0;
    for (k = lo - 1; k <= hi + 1; k++) {
      var mk = (N - k) % N, Lr = (re[k] + re[mk]) / 2, Li = (im[k] - im[mk]) / 2, Rr = (im[k] + im[mk]) / 2, Ri = (re[mk] - re[k]) / 2;
      ml[k] = Math.sqrt(Lr * Lr + Li * Li); mr[k] = Math.sqrt(Rr * Rr + Ri * Ri);
      var Mr = (Lr + Rr) / 2, Mi = (Li + Ri) / 2; mag[k] = Math.sqrt(Mr * Mr + Mi * Mi);
      if (k >= lo && k <= hi) tot += mag[k] * mag[k];
    }
    var peaks = this.peaks, peakCount = 0, mx = 0;
    for (k = lo; k <= hi; k++) if (mag[k] > mx) mx = mag[k];
    for (k = lo; k <= hi; k++) {
      if (mag[k] > mag[k - 1] && mag[k] >= mag[k + 1] && mag[k] > 0.06 * mx && mag[k] > 1e-5) {
        var a = Math.log(mag[k - 1] + 1e-12), b = Math.log(mag[k] + 1e-12), c = Math.log(mag[k + 1] + 1e-12);
        var dd = a - 2 * b + c, d = dd < 0 ? 0.5 * (a - c) / dd : 0;
        d = d > 0.5 ? 0.5 : (d < -0.5 ? -0.5 : d);
        var amp = Math.exp(b - 0.25 * (a - c) * d) * 4 / N;          // amplitude crête (fenêtre de Hann)
        var le = 0;                                                  // énergie de tout le lobe de la note (±2 cases)
        for (var q2 = k - 2; q2 <= k + 2; q2++) if (mag[q2] !== undefined) le += mag[q2] * mag[q2];
        // Garder les quatre pics maximum et l'ordre des égalités du tri stable.
        var pos = peakCount;
        while (pos > 0 && peaks[pos - 1].a < amp) pos--;
        if (pos >= peaks.length) continue;
        var last = Math.min(peakCount, peaks.length - 1), peak = peaks[last];
        for (var shift = last; shift > pos; shift--) peaks[shift] = peaks[shift - 1];
        peaks[pos] = peak;
        peak.f = (k + d) * fs / N; peak.a = amp;
        peak.gl = ml[k] / (mag[k] + 1e-12); peak.gr = mr[k] / (mag[k] + 1e-12); peak.e = le;
        peakCount = Math.min(peakCount + 1, peaks.length);
      }
    }
    // suivi : chaque pic prolonge la note la plus proche (moins de 4 % d'écart), sinon nouvelle note
    var T = this.tracks, i, j;
    for (i = 0; i < T.length; i++) T[i].hit = false;
    for (j = 0; j < peakCount; j++) {
      var pk = peaks[j], best = -1, bd = 0.04;
      for (i = 0; i < T.length; i++) { if (T[i].hit) continue; var dv = Math.abs(T[i].tf - pk.f) / pk.f; if (dv < bd) { bd = dv; best = i; } }
      if (best >= 0) {
        var t0 = T[best]; t0.hit = true; var drift = Math.abs(t0.tf - pk.f) / pk.f;
        t0.stable = drift < 0.03 || (t0.ok && drift < 0.05);          // une note déjà validée tolère plus
        t0.tf = pk.f; t0.ta = pk.a; t0.tgl = pk.gl; t0.tgr = pk.gr; t0.age++; t0.miss = 0; t0.e = pk.e;
      } else if (T.length < 6) {
        var track = this.freeTracks.pop();
        track.f = track.tf = pk.f; track.a = 0; track.ta = pk.a;
        track.gl = track.tgl = pk.gl; track.gr = track.tgr = pk.gr;
        track.ph = track.age = track.miss = 0; track.hit = true; track.stable = false;
        track.e = pk.e; track.ok = track.sub = false;
        T.push(track);
      }
    }
    var conf = 0, allp = 0;
    for (j = 0; j < peakCount; j++) allp += peaks[j].e;
    for (i = T.length - 1; i >= 0; i--) {
      var t1 = T[i];
      if (!t1.hit) { t1.miss++; t1.ta = 0; t1.e = 0; if (t1.miss > 3 && t1.a < 1e-6) { T.copyWithin(i, i + 1); T.length--; this.freeTracks.push(t1); continue; } }
      t1.ok = t1.age >= 3 && t1.stable;
      if (t1.ok) conf += t1.e;
    }
    // Une « note » à x2, x3 ou x4 d'une autre note suivie (au moins aussi forte à moitié) est en fait
    // une harmonique de celle-ci (basse, explosion) : ni note à part, ni série d'harmoniques à elle.
    for (i = 0; i < T.length; i++) {
      T[i].sub = false;
      for (j = 0; j < T.length && !T[i].sub; j++) {
        if (i === j || !T[j].ok || T[j].tf >= T[i].tf || T[j].ta < 0.5 * T[i].ta) continue;
        var ratio = T[i].tf / T[j].tf, kr = Math.round(ratio);
        if (kr >= 2 && kr <= 4 && Math.abs(ratio - kr) < 0.03 * kr) T[i].sub = true;
      }
    }
    // confiance : le grave est fait de notes nettes (pas un grondement) ET ces notes sont suivies
    // de façon stable ; nulle sur un choc
    var tonal = tot > 1e-12 ? allp / tot : 0, share = allp > 1e-12 ? conf / allp : 0;
    var c1 = (tonal - 0.6) / 0.3, c2 = (share - 0.4) / 0.3;
    c1 = c1 < 0 ? 0 : (c1 > 1 ? 1 : c1); c2 = c2 < 0 ? 0 : (c2 > 1 ? 1 : c2);
    this.confT = hit > 0.3 ? 0 : c1 * c2;
    // accord : au moins deux notes stables d'énergie comparable (la 2e à plus de 15 % de la 1re)
    var strongest = 0, second = 0;
    for (i = 0; i < T.length; i++) if (T[i].ok && !T[i].sub) {
      var energy = T[i].e;
      if (energy > strongest) { second = strongest; strongest = energy; }
      else if (energy > second) second = energy;
    }
    this.polyT = second > 0.15 * strongest ? 1 : 0;
    if (this.dbg) { this.dbgN = (this.dbgN || 0) + 1; this.dbgC = (this.dbgC || 0) + this.confT; this.dbgTonal = (this.dbgTonal || 0) + tonal; }
  }
  // une valeur de synthèse (harmoniques exactes de chaque note suivie, réparties gauche / droite)
  additive(out2) {
    var T = this.tracks, W = this.W, ramp = 1 / (this.HA * this.D), l = 0, r = 0;
    for (var i = 0; i < T.length; i++) {
      var t = T[i];
      t.a += ((t.ok && !t.sub ? t.ta : 0) - t.a) * ramp * 2; t.f += (t.tf - t.f) * ramp * 2;
      t.gl += (t.tgl - t.gl) * ramp; t.gr += (t.tgr - t.gr) * ramp;
      t.ph += 2 * Math.PI * t.f / sampleRate; if (t.ph > 6.283185307179586) t.ph -= 6.283185307179586;
      if (t.a < 1e-7) continue;
      var c = Math.cos(t.ph), c2 = 2 * c * c - 1, c3 = 2 * c * c2 - c, c4 = 2 * c * c3 - c2, c5 = 2 * c * c4 - c3, c6 = 2 * c * c5 - c4;
      // même échelle que la méthode à 4 bandes (qui voit la moitié analytique : A / 2, puis x 2)
      var h = this.norm * t.a * (W[2] * c2 + W[3] * c3 + W[4] * c4 + W[5] * c5 + W[6] * c6);
      l += h * t.gl; r += h * t.gr;
    }
    out2[0] = l; out2[1] = r;
  }
  // Stéréo : les harmoniques sont fabriquées sur chaque canal (le grave garde sa place gauche /
  // droite d'origine) ; la détection des chocs est commune, pour que l'image ne bouge pas.
  process(inputs, outputs) {
    if (this.disposed) return false;
    var inp = inputs[0], out = outputs[0];
    var xl = inp[0], xr = inp[1] || inp[0], yl = out[0], yr = out[1] || out[0];
    if (!xl || (this.base === 0 && this.punch === 0)) { yl.fill(0); if (yr !== yl) yr.fill(0); return true; }
    // Grave au centre (gauche = droite, le cas le plus courant) : un seul calcul pour les deux voies
    var dmax = 0, pmax = 0;
    for (var q = 0; q < xl.length; q++) { var dq = Math.abs(xl[q] - xr[q]), pq = Math.abs(xl[q]); if (dq > dmax) dmax = dq; if (pq > pmax) pmax = pq; }
    var mono = xr === xl || dmax <= 1e-4 * pmax + 1e-9;
    if (!mono && this.wasMono) {                 // retour à la stéréo : la voie droite repart de l'état de la gauche
      for (var b2 = 0; b2 < 4; b2++) for (var e2 = 0; e2 < 4; e2++) this.z[(4 + b2) * 4 + e2] = this.z[b2 * 4 + e2];
      for (var p2 = 0; p2 < 8; p2++) this.prev[8 + p2] = this.prev[p2];
      this.ifm[1] = this.ifm[0]; this.ifv[1] = this.ifv[0]; this.mixR[1] = this.mixR[0];
    }
    this.wasMono = mono;
    for (var i = 0; i < xl.length; i++) {
      var al = Math.abs(xl[i]), ar = Math.abs(xr[i]), v = al > ar ? al : ar;
      this.fast = v > this.fast ? this.af * this.fast + (1 - this.af) * v : this.rf * this.fast + (1 - this.rf) * v;
      this.slow = this.ss * this.slow + (1 - this.ss) * v;
      var hit = this.slow > 1e-6 ? this.fast / this.slow - 1 : 0;
      hit = hit < 0 ? 0 : (hit > 1 ? 1 : hit);
      var g = this.base + this.punch * hit;
      this.pkF += (v - this.pkF) * (v > this.pkF ? this.kpa : this.kpr);
      if (++this.hc >= 64) {                     // toutes les 64 valeurs (≈ 1,3 ms) : historique de 30 ms
        this.hc = 0;
        var old = this.hist[this.hi]; this.hist[this.hi] = this.pkF; this.hi = (this.hi + 1) % 24;
        this.hold = old > this.hold * this.holdK ? old : this.hold * this.holdK;
      }
      var att = this.hold > 1e-6 ? this.pkF / this.hold - 1 : (this.pkF > 1e-4 ? 1 : 0);
      if (this.tablet) {
        var onset = Math.min(1, att) * hit;
        this.body = Math.max(onset, this.body * this.bodyFall);
        this.impactLoad += ((this.fast > 0.01 ? hit : 0) - this.impactLoad) * this.loadRate;
        this.vocal += (this.vocalTarget - this.vocal) * this.kpa;
        var spaceForBass = 1 - 0.42 * this.impactLoad;
        g = (this.base * (1 - 0.20 * this.impactLoad) + this.punch * (0.72 * onset + 0.36 * this.body) * spaceForBass) * (1 - 0.32 * this.vocal);
      }
      // sous-échantillonnage pour l'analyse fine (passe-bas 300 Hz puis moyenne de D valeurs)
      this.lpL += (xl[i] - this.lpL) * this.lpK; this.lpR += (xr[i] - this.lpR) * this.lpK;
      this.sumL += this.lpL; this.sumR += this.lpR;
      if (++this.dc >= this.D) {
        this.bufL.copyWithin(0, 1); this.bufR.copyWithin(0, 1);
        this.bufL[this.NA - 1] = this.sumL / this.D; this.bufR[this.NA - 1] = this.sumR / this.D;
        this.sumL = 0; this.sumR = 0; this.dc = 0;
        if (++this.nIn >= this.HA) { this.nIn = 0; this.analyse(att); }
      }
      this.conf += (this.confT - this.conf) * (this.confT < this.conf ? this.kConfDown : this.kConfUp);
      this.poly += (this.polyT - this.poly) * (this.polyT > this.poly ? this.kPolyUp : this.kPolyDown);
      var ex = this.harm(xl[i], 0), exr = mono ? ex : this.harm(xr[i], 1);
      if (mono) this.mixR[1] = this.mixR[0];
      // une seule note : méthode exacte rapide ; plusieurs (accord) : synthèse exacte si l'analyse fine
      // est sûre d'elle, sinon redressement rapide (attaques, chocs, notes qui changent)
      // accord : repéré par la phase irrégulière (rapide) OU par l'analyse fine (deux notes stables)
      var pp = this.poly;
      // synthèse exacte réservée aux vrais accords (au moins deux notes indépendantes suivies) ; une note
      // qui glisse (explosion) reste aux méthodes rapides, dont l'enveloppe suit sans retard
      var mL = this.mixR[0] > pp ? this.mixR[0] : pp, mR = this.mixR[1] > pp ? this.mixR[1] : pp, cf = this.conf * pp;
      var ad = this.additiveOut;
      this.additive(ad);
      var sc = 0.8;                              // même niveau que la méthode à 4 bandes pour une note seule
      var hl = (1 - mL) * ex + mL * (cf * ad[0] * sc + (1 - cf) * Math.abs(xl[i]) * this.rectK);
      var hr = (1 - mR) * exr + mR * (cf * ad[1] * sc + (1 - cf) * Math.abs(xr[i]) * this.rectK);
      var pk = (Math.abs(hl) > Math.abs(hr) ? Math.abs(hl) : Math.abs(hr)) * g;
      this.env = pk > this.env ? this.ea * this.env + (1 - this.ea) * pk : this.er * this.env + (1 - this.er) * pk;
      if (this.env > this.cap) g *= this.cap / this.env;
      yl[i] = hl * g;
      if (yr !== yl) yr[i] = hr * g;
    }
    return true;
  }
}
registerProcessor('aura-punch', AuraPunch);

// Limiteur final. Deux bandes séparées à 120 Hz (Linkwitz-Riley, somme à plat) : le grave a son
// propre plafond, puis l'ensemble est plafonné à -0,3 dBFS. Chaque étage regarde 4 ms en avance :
// le gain descend en douceur AVANT la crête (aucun écrêtage, aucun grésillement) et remonte en
// 150-250 ms (pas de pompage audible, pas de distorsion du grave).
class AuraLimit extends AudioWorkletProcessor {
  constructor() {
    super();
    var sr = sampleRate;
    this.D = Math.max(16, Math.round(0.004 * sr));
    this.ceil = Math.pow(10, -1 / 20); this.lowCeil = Math.pow(10, -8 / 20);
    this.relLow = 1 - Math.exp(-1 / (0.25 * sr)); this.relAll = 1 - Math.exp(-1 / (0.15 * sr));
    // Étage général : relâchement rapide (40 ms) après une crête isolée, lent (250 ms) quand la
    // limitation dure ; ainsi une crête ne creuse plus le passage qui suit.
    this.relFast = 1 - Math.exp(-1 / (0.065 * sr)); this.relSlow = 1 - Math.exp(-1 / (0.28 * sr));
    this.avgK = 1 - Math.exp(-1 / (0.35 * sr));
    // Butterworth 2e ordre à 120 Hz, deux fois de suite = Linkwitz-Riley 4e ordre
    var w = 2 * Math.PI * 120 / sr, cw = Math.cos(w), al = Math.sin(w) / (2 * Math.SQRT1_2), a0 = 1 + al;
    this.lp = [(1 - cw) / 2 / a0, (1 - cw) / a0, (1 - cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0];
    this.hp = [(1 + cw) / 2 / a0, -(1 + cw) / a0, (1 + cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0];
    this.st = new Float64Array(16);          // états des 8 filtres (2 voies x 2 bandes x 2 étages)
    this.low = this.stage(); this.all = this.stage();
    this.dl = new Float32Array(this.D); this.dr = new Float32Array(this.D);
    // Compensation de niveau : douce et lissée (≈ 3,2 s / 8 s) pour éviter toute baisse de voix.
    this.eP = 0; this.eR = 0; this.ag = 1; this.hpP = [0, 0, 0, 0]; this.hpR = [0, 0, 0, 0];
    this.hpA = Math.exp(-2 * Math.PI * 150 / sr);
    this.kDown = 1 - Math.exp(-128 / (3.2 * sr)); this.kUp = 1 - Math.exp(-128 / (8 * sr));
    this.slew = Math.pow(10, 1.1 / 20 * 128 / sr);
    var self = this;
    this.port.onmessage = function (e) {
      if (e.data.dispose) { self.disposed = true; return; } if (e.data.low) self.lowCeil = e.data.low; };
  }
  stage() {
    var D = this.D;
    // minimum sur D + 1 échantillons : la crête lue D échantillons plus tard est encore couverte
    return { r: new Float32Array(D + 1), dq: new Int32Array(D + 2), h: 0, t: 0, n: 0, s: 1, avg: 1,
             box: new Float64Array(D).fill(1), bi: 0, sum: D, bufL: new Float32Array(D), bufR: new Float32Array(D) };
  }
  biq(c, k, x) {      // filtre k (forme directe II transposée)
    var st = this.st, y = c[0] * x + st[2 * k];
    st[2 * k] = c[1] * x - c[3] * y + st[2 * k + 1];
    st[2 * k + 1] = c[2] * x - c[4] * y;
    return y;
  }
  // Gain anticipé : minimum glissant du gain nécessaire sur D échantillons, remontée lente,
  // puis moyenne glissante sur D : le gain atteint la valeur voulue exactement à la crête.
  gainFor(g, peak, ceil, rel, i) {
    var D = this.D, M = D + 1, need = peak > ceil ? ceil / peak : 1;
    // file monotone (indices) pour le minimum glissant
    var dq = g.dq, cap = M + 1;
    while (g.n && dq[g.h] < i - D) { g.h = (g.h + 1) % cap; g.n--; }
    g.r[i % M] = need;
    while (g.n > 0 && g.r[dq[(g.t - 1 + cap) % cap] % M] >= need) { g.t = (g.t - 1 + cap) % cap; g.n--; }
    dq[g.t] = i; g.t = (g.t + 1) % cap; g.n++;
    var held = g.r[dq[g.h] % M];
    if (rel < 0) {                                  // relâchement adapté (étage général)
      g.avg += (g.s - g.avg) * this.avgK;
      var heavy = (1 - g.avg) * 8; heavy = heavy > 1 ? 1 : heavy;     // ≈ 1 dB de réduction moyenne = lent
      rel = this.relFast + (this.relSlow - this.relFast) * heavy;
    }
    g.s = held < g.s ? held : g.s + (held - g.s) * rel;
    g.sum += g.s - g.box[g.bi]; g.box[g.bi] = g.s; g.bi = (g.bi + 1) % D;
    var v = g.sum / D;
    return v > 1 ? 1 : v;
  }
  // énergie (au-dessus de 150 Hz) d'un bloc stéréo, filtre passe-haut d'ordre 1 par voie
  energy(a, b, st) {
    if (!a) return 0;
    b = b || a;
    var k = this.hpA, e = 0;
    for (var i = 0; i < a.length; i++) {
      var yl = k * (st[0] + a[i] - st[1]); st[1] = a[i]; st[0] = yl;
      var yr = k * (st[2] + b[i] - st[3]); st[3] = b[i]; st[2] = yr;
      e += yl * yl + yr * yr;
    }
    return e / a.length;
  }
  process(inputs, outputs) {
    if (this.disposed) return false;
    var inp = inputs[0], out = outputs[0];
    var xl = inp[0], xr = inp[1] || inp[0], yl = out[0], yr = out[1] || out[0];
    if (!xl) { yl.fill(0); if (yr !== yl) yr.fill(0); return true; }
    var D = this.D, lo = this.low, al = this.all;
    // compensation de niveau (si l'original est branché sur la 2e entrée)
    var ref = inputs[1], g0 = this.ag;
    if (ref && ref[0]) {
      var eP = this.energy(xl, xr, this.hpP), eR = this.energy(ref[0], ref[1], this.hpR);
      this.eP += (eP - this.eP) * (eP > this.eP ? this.kDown : this.kUp);
      this.eR += (eR - this.eR) * (eR > this.eR ? this.kDown : this.kUp);
      if (this.eR > 1e-8 && this.eP > 1e-10) {
        var tgt = Math.sqrt(this.eR / this.eP) * 0.944;           // 0,5 dB sous l'original : marge pour les crêtes
        tgt = tgt > 1 ? 1 : (tgt < 0.76 ? 0.76 : tgt);
        this.ag = tgt > g0 ? Math.min(tgt, g0 * this.slew) : Math.max(tgt, g0 / this.slew);
      }
    }
    var g1 = this.ag, dg = (g1 - g0) / xl.length;
    if (this.i === undefined) this.i = 0;
    for (var j = 0; j < xl.length; j++) {
      var i = this.i++;
      if (this.i > 1e9) { this.i = 0; lo.dq.fill(0); lo.h = lo.t = lo.n = 0; al.dq.fill(0); al.h = al.t = al.n = 0; }
      var gg = g0 + dg * (j + 1), l = xl[j] * gg, r = xr[j] * gg;
      var ll = this.biq(this.lp, 1, this.biq(this.lp, 0, l)), lr = this.biq(this.lp, 3, this.biq(this.lp, 2, r));
      var hl = this.biq(this.hp, 5, this.biq(this.hp, 4, l)), hr = this.biq(this.hp, 7, this.biq(this.hp, 6, r));
      // 1. grave seul
      var pl = Math.abs(ll), pr = Math.abs(lr);
      var gl = this.gainFor(lo, pl > pr ? pl : pr, this.lowCeil, this.relLow, i);
      var k = i % D;
      var dl = lo.bufL[k], dr = lo.bufR[k];            // échantillons d'il y a D (grave)
      lo.bufL[k] = ll; lo.bufR[k] = lr;
      var dhl = al.bufL[k], dhr = al.bufR[k];          // aigus retardés d'autant (alignement)
      al.bufL[k] = hl; al.bufR[k] = hr;
      var sl = dl * gl + dhl, sr = dr * gl + dhr;
      // 2. ensemble (deuxième anticipation sur le signal recombiné)
      var ps = Math.abs(sl), qs = Math.abs(sr);
      var ga = this.gainFor(al, ps > qs ? ps : qs, this.ceil, -1, i);
      var ol = this.dl[k], or = this.dr[k];
      this.dl[k] = sl; this.dr[k] = sr;
      yl[j] = ol * ga;
      if (yr !== yl) yr[j] = or * ga;
    }
    return true;
  }
}
registerProcessor('aura-limit', AuraLimit);
class MotionBands {
  constructor(rate, meterPole) {
    this.low = 1 - Math.exp(-2 * Math.PI * 340 / rate);
    this.high = 1 - Math.exp(-2 * Math.PI * 1750 / rate);
    this.meter = meterPole;
    this.onsetPole = 1 - Math.exp(-1 / (.007 * rate));
    this.fade = 1 - Math.exp(-1 / (.05 * rate));
    this.filters = new Float64Array(12); // L, R and integrated side, four states per input.
    this.band = Array.from({length:3}, () => ({
      ll:0, rr:0, lr:0, dd:0, ss:0, ds:0, mid:0, side:0,
      previousSide:0, weight:0, target:0, balance:0, balanceTarget:0, visualWeight:0, visualMask:0, onsetBase:0, onsetFast:0, onsetFloor:0,
    }));
    // 16.2 : enveloppes rapide / lente du signal central de chaque bande, pour isoler l'attaque.
    this.separate = false;
    this.voiceGuard = 0;
    this.impactOnly = false;
    this.envFastPole = 1 - Math.exp(-1 / (.004 * rate));
    this.envSlowPole = 1 - Math.exp(-1 / (.14 * rate));
    this.transAttack = 1 - Math.exp(-1 / (.001 * rate));
    this.transRelease = 1 - Math.exp(-1 / (.06 * rate));
    this.envFast = new Float64Array(3);
    this.envSlow = new Float64Array(3);
    this.transient = new Float64Array(3);
  }

  split(value, k) {
    const f = this.filters;
    f[k] += this.low * (value - f[k]);
    f[k+1] += this.low * (f[k] - f[k+1]);
    f[k+2] += this.high * (value - f[k+2]);
    f[k+3] += this.high * (f[k+2] - f[k+3]);
  }

  observe(index, l, r) {
    const b = this.band[index], p = this.meter;
    const mid = (r + l) * .5, side = (r - l) * .5 + (this.separate ? 1e-20 : 0), d = mid - b.mid;
    const averagedSide = .5 * (side + b.previousSide);
    b.ll += p * (l*l - b.ll);
    b.rr += p * (r*r - b.rr);
    b.lr += p * (l*r - b.lr);
    b.dd += p * (d*d - b.dd);
    b.ss += p * (averagedSide*averagedSide - b.ss);
    b.ds += p * (d*averagedSide - b.ds);
    b.mid = mid;
    b.previousSide = side;
    b.side = side;
    b.onsetFast += this.onsetPole * (side*side - b.onsetFast);
    if (this.separate) {
      const level = mid < 0 ? -mid : mid, fast = this.envFast, slow = this.envSlow, part = this.transient;
      fast[index] += this.envFastPole * (level - fast[index]);
      slow[index] += this.envSlowPole * (level - slow[index]);
      let rise = (fast[index] / (slow[index] + 1e-7) - 1.35) / 1.4;
      rise = rise < 0 ? 0 : rise > 1 ? 1 : rise;
      part[index] += (rise > part[index] ? this.transAttack : this.transRelease) * (rise - part[index]);
    }
  }

  // Poids d'une bande dans la correction : seule la part isolée est déplacée.
  share(i, b) {
    if (!this.separate) return b.visualWeight;
    const guard = 1 - (i === 1 ? .85 : .60) * this.voiceGuard;
    return (this.impactOnly ? this.transient[i] : b.visualWeight) * guard;
  }

  select(kind, direction, pan, power) {
    let count = 0;
    for (const b of this.band) {
      const left = Math.sqrt(b.ll), right = Math.sqrt(b.rr);
      const bandPan = (right - left) / (right + left + 1e-9);
      const coherent = b.lr / (left * right + 1e-12);
      const phaseRelation = b.ds / (Math.sqrt(b.dd*b.ss) + 1e-12);
      const evidence = kind === "level" ? direction*bandPan > Math.max(.033, .32*Math.abs(pan)) && coherent > .78
        : kind === "delay" && direction*phaseRelation > .14;
      b.target = Number(evidence && b.ll + b.rr > Math.max(1e-8,.025 * power));
      // When level and arrival cues oppose one another, reduce the conflicting
      // in-phase side in that band before adding the delay-derived correction.
      b.balanceTarget = kind === "delay" && b.target
        ? Math.min(.72, Math.max(0, (-direction*bandPan - .012) * 11)) : 0;
      count += b.target;
    }
    if (count < 2) for (const b of this.band) b.target = b.balanceTarget = 0;
    return count;
  }

  correct(l, r, q, phaseGain, levelGain, visualGain) {
    this.split(l,0);
    this.split(r,4);
    const f = this.filters;
    this.observe(0, f[1], f[5]);
    this.observe(1, f[3]-f[1], f[7]-f[5]);
    this.observe(2, l-f[3], r-f[7]);
    this.split(q,8);
    // Steer part of the diffuse mid signal; leave the bass and coherent centre alone.
    let visualCorrection = 0;
    for (let i = 1; i < this.band.length; i++) {
      const b = this.band[i];
      b.visualWeight += this.fade * (b.visualMask - b.visualWeight);
      visualCorrection += b.mid * this.share(i, b);
    }
    return visualGain * visualCorrection + this.contribution(0,f[9],phaseGain,levelGain) +
      this.contribution(1,f[11]-f[9],phaseGain,levelGain) +
      this.contribution(2,q-f[11],phaseGain,levelGain);
  }

  contribution(index, phase, phaseGain, levelGain) {
    const b = this.band[index];
    b.weight += this.fade * (b.target - b.weight);
    b.balance += this.fade * (b.balanceTarget - b.balance);
    return b.weight * (phaseGain * (phase - b.balance*b.side/14) + levelGain * b.side);
  }

  reset() {
    this.filters.fill(0);
    for (const b of this.band) {
      b.ll = b.rr = b.lr = b.dd = b.ds = b.ss = b.mid = b.side = b.previousSide = b.target = b.weight = b.balance = b.balanceTarget = b.visualWeight = b.visualMask = b.onsetBase = b.onsetFast = b.onsetFloor = 0;
    }
    this.envFast.fill(0); this.envSlow.fill(0); this.transient.fill(0);
    {
    }
  }

  releaseScene() {
    for (const b of this.band) b.target = b.balanceTarget = b.visualMask = 0;
  }
}

// 16.9 : relief des attaques, sans latence. L'excès d'énergie de l'attaque est mesuré par bande et par
// voie : c'est la position de l'impact lui-même. Un son centré donne zéro. Réglages issus du banc d'essai.
const RELIEF_DET = {"imageConflict": 0.65, "win": 20, "r0": 2, "g0": 1, "nb": 1, "span": 4.6058, "k0": 0.6, "hold": 0.055, "bandW": [0, 1, 1, 1.0736, 1.0736, 0.8589], "trust": 0, "voice": 0.5, "flip": 0, "widen": 5.37, "xtc": 0.2, "band0": 0.9273, "tonal": 0.48, "phase": 0.52};
const RELIEF_SCENE = {"up":1.95, "dip":0.8, "trail":[0.4, 0.56, 0.48], "gate0":3.5, "gate1":1};
const RELIEF = {"floor": 1.172, "norm": 0.8779, "edge0": 1.6, "edge1": 1, "down": 0.0541, "low": 0.6032, "curve": 1, "image": 1, "beat": 0.35, "voice": 0.311, "pitch": 0.45, "speakers": {"cap": 1.0907, "spread": 1.514, "punch": 0.701, "duck": 2.57, "cross": -0.774, "crossMs": 0.19, "crossHz": 2201.9975, "tail": 0.2, "loop": 1}, "headphones": {"cap": 1.09, "spread": 1.14, "punch": 0.6, "duck": 0.5, "cross": 0.2, "crossMs": 0.5, "crossHz": 1500, "tail": 0.8, "loop": 0}, "voiceMid": 0.25, "hold": 0.2314, "context": 0.3592, "memory": 0.8753, "loud0": 1.2109, "loud1": 0.5, "other": 0.2318, "voiceQ": 0.174, "abs0": 0.0015, "abs1": 0.004, "mode": 1, "jump0": 0.481, "jump1": 0.216, "jumpC": 0.002, "gateStrong": 0.954, "imageJump": 0.077, "tailK": 9.452, "tailCut": -0.1, "shadow": [0.35, 0.75, 1], "riseGate": 1.208, "moveRoom": 1, "burst": 0.12, "burst0": 1.25, "burst1": 0.8, "burstTilt": 0.15, "burstW": [0, 0.5, 1, 1, 1, 0.7], "rebound": 0, "rbTaps": [0.009, 0.017, 0.029], "rbGain": [0.5, 0.3, 0], "crestT": 0.3, "forgetT": 0.11, "body": 0.09, "bodyT": 0.8, "bodyLean": 0.45, "bodyDuck": -1, "bodyVoice": 0.5, "burstVoice": 0.5, "solo": 1, "dolbyGain": 1.18, "dolbyBurstW": [0, 1, 1, 0.8, 0.6, 0.4], "lean0": 0.225, "lean1": 0.08};
const flush = v => v < 1e-12 && v > -1e-12 ? 0 : v;
class ImpactRelief {
  constructor(rate) {
    const pole = seconds => 1 - Math.exp(-1 / (seconds * rate));
    this.rate = rate;
    this.fast = pole(.0025); this.medium = pole(.022); this.slow = pole(.12);
    this.up = pole(.0012); this.down = pole(RELIEF.down); this.release = pole(.085);
    this.follow = pole(.006); this.snap = pole(.0006); this.trust = pole(.004);
    this.forget = Math.exp(-1 / (RELIEF.forgetT * rate));
    this.fl = new Float64Array(6); this.fr = new Float64Array(6);
    this.ml = new Float64Array(6); this.sl = new Float64Array(6); this.sr = new Float64Array(6);
    this.env = new Float64Array(6); this.pos = new Float64Array(6); this.edge = new Float64Array(6);
    this.bFS = new Float64Array(6); this.bSS = new Float64Array(6); this.bFM = new Float64Array(6); this.bG = new Float64Array(6);
    this.rbL = new Float32Array(2048); this.rbR = new Float32Array(2048); this.rbC = 0; this.rbLoL = this.rbLoR = 0;
    this.rbT = RELIEF.rbTaps.map(t => Math.min(2000, Math.round(t * rate))); this.rbPole = 1 - Math.exp(-2 * Math.PI * 5000 / rate);
    this.bodyW = new Float64Array(6); this.bodyS = new Float64Array(6); this.bodySz = new Float64Array(6);
    this.bodyFall = Math.exp(-1 / (RELIEF.bodyT * rate));
    this.crest = new Float64Array(6); this.crestFall = Math.exp(-1 / (RELIEF.crestT * rate));
    this.weight = [RELIEF.low, .8, 1, 1, 1, 1];
    // 17.9 : 6 bandes propres au relief (son joué et son à venir), mêmes filtres en cascade que MotionBands.
    this.xo = [200, 500, 1100, 2400, 5000].map(f => 1 - Math.exp(-2 * Math.PI * f / rate));
    this.playF = new Float64Array(20); this.playL = new Float64Array(6); this.playR = new Float64Array(6);
    this.shadowBand = [0, 0, 1, 1, 2, 2]; this.highBand = [0, 0, 0, 0, 1, 1];
    this.size = 2 ** Math.ceil(Math.log2(rate * .03));
    this.line = new Float32Array(this.size);
    this.lineL = new Float32Array(this.size); this.lineR = new Float32Array(this.size);
    this.near = Math.round(.009 * rate); this.far = Math.round(.023 * rate);
    this.lowPole = pole(1 / (2 * Math.PI * 4200));
    // 17.8 : son à venir (anticipation), coupé en bandes par les mêmes filtres que MotionBands.
    this.aheadF = new Float64Array(20); this.aheadL = new Float64Array(6); this.aheadR = new Float64Array(6);
    this.useAhead = false;
    this.aheadLow = 1 - Math.exp(-2 * Math.PI * 340 / rate); this.aheadHigh = 1 - Math.exp(-2 * Math.PI * 1750 / rate);
    // 17.0 : hauteur et traînée (échos du mouvement, filtres d'aigu).
    this.sceneSize = 2 ** Math.ceil(Math.log2(rate * .056));
    this.sceneL = new Float32Array(this.sceneSize); this.sceneR = new Float32Array(this.sceneSize);
    this.trailTaps = [.014, .030, .048].map(s => Math.round(s * rate));
    this.topPole = pole(1 / (2 * Math.PI * 6500)); this.dipPole = pole(1 / (2 * Math.PI * 3800));
    this.sceneGlide = pole(.012);
    this.heightWant = this.driftWant = 0; this.level = 1;
    this.speakers = RELIEF.speakers;
    this.out = null; this.tone = this.lag = this.lagPart = 0; this.stacked = false;
    this.hp = null; this.lagTL = this.lagTR = this.lagCL = this.lagCR = 0; this.kTL = this.kTR = this.kCL = this.kCR = 1;
    this.lagGlide = 1 - Math.exp(-1 / (.08 * rate));
    this.qGate = .05; this.voiceG = 0;
    this.widthGain = new Float64Array(6);
    this.widthAttack = pole(.0013);
    this.widthRelease = pole(.009);
    this.tonal = 0; this.clock = 0; this.pfl = new Float64Array(6); this.pfr = new Float64Array(6);
    this.det = {ms:Math.max(1, Math.round(rate / 1000)), count:0, acc:new Float64Array(8), size:RELIEF_DET.win + 160, ring:new Float64Array((RELIEF_DET.win + 160) * 8), head:0, filled:0, cur:new Float64Array(8), pre:new Float64Array(8), side:0, k:0, top:0, until:-1, moveSide:0, move:0, moveUntil:-1};
    this.qHpPole = 1 - Math.exp(-2 * Math.PI * 450 / rate); const qt = Math.tan(Math.PI * Math.min(1150, rate * 0.42) / rate); this.qAp = (qt - 1) / (qt + 1); this.qMixA = 1 - Math.exp(-1 / (.015 * rate)); this.zero();
  }

  zero() {
    this.leanG = 1; this.leanFall = 1 - Math.exp(-1 / (.06 * this.rate));
    this.rbLoL = this.rbLoR = 0;
    this.sceneCursor = this.topL = this.topR = this.dipL = this.dipR = this.height = this.drift = this.gate = 0;
    this.heightWant = this.driftWant = 0;
    this.cursor = this.low = this.scale = this.side = this.addL = this.addR = this.active = this.burst = this.crossL = this.crossR = 0; this.qLpL = this.qLpR = this.qApXL = this.qApYL = this.qApXR = this.qApYR = this.qMix = 0;
  }

  // Calibrage à l'oreille : force, retard et couleur de l'annulation croisée (haut-parleurs).
  calibrate(values) {
    const limit = (v, lo, hi, base) => Number.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : base, s = RELIEF.speakers;
    this.speakers = values ? {...s, cross:-limit(values.force, 0, .92, -s.cross),
      crossMs:limit(values.delay, .10, .32, s.crossMs), crossHz:limit(values.tone, 1000, 7000, s.crossHz)} : s;
  }

  // 19.2 : tête suivie. Retard et force de l'annulation croisée du relief, côté par côté, mis à l'échelle
  // du réglage d'origine (tête centrée à la distance réglée), recentrage Dolby compris.
  // 19.5 : couleur « au-dessus » personnelle (biquads RBJ), appliquée à la sortie selon this.height.
  setUpCue(spec) {
    this.cue = null;
    if (!spec || !Array.isArray(spec.b)) return;
    const fs = this.rate, secs = [];
    const peak = (f, bw, g) => { const A = Math.pow(10, g / 40), w = 2 * Math.PI * Math.min(f, .45 * fs) / fs, cs = Math.cos(w), sn = Math.sin(w);
      const al = sn * Math.sinh(Math.LN2 / 2 * bw * w / sn), a0 = 1 + al / A;
      return [(1 + al * A) / a0, -2 * cs / a0, (1 - al * A) / a0, -2 * cs / a0, (1 - al / A) / a0]; };
    const shelf = (f, g) => { const A = Math.pow(10, g / 40), w = 2 * Math.PI * f / fs, cs = Math.cos(w), al = Math.sin(w) / 2 * Math.SQRT2, q = 2 * Math.sqrt(A) * al;
      const a0 = (A + 1) + (A - 1) * cs + q;
      return [A * ((A + 1) - (A - 1) * cs + q) / a0, 2 * A * ((A - 1) - (A + 1) * cs) / a0, A * ((A + 1) - (A - 1) * cs - q) / a0,
        -2 * ((A - 1) + (A + 1) * cs) / a0, ((A + 1) + (A - 1) * cs - q) / a0]; };
    for (const [f, bw, g] of spec.b) if (Number.isFinite(f) && Number.isFinite(g) && g) secs.push(peak(f, bw || 1, g));
    if (spec.lo) secs.push(shelf(500, spec.lo));
    this.cue = secs; this.cueZ = new Float64Array(secs.length * 4);
  }

  // 20.0 : hauteur par le son. Appelé à chaque échantillon avec les bandes jouées.
  sndStep(PL, PR) {
    if (!this.snd) {
      this.snd = {env:0, dec:0, ring:new Float32Array(400), rc:0, filled:0, tick:0, rotor:0,
        hfL:0, hfR:0, hfLR:0, all:0, sub:new Float32Array(10), sc:0, subAcc:0, subN:0, rain:0, h:0, on:0, n:0};
    }
    const S = this.snd, rate = this.rate;
    // Pales : enveloppe des graves (bandes 0 et 1), décimée à 400 Hz, autocorrélation toutes les 50 ms.
    const low = Math.abs(.5 * (PL[1] + PR[1]));   // 200–500 Hz : claquements des pales, sans l'ondulation des notes graves
    S.env += (1 - Math.exp(-2 * Math.PI * 60 / rate)) * (low - S.env);
    if (++S.dec >= Math.round(rate / 400)) { S.dec = 0; S.ring[S.rc] = S.env; S.rc = (S.rc + 1) % 400; if (S.filled < 400) S.filled++; }
    // Pluie : aigus (bandes 4 et 5) des deux voies.
    const hl = PL[4] + PL[5], hr = PR[4] + PR[5], all = PL[0] + PL[1] + PL[2] + PL[3] + hl, allR = PR[0] + PR[1] + PR[2] + PR[3] + hr;
    S.hfL += hl * hl; S.hfR += hr * hr; S.hfLR += hl * hr; S.all += all * all + allR * allR; S.subAcc += hl * hl + hr * hr; S.subN++;
    if (S.subN >= Math.round(.02 * rate)) { S.sub[S.sc] = S.subAcc; S.sc = (S.sc + 1) % 10; S.subAcc = 0; S.subN = 0; }
    if (++S.tick < Math.round(.05 * rate)) return;
    S.tick = 0;
    // Pales.
    let rotor = 0;
    if (S.filled >= 400) {
      if (!S.lin) S.lin = new Float32Array(400);
      let m = 0; for (let i = 0; i < 400; i++) m += S.ring[i]; m /= 400;
      let v = 0; for (let i = 0; i < 400; i++) { const d = S.ring[(S.rc + i) % 400] - m; S.lin[i] = d; v += d * d; } v /= 400;
      const depth = Math.sqrt(v) / (m + 1e-9);
      if (m > 3e-4 && v > 1e-12) {
        const L = S.lin;
        let best = 0, bk = 10;
        for (let k = 10; k <= 50; k += 2) { let c = 0, n = 0; for (let i = 0; i < 400 - k; i += 2) { c += L[i] * L[i + k]; n++; } c /= n * v; if (c > best) { best = c; bk = k; } }
        const kLo = Math.max(10, bk - 1), kHi = Math.min(50, bk + 1); best = 0;
        for (let k = kLo; k <= kHi; k++) { let c = 0, n = 0; for (let i = 0; i < 400 - k; i += 2) { c += L[i] * L[i + k]; n++; } c /= n * v; if (c > best) { best = c; bk = k; } }
        const a = (best - .65) / .2, b = (depth - .35) / .2;
        const raw = (a < 0 ? 0 : a > 1 ? 1 : a) * (b < 0 ? 0 : b > 1 ? 1 : b);
        // Un rotor garde la même cadence plusieurs secondes ; une rafale, un roulement ou une note tenue non.
        const kp = S.kPrev || 0, same = Math.abs(bk - kp) <= 1 || Math.abs(bk - 2 * kp) <= 2 || Math.abs(2 * bk - kp) <= 2;
        S.kRun = raw > .2 && same ? Math.min(80, (S.kRun || 0) + 1) : Math.max(0, (S.kRun || 0) - 4);
        if (raw > .2) S.kPrev = bk;
        rotor = S.kRun >= 30 ? Math.max(raw, .5) : 0;
      }
    }
    // Pluie (fenêtre de 200 ms : 10 sous-fenêtres de 20 ms).
    let rain = 0;
    const hf = S.hfL + S.hfR, share = hf / (S.all + 1e-12), corr = Math.abs(S.hfLR) / (Math.sqrt(S.hfL * S.hfR) + 1e-12);
    let mx = 0, sm = 0; for (let i = 0; i < 10; i++) { sm += S.sub[i]; if (S.sub[i] > mx) mx = S.sub[i]; }
    const steady = mx / (sm / 10 + 1e-12);
    if (hf > 1e-6 * Math.round(.05 * rate)) {
      const a = (share - .25) / .2, b = (2.2 - steady) / .8, c = (.55 - corr) / .3, v = 1 - 2 * this.voiceG;
      rain = (a < 0 ? 0 : a > 1 ? 1 : a) * (b < 0 ? 0 : b > 1 ? 1 : b) * (c < 0 ? 0 : c > 1 ? 1 : c) * (v < 0 ? 0 : v);
    }
    S.hfL = S.hfR = S.hfLR = S.all = 0;
    const want = .8 * Math.max(rotor, rain);
    S.h += (want > S.h ? .15 : .05) * (want - S.h);
    S.rotor = rotor; S.rain = rain; S.n++; if (S.h > .2) S.on++;
  }
  setRearCue(spec) {
    this.rcue = null;
    if (!spec || !Array.isArray(spec.b)) return;
    const fs = this.rate, secs = [];
    for (const [f, bw, g] of spec.b) {
      if (!Number.isFinite(f) || !g) continue;
      const A = Math.pow(10, g / 40), w = 2 * Math.PI * Math.min(f, .45 * fs) / fs, cs = Math.cos(w), sn = Math.sin(w);
      const al = sn * Math.sinh(Math.LN2 / 2 * (bw || 1) * w / sn), a0 = 1 + al / A;
      secs.push([(1 + al * A) / a0, -2 * cs / a0, (1 - al * A) / a0, -2 * cs / a0, (1 - al / A) / a0]);
    }
    this.rcue = secs; this.rcueZ = new Float64Array(secs.length * 2);
  }
  rearStep(xL, xR) {
    const S = this.rcue, Z = this.rcueZ, m = .5 * (xL + xR), sd = .5 * (xL - xR); let y = sd;
    for (let k = 0; k < S.length; k++) {
      const c = S[k], j = 2 * k, o = c[0] * y + Z[j];
      Z[j] = c[1] * y - c[3] * o + Z[j + 1]; Z[j + 1] = c[2] * y - c[4] * o; y = o;
      if (Z[j] < 1e-20 && Z[j] > -1e-20) Z[j] = 0; if (Z[j + 1] < 1e-20 && Z[j + 1] > -1e-20) Z[j + 1] = 0;
    }
    const busy = 3 * this.active, g = this.dolbySpace && this.out && this.out.loop ? (busy < 1 ? (1 - busy) * (1 - 0.68 * this.voiceG) : 0) : 0;
    const s2 = sd + g * (y - sd);
    this.cyL = m + s2; this.cyR = m - s2;
  }
  cueStep(xL, xR) {
    const S = this.cue, Z = this.cueZ; let yL = xL, yR = xR;
    for (let k = 0; k < S.length; k++) {
      const c = S[k], j = 4 * k;
      const oL = c[0] * yL + Z[j]; Z[j] = c[1] * yL - c[3] * oL + Z[j + 1]; Z[j + 1] = c[2] * yL - c[4] * oL; yL = oL;
      const oR = c[0] * yR + Z[j + 2]; Z[j + 2] = c[1] * yR - c[3] * oR + Z[j + 3]; Z[j + 3] = c[2] * yR - c[4] * oR; yR = oR;
    }
    for (let j = 0; j < Z.length; j++) if (Z[j] < 1e-20 && Z[j] > -1e-20) Z[j] = 0;
    const h = this.dolbySpace && this.out && this.out.loop ? Math.min(1, this.height) : 0;
    this.cyL = xL + h * (yL - xL); this.cyR = xR + h * (yR - xR);
  }
  headPose(hp) { this.hp = hp && Number.isFinite(hp.x) && Number.isFinite(hp.d) ? hp : null; this.geoTargets(false); }
  geoTargets(jump) {
    const out = this.out; if (!out) return;
    const base = out.crossMs * .001 * this.rate;
    let lL = base, lR = base, kL = 1, kR = 1;
    const hp = this.hp;
    if (hp && out.loop && out.cross < 0) {
      const c = 343, cl = (v, a, b, z) => Number.isFinite(v) ? Math.max(a, Math.min(b, v)) : z;
      const h = cl(hp.spk, .05, .3, .155), a = cl(hp.head, .05, .12, .0875);
      const paths = (x, d, rec) => {
        const eL = x - a, eR = x + a;
        const rLL = Math.hypot(-h - eL, d), rRL = Math.hypot(h - eL, d), rLR = Math.hypot(-h - eR, d), rRR = Math.hypot(h - eR, d);
        let tl = 0, tr = 0, kl = 1, kr = 1;
        if (rec) {
          const Lc = Math.hypot(h + x, d), Rc = Math.hypot(h - x, d), lag = Math.min(.0015, Math.abs(Lc - Rc) / c);
          if (Rc < Lc) { tr = lag; kr = Rc / Lc; } else { tl = lag; kl = Lc / Rc; }
        }
        return {dL:(rRL - rLL) / c + tr - tl, dR:(rLR - rRR) / c + tl - tr, gL:rLL / rRL * kr / kl, gR:rRR / rLR * kl / kr};
      };
      const ref = paths(0, cl(hp.dist, .25, 1.2, .55), false), now = paths(cl(hp.x, -.3, .3, 0), cl(hp.d, .25, 1.2, .55), !!hp.rec);
      const kMax = .92 / -out.cross;
      const side = (d, g, d0, g0) => d <= .1 * d0 ? [base, 0] : [Math.max(.25 * base, Math.min(3 * base, base * d / d0)), Math.min(kMax, g / g0)];
      [lL, kL] = side(now.dL, now.gL, ref.dL, ref.gL); [lR, kR] = side(now.dR, now.gR, ref.dR, ref.gR);
    }
    this.lagTL = lL; this.lagTR = lR; this.kTL = kL; this.kTR = kR;
    if (jump || !hp) { this.lagCL = lL; this.lagCR = lR; this.kCL = kL; this.kCR = kR; }
  }
  // 6 bandes : passe-bas en cascade (2 pôles) à chaque coupure ; bande k = PB(k) − PB(k−1), la dernière = reste.
  heard() { const p = this.pos; return .4 * (p[1] + p[2] + p[3] + p[4] + p[5]); }
  split6(x, f, o, out) {
    const xo = this.xo; let prev = 0;
    for (let k = 0; k < 5; k++) {
      const a = xo[k], j = o + 2 * k;
      f[j] += a * (x - f[j]); f[j + 1] += a * (f[j] - f[j + 1]);
      out[k] = f[j + 1] - prev; prev = f[j + 1];
    }
    out[5] = x - prev;
  }
  ahead(l, r) {
    this.split6(l, this.aheadF, 0, this.aheadL); this.split6(r, this.aheadF, 10, this.aheadR);
    // 20.4 : montée latérale sur 20 ms de son à venir (un côté monte, l'autre moins), mesurée chaque milliseconde.
    const D = this.det, a = this.aheadL, b = this.aheadR;
    D.acc[0] += l * l; D.acc[1] += r * r;
    D.acc[2] += a[0] * a[0] + a[1] * a[1]; D.acc[3] += b[0] * b[0] + b[1] * b[1];
    D.acc[4] += a[2] * a[2] + a[3] * a[3]; D.acc[5] += b[2] * b[2] + b[3] * b[3];
    D.acc[6] += a[4] * a[4] + a[5] * a[5]; D.acc[7] += b[4] * b[4] + b[5] * b[5];
    if (++D.count < D.ms) return;
    D.count = 0;
    const ring = D.ring, at = D.head;
    for (let k = 0; k < 8; k++) { ring[at * 8 + k] = D.acc[k] + 1e-14; D.acc[k] = 0; }
    D.head = (at + 1) % D.size;
    if (++D.filled < D.size) return;
    const P = RELIEF_DET, W = P.win, cur = D.cur, pre = D.pre;
    cur.fill(0); pre.fill(0);
    for (let j = 1; j <= W; j++) { const o = ((at - j + 1 + D.size) % D.size) * 8; for (let k = 0; k < 8; k++) cur[k] += ring[o + k]; }
    for (let j = W + 20; j < W + 140; j++) { const o = ((at - j + 1 + D.size) % D.size) * 8; for (let k = 0; k < 8; k++) pre[k] += ring[o + k]; }
    const dB = k => 10 * Math.log10((cur[k] / W) / (pre[k] / 120));
    // Retrancher le fond séparément dans chaque bande et dans chaque voie.
    const excess = k => Math.max(0, cur[k] - pre[k] * W / 120);
    const lowL = excess(2), lowR = excess(3), midL = excess(4), midR = excess(5);
    const highL = excess(6), highR = excess(7);
    const lowTotal = lowR + lowL, upperTotal = midR + midL + highR + highL;
    D.lowLean = (lowR - lowL) / (lowTotal + 1e-12);
    D.upperLean = (midR - midL + highR - highL) / (upperTotal + 1e-12);
    D.upperShare = upperTotal / (upperTotal + lowTotal + 1e-12);
    D.lowRise = Math.max(dB(2), dB(3));
    const rl = dB(0), rr = dB(1), side = rr > rl ? 1 : -1, top = rr > rl ? rr : rl, gap = rr > rl ? rr - rl : rl - rr;
    // Une attaque peut changer de côté au sein d'un mix déjà fort, sans hausse de volume.
    const energy = cur[0] + cur[1], priorEnergy = pre[0] + pre[1];
    const balance = (cur[1] - cur[0]) / (energy + 1e-12);
    const priorBalance = (pre[1] - pre[0]) / (priorEnergy + 1e-12);
    const movement = side * (balance - priorBalance);
    if (top >= -2.2 && top < 1.8 && gap >= 2.8 && side * balance >= .43 && movement >= .37 &&
        energy >= .00055 * W * D.ms && Math.abs(priorBalance) <= .25) {
      D.moveSide = side;
      D.move = Math.min(1, .55 + 1.75 * (movement - .32));
      D.moveUntil = this.clock + Math.round((W / 1000 + .027) * this.rate);
    }
    let nb = 0;
    for (let g = 0; g < 3; g++) if (dB(2 + 2 * g + (side > 0 ? 1 : 0)) >= 3) nb++;
    if (top >= P.r0 && gap >= P.g0 && nb >= P.nb) {
      const k = Math.min(1, (top - P.r0) / P.span + P.k0), free = this.clock > D.until;
      // Le côté reste verrouillé pendant le choc : un son plus faible de l'autre côté ne le retourne pas.
      if (free || side === D.side || top >= D.top + P.flip) {
        if (free || side !== D.side) D.top = top; else if (top > D.top) D.top = top;
        if (free || side !== D.side || k > D.k) D.k = k;
        D.side = side;
        D.until = this.clock + Math.round((P.hold + W / 1000) * this.rate);
      }
    }
  }
  feed(l, r) { this.clock++; this.split6(l, this.playF, 0, this.playL); this.split6(r, this.playF, 10, this.playR); }

  // trust : confiance (0 = coupé) ; image : position confirmée par l'image (0 = aucune) ; used : déplacement déjà appliqué.
  process(bands, trust, amount, out, image, used, active, visualConflict) {
    if (out !== this.out) {
      this.out = out;
      this.tone = 1 - Math.exp(-2 * Math.PI * out.crossHz / this.rate);
      const lag = out.crossMs * .001 * this.rate;
      this.lag = Math.floor(lag); this.lagPart = lag - this.lag;
      this.geoTargets(true);
    }
    let scale = this.scale + this.trust * (trust - this.scale);
    if (!trust && scale < 1e-6) scale = 0;
    this.scale = scale;
    const FL = this.fl, FR = this.fr, ML = this.ml, SL = this.sl, SR = this.sr;
    const ENV = this.env, POS = this.pos, EDGE = this.edge, WEIGHT = this.weight;
    const kFast = this.fast, kMedium = this.medium, kSlow = this.slow, kUp = this.up, kDown = this.down;
    const kRelease = this.release, kFollow = this.follow, kSnap = this.snap, kForget = this.forget;
    const floor = RELIEF.floor, norm = RELIEF.norm, edge0 = RELIEF.edge0, edge1 = RELIEF.edge1;
    const curve = RELIEF.curve, imageK = RELIEF.image;
    const jumpMode = RELIEF.mode, jump0 = RELIEF.jump0, jump1 = RELIEF.jump1, jumpC = RELIEF.jumpC;
    const gateStrong = RELIEF.gateStrong, imageJump = RELIEF.imageJump, riseGate = RELIEF.riseGate, moveRoom = RELIEF.moveRoom;
    const tailK = RELIEF.tailK, tailCut = RELIEF.tailCut, CREST = this.crest, crestFall = this.crestFall, SHADOW = RELIEF.shadow;
    const cap = out.cap, spread = out.spread, punch = out.punch, duckK = out.duck * (this.strong && out.loop ? 1.2 : 1);
    const scaleOne = Math.min(1, scale), gate = this.gate, ampOne = Math.min(1.3, amount);
    const useAhead = this.useAhead, AHL = useAhead ? this.aheadL : this.playL, AHR = useAhead ? this.aheadR : this.playR;
    const PL = this.playL, PR = this.playR, SB = this.shadowBand, HB = this.highBand;
    if (this.heightSound && out.loop) this.sndStep(PL, PR);
    let side = 0, left = 0, right = 0, nearL = 0, nearR = 0, peak = 0, burst = 0, e1L = 0, e1R = 0, e2L = 0, e2R = 0;
    let dirSum = 0, bodyOn = false, jumpSeen = false;
    // Note de musique ou voix (son tonal) : ce n'est pas un choc, le détecteur se retient.
    const DT = this.det;
    const lowLean = DT.lowLean || 0, upperLean = DT.upperLean || 0;
    const lowConfirmed = Math.abs(lowLean) >= 0.53 && DT.lowRise > 4;
    const upperConfirmed = Math.abs(upperLean) >= .17 && DT.upperShare >= .14;
    const agrees = !upperConfirmed || lowLean * upperLean > 0;
    const imageConfirmsUpper = upperConfirmed && visualConflict * upperLean > 0;
    const useLow = lowConfirmed && agrees && (!visualConflict || visualConflict * lowLean > 0);
    let forceSide = DT.side;
    if (useLow) forceSide = Math.sign(lowLean);
    else if (imageConfirmsUpper) forceSide = Math.sign(upperLean);
    const lowOnly = useLow && !upperConfirmed;
    const split = lowConfirmed && upperConfirmed && !agrees && imageConfirmsUpper;
    const activeHit = active && this.useAhead && this.clock <= DT.until;
    const agreesWithImage = visualConflict * forceSide >= 0;
    const displacement = !activeHit && active && this.useAhead && this.clock <= DT.moveUntil
      ? DT.move * (1 - .72 * this.tonal) : 0;
    const forced = activeHit ? DT.k * (1 - RELIEF_DET.tonal * this.tonal)
      * (agreesWithImage ? 1 : RELIEF_DET.imageConflict) * amount : 0;
    // Choc latéral repéré : sa propre confiance, et le seuil de penchant ne l'efface pas.
    if (forced) { const own = forced * RELIEF_DET.trust * (1 - RELIEF_DET.voice * this.voiceG); if (scale < own) scale = own; }
    // 19.0 : penchant d'ensemble de ce qui arrive (bandes 1 à 5), tenu ≈ 60 ms après l'attaque.
    let leanG = 1;
    const fitOn = !!(this.dolbyFit && this.dolbySpace && out.loop), fitK = (fitOn ? RELIEF.dolbyGain : 1) * (out.loop ? (this.userGain || 1) : 1);
    if (RELIEF.lean0 && out.loop) {
      let sl = 0, sr = 0; for (let i = 1; i < 6; i++) { sl += FL[i]; sr += FR[i]; }
      const ln = (sr > sl ? sr - sl : sl - sr) / (sl + sr + 1e-12);
      let want = (ln - RELIEF.lean0) / RELIEF.lean1; want = want < 0 ? 0 : want > 1 ? 1 : want;
      this.leanG += (want > this.leanG ? this.up : this.leanFall) * (want - this.leanG); leanG = this.leanG;
    }
    if (forced && leanG < forced) leanG = forced;
    const bodyK = out.loop ? RELIEF.body * (this.strong ? 1.25 : 1) : 0, bodyFall = this.bodyFall, BWT = this.bodyW, BSD = this.bodyS, SZ = this.bodySz;
    for (let i = 0; i < 6; i++) {
      const l = PL[i], r = PR[i], bm = .5 * (l + r);
      // 1e-20 : évite les nombres dénormalisés, très lents à calculer.
      // 17.8 : repérage sur le son à venir, rendu sur le son joué.
      const lA = AHL[i], rA = AHR[i];
      const al = (lA < 0 ? -lA : lA) + 1e-20, ar = (rA < 0 ? -rA : rA) + 1e-20;
      let fl = FL[i]; fl += kFast * (al - fl); FL[i] = fl;
      let fr = FR[i]; fr += kFast * (ar - fr); FR[i] = fr;
      let ml = ML[i]; ml += kMedium * (al + ar - ml); ML[i] = ml;
      let sl = SL[i]; sl += kSlow * (al - sl); SL[i] = sl;
      let sr = SR[i]; sr += kSlow * (ar - sr); SR[i] = sr;
      const dl = fl - floor * sl, dr = fr - floor * sr;
      const xl = dl > 0 ? dl : 0, xr = dr > 0 ? dr : 0, total = xl + xr;
      let want = 0, env = ENV[i], pos = POS[i], edge = EDGE[i];
      burst += total;
      // 17.3 : saut d'équilibre. Un son latéral change l'écart droite − gauche bien plus vite que d'habitude,
      // même noyé dans une musique ou des voix centrées (qui montent des deux côtés à la fois).
      const jump = (fr - fl) - (sr - sl), jumpAbs = jump < 0 ? -jump : jump;
      const jumpN = jumpAbs / (sl + sr + jumpC);
      const jumpGate = image * jump > 0 ? jump0 - imageJump : jump0;
      if (jumpMode && jumpN > jumpGate && (!riseGate || (jump > 0 ? fr > riseGate * sr : fl > riseGate * sl))) {
        const w = (jumpN - jumpGate) / jump1;
        want = w < 1 ? w : 1;
        if (want > .5) jumpSeen = true;
        edge += (want > edge ? kUp : kRelease) * (want - edge);
        pos += (want > env ? kSnap : kFollow) * (jump / (fl + fr) - pos);
      } else if (jumpMode !== 1 && total > RELIEF.abs0) {
        // Franchise de l'attaque : un choc monte en quelques millisecondes, une syllabe plus lentement.
        let sharp = ((fl + fr) / (ml + .0005) - edge0) / edge1;
        sharp = sharp < 0 ? 0 : sharp > 1 ? 1 : sharp;
        edge += (sharp > edge ? kUp : kRelease) * (sharp - edge);
        const ratio = total / (norm * (sl + sr) + RELIEF.abs1);
        want = (ratio < 1 ? ratio : 1) * edge;
        pos += (want > env ? kSnap : kFollow) * ((xr - xl) / total - pos);
      } else { pos -= (1 - kForget) / (1 + (tailK && (fr - fl) * pos >= -tailCut * (fl + fr) ? tailK * CREST[i] : 0)) * pos; edge -= kRelease * edge; }
      const tailOn = tailK && (fr - fl) * pos >= -tailCut * (fl + fr) ? tailK * CREST[i] : 0;
      env += (want > env ? kUp : kDown / (1 + tailOn)) * (want - env);
      CREST[i] = env > CREST[i] * crestFall ? env : CREST[i] * crestFall;
      if (env < 1e-7) env = 0;
      if (edge < 1e-7) edge = 0;
      // 20.4 : choc latéral repéré à l'avance : seule la part latérale (droite − gauche) de la bande est élargie.
      // Une voix centrée n'a pas de part latérale : elle ne bouge pas. Un son ne change jamais de côté.
      // Part transitoire de chaque voie (ce qui vient d'apparaître au-dessus de son fond) : seule elle est élargie.
      // Un fond stable, même penché de l'autre côté, n'est pas touché ; chaque transitoire s'écarte de son propre côté.
      const pf = this.pfl, pr = this.pfr, widths = this.widthGain;
      pf[i] += kFast * (Math.abs(l) - pf[i]); pr[i] += kFast * (Math.abs(r) - pr[i]);
      if (i && (forced || widths[i] > 1e-5)) {
        const gl = Math.max(0, 1 - 1.08 * SL[i] / (pf[i] + 1e-12));
        const gr = Math.max(0, 1 - 1.08 * SR[i] / (pr[i] + 1e-12));
        const tl = gl * pf[i], tr = gr * pr[i];
        const lateral = (tr - tl) / (tl + tr + 1e-12);
        const agreement = Math.max(0, Math.min(1, (forceSide * lateral + .07) / .32));
        const high = i >= 4;
        const capWidth = out.loop ? (high ? 1.45 : 3.1) : (high ? .80 : 1.55);
        const c = RELIEF_DET.phase;
        const phaseCap = Math.max(0, (1 + c) / (Math.abs(lateral) * (1 - c) + 1e-12) - 1);
        const target = Math.min(capWidth, phaseCap, forced * RELIEF_DET.widen *
          RELIEF_DET.bandW[i] * agreement * (lowOnly || split ? .55 : 1));
        widths[i] += (target > widths[i] ? this.widthAttack : this.widthRelease) * (target - widths[i]);
        const wide = widths[i] * .5 * (gr * r - gl * l);
        side += wide;
        const cross = RELIEF_DET.xtc * lateral * wide;
        if (lateral > 0) nearR += cross;
        else nearL += cross;
      }
      if (displacement && i > 0) {
        // Renforce l'écart présent dans la bande, dans la direction du changement confirmé.
        const pl = this.pfl[i], pr = this.pfr[i];
        const lean = DT.moveSide * (pr - pl) / (pl + pr + 1e-12);
        const agree = Math.max(0, Math.min(1, (lean - .10) / .32));
        side += .51 * displacement * agree * RELIEF_DET.bandW[i] * .5 * (r - l);
      }
      // Seules les attaques franches portent la scène (enveloppe au carré).
      const live = i ? env * env * scaleOne * gate : 0;
      if (HB[i]) { e2L += live * l; e2R += live * r; } else if (i) { e1L += live * l; e1R += live * r; }
      if (pos < 1e-7 && pos > -1e-7) pos = 0;
      POS[i] = pos;
      const p = pos, q = p < 0 ? -p : p;
      // 17.2 : sous une voix centrée, le seuil monte (voir RELIEF.voiceQ).
      // 18.3 : corps de l'impact (voir RELIEF.body).
      if (bodyK) {
        const bw = BWT[i] * bodyFall; BWT[i] = bw;
        const extra = bw - SZ[i];
        if (extra > .01) {
          const sd = BSD[i], lean = (fr - fl) / (fr + fl + 1e-12) * sd;
          let ok = lean / RELIEF.bodyLean; ok = ok < 0 ? 0 : ok > 1 ? 1 : ok;
          let k = bodyK * extra * ok * (1 - RELIEF.bodyVoice * this.voiceG); k = k < .85 ? k : .85;
          if (k > .05) bodyOn = true;
          // Seule la différence est poussée : une voix centrée (gauche = droite) dans la même bande ne bouge pas.
          if (RELIEF.bodyDuck < 0) { if (sd > 0) right += k * (r - l); else left += k * (l - r); }
          else if (sd > 0) { right += k * r; left -= RELIEF.bodyDuck * k * l; } else { left += k * l; right -= RELIEF.bodyDuck * k * r; }
        }
      }
      SZ[i] = 0;
      if (q < .05 + (this.qGate - .05) * (1 - gateStrong * env) || env < .002) continue;
      const openRaw = (q - .05) / .08, open = openRaw < 1 ? openRaw : 1;
      const drive = env * WEIGHT[i] * scale * open * leanG * fitK;
      // Position voulue : élargie d'après le son, puis rapprochée de celle que montre l'image.
      const spreadQ = spread * Math.pow(q, curve);
      let aim = cap < spreadQ ? cap : spreadQ;
      if (image * p > 0) {
        const seen = .10 + .95 * (image < 0 ? -image : image);
        aim += imageK * ((cap < seen ? cap : seen) - aim);
      }
      const room = cap - q - used, limit = room > 0 ? room : 0;
      const pushed = amount * (aim - q), lo = -.35 * q, hi = limit < pushed ? limit : pushed;
      const shift = drive * (lo > hi ? lo : hi) * (moveRoom ? (fl < fr ? fl / (fr + 1e-12) : fr / (fl + 1e-12)) : 1);
      const size = (aim < 1 ? aim : 1) * drive * ampOne;
      if (live > .002) {
        // La scène part de la position élargie de l'impact, pas de celle du mix.
        const move = (p < 0 ? -shift : shift) * bm, duck = (size * duckK * SHADOW[SB[i]] < .85 ? size * duckK * SHADOW[SB[i]] : .85);
        let wl = l - move, wr = r + move;
        if (p > 0) wl *= 1 - duck; else wr *= 1 - duck;
        if (HB[i]) { e2L += live * (wl - l); e2R += live * (wr - r); } else { e1L += live * (wl - l); e1R += live * (wr - r); }
      }
      side += (p < 0 ? -shift : shift) * bm;
      if (p > 0) {
        right += size * punch * r;
        left -= (size * duckK * SHADOW[SB[i]] < .85 ? size * duckK * SHADOW[SB[i]] : .85) * (l - shift * bm);
        if (i) nearR += size * r;
      } else {
        left += size * punch * l;
        right -= (size * duckK * SHADOW[SB[i]] < .85 ? size * duckK * SHADOW[SB[i]] : .85) * (r - shift * bm);
        if (i) nearL += size * l;
      }
      if (size > peak) peak = size;
      SZ[i] = size; if (size > BWT[i]) { BWT[i] = size; BSD[i] = p > 0 ? 1 : -1; }
      dirSum += p > 0 ? size : -size;
    }
    // Quand le grave donne le côté, le médium du transitoire porte une partie de la localisation.
    const presence = lowOnly ? Math.abs(lowLean) : split ? Math.abs(upperLean) : 0;
    // N'appuyer la voie proche que lorsqu'au moins un indice audio
    // confirme ce côté. La voix et les notes établies gardent leur niveau.
    const audioSupport = Math.max(0, lowLean * forceSide, upperLean * forceSide);
    const reliable = Math.min(1, Math.max(0, (audioSupport - .24) / .52));
    const onset = Math.min(1, Math.max(0, (DT.top - 4) / 4));
    const addition = reliable * onset * (1 - this.tonal) * 0.27;
    const safeLift = forced * Math.min(.82, presence * (1 - .8 * this.tonal) * .48 + addition);
    this.directionalLift = (this.directionalLift || 0)
      + this.fast * (forceSide * safeLift - (this.directionalLift || 0));
    const lift = this.directionalLift * (1 - .86 * this.voiceG);
    if (Math.abs(lift) >= .002) { const lb = PL[2] + PL[3] + PL[4], rb = PR[2] + PR[3] + PR[4]; if (lift > 0) { right += lift * .48 * rb; left -= lift * .38 * lb; } else { const al = -lift; left += al * .48 * lb; right -= al * .38 * rb; } }
    this.active = peak; this.burst = burst;
    const st = this.st || (this.st = {n:0, act:0, L:0, R:0, armed:true, burst:0, bEv:0, bArmed:true, body:0, rate:this.rate,
      held:0, ev:false, evPk:0, evLean:1, lq:0});
    if (jumpSeen) { if (!st.ev) { st.ev = true; st.evPk = 0; st.evLean = 1; } st.lq = 0; }
    if (st.ev) {
      if (peak > st.evPk) st.evPk = peak; if (leanG < st.evLean) st.evLean = leanG;
      if (!jumpSeen && ++st.lq > .1 * st.rate) { st.ev = false; if (st.evPk < .25 && st.evLean < .3) st.held++; }
    }
    st.n++; if (peak > .05) st.act++; if (bodyOn) st.body++;
    if (st.armed && peak > .25) { st.armed = false; if (dirSum > 0) st.R++; else st.L++; } else if (!st.armed && peak < .08) st.armed = true;
    // 18.3 : rebond. Réflexions de la part du choc rendue de son côté (nearL / nearR).
    if (RELIEF.rebound && out.loop) {
      const m = 2047, c = this.rbC, T = this.rbT, Gn = RELIEF.rbGain, BL = this.rbL, BR = this.rbR;
      BL[c] = nearL; BR[c] = nearR; this.rbC = (c + 1) & m;
      let eL = Gn[0] * BL[(c - T[0]) & m] + Gn[1] * BL[(c - T[1]) & m] + Gn[2] * BR[(c - T[2]) & m];
      let eR = Gn[0] * BR[(c - T[0]) & m] + Gn[1] * BR[(c - T[1]) & m] + Gn[2] * BL[(c - T[2]) & m];
      this.rbLoL += this.rbPole * (eL - this.rbLoL); this.rbLoR += this.rbPole * (eR - this.rbLoR);
      const k = RELIEF.rebound * (this.strong ? 1.3 : 1);
      left += k * this.rbLoL; right += k * this.rbLoR;
    }
    // La scène n'accompagne que les chocs nettement plus forts que le programme : une syllabe n'y arrive pas.
    let open = (burst / this.level - RELIEF_SCENE.gate0) / RELIEF_SCENE.gate1;
    open = open < 0 ? 0 : open > 1 ? 1 : open;
    this.gate += (open > this.gate ? this.up : this.release) * (open - this.gate);
    if (this.gate < 1e-5) this.gate = 0;
    // Hauteur et traînée du mouvement.
    const S = RELIEF_SCENE, sm = this.sceneSize - 1, sc = this.sceneCursor, glide = this.sceneGlide;
    const hWant = this.heightSound && this.snd ? Math.max(this.heightWant, this.snd.h) : this.heightWant;
    this.height += glide * (hWant - this.height);
    this.drift += glide * (this.driftWant - this.drift);
    if (!this.driftWant && this.drift < 1e-5 && this.drift > -1e-5) this.drift = 0;
    if (!hWant && this.height < 1e-5) this.height = 0;
    this.sceneL[sc] = flush(e1L + e2L); this.sceneR[sc] = flush(e1R + e2R);
    this.sceneCursor = (sc + 1) & sm;
    let addL = 0, addR = 0;
    this.topL = flush(this.topL + this.topPole * (e2L - this.topL)); this.topR = flush(this.topR + this.topPole * (e2R - this.topR));
    this.dipL = flush(this.dipL + this.dipPole * (e2L - this.dipL)); this.dipR = flush(this.dipR + this.dipPole * (e2R - this.dipR));
    if (this.height > .005) {
      addL += this.height * (S.up * (e2L - this.topL) - S.dip * this.dipL);
      addR += this.height * (S.up * (e2R - this.topR) - S.dip * this.dipR);
    }
    if (this.drift > .005 || this.drift < -.005) {
      let k = 0;
      const gains = S.trail;
      for (let i = 0; i < 3; i++) {
        const at = (sc - this.trailTaps[i]) & sm;
        k += gains[i] * (this.sceneL[at] + this.sceneR[at]);
      }
      // Les échos se posent du côté où va la source.
      const echo = .5 * k * (this.drift < 0 ? -this.drift : this.drift);
      if (this.drift > 0) addR += echo; else addL += echo;
      if (this.drift > 0) nearR += echo; else nearL += echo;
    }
    const lean = .5 * this.heard();
    if (lean > .05) nearR += Math.min(1, 1.5 * lean) * addR;
    else if (lean < -.05) nearL += Math.min(1, -1.5 * lean) * addL;
    left += addL; right += addR;
    // 18.2 : éclat des chocs larges (voir RELIEF.burst).
    if (RELIEF.burst && out.loop && trust > 0) {
      const BW = this.dolbyFit && this.dolbySpace ? RELIEF.dolbyBurstW : RELIEF.burstW, FS = this.bFS, SS = this.bSS, FM = this.bFM, G = this.bG, busy = 3 * this.active;
      const free = (busy < 1 ? 1 - busy : 0) * (1 - RELIEF.burstVoice * this.voiceG);
      let add = 0, gMax = 0;
      for (let i = 1; i < 6; i++) {
        const sd = .5 * (PL[i] - PR[i]), md = .5 * (PL[i] + PR[i]), as = (sd < 0 ? -sd : sd) + 1e-20, am = md < 0 ? -md : md;
        let fs = FS[i]; fs += kFast * (as - fs); FS[i] = fs;
        let ss = SS[i]; ss += kSlow * (as - ss); SS[i] = ss;
        let fm = FM[i]; fm += kFast * (am - fm); FM[i] = fm;
        let rise = (fs / (ss + 1e-12) - RELIEF.burst0) / RELIEF.burst1; rise = rise < 0 ? 0 : rise > 1 ? 1 : rise;
        let wide = (fs / (fm + 1e-12) - .25) / .35; wide = wide < 0 ? 0 : wide > 1 ? 1 : wide;
        const fl = FL[i], fr = FR[i], tilt = (fl > fr ? fl - fr : fr - fl) / (fl + fr + 1e-12);
        let even = (RELIEF.burstTilt - tilt) / .2; even = even < 0 ? 0 : even > 1 ? 1 : even;
        const want = rise * wide * even * free;
        let g = G[i]; g += (want > g ? kUp : kRelease) * (want - g); G[i] = g;
        add += BW[i] * g * sd; if (g > gMax) gMax = g;
      }
      // En phase (une copie retardée, essayée, creusait chaque voie en peigne et brouillait les côtés).
      const w = RELIEF.burst * ((this.userBurst || 1) - 1) * add; left += w; right -= w;
      const st2 = this.st;
      if (st2) { const applied = Math.abs(w) > 1e-5; if (applied && gMax > .3) st2.burst++; if (st2.bArmed && applied && gMax > .4) { st2.bArmed = false; st2.bEv++; } else if (!st2.bArmed && (!applied || gMax < .1)) st2.bArmed = true; }
    }
    const mask = this.size - 1, c = this.cursor;
    this.low = flush(this.low + this.lowPole * (side - this.low));
    this.line[c] = this.low;
    // Chemin vers l'oreille opposée. Haut-parleurs : annulé en partie (au-delà de l'écran).
    // Casque : rétabli, retardé et assombri, pour que l'impact sorte de la tête.
    // Un autre étage (Aura 3D) annule déjà le croisement : celui-ci se coupe.
    const k = this.stacked && out.cross < 0 ? (this.steer ? .52 * out.cross : 0) : out.cross;
    let toL, toR;
    if (this.hp) {
      const gl = this.lagGlide;
      this.lagCL += gl * (this.lagTL - this.lagCL); this.lagCR += gl * (this.lagTR - this.lagCR);
      this.kCL += gl * (this.kTL - this.kCL); this.kCR += gl * (this.kTR - this.kCR);
      const iL = Math.floor(this.lagCL), pL = this.lagCL - iL, aL = (c - iL) & mask, bL = (aL - 1) & mask;
      const iR = Math.floor(this.lagCR), pR = this.lagCR - iR, aR = (c - iR) & mask, bR = (aR - 1) & mask;
      toL = k * this.kCL * ((1 - pL) * this.lineR[aL] + pL * this.lineR[bL]);
      toR = k * this.kCR * ((1 - pR) * this.lineL[aR] + pR * this.lineL[bR]);
    } else {
      const at = (c - this.lag) & mask, before = (at - 1) & mask, part = this.lagPart;
      toL = k * ((1 - part) * this.lineR[at] + part * this.lineR[before]);
      toR = k * ((1 - part) * this.lineL[at] + part * this.lineL[before]);
    }
    // Sur haut-parleurs l'annulation est récursive : chaque annulation est elle-même annulée.
    const loop = out.cross < 0 ? out.loop : 0;
    this.crossL = flush(this.crossL + this.tone * (nearL + loop * toL - this.crossL));
    this.crossR = flush(this.crossR + this.tone * (nearR + loop * toR - this.crossR));
    this.lineL[c] = this.crossL; this.lineR[c] = this.crossR;
    const qOn = this.stacked && out.cross < 0 && !this.steer && this.dolbySpace, qTgt = qOn ? 0.15 * out.cross * (1 - 0.68 * this.voiceG) : 0;
    this.qMix = flush(this.qMix + this.qMixA * (qTgt - this.qMix));
    if (Math.abs(this.qMix) > 1e-5 || qOn) { const qPole = this.qHpPole, qa = this.qAp; this.qLpL = flush(this.qLpL + qPole * (nearL - this.qLpL)); this.qLpR = flush(this.qLpR + qPole * (nearR - this.qLpR)); const hpL = nearL - this.qLpL, hpR = nearR - this.qLpR, qOutL = flush(qa * hpL + this.qApXL - qa * this.qApYL), qOutR = flush(qa * hpR + this.qApXR - qa * this.qApYR); this.qApXL = hpL; this.qApYL = qOutL; this.qApXR = hpR; this.qApYR = qOutR; left += this.qMix * qOutR; right += this.qMix * qOutL; } else { this.qLpL = flush(this.qLpL * 0.96); this.qLpR = flush(this.qLpR * 0.96); this.qApXL = flush(this.qApXL * 0.96); this.qApYL = flush(this.qApYL * 0.96); this.qApXR = flush(this.qApXR * 0.96); this.qApYR = flush(this.qApYR * 0.96); }
    this.addL = left + toL; this.addR = right + toR;
    this.cursor = (c + 1) & mask;
    this.side = side + out.tail * (.30 * this.line[(c - this.near) & mask] - .18 * this.line[(c - this.far) & mask]);
  }

  reset() {
    for (const a of [this.fl, this.fr, this.ml, this.sl, this.sr, this.env, this.pos, this.edge, this.line, this.lineL, this.lineR, this.sceneL, this.sceneR, this.playF, this.aheadF, this.crest, this.bFS, this.bSS, this.bFM, this.bG, this.rbL, this.rbR, this.bodyW, this.bodyS, this.bodySz]) a.fill(0);
    this.zero();
    this.directionalLift = 0; this.widthGain.fill(0);
    const d = this.det;
    this.clock = 0;
    this.pfl.fill(0); this.pfr.fill(0);
    d.count = d.head = d.filled = d.side = d.k = d.top = 0;
    d.until = d.moveUntil = -1;
    d.acc.fill(0); d.cur.fill(0); d.pre.fill(0); d.ring.fill(0);
  }
}

class MotionRhythm {
  constructor(step) {
    this.alpha = 1 - Math.exp(-step / .63);
    this.states = new Map();
  }

  measure(track, sound, now) {
    if (!track?.id || !Number.isFinite(track.activity)) return null;
    let m = this.states.get(track.id);
    if (!m || now-m.last > .38) {
      m = {started:now,last:now, x:track.activity, y:sound, xx:0,yy:0,xy:0};
      if (this.states.size >= 4 && !this.states.has(track.id)) this.states.delete(this.states.keys().next().value);
      this.states.set(track.id,m);
    }
    m.last = now;
    const x = track.activity-m.x, y = sound-m.y, a = this.alpha;
    m.x += a*x;
    m.y += a*y;
    m.xx += a*(x*x-m.xx);
    m.yy += a*(y*y-m.yy);
    m.xy += a*(x*y-m.xy);
    m.score = now-m.started >= 1.10 && m.xx >= .001 && m.yy >= .003
      ? m.xy / Math.sqrt(m.xx*m.yy) : null;
  }

  score(track, now) {
    const state = this.states.get(track?.id);
    return state && now-state.last < .38 ? state.score : null;
  }
}

class ImpactClock {
  constructor(rate) {
    this.step = Math.max(16, Math.round(rate*.002));
    this.samples = new Float64Array(128);
    this.peaks = new Float32Array(128);
    this.reset();
  }

  reset() {
    this.samples.fill(0);
    this.peaks.fill(0);
    this.cursor = this.frames = this.sum = this.fast = this.floor = 0;
  }

  observe(sample, left, right) {
    const side = (right-left)*.5, mid = (right+left)*.5;
    this.sum += side*side + .16*mid*mid;
    if (++this.frames < this.step) return;
    const power = this.sum/this.frames;
    this.sum = this.frames = 0;
    this.fast += .54*(power-this.fast);
    this.floor += .046*(power-this.floor);
    this.peaks[this.cursor] = this.fast > Math.max(.000005,3.2*this.floor) ? this.fast : 0;
    this.samples[this.cursor] = sample-this.step+1;
    this.cursor = (this.cursor+1)&127;
  }

  onset(anchor, rate) {
    let sample = anchor, strongest = 0;
    for (let n=1; n<=this.samples.length; n++) {
      const i = (this.cursor-n)&127, current = this.samples[i];
      if (!current || current < anchor-.064*rate) break;
      if (current <= anchor && this.peaks[i] > strongest) {
        strongest = this.peaks[i];
        sample = current;
      }
    }
    if (!strongest) return sample;
    // Walk back the leading edge of the selected burst without attaching it
    // to an earlier transient that is separated by quiet bins.
    for (let n=1; n<=this.samples.length; n++) {
      const i = (this.cursor-n)&127, current = this.samples[i];
      if (current >= sample) continue;
      if (current !== sample-this.step || current < anchor-.064*rate ||
          this.peaks[i] < .18*strongest) break;
      sample = current;
    }
    return sample;
  }
}

// Profils de rendu. « reference » rejoue exactement la 16.0 pour les comparaisons A/B.
const MOTION_OUTPUTS = {
  reference:{lateral:1, impact:1, width:1, depth:1, pair:1, trajectory:.045, presence:0, soften:0, reflections:0, height:0, beyond:0},
  speakers:{lateral:1, impact:1, width:1, depth:1, pair:1, trajectory:.045, presence:.16, soften:.22, reflections:.10, height:.10, beyond:.24},
  headphones:{lateral:.85, impact:.92, width:.55, depth:1.35, pair:.9, trajectory:.075, presence:.21, soften:.28, reflections:.07, height:.19, beyond:.16}
};
// Devenir d'une attaque entendue : corrigée, ou la raison pour laquelle elle ne l'a pas été.
// Modèle logistique appris (17 mesures par attaque), voir banc/train51.py.
// 17.2 : appris sur quatre films 5.1 (Tears of Steel, Sintel, Evil Dead Burn, Street Fighter), vérifié sur leurs 2des moitiés.
const LEARNED_IMPACT = {"mean": [0.14578, 0.25895, 0.32106, -0.36502, -2.33531, 0.65582, 2.2635, 1.75832, 0.0, 0.7041, 0.6563, -0.00566, 0.17067, 0.63281, 0.26678, 0.76858, 0.17811], "std": [0.13837, 0.26717, 0.1793, 0.98732, 0.69482, 0.52038, 0.44053, 0.96075, 0.001, 0.43233, 0.47494, 0.30174, 0.29456, 0.7917, 0.44227, 0.93333, 0.19097], "weights": [-0.78913, 2.1381, 0.09675, -0.12315, -0.02825, 0.39242, 0.26481, 0.36288, 0.0, 0.05868, 0.46806, 0.1547, 0.24398, -0.29523, 0.08487, -0.09821, 0.17402], "bias": -1.19373};
const MISS_KEYS = ["corrected","image","unseen","agreement","conflict","late"];
const FATE_ORDER = {"":0, image:1, unseen:1, agreement:2, conflict:3, late:4, corrected:5};

class StereoMotion {
  constructor(rate) {
    this.rate = rate;
    this.size = 2048;
    this.mask = this.size - 1;
    this.l = new Float32Array(this.size);
    this.r = new Float32Array(this.size);
    this.cursor = 0;
    this.count = 0;
    this.gain = 0;
    this.target = 0;
    this.delay = 0;
    this.sideGain = this.sideTarget = 0;
    this.visualGain = this.visualTarget = 0;
    this.impactWidth = this.impactWidthTarget = 0;
    this.visualTrack = this.visualTrackShot = this.visualRun = this.lastVisualTarget = 0;
    this.powerL = this.powerR = this.cross = 0;
    this.panBaseline = this.panTime = this.panEvidence = 0;
    this.lagRun = this.lagSide = this.previousLagSide = this.lastLagTime = 0;
    this.withoutTrack = 0;
    this.quietTime = 1;
    this.soundLed = false;
    this.direction = 0;
    this.reason = "audio";
    this.meterPole = 1 - Math.exp(-1 / (.050 * rate));
    this.meterStep = 1024 / rate;
    this.rhythm = new MotionRhythm(this.meterStep);
    this.intensity = this.intensityTarget = 1;
    this.impactSeparation = .65;
    this.impactClock = new ImpactClock(rate);
    this.timedImpact = null;
    this.pairBands = [{clock:new ImpactClock(rate)},{clock:new ImpactClock(rate)},{clock:new ImpactClock(rate)}];
    this.pairRun = 0;
    this.pairZones = null;
    this.pairMix = 0;
    this.latestPairImpact = null;
    this.resetPair();
    this.dialogueMode = false;
    this.dialogueGain = this.dialogueTarget = 0;
    this.dialogueVoiceHold = 0;
    this.depthSize = 2 ** Math.ceil(Math.log2(rate*.047));
    this.depthLine = new Float32Array(this.depthSize);
    this.depthTaps = [ .014,.029,.043 ].map(seconds=>Math.round(seconds*rate));
    this.depthCursor = 0;
    this.depthLow = this.depthFast = this.depthFloor = this.depthMix = this.depthTarget = 0;
    this.depthColorFast = this.depthColorSlow = 0;
    this.depthPole = 1 - Math.exp(-2*Math.PI*2200/rate);
    this.depthSmooth = 1 - Math.exp(-1/(.093*rate));
    this.selectedZone = null;
    this.tracePoint = {offset:-1};
    this.wetHeadroom = 1;
    this.contactFocus = this.envelopeDuck = 0;
    this.focusRelease = 1 - Math.exp(-1 / (.075 * rate));
    this.focusTailRelease = 1 - Math.exp(-1 / (.018 * rate));
    this.envelopeRecoveryFast = 1 - Math.exp(-1 / (.040 * rate));
    this.envelopeRecoverySlow = 1 - Math.exp(-1 / (.105 * rate));
    this.envelopeAmbience = 0;
    this.wetRecovery = 1 - Math.exp(-1 / (.022 * this.rate)); this.wetHorizon = Math.max(0, Math.round(.002 * this.rate)); this.wetCap = this.wetHorizon + 4; this.wetIdx = new Float64Array(this.wetCap); this.wetScr = new Float64Array(this.wetCap); this.wetHead = this.wetTail = this.wetCount = this.wetEnv = this.envCtrlSmooth = this.mDry = this.mDelta = this.mShift = this.shotScale = this.hasStereoEnv = 0; this.aShot = 1 - Math.exp(-1 / (.32 * this.rate)); this.aShotRelease=1-Math.exp(-1/(.64*this.rate)); this.wetEnvFall = 1 - Math.exp(-1 / (.014 * this.rate)); this.aStereoEnv = 1 - Math.exp(-1 / (.030 * this.rate));
    this.bands = new MotionBands(rate, this.meterPole);
    this.programmePower = 0;
    this.phaseHold = this.levelHold = 0;
    this.lastPhaseSide = 0;
    this.lagBase = this.lagTrend = 0;
    this.levelPole = 1 - Math.exp(-this.meterStep / .34);
    this.confidence = 0;
    this.midLeft = this.midRight = this.lowSide = this.bassSide = this.directSide = 0;
    this.inputPole = 1 - Math.exp(-2 * Math.PI * 170 / rate);
    this.outputPole = 1 - Math.exp(-2 * Math.PI * 40 / rate);
    this.directPole = 1 - Math.exp(-2 * Math.PI * 280 / rate);
    this.impactAttack = 1 - Math.exp(-1 / (.012 * rate));
    this.impactWidthRelease = 1 - Math.exp(-1 / (.038 * rate));
    this.visualRelease = 1 - Math.exp(-1 / (.065 * rate));
    this.sceneRelease = 1 - Math.exp(-1 / (.012 * rate));
    this.sceneReleaseSamples = 0;
    this.impactHold = this.beatRun = 0;
    this.lastAttack = -Infinity;
    this.attackInterval = this.impactPosition = 0;
    this.lastImpact = null;
    this.impactReject = "";
    this.recentAttacks = [];
    this.contactAttack = null;
    this.contactEnergy = 0;
    this.motionAccent = null;
    this.foleyOnset = null;
    this.foleyFloor = 0;
    this.approachEdge = null;
    this.foleyPrevious = 0;
    this.roomAttack = null;
    this.foleyFloorPole = 1 - Math.exp(-this.meterStep/.29);
    this.pitchWindow = new Float32Array(160);
    this.quietHistory = new Float32Array(12);
    this.quietIndex = this.quietFrames = 0;
    this.foleyMix = this.foleyTarget = 0;
    this.lastBufferedAttack = -Infinity;
    this.impactAge = Infinity;
    this.impactContrast = this.impactPan = 0;
    this.impactOnsetSample = 0;
    this.impactArmed = true;
    this.gainPole = 1 - Math.exp(-1 / (.045 * rate));
    this.maxLag = Math.round(rate * .00027);
    this.scores = new Float32Array(this.maxLag * 2 + 1);
    // 16.1 : attaques gardées en mémoire, ratés classés, profondeur par source.
    this.contactAttacks = [];
    this.attackLog = [];
    this.attackEvents = [];
    this.frameStamps = new Float64Array(12);
    this.frameStampIdx = 0;
    this.frameStampCount = 0;
    this.captureDiagnostics = false;
    this.missCounts = {};
    for (const key of MISS_KEYS) this.missCounts[key] = 0;
    this.markedImpact = null;
    this.armed = null;
    this.audioNow = this.blockTime = 0;
    this.capturePeriod = .113;
    this.depthState = "";
    this.depthTime = this.proximity = 0;
    this.depthCommon = this.depthCommonTarget = 0;
    this.totalFast = this.totalFloor = 0;
    this.presenceA = this.presenceB = 0;
    this.commonSize = 2 ** Math.ceil(Math.log2(rate*.032));
    this.commonLine = new Float32Array(this.commonSize);
    this.commonCursor = 0;
    this.commonTaps = [.007,.013,.021].map(seconds=>Math.round(seconds*rate));
    this.presenceLow = 1 - Math.exp(-2*Math.PI*1800/rate);
    this.presenceHigh = 1 - Math.exp(-2*Math.PI*6500/rate);
    this.depthGlide = 1 - Math.exp(-1/(.24*rate));
    this.pairReject = "";
    this.pairSwaps = 0;
    this.pairCrossUntil = -Infinity;
    this.doubleAvoided = 0;
    this.cue = "";
    this.impactCue = false;
    this.pairChoice = null;
    this.pairEstimates = Array.from({length:3},(_,i)=>({i,share:0,pan:0}));
    this.pairSelected = [{i:0,pan:0},{i:0,pan:0}];
    this.pairChosen = [false,true,true];
    this.voiceHold = this.voiceGuard = this.voiceGuardTarget = 0;
    this.exit = this.exitCandidate = null;
    this.exitFade = 0;
    this.height = this.heightTarget = 0;
    this.doubt = 0;
    this.lastTurn = {sign:0, time:-Infinity};
    // Propriétés créées d'emblée : une forme d'objet stable garde le traitement optimisé.
    this.armSource = this.heldDepth = null;
    this.lastOpposed = -Infinity;
    this.pairMasked = 0;
    this.relief = new ImpactRelief(rate);
    this.pathMix = this.pathWant = this.pathUntil = 0; this.pathTrack=this.pathShot=this.pathEvidence=null;
    this.graphicBed = this.musicBed = false;
    this.panVoice = this.panVoiceHold = this.voiceContext = this.voiceSide = 0;
    this.setOutput("speakers");
  }

  // 0 : normal · 1 : prudence · 2 : mix d'origine sauf impacts francs
  caution() {
    return this.ref ? 0 : this.doubt >= 3 ? 2 : this.doubt >= 1.5 ? 1 : 0;
  }

  addDoubt(amount) {
    if (!this.ref) this.doubt = Math.min(6, this.doubt + amount);
  }

  // Une source suivie qui quitte le cadre du côté où l'on entend encore le son continue sa
  // course au-delà de l'écran, puis s'efface en une à deux secondes.
  followExit(motion, pan, power, levelScale) {
    if (this.caution() || this.dialogueMode) { this.exit = this.exitCandidate = null; return; }
    // Une zone bien suivie qui file vers le bord, dont le son est déjà de ce côté (guidée ou non).
    const guided = this.cue === "visual" && this.visualTarget && this.visualRun >= .20;
    if (motion && !motion.coasting && Math.abs(motion.x) >= .68 && motion.v*motion.x > 0 &&
        (guided || motion.stable >= 3 && (motion.observations || 0) >= 6 && pan*motion.x > .10))
      this.exitCandidate = {side:Math.sign(motion.x), level:guided ? Math.abs(this.lastVisualTarget) : .6,
        id:motion.id, until:this.panTime + .40};
    const candidate = this.exitCandidate;
    const gone = !motion || motion.coasting || motion.id !== candidate?.id;
    if (candidate && !this.exit && gone && this.panTime <= candidate.until) {
      this.exit = {side:candidate.side, level:candidate.level, start:this.panTime};
      this.exitCandidate = null;
    }
    if (candidate && this.panTime > candidate.until) this.exitCandidate = null;
    const exit = this.exit;
    if (!exit) return;
    const age = this.panTime - exit.start;
    const heard = power > .00012 * levelScale && pan * exit.side > .04;
    const back = motion && !motion.coasting && Math.abs(motion.x) < .55;
    if (!heard || back || age > 1.7) { this.exit = null; this.exitFade = 0; return; }
    if (this.target || this.sideTarget) return;
    this.exitFade = age < .5 ? 1 : Math.max(0, 1 - (age - .5) / 1.2);
    this.visualTarget = exit.side * Math.min(1, 1.05 * Math.max(.55, exit.level)) * this.exitFade;
    this.direction = exit.side;
    this.cue = "hors-champ";
  }

  setOutput(name) {
    this.output = MOTION_OUTPUTS[name] ? name : "speakers";
    this.ref = this.output === "reference";
    this.bands.separate = !this.ref;
    this.profile = MOTION_OUTPUTS[this.output];
    this.trajectoryPole = 1 - Math.exp(-1 / (this.profile.trajectory * this.rate));
  }

  // Le curseur « Renfort impacts G/D » règle l'intensité d'un impact déjà validé.
  // À 65 % (valeur d'origine) le rendu est celui de la 16.0.
  impactScale() {
    return this.ref ? 1 : (.35 + this.impactSeparation) * this.profile.impact;
  }

  // Chaque attaque nette du mix est suivie jusqu'à sa décision. Un effet manqué se lit ensuite
  // dans le journal : aucune attaque à cet instant (attaque non repérée), image absente,
  // aucun mouvement associé, accord insuffisant, indices contradictoires ou correction tardive.
  logAttack(entry) {
    if (this.ref) return;
    entry.fate = "";
    entry.audioTime = this.audioNow;
    entry.attackId = this.captureDiagnostics ? entry.audioTime.toFixed(6) : null;
    this.attackLog.push(entry);
    if (this.attackLog.length > 24) this.finishAttack(this.attackLog.shift());
  }

  settle(sample, fate, impact = null) {
    if (this.ref) return;
    let best = null, distance = Infinity;
    for (const entry of this.attackLog) {
      const gap = Math.abs(entry.sample - sample);
      if (gap < distance) { distance = gap; best = entry; }
    }
    if (best && distance < .06 * this.rate && impact) impact.attackId = best.attackId;
    if (best && distance < .06 * this.rate && FATE_ORDER[fate] > FATE_ORDER[best.fate]) {
      if (fate === "conflict" && best.fate !== "conflict") this.addDoubt(.3);
      best.fate = fate;
    }
  }

  finishAttack(entry) {
    if (!entry.fate) entry.fate = this.frameGap(entry.audioTime) > 1.7 * this.capturePeriod ? "image" : "unseen";
    this.missCounts[entry.fate]++;
    if (this.captureDiagnostics) {
      this.attackEvents.push({audioTime:entry.audioTime, attackId:entry.attackId, fate:entry.fate, pan:Math.round(1000*entry.pan)/1000,
        peak:!!entry.peak, contrast:Math.round(100*entry.contrast)/100,
        features:entry.features ? entry.features.map(value => Math.round(1000*value)/1000) : null});
      if (this.attackEvents.length > 48) this.attackEvents.shift();
    }
  }

  expireAttacks() {
    while (this.attackLog.length && this.panTime - this.attackLog[0].time > .45) this.finishAttack(this.attackLog.shift());
  }

  noteFrame(stamp) {
    if (this.ref || !Number.isFinite(stamp)) return;
    this.frameStamps[this.frameStampIdx] = stamp;
    this.frameStampIdx = (this.frameStampIdx + 1) % 12;
    if (this.frameStampCount < 12) this.frameStampCount++;
  }

  // Écart entre les deux images qui encadrent un instant (ou depuis la dernière image reçue).
  frameGap(time) {
    let before = -Infinity, after = Infinity;
    for (let i = 0; i < this.frameStampCount; i++) {
      const stamp = this.frameStamps[i];
      if (stamp <= time) before = Math.max(before, stamp);
      else after = Math.min(after, stamp);
    }
    if (!Number.isFinite(before)) return Infinity;
    return (Number.isFinite(after) ? after : this.audioNow) - before;
  }

  // Équilibre gauche/droite du médium et de l'aigu (au-dessus de 340 Hz).
  upperPan() {
    const mid = this.bands.band[1], top = this.bands.band[2];
    const left = mid.ll + top.ll, right = mid.rr + top.rr;
    return (right - left) / (right + left + 1e-12);
  }

  learnedChance(features) {
    const m = LEARNED_IMPACT;
    let score = m.bias;
    for (let i = 0; i < features.length; i++) score += m.weights[i] * (features[i] - m.mean[i]) / m.std[i];
    return 1 / (1 + Math.exp(-score));
  }

  // Impact latéral : le son doit pencher lui-même du côté de l'image (davantage s'il y a une voix).
  soundSupports(pan, x) {
    return this.ref || Math.abs(pan) >= (this.voiceGuard >= .5 ? .08 : .05) && pan * x > 0;
  }

  // Dialogue présent : seul un son qui penche lui-même du côté de l'image peut être déplacé.
  speechSafe(pan, x) {
    return this.ref || this.voiceGuard < .5 || Math.abs(pan) >= .08 && pan * x > 0;
  }

  // Un même choc ne doit pas être compté par la voie principale et par la voie « deux sources ».
  claimedNear(sample, other) {
    return !!other && Math.abs(sample - other.onsetSample) < .06 * this.rate;
  }

  cutScene() {
    this.pathWant = this.pathUntil = 0; this.pathTrack=this.pathShot=this.pathEvidence=null;
    this.resetPair();
    this.latestPairImpact = null;
    this.impactClock.reset();
    this.timedImpact = null;
    // Picture edits break source identity, even if the programme audio
    // continues. Let the correction fall away while keeping audio meters warm.
    this.sceneReleaseSamples = Math.round(this.rate*.070); this.wetHead = this.wetTail = this.wetCount = this.wetEnv = 0;
    this.target = this.sideTarget = this.visualTarget = this.dialogueTarget = this.depthTarget = 0;
    this.visualTrack = this.visualTrackShot = this.visualRun = this.lastVisualTarget = 0;
    this.panEvidence = this.phaseHold = this.lastPhaseSide = this.levelHold = 0;
    this.lagRun = this.lagSide = this.previousLagSide = this.lastLagTime = this.lagBase = this.lagTrend = 0;
    this.impactHold = this.impactPosition = 0;
    this.impactWidthTarget = this.foleyTarget = 0;
    this.motionAccent = null;
    this.foleyOnset = null;
    this.quietFrames = 0;
    this.approachEdge = this.roomAttack = null;
    this.impactAge = Infinity;
    this.impactOnsetSample = 0;
    this.recentAttacks.length = 0;
    this.contactAttack = null;
    this.impactReject = "";
    this.lastImpact = null;
    this.selectedZone = null;
    this.withoutTrack = 0;
    this.valid = false;
    this.dialogueVoiceHold = 0;
    this.rhythm.states.clear();
    this.bands.releaseScene();
    this.contactAttacks.length = 0;
    this.armed = null;
    this.exit = this.exitCandidate = null;
    this.exitFade = this.heightTarget = 0;
    this.heldDepth = null;
    this.depthTime = this.proximity = this.depthCommonTarget = 0;
    this.depthState = "";
    this.pairReject = "";
  }

  measure() {
    const radius = this.maxLag, mask = this.mask;
    const end = this.cursor - radius;
    const begin = this.cursor - this.size + radius;
    let peak = -1, best = 0, level = 0;
    for (let shift = -radius; shift <= radius; shift++) {
      let ll = 0, rr = 0, lr = 0;
      for (let i = begin; i < end; i += 4) {
        const l = this.l[i & mask], r = this.r[(i + shift) & mask];
        ll += l*l;
        rr += r*r;
        lr += l*r;
      }
      const score = lr / Math.sqrt(ll * rr + 1e-12);
      this.scores[shift + radius] = score;
      if (score > peak) {
        peak = score;
        best = shift;
        level = (ll + rr) * 2 / (end - begin);
      }
    }
    const i = best + radius;
    const slope = i > 0 && i < this.scores.length - 1
      ? (this.scores[i - 1] - this.scores[i + 1]) / (2 * (this.scores[i - 1] + this.scores[i + 1] - 2 * peak))
      : 0;
    // Positive delay means the right channel leads the left channel.
    this.delay = -(best + (Math.abs(slope) <= .5 ? slope : 0)) / this.rate;
    this.confidence = peak;
    this.level = level;
    this.valid = peak > .84 && Math.abs(best) < radius &&
      level > .000090 * this.levelScale && Math.abs(this.delay) >= .000036 &&
      peak - this.scores[radius] > .001;
  }

  resetPair(immediate = false) {
    this.pairZones = null;
    this.pairRun = 0;
    this.pairAcousticGap = 0;
    this.pairChoice = null;
    for (let i=0; i<this.pairBands.length; i++) {
      const part = this.pairBands[i];
      part.track = part.target = part.steady = part.hold = part.energy = part.lastAttack = part.lean = 0;
      part.impact = null;
      part.clock.reset();
      if (immediate || !Number.isFinite(part.gain)) part.gain = 0;
    }
    if (immediate) this.pairMix = 0;
  }

  assessPair(primary, other, age, energy) {
    const distinct = primary?.id && other?.id && primary.id !== other.id &&
      primary.observations >= 4 && other.observations >= 4 && primary.stable >= 2 &&
      other.stable >= 2 && !primary.coasting && !other.coasting && !primary.ambiguous && !other.ambiguous &&
      !primary.recalled && Math.abs(primary.x-other.x) >= .48 && primary.x*other.x < -.035 &&
      primary.rx <= .58 && other.rx <= .58 && age >= -.025 && age <= .18;
    if (!distinct || energy < .00020 || this.beatRun >= 2 ||
        (this.rhythm.score(primary,this.panTime) ?? 0) < -.12 ||
        (this.rhythm.score(other,this.panTime) ?? 0) < -.12) {
      if (this.pairRun || this.pairZones) this.resetPair();
      return;
    }

    // With two tracks, opposite and sufficiently coherent bands provide two
    // measurable projections from the finished stereo mix.
    const volumes = this.bands.band;
    const mid = volumes[1], upper = volumes[2];
    const panMid = (mid.rr-mid.ll)/(mid.ll+mid.rr+1e-9);
    const panUpper = (upper.rr-upper.ll)/(upper.ll+upper.rr+1e-9);
    const centre = panMid*primary.x >= 0 ? primary : other;
    const treble = centre === primary ? other : primary;
    const samePair = this.pairBands[1].track === centre.id && this.pairBands[2].track === treble.id;
    const separated = panMid*panUpper <= -.10 &&
      mid.ll+mid.rr >= .29*energy && upper.ll+upper.rr >= .22*energy &&
      mid.lr >= .72*Math.sqrt(mid.ll*mid.rr) && upper.lr >= .72*Math.sqrt(upper.ll*upper.rr);
    if (!separated) {
      // A new impact can temporarily leak into the neighbouring band. Keep
      // an established mapping only while both balances still agree.
      this.pairAcousticGap += this.meterStep;
      if (!this.pairZones || !samePair || panMid*panUpper > -.065 || this.pairAcousticGap > .085) {
        if (this.pairRun || this.pairZones) this.resetPair();
        return;
      }
    } else {
      if (!samePair) this.resetPair();
      this.pairAcousticGap = 0;
      this.pairRun += this.meterStep;
    }
    this.pairBands[1].track = centre.id;
    this.pairBands[2].track = treble.id;
    if (this.pairRun >= .145)
      this.pairZones = [{id:centre.id,x:centre.x,y:centre.y,rx:centre.rx,ry:centre.ry,band:"medium"},
        {id:treble.id,x:treble.x,y:treble.y,rx:treble.rx,ry:treble.ry,band:"treble"}];
    this.assessPairBand(1,centre,age,primary.shot);
    this.assessPairBand(2,treble,age,primary.shot);
  }

  // Deux zones, deux bandes qui penchent chacune de leur côté, n'importe lesquelles des trois.
  // Après un croisement, l'attribution est reconfirmée avant tout renfort.
  assessPair2(primary, other, age, energy) {
    const reject = reason => {
      this.pairReject = reason;
      if (this.pairRun || this.pairZones) this.resetPair();
    };
    if (!primary?.id || !other?.id || primary.id === other.id) {
      this.pairReject = "";
      if (this.pairRun || this.pairZones) this.resetPair();
      return;
    }
    if (Math.abs(primary.x-other.x) < .30) {
      this.pairCrossUntil = this.panTime + .30;
      return reject("croisement ou zones trop proches");
    }
    if (this.panTime < this.pairCrossUntil) return reject("après croisement · nouvelle confirmation");
    if (this.caution() === 2) return reject("doute · mix d’origine");
    if ((primary.coasting || other.coasting) && this.pairZones) {
      // Occultation brève : l'attribution établie est gardée, sans nouveau renfort d'impact.
      this.pairMasked = (this.pairMasked || 0) + this.meterStep;
      if (this.pairMasked > .30) return reject("une zone masquée trop longtemps");
      this.pairReject = "zone masquée · attribution gardée";
      return;
    }
    this.pairMasked = 0;
    // Deux personnes présentes n'ont pas besoin de se déplacer : être vues plusieurs fois suffit.
    const seen = zone => zone.observations >= 4 && (zone.stable >= 1.5 || zone.observations >= 6);
    const ready = seen(primary) && seen(other) && !primary.coasting && !other.coasting &&
      !primary.ambiguous && !other.ambiguous &&
      !primary.recalled && Math.abs(primary.x-other.x) >= .40 && primary.x*other.x < -.02 &&
      primary.rx <= .62 && other.rx <= .62 && age >= -.025 && age <= .20;
    if (!ready) return reject(primary.coasting || other.coasting ? "une zone momentanément masquée" : "zones à confirmer");
    // Une battue centrée (musique) interdit le mode deux sources ; des pas latéraux réguliers non.
    if (this.beatRun >= 2 && Math.abs(this.impactPan) < .08) return reject("attaques périodiques centrées");
    if (energy < .00012) return reject("son trop faible");
    if ((this.rhythm.score(primary,this.panTime) ?? 0) < -.25 || (this.rhythm.score(other,this.panTime) ?? 0) < -.25)
      return reject("rythme incompatible");
    const bands = this.bands.band, estimates = this.pairEstimates;
    let eligible = 0;
    for (let i=0;i<bands.length;i++) {
      const band = bands[i], item = estimates[i], sum = band.ll+band.rr;
      const share = sum/(2*energy+1e-9);
      item.pan = (band.rr-band.ll)/(sum+1e-9);
      item.share = share>=.10 && band.lr/(Math.sqrt(band.ll*band.rr)+1e-12)>=.55 && Math.abs(item.pan)>=.05 ? share : 0;
      if (item.share) eligible++;
    }
    let lb = null, rb = null, best = 0;
    for (let i=0;i<estimates.length;i++) {
      const a = estimates[i];
      if (!a.share) continue;
      for (let j=i+1;j<estimates.length;j++) {
        const b = estimates[j];
        if (!b.share || a.pan*b.pan>=0) continue;
        const value = Math.abs(b.pan-a.pan)*Math.min(a.share,b.share);
        if (value>best) {
          best = value;
          lb = a.pan<0?a:b;
          rb = a.pan<0?b:a;
        }
      }
    }
    const leftZone = primary.x < other.x ? primary : other, rightZone = leftZone === primary ? other : primary;
    let gap = false;
    if (!lb) {
      this.pairAcousticGap += this.meterStep;
      if (!this.pairZones || !this.pairChoice || this.pairAcousticGap > .085)
        return reject(eligible < 2 ? "un seul côté dans le son" : "bandes confondues");
      lb = this.pairChoice[0];
      rb = this.pairChoice[1];
      gap = true;
    } else this.pairAcousticGap = 0;
    const previous = this.pairChoice;
    const same = previous && previous[0].i === lb.i && previous[1].i === rb.i &&
      this.pairBands[lb.i].track === leftZone.id && this.pairBands[rb.i].track === rightZone.id;
    if (!same) {
      if (this.pairZones && previous && previous[0].i === lb.i && this.pairBands[lb.i].track === rightZone.id) {
        this.pairSwaps++;
        this.addDoubt(1);
      }
      if (this.pairZones || this.pairRun) this.resetPair();
    }
    if (!gap) {
      this.pairSelected[0].i = lb.i;
      this.pairSelected[0].pan = lb.pan;
      this.pairSelected[1].i = rb.i;
      this.pairSelected[1].pan = rb.pan;
      this.pairRun += this.meterStep;
    }
    this.pairChoice = this.pairSelected;
    this.pairChosen[0] = this.pairChosen[1] = this.pairChosen[2] = false;
    this.pairChosen[lb.i] = this.pairChosen[rb.i] = true;
    this.pairBands[lb.i].track = leftZone.id;
    this.pairBands[lb.i].lean = lb.pan;
    this.pairBands[rb.i].track = rightZone.id;
    this.pairBands[rb.i].lean = rb.pan;
    const confirm = this.caution() ? .30 : .145;
    this.pairReject = this.pairRun >= confirm ? "" : this.caution() ? "prudence · attribution plus longue" : "attribution à confirmer";
    const names = ["grave","médium","aigu"];
    if (this.pairRun >= confirm)
      this.pairZones = [[leftZone,lb],[rightZone,rb]].map(([zone,band]) => ({id:zone.id,x:zone.x,y:zone.y,rx:zone.rx,ry:zone.ry,
        band:names[band.i], pan:Math.round(100*band.pan)/100}));
    this.assessPairBand(lb.i,leftZone,age,primary.shot);
    this.assessPairBand(rb.i,rightZone,age,primary.shot);
  }

  assessPairBand(index, source, age, shot) {
    const part = this.pairBands[index], band = this.bands.band[index];
    const energy = band.onsetFast, previous = part.energy;
    part.energy = energy;
    part.steady = this.pairZones ? Math.max(-.15,Math.min(.15,.23*source.x)) : 0;
    part.target = part.steady;
    if (!this.pairZones) return;
    part.hold = Math.max(0,part.hold-this.meterStep);
    const contact = source.contact || source.pairContact || source.impulse;
    if (contact && !contact.first && (contact.id == null || contact.id === source.id) &&
        age <= .13 && energy > Math.max(.00014,previous*1.34,band.onsetFloor*1.56) &&
        this.count-part.lastAttack >= .17*this.rate && this.noisePeriodicity(Math.sign(source.x)) < .64) {
      const onsetSample = part.clock.onset(this.count,this.rate);
      const offset = age-(this.count-onsetSample)/this.rate;
      const fraction = Math.max(-1,Math.min(0,offset/contact.span));
      const x = contact.x+(contact.x-(contact.fromX ?? contact.x))*fraction;
      if (!this.ref && this.claimedNear(onsetSample, this.lastImpact)) this.doubleAvoided++;
      else if (offset >= -contact.span && offset <= .065 && Math.abs(x) >= .18 && x*source.x > 0) {
        part.hold = .092;
        this.settle(onsetSample, "corrected");
        part.lastAttack = this.count;
        part.impact = {x,renderX:part.target*(1+.75*this.impactSeparation),
          direction:Math.sign(x),track:source.id,shot,
          onsetSample,decisionSample:this.count,firstSample:0,
          offset:Math.round(offset*1000)};
        this.latestPairImpact = part.impact;
      }
    }
    if (part.hold) part.target *= 1+.75*this.impactSeparation;
    else part.impact = null;
  }

  noisePeriodicity(side = 0) {
    // Reject voiced vowels and pitched notes. Average each short slice before
    // measuring the strongest repetition in the usual voice-pitch range.
    const stride = Math.max(2,Math.round(this.rate/6000));
    const wave = this.pitchWindow;
    if (stride*wave.length > this.size) return 1;
    let pos = this.cursor - stride*wave.length;
    const left = side < 0 ? 1 : side > 0 ? -.56 : 1;
    const right = side > 0 ? 1 : side < 0 ? -.56 : 1;
    let hpY = 0, hpPrev = 0; const hpA = Math.exp(-2 * Math.PI * 260 / (this.rate / stride));
    for (let i=0; i<wave.length; i++) { let total = 0; for (let j=0; j<stride; j++,pos++) total += left*this.l[pos&this.mask]+right*this.r[pos&this.mask]; if (i === 0) hpPrev = total; hpY = hpA * (hpY + total - hpPrev); hpPrev = total; wave[i] = hpY; }
    let peak = 0;
    const f = this.rate/stride;
    for (let lag=Math.ceil(f/440); lag<=Math.floor(f/85); lag+=2) {
      let a=0, b=0, ab=0;
      for (let i=lag; i<wave.length; i+=2) {
        const x=wave[i], y=wave[i-lag];
        ab+=x*y; a+=x*x; b+=y*y;
      }
      peak=Math.max(peak,ab/Math.sqrt(a*b+1e-14));
    }
    return peak;
  }

  observeGesture(power, pan, stereoFraction, sharpness, attackEnergy, strongBands, risesNow, enabled) {
    // Fast stereo edge plus an independently measured increase in the total
    // signal. This also works when a localized effect sits in a narrow mix.
    const prior = this.foleyFloor;
    this.foleyFloor += this.foleyFloorPole*(power-prior);
    const rise = power/(prior+1e-7);
    // Compare the onset to the preceding room tone. Leave a short gap so
    // the attack itself cannot raise its own reference.
    let roomPeak = 0;
    const history = this.quietHistory;
    for (let k=0;k<history.length-3;k++) roomPeak = Math.max(roomPeak,history[(this.quietIndex+k)%history.length]);
    history[this.quietIndex] = power;
    this.quietIndex = (this.quietIndex+1)%history.length;
    this.quietFrames = Math.min(history.length,this.quietFrames+1);
    const roomHit = this.quietFrames === history.length && roomPeak < .000065 &&
      power <= .0018 && power > Math.max(.00030,18*roomPeak) && power > 1.19*this.foleyPrevious &&
      stereoFraction >= .0006 && stereoFraction <= .065 && Math.abs(pan) < .065;
    const spatialBurst = attackEnergy >= .00465 && sharpness >= 2.0 &&
      attackEnergy > Math.max(.13*power,.24*prior) && strongBands >= 2;
    const nearCenter = power >= .00038 && rise > 1.42 && sharpness >= 1.8 &&
      attackEnergy >= .00006 && strongBands >= 1 && Math.abs(pan) <= .09;
    if (enabled && this.count > .30*this.rate && this.beatRun < 2 &&
        (roomHit || stereoFraction >= .008 && stereoFraction < .98 &&
         (nearCenter || spatialBurst) && (power > 1.13*this.foleyPrevious || spatialBurst && risesNow))) {
      const quietCenter = nearCenter && power <= .0018;
      const reflectedAccent = strongBands >= 2 && rise > 2.4 && sharpness > 5 &&
        attackEnergy >= .00015 && attackEnergy < .10*power && Math.abs(pan) >= .012;
      const pitch = roomHit || quietCenter || reflectedAccent ? this.noisePeriodicity() : 1;
      this.foleyOnset = {time:this.panTime,sample:this.count,pan,spatialBurst,pitch,
        power,roomPeak,energy:attackEnergy,sharpness,noise:quietCenter && pitch < .36};
      // A short reflection on the same side as an already moving subject
      // can arrive while the much stronger direct sound stays centred.
      if (reflectedAccent && pitch < .55) {
        let alignedBands = 0;
        for (const band of this.bands.band) {
          const sum = band.rr+band.ll;
          if (sum > .008*power && Math.sign(pan)*(band.rr-band.ll) > .028*sum) alignedBands++;
        }
        if (alignedBands >= 2) this.motionAccent = this.foleyOnset;
      }
      if (roomHit && (!this.roomAttack || this.panTime-this.roomAttack.time > .125)) this.roomAttack = this.foleyOnset;
    }
    // A fast swipe sometimes starts with a wide swish and ends in a
    // near-centred strike. Match that sequence as one acoustic event.
    const edge = this.approachEdge;
    if (enabled && edge && this.panTime-edge.time < .115 &&
        power >= Math.max(.00080,3.5*edge.power) && power >= 1.55*this.foleyPrevious &&
        Math.abs(pan) <= .075 && stereoFraction < .20 && stereoFraction < .32*edge.spread &&
        this.beatRun < 2) {
      this.foleyOnset = {time:this.panTime,sample:this.count,pan,pair:true};
      this.approachEdge = null;
    } else if (enabled && stereoFraction >= .39 && stereoFraction < .95 &&
        sharpness >= 1.44 && strongBands >= 2 && attackEnergy >= .000085 && this.beatRun < 2) {
      this.approachEdge = {time:this.panTime,power,spread:stereoFraction};
    }
    const dry = this.roomAttack;
    if (dry && this.panTime > dry.time && this.panTime-dry.time <= .080 &&
        power > Math.max(.00020,dry.power*.30) && attackEnergy > .000003 &&
        (attackEnergy >= 2*dry.energy || dry.sharpness >= 1.08 && sharpness >= 1.25))
      dry.reflection = true;
    this.foleyPrevious = power;
  }

  // Plus l'image confirmant le choc arrive tard, plus le renfort est bref.
  lateHold(time) {
    const late = this.panTime - time;
    return Math.max(.40, Math.min(1, 1 - (late - .06) / .30));
  }

  locateImpact(motion, contact, impulse, age) {
    const impact = this.lastImpact;
    if (!impact || this.timedImpact === impact) return;
    this.timedImpact = impact;
    const source = impact.contact ? contact : impulse?.id === impact.track && impact.foley ? impulse : motion;
    const fromX = source?.fromX;
    const span = source?.span || source?.sampleSpan;
    impact.track ??= source?.id ?? motion?.id ?? null;
    impact.shot ??= source?.shot ?? motion?.shot ?? null;
    impact.renderX = this.impactPosition;
    impact.preciseOnset = this.impactClock.onset(impact.onsetSample,this.rate);
    if (!Number.isFinite(fromX) || !(span > 0) || !Number.isFinite(source.x) || !impact.direction) return;
    const offset = age-(this.count-impact.preciseOnset)/this.rate;
    if (offset < -span-.025 || offset > .070) return;
    const fraction = Math.max(-1,Math.min(0,offset/span));
    impact.x = Math.max(-1,Math.min(1,source.x+(source.x-fromX)*fraction));
    // Rendering keeps a stable side when the soundtrack already contains an
    // explicit lateral cue. A centre crossing follows the estimated contact
    // only when the acoustic evidence also agrees with that side.
    const pan = impact.onsetPan;
    if (Math.abs(impact.x) >= .14 && Math.abs(pan) >= .065 && impact.x*pan >= .012 &&
        impact.direction !== Math.sign(impact.x) && !impact.foley) {
      this.impactPosition = Math.max(-.25,Math.min(.25,.62*impact.x));
      impact.renderX = this.impactPosition;
      impact.direction = Math.sign(impact.x);
    }
  }

  matchGesture(motion, impulse, age, power, attackEnergy, sharpness, enabled, free) {
    if (!enabled || !impulse || this.impactHold || this.beatRun >= 2 ||
        !free || age < -.025 || age > .14) return;
    const dry = this.roomAttack;
    const dryAge = dry ? this.panTime-dry.time : Infinity;
    const sparseRoom = motion?.captureWidth < 96 && motion.observations >= 4 && impulse.span >= .145 &&
      dry?.reflection && dry.pitch < .67 && dryAge <= Math.min(.22, impulse.span+.012) &&
      (dry.energy >= .000002 || Math.abs(impulse.x) >= .26) && power <= Math.max(.0018,4*dry.power) &&
      age-dryAge >= -impulse.span-.012 && age-dryAge <= .03;
    const roomReturn = motion && dry && dry.pitch < .72 && dry.roomPeak <= .000045 &&
      impulse.tall && Math.abs(impulse.x) >= .15 && Math.abs(impulse.x) < .78 &&
      (sparseRoom || dryAge <= .080 && power > Math.max(.00020,dry.power*.30) && attackEnergy > .000003 &&
      (attackEnergy >= 2*dry.energy || dry.sharpness >= 1.08 && sharpness >= 1.25));
    const accent = this.motionAccent;
    const movingAccent = impulse?.sustained && accent && this.panTime-accent.time < .09 &&
      Math.abs(impulse.x) >= .18 && impulse.x*accent.pan >= .005;
    const foley = roomReturn ? dry : movingAccent ? accent : this.foleyOnset;
    if (foley && (!this.lastImpact || foley.sample-this.lastImpact.onsetSample > .16*this.rate)) {
      const elapsed = this.panTime-foley.time, offset = age-elapsed;
      const local = Math.abs(impulse.x) >= .18 && foley.pan*impulse.x >= .014;
      const pair = foley.pair && Math.abs(impulse.x) < .14 && impulse.growth > 1.30;
      const matched = Math.abs(foley.pan) < .11 || local;
      const center = foley.noise && foley.energy >= .14*foley.power && Math.abs(impulse.x) < .14 && impulse.growth > 1.08;
      const lateral = roomReturn || movingAccent || local;
      if (lateral && !this.speechSafe(foley.pan, impulse.x)) this.settle(foley.sample, "agreement");
      else if (elapsed < (sparseRoom ? .22 : .15) && offset >= -impulse.span-(sparseRoom ? .012 : 0) &&
          offset <= (roomReturn ? .095 : .080) &&
          (movingAccent || motion && (pair || center || roomReturn || foley.spatialBurst && matched))) {
        this.impactHold = .14;
        this.impactPosition = roomReturn ? Math.max(-.32,Math.min(.32,.8*impulse.x)) :
          movingAccent ? Math.max(-.17,Math.min(.17,.45*impulse.x)) :
          local ? Math.max(-.24,Math.min(.24,.52*impulse.x)) : 0;
        this.lastImpact = {foley:true, direction:Math.sign(this.impactPosition),
          gain:Math.abs(this.impactPosition) || .32,offset:Math.round(offset*1000),
          x:this.impactPosition ? impulse.x : 0, onsetPan:foley.pan, aligned:!!(local || movingAccent || roomReturn),
          onsetSample:foley.sample,decisionSample:this.count,
          track:motion?.id ?? impulse.id,shot:motion?.shot ?? impulse.shot};
        this.foleyOnset = this.roomAttack = this.motionAccent = null;
      }
    }
  }

  assess(motion, enabled, canTrack, audioOnly, age, contact, observeContact, impulse) {
    const l = Math.sqrt(this.powerL), r = Math.sqrt(this.powerR);
    const pan = (r - l) / (r + l + 1e-9);
    const coherence = this.cross / (l * r + 1e-9);
    const power = (this.powerL + this.powerR) * .5;
    this.programmePower += (power - this.programmePower) *
      Math.min(1, this.meterStep / (power > this.programmePower ? .7 : 2.2));
    const contrast = power / (this.programmePower + 1e-8);
    const levelScale = this.levelScale = Math.max(.24, Math.min(1, this.programmePower / .002));
    if (power < .00002 * levelScale) this.quietTime += this.meterStep;
    else {
      if (this.quietTime >= .18) {
        this.panBaseline = pan;
        this.panEvidence = this.levelHold = 0;
      }
      this.quietTime = 0;
    }
    const direction = audioOnly ? Math.sign(pan) : canTrack ? Math.sign(motion.v) : 0;
    const growingPan = direction * (pan - this.panBaseline) > (audioOnly ? .033 : .026);
    const lateralMotion = direction * this.panBaseline > (audioOnly ? .028 : .019) &&
      (audioOnly ? Math.abs(pan) > .138 : direction * pan > .083 && direction * motion?.x > .085);
    const levelCue = (audioOnly || canTrack) && this.panTime > .30 && growingPan &&
      lateralMotion && coherence > (audioOnly ? .943 : .9) && power > (audioOnly ? .00054 : .00037) * levelScale;
    this.panTime += this.meterStep;
    this.panEvidence = levelCue ? Math.min(audioOnly ? .22 : .18, this.panEvidence + this.meterStep)
      : Math.max(0, this.panEvidence - this.meterStep * .64);
    if (!(audioOnly || canTrack) || !lateralMotion) this.panEvidence = 0;
    if (power > .0002 * levelScale) this.panBaseline += this.levelPole * (pan - this.panBaseline);

    const measureDelay = canTrack || audioOnly && Math.abs(pan) < .19 && coherence > .68 && power > .00070 * levelScale;
    if (measureDelay && (canTrack || !(this.count % 2048))) this.measure();
    if (!measureDelay) this.valid = false;
    let confirmedCrossing = false, confirmedDeparture = false, approaching = false;
    if (audioOnly) {
      const lag = measureDelay && this.valid && this.confidence > .88 && Math.abs(this.delay) > .00009
        ? Math.sign(this.delay) : 0;
      if (lag) {
        this.lagRun = lag === this.lagSide ? this.lagRun + this.meterStep : this.meterStep;
        this.lagSide = lag;
        if (this.lagRun >= .085) {
          const age = this.panTime - this.lastLagTime;
          const pushesOutward = this.lagBase * lag > .000032 &&
            lag * (this.delay - this.lagBase) > .000026 && this.confidence > .915;
          this.lagTrend = pushesOutward ? Math.min(.20, this.lagTrend + this.meterStep)
            : Math.max(0, this.lagTrend - this.meterStep);
          confirmedDeparture = this.lagRun >= .27 && this.lagTrend >= .125;
          approaching = this.lagRun > .30 && lag * this.lagBase > .000115 &&
            lag * pan > .055 && power > Math.max(.0015 * levelScale, 1.75 * this.programmePower);
          this.lagBase += this.levelPole * (this.delay - this.lagBase);
          confirmedCrossing = this.previousLagSide === -lag && age >= .055 && age < 1.6;
          if (!confirmedCrossing && (this.previousLagSide === lag || !this.previousLagSide || age >= 1.6)) {
            this.previousLagSide = lag;
            this.lastLagTime = this.panTime;
          }
        }
      } else this.lagRun = this.lagTrend = 0;
    }
    const crossesCenter = canTrack && motion.stable >= 2 && this.phaseHold > 0 &&
      this.lastPhaseSide !== Math.sign(this.delay);
    const timeCue = confirmedCrossing || confirmedDeparture || approaching || canTrack &&
      (motion.stable >= 3 || crossesCenter) && this.valid &&
      (Math.abs(motion.x) < .24 || this.delay * motion.x > 0);
    const levelConfirmed = this.panEvidence >= (audioOnly ? .135 : .071) &&
      coherence > (audioOnly ? .915 : .885) && power > .00024 * levelScale;
    const levelContinues = this.levelHold > 0 && direction * this.direction > 0 &&
      direction * pan > .105 && coherence > .87 && power > .00033 * levelScale;
    let kind = levelConfirmed || levelContinues ? "level" : timeCue ? "delay" : "";
    if (!this.ref && this.voiceGuard > .5 && Math.abs(pan) < .08) kind = "";
    const side = kind === "level" ? Math.sign(pan) : Math.sign(this.delay);
    const bands = this.bands.select(kind, side, pan, power);
    if (bands >= 2) this.activeBands = bands;
    else if (this.gain < .3 && this.sideGain < .12) this.activeBands = 0;
    this.phaseHold = timeCue && !audioOnly ? .48 : Math.max(0, this.phaseHold - this.meterStep);
    if (timeCue) this.lastPhaseSide = Math.sign(this.delay);
    this.levelHold = levelConfirmed ? .115 : Math.max(0, this.levelHold - this.meterStep);
    this.target = enabled && kind === "delay" && bands >= 2
      ? (audioOnly ? approaching && !confirmedCrossing && !confirmedDeparture ? 5 : 8 : 14) * Math.min(1, Math.abs(this.delay) / .000105) *
        Math.min(1, this.level / (.00025 * levelScale)) : 0;
    const strength = Math.max(0, Math.min(1, (Math.abs(pan) - .075) / .17));
    this.sideTarget = enabled && kind === "level" && bands >= 2
      ? (.14 + (audioOnly ? .50 : .56) * strength) * (levelConfirmed ? 1 : .58) : 0;
    if (this.target || this.sideTarget) {
      this.direction = side;
      this.cue = kind;
    }
    this.visualTarget = 0;
    const stereoFraction = Math.max(0, (power - this.cross) / (power + 1e-9));
    let rejectVisual = "";
    if (enabled && canTrack && !this.target && !this.sideTarget &&
        (motion.stable >= 2.4 || Math.abs(motion.v) >= .037) &&
        stereoFraction >= .16 && power >= .00015) {
      const score = -7.483287 + 5.082474 * Math.min(motion.stable, 8) / 8 +
        0.992810 * Math.min(Math.abs(motion.v), .15) / .15 +
        5.989355 * Math.min(stereoFraction, 1) +
        3.023532 * Math.min(contrast, 2) / 2;
      if (score >= (motion.stable >= 2.4 ? -1.20 : -.43) + (motion.ambiguous ? .9 : 0)) {
        const position = Math.max(-.8, Math.min(.8, motion.x + 1.35 * motion.v));
        const matchingPhase = this.valid && this.delay*position > 0;
        if (contrast < .32 && pan*position < .015 && !matchingPhase) rejectVisual = "quiet-bed";
        else if ((this.ref ? contrast < .85 : Math.abs(pan) >= .04) && pan*position < -.025 && !matchingPhase) {
          rejectVisual = "opposed-side";
          if (!this.ref && contrast >= .85 && this.panTime - (this.lastOpposed || -Infinity) > .30) {
            this.lastOpposed = this.panTime;
            this.addDoubt(.5);
          }
        }
        else if (!this.ref && this.voiceGuard > .5 && pan*position < .02) rejectVisual = "speech";
        else if (!this.ref && Math.sign(position)*this.upperPan() < -.10) rejectVisual = "opposed-side";
        else {
          const continuity = Math.min(1, .65 + .0875 * (motion.stable - 2));
          this.visualTarget = .84 * position * continuity;
          this.direction = Math.sign(position);
          this.cue = "visual";
        }
      }
    }
    if (enabled && motion?.quick && !motion.ambiguous && age >= -.035 && age < .16 &&
        !this.target && !this.sideTarget && !this.visualTarget &&
        stereoFraction >= .15 && Math.abs(pan) >= .055 &&
        pan*motion.x > .012 && this.speechSafe(pan, motion.x) &&
        power >= .00030*levelScale && power >= 1.02*this.programmePower &&
        Math.abs(motion.x) >= .20 && Math.abs(pan-this.panBaseline) > .012) {
      this.visualTarget = .44 * Math.max(-.7,Math.min(.7,motion.x));
      this.direction = Math.sign(motion.x);
      this.cue = "visuel rapide";
    }
    const sameTrack = motion?.id && motion.id === this.visualTrack && motion.shot === this.visualTrackShot;
    const matchesStereo = stereoFraction >= .14 && power >= .00015 &&
      (pan * motion?.x >= .008 || this.valid && this.delay * motion?.x > .000018);
    if (enabled && motion?.coasting && sameTrack && age < .21 && matchesStereo &&
        (this.ref || Math.sign(motion.x)*this.upperPan() > -.10 && this.speechSafe(pan, motion.x)) &&
        !this.target && !this.sideTarget) {
      const coastDecay = Math.max(.38, 1 - Math.max(0, age) * 2.8);
      this.visualTarget = this.lastVisualTarget * coastDecay;
      if (this.visualTarget) {
        this.direction = Math.sign(this.visualTarget);
        this.cue = "visual";
      }
    } else if (this.visualTarget && motion?.id && (this.cue === "visual" || this.cue === "visuel rapide")) {
      const sameDirection = this.visualTarget * this.lastVisualTarget > 0;
      this.visualRun = (sameTrack && sameDirection ? this.visualRun : 0) + this.meterStep;
      this.visualTrack = motion.id;
      this.visualTrackShot = motion.shot;
      // Begin with a small correction, strengthening it while evidence holds.
      this.visualTarget *= Math.min(1,.52+this.visualRun/.24);
      this.lastVisualTarget = this.visualTarget;
    } else {
      this.visualTrack = this.visualTrackShot = this.visualRun = this.lastVisualTarget = 0;
    }
    // L'armement accepte une zone écartée par le contrôle de rythme (des pas réguliers n'ont pas
    // le rythme d'une marche continue) : la décision exigera de toute façon une attaque du même côté.
    const source = this.ref ? null : motion || this.armSource;
    if (!this.ref && enabled && observeContact && source && !source.coasting && !source.ambiguous && !source.recalled &&
        source.stamp !== this.armed?.stamp && age >= -.03 && age <= .25) {
      const speed = source.v / .125;
      // Une personne debout est haute et étroite : elle reste une zone compacte.
      const compact = source.rx <= .55 && (source.ry <= .85 || source.rx <= .36);
      if (compact && (source.contact || source.impulse || source.quick ||
          Math.abs(speed) >= .35 && (source.observations || 1) >= 2 || Math.abs(speed) >= .25 && (source.observations || 1) >= 3)) {
        this.armed = {stamp:source.stamp, x:source.x, speed, id:source.id, shot:source.shot, rhythmOnly:!motion,
          centered:!!source.contact?.centered, until:source.stamp + Math.min(.27, (source.sampleSpan || .12)*1.25 + .05)};
      }
    }
    if (!this.ref && this.lastImpact?.predicted && !this.lastImpact.checked && motion && !motion.coasting &&
        motion.stamp > this.lastImpact.armedStamp && motion.id === this.lastImpact.track) {
      // Image suivante : la zone est-elle bien arrivée du côté annoncé ?
      const impact = this.lastImpact;
      impact.checked = true;
      impact.confirmedX = motion.x;
      if (impact.x && (motion.x*impact.x < 0 && Math.abs(motion.x) > .12 || Math.abs(motion.x-impact.x) > .40)) {
        impact.refuted = true;
        this.impactHold = Math.min(this.impactHold, .015);
        this.addDoubt(1);
      }
    }
    if (!this.ref) {
      // Une trajectoire qui change de sens plusieurs fois en peu de temps est un indice douteux.
      if ((this.cue === "visual" || this.cue === "visuel rapide") && this.visualTarget) {
        const sign = Math.sign(this.visualTarget);
        if (this.lastTurn.sign && sign !== this.lastTurn.sign && this.panTime - this.lastTurn.time < .6) this.addDoubt(.5);
        if (sign !== this.lastTurn.sign) this.lastTurn = {sign, time:this.panTime};
        if (this.caution() === 1) this.visualTarget *= .6;
        if (this.caution() === 2) this.visualTarget = 0;
      }
      if (enabled) this.followExit(motion, pan, power, levelScale);
    }
    const free = !this.target && !this.sideTarget && (!this.visualTarget ||
      !this.ref && (this.cue === "visual" || this.cue === "visuel rapide" || this.cue === "hors-champ"));
    const onsetWindow = motion?.impactWindow || .13;
    const impactTrack = motion?.impact && age >= -.04 && age <= .18 &&
      Math.abs(motion.x) >= .14 && stereoFraction >= .22;
    this.impactHold = Math.max(0, this.impactHold - this.meterStep);
    this.impactAge += this.meterStep;
    let risingBands = 0, strongBands = 0, attackEnergy = 0, attackFloor = 0;
    let leftBands = 0, rightBands = 0;
    for (let i = 0; i < this.bands.band.length; i++) {
      const band = this.bands.band[i];
      const bandPower = (band.ll + band.rr) * .5;
      const fraction = Math.max(0, (bandPower-band.lr) / (bandPower+1e-9));
      const diffuse = Math.min(1, Math.max(0, (fraction-.25)/.65));
      const amplitudeProduct = Math.sqrt(band.ll*band.rr);
      const coherence = Math.max(0, band.lr) / (amplitudeProduct + 1e-9);
      band.visualMask = diffuse * (1 - Math.min(1, coherence) * (i === 1 ? .92 : .68));
      const energy = Math.max(0,(band.ll + band.rr - 2*band.lr) * .25);
      if (energy > Math.max(.000007, 1.50 * band.onsetBase)) risingBands++;
      if (band.onsetFast > Math.max(.000012, 1.40 * band.onsetFloor)) strongBands++;
      if (observeContact) {
        attackEnergy += band.onsetFast;
        attackFloor += band.onsetFloor;
        if (bandPower > .07*power) {
          const bandPan = (band.rr-band.ll)/(2*(bandPower+amplitudeProduct)+1e-9);
          if (bandPan > .041) rightBands++;
          if (bandPan < -.041) leftBands++;
        }
      }
      band.onsetFloor += .13 * (band.onsetFast-band.onsetFloor);
      band.onsetBase += .10 * (energy-band.onsetBase);
    }
    if (risingBands >= 2 && this.impactArmed) {
      this.impactAge = 0;
      this.impactContrast = contrast;
      this.impactPan = pan;
      this.impactOnsetSample = this.count;
      const interval = this.panTime - this.lastAttack;
      this.beatRun = interval >= .20 && interval <= .85 &&
        Math.abs(interval - this.attackInterval) < .075 ? this.beatRun + 1 : 0;
      this.attackInterval = interval;
      this.lastAttack = this.panTime;
      this.impactArmed = false;
    } else if (risingBands === 0) this.impactArmed = true;
    if (strongBands >= 2 && this.panTime-this.lastBufferedAttack >= .10 && this.beatRun < 2) {
      this.lastBufferedAttack = this.panTime;
      this.recentAttacks.push({time:this.panTime, sample:this.count, pan, fraction:stereoFraction, contrast, energy:attackEnergy});
      this.logAttack(this.recentAttacks.at(-1));
      if (!this.ref) {
        const s = pan >= 0 ? 1 : -1, fresh = motion && !motion.coasting && !motion.ambiguous ? motion : null;
        this.recentAttacks.at(-1).features = [Math.abs(pan), this.upperPan()*s, stereoFraction,
          Math.log(contrast + 1e-3), Math.log10(power + 1e-12), Math.log((attackEnergy + 1e-9)/(attackFloor + 1e-9)),
          strongBands, s > 0 ? rightBands : leftBands, this.beatRun >= 2 ? 1 : 0, this.voiceGuard,
          fresh ? 1 : 0, fresh ? fresh.x*s : 0, fresh ? Math.abs(fresh.v)/.125 : 0, fresh ? fresh.activity || 0 : 0,
          fresh && (fresh.contact || fresh.impulse) ? 1 : 0, fresh ? Math.log(fresh.observations || 1) : 0,
          Number.isFinite(age) ? Math.max(-.1, Math.min(.5, age)) : .5];
        const entry = this.recentAttacks.at(-1), chance = this.learnedChance(entry.features);
        entry.chance = chance;
        // Décision apprise : seuil élevé, pas de doute en cours, pas de dialogue centré, pas d'impact récent.
        const zoneSide = fresh && fresh.x*s >= .20 ? fresh.x : 0;
        // Une zone en mouvement nettement de l'autre côté contredit le son : mix d'origine.
        const against = fresh && fresh.x*s <= -.20 && ((fresh.activity || 0) >= .25 || Math.abs(fresh.v) >= .02);
        if (against && chance >= .85) this.addDoubt(.3);
        if (enabled && chance >= .85 && !against && !this.caution() && !this.impactHold && this.beatRun < 2 &&
            (zoneSide || Math.abs(this.upperPan()) >= .07) &&
            !this.target && !this.sideTarget && this.speechSafe(pan, zoneSide || s) &&
            (!this.lastImpact || this.count - this.lastImpact.onsetSample >= .13*this.rate) &&
            !this.claimedNear(this.count, this.latestPairImpact)) {
          this.impactHold = .09;
          this.impactPosition = zoneSide ? Math.max(-.22, Math.min(.22, .5*zoneSide))
            : s * Math.min(.18, .6*Math.abs(this.upperPan()));
          this.lastImpact = {direction:s, gain:Math.abs(this.impactPosition), x:zoneSide || null, onsetPan:pan,
            aligned:false, offset:0, onsetSample:this.count, decisionSample:this.count, learned:true,
            chance:Math.round(100*chance)/100, track:fresh?.id ?? null, shot:fresh?.shot ?? null};
          this.recentAttacks.length = 0;
          this.impactAge = Infinity;
        }
      }
    }
    // Keep the stereo peak even when the ordinary impact detector has
    // already buffered a weaker leading edge of the same sound.
    const sharpness = attackEnergy/(attackFloor+1e-8);
    const bass = this.bands.band[0];
    const centeredPeak = Math.abs(pan) <= .10 && stereoFraction >= .35 && bass.ll+bass.rr <= 1.12*power &&
      attackEnergy >= .00104*levelScale && sharpness >= 1.55;
    const sidePeak = Math.abs(pan) >= .085 && stereoFraction <= .74 && (pan > 0 ? rightBands : leftBands) >= 2 &&
      attackEnergy >= .00065*levelScale && sharpness >= 1.42;
    const risesNow = attackEnergy >= 1.15*this.contactEnergy;
    this.contactEnergy = attackEnergy;
    // Des pas réguliers sont latéraux et suivent chacun un contact ; une battue musicale est centrée.
    const lateralSeries = !this.ref && sidePeak && Math.abs(pan) >= .10;
    if (enabled && observeContact && this.count >= .09*this.rate && risesNow &&
        strongBands >= 2 && (this.beatRun < 2 || lateralSeries) &&
        power >= .00135*levelScale && contrast >= .84 && stereoFraction >= .13 && stereoFraction <= .96 &&
        (centeredPeak || sidePeak)) {
      this.contactAttack = {time:this.panTime, sample:this.count, pan, centeredPeak, sidePeak, energy:attackEnergy,
        audioTime:this.audioNow};
      if (!this.ref) {
        const entry = this.attackLog.at(-1);
        if (entry && this.count - entry.sample < .06*this.rate) entry.peak = true;
        else this.logAttack({time:this.panTime, sample:this.count, pan, contrast, peak:true});
      }
      if (!this.ref) {
        // Une image espacée peut arriver après plusieurs attaques : on les garde toutes un instant.
        const last = this.contactAttacks.at(-1);
        if (last && this.panTime - last.time < .05) {
          if (attackEnergy > last.energy) this.contactAttacks[this.contactAttacks.length-1] = this.contactAttack;
        } else this.contactAttacks.push(this.contactAttack);
        if (this.contactAttacks.length > 5) this.contactAttacks.shift();
      }
    }
    if (!this.ref) {
      while (this.contactAttacks.length && this.panTime - this.contactAttacks[0].time > .42) {
        const old = this.contactAttacks.shift();
      }
      this.expireAttacks();
      if (this.contactAttack && this.contactAttack.used) this.contactAttack = null;
    }

    if (observeContact) this.observeGesture(power, pan, stereoFraction, sharpness, attackEnergy, strongBands, risesNow, enabled);

    const attackMemory = this.ref ? .32 : motion?.captureWidth < 96 || motion?.impactSpan >= .145 ? .42 : .34;
    while (this.recentAttacks.length && this.panTime-this.recentAttacks[0].time > attackMemory)
      this.recentAttacks.shift();
    this.impactReject = "";
    if (motion?.impact) {
      if (!impactTrack) this.impactReject = "position ou stéréo insuffisante";
      else if (this.beatRun >= 2) this.impactReject = "attaques périodiques";
      else if (Math.abs(age-this.impactAge) > onsetWindow) this.impactReject = "attaque hors fenêtre";
      else if (power < .00065*levelScale && Math.max(contrast,this.impactContrast) < .37 &&
          this.impactPan*motion.x < -.016)
        this.impactReject = "attaque faible du côté opposé";
      else if (!this.ref && Math.abs(this.impactPan) >= .05 && this.impactPan*motion.x < -.02 &&
          !(Math.abs(motion.x) >= .60 && Math.abs(this.impactPan) < .10)) {
        // Image et son désignent deux côtés et aucun ne domine : on garde le mix d'origine.
        this.impactReject = "indices contradictoires · mix d’origine";
        this.settle(this.impactOnsetSample, "conflict");
      }
      else if (!this.soundSupports(this.impactPan, motion.x)) {
        this.impactReject = this.voiceGuard >= .5 ? "dialogue · son trop centré pour être déplacé" : "son trop centré pour ce côté";
        this.settle(this.impactOnsetSample, "agreement");
      }
      else if (!this.ref && this.claimedNear(this.impactOnsetSample, this.latestPairImpact)) {
        this.doubleAvoided++;
        this.impactAge = Infinity;
      }
      else if (enabled && free) {
        this.impactHold = .095;
        this.impactPosition = Math.max(-.27, Math.min(.27, .65 * motion.x));
        this.lastImpact = {direction:Math.sign(motion.x), gain:Math.abs(this.impactPosition),
          x:motion.x, onsetPan:this.impactPan, offset:Math.round(1000*(age-this.impactAge)), onsetSample:this.impactOnsetSample,
          decisionSample:this.count};
        this.recentAttacks.length = 0;
        this.impactAge = Infinity;
      }
    }
    // A short sound can peak between two sparse images. Retain only
    // strong onsets and match the time interval actually covered by the track.
    if (enabled && motion?.impactSpan >= .145 && motion.impactQuality >= .34 && age >= -.03 && age <= (this.ref ? .12 : .15) &&
        !this.impactHold && free &&
        this.recentAttacks.length && this.beatRun < 2) {
      for (let index = this.recentAttacks.length-1; index >= 0; index--) {
        const attack = this.recentAttacks[index];
        const offset = age - (this.panTime - attack.time);
        if (offset < -motion.impactSpan * .85 || offset > .065) continue;
        const position = motion.x + offset * motion.v / .125;
        const supportsPosition = attack.pan * position >= .008;
        const localized = motion.impactQuality >= .52 && Math.abs(motion.v) >= .026;
        if (Math.abs(position) < .16 || attack.fraction < .24 || attack.contrast < .60 ||
            attack.pan * position < -.013 || (!supportsPosition && !localized)) {
          this.settle(attack.sample, attack.pan * position < -.013 ? "conflict" : "agreement");
          continue;
        }
        if (!this.ref) {
          const late = this.panTime - attack.time;
          if (late > .09 && attackEnergy < .10 * Math.max(attack.energy || 0, .00004)) { this.settle(attack.sample, "late"); continue; }
          if (this.claimedNear(attack.sample, this.latestPairImpact)) { this.doubleAvoided++; continue; }
          if (!this.soundSupports(attack.pan, position)) { this.settle(attack.sample, "agreement"); continue; }
        }
        this.impactHold = this.ref ? .115 : .115 * this.lateHold(attack.time);
        this.impactPosition = Math.max(-.27, Math.min(.27, .70 * position));
        this.lastImpact = {direction:Math.sign(position), gain:Math.abs(this.impactPosition),
          x:position, onsetPan:attack.pan, offset:Math.round(offset*1000), onsetSample:attack.sample, decisionSample:this.count};
        this.recentAttacks.splice(index,1);
        this.impactAge = Infinity;
        break;
      }
    }
    // Contacts can be vertical or stay close to the same point on screen.
    // Match their observed frame interval to a new transient in the mix.
    const contactCount = this.ref ? (this.contactAttack ? 1 : 0) : this.contactAttacks.length;
    const sparseContact = !this.ref && contact && (contact.span > .14 || motion?.captureWidth < 96);
    for (let contactIndex = contactCount - 1; contactIndex >= 0; contactIndex--) {
    const attack = this.ref ? this.contactAttack : this.contactAttacks[contactIndex];
    if (!(enabled && contact && attack && !attack.used && age >= -.025 && age <= (this.ref ? .13 : .16) &&
        (this.beatRun < 2 || !this.ref && attack.sidePeak && Math.abs(attack.pan) >= .10) &&
        (!this.lastImpact || attack.sample-this.lastImpact.onsetSample >= .13*this.rate) &&
        !this.impactHold && free)) continue;
      const offset = age - (this.panTime - attack.time);
      const position = contact.x + (contact.x-contact.fromX)*Math.min(0,offset/contact.span);
      const centered = attack.centeredPeak && contact.centered && Math.abs(position) < .20 &&
        (!contact.first || attack.energy >= .00195*levelScale);
      const matchesSide = attack.sidePeak && !contact.first && Math.abs(position) >= .18 && attack.pan*position >= .020;
      const window = this.ref ? .145 : sparseContact ? .265 : .175;
      const inWindow = offset >= -contact.span - (this.ref ? 0 : .02) && offset <= .085 && this.panTime-attack.time < window;
      if (!this.ref && inWindow && !centered && !matchesSide)
        this.settle(attack.sample, attack.sidePeak && attack.pan*position < -.02 ? "conflict" : "agreement");
      if (!this.ref && inWindow && (centered || matchesSide)) {
        if (this.panTime - attack.time > .09 && attackEnergy < .10 * attack.energy) { this.settle(attack.sample, "late"); continue; }
        if (this.claimedNear(attack.sample, this.latestPairImpact)) { this.doubleAvoided++; attack.used = true; continue; }
      }
      if (inWindow && (centered || matchesSide) && !(this.caution() === 2 && !(matchesSide && Math.abs(attack.pan) >= .12))) {
        this.impactHold = this.ref ? .105 : .105 * this.lateHold(attack.time);
        this.impactPosition = centered ? 0 : Math.max(-.25,Math.min(.25,.62*position));
        this.lastImpact = {direction:Math.sign(this.impactPosition),gain:centered ? .30 : Math.abs(this.impactPosition),
          x:centered ? 0 : position, onsetPan:attack.pan, aligned:matchesSide && this.noisePeriodicity() < .52, offset:Math.round(offset*1000),onsetSample:attack.sample,decisionSample:this.count,
          contact:true,track:contact.id,shot:contact.shot};
        attack.used = true;
        this.contactAttack = null;
        this.recentAttacks.length = 0;
        this.impactAge = Infinity;
        break;
      }
    }
    // Attaque nette pendant qu'une zone rapide approche : on n'attend pas l'image suivante.
    const armed = this.armed, fresh = this.contactAttack;
    if (!this.ref && enabled && free && !this.impactHold && armed && fresh && !fresh.used && !this.caution() &&
        this.panTime - fresh.time <= .03 && this.audioNow >= armed.stamp - .02 && this.audioNow <= armed.until &&
        (this.beatRun < 2 || fresh.sidePeak && Math.abs(fresh.pan) >= .10) &&
        (!this.lastImpact || fresh.sample - this.lastImpact.onsetSample >= .13*this.rate)) {
      const elapsed = Math.max(0, this.audioNow - armed.stamp);
      const predicted = Math.max(-1, Math.min(1, armed.x + Math.max(-.35, Math.min(.35, armed.speed*elapsed))));
      const side = fresh.sidePeak && Math.abs(predicted) >= .18 && fresh.pan*predicted >= .02;
      const centred = !armed.rhythmOnly && fresh.centeredPeak && (armed.centered || Math.abs(armed.speed) >= .35) &&
        Math.abs(predicted) < .20 && fresh.energy >= .00195*levelScale;
      if ((side || centred) && this.claimedNear(fresh.sample, this.latestPairImpact)) this.doubleAvoided++;
      else if (side || centred) {
        this.impactHold = .105;
        this.impactPosition = centred ? 0 : Math.max(-.25, Math.min(.25, .62*predicted));
        this.lastImpact = {direction:Math.sign(this.impactPosition), gain:centred ? .30 : Math.abs(this.impactPosition),
          x:centred ? 0 : predicted, onsetPan:fresh.pan, aligned:side && this.noisePeriodicity() < .52,
          offset:Math.round(1000*(armed.stamp - fresh.audioTime)), onsetSample:fresh.sample, decisionSample:this.count,
          contact:true, predicted:true, armedStamp:armed.stamp, track:armed.id, shot:armed.shot};
        fresh.used = true;
        this.contactAttack = null;
        this.recentAttacks.length = 0;
        this.impactAge = Infinity;
        this.armed = null;
      } else this.settle(fresh.sample, fresh.sidePeak && fresh.pan*predicted < -.02 ? "conflict" : "agreement");
    }
    const heard = this.contactAttack;
    if (!this.ref && enabled && free && !this.impactHold && heard && !heard.used && heard.sidePeak && !this.caution() &&
        this.panTime - heard.time <= .048 && this.beatRun < 2 && motion && !motion.coasting && !motion.ambiguous &&
        !motion.recalled && age >= -.03 && age <= .20 && Math.abs(motion.x) >= .20 &&
        ((motion.activity || 0) >= .25 || Math.abs(motion.v) >= .02) &&
        Math.abs(heard.pan) >= .085 && heard.pan * motion.x > 0 && this.soundSupports(heard.pan, motion.x) &&
        (!this.lastImpact || heard.sample - this.lastImpact.onsetSample >= .13*this.rate)) {
      if (this.claimedNear(heard.sample, this.latestPairImpact)) this.doubleAvoided++;
      else {
        this.impactHold = .09;
        this.impactPosition = Math.max(-.22, Math.min(.22, .50*motion.x));
        this.lastImpact = {direction:Math.sign(this.impactPosition), gain:Math.abs(this.impactPosition), x:motion.x,
          onsetPan:heard.pan, aligned:this.noisePeriodicity() < .52, offset:Math.round(1000*(motion.stamp - heard.audioTime)),
          onsetSample:heard.sample, decisionSample:this.count, agreed:true, track:motion.id, shot:motion.shot};
        heard.used = true;
        this.contactAttack = null;
        this.recentAttacks.length = 0;
        this.impactAge = Infinity;
      }
    }
    this.matchGesture(motion, impulse, age, power, attackEnergy, sharpness, enabled, free);
    this.locateImpact(motion, contact, impulse, age);
    this.foleyTarget = 0;
    this.impactWidthTarget = 0;
    if (enabled && this.impactHold > 0 && free) {
      const scale = this.impactScale(), widthScale = this.ref ? 1 : this.profile.width;
      // Le choc confirmé par l'image est rendu franchement de son côté.
      this.visualTarget = this.ref ? this.impactPosition * scale
        : Math.max(-.55, Math.min(.55, (1 + .75 * (1 - Math.max(this.panVoice, this.voiceContext))) * this.impactPosition * scale));
      this.direction = Math.sign(this.impactPosition);
      this.cue = this.lastImpact?.contact ? this.impactPosition ? "impact-local" : "impact-center" : "impact";
      if (this.lastImpact?.foley) {
        this.cue = "impact-gesture";
        this.foleyTarget = this.impactPosition * scale;
        this.impactWidthTarget = .32 * widthScale;
      }
      // Add a bounded amount of the upper mid signal to the same side as the
      // localized attack. The existing attack/release envelope smooths changes.
      if (this.lastImpact?.aligned && this.impactPosition) {
        const lateralGain = this.lastImpact.foley ? .70 : .42;
        this.foleyTarget += this.ref ? lateralGain*this.impactSeparation*this.impactPosition
          : lateralGain*.65*this.impactPosition*scale;
      }
      if (this.cue === "impact-center") this.impactWidthTarget = .30 * widthScale;
      if (this.cue === "impact-local" && this.direction*pan >= .055) this.impactWidthTarget = .22 * widthScale;
      if (this.lastImpact && this.lastImpact.applied === undefined)
        this.lastImpact.applied = Math.round(1000 * this.visualTarget) / 1000;
      this.impactReject = "";
    }
    // La largeur au-delà des enceintes accompagne une source sortie du cadre.
    if (!this.ref && this.exit && this.cue === "hors-champ")
      this.impactWidthTarget = Math.max(this.impactWidthTarget, this.profile.beyond * this.exitFade);
    if (!this.ref && this.lastImpact !== this.markedImpact) {
      this.markedImpact = this.lastImpact;
      if (this.lastImpact) this.settle(this.lastImpact.onsetSample, "corrected", this.lastImpact);
    }
    this.channels = power < 1e-7 ? "silent" :
      Math.abs(pan) < .025 && coherence > .9995 ? "center" : "stereo";
    this.reason = this.channels === "silent" ? "audio" : this.channels === "center" ? "mono"
      : !motion ? "image" : !canTrack ? "vision" : rejectVisual || "stereo";
  }

  reset() {
    this.pathMix = this.pathWant = this.pathUntil = 0; this.pathTrack=this.pathShot=this.pathEvidence=null;
    this.graphicBed = this.musicBed = false;
    this.resetPair(true);
    this.relief.reset();
    this.contactFocus = this.envelopeDuck = this.envelopeAmbience = this.envCtrlSmooth = this.shotScale = this.hasStereoEnv = 0; this.wetHeadroom = 1; this.wetHead = this.wetTail = this.wetCount = this.wetEnv = 0;
    this.panVoice = this.panVoiceHold = this.voiceContext = this.voiceSide = 0;
    this.latestPairImpact = null;
    this.impactClock.reset();
    this.timedImpact = null;
    this.impactHold = this.beatRun = 0;
    this.lastAttack = -Infinity;
    this.attackInterval = this.impactPosition = 0;
    this.lastImpact = null;
    this.impactReject = "";
    this.recentAttacks = [];
    this.contactAttack = null;
    this.contactEnergy = 0;
    this.motionAccent = null;
    this.foleyOnset = null;
    this.foleyFloor = 0;
    this.approachEdge = null;
    this.foleyPrevious = 0;
    this.roomAttack = null;
    this.quietHistory.fill(0);
    this.quietIndex = this.quietFrames = 0;
    this.foleyMix = this.foleyTarget = 0;
    this.lastBufferedAttack = -Infinity;
    this.impactAge = Infinity;
    this.impactContrast = this.impactPan = 0;
    this.impactOnsetSample = 0;
    this.impactArmed = true;
    this.withoutTrack = 0;
    this.quietTime = 1;
    this.soundLed = false;
    this.gain = this.sideGain = this.visualGain = this.visualTarget = 0;
    this.visualTrack = this.visualTrackShot = this.visualRun = this.lastVisualTarget = 0;
    this.impactWidth = this.impactWidthTarget = 0;
    this.midLeft = this.midRight = this.lowSide = this.bassSide = this.directSide = 0;
    this.valid = false;
    this.target = this.sideTarget = 0;
    this.panBaseline = this.panTime = this.panEvidence = 0;
    this.powerL = this.powerR = this.cross = 0;
    this.count = 0;
    this.programmePower = this.phaseHold = this.levelHold = this.lastPhaseSide = this.lagBase = this.lagTrend = 0;
    this.activeBands = 0;
    this.cue = "";
    this.channels = "silent";
    this.bands.reset();
    this.rhythm.states.clear();
    this.dialogueGain = this.dialogueTarget = this.dialogueVoiceHold = 0;
    this.depthLow = this.depthFast = this.depthFloor = this.depthMix = this.depthTarget = 0;
    this.depthCursor = 0;
    this.depthColorFast = this.depthColorSlow = 0;
    this.depthLine.fill(0);
    this.selectedZone = null;
    this.lagRun = this.lagSide = this.previousLagSide = this.lastLagTime = 0;
    this.sceneReleaseSamples = 0;
    this.reason = "audio";
    this.impactCue = false;
    this.contactAttacks.length = 0;
    this.attackLog.length = this.attackEvents.length = 0;
    this.frameStampIdx = this.frameStampCount = 0;
    this.markedImpact = null;
    this.armed = null;
    this.voiceHold = this.voiceGuard = this.voiceGuardTarget = 0;
    this.exit = this.exitCandidate = null;
    this.exitFade = this.height = this.heightTarget = 0;
    this.doubt = 0;
    this.lastTurn = {sign:0, time:-Infinity};
    for (const key of MISS_KEYS) this.missCounts[key] = 0;
    this.depthTime = this.proximity = this.depthCommon = this.depthCommonTarget = 0;
    this.totalFast = this.totalFloor = this.presenceA = this.presenceB = 0;
    this.commonLine.fill(0);
    this.commonCursor = 0;
    this.depthState = "";
    this.pairReject = "";
    this.pairSwaps = this.doubleAvoided = 0;
    this.pairCrossUntil = -Infinity;
  }

  block(left, right, outL, outR, motion, enabled, age = motion?.age, correctionOnly = false, audioOnly = false, recording = false, aheadLeft = null, aheadRight = null, envelopeControl = null, nearAheadL = null, nearAheadR = null, motionCtrl = null, visualFrame) { this.mDry = this.mDelta = this.mShift = 0;
    this.relief.useAhead = !!aheadLeft;
    // Without a usable trajectory, the audio-only mode requires its own stereo evidence.
    const trace = this.tracePoint;
    trace.offset = -1;
    const primary = motion, alternate = motion?.alternate;
    if (alternate) {
      const alt = motion.alternate;
      const balance = (this.powerR - this.powerL) / (this.powerR + this.powerL + 1e-9);
      const prefersAlternative = alt.stable >= 1.5 && Math.abs(balance) > .12 &&
        balance * (alt.x - motion.x) > .045;
      const primaryRhythm = this.rhythm.score(motion,this.panTime);
      const alternativeRhythm = this.rhythm.score(alt,this.panTime);
      const hasComparison = primaryRhythm !== null && alternativeRhythm !== null;
      const rhythmPrefersAlternative = hasComparison && alternativeRhythm > .14 &&
        alternativeRhythm - primaryRhythm > .16;
      if (rhythmPrefersAlternative || (!hasComparison && prefersAlternative))
        motion = {...alt, shot:motion.shot, freshFor:motion.freshFor, impactWindow:motion.impactWindow,
          captureWidth:motion.captureWidth};
      else if (alt.stable >= 1.5 && Math.abs(alt.x-motion.x) > .25 && Math.abs(balance) < .12) {
        motion = {...motion, impact:false, impactSpan:0, depth:0, quick:false, ambiguous:true};
      }
    }
    const rhythm = this.rhythm.score(motion,this.panTime);
    const rejectedRhythm = rhythm !== null && rhythm < (.035);
    this.armSource = this.ref || rhythm !== null && rhythm < -.34 ? null : motion;
    const contact = motion?.contact && !motion.ambiguous && (!rejectedRhythm ||
      Math.abs(motion.contact.x) >= .20 && rhythm > -.34) ? motion.contact : null;
    const canTrack = !rejectedRhythm && motion && age >= -.04 && age < (motion.freshFor || .30) &&
      Math.abs(motion.v) > .023 && motion.stable >= 1.5;
    this.selectedZone = motion && age >= -.04 && age < (motion.freshFor || .30)
      ? {x:motion.x,y:motion.y,rx:motion.rx,ry:motion.ry,shot:motion.shot,
        id:motion.id,activity:motion.activity,rhythm,depth:motion.depth || 0,recalled:!!motion.recalled} : null;
    this.withoutTrack = canTrack ? 0 : Math.min(1, this.withoutTrack + outL.length / this.rate);
    this.soundLed = !this.dialogueMode && (audioOnly || this.withoutTrack >= .42);
    const freshFrame = motion && !motion.ambiguous && age >= -.035 && age < (motion.freshFor || .30);
    const freshLocal = !rejectedRhythm && freshFrame;
    const quickLocal = freshLocal && !!motion?.quick;
    const coastLocal = freshLocal && motion?.coasting && age < .21;
    const depthCue = freshLocal ? motion?.depth || 0 : 0;
    // Un indice de cadrage vient d'une zone observée qui a persisté.
    // Les coupes, zooms, titres et zones prédites restent à la valeur de repos.
    const stableFrame = !this.ref && !audioOnly && !this.graphicBed && freshLocal &&
      !motion.coasting && !motion.quick && !motion.predictedOnly && !motion.recalled &&
      !motion.cameraMoving && motion.stable>=2.4 && motion.observations>=5;
    const frameArea = stableFrame ? motion.rx*motion.ry : 0;
    const frameAge = visualFrame ? this.blockTime-visualFrame.audioTime : Infinity;
    const faceFraming = frameAge>=0&&frameAge<.39 ? visualFrame.framing : 0;
    const framing = faceFraming ? faceFraming : frameArea>0 && frameArea<.11 ?
      Math.max(.25,Math.min(1,(.14-frameArea)/.12)) : .25;
    const speaker = this.dialogueMode && age >= -.04 && age < (motion?.freshFor || .30) ? motion?.speaker : null;
    if (this.dialogueMode) this.selectedZone = speaker || null;
    for (let i = 0; i < outL.length; i++) {
      const betweenShots = this.sceneReleaseSamples > 0;
      if (betweenShots) this.sceneReleaseSamples--;
      const render = enabled && !betweenShots;
      // 1e-20 (inaudible) : pas de nombres minuscules pendant un silence.
      const bias = this.ref ? 0 : 1e-20, l = (left[i] || 0) + bias, r = (right[i] || 0) + bias;
      if (aheadLeft && !this.dialogueMode) this.relief.ahead((aheadLeft[i] || 0) + bias, (aheadRight[i] || 0) + bias);
      if (!this.ref && !this.dialogueMode) this.relief.feed(l, r);
      this.midLeft += this.inputPole * (l - this.midLeft);
      this.midRight += this.inputPole * (r - this.midRight);
      this.l[this.cursor] = l - this.midLeft;
      this.r[this.cursor] = r - this.midRight;
      this.cursor = (this.cursor + 1) & this.mask;
      this.count++;
      this.powerL += this.meterPole * (l * l - this.powerL);
      this.powerR += this.meterPole * (r * r - this.powerR);
      this.cross += this.meterPole * (l * r - this.cross);
      if (render && !audioOnly && !this.dialogueMode) this.impactClock.observe(this.count,l,r);
      if (this.count >= this.size && this.count % 1024 === 0) {
        this.audioNow = this.blockTime + i / this.rate;
        const energy = (this.powerL + this.powerR)*.5;
        const spatialEnergy = Math.max(0,(energy-this.cross)*.5);
        const levelTrend = (this.depthFast-this.depthFloor)/(this.depthFloor+1e-6);
        this.depthFast += .43*(spatialEnergy-this.depthFast);
        this.depthFloor += .105*(spatialEnergy-this.depthFloor);
        const stereo = spatialEnergy > .07*energy && energy > .00015;
        const balance = (this.powerR-this.powerL)/(2*energy+1e-9);
        const upper = this.bands.band[2];
        const treble = Math.max(0,(upper.ll+upper.rr-2*upper.lr)*.25)/(spatialEnergy+.000003);
        const colorTrend = this.depthColorFast-this.depthColorSlow;
        this.depthColorFast += .31*(treble-this.depthColorFast);
        this.depthColorSlow += .065*(treble-this.depthColorSlow);
        if (this.ref) {
          const confirmsLevel = depthCue*levelTrend > .14 || depthCue*levelTrend > .085 && depthCue*colorTrend > .06;
          const confirmedDepth = confirmsLevel && this.depthFloor > .000012 &&
            this.beatRun < 2 && Math.abs(balance) >= .20 && balance*(this.selectedZone?.x || 0) > .008;
          this.depthTarget = render && !this.dialogueMode && stereo && confirmedDepth ? depthCue : 0;
        } else {
          // Une source qui grossit à l'image et dont le niveau monte se rapproche, même au centre.
          // L'estimation évolue sur plusieurs images (proximité bornée) puis revient doucement au neutre.
          // L'indice de taille vient image par image et peut manquer une image : il est tenu 300 ms.
          let heldCue = depthCue;
          if (depthCue) this.heldDepth = {value:depthCue, until:this.panTime + .30};
          else if (this.heldDepth && this.panTime < this.heldDepth.until) heldCue = this.heldDepth.value;
          const totalTrend = (this.totalFast-this.totalFloor)/(this.totalFloor+1e-6);
          this.totalFast += .43*(energy-this.totalFast);
          this.totalFloor += .105*(energy-this.totalFloor);
          const zoneX = this.selectedZone?.x || 0, centred = Math.abs(zoneX) < .28;
          const trend = centred ? totalTrend : levelTrend;
          const agrees = heldCue*trend > .10 || heldCue*trend > .05 && heldCue*colorTrend > .05;
          // Une source latérale mixée en mono a peu d'énergie décorrélée : son écart de niveau suffit.
          const placed = centred ? Math.abs(balance) < .30 : Math.abs(balance) >= .06 && balance*zoneX > .008;
          const isolated = energy > .00012 && this.beatRun < 2 &&
            (centred ? energy > .35*this.programmePower : this.depthFloor > .000008);
          const moving = !!motion?.cameraMoving;
          this.depthTime = heldCue && agrees && placed && isolated && !moving
            ? this.depthTime + this.meterStep : Math.max(0, this.depthTime - .5*this.meterStep);
          const confirmed = this.depthTime >= .15;
          if (render && !this.dialogueMode && confirmed && heldCue)
            this.proximity = Math.max(-1, Math.min(1, this.proximity + 1.6*heldCue*this.meterStep));
          else this.proximity *= Math.exp(-this.meterStep / (moving ? .45 : 1.6));
          if (Math.abs(this.proximity) < .01) this.proximity = 0;
          const active = render && !this.dialogueMode;
          this.depthTarget = active ? this.proximity * (centred ? .35 : 1) : 0;
          this.depthCommonTarget = active && centred ? Math.max(-.7, Math.min(.7, this.proximity)) : 0;
          if (this.caution() === 2) this.depthTarget = this.depthCommonTarget = 0;
          // Voix centrée : protégée tant qu'aucun visage ne l'attribue (mode Dialogues).
          const totalPower = this.powerL + this.powerR, middle = this.bands.band[1];
          const coherent = 2 * Math.max(0, this.cross) / (totalPower + 1e-12);
          const voiced = totalPower > .00012 && coherent > .55 && (middle.ll + middle.rr) > .25 * totalPower &&
            this.noisePeriodicity() > .50;
          this.voiceHold = voiced ? .30 : Math.max(0, this.voiceHold - this.meterStep);
          this.voiceGuardTarget = this.voiceHold > 0 ? 1 : 0;
          // Voix placée sur un côté : sa hauteur est suivie du côté où elle se trouve.
          const lean = this.upperPan();
          const sung = totalPower > .00004 && Math.abs(lean) > .06 && this.noisePeriodicity(Math.sign(lean)) > RELIEF.pitch;
          this.voiceContext += (1 - Math.exp(-this.meterStep / (sung ? .12 : RELIEF.memory))) * ((sung ? 1 : 0) - this.voiceContext);
          if (sung) this.voiceSide += .4 * (lean - this.voiceSide);
          this.panVoiceHold = sung ? RELIEF.hold : Math.max(0, this.panVoiceHold - this.meterStep);
          // Hauteur : une source suivie dans le haut de l'image, qui bouge ou s'approche.
          const zone = this.selectedZone;
          // Une petite zone entièrement dans le haut de l'image (une tête qui grandit n'en est pas une).
          this.heightTarget = render && zone && !zone.recalled && !this.caution() && zone.y <= -.50 &&
            (zone.ry || 1) <= .35 && zone.y + (zone.ry || 1) <= -.30 &&
            energy > .00015 && (Math.abs(motion?.v || 0) > .02 || depthCue > 0) ? Math.min(1, (-zone.y - .50) / .35) : 0;
          this.doubt *= Math.exp(-this.meterStep / 8);
          this.depthState = moving && this.selectedZone ? "caméra en mouvement" :
            !heldCue ? (this.proximity ? "retour progressif au neutre" : "") :
            !isolated || !placed ? "son insuffisamment isolé" : confirmed ? "variation confirmée" : "variation à confirmer";
          if (this.heightTarget > .2) this.depthState = (this.depthState ? this.depthState + " · " : "") + "indice de hauteur";
        }
        const attack = this.panTime-this.lastBufferedAttack < .105 ? .55 : 0;
        const sound = Math.min(2,energy/(this.programmePower+1e-7)) + attack;
        const tracked = age >= -.04 && age < (primary?.freshFor || .30);
        this.rhythm.measure(tracked && !primary?.coasting ? primary : null,sound,this.panTime);
        this.rhythm.measure(tracked && !alternate?.coasting ? alternate : null,sound,this.panTime);
        const position = motion?.x || 0;
        const acousticSide = this.upperPan();
        const localized = Math.abs(position) > .08 && acousticSide*position > .006;
        const timed = rhythm !== null && rhythm >= .20;
        const persistent = freshLocal && !motion.coasting && !motion.cameraMoving && !motion.recalled &&
          (motion.observations || 0)>=3 && Math.abs(motion.v)>.012 && motion.stable>=.9;
        const sameObject = motion?.id && this.pathTrack===motion.id && this.pathShot===motion.shot;
        const continuing = sameObject && this.panTime < this.pathUntil && acousticSide*position >= -.003;
        const quietAgreement = persistent && motion.observations>=5 && localized && Math.abs(acousticSide)>.035 &&
          energy>.000002 && this.voiceGuard<.35;
        if(!this.pathEvidence || this.pathEvidence.id!==motion?.id || this.pathEvidence.shot!==motion?.shot)
          this.pathEvidence={id:motion?.id,shot:motion?.shot,time:0};
        this.pathEvidence.time=Math.max(0,Math.min(.18,this.pathEvidence.time+
          (quietAgreement ? this.meterStep : -1.5*this.meterStep)));
        const clearSound = timed || this.pathEvidence.time>=.055 || Math.abs(acousticSide)>.12 ||
          (motion?.observations>=4 && Math.abs(acousticSide)>.055 && energy>Math.max(.000012,.50*this.programmePower));
        const evidence = persistent && (localized && clearSound || continuing);
        if(persistent && localized && clearSound){
          this.pathTrack=motion.id; this.pathShot=motion.shot; this.pathUntil=this.panTime+.18;
        }
        this.musicBed = !this.ref && !audioOnly && this.graphicBed && this.programmePower > .000015 &&
          !(evidence && timed && Math.abs(acousticSide)>.14);
        this.pathWant = render && this.output === "speakers" && !this.dialogueMode && !this.musicBed &&
          this.beatRun<2 && this.caution()===0 && this.voiceGuard<.60 && evidence ?
          .52 * Math.max(-1,Math.min(1,position)) : 0;
        if (this.dialogueMode) {
          const total = this.powerL+this.powerR;
          const middle = this.bands.band[1];
          const midPower = middle.ll + middle.rr;
          const midCentered = midPower > .00004 && (midPower-2*middle.lr)/midPower < .07 &&
            Math.abs(middle.ll-middle.rr)/midPower < .22;
          const mono = total > .00020 && ((total-2*this.cross) / total < .038 || midCentered);
          const mid = this.bands.band[1], top = this.bands.band[2];
          const speech = (mid.ll+mid.rr) > .38*total && (top.ll+top.rr) < .82*total;
          this.dialogueVoiceHold = mono && speech ? .105 : Math.max(0,this.dialogueVoiceHold-this.meterStep);
          this.dialogueTarget = render && speaker && mono && this.dialogueVoiceHold > 0
            ? .22 * Math.max(-1,Math.min(1,speaker.x)) : 0;
          this.channels = mono ? "center" : "stereo";
          this.reason = !mono ? "dialogue-stereo" : !speaker ? "dialogue-face" : "dialogue-talking";
          if (this.dialogueTarget) {
            this.direction = Math.sign(this.dialogueTarget);
            this.cue = "dialogue";
          }
        } else {
          this.assess(rejectedRhythm ? null : motion, render, canTrack, this.soundLed, age, contact, !audioOnly, freshFrame && !audioOnly && !motion.coasting ? motion.impulse : null);
          if (render && !audioOnly) {
            if (this.ref) this.assessPair(primary,alternate,age,energy);
            else this.assessPair2(primary,alternate,age,energy);
          }
          else if (this.pairRun || this.pairZones) this.resetPair();
          if (this.reason === "image" && rejectedRhythm) this.reason = this.cue === "impact-gesture" ? "stereo" : "rhythm";
          else if (this.reason === "vision" && !tracked) this.reason = "stale-frame";
        }
        if (!this.dialogueMode && render && tracked && primary?.recalled && energy > .00015 &&
            energy >= .65*this.programmePower && stereo && balance*primary.x > .026) {
          this.visualTarget = .24 * primary.x;
          this.direction = Math.sign(primary.x);
          this.cue = "plan";
        }
        this.impactCue = this.cue.startsWith("impact");
      }
      if (!(canTrack || this.soundLed) || !render) this.target = this.sideTarget = 0;
      if ((!canTrack && !quickLocal && !coastLocal && this.impactHold <= 0 && !this.exit && !(primary?.recalled && age < .26)) || !render) this.visualTarget = 0;
      if (!this.ref) {
        this.voiceGuard += this.gainPole * ((this.dialogueMode ? 0 : this.voiceGuardTarget) - this.voiceGuard);
        this.bands.voiceGuard = this.voiceGuard;
        this.bands.impactOnly = this.impactCue;
      }
      const impactCue = this.impactCue;
      const lateralTarget = this.ref || impactCue ? this.visualTarget : this.visualTarget * this.profile.lateral;
      const fading = Math.abs(lateralTarget) < Math.abs(this.visualGain) &&
        lateralTarget * this.visualGain >= 0;
      const release = betweenShots ? this.sceneRelease : this.gainPole;
      // 16.0 : « impact-center » et « impact-gesture » montaient en 45 ms. Tous les impacts prennent l'attaque rapide.
      const rise = this.ref ? (this.cue === "impact" || this.cue === "impact-local" || this.cue === "visuel rapide") ? this.impactAttack : this.gainPole
        : impactCue || this.cue === "visuel rapide" ? this.impactAttack : this.cue === "visual" ? this.trajectoryPole : this.gainPole;
      this.visualGain += (betweenShots ? release : fading ? this.visualRelease : rise) * (lateralTarget - this.visualGain);
      this.gain += release * (this.target - this.gain);
      this.sideGain += release * (this.sideTarget - this.sideGain);
      // The original L/R paths stay sample-aligned. Only the stereo difference
      // feeds the correction. Identical centered content cancels at its input.
      const side = (r - l) * .5 + bias;
      this.lowSide += this.outputPole * (side - this.lowSide);
      this.bassSide += this.outputPole * (this.lowSide - this.bassSide);
      this.directSide += this.directPole * (side - this.directSide);
      const widen = render && this.impactWidthTarget > 0;
      this.impactWidth += (betweenShots ? release : widen ? this.impactAttack : this.impactWidthRelease) *
        ((widen ? this.impactWidthTarget : 0) - this.impactWidth);
      const integrated = this.lowSide - this.bassSide + .025 * (side - this.directSide);
      this.intensity += this.gainPole * (this.intensityTarget-this.intensity);
      const motionCorrection = this.bands.correct(l, r, integrated, this.gain, this.sideGain, l === r ? 0 : this.visualGain);
      if (!render || !speaker) this.dialogueTarget = 0;
      this.dialogueGain += release * (this.dialogueTarget-this.dialogueGain);
      const voiceBand = this.bands.band[1].mid + .30*this.bands.band[2].mid;
      if (this.ref ? !render || !depthCue || this.dialogueMode : !render || this.dialogueMode)
        this.depthTarget = this.depthCommonTarget = 0;
      this.depthMix += (betweenShots ? release : this.ref ? this.depthSmooth : this.depthGlide)*(this.depthTarget-this.depthMix);
      const depthMask = this.depthSize-1, tick = this.depthCursor;
      this.depthLow += this.depthPole*(side-this.depthLow);
      this.depthLine[tick] = this.depthLow;
      this.depthCursor = (tick+1)&depthMask;
      const tail = .52*this.depthLine[(tick-this.depthTaps[0])&depthMask] +
        .30*this.depthLine[(tick-this.depthTaps[1])&depthMask] +
        .18*this.depthLine[(tick-this.depthTaps[2])&depthMask];
      const depthScale = this.ref ? 1 : this.profile.depth;
      const depthCorrection = l === r ? 0 : depthScale*(this.depthMix*(.23*side+.27*(side-this.depthLow))
        - .14*this.depthMix*tail);
      // Composante commune (16.1) : présence à l'approche, aigus adoucis et réflexions courtes au retrait.
      // Le niveau global est compensé ; le mélange gauche-droite n'est pas touché.
      let common = 0;
      if (!this.ref) {
        const mid = (l + r) * .5;
        this.presenceA += this.presenceLow*(mid-this.presenceA);
        this.presenceB += this.presenceHigh*(mid-this.presenceB);
        const cm = this.commonSize-1, ct = this.commonCursor;
        this.commonLine[ct] = this.presenceA;
        this.commonCursor = (ct+1)&cm;
        this.depthCommon += (betweenShots ? release : this.depthGlide)*(this.depthCommonTarget-this.depthCommon);
        const k = this.depthCommon * depthScale;
        // Indice de hauteur léger : un peu plus d'extrême aigu (au-delà de 6,5 kHz), niveau compensé.
        this.height += (betweenShots ? release : this.depthGlide) * ((render ? this.heightTarget : 0) - this.height);
        if (this.height > .002) common += this.height*this.profile.height*((mid-this.presenceB) - .08*mid);
        if (k > .0005) common += k*(this.profile.presence*(this.presenceB-this.presenceA) - .03*mid);
        else if (k < -.0005) {
          const echoes = .5*this.commonLine[(ct-this.commonTaps[0])&cm] + .3*this.commonLine[(ct-this.commonTaps[1])&cm] +
            .2*this.commonLine[(ct-this.commonTaps[2])&cm];
          common += -k*(1 - .85 * this.voiceGuard)*(this.profile.reflections*echoes - this.profile.soften*(mid-this.presenceA) - .02*mid);
        }
        common *= this.intensity;
      }
      this.foleyMix += (betweenShots ? release : this.foleyTarget ? this.impactAttack : this.impactWidthRelease) *
        ((render ? this.foleyTarget : 0)-this.foleyMix);
      const b1 = this.bands.band[1], b2 = this.bands.band[2];
      // Strengthen only the lateral part of a localized transient. The push-pull
      // leaves the sum of the channels unchanged.
      const hit = this.lastImpact;
      const directContact = !this.ref && this.output === "speakers" && render && !this.dialogueMode &&
        this.relief.dolbySpace && this.relief.dolbyFit && !this.musicBed && !this.graphicBed &&
        this.impactHold > .022 && hit?.agreed !== false && (hit?.aligned || hit?.contact) &&
        this.impactPosition * (hit.onsetPan || 0) > .009 && (!hit.x || hit.x * this.impactPosition > 0);
      const focus = directContact ? Math.min(1, Math.abs(this.impactPosition) * 5) *
        Math.max(0, 1 - .85 * Math.max(this.voiceGuard, this.voiceContext)) * this.intensity : 0;
      const voice = Math.max(this.voiceGuard, this.voiceContext);
      const direction = Math.sign(this.impactPosition);
      const signedMid = direction * (b1.rr - b1.ll) / (b1.rr + b1.ll + 1e-10);
      const signedTop = direction * (b2.rr - b2.ll) / (b2.rr + b2.ll + 1e-10);
      const attackSupport = Math.max(this.bands.transient[1] * signedMid, .6 * this.bands.transient[2] * signedTop);
      // Keep the opening of the transient, then follow the directional evidence in its tail.
      const ageOfImpact = Math.max(0, this.count - (hit?.decisionSample ?? this.count)) / this.rate;
      const body = ageOfImpact < .028 ? 1 : Math.max(0, Math.min(1, (attackSupport - .012) / .10));
      const contactTarget = focus * body;
      this.contactFocus += (contactTarget > this.contactFocus ? this.impactAttack : this.focusTailRelease) *
        (contactTarget - this.contactFocus);
      let contactCorrection = 0;
      if (this.contactFocus > .001 && l !== r) {
        for (let bandIndex = 1; bandIndex <= 2; bandIndex++) {
          const band = this.bands.band[bandIndex];
          const balance = direction * (band.rr - band.ll) / (band.rr + band.ll + 1e-10);
          const evidence = Math.min(1, Math.max(0, 3 * (balance - .06)));
          contactCorrection += (bandIndex === 1 ? .42 : .12) * evidence * this.bands.transient[bandIndex] * band.side;
        }
      }
      if (envelopeControl) {
        const bandPower = b1.ll + b1.rr + b2.ll + b2.rr;
        const sharedPower = 2 * (b1.lr + b2.lr);
        const sideShare = Math.max(0, Math.min(1, .5 * (1 - sharedPower / (bandPower + 1e-10))));
        const diffuse = bandPower > .0001 ? Math.max(0, (sideShare - .18) / .82) : 0;
        this.envelopeAmbience += this.focusRelease * (diffuse - this.envelopeAmbience);
        const centreLevel = this.bands.envFast[1] + this.bands.envFast[2];
        const centredVoice = voice > .50 && centreLevel > .008 && sideShare < .16;
        const recovery = centredVoice ? this.envelopeRecoverySlow
          : this.focusRelease + this.envelopeAmbience * (this.envelopeRecoveryFast - this.focusRelease);
        this.envelopeDuck += (focus > this.envelopeDuck ? this.impactAttack : recovery) * (focus - this.envelopeDuck);
        const wantBell = render ? Math.min(1, 0.55 + 0.55 * this.envelopeAmbience) * (centredVoice ? 0.72 : 1) * (1 - 0.38 * this.envelopeDuck) : 1, envTgt = Math.max(-0.45, Math.min(0, wantBell - 1));
        this.envCtrlSmooth += (envTgt < this.envCtrlSmooth ? this.impactAttack : recovery) * (envTgt - this.envCtrlSmooth); envelopeControl[i] = this.envCtrlSmooth;
      }
      const impactCorrection = l === r ? 0 : this.impactWidth*(side-this.directSide) + (this.ref
        ? this.foleyMix*(.52*b1.mid+.84*b2.mid)
        // seule l'attaque est déplacée ; la voix centrée garde sa place
        : this.foleyMix*(.52*b1.mid*this.bands.transient[1]*(1-.85*this.voiceGuard)+.84*b2.mid*this.bands.transient[2]*(1-.60*this.voiceGuard)));
      let pairCorrection = 0;
      if (this.pairRun || this.pairMix > .00001) {
        const paired = render && this.pairZones !== null;
        this.pairMix += release*((paired ? 1 : 0)-this.pairMix);
        for (let index=this.ref ? 1 : 0; index<=2; index++) {
          const part = this.pairBands[index];
          const chosen = this.ref || this.pairChosen[index];
          part.gain += (part.hold && render ? this.impactAttack : release)*((paired && chosen ? part.target : 0)-part.gain);
          const band = this.bands.band[index];
          if (this.pairRun && chosen) part.clock.observe(this.count,band.mid-band.side,band.mid+band.side);
          if (l !== r) {
            // 16.1 : seule une bande qui penche déjà vers sa source est déplacée (la voix centrée reste au centre).
            pairCorrection += part.gain*band.mid*(this.ref ? 1 : this.profile.pair*Math.min(1, Math.abs(part.lean)/.15)*
              (1 - (index === 1 ? .85 : index === 2 ? .60 : 0)*this.voiceGuard));
            if (recording && render && part.impact && !part.impact.firstSample &&
                Math.abs((part.gain-part.steady)*band.mid)*this.intensity >= .001)
              part.impact.firstSample = this.count;
          }
        }
      }
      let reliefSide = 0;
      if (!this.ref && !this.dialogueMode) {
        let trust = 0, image = 0;
        if (render && !this.dialogueMode && this.caution() < 2 && !this.musicBed) {
          const zoneX = freshLocal ? motion.x : 0, heard = this.relief.heard();
          trust = 1;
          if (Math.abs(zoneX) >= .15) {
            // Image et son de côtés opposés : le mix d'origine est gardé.
            if (Math.abs(heard) > .05 && heard * zoneX < 0) trust = Math.max(0, 1 - (Math.abs(zoneX) - .05) / .25);
            else image = zoneX;
          }
          if (this.beatRun >= 2) trust *= RELIEF.beat;
          // Une voix latérale récente protège les attaques venues de son côté, sauf un choc nettement plus fort.
          const burst = this.relief.burst / (Math.sqrt(this.programmePower) + .004);
          const loud = Math.max(0, Math.min(1, (burst - RELIEF.loud0) / RELIEF.loud1));
          const same = heard * this.voiceSide > 0 ? 1 : RELIEF.other;
          const talk = same * Math.max(RELIEF.voice * this.panVoice, RELIEF.context * this.voiceContext * (1 - loud));
          trust *= 1 - Math.max(RELIEF.voiceMid * this.voiceGuard, talk);
        }
        this.panVoice += this.gainPole * ((this.panVoiceHold > 0 ? 1 : 0) - this.panVoice);
        // 17.0 : indices de scène, seulement si l'image est fraîche, stable et d'accord avec le son.
        const relief = this.relief;
        relief.level = Math.sqrt(this.programmePower) + .004;
        relief.tonal = Math.min(1, Math.max(this.panVoice, this.voiceContext, this.voiceGuard));
        relief.qGate = .05 + RELIEF.voiceQ * this.voiceGuard; relief.voiceG = this.voiceGuard > 1 ? 1 : this.voiceGuard;
        let sure = 0;
        if (trust > 0 && freshLocal && !motion.recalled && !motion.coasting) {
          // L'indice est prêt avant l'attaque : il ne s'entend que pendant elle.
          const heardSide = relief.heard();
          sure = this.impactHold > 0 ? 1 : heardSide * motion.x < -.02 ? 0 : (motion.activity || 0) >= .25 ? .8 : .4;
          sure *= Math.max(0, 1 - 1.5 * Math.max(this.voiceGuard, this.panVoice, this.voiceContext));
        }
        relief.heightWant = relief.driftWant = 0;
        if (sure > 0) {
          if (!motion.cameraMoving) {
            const speed = motion.v || 0;
            if (Math.abs(speed) >= .02) relief.driftWant = sure * Math.max(-1, Math.min(1, speed / .10));
          }
          if (motion.y <= -.30 && (motion.ry || 1) <= .5) relief.heightWant = sure * Math.min(1, (-motion.y - .30) / .50);
        }
        this.relief.process(this.bands.band, trust, .35 + this.impactSeparation, this.output === "headphones" ? RELIEF.headphones : this.relief.speakers,
          image, Math.min(.5, Math.abs(this.visualGain)), render && !this.musicBed && !this.graphicBed,
          freshLocal && Math.abs(motion.x) >= .30 ? motion.x : 0);
        reliefSide = l === r ? 0 : this.relief.side;
      }
      const pathTarget = render && freshLocal && !this.dialogueMode && !this.musicBed && !this.impactHold ? this.pathWant : 0;
      this.pathMix += (betweenShots ? this.sceneRelease : this.trajectoryPole)*(pathTarget-this.pathMix);
      // Only bands already leaning towards the tracked object contribute. A coherent centre cancels.
      let pathCorrection = 0;
      if (this.pathOn && Math.abs(this.pathMix)>.0005 && this.output==="speakers") {
        for(let k=1;k<=2;k++) {
          const band=this.bands.band[k], sum=band.ll+band.rr;
          const lean=(band.rr-band.ll)/(sum+1e-10);
          if(lean*this.pathMix>0){
            const weight=Math.min(1,Math.abs(lean)*4);
            pathCorrection+=this.pathMix*weight*(1-this.voiceGuard)*band.mid;
          }
        }
      }
      const lrDiff = l - r; this.hasStereoEnv += this.aStereoEnv * (lrDiff * lrDiff - this.hasStereoEnv);
      const stereoGate = Math.min(1, this.hasStereoEnv * 1e6);
      const exitCorrection = !this.ref && this.cue === "hors-champ" && this.exit && stereoGate > 1e-4 ? stereoGate * (.75 * this.impactWidth * (side - this.directSide) + .40 * this.visualGain * (b1.mid * (1 - .85 * this.voiceGuard) + .5 * b2.mid * (1 - .60 * this.voiceGuard))) : 0;
      const wanted = this.contactFocus * contactCorrection + this.intensity * (this.dialogueMode ? voiceBand*this.dialogueGain : this.output === "speakers" && RELIEF.solo ? depthCorrection+reliefSide+.45*pathCorrection+.80*pairCorrection+exitCorrection : (motionCorrection+impactCorrection)*(1-.80*this.pairMix)+depthCorrection+pairCorrection+reliefSide);
      let correction;
      if (this.ref) correction = wanted >= 0
        ? Math.min(wanted, Math.max(0, Math.min(1 - r, 1 + l)))
        : Math.max(wanted, Math.min(0, Math.max(-1 - r, l - 1)));
      else {
        // Près de la pleine échelle, la correction s'arrondit au lieu d'être coupée net.
        const room = wanted >= 0 ? Math.max(0, Math.min(1 - r, 1 + l)) : Math.max(0, Math.min(1 + r, 1 - l));
        const size = Math.abs(wanted);
        correction = Math.sign(wanted) * (size <= .5*room ? size : room - room*room/(4*size));
      }
      if (recording && trace.offset < 0 && render && (correction >= .001 || correction <= -.001 || common >= .001 || common <= -.001)) {
        const lateral = this.dialogueMode ? this.dialogueTarget : this.target || this.sideTarget || this.visualTarget;
        if (lateral || widen || this.depthTarget || this.depthCommonTarget || this.pairZones) {
          const zone = this.selectedZone;
          trace.offset = i;
          trace.cue = this.pairZones ? "dual" : lateral || widen ? this.cue : "depth";
          trace.direction = this.pairZones ? 0 : lateral || widen ? this.direction : Math.sign(this.depthTarget || this.depthCommonTarget);
          trace.impact = trace.cue.startsWith("impact") ? this.lastImpact : null;
          trace.track = trace.impact?.track ?? zone?.id ?? null;
          trace.shot = trace.impact?.shot ?? zone?.shot ?? null;
        }
      }
      if (common) {
        const a = l - correction, b = r + correction;
        const room = common > 0 ? Math.max(0, Math.min(1 - a, 1 - b)) : Math.max(0, Math.min(1 + a, 1 + b));
        const size = Math.abs(common);
        common = Math.sign(common) * (size <= .5*room ? size : room - room*room/(4*size));
      }
      // Renfort par voie : borné par la place restante, jamais d'écrêtage.
      let addL = 0, addR = 0;
      if (render && !this.ref && !this.dialogueMode && l !== r) {
        const baseL = l - correction + common, baseR = r + correction + common;
        addL = this.intensity * this.relief.addL;
        addR = this.intensity * this.relief.addR;
        const roomL = addL > 0 ? Math.max(0, 1 - baseL) : Math.max(0, 1 + baseL);
        const roomR = addR > 0 ? Math.max(0, 1 - baseR) : Math.max(0, 1 + baseR);
        addL = Math.sign(addL) * Math.min(Math.abs(addL), .5 * roomL);
        addR = Math.sign(addR) * Math.min(Math.abs(addR), .5 * roomR);
      }
      const wetL = -correction + common + addL, wetR = correction + common + addR; let dCueL = 0, dCueR = 0;
      if (render && (this.relief.cue || this.relief.rcue)) { let bL = l + wetL, bR = r + wetR; if (this.relief.cue) { this.relief.cueStep(bL, bR); dCueL += this.relief.cyL - bL; dCueR += this.relief.cyR - bR; bL = this.relief.cyL; bR = this.relief.cyR; } if (this.relief.rcue) { this.relief.rearStep(bL, bR); dCueL += this.relief.cyL - bL; dCueR += this.relief.cyR - bR; } }
      const totWetL = wetL + dCueL, totWetR = wetR + dCueR, wetMag = Math.max(Math.abs(totWetL), Math.abs(totWetR));
      this.wetEnv = wetMag > this.wetEnv ? wetMag : this.wetEnv + this.wetEnvFall * (wetMag - this.wetEnv);
      const ceiling = Math.max(.89, Math.abs(l), Math.abs(r)), roomL = totWetL > 0 ? (ceiling - l) / totWetL : totWetL < 0 ? (ceiling + l) / -totWetL : 1, roomR = totWetR > 0 ? (ceiling - r) / totWetR : totWetR < 0 ? (ceiling + r) / -totWetR : 1, available = Math.min(1, roomL, roomR); let limitAhead = 1;
      if (nearAheadL && this.wetHorizon > 0) { const H = Math.min(this.wetHorizon, nearAheadL.length - left.length); if (H > 0) { const cap = this.wetCap, cur = this.wetCount++, idx = i + H, aL0 = nearAheadL[idx] || 0, aR0 = nearAheadR[idx] || 0, aLH = H >= 3 ? (-nearAheadL[idx - 3] + 9 * nearAheadL[idx - 2] + 9 * nearAheadL[idx - 1] - aL0) * 0.0625 : 0, aRH = H >= 3 ? (-nearAheadR[idx - 3] + 9 * nearAheadR[idx - 2] + 9 * nearAheadR[idx - 1] - aR0) * 0.0625 : 0, aMag = Math.max(Math.abs(aL0), Math.abs(aR0), Math.abs(aLH), Math.abs(aRH)), wFloor = Math.max(wetMag, this.wetEnv), bAhead = wFloor > 1e-6 ? Math.max(0, Math.min(1, (Math.max(.89, aMag) - aMag) / wFloor)) : 1, score = bAhead + (cur + H) / H; while (this.wetHead !== this.wetTail && this.wetIdx[this.wetHead] < cur) this.wetHead = (this.wetHead + 1) % cap; while (this.wetHead !== this.wetTail) { const last = (this.wetTail + cap - 1) % cap; if (this.wetScr[last] < score) break; this.wetTail = last; } this.wetIdx[this.wetTail] = cur + H; this.wetScr[this.wetTail] = score; this.wetTail = (this.wetTail + 1) % cap; limitAhead = this.wetHead !== this.wetTail ? Math.max(0, Math.min(1, this.wetScr[this.wetHead] - cur / H)) : 1; } }
      const targetH = Math.min(available, limitAhead); this.wetHeadroom = Math.min(targetH, this.wetHeadroom + this.wetRecovery * (targetH - this.wetHeadroom));
      const dlM = wetL * this.wetHeadroom, drM = wetR * this.wetHeadroom; this.mDry += l * l + r * r; this.mDelta += dlM * dlM + drM * drM; this.mShift += 2 * (r * drM - l * dlM) + drM * drM - dlM * dlM;
      outL[i] = (correctionOnly ? 0 : l) + totWetL * this.wetHeadroom; outR[i] = (correctionOnly ? 0 : r) + totWetR * this.wetHeadroom;
      const shotTgt = render && !this.ref ? framing : 0;
      const framed=render&&(shotTgt<0 || shotTgt>.25);
      this.shotScale += (framed?this.aShot:this.aShotRelease)*(shotTgt-this.shotScale);
      if (motionCtrl) { motionCtrl[0][i] = render && stableFrame ? this.intensity * (Math.abs(this.depthCommon) > Math.abs(this.depthMix) ? this.depthCommon : this.depthMix) : 0; motionCtrl[1][i] = render && !audioOnly && !this.ref && this.musicBed ? 1 : 0; motionCtrl[2][i] = this.voiceGuard; motionCtrl[3][i] = this.visualGain; motionCtrl[4][i] = this.shotScale; }
    }
  }
}

class StereoMotionWorklet extends AudioWorkletProcessor {
  constructor(options) {
    super();
    this.correctionOnly = !!options?.processorOptions?.correctionOnly;
    // 17.8 : anticipation (échantillons). Le bus programme doit être retardé d'autant.
    this.look = Math.max(0, Math.min(4096, options?.processorOptions?.lookahead | 0));
    this.lookL = new Float32Array(this.look + 128); this.lookR = new Float32Array(this.look + 128);
    this.playL = new Float32Array(128); this.playR = new Float32Array(128);
    this.nextReport = 0;
    this.nextMemoryReport = 0;
    this.pendingSceneCut = -1;
    this.reportDetails = false;
    this.backgroundReportFrames = 12*4096;
    this.disposed = false;
    this.meterSamples=this.meterDry=this.meterDelta=this.meterShift=0;
    this.meter={active:false,db:null,shift:0,ratio:0};
    this.outputMeasure = {seconds:0, left:0, right:0, balanced:0};
    this.engine = new StereoMotion(sampleRate);
    if (this.look && this.engine.wetHorizon > 0) {
      const capacity = 128 + Math.min(this.look, this.engine.wetHorizon);
      this.nearL = new Float32Array(capacity);
      this.nearR = new Float32Array(capacity);
    }
    this.visual = null;
    this.frameClock = null;
    this.enabled = false;
    this.audioOnly = false;
    this.recording = false;
    this.lastTraceTime = -Infinity;
    this.traceKey = "";
    this.pairTrace = new Float64Array(3);
    this.visionPort = null;
    this.visionEpoch = 0;
    const handleMessage = (data, fromVisionPort) => {
      if (!data) return;
      if (data.dispose) {
        this.disposed = true;
        if (this.visionPort) {
          try { this.visionPort.onmessage = null; this.visionPort.close(); } catch (e) {}
          this.visionPort = null;
        }
        return;
      }
      if ('visionPort' in data) {
        if (this.visionPort) {
          try { this.visionPort.onmessage = null; this.visionPort.close(); } catch (e) {}
        }
        this.visionPort = data.visionPort || null;
        if (this.visionPort) {
          this.visionPort.onmessage = ({data: vData}) => handleMessage(vData, true);
          if (typeof this.visionPort.start === "function") this.visionPort.start();
        }
        return;
      }
      if (fromVisionPort && Number.isFinite(data.epoch) && data.epoch < this.visionEpoch) return;
      if (!fromVisionPort && Number.isFinite(data.visionEpoch) && data.visionEpoch > this.visionEpoch) {
        this.visionEpoch = data.visionEpoch;
      }
      if (data.reset) this.pendingSceneCut = -1;
      else if (this.enabled && !this.audioOnly && !this.engine.ref && data.sceneCut &&
          Number.isFinite(data.audioTime) && Math.abs(currentTime-data.audioTime)<.22) {
        this.pendingSceneCut=Math.max(currentFrame,Math.round(data.audioTime*sampleRate)+this.look);
      }
      if (data.reset || data.cut) {
        if (data.reset) this.engine.reset();
        else this.engine.cutScene();
        this.meterSamples=this.meterDry=this.meterDelta=this.meterShift=0;
        this.meter={active:false,db:null,shift:0,ratio:0};
        this.visual = null;
        this.frameClock = null;
        this.traceKey = "";
        this.pairTrace.fill(0);
      }
      if ('audioOnly' in data) {
        this.audioOnly = data.audioOnly;
        this.pendingSceneCut = -1;
        this.engine.reset();
        this.traceKey = "";
        this.pairTrace.fill(0);
      }
      if ('enabled' in data) {
        if (data.enabled && !this.enabled) this.nextReport = this.nextMemoryReport = 0;
        this.enabled = data.enabled;
        if(!this.enabled)this.pendingSceneCut=-1;
      }
      if (typeof data.outputProfile === "string" && data.outputProfile !== this.engine.output) {
        this.pendingSceneCut = -1;
        this.engine.reset();
        this.engine.setOutput(data.outputProfile);
        this.traceKey = "";
        this.pairTrace.fill(0);
      }
      if ('calibration' in data) this.engine.relief.calibrate(data.calibration);
      if ('stacked' in data) this.engine.relief.stacked = !!data.stacked;
      if ('reliefStrong' in data) this.engine.relief.strong = !!data.reliefStrong;
      if ('dolbySteer' in data) this.engine.relief.steer = !!data.dolbySteer;
      if ('dolbyFit' in data) this.engine.relief.dolbyFit = !!data.dolbyFit;
      if ('dolbySpace' in data) this.engine.relief.dolbySpace = !!data.dolbySpace;
      if ('headPose' in data) this.engine.relief.headPose(data.headPose);
      if ('upCue' in data) this.engine.relief.setUpCue(data.upCue);
      if ('rearCue' in data) this.engine.relief.setRearCue(data.rearCue);
      if ('heightSound' in data) this.engine.relief.heightSound = !!data.heightSound;
      if ('pathOn' in data) this.engine.pathOn = !!data.pathOn;
      if (data.userTune) { const t = data.userTune, ok = v => Number.isFinite(v) && v > 0 && v < 3;
        this.engine.relief.userGain = ok(t.gain) ? t.gain : 1; this.engine.relief.userBurst = ok(t.burst) ? t.burst : 1; }
      if (Number.isFinite(data.capturePeriod)) this.engine.capturePeriod = data.capturePeriod / 1000;
      if ('visual' in data && Number.isFinite(data.audioTime)) this.engine.noteFrame(data.audioTime);
      if ('dialogueMode' in data && Boolean(data.dialogueMode) !== this.engine.dialogueMode) {
        this.engine.reset();
        this.engine.dialogueMode = Boolean(data.dialogueMode);
        this.visual = null;
        this.traceKey = "";
      }
      if ('reportDetails' in data) {
        this.reportDetails = !!data.reportDetails;
        this.engine.captureDiagnostics = this.recording || this.reportDetails;
        this.nextReport = 0;
      }
      if ('recording' in data) {
        this.nextReport = 0;
        this.recording = !!data.recording;
        this.engine.captureDiagnostics = this.recording || this.reportDetails;
        this.lastTraceTime = -Infinity;
        this.traceKey = "";
        this.pairTrace.fill(0);
          }
      if (Number.isFinite(data.impactSeparation))
        this.engine.impactSeparation = Math.max(0,Math.min(1,data.impactSeparation));
      if (Number.isFinite(data.intensity)) this.engine.intensityTarget = Math.max(0,Math.min(1,data.intensity));
      if ('visual' in data || data.cut || data.reset) this.engine.graphicBed=!!data.graphicBed;
      if ('visual' in data) {
        const stamp = Number.isFinite(data.audioTime) ? data.audioTime : currentTime;
        this.visual = data.visual && {...data.visual, stamp};
        this.frameClock = Number.isFinite(data.mediaTime) ? {t:data.mediaTime, audioTime:stamp,
          rate:data.playbackRate, framing:data.framing || 0, state:data.imageState || "",
          captureWidth:data.captureWidth, capturePeriod:data.capturePeriod} : null;
      }
    };
    this.port.onmessage = ({data}) => handleMessage(data, false);
  }

  traceCorrection(length) {
    const p = this.engine.tracePoint;
    if (p.offset < 0) return null;
    const cue = p.cue === "visuel rapide" ? "visual" : p.cue;
    const key = [cue,p.direction,p.track,p.shot,p.impact?.onsetSample].join("|");
    const audioTime = currentTime + p.offset/sampleRate;
    const began = key !== this.traceKey || audioTime-this.lastTraceTime >= .065;
    this.traceKey = key;
    this.lastTraceTime = audioTime;
    if (!began) return null;

    const at = sample => currentTime + (length-1-this.engine.count+sample)/sampleRate;
    const frame = this.frameClock;
    const t = frame && Math.abs(audioTime-frame.audioTime) < .45 && Number.isFinite(frame.rate)
      ? Math.max(0,frame.t+(audioTime-frame.audioTime)*frame.rate) : null;
    return {audioTime, t, cue:p.cue, direction:p.direction, track:p.track, shot:p.shot,
      impactId:p.impact ? "primary:" + at(p.impact.onsetSample).toFixed(6) : null, attackId:p.impact?.attackId ?? null,
      impactX:p.impact?.x ?? null, renderX:p.impact?.renderX ?? null,
      audioPan:p.impact ? Math.round(1000*(p.impact.onsetPan ?? 0))/1000 : null,
      strength:p.impact?.applied ?? null, output:this.engine.output, predicted:!!p.impact?.predicted,
      learned:p.impact?.learned ? p.impact.chance : null,
      impactSeparation:p.impact ? this.engine.impactSeparation : null,
      onsetAudioTime:p.impact?.onsetSample ? at(p.impact.preciseOnset || p.impact.onsetSample) : null,
      decisionAudioTime:p.impact?.decisionSample ? at(p.impact.decisionSample) : null};
  }

  tracePair(events,length) {
    if (!this.engine.pairZones) return;
    const at = sample => currentTime+(length-1-this.engine.count+sample)/sampleRate;
    for (let index=this.engine.ref ? 1 : 0; index<=2; index++) {
      const impact = this.engine.pairBands[index].impact;
      if (!impact?.firstSample || this.pairTrace[index] === impact.decisionSample) continue;
      this.pairTrace[index] = impact.decisionSample;
      events.push({audioTime:at(impact.firstSample),cue:"impact-dual", direction:impact.direction,track:impact.track,shot:impact.shot,
        impactId:"pair:" + index + ":" + at(impact.onsetSample).toFixed(6),
        impactX:impact.x,renderX:impact.renderX,impactSeparation:this.engine.impactSeparation,
        onsetAudioTime:at(impact.onsetSample),decisionAudioTime:at(impact.decisionSample)});
    }
  }

  process(inputs, outputs) {
    if (this.disposed) return false;
    const output = outputs[0], envelopeControl = outputs[1]?.[0];
    const left = inputs[0]?.[0];
    if (!left || !output[1]) return true;
    const rightNow = inputs[0][1] || left;
    const ctrlOut = outputs[2]?.length >= 5 ? outputs[2] : null; let leftNow = left, right = rightNow, played = left, nearL = null, nearR = null;
    if (this.look) {
      const n = left.length, look = this.look, horizon = this.engine.wetHorizon;
      if (this.lookL.length < look + n) {
        this.lookL = new Float32Array(look + n); this.lookR = new Float32Array(look + n);
      }
      if (this.playL.length !== n) {
        this.playL = new Float32Array(n); this.playR = new Float32Array(n);
      }
      this.lookL.set(left, look); this.lookR.set(rightNow, look);
      if (horizon > 0) {
        const need = n + Math.min(look, horizon);
        if (!this.nearL || this.nearL.length < need) {
          this.nearL = new Float32Array(need); this.nearR = new Float32Array(need);
        }
        for (let i = 0; i < need; i++) {
          this.nearL[i] = this.lookL[i]; this.nearR[i] = this.lookR[i];
        }
        nearL = this.nearL; nearR = this.nearR;
      }
      for (let i = 0; i < n; i++) {
        this.playL[i] = this.lookL[i]; this.playR[i] = this.lookR[i];
      }
      played = this.playL; right = this.playR;
      this.lookL.copyWithin(0, n, n + look); this.lookR.copyWithin(0, n, n + look);
    }
    this.engine.blockTime = currentTime;
    if (!this.enabled && Math.abs(this.engine.envCtrlSmooth) < .001 && this.engine.relief.height < .002 && this.engine.envelopeDuck < .0001 && this.engine.contactFocus < .0001 && this.engine.relief.scale < .001 && Math.abs(this.engine.depthCommon) < .001 && this.engine.height < .002 && this.engine.pairMix < .001 && this.engine.gain < .001 && this.engine.sideGain < .001 && Math.abs(this.engine.visualGain) < .001 && Math.abs(this.engine.dialogueGain) < .001 && Math.abs(this.engine.depthMix) < .001 && this.engine.impactWidth < .001 && Math.abs(this.engine.foleyMix) < .001) { if (!this.correctionOnly) { output[0].set(played); output[1].set(right); } if (ctrlOut) for (let k = 0; k < ctrlOut.length; k++) ctrlOut[k].fill(0); return true; }
    if (ctrlOut?.[5]) {
      ctrlOut[5].fill(0);
      if (this.enabled && !this.audioOnly && !this.engine.ref && this.pendingSceneCut>=0 &&
          this.pendingSceneCut<currentFrame+left.length) {
        if (this.pendingSceneCut >= currentFrame-left.length)
          ctrlOut[5][Math.max(0,this.pendingSceneCut-currentFrame)]=1;
        this.pendingSceneCut=-1;
      }
    }
    const visual = this.visual, lag = this.look / sampleRate;
    this.engine.block(played, right, output[0], output[1], visual, this.enabled, visual ? currentTime - lag - visual.stamp : Infinity, this.correctionOnly, this.enabled && this.audioOnly, this.recording, this.look ? leftNow : null, this.look ? rightNow : null, envelopeControl, nearL, nearR, ctrlOut, this.frameClock);
    this.meterDry += this.engine.mDry; this.meterDelta += this.engine.mDelta; this.meterShift += this.engine.mShift;
    this.meterSamples+=played.length;
    if(this.meterSamples>=sampleRate*.064){
      const ratio=Math.sqrt(this.meterDelta/(this.meterDry+1e-12));
      const db=this.meterDelta>0?10*Math.log10(this.meterDelta/(2*this.meterSamples)):null;
      const active=db!==null && db>=-65 && ratio>=.012;
      this.meter={active,db:db===null?null:Math.round(db),ratio:Math.round(1000*ratio)/1000,
        shift:active?Math.max(-1,Math.min(1,this.meterShift/(this.meterDry+1e-12))):0};
      if (this.enabled) {
        const seconds = this.meterSamples / sampleRate;
        this.outputMeasure.seconds += seconds;
        if (active) {
          const side = this.meter.shift < -.025 ? "left" : this.meter.shift > .025 ? "right" : "balanced";
          this.outputMeasure[side] += seconds;
        }
      }
      this.meterSamples=this.meterDry=this.meterDelta=this.meterShift=0;
    }
    let events;
    if (this.recording) {
      const event = this.traceCorrection(output[0].length);
      events = event ? [event] : [];
      this.tracePair(events,output[0].length);
    }
    const detailed = this.recording || this.reportDetails;
    const fullReport = this.enabled && (events?.length || currentFrame >= this.nextReport);
    if (this.enabled && (fullReport || currentFrame >= this.nextMemoryReport)) {
      this.nextMemoryReport = currentFrame + 4096;
      const zone = this.engine.selectedZone;
      const detectionActive = !!(this.engine.pairZones || Math.abs(this.engine.dialogueGain)>.023 || this.engine.gain>.3 ||
        this.engine.sideGain>.12 || Math.abs(this.engine.visualGain)>.035 || this.engine.impactWidth>.04);
      // Garder les rappels de position des plans à la cadence d'origine, indépendamment de l'affichage.
      if (detectionActive && zone && !zone.recalled && zone.id &&
          Math.abs(zone.x)>.12 && this.engine.cue==="visual") {
        if (this.visionPort) this.visionPort.postMessage({shotMemory:{shot:zone.shot,x:zone.x}});
        else if (!fullReport) this.port.postMessage({shotMemory:{shot:zone.shot,x:zone.x}});
      }
    }
    if (fullReport) {
      this.nextReport = currentFrame + (detailed ? 4096 : this.backgroundReportFrames);
      const primaryImpact = this.engine.lastImpact, pairImpact = this.engine.latestPairImpact;
      const impact = pairImpact && pairImpact.decisionSample >= (primaryImpact?.decisionSample ?? 0) ? pairImpact : primaryImpact;
      this.port.postMessage({
        active:this.enabled && this.meter.active, applied:this.meter, outputMeasure:{...this.outputMeasure},
        path:this.engine.pathMix, musicBed:this.engine.musicBed,
        detectionActive:!!(this.engine.pairZones || Math.abs(this.engine.dialogueGain)>.023 || this.engine.gain>.3 ||
          this.engine.sideGain>.12 || Math.abs(this.engine.visualGain)>.035 || this.engine.impactWidth>.04),
        direction:this.meter.active && Math.abs(this.meter.shift)>.025 ? Math.sign(this.meter.shift) : 0,
        detectedDirection:this.engine.pairZones ? 0 : this.engine.direction,
        zone: this.engine.selectedZone,
        sources: this.engine.pairZones,
        depth: this.engine.intensity*(Math.abs(this.engine.depthCommon) > Math.abs(this.engine.depthMix) ? this.engine.depthCommon : this.engine.depthMix),
        audioTime: currentTime,
        level: this.engine.programmePower,
        reason: this.engine.reason,
        channels: this.engine.channels,
        bands: this.engine.activeBands || 0,
        soundLed: this.engine.soundLed,
        impact: impact ? {direction:impact.direction,gain:impact.gain,offset:impact.offset,x:impact.x,renderX:impact.renderX} : null,
        impactReject: this.engine.impactReject,
        cue: this.engine.dialogueMode ? "dialogue" : Math.abs(this.engine.pathMix)>.015 ? "trajectory" :
          this.engine.pairZones ? "dual" : this.engine.cue,
        detectedCue:this.engine.cue,
        rate: sampleRate,
        output: this.engine.output,
        missCounts: detailed && !this.engine.ref ? {...this.engine.missCounts} : null,
        attacks: detailed ? this.engine.attackEvents.splice(0) : null,
        depthState: this.engine.depthState,
        proximity: Math.round(100*this.engine.proximity)/100,
        relief: this.engine.relief.st ? {n:this.engine.relief.st.n, act:this.engine.relief.st.act, L:this.engine.relief.st.L, R:this.engine.relief.st.R,
          burst:this.engine.relief.st.burst, bEv:this.engine.relief.st.bEv, body:this.engine.relief.st.body, held:this.engine.relief.st.held, snd:this.engine.relief.snd ? Math.round(100 * this.engine.relief.snd.on / Math.max(1, this.engine.relief.snd.n)) : null, rate:this.engine.relief.st.rate,
          strong:!!this.engine.relief.strong, steer:!!this.engine.relief.steer, steerActive:!!(this.engine.relief.steer && this.engine.relief.stacked && this.engine.relief.out && this.engine.relief.out.cross < 0), fit:!!(this.engine.relief.dolbyFit && this.engine.relief.dolbySpace && this.engine.relief.out && this.engine.relief.out.loop), fitOpt:!!this.engine.relief.dolbyFit, stacked:!!this.engine.relief.stacked} : null,
        depthCommon: this.engine.intensity*this.engine.depthCommon,
        pairReject: this.engine.pairReject,
        pairSwaps: this.engine.pairSwaps,
        doubt: Math.round(10*this.engine.doubt)/10,
        caution: this.engine.caution(),
        voiceGuard: Math.round(100*this.engine.voiceGuard)/100,
        height: Math.round(100*this.engine.height)/100,
        doubleAvoided: this.engine.doubleAvoided,
        ...(this.recording ? {frame:this.frameClock, events} : {})
      });
    }
    return true;
  }
}
registerProcessor("stereo-motion", StereoMotionWorklet);

class AuraEnvelopeHeadroom extends AudioWorkletProcessor {
  constructor() { super(); this.disposed = false; this.port.onmessage = e => { if (e.data && e.data.dispose) this.disposed = true; }; const sr = typeof sampleRate === "number" && sampleRate > 0 ? sampleRate : 48000; this.horizon = Math.max(1, Math.round(0.004 * sr)); this.capacity = this.horizon + 8; this.ceiling = Math.pow(10, -1 / 20); this.fastRelease = 1 - Math.exp(-1 / (0.018 * sr)); this.slowRelease = 1 - Math.exp(-1 / (0.065 * sr)); this.sustainThreshold = Math.max(1, Math.round(0.005 * sr)); this.mid = new Float32Array(this.capacity); this.side = new Float32Array(this.capacity); this.extra = new Float32Array(this.capacity); this.pk = new Float32Array(this.capacity); this.index = new Float64Array(this.capacity); this.score = new Float64Array(this.capacity); this.head = this.tail = this.count = 0; this.mix = 1; this.prevInter = 1; this.duckSamples = 0; }
  bound(o, a) { if (!a) return 1; return (Math.max(this.ceiling, Math.abs(o)) - Math.sign(a) * o) / Math.abs(a); }
  pushBound(t, b) { const size = this.capacity, score = b + t / this.horizon; while (this.head !== this.tail) { const last = (this.tail + size - 1) % size; if (this.score[last] < score) break; this.tail = last; } this.index[this.tail] = t; this.score[this.tail] = score; this.tail = (this.tail + 1) % size; }
  process(inputs, outputs) {
    if (this.disposed) return false;
    const out0 = outputs[0]; if (!out0 || out0.length < 2) return true;
    const mid = inputs[0]?.[0], side = inputs[1]?.[0], extra = inputs[2]?.[0], left = out0[0], right = out0[1], size = this.capacity, span = this.horizon, M = this.mid, S = this.side, E = this.extra, P = this.pk;
    for (let i = 0; i < left.length; i++) {
      const current = this.count++, played = current - span, write = current % size;
      const mR = mid?.[i] || 0, sR = side?.[i] || 0, eR = extra?.[i] || 0;
      const m = mR === mR && mR > -1e6 && mR < 1e6 ? mR : 0, s = sR === sR && sR > -1e6 && sR < 1e6 ? sR : 0, e = eR === eR && eR > -1e6 && eR < 1e6 ? eR : 0;
      M[write] = m; S[write] = s; E[write] = e; P[write] = Math.abs(m) + Math.abs(s) + Math.abs(e);
      if (current >= 2) {
        const t = current - 2, tm1 = t >= 1 ? (t - 1) % size : -1, t0 = t % size, tp1 = (t + 1) % size, tp2 = current % size;
        if (P[t0] < 0.70 && P[tp1] < 0.70 && P[tp2] < 0.70 && (tm1 < 0 || P[tm1] < 0.70)) { this.pushBound(t, this.prevInter); this.prevInter = 1; }
        else {
          const m0 = M[t0], s0 = S[t0], e0 = E[t0], m1 = M[tp1], s1 = S[tp1], e1 = E[tp1], m2 = M[tp2], s2 = S[tp2], e2 = E[tp2], mm1 = tm1 >= 0 ? M[tm1] : 0, sm1 = tm1 >= 0 ? S[tm1] : 0, em1 = tm1 >= 0 ? E[tm1] : 0;
          const mQ1 = -0.0546875 * mm1 + 0.8203125 * m0 + 0.2734375 * m1 - 0.0390625 * m2, sQ1 = -0.0546875 * sm1 + 0.8203125 * s0 + 0.2734375 * s1 - 0.0390625 * s2, eQ1 = -0.0546875 * em1 + 0.8203125 * e0 + 0.2734375 * e1 - 0.0390625 * e2;
          const mH = (-mm1 + 9 * m0 + 9 * m1 - m2) * 0.0625, sH = (-sm1 + 9 * s0 + 9 * s1 - s2) * 0.0625, eH = (-em1 + 9 * e0 + 9 * e1 - e2) * 0.0625;
          const mQ3 = -0.0390625 * mm1 + 0.2734375 * m0 + 0.8203125 * m1 - 0.0546875 * m2, sQ3 = -0.0390625 * sm1 + 0.2734375 * s0 + 0.8203125 * s1 - 0.0546875 * s2, eQ3 = -0.0390625 * em1 + 0.2734375 * e0 + 0.8203125 * e1 - 0.0546875 * e2;
          const b0 = Math.min(1, this.bound(m0 + s0, e0), this.bound(m0 - s0, -e0)), bMid = Math.min(1, this.bound(mQ1 + sQ1, eQ1), this.bound(mQ1 - sQ1, -eQ1), this.bound(mH + sH, eH), this.bound(mH - sH, -eH), this.bound(mQ3 + sQ3, eQ3), this.bound(mQ3 - sQ3, -eQ3));
          this.pushBound(t, Math.min(b0, bMid, this.prevInter)); this.prevInter = bMid;
        }
      }
      while (this.head !== this.tail && this.index[this.head] < played) this.head = (this.head + 1) % size;
      if (played < 0) { left[i] = right[i] = 0; continue; }
      const limit = this.head !== this.tail ? Math.max(0, Math.min(1, this.score[this.head] - played / span)) : 1;
      this.duckSamples = limit < 0.88 ? Math.min(this.sustainThreshold * 4, this.duckSamples + 1) : Math.max(0, this.duckSamples - 1);
      const release = this.fastRelease + Math.min(1, this.duckSamples / (this.sustainThreshold * 2)) * (this.slowRelease - this.fastRelease);
      this.mix = Math.min(limit, this.mix + release * (limit - this.mix));
      const read = played % size, width = S[read] + E[read] * this.mix; left[i] = M[read] + width; right[i] = M[read] - width;
    }
    return true;
  }
}
registerProcessor("aura-envelope-headroom", AuraEnvelopeHeadroom);
// traversee-immersion-v66-plus (ADN exact v66 + 4 améliorations mastering : dynamique haute marge, percussions/impacts nets, soupirs intimes, envolées musicales)