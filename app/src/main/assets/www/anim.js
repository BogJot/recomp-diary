/* Looping schematic animations of exercise technique.
   A figure is a stick skeleton with fixed bone lengths. A pose gives the hip, the torso angle and where the hand and the foot are;
   elbows and knees are solved (two-bone IK), so limbs keep their length while they move.
   The animation is a list of poses between the start (A) and the end (B), played by SMIL. */

var AN = { torso: 46, neck: 6, head: 10, ua: 26, fa: 24, th: 34, sh: 34, foot: 11, steps: 10, dur: 3.4 };
var AN_FLOOR = 176;

function anIK(a, b, l1, l2, side) {
  var dx = b[0] - a[0], dy = b[1] - a[1], d = Math.sqrt(dx * dx + dy * dy) || 0.01;
  var ux = dx / d, uy = dy / d, max = l1 + l2 - 0.2;
  if (d > max) { d = max; b = [a[0] + ux * d, a[1] + uy * d]; }
  var min = Math.abs(l1 - l2) + 0.5; if (d < min) d = min;
  var x = (l1 * l1 - l2 * l2 + d * d) / (2 * d), h = Math.sqrt(Math.max(0, l1 * l1 - x * x));
  return { j: [a[0] + ux * x - side * uy * h, a[1] + uy * x + side * ux * h], end: b };
}

function anJoints(p) {
  var r = p.tr * Math.PI / 180, c = Math.cos(r), s = Math.sin(r), P = p.P, su = p.su || 0;
  var S = [P[0] + c * AN.torso, P[1] + s * AN.torso - su];
  var N = [P[0] + c * (AN.torso + AN.neck), P[1] + s * (AN.torso + AN.neck) - su * 0.5];
  var H = [N[0] + c * AN.head, N[1] + s * AN.head];
  var arm = anIK(S, p.W, AN.ua, AN.fa, p.eb == null ? 1 : p.eb);
  var leg = anIK(P, p.A, AN.th, AN.sh, p.kb == null ? -1 : p.kb);
  var o = { P: P, S: S, N: N, H: H, E: arm.j, W: arm.end, K: leg.j, A: leg.end };
  o.T = p.T || [leg.end[0] + AN.foot, leg.end[1]];
  if (p.A2) { var l2 = anIK(P, p.A2, AN.th, AN.sh, p.kb2 == null ? -1 : p.kb2); o.K2 = l2.j; o.A2 = l2.end; o.T2 = [l2.end[0] + AN.foot, l2.end[1]]; }
  return o;
}

function anMix(a, b, t) {
  var o = {}, k;
  for (k in a) {
    if (Array.isArray(a[k]) && Array.isArray(b[k])) o[k] = [a[k][0] + (b[k][0] - a[k][0]) * t, a[k][1] + (b[k][1] - a[k][1]) * t];
    else if (typeof a[k] === "number" && typeof b[k] === "number") o[k] = a[k] + (b[k] - a[k]) * t;
    else o[k] = a[k];
  }
  return o;
}

function anSeq(A, B) {
  var n = AN.steps, fr = [], i, t;
  for (i = 0; i < 3; i++) fr.push(anJoints(A));
  for (i = 1; i <= n; i++) { t = i / n; t = t * t * (3 - 2 * t); fr.push(anJoints(anMix(A, B, t))); }
  for (i = 0; i < 3; i++) fr.push(anJoints(B));
  for (i = n - 1; i >= 1; i--) { t = i / n; t = t * t * (3 - 2 * t); fr.push(anJoints(anMix(A, B, t))); }
  return fr;
}

function anNum(x) { return Math.round(x * 10) / 10; }
function anVals(fr, f) { return fr.map(function (j) { return anNum(f(j)); }).join(";"); }
function anAttr(fr, name, f) { return '<animate attributeName="' + name + '" values="' + anVals(fr, f) + '" dur="' + AN.dur + 's" repeatCount="indefinite"/>'; }

