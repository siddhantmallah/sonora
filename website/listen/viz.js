/* Radioly visualizer for the web. © 2026 Radioly. All rights reserved.
 *
 * The same three looks as the Android app (Neon Orb, Wireframe, Terrain), drawn on a
 * 2D canvas. Everything moves with the spectrum of what's playing: band levels with a
 * fast attack, falling peaks, low/mid/high energy and kick detection. The only free
 * motion is a slow drift that itself speeds up with the music.
 */

const TAU = Math.PI * 2;
const NEON = [[255, 45, 149], [255, 74, 61], [255, 177, 61], [255, 240, 77], [82, 255, 122], [45, 242, 255], [61, 123, 255], [155, 61, 255]];
const neonRGB = f => {
  const x = (((f % 1) + 1) % 1) * NEON.length, i = Math.floor(x) % NEON.length, t = x - Math.floor(x);
  const a = NEON[i], b = NEON[(i + 1) % NEON.length];
  return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];
};
const rgba = (c, a = 1) => `rgba(${c[0] | 0},${c[1] | 0},${c[2] | 0},${Math.max(0, Math.min(1, a)).toFixed(3)})`;
const neon = (f, a = 1) => rgba(neonRGB(f), a);
const mix = (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t];
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
/** Soft ceiling: grows like x when small, never past room. Keeps loud passages inside the canvas. */
const fit = (x, room) => room <= 0 ? 0 : room * (1 - Math.exp(-Math.max(0, x) / room));
const grid = (r, c) => Array.from({ length: r }, () => new Float32Array(c));

class Engine {
  constructor(n = 64) {
    this.n = n;
    this.level = new Float32Array(n); this.peak = new Float32Array(n); this.prev = new Float32Array(n);
    this.low = 0; this.mid = 0; this.high = 0; this.energy = 0; this.kick = 0; this.drift = 0; this.spin = 0;
    this.fluxAvg = 0; this.sinceKick = 1; this.dt = 1 / 60;
    this.rows = 30; this.cols = 40; this.history = grid(30, 40); this.rowClock = 0; this.rowPhase = 0;
    this.sLat = 20; this.sLon = 36;
    this.sphereV = grid(21, 36); this.sx = grid(21, 36); this.sy = grid(21, 36); this.sz = grid(21, 36);
    this.orbV = grid(5, 48); this.rayV = new Float32Array(100); this.orbCore = 0; this.orbLongest = 0;
    this.focusX = .5; this.span = 1; this.focusY = .5; this.spanY = 1;
  }
  ease(cur, target, up = 22, down = 7) { return cur + (target - cur) * (1 - Math.exp(-this.dt * (target > cur ? up : down))); }
  at(f, from = 0, to = 56) {
    const x = from + clamp(f, 0, 1) * (to - from - 1), i = clamp(Math.floor(x), 0, this.n - 2), t = x - i;
    return this.level[i] * (1 - t) + this.level[i + 1] * t;
  }
  soft(f, from, to, s = .04) { return (this.at(f - s, from, to) + 2 * this.at(f, from, to) + this.at(f + s, from, to)) * .25; }
  step(bands, dt) {
    this.dt = dt;
    const n = this.n, bc = bands.length;
    let flux = 0, lo = 0, mi = 0, hi = 0;
    for (let i = 0; i < n; i++) {
      const v = bands[Math.floor(i * bc / n)], L = this.level;
      L[i] = v > L[i] ? L[i] + (v - L[i]) * (1 - Math.exp(-dt * 45)) : L[i] + (v - L[i]) * (1 - Math.exp(-dt * 12));
      this.peak[i] = L[i] > this.peak[i] ? L[i] : Math.max(L[i], this.peak[i] - dt * .7);
      flux += Math.max(0, L[i] - this.prev[i]); this.prev[i] = L[i];
      if (i < n / 8) lo += L[i]; else if (i < n / 2) mi += L[i]; else hi += L[i];
    }
    this.low = lo / (n / 8); this.mid = mi / (n / 2 - n / 8); this.high = hi / (n - n / 2);
    this.energy += ((this.low * .5 + this.mid * .35 + this.high * .15) - this.energy) * (1 - Math.exp(-dt * 14));
    this.fluxAvg += (flux - this.fluxAvg) * (1 - Math.exp(-dt * 3));
    this.sinceKick += dt;
    this.kick = Math.max(0, this.kick - dt * 4);
    if (flux > this.fluxAvg * 1.55 + .3 && this.sinceKick > .14 && this.low > .15) { this.sinceKick = 0; this.kick = 1; }
    this.drift += dt * (.02 + this.energy * .35);
    this.spin += dt * (.03 + this.energy * .25 + this.kick * .6);
    // Terrain: a new row about 28 times a second, bass in the middle and highs at the edges.
    const ROW = .035;
    this.rowClock += dt;
    if (this.rowClock >= ROW) {
      this.rowClock = Math.min(this.rowClock - ROW, ROW * .5);
      const last = this.history.pop(); this.history.unshift(last);
      for (let c = 0; c < this.cols; c++) {
        const m = Math.abs(c - (this.cols - 1) / 2) / ((this.cols - 1) / 2);
        last[c] = this.level[clamp(Math.floor(m * 52), 0, n - 1)];
      }
    }
    this.rowPhase = clamp(this.rowClock / ROW, 0, 1);
  }
}