// a moving line between two joints (each given as [name, index])
function anLine(fr, a, b, cls) {
  var f0 = fr[0];
  return '<line class="' + cls + '" x1="' + anNum(f0[a][0]) + '" y1="' + anNum(f0[a][1]) + '" x2="' + anNum(f0[b][0]) + '" y2="' + anNum(f0[b][1]) + '">' +
    anAttr(fr, "x1", function (j) { return j[a][0]; }) + anAttr(fr, "y1", function (j) { return j[a][1]; }) +
    anAttr(fr, "x2", function (j) { return j[b][0]; }) + anAttr(fr, "y2", function (j) { return j[b][1]; }) + "</line>";
}
function anDot(fr, a, r, cls, dx, dy) {
  dx = dx || 0; dy = dy || 0;
  return '<circle class="' + cls + '" r="' + r + '" cx="' + anNum(fr[0][a][0] + dx) + '" cy="' + anNum(fr[0][a][1] + dy) + '">' +
    anAttr(fr, "cx", function (j) { return j[a][0] + dx; }) + anAttr(fr, "cy", function (j) { return j[a][1] + dy; }) + "</circle>";
}

/* ---------- patterns ---------- */
// scene: static drawing; hold: what the hand holds; cable: [x, y] anchor of a cable to the hand; plate: platform on the foot
var ST = { P: [100, 110], tr: -90, A: [104, 176], T: null, W: [104, 112] };
function pose(o) { var b = {}, k; for (k in ST) b[k] = ST[k]; for (k in o) b[k] = o[k]; if (!b.T) delete b.T; return b; }
var FLOOR = '<line class="an-eq" x1="10" y1="176" x2="210" y2="176"/>';
var BENCH_LOW = '<line class="an-eq" x1="36" y1="132" x2="150" y2="132"/><line class="an-eq" x1="46" y1="132" x2="46" y2="176"/><line class="an-eq" x1="140" y1="132" x2="140" y2="176"/>';
var SEAT = '<line class="an-eq" x1="76" y1="128" x2="116" y2="128"/><line class="an-eq" x1="84" y1="128" x2="84" y2="176"/><line class="an-eq" x1="108" y1="128" x2="108" y2="176"/>';
var BAR_TOP = '<line class="an-eq" x1="70" y1="10" x2="130" y2="10"/><line class="an-eq" x1="70" y1="10" x2="70" y2="176"/>';