/** A smooth closed curve through radius samples around (cx, cy). */
const closedCurve = (ctx, cx, cy, rs, rot) => {
  const n = rs.length;
  const pt = i => { const k = ((i % n) + n) % n, a = k * TAU / n + rot; return [cx + Math.cos(a) * rs[k], cy + Math.sin(a) * rs[k]]; };
  const p0 = pt(0), p1 = pt(1);
  ctx.beginPath();
  ctx.moveTo((p0[0] + p1[0]) / 2, (p0[1] + p1[1]) / 2);
  for (let i = 1; i <= n; i++) { const a = pt(i), b = pt(i + 1); ctx.quadraticCurveTo(a[0], a[1], (a[0] + b[0]) / 2, (a[1] + b[1]) / 2); }
  ctx.closePath();
};

const ORB_BLOBS = [[0, 0, 14], [.92, 10, 30], [.62, 22, 44], [.07, 34, 60], [.5, 4, 24]];
const orbRs = new Float32Array(48);

function drawOrb(ctx, w, h, e, tint) {
  const cx = w * e.focusX, cy = h * e.focusY;
  const m = Math.min(w * e.span, h * e.spanY * .84);
  e.orbCore = e.ease(e.orbCore, .16 + e.low * .02 + e.kick * .015, 30, 8);
  const core = m * e.orbCore, limit = m * .48, room = limit - core;
  // The orb's colour spills softly across the whole view.
  const R = w * .75;
  let g = ctx.createRadialGradient(cx, cy, 0, cx, cy, R);
  g.addColorStop(0, rgba(tint, .16 + e.energy * .14 + e.kick * .06)); g.addColorStop(.5, neon(.88, .05)); g.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  const n = orbRs.length, rs = orbRs, inner = 4;
  for (let b = 0; b < ORB_BLOBS.length; b++) {
    const [hue, from, to] = ORB_BLOBS[b], reach = m * (.08 + b * .02), eased = e.orbV[b];
    for (let i = 0; i < n; i++) {
      const f = i / n, gg = f < .5 ? f * 2 : (1 - f) * 2;
      eased[i] = e.ease(eased[i], e.soft(gg, from, to));
      const v = Math.pow(eased[i], 1.25);
      rs[i] = core + inner + fit(v * reach * 2.6 + e.kick * reach * .25, room - inner);
    }
    closedCurve(ctx, cx, cy, rs, e.spin * (b % 2 === 0 ? 1 : -.7) + b * 1.3);
    const col = b === 4 ? mix(tint, [255, 255, 255], .25) : neonRGB(hue);
    g = ctx.createRadialGradient(cx, cy, 0, cx, cy, limit); g.addColorStop(0, rgba(col, .9)); g.addColorStop(1, rgba(col, .35));
    ctx.globalCompositeOperation = 'lighter'; ctx.globalAlpha = .4; ctx.fillStyle = g; ctx.fill();
    ctx.globalCompositeOperation = 'source-over'; ctx.globalAlpha = .85; ctx.strokeStyle = rgba(col); ctx.lineWidth = 1.2; ctx.stroke();
    ctx.globalAlpha = 1;
  }
  // Light rays whose length follows each band.
  ctx.beginPath();
  let longest = core;
  for (let i = 0; i < 100; i++) {
    const f = i / 100, gg = f < .5 ? f * 2 : (1 - f) * 2;
    e.rayV[i] = e.ease(e.rayV[i], e.soft(gg, 0, 56, .02), 26, 8);
    const a = f * TAU + e.spin * .4, r0 = core * 1.02, r1 = core + fit(m * (.05 + Math.pow(e.rayV[i], 1.1) * .42), room);
    if (r1 > longest) longest = r1;
    ctx.moveTo(cx + Math.cos(a) * r0, cy + Math.sin(a) * r0); ctx.lineTo(cx + Math.cos(a) * r1, cy + Math.sin(a) * r1);
  }
  e.orbLongest = e.orbLongest <= core ? longest : e.ease(e.orbLongest, longest, 18, 5);
  const fade = Math.max(e.orbLongest, core + 1);
  g = ctx.createRadialGradient(cx, cy, 0, cx, cy, fade);
  g.addColorStop(0, 'rgba(255,255,255,.6)'); g.addColorStop(clamp(core / fade, 0, 1), 'rgba(255,255,255,.5)'); g.addColorStop(1, neon(.62, 0));
  ctx.globalCompositeOperation = 'lighter'; ctx.strokeStyle = g; ctx.lineWidth = 1.1; ctx.stroke();
  // Flowing loops that breathe with the mids and highs.
  for (let k = 0; k < 3; k++) {
    for (let i = 0; i < n; i++) {
      const a = i / n * TAU;
      const r = m * (.27 + k * .05) * (1 + .14 * Math.sin(a * (2 + k) + e.drift * (2 + k) + k) + (k === 2 ? e.high : e.mid) * .3 * Math.sin(a * 3 - e.drift * 4));
      rs[i] = core + fit(r - core, room);
    }
    closedCurve(ctx, cx, cy, rs, e.spin * .2 * (k + 1));
    const col = neonRGB(.32 + k * .08);
    if (ctx.createConicGradient) {
      g = ctx.createConicGradient(0, cx, cy);
      g.addColorStop(0, rgba(col)); g.addColorStop(1 / 3, neon(.45 + k * .1)); g.addColorStop(2 / 3, rgba(col, .1)); g.addColorStop(1, rgba(col));
      ctx.strokeStyle = g;
    } else ctx.strokeStyle = rgba(col, .7);
    ctx.lineWidth = 1.4 + e.energy * 1.6; ctx.stroke();
  }
  // The core: dark with a white-hot rim.
  g = ctx.createRadialGradient(cx, cy, 0, cx, cy, core * 1.35);
  g.addColorStop(0, `rgba(255,255,255,${(.55 + e.kick * .4).toFixed(3)})`); g.addColorStop(1, 'rgba(255,255,255,0)');
  ctx.fillStyle = g; ctx.beginPath(); ctx.arc(cx, cy, core * 1.35, 0, TAU); ctx.fill();
  ctx.globalCompositeOperation = 'source-over';
  ctx.fillStyle = '#02030a'; ctx.beginPath(); ctx.arc(cx, cy, core, 0, TAU); ctx.fill();
  g = ctx.createRadialGradient(cx, cy, 0, cx, cy, core); g.addColorStop(0, 'rgba(0,0,0,0)'); g.addColorStop(1, neon(.6, .35));
  ctx.fillStyle = g; ctx.fill();
  ctx.strokeStyle = '#fff'; ctx.lineWidth = 2 + e.kick * 3; ctx.stroke();
  ctx.globalCompositeOperation = 'lighter';
  ctx.strokeStyle = neon(.62, .8); ctx.lineWidth = 2.5; ctx.beginPath(); ctx.arc(cx, cy, core * 1.04, 0, TAU); ctx.stroke();
  ctx.globalCompositeOperation = 'source-over';
}