var AN_PAT = {
  curl: { A: pose({ W: [104, 112] }), B: pose({ W: [124, 62] }), scene: FLOOR, hold: "db" },
  pushdown: { A: pose({ W: [126, 68] }), B: pose({ W: [106, 112] }), scene: FLOOR + '<line class="an-eq" x1="120" y1="8" x2="160" y2="8"/>', hold: "bar", cable: [122, 8] },
  "overhead-ext": { A: pose({ W: [84, 56] }), B: pose({ W: [104, 20] }), scene: FLOOR, hold: "db" },
  kickback: { A: pose({ P: [84, 108], tr: -22, A: [90, 174], W: [110, 98] }), B: pose({ P: [84, 108], tr: -22, A: [90, 174], W: [92, 84] }), scene: FLOOR, hold: "db" },
  "bent-row": { A: pose({ P: [84, 108], tr: -25, A: [90, 174], W: [132, 134] }), B: pose({ P: [84, 108], tr: -25, A: [90, 174], W: [108, 104] }), scene: FLOOR, hold: "db" },
  "seated-row": { A: pose({ P: [96, 122], tr: -92, A: [142, 172], W: [146, 74] }), B: pose({ P: [96, 122], tr: -92, A: [142, 172], W: [100, 90] }), scene: FLOOR + SEAT, hold: "handle", cable: [212, 72] },
  pulldown: { A: pose({ P: [96, 124], tr: -100, A: [140, 174], W: [100, 36] }), B: pose({ P: [96, 124], tr: -100, A: [140, 174], W: [112, 88] }), scene: FLOOR + SEAT, hold: "handle", cable: [104, 6] },
  pullup: { A: pose({ P: [100, 108], tr: -90, A: [92, 166], W: [100, 14], kb: -1 }), B: pose({ P: [100, 84], tr: -90, A: [92, 142], W: [100, 14] }), scene: BAR_TOP, hold: "none" },
  dip: { A: pose({ P: [104, 90], tr: -95, A: [84, 142], W: [100, 92] }), B: pose({ P: [110, 116], tr: -95, A: [90, 166], W: [100, 92] }), scene: '<line class="an-eq" x1="80" y1="92" x2="130" y2="92"/><line class="an-eq" x1="88" y1="92" x2="88" y2="176"/>', hold: "none" },
  pushup: { A: pose({ P: [88, 136], tr: -14, A: [32, 172], W: [134, 172], T: [22, 172] }), B: pose({ P: [90, 160], tr: -6, A: [32, 172], W: [134, 172], T: [22, 172] }), scene: FLOOR, hold: "none" },
  squat: { A: pose({ P: [100, 110], A: [104, 174], W: [118, 82] }), B: pose({ P: [72, 144], tr: -62, A: [104, 174], W: [112, 116] }), scene: FLOOR, hold: "db" },
  "leg-press": { A: pose({ P: [92, 134], tr: -135, A: [110, 88], W: [104, 118], kb: -1 }), B: pose({ P: [92, 134], tr: -135, A: [150, 94], W: [104, 118], kb: -1 }), scene: '<line class="an-eq" x1="40" y1="172" x2="86" y2="138"/><line class="an-eq" x1="36" y1="176" x2="200" y2="176"/>', plate: true, hold: "none" },
  lunge: { A: pose({ A: [106, 176], A2: [96, 176], W: [104, 112] }), B: pose({ P: [100, 142], A: [140, 176], A2: [62, 172], W: [104, 148] }), scene: FLOOR, hold: "db" },
  rdl: { A: pose({ A: [100, 175], W: [106, 114] }), B: pose({ P: [80, 108], tr: -24, A: [100, 175], W: [128, 134] }), scene: FLOOR, hold: "db" },
  "hip-thrust": { A: pose({ P: [96, 152], tr: -147, A: [136, 174], W: [96, 140], kb: -1 }), B: pose({ P: [96, 124], tr: 180, A: [136, 174], W: [96, 112], kb: -1 }), scene: '<line class="an-eq" x1="24" y1="136" x2="72" y2="136"/><line class="an-eq" x1="30" y1="136" x2="30" y2="176"/><line class="an-eq" x1="66" y1="136" x2="66" y2="176"/><line class="an-eq" x1="10" y1="176" x2="210" y2="176"/>', hold: "hipdb" },
  calf: { A: pose({ P: [100, 108], A: [106, 172], T: [120, 172], W: [104, 112] }), B: pose({ P: [100, 98], A: [114, 160], T: [122, 172], W: [104, 102] }), scene: FLOOR + '<line class="an-eq" x1="104" y1="172" x2="132" y2="172"/>', hold: "db" },
  crunch: { A: pose({ P: [98, 126], tr: -92, A: [142, 172], W: [104, 74] }), B: pose({ P: [98, 126], tr: -58, A: [142, 172], W: [128, 92] }), scene: FLOOR + SEAT, hold: "none" },
  plank: { A: pose({ P: [92, 151], tr: -8, A: [28, 173], W: [146, 173], T: [20, 173] }), B: pose({ P: [92, 147], tr: -8, A: [28, 173], W: [146, 173], T: [20, 173] }), scene: FLOOR, hold: "none" },
  "dead-bug": { A: pose({ P: [130, 152], tr: 180, A: [164, 118], W: [84, 106], kb: 1 }), B: pose({ P: [130, 152], tr: 180, A: [194, 150], W: [38, 150], kb: 1 }), scene: '<line class="an-eq" x1="10" y1="160" x2="210" y2="160"/>', hold: "none" },
  "knee-raise": { A: pose({ P: [100, 108], tr: -90, A: [94, 168], W: [100, 14] }), B: pose({ P: [100, 108], tr: -90, A: [128, 108], W: [100, 14] }), scene: BAR_TOP, hold: "none" },
  "leg-ext": { A: pose({ P: [92, 126], tr: -95, A: [104, 172], W: [94, 132] }), B: pose({ P: [92, 126], tr: -95, A: [152, 128], W: [94, 132] }), scene: FLOOR + SEAT, hold: "none" },
  "leg-curl": { A: pose({ P: [118, 140], tr: 180, A: [184, 140], W: [74, 140], kb: 1 }), B: pose({ P: [118, 140], tr: 180, A: [128, 90], W: [74, 140], kb: 1 }), scene: '<line class="an-eq" x1="40" y1="150" x2="200" y2="150"/><line class="an-eq" x1="50" y1="150" x2="50" y2="176"/><line class="an-eq" x1="190" y1="150" x2="190" y2="176"/>', hold: "none" },
  shrug: { A: pose({ W: [106, 114] }), B: pose({ su: 9, W: [106, 108] }), scene: FLOOR, hold: "db" },
  "front-raise": { A: pose({ W: [106, 112] }), B: pose({ W: [150, 68] }), scene: FLOOR, hold: "db" },
  "face-pull": { A: pose({ W: [150, 62] }), B: pose({ W: [114, 56], eb: -1 }), scene: FLOOR, hold: "handle", cable: [206, 62] },
  "straight-pd": { A: pose({ P: [92, 110], tr: -80, A: [100, 176], W: [124, 26] }), B: pose({ P: [92, 110], tr: -80, A: [100, 176], W: [100, 106] }), scene: FLOOR + '<line class="an-eq" x1="110" y1="8" x2="160" y2="8"/>', hold: "handle", cable: [128, 8] },
  pullover: { A: pose({ P: [130, 124], tr: 180, A: [160, 174], W: [84, 76], kb: -1 }), B: pose({ P: [130, 124], tr: 180, A: [160, 174], W: [40, 114], kb: -1 }), scene: '<line class="an-eq" x1="36" y1="134" x2="150" y2="134"/><line class="an-eq" x1="46" y1="134" x2="46" y2="176"/><line class="an-eq" x1="140" y1="134" x2="140" y2="176"/><line class="an-eq" x1="10" y1="176" x2="210" y2="176"/>', hold: "db" },
  "wrist-curl": { A: pose({ P: [100, 124], tr: -50, A: [146, 172], W: [172, 114] }), B: pose({ P: [100, 124], tr: -50, A: [146, 172], W: [172, 98] }), scene: FLOOR + SEAT, hold: "db" },
  "cable-kickback": { A: pose({ A: [104, 176], A2: [98, 176], W: [130, 70], tr: -86 }), B: pose({ A: [104, 176], A2: [62, 150], W: [130, 70], tr: -86 }), scene: FLOOR, hold: "none" },
  pallof: { A: pose({ W: [114, 66] }), B: pose({ W: [150, 66] }), scene: FLOOR, hold: "handle", cable: [206, 66] },
  superman: { A: pose({ P: [130, 156], tr: 180, A: [196, 156], W: [38, 156], kb: 1 }), B: pose({ P: [130, 156], tr: 190, A: [196, 140], W: [38, 132], kb: 1 }), scene: '<line class="an-eq" x1="10" y1="166" x2="210" y2="166"/>', hold: "none" },
  "back-ext": { A: pose({ P: [100, 112], tr: 62, A: [44, 148], W: [128, 150], kb: 1 }), B: pose({ P: [100, 112], tr: -30, A: [44, 148], W: [140, 90], kb: 1 }), scene: '<line class="an-eq" x1="36" y1="152" x2="124" y2="112"/><line class="an-eq" x1="10" y1="176" x2="210" y2="176"/>', hold: "none" },
  "press-lying": { A: pose({ P: [140, 101], tr: 180, A: [176, 125], W: [97, 80], kb: -1 }), B: pose({ P: [140, 101], tr: 180, A: [176, 125], W: [94, 44], kb: -1 }), scene: '<line class="an-eq" x1="30" y1="109" x2="156" y2="109"/><line class="an-eq" x1="40" y1="109" x2="40" y2="126"/><line class="an-eq" x1="146" y1="109" x2="146" y2="126"/><line class="an-eq" x1="10" y1="126" x2="210" y2="126"/>', hold: "db", vb: "0 20 220 120" },
  "press-incline": { A: pose({ P: [140, 118], tr: -145, A: [172, 150], W: [112, 100], kb: -1 }), B: pose({ P: [140, 118], tr: -145, A: [172, 150], W: [108, 48], kb: -1 }), scene: '<line class="an-eq" x1="148" y1="124" x2="80" y2="64"/><line class="an-eq" x1="148" y1="124" x2="148" y2="176"/><line class="an-eq" x1="10" y1="176" x2="210" y2="176"/>', hold: "db" },
  "press-seated": { A: pose({ P: [96, 122], tr: -92, A: [142, 172], W: [112, 86] }), B: pose({ P: [96, 122], tr: -92, A: [142, 172], W: [146, 78] }), scene: FLOOR + SEAT + '<line class="an-eq" x1="86" y1="128" x2="86" y2="62"/>', hold: "handle" },
  ohp: { A: pose({ P: [96, 122], tr: -92, A: [142, 172], W: [104, 54] }), B: pose({ P: [96, 122], tr: -92, A: [142, 172], W: [102, 8] }), scene: FLOOR + SEAT + '<line class="an-eq" x1="86" y1="128" x2="86" y2="62"/>', hold: "db" }
};

/* front view (lateral raise, shrug-like moves) and top view (flies) are drawn separately */
var AN_FRONT = { lateral: { a: 6, b: 86 }, abductor: { a: 6, b: 6, legA: 6, legB: 34 } };
var AN_TOP = { fly: { a: 78, b: 10 }, "rear-fly": { a: 10, b: 78 } };

// exercise id -> pattern
var AN_OF = {
  "db-bench": "press-lying", "db-incline": "press-incline", "machine-chest": "press-seated", "incline-machine": "press-seated",
  "pec-deck": "fly", "cable-fly-high": "fly", "cable-fly-low": "fly", "pushup": "pushup", "dip-chest": "dip", "db-fly": "fly", "pullover": "pullover",
  "db-ohp": "ohp", "machine-shoulder": "ohp", "lateral-raise": "lateral", "cable-lateral": "lateral", "rear-delt-machine": "rear-fly", "rear-delt-db": "rear-fly",
  "face-pull": "face-pull", "front-raise": "front-raise", "arnold": "ohp",
  "assisted-pullup": "pullup", "pullup": "pullup", "lat-wide": "pulldown", "lat-close": "pulldown", "tbar-row": "bent-row", "cable-row": "seated-row", "db-row": "bent-row", "straight-arm-pd": "straight-pd",
  "db-shrug": "shrug", "back-ext": "back-ext", "rdl": "rdl", "superman": "superman",
  "db-curl": "curl", "hammer": "curl", "cable-curl": "curl", "incline-curl": "curl", "preacher-machine": "curl",
  "pushdown": "pushdown", "overhead-ext": "overhead-ext", "cable-overhead": "overhead-ext", "dip-tri": "dip", "kickback": "kickback", "close-pushup": "pushup", "machine-triceps": "pushdown",
  "wrist-curl": "wrist-curl", "wrist-ext": "wrist-curl", "dead-hang": "pullup",
  "crunch-machine": "crunch", "cable-crunch": "crunch", "hanging-knee-raise": "knee-raise", "plank": "plank", "side-plank": "plank", "pallof": "pallof", "dead-bug": "dead-bug",
  "hip-thrust": "hip-thrust", "bulgarian": "lunge", "lunge": "lunge", "cable-kickback": "cable-kickback", "abductor": "abductor", "step-up": "lunge",
  "leg-press": "leg-press", "goblet": "squat", "db-squat": "squat", "leg-ext": "leg-ext",
  "leg-curl-lying": "leg-curl", "leg-curl-seated": "leg-curl",
  "standing-calf": "calf", "seated-calf": "calf", "press-calf": "calf"
};