function drawSphere(ctx, w, h, e) {
  const cx = w * e.focusX, cy = h * e.focusY;
  const R = Math.min(w * e.span, h * e.spanY * .78) * .30;
  const lat = e.sLat, lon = e.sLon, yaw = e.spin * .6, pitch = .42 + Math.sin(e.drift * .7) * .12;
  const cyw = Math.cos(yaw), syw = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch), cam = R * 3.2;
  const X = e.sx, Y = e.sy, Z = e.sz, V = e.sphereV;
  const up = 1 - Math.exp(-e.dt * 22), down = 1 - Math.exp(-e.dt * 7);
  for (let i = 0; i <= lat; i++) {
    const phi = -Math.PI / 2 + Math.PI * i / lat, band = Math.abs(phi) / (Math.PI / 2);
    for (let j = 0; j < lon; j++) {
      const theta = TAU * j / lon, gg = j < lon / 2 ? j * 2 / lon : (lon - j) * 2 / lon;
      const f = band * .7 + gg * .3;
      const target = (e.at(f - .03) + 2 * e.at(f) + e.at(f + .03)) * .25;
      const cur = V[i][j], v = cur + (target - cur) * (target > cur ? up : down);
      V[i][j] = v;
      const r = R * (1 + Math.pow(v, 1.3) * .55 * Math.max(Math.cos(phi), .25) + e.kick * .05);
      const x = r * Math.cos(phi) * Math.cos(theta), y = r * Math.sin(phi), z = r * Math.cos(phi) * Math.sin(theta);
      const x1 = x * cyw + z * syw, z1 = -x * syw + z * cyw;
      const y2 = y * cp - z1 * sp, z2 = y * sp + z1 * cp;
      const k = cam / (cam - z2);
      X[i][j] = cx + x1 * k; Y[i][j] = cy + y2 * k; Z[i][j] = z2;
    }
  }
  let g = ctx.createRadialGradient(cx, cy, 0, cx, cy, R * 2.2);
  g.addColorStop(0, neon(.85 + e.energy * .2, .25 + e.energy * .3)); g.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  const shift = e.drift * .15;
  const across = ctx.createLinearGradient(cx - R * 1.6, 0, cx + R * 1.6, 0);
  const downward = ctx.createLinearGradient(0, cy - R * 1.6, 0, cy + R * 1.6);
  for (let s = 0; s < 9; s++) { across.addColorStop(s / 8, neon(s / 8 + shift)); downward.addColorStop(s / 8, neon(s / 8 * .9 + .05 + shift)); }
  for (let pass = 0; pass < 2; pass++) {
    const front = pass === 1;
    ctx.beginPath();
    for (let j = 0; j < lon; j++) for (let i = 0; i < lat; i++) {
      if (((Z[i][j] + Z[i + 1][j]) >= 0) !== front) continue;
      ctx.moveTo(X[i][j], Y[i][j]); ctx.lineTo(X[i + 1][j], Y[i + 1][j]);
    }
    ctx.globalAlpha = front ? .95 : .22; ctx.strokeStyle = across; ctx.lineWidth = front ? 1.4 : .9; ctx.stroke();
    ctx.beginPath();
    for (let i = 1; i < lat; i++) for (let j = 0; j < lon; j++) {
      const j2 = (j + 1) % lon;
      if (((Z[i][j] + Z[i][j2]) >= 0) !== front) continue;
      ctx.moveTo(X[i][j], Y[i][j]); ctx.lineTo(X[i][j2], Y[i][j2]);
    }
    ctx.globalAlpha = front ? .85 : .2; ctx.strokeStyle = downward; ctx.lineWidth = front ? 1.2 : .8; ctx.stroke();
  }
  ctx.globalAlpha = 1;
}