function anHold(kind, fr, w) {
  if (kind === "db") return anDot(fr, "W", 5, "an-w");
  if (kind === "handle") return anDot(fr, "W", 3, "an-w");
  if (kind === "bar") return anLine(fr, "W", "W", "an-w") ; // a point-like bar
  if (kind === "hipdb") return anDot(fr, "P", 6, "an-w", 0, -9);
  return "";
}

function anFront(key) {
  var d = AN_FRONT[key], f = function (deg, side) { var r = deg * Math.PI / 180; return [110 + side * (16 + 50 * Math.sin(r)), 66 + 50 * Math.cos(r)]; };
  var out = '<line class="an-eq" x1="10" y1="176" x2="210" y2="176"/>';
  out += '<circle class="an-b" cx="110" cy="34" r="10" style="fill:none"/>';
  out += '<line class="an-b" x1="110" y1="46" x2="110" y2="62"/><line class="an-b" x1="94" y1="66" x2="126" y2="66"/><line class="an-b" x1="110" y1="62" x2="110" y2="118"/>';
  var legA = d.legA == null ? 6 : d.legA, legB = d.legB == null ? 6 : d.legB;
  function leg(side) {
    var a = [110 + side * (6 + 66 * Math.sin(legA * Math.PI / 180)), 118 + 66 * Math.cos(legA * Math.PI / 180)];
    var b = [110 + side * (6 + 66 * Math.sin(legB * Math.PI / 180)), 118 + 66 * Math.cos(legB * Math.PI / 180)];
    return '<line class="an-b" x1="' + (110 + side * 6) + '" y1="118" x2="' + anNum(a[0]) + '" y2="' + anNum(a[1]) + '"><animate attributeName="x2" values="' + anNum(a[0]) + ';' + anNum(a[0]) + ';' + anNum(b[0]) + ';' + anNum(b[0]) + ';' + anNum(a[0]) + '" dur="' + AN.dur + 's" repeatCount="indefinite" keyTimes="0;.1;.45;.6;1"/>' +
      '<animate attributeName="y2" values="' + anNum(a[1]) + ';' + anNum(a[1]) + ';' + anNum(b[1]) + ';' + anNum(b[1]) + ';' + anNum(a[1]) + '" dur="' + AN.dur + 's" repeatCount="indefinite" keyTimes="0;.1;.45;.6;1"/></line>';
  }
  out += leg(-1) + leg(1);
  [-1, 1].forEach(function (side) {
    var a = f(d.a, side), b = f(d.b, side), x0 = 110 + side * 16;
    var kt = 'keyTimes="0;.1;.45;.6;1"';
    out += '<line class="an-b" x1="' + x0 + '" y1="66" x2="' + anNum(a[0]) + '" y2="' + anNum(a[1]) + '">' +
      '<animate attributeName="x2" values="' + anNum(a[0]) + ';' + anNum(a[0]) + ';' + anNum(b[0]) + ';' + anNum(b[0]) + ';' + anNum(a[0]) + '" dur="' + AN.dur + 's" repeatCount="indefinite" ' + kt + '/>' +
      '<animate attributeName="y2" values="' + anNum(a[1]) + ';' + anNum(a[1]) + ';' + anNum(b[1]) + ';' + anNum(b[1]) + ';' + anNum(a[1]) + '" dur="' + AN.dur + 's" repeatCount="indefinite" ' + kt + '/></line>';
    if (key === "lateral") out += '<circle class="an-w" r="5" cx="' + anNum(a[0]) + '" cy="' + anNum(a[1]) + '">' +
      '<animate attributeName="cx" values="' + anNum(a[0]) + ';' + anNum(a[0]) + ';' + anNum(b[0]) + ';' + anNum(b[0]) + ';' + anNum(a[0]) + '" dur="' + AN.dur + 's" repeatCount="indefinite" ' + kt + '/>' +
      '<animate attributeName="cy" values="' + anNum(a[1]) + ';' + anNum(a[1]) + ';' + anNum(b[1]) + ';' + anNum(b[1]) + ';' + anNum(a[1]) + '" dur="' + AN.dur + 's" repeatCount="indefinite" ' + kt + '/></circle>';
  });
  return out;
}