const TERRAIN = [.62, .88, 0, .15, 0, .88, .62];

function drawTerrain(ctx, w, h, e) {
  const rows = e.rows, cols = e.cols;
  const areaTop = h * (e.focusY - e.spanY / 2), areaH = h * e.spanY;
  const horizon = areaTop + areaH * .30, bottom = areaTop + areaH * .98;
  const cx = w * e.focusX, stageW = w * e.span;
  for (let r = rows - 1; r >= 0; r--) {
    const t = (r + e.rowPhase) / (rows - 1);
    if (t > 1) continue;
    const depth = 1 / (1 + t * 3.2), y0 = horizon + (bottom - horizon) * Math.pow(depth, 1.4);
    const half = stageW * .62 * depth, amp = h * .42 * depth, row = e.history[r];
    const xs = new Float32Array(cols), ys = new Float32Array(cols);
    for (let c = 0; c < cols; c++) { xs[c] = cx - half + 2 * half * c / (cols - 1); ys[c] = y0 - Math.pow(row[c], 1.15) * amp; }
    const base = y0 + 2;
    // Fill underneath so nearer ridges hide the ones behind.
    ctx.beginPath(); ctx.moveTo(xs[0], ys[0]);
    for (let c = 1; c < cols; c++) ctx.lineTo(xs[c], ys[c]);
    ctx.lineTo(cx + half, base); ctx.lineTo(cx - half, base); ctx.closePath();
    // Faraway ridges are faint, so their fill fades with them instead of leaving dark peaks on the horizon.
    const a = (1 - t * .75) * Math.min(t / .03, 1) * clamp((1 - t) / .08, 0, 1);
    const fill = ctx.createLinearGradient(0, y0 - amp, 0, base);
    fill.addColorStop(0, 'rgba(2,3,10,.95)'); fill.addColorStop(.65, 'rgba(2,3,10,.95)'); fill.addColorStop(1, 'rgba(2,3,10,0)');
    ctx.globalAlpha = clamp(a * 1.6, 0, 1); ctx.fillStyle = fill; ctx.fill(); ctx.globalAlpha = 1;
    // The ridge: a smooth curve through the midpoints, fading at both ends.
    ctx.beginPath(); ctx.moveTo(xs[0], ys[0]);
    for (let c = 1; c < cols; c++) {
      if (c === cols - 1) ctx.quadraticCurveTo(xs[c - 1], ys[c - 1], xs[c], ys[c]);
      else { const mx = (xs[c - 1] + xs[c]) / 2, my = (ys[c - 1] + ys[c]) / 2; if (c === 1) ctx.lineTo(mx, my); else ctx.quadraticCurveTo(xs[c - 1], ys[c - 1], mx, my); }
    }
    const line = ctx.createLinearGradient(cx - half, 0, cx + half, 0);
    TERRAIN.forEach((f, i) => line.addColorStop(i / (TERRAIN.length - 1), neon(f, i === 0 || i === TERRAIN.length - 1 ? 0 : 1)));
    ctx.globalCompositeOperation = 'lighter'; ctx.globalAlpha = a;
    ctx.strokeStyle = line; ctx.lineWidth = .8 + (1 - t) * 1.4; ctx.lineJoin = 'round'; ctx.stroke();
    ctx.globalCompositeOperation = 'source-over'; ctx.globalAlpha = 1;
  }
  if (e.kick > 0) {
    const g = ctx.createLinearGradient(0, horizon, 0, areaTop + areaH * 1.15);
    g.addColorStop(0, 'rgba(0,0,0,0)'); g.addColorStop(.5, neon(.92, .18 * e.kick)); g.addColorStop(1, 'rgba(0,0,0,0)');
    ctx.fillStyle = g; ctx.fillRect(0, 0, w, h);
  }
}