function anTop(key) {
  var d = AN_TOP[key], kt = 'keyTimes="0;.1;.45;.6;1"';
  var out = '<ellipse class="an-b" cx="110" cy="120" rx="30" ry="12" style="fill:none"/><circle class="an-b" cx="110" cy="146" r="10" style="fill:none"/>';
  [-1, 1].forEach(function (side) {
    var pt = function (deg) { var r = deg * Math.PI / 180; return [110 + side * (30 + 50 * Math.sin(r)), 120 - 50 * Math.cos(r)]; };
    var a = pt(d.a), b = pt(d.b), x0 = 110 + side * 30;
    var xv = anNum(a[0]) + ';' + anNum(a[0]) + ';' + anNum(b[0]) + ';' + anNum(b[0]) + ';' + anNum(a[0]);
    var yv = anNum(a[1]) + ';' + anNum(a[1]) + ';' + anNum(b[1]) + ';' + anNum(b[1]) + ';' + anNum(a[1]);
    var an = function (n, v) { return '<animate attributeName="' + n + '" values="' + v + '" dur="' + AN.dur + 's" repeatCount="indefinite" ' + kt + '/>'; };
    out += '<line class="an-b" x1="' + x0 + '" y1="120" x2="' + anNum(a[0]) + '" y2="' + anNum(a[1]) + '">' + an("x2", xv) + an("y2", yv) + '</line>' +
      '<circle class="an-w" r="4.5" cx="' + anNum(a[0]) + '" cy="' + anNum(a[1]) + '">' + an("cx", xv) + an("cy", yv) + '</circle>';
  });
  return out + '<text x="110" y="172" text-anchor="middle" class="an-note">вид сверху</text>';
}

function anSvg(exId) {
  var key = AN_OF[exId]; if (!key) return "";
  var body;
  if (AN_FRONT[key]) body = anFront(key);
  else if (AN_TOP[key]) body = anTop(key);
  else {
    var pat = AN_PAT[key], fr = anSeq(pat.A, pat.B);
    body = pat.scene;
    if (pat.cable) body += anLine(fr.map(function (j) { var o = {}; for (var k in j) o[k] = j[k]; o.C = pat.cable; return o; }), "C", "W", "an-eq");
    if (pat.plate) body += anLine(fr.map(function (j) { var o = {}; for (var k in j) o[k] = j[k]; o.U = [j.A[0] + 3, j.A[1] - 14]; o.V = [j.A[0] + 3, j.A[1] + 14]; return o; }), "U", "V", "an-w2");
    if (pat.A.A2) body += anLine(fr, "P", "K2", "an-b2") + anLine(fr, "K2", "A2", "an-b2") + anLine(fr, "A2", "T2", "an-b2");
    body += anLine(fr, "P", "K", "an-b") + anLine(fr, "K", "A", "an-b") + anLine(fr, "A", "T", "an-b");
    body += anLine(fr, "P", "N", "an-b") + anLine(fr, "S", "E", "an-b") + anLine(fr, "E", "W", "an-b");
    body += anDot(fr, "H", AN.head - 1, "an-h");
    body += anHold(pat.hold, fr);
  }
  return '<svg class="an" viewBox="' + ((AN_PAT[key] && AN_PAT[key].vb) || "0 0 220 190") + '" role="img" aria-label="Схема движения">' + body + "</svg>";
}