export const VIZ_STYLES = [['orb', 'Neon Orb'], ['sphere', 'Wireframe'], ['terrain', 'Terrain']];

export class Viz {
  /** read() returns the current spectrum: 64 bands from bass to treble, each 0..1. */
  constructor(canvas, read) {
    this.c = canvas; this.ctx = canvas.getContext('2d'); this.read = read;
    this.e = new Engine(); this.style = 'orb'; this.tint = [124, 92, 255]; this.focus = null; this.raf = 0; this.maxPx = 2e6;
    let s = 11; this.stars = Array.from({ length: 240 }, () => { s = (s * 1103515245 + 12345) | 0; return ((s >>> 8) & 0xffff) / 65535; });
  }
  resize() {
    const r = this.c.getBoundingClientRect();
    // Keep the canvas to about 2 million pixels (less on a TV stick), so a 4K screen doesn't pay four times over.
    this.dpr = Math.min(devicePixelRatio || 1, 2, Math.sqrt(this.maxPx / Math.max(1, r.width * r.height)));
    this.w = r.width; this.h = r.height;
    this.c.width = Math.round(r.width * this.dpr); this.c.height = Math.round(r.height * this.dpr);
  }
  start() {
    if (this.raf) return;
    this.resize(); this.last = performance.now();
    const loop = t => { this.frame(t); this.raf = requestAnimationFrame(loop); };
    this.raf = requestAnimationFrame(loop);
  }
  stop() { cancelAnimationFrame(this.raf); this.raf = 0; }
  frame(t) {
    const dt = clamp((t - this.last) / 1000, 0, .05); this.last = t;
    if (!dt) return;
    const e = this.e, ctx = this.ctx, w = this.w, h = this.h;
    e.step(this.read(), dt);
    const f = this.focus && this.focus(w, h);
    if (f) { e.focusX = f.x; e.span = f.w; e.focusY = f.y; e.spanY = f.h; }
    ctx.setTransform(1, 0, 0, 1, 0, 0); ctx.clearRect(0, 0, this.c.width, this.c.height);
    ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    const s = this.stars;
    ctx.fillStyle = '#fff';
    for (let i = 0; i < s.length / 3; i++) {
      const tw = .25 + .75 * (.5 + .5 * Math.sin(e.drift * 6 + s[i * 3 + 2] * 40));
      ctx.globalAlpha = (.15 + e.high * .6) * tw;
      ctx.beginPath(); ctx.arc(s[i * 3] * w, s[i * 3 + 1] * h, .6 + s[i * 3 + 2] * 1.1, 0, TAU); ctx.fill();
    }
    ctx.globalAlpha = 1;
    if (this.style === 'sphere') drawSphere(ctx, w, h, e);
    else if (this.style === 'terrain') drawTerrain(ctx, w, h, e);
    else drawOrb(ctx, w, h, e, this.tint);
  }
}
