// Radioly site: real phones, a piece of the app made of liquid (WebGL), a visualizer, word-by-word lyrics, a crossfade, a Recap story and live feature cards.
(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const dpr = () => Math.min(devicePixelRatio || 1, 2);
  const hex = h => [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16) / 255);

  // Reveal on scroll
  const io = new IntersectionObserver(es => es.forEach(e => { if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); } }), { threshold: 0.15 });
  document.querySelectorAll('.reveal').forEach(el => io.observe(el));

  // Pause animations for things that are off screen
  const visible = new WeakMap();
  const vo = new IntersectionObserver(es => es.forEach(e => visible.set(e.target, e.isIntersecting)));
  const watch = el => { if (el) { visible.set(el, false); vo.observe(el); } return el; };
  const onScreen = el => visible.get(el) && !document.hidden;

  // ---------- Phones: a status bar drawn over the screenshot, like the real thing ----------
  const bar = `<span>13:52</span><i class="cam"></i><span class="ico">` +
    `<svg viewBox="0 0 18 12" fill="currentColor"><rect x="0" y="8" width="3" height="4" rx="1"/><rect x="5" y="5.5" width="3" height="6.5" rx="1"/><rect x="10" y="3" width="3" height="9" rx="1"/><rect x="15" y="0" width="3" height="12" rx="1"/></svg>` +
    `<svg viewBox="0 0 16 12" fill="currentColor"><path d="M8 12 .4 3.6a11 11 0 0 1 15.2 0z"/></svg>` +
    `<svg viewBox="0 0 27 12"><rect x=".75" y=".75" width="22" height="10.5" rx="3.2" fill="none" stroke="currentColor" stroke-width="1.5" opacity=".45"/><rect x="2.6" y="2.6" width="14.5" height="6.8" rx="1.8" fill="currentColor"/><rect x="24.2" y="4" width="2.2" height="4" rx="1" fill="currentColor" opacity=".45"/></svg></span>`;
  document.querySelectorAll('.phone .screen').forEach(s => {
    const b = document.createElement('div');
    b.className = 'sbar'; b.setAttribute('aria-hidden', 'true'); b.innerHTML = bar;
    s.appendChild(b);
  });

  // ---------- Fluid: a piece of Radioly made of liquid (cards, a play button, the tab bar's highlight) ----------
  // Every piece is two rounded boxes, a head that follows your finger and a tail that lags behind, joined with a
  // smooth union so a dragged piece stretches, and pieces that meet melt together. Drawn in WebGL with a bevel,
  // light and a soft shadow.
  const pg = document.getElementById('playground');
  const cv = document.getElementById('liquid');
  const ui = document.getElementById('lqUi');
  if (pg && cv && ui) {
    watch(pg);
    const N = 14;
    const icon = {
      heart: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 21s-7.5-4.6-9.6-9.2C.9 8.3 3 4.5 6.7 4.5c2.1 0 3.6 1.1 5.3 3 1.7-1.9 3.2-3 5.3-3 3.7 0 5.8 3.8 4.3 7.3C19.5 16.4 12 21 12 21z"/></svg>',
      radio: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4.9 19.1a10 10 0 0 1 0-14.2M7.8 16.2a6 6 0 0 1 0-8.4M16.2 7.8a6 6 0 0 1 0 8.4M19.1 4.9a10 10 0 0 1 0 14.2"/><circle cx="12" cy="12" r="2"/></svg>',
      replay: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M3 12a9 9 0 1 0 3-6.7L3 8"/><path d="M3 3v5h5"/></svg>',
      plus: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>',
      play: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M8 5.5v13a1 1 0 0 0 1.5.9l10.4-6.5a1 1 0 0 0 0-1.8L9.5 4.6A1 1 0 0 0 8 5.5z"/></svg>',
      home: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"/></svg>',
      search: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg>',
      library: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M5 4v16M10 4v16M15 5l4 15"/></svg>',
      down: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M12 5v14M6 13l6 6 6-6"/></svg>',
    };
    const el = (cls, html) => { const d = document.createElement('div'); d.className = cls; d.innerHTML = html; ui.appendChild(d); return d; };
    const title = el('lq-title', 'Library');
    const pullHint = el('lq-pull', `${icon.down}Pull down`);
    const cardSpec = [
      ['heart', 'Liked songs', '212 songs', '#ff5c85', '#e01b52'],
      ['radio', 'Radio', 'Live, near and far', '#34d6b4', '#0f8f7a'],
      ['replay', 'Your Replay', 'Your year so far', '#9273ff', '#5634ea'],
      ['plus', 'New playlist', 'Make your own mix', '#ffad5c', '#f06a2c'],
    ];
    const mini = el('lq-mini', '<i class="cv cv1"></i><span><b>Glass Harbour</b><small>Mira Vale</small></span>');
    const playIcon = el('lq-play', icon.play);
    const tabs = [['home', 'Home'], ['search', 'Search'], ['library', 'Library']].map(([k, n]) => el('lq-tab', `${icon[k]}<span>${n}</span>`));

    const body = (ca, cb, rad) => ({ ca: hex(ca), cb: hex(cb), rad, hw: 0, hh: 0, hx: 0, hy: 0, k: 10,
      head: { x: 0, y: 0, vx: 0, vy: 0 }, tail: { x: 0, y: 0, vx: 0, vy: 0 }, placed: false });
    const cards = cardSpec.map(([ic, name, sub, ca, cb]) => Object.assign(body(ca, cb, 22), { dom: el('lq-card', `${icon[ic]}<span><b>${name}</b><small>${sub}</small></span>`) }));
    const play = body('#f6f6f9', '#d9d9e2', 99);
    const pill = Object.assign(body('#ffd257', '#f2a93b', 99), { tab: 2 });
    const drop = { state: 'idle', x: 0, pull: 0, lip: { hw: 0, hh: 0, y: 0 }, ball: { y: 0, r: 0, vy: 0 } };
    const all = [...cards, play, pill];

    let W = 0, H = 0, D = 1, L = {};
    const layout = () => {
      const pad = 18;
      const tabH = 62, tabTop = H - pad - tabH;
      const miniH = 56, miniTop = tabTop - 10 - miniH;
      const cw = (W - pad * 2 - 12) / 2;
      const top = 62;
      const ch = Math.max(56, Math.min(104, (miniTop - 18 - top - 12) / 2));
      L = { pad, tabTop, tabH, miniTop, miniH, cw, ch, top };
      cards.forEach((c, i) => {
        c.hw = cw / 2; c.hh = ch / 2;
        c.hx = pad + (i % 2) * (cw + 12) + cw / 2; c.hy = top + Math.floor(i / 2) * (ch + 12) + ch / 2;
        c.dom.style.width = `${cw}px`; c.dom.style.height = `${ch}px`;
      });
      play.hw = play.hh = 27; play.hx = W - pad - 28; play.hy = miniTop + miniH / 2;
      const tw = (W - pad * 2) / 3;
      L.tw = tw;
      pill.hw = tw / 2 - 7; pill.hh = tabH / 2 - 7; pill.hy = tabTop + tabH / 2;
      pill.hx = pad + tw * pill.tab + tw / 2;
      all.forEach(b => { if (!b.placed) { b.placed = true; b.head.x = b.tail.x = b.hx; b.head.y = b.tail.y = b.hy; } });
      title.style.transform = `translate(${pad + 4}px, 20px)`;
      pullHint.style.transform = `translate(${W - pad - 86}px, 24px)`;
      mini.style.transform = `translate(${pad + 10}px, ${miniTop + 9}px)`;
      tabs.forEach((t, i) => { t.style.width = `${tw}px`; t.style.transform = `translate(${pad + tw * i}px, ${tabTop + 13}px)`; });
    };
    const fit = () => {
      D = dpr(); W = pg.clientWidth; H = pg.clientHeight;
      cv.width = Math.round(W * D); cv.height = Math.round(H * D);
      layout();
      if (prog) gl.viewport(0, 0, cv.width, cv.height);
    };

    // ---- WebGL
    const gl = cv.getContext('webgl', { antialias: false, alpha: false });
    let prog = null, U = {};
    if (gl) {
      const vs = 'attribute vec2 a; void main(){ gl_Position = vec4(a, 0.0, 1.0); }';
      const fs = `precision highp float;
uniform vec2 uRes; uniform float uD;
uniform vec4 uG[${N}]; uniform vec4 uP[${N}]; uniform vec3 uCa[${N}]; uniform vec3 uCb[${N}];
uniform vec4 uS0; uniform vec4 uS1;
float box(vec2 p, vec4 g, float r) { vec2 q = abs(p - g.xy) - g.zw + r; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r; }
float field(vec2 p) {
  float d = 1e5;
  for (int i = 0; i < ${N}; i++) {
    if (uP[i].z <= 0.0) continue;
    float di = box(p, uG[i], min(uP[i].x, min(uG[i].z, uG[i].w))); float k = uP[i].y;
    float h = clamp(0.5 + 0.5 * (di - d) / k, 0.0, 1.0);
    d = mix(di, d, h) - k * h * (1.0 - h);
  }
  return d;
}
float fieldC(vec2 p, out vec3 col) {
  float d = 1e5; col = vec3(0.0);
  for (int i = 0; i < ${N}; i++) {
    if (uP[i].z <= 0.0) continue;
    float di = box(p, uG[i], min(uP[i].x, min(uG[i].z, uG[i].w))); float k = uP[i].y;
    vec3 ci = mix(uCa[i], uCb[i], clamp((p.x - uG[i].x + uG[i].z) / (2.0 * uG[i].z), 0.0, 1.0) * 0.6 + clamp((uG[i].y + uG[i].w - p.y) / (2.0 * uG[i].w), 0.0, 1.0) * 0.4);
    float h = clamp(0.5 + 0.5 * (di - d) / k, 0.0, 1.0);
    // Later pieces sit in front: their own colour inside them, blending only across the neck.
    col = mix(col, ci, clamp(1.0 - di / k, 0.0, 1.0));
    d = mix(di, d, h) - k * h * (1.0 - h);
  }
  return d;
}
void main() {
  vec2 p = gl_FragCoord.xy;
  vec2 uv = p / uRes;
  vec3 bg = mix(vec3(0.04, 0.04, 0.06), vec3(0.075, 0.07, 0.105), uv.y);
  // Glass: the mini player and the tab bar
  float g0 = box(p, uS0, 20.0 * uD), g1 = box(p, uS1, 31.0 * uD);
  float gd = min(g0, g1);
  float ga = clamp(0.5 - gd, 0.0, 1.0);
  vec3 glass = vec3(0.11, 0.11, 0.155) + vec3(0.05) * (1.0 - smoothstep(-1.5 * uD, 0.0, gd));
  bg = mix(bg, glass, ga);
  // Liquid shadow, a little below
  float sh = field(p + vec2(0.0, 8.0 * uD));
  bg *= 1.0 - 0.5 * (1.0 - smoothstep(-8.0 * uD, 20.0 * uD, sh));
  vec3 col; float d = fieldC(p, col);
  float a = clamp(0.5 - d, 0.0, 1.0);
  if (a <= 0.0) { gl_FragColor = vec4(bg, 1.0); return; }
  vec2 gr = vec2(field(p + vec2(1.0, 0.0)) - d, field(p + vec2(0.0, 1.0)) - d);
  float B = 9.0 * uD;
  float t = clamp(-d / B, 0.0, 1.0);
  float slope = (1.0 - t) / sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.03));
  vec3 n = normalize(vec3(gr * slope, 1.0));
  vec3 Ld = normalize(vec3(-0.3, 0.6, 0.75));
  vec3 c = col * (0.84 + 0.26 * max(dot(n, Ld), 0.0));
  vec3 Hh = normalize(Ld + vec3(0.0, 0.0, 1.0));
  c += vec3(1.0) * pow(max(dot(n, Hh), 0.0), 70.0) * 0.5;
  c += vec3(1.0) * 0.12 * (1.0 - n.z) * max(n.y, 0.0);
  c *= 1.0 - 0.35 * (1.0 - n.z) * max(-n.y, 0.0);
  gl_FragColor = vec4(mix(bg, c, a), 1.0);
}`;
      const sh = (type, src) => { const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s)); return s; };
      try {
        prog = gl.createProgram();
        gl.attachShader(prog, sh(gl.VERTEX_SHADER, vs));
        gl.attachShader(prog, sh(gl.FRAGMENT_SHADER, fs));
        gl.linkProgram(prog);
        if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(prog));
        gl.useProgram(prog);
        gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
        gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
        const loc = gl.getAttribLocation(prog, 'a');
        gl.enableVertexAttribArray(loc);
        gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
        ['uRes', 'uD', 'uG', 'uP', 'uCa', 'uCb', 'uS0', 'uS1'].forEach(n => { U[n] = gl.getUniformLocation(prog, n); });
      } catch (e) { prog = null; console.warn('Liquid playground: no WebGL', e); }
    }
    const ctx2 = prog ? null : cv.getContext('2d');
    fit(); addEventListener('resize', fit);

    // ---- Touch
    let grab = null, offX = 0, offY = 0, fx = 0, fy = 0, downAt = null, touched = false;
    const pos = e => { const r = pg.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; };
    const inBox = (b, x, y, m = 0) => Math.abs(x - b.head.x) < b.hw + m && Math.abs(y - b.head.y) < b.hh + m;
    pg.addEventListener('pointerdown', e => {
      const [x, y] = pos(e);
      touched = true; downAt = [x, y]; fx = x; fy = y;
      if (inBox(play, x, y, 6)) grab = play;
      else if (inBox(pill, x, y, 4)) grab = pill;
      else grab = cards.find(c => inBox(c, x, y)) || null;
      if (grab) { offX = x - grab.head.x; offY = y - grab.head.y; }
      else if (y < 58 && drop.state === 'idle') { drop.state = 'pull'; drop.x = x; drop.y0 = y; drop.pull = 0; }
      pg.setPointerCapture(e.pointerId);
    });
    pg.addEventListener('pointermove', e => {
      [fx, fy] = pos(e);
      if (drop.state === 'pull') {
        drop.x += (fx - drop.x) * 0.3;
        drop.pull = Math.max(0, fy - drop.y0);
        if (drop.pull > 130) { drop.state = 'fall'; drop.ball.vy = 3; }
      }
    });
    const release = () => {
      if (grab === pill) pill.tab = Math.max(0, Math.min(2, Math.floor((fx - offX - L.pad) / L.tw)));
      // A tap on the tab bar moves the highlight there.
      if (!grab && downAt && Math.hypot(fx - downAt[0], fy - downAt[1]) < 8 && fy > L.tabTop && fy < L.tabTop + L.tabH) {
        pill.tab = Math.max(0, Math.min(2, Math.floor((fx - L.pad) / L.tw)));
      }
      if (drop.state === 'pull') drop.state = 'back';
      grab = null; downAt = null;
      pill.hx = L.pad + L.tw * pill.tab + L.tw / 2;
    };
    pg.addEventListener('pointerup', release); pg.addEventListener('pointercancel', release);

    // Until someone touches it, the highlight hops along the tab bar now and then.
    let demoAt = 0;
    const spring = (o, tx, ty, k, damp, dt) => {
      const dm = Math.pow(damp, dt);
      o.vx = (o.vx + (tx - o.x) * k * dt) * dm; o.vy = (o.vy + (ty - o.y) * k * dt) * dm;
      o.x += o.vx * dt; o.y += o.vy * dt;
    };
    const G = new Float32Array(N * 4), P = new Float32Array(N * 4), CA = new Float32Array(N * 3), CB = new Float32Array(N * 3);
    let last = performance.now();
    const frame = t => {
      const dt = Math.min(40, t - last) / 16.67; last = t;
      if (onScreen(pg)) {
        if (!touched && !reduce) {
          if (!demoAt) demoAt = t + 1800;
          if (t > demoAt) { pill.tab = (pill.tab + 2) % 3; pill.hx = L.pad + L.tw * pill.tab + L.tw / 2; demoAt = t + 2600; }
        }
        all.forEach(b => {
          if (b === grab) {
            let tx = fx - offX, ty = fy - offY;
            if (b === pill) { tx = Math.max(L.pad + pill.hw, Math.min(W - L.pad - pill.hw, tx)); ty = Math.max(pill.hy - 70, Math.min(pill.hy, ty)); }
            spring(b.head, tx, ty, 0.4, 0.55, dt);
          } else spring(b.head, b.hx, b.hy, b === pill ? 0.2 : 0.13, 0.7, dt);
          spring(b.tail, b.head.x, b.head.y, b === pill ? 0.06 : 0.085, 0.74, dt);
          b.k += ((b === grab ? 30 : 5) - b.k) * (1 - Math.pow(0.93, dt));
        });
        // The drop you pull from the top: it gathers, stretches on a neck, lets go and falls into what's below.
        const lip = drop.lip, ball = drop.ball;
        if (drop.state === 'pull') {
          const p = Math.min(drop.pull, 130);
          lip.hw = 16 + p * 0.22; lip.hh = 16; lip.y = -9;
          ball.r = 5 + p * 0.1; ball.y = Math.max(-6, Math.min(p * 0.45 - 6, L.top - ball.r - 8));
        } else if (drop.state === 'back') {
          ball.y += (-12 - ball.y) * 0.2 * dt; ball.r *= Math.pow(0.9, dt); lip.hw *= Math.pow(0.88, dt);
          if (ball.r < 1) drop.state = 'idle';
        } else if (drop.state === 'fall') {
          ball.vy += 0.45 * dt; ball.y += ball.vy * dt;
          lip.hh -= 0.8 * dt; lip.hw *= Math.pow(0.95, dt);
          if (ball.y > L.top - 4) ball.r -= 1.3 * dt; // soaks into whatever it lands on
          if (ball.r <= 0 || ball.y > H) drop.state = 'idle';
        }

        // Pack the shapes; whatever you hold goes last so it melts into the others.
        let k = 0;
        const put = (x, y, hw, hh, r, kk, ca, cb) => {
          G.set([x * D, (H - y) * D, Math.max(0.5, hw) * D, Math.max(0.5, hh) * D], k * 4);
          P.set([r * D, kk * D, 1, 0], k * 4); CA.set(ca, k * 3); CB.set(cb, k * 3); k++;
        };
        const putBody = b => {
          const s = Math.hypot(b.head.x - b.tail.x, b.head.y - b.tail.y);
          const shrink = Math.max(0.8, 1 - s / (Math.max(b.hw, b.hh) * 7));
          put(b.tail.x, b.tail.y, b.hw * shrink, b.hh * shrink, b.rad, b.k, b.ca, b.cb);
          put(b.head.x, b.head.y, b.hw * shrink, b.hh * shrink, b.rad, b.k, b.ca, b.cb);
        };
        // The drop goes first: its lip and ball melt into each other, but only barely into the cards.
        if (drop.state !== 'idle') {
          if (ball.r > 0.5) put(drop.x, ball.y, ball.r, ball.r, 99, 1, pill.ca, pill.cb);
          if (lip.hh > 0) put(drop.x, lip.y, lip.hw, lip.hh, 16, drop.state === 'pull' ? 34 : 20, pill.ca, pill.cb);
        }
        all.filter(b => b !== grab).forEach(putBody);
        if (grab) putBody(grab);
        while (k < N) { P[k * 4 + 2] = 0; k++; }

        if (prog) {
          gl.uniform2f(U.uRes, cv.width, cv.height); gl.uniform1f(U.uD, D);
          gl.uniform4fv(U.uG, G); gl.uniform4fv(U.uP, P); gl.uniform3fv(U.uCa, CA); gl.uniform3fv(U.uCb, CB);
          const miniW = W - L.pad * 2 - 70;
          gl.uniform4f(U.uS0, (L.pad + miniW / 2) * D, (H - L.miniTop - L.miniH / 2) * D, miniW / 2 * D, L.miniH / 2 * D);
          gl.uniform4f(U.uS1, W / 2 * D, (H - L.tabTop - L.tabH / 2) * D, (W / 2 - L.pad) * D, L.tabH / 2 * D);
          gl.drawArrays(gl.TRIANGLES, 0, 3);
        } else if (ctx2) { // No WebGL: the same pieces, flat
          ctx2.setTransform(D, 0, 0, D, 0, 0);
          ctx2.fillStyle = '#0d0d14'; ctx2.fillRect(0, 0, W, H);
          ctx2.fillStyle = '#1c1c27';
          ctx2.beginPath(); ctx2.roundRect(L.pad, L.miniTop, W - L.pad * 2 - 70, L.miniH, 20); ctx2.roundRect(L.pad, L.tabTop, W - L.pad * 2, L.tabH, 31); ctx2.fill();
          all.forEach(b => {
            const [r, g, bl] = b.ca.map(v => Math.round(v * 255));
            ctx2.fillStyle = `rgb(${r},${g},${bl})`;
            ctx2.beginPath(); ctx2.roundRect(b.head.x - b.hw, b.head.y - b.hh, b.hw * 2, b.hh * 2, Math.min(b.rad, b.hw, b.hh)); ctx2.fill();
          });
        }

        // Words and icons ride on their pieces.
        cards.forEach(c => {
          c.dom.style.transform = `translate(${c.head.x - c.hw}px, ${c.head.y - c.hh}px)`;
          c.dom.style.zIndex = c === grab ? '2' : '';
          // Words under a card you've dragged over them step back, so the two labels don't pile up.
          const over = grab && grab !== c && cards.includes(grab) && Math.abs(grab.head.x - c.head.x) < c.hw * 1.4 && Math.abs(grab.head.y - c.head.y) < c.hh * 1.4;
          c.dom.style.opacity = over ? '0.15' : '';
        });
        playIcon.style.transform = `translate(${play.head.x - 10}px, ${play.head.y - 10}px)`;
        const under = Math.floor((pill.head.x - L.pad) / L.tw);
        tabs.forEach((tb, i) => tb.classList.toggle('on', i === under && Math.abs(pill.head.y - pill.hy) < 20));
      }
      requestAnimationFrame(frame);
    };
    requestAnimationFrame(frame);
  }

  // ---------- Visualizer: a fake but musical signal (kick, snare, a melody) ----------
  const viz = watch(document.getElementById('viz'));
  let mode = 'orb';
  document.querySelectorAll('#vizChips .chip').forEach(b => b.addEventListener('click', () => {
    mode = b.dataset.mode;
    document.querySelectorAll('#vizChips .chip').forEach(o => o.setAttribute('aria-pressed', String(o === b)));
  }));
  const signal = t => { // 0..1 levels for 48 bands at time t (ms)
    const beat = (t / 500) % 1, kick = Math.exp(-beat * 7), snare = Math.exp(-(((t / 500) + 0.5) % 2) * 5);
    const out = [];
    for (let i = 0; i < 48; i++) {
      const f = i / 47;
      const low = kick * Math.exp(-f * 9);
      const mid = 0.35 * (0.5 + 0.5 * Math.sin(t / 260 + i * 0.7)) * Math.exp(-Math.abs(f - 0.4) * 5);
      const hi = snare * 0.5 * f * (0.6 + 0.4 * Math.sin(t / 50 + i * 3));
      out.push(Math.min(1, low + mid + hi + 0.04));
    }
    return { bands: out, kick };
  };

  // ---------- Listening: the visualizer follows a song from another tab, or the microphone ----------
  // The sound only goes into an AnalyserNode in this page. It isn't played back, recorded or sent.
  let live = null;
  const tabBtn = document.getElementById('listenTab'), micBtn = document.getElementById('listenMic');
  const note = document.getElementById('listenNote'), vizLabel = document.getElementById('vizLabel'), vizStop = document.getElementById('vizStop');
  const md = navigator.mediaDevices;
  const quietNote = note ? note.textContent : '';
  const say = (msg, warn) => { if (!note) return; note.textContent = msg || quietNote; note.classList.toggle('warn', !!warn); };
  const stopListening = msg => {
    if (live) { live.stream.getTracks().forEach(tr => tr.stop()); live.ac.close().catch(() => {}); live = null; }
    if (vizLabel) { vizLabel.textContent = '◖◗ Opus · 48 kHz · 160 kbps'; vizLabel.classList.remove('on'); }
    if (vizStop) vizStop.hidden = true;
    [tabBtn, micBtn].forEach(b => b && b.setAttribute('aria-pressed', 'false'));
    say(msg, !!msg);
  };
  const startListening = async kind => {
    stopListening();
    let stream;
    try {
      if (kind === 'tab') {
        // Stay on this page after picking the tab, so you can watch it move.
        let controller;
        if (window.CaptureController) {
          controller = new CaptureController();
          try { controller.setFocusBehavior('no-focus-change'); } catch {}
        }
        stream = await md.getDisplayMedia({
          ...(controller ? { controller } : {}),
          video: { displaySurface: 'browser' },
          audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false, suppressLocalAudioPlayback: false },
          systemAudio: 'include', selfBrowserSurface: 'exclude', surfaceSwitching: 'include', preferCurrentTab: false,
        });
      } else {
        stream = await md.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false } });
      }
    } catch (e) {
      console.warn('Visualizer could not listen:', e && e.name, e && e.message);
      if (e && (e.name === 'NotAllowedError' || e.name === 'AbortError')) return say(kind === 'tab' ? 'No tab was shared, so the demo keeps playing.' : 'The microphone wasn’t allowed, so the demo keeps playing.', true);
      return say(kind === 'tab' ? 'The tab’s sound couldn’t be started. Try again, or use the microphone.' : 'The microphone couldn’t be started.', true);
    }
    // Only the sound is needed; drop the picture of the tab straight away.
    stream.getVideoTracks().forEach(tr => tr.stop());
    const audio = stream.getAudioTracks();
    if (!audio.length) {
      stream.getTracks().forEach(tr => tr.stop());
      return say(kind === 'tab' ? 'That share had no sound. Pick a tab and leave “Also share tab audio” switched on. (Chrome and Edge can share tab sound; Firefox and Safari can’t yet.)' : 'No microphone was found.', true);
    }
    const ac = new (window.AudioContext || window.webkitAudioContext)();
    if (ac.state === 'suspended') await ac.resume().catch(() => {});
    const an = ac.createAnalyser();
    an.fftSize = 2048; an.smoothingTimeConstant = 0.72; an.minDecibels = -92; an.maxDecibels = -18;
    ac.createMediaStreamSource(new MediaStream(audio)).connect(an);
    // Which FFT bins make each of the 48 bands, spaced like hearing is (40 Hz to 16 kHz).
    const hz = ac.sampleRate / an.fftSize, edges = [];
    for (let i = 0; i <= 48; i++) edges.push(Math.max(1, Math.round(40 * Math.pow(400, i / 48) / hz)));
    live = { kind, stream, ac, an, edges, freq: new Uint8Array(an.frequencyBinCount), time: new Uint8Array(an.fftSize), avg: 0.2, kick: 0, peak: 0.5 };
    audio[0].addEventListener('ended', () => { if (live && live.stream === stream) stopListening(); });
    if (vizLabel) { vizLabel.textContent = kind === 'tab' ? 'Listening to your tab' : 'Listening to the microphone'; vizLabel.classList.add('on'); }
    if (vizStop) vizStop.hidden = false;
    (kind === 'tab' ? tabBtn : micBtn).setAttribute('aria-pressed', 'true');
    say();
  };
  const liveSignal = () => {
    const L = live;
    L.an.getByteFrequencyData(L.freq);
    const out = [];
    let peak = 0;
    for (let i = 0; i < 48; i++) {
      const a = L.edges[i], b = Math.max(a + 1, L.edges[i + 1]);
      let m = 0;
      for (let j = a; j < b && j < L.freq.length; j++) m = Math.max(m, L.freq[j]);
      // A gentle lift for the highs, which carry less energy than the bass.
      const v = Math.min(1, (m / 255) * (0.92 + 0.22 * i / 47));
      out.push(v); peak = Math.max(peak, v);
    }
    // Quiet sources (a phone near the mic) still fill the picture.
    L.peak = Math.max(peak, L.peak * 0.996, 0.25);
    const gain = 0.95 / L.peak;
    for (let i = 0; i < 48; i++) out[i] = Math.pow(Math.min(1, out[i] * gain), 1.5);
    // A kick is the low end jumping above its own recent average.
    const low = (out[0] + out[1] + out[2] + out[3] + out[4]) / 5;
    const hit = Math.max(0, Math.min(1, (low - L.avg * 1.12) / 0.22));
    L.avg += (low - L.avg) * 0.04;
    L.kick = Math.max(hit, L.kick * 0.86);
    L.an.getByteTimeDomainData(L.time);
    let w = 0;
    for (let i = 0; i < L.time.length; i += 4) w = Math.max(w, Math.abs(L.time[i] - 128));
    L.wpeak = Math.max(w, (L.wpeak || 0) * 0.995, 10);
    return { bands: out, kick: L.kick, wave: L.time, wscale: 0.8 * 128 / L.wpeak };
  };
  if (md && md.getDisplayMedia && tabBtn) { tabBtn.hidden = false; tabBtn.addEventListener('click', () => live && live.kind === 'tab' ? stopListening() : startListening('tab')); }
  else { const how = document.getElementById('listenHow'); if (how) how.textContent = 'Play a song on a speaker or another phone nearby, and let this page listen through the microphone.'; }
  if (md && md.getUserMedia && micBtn) { micBtn.hidden = false; micBtn.addEventListener('click', () => live && live.kind === 'mic' ? stopListening() : startListening('mic')); }
  if (vizStop) vizStop.addEventListener('click', () => stopListening());
  if (!(md && (md.getDisplayMedia || md.getUserMedia))) { const ls = document.getElementById('listen'); if (ls) ls.hidden = true; }

  if (viz) {
    const ctx = viz.getContext('2d');
    const fit = () => { viz.width = viz.clientWidth * dpr(); viz.height = viz.clientHeight * dpr(); };
    fit(); addEventListener('resize', fit);
    const sm = new Array(48).fill(0);
    const draw = t => {
      if (onScreen(viz)) {
        const W = viz.width, H = viz.height, cx = W / 2, cy = H * 0.45, R = Math.min(W, H) * 0.2;
        const { bands, kick, wave, wscale } = live ? liveSignal() : signal(reduce ? 0 : t);
        bands.forEach((v, i) => sm[i] += (v - sm[i]) * (live ? (v > sm[i] ? 0.6 : 0.22) : 0.3));
        ctx.clearRect(0, 0, W, H);
        ctx.globalCompositeOperation = 'lighter';
        if (mode === 'orb') {
          const cols = ['#ff3d8b', '#38e1ff', '#efff1a', '#ffffff'];
          cols.forEach((c, k) => {
            ctx.beginPath();
            for (let a = 0; a <= 64; a++) {
              const th = a / 64 * Math.PI * 2;
              const b = sm[Math.floor((a % 32) / 32 * 47)];
              const r = R * (1.15 + kick * 0.25) + b * R * 0.55 * Math.sin(th * (3 + k) + t / (700 + k * 200)) + k * 4;
              const x = cx + Math.cos(th) * r, y = cy + Math.sin(th) * r;
              a ? ctx.lineTo(x, y) : ctx.moveTo(x, y);
            }
            ctx.closePath(); ctx.strokeStyle = c; ctx.globalAlpha = 0.75; ctx.lineWidth = 2.2 * dpr(); ctx.stroke();
          });
          for (let a = 0; a < 96; a++) { // spokes
            const th = a / 96 * Math.PI * 2, b = sm[a % 48];
            ctx.beginPath(); ctx.moveTo(cx + Math.cos(th) * R * 0.9, cy + Math.sin(th) * R * 0.9);
            ctx.lineTo(cx + Math.cos(th) * R * (1.05 + b * 0.8), cy + Math.sin(th) * R * (1.05 + b * 0.8));
            ctx.strokeStyle = '#ff7ab8'; ctx.globalAlpha = 0.45; ctx.lineWidth = 1.4 * dpr(); ctx.stroke();
          }
          ctx.globalCompositeOperation = 'source-over'; ctx.globalAlpha = 1;
          const g = ctx.createRadialGradient(cx, cy, 0, cx, cy, R * 0.85);
          g.addColorStop(0, '#000'); g.addColorStop(1, '#0d3b3b');
          ctx.beginPath(); ctx.arc(cx, cy, R * (0.78 + kick * 0.06), 0, 7); ctx.fillStyle = g; ctx.fill();
          ctx.lineWidth = 4 * dpr(); ctx.strokeStyle = '#fff'; ctx.stroke();
        } else if (mode === 'bars') {
          const n = 48, bw = W * 0.8 / n, x0 = W * 0.1, base = H * 0.72;
          sm.forEach((v, i) => {
            const h = v * H * 0.5;
            const g = ctx.createLinearGradient(0, base - h, 0, base);
            g.addColorStop(0, '#efff1a'); g.addColorStop(1, '#ff3d8b');
            ctx.fillStyle = g; ctx.globalAlpha = 0.9;
            ctx.beginPath(); ctx.roundRect(x0 + i * bw + 1, base - h, bw - 3, h, 4); ctx.fill();
            ctx.globalAlpha = 0.18; ctx.beginPath(); ctx.roundRect(x0 + i * bw + 1, base + 6, bw - 3, h * 0.35, 4); ctx.fill();
          });
        } else {
          ['#38e1ff', '#8b5cff', '#ff3d8b'].forEach((c, k) => {
            ctx.beginPath();
            for (let x = 0; x <= W; x += 4) {
              const f = x / W, b = sm[Math.floor(f * 47)];
              // Listening: the real waveform, three slightly offset copies; otherwise a made-up one.
              const y = wave
                ? cy + (wave[Math.min(wave.length - 1, Math.floor(f * wave.length * 0.5) + k * 24)] - 128) / 128 * wscale * H * 0.3 * Math.sin(f * Math.PI)
                : cy + Math.sin(f * 12 + t / (300 + k * 120) + k) * b * H * 0.22 * Math.sin(f * Math.PI);
              x ? ctx.lineTo(x, y) : ctx.moveTo(x, y);
            }
            ctx.strokeStyle = c; ctx.globalAlpha = 0.85; ctx.lineWidth = 3 * dpr(); ctx.stroke();
          });
        }
        ctx.globalAlpha = 1; ctx.globalCompositeOperation = 'source-over';
      }
      requestAnimationFrame(draw);
    };
    requestAnimationFrame(draw);
  }

  // ---------- Lyrics: word by word, line by line ----------
  const lc = watch(document.getElementById('lyricsCard'));
  if (lc) {
    const lines = [...lc.querySelectorAll('.lyric')];
    lines.forEach(l => { l.innerHTML = l.textContent.split(' ').map(w => `<span class="w">${w}</span>`).join(' '); });
    let li = 0, wi = 0;
    setInterval(() => {
      if (!onScreen(lc) || reduce) return;
      const words = lines[li].querySelectorAll('.w');
      lines.forEach((l, k) => l.classList.toggle('now', k === li));
      if (wi < words.length) { words[wi].classList.add('sung'); wi++; }
      else {
        wi = 0; li = (li + 1) % lines.length;
        if (li === 0) lines.forEach(l => l.querySelectorAll('.w').forEach(w => w.classList.remove('sung')));
      }
    }, 340);
    if (reduce) lines[0].classList.add('now');
  }

  // ---------- Smart mix: two songs on the same beat, kick on kick ----------
  const mix = watch(document.getElementById('mix'));
  if (mix) {
    const ctx = mix.getContext('2d');
    const fit = () => { mix.width = mix.clientWidth * dpr(); mix.height = mix.clientHeight * dpr(); };
    fit(); addEventListener('resize', fit);
    const draw = t => {
      if (onScreen(mix)) {
        const W = mix.width, H = mix.height, mid = H / 2;
        ctx.clearRect(0, 0, W, H);
        const head = reduce ? 0.5 : (t / 7000) % 1;
        // 96 slices, a beat every 6: both songs' kicks fall on the same slices while they overlap.
        const bars = 96, bw = W / bars, beat = 6;
        const ease = x => { const c = Math.max(0, Math.min(1, x)); return c * c * (3 - 2 * c); };
        for (let i = 0; i < bars; i++) {
          const f = i / (bars - 1);
          const x = ease((f - 0.28) / 0.44);
          const a = Math.cos(x * Math.PI / 2), b = Math.sin(x * Math.PI / 2); // equal power
          const k = i % beat, kick = Math.exp(-k / 1.1);
          const texA = 0.22 + 0.16 * Math.abs(Math.sin(i * 0.9) * Math.cos(i * 0.31));
          const texB = 0.22 + 0.16 * Math.abs(Math.sin(i * 1.7) * Math.cos(i * 0.47 + 1));
          // Song A leaves through the filter: its kicks thin out first.
          const ha = (texA + 0.62 * kick * (1 - ease((f - 0.45) / 0.2))) * a * H * 0.44;
          const hb = (texB + 0.62 * kick) * b * H * 0.44;
          const past = f < head;
          ctx.fillStyle = past ? 'rgba(255,61,139,.95)' : 'rgba(255,61,139,.35)';
          ctx.fillRect(i * bw, mid - ha, bw - 2, ha);
          ctx.fillStyle = past ? 'rgba(56,225,255,.95)' : 'rgba(56,225,255,.35)';
          ctx.fillRect(i * bw, mid, bw - 2, hb);
          // Where both play, a faint line joins each pair of kicks: they land together.
          if (k === 0 && a > 0.08 && b > 0.08) {
            ctx.fillStyle = past ? 'rgba(239,255,26,.55)' : 'rgba(239,255,26,.18)';
            ctx.fillRect(i * bw + (bw - 2) / 2 - dpr() / 2, mid - ha - 6 * dpr(), dpr(), ha + hb + 12 * dpr());
          }
        }
        ctx.fillStyle = '#efff1a'; ctx.fillRect(head * W - 1, 0, 2 * dpr(), H);
      }
      requestAnimationFrame(draw);
    };
    requestAnimationFrame(draw);
  }

  // ---------- Recap: one story, the way the app tells it ----------
  const rc = watch(document.getElementById('rc'));
  if (rc) {
    const pals = [['#7C4DFF', '#FF2D6F', '#FF5A5F'], ['#0E7C86', '#2B4FD8', '#7CE0C3'], ['#FFC94D', '#FF5A5F', '#FF2D6F'], ['#4C3CFF', '#1A1240', '#7C4DFF'], ['#FF6B3D', '#8A1C4A', '#FFC94D']];
    const DUR = 6500;
    const slides = [...rc.querySelectorAll('.rc-slide')];
    const segs = [...rc.querySelectorAll('.rc-seg i')];
    const fields = [...rc.querySelectorAll('.rc-bg i')];
    const peeks = [document.querySelector('.rc-peek.p1'), document.querySelector('.rc-peek.p2')];
    const lum = h => { const [r, g, b] = hex(h); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
    // Like the app: the darkest of the three colours, most of the way to black.
    const baseOf = p => { const c = p.reduce((a, b) => (lum(a) < lum(b) ? a : b)); const [r, g, b] = hex(c).map(v => Math.round(v * 255 * 0.38)); return `rgb(${r},${g},${b})`; };
    const peekBg = p => `radial-gradient(80% 55% at 30% 28%, ${p[0]}bb, transparent 70%), radial-gradient(70% 55% at 75% 68%, ${p[1]}99, transparent 70%), radial-gradient(60% 45% at 40% 92%, ${p[2]}88, transparent 70%), ${baseOf(p)}`;

    slides.forEach(s => {
      [...s.children].forEach((c, k) => c.style.setProperty('--t', `${80 + k * 110}ms`));
      s.querySelectorAll('.rc-rank li').forEach((li, k) => li.style.setProperty('--t', `${240 + k * 140}ms`));
    });
    const hours = rc.querySelector('.rc-hours');
    if (hours) [0.34, 0.2, 0.12, 0.06, 0.04, 0.03, 0.05, 0.12, 0.28, 0.26, 0.2, 0.24, 0.3, 0.28, 0.22, 0.2, 0.26, 0.32, 0.4, 0.5, 0.62, 0.75, 0.86, 1].forEach((v, k) => {
      const i = document.createElement('i');
      i.style.height = `${6 + v * 94}%`; i.style.setProperty('--t', `${520 + k * 40}ms`);
      if (k === 23) i.className = 'hi';
      hours.appendChild(i);
    });
    const ring = rc.querySelector('.rc-ring');
    if (ring) {
      const NS = 'http://www.w3.org/2000/svg';
      const mk = (attrs) => { const c = document.createElementNS(NS, 'circle'); Object.entries(attrs).forEach(([k, v]) => c.setAttribute(k, v)); ring.appendChild(c); return c; };
      mk({ cx: 100, cy: 100, r: 90, fill: 'none', stroke: 'rgba(255,255,255,.14)', 'stroke-width': 1.5 });
      for (let k = 0; k < 23; k++) {
        const a = -Math.PI / 2 + 2 * Math.PI * k / 23;
        mk({ cx: (100 + 90 * Math.cos(a)).toFixed(2), cy: (100 + 90 * Math.sin(a)).toFixed(2), r: 4.6, fill: '#fff', class: 'd', style: `--t:${600 + k * 60}ms` });
      }
    }
    const countUp = s => s.querySelectorAll('.rc-count').forEach(el => {
      const to = +el.dataset.to, t0 = performance.now();
      if (reduce) { el.textContent = to.toLocaleString('en-US'); return; }
      const step = now => {
        const p = Math.min(1, Math.max(0, (now - t0 - 300) / 1300)), e = 1 - Math.pow(1 - p, 3);
        el.textContent = Math.round(to * e).toLocaleString('en-US');
        if (p < 1) requestAnimationFrame(step);
      };
      el.textContent = '0'; requestAnimationFrame(step);
    });

    let at = 0, elapsed = 0, held = false, started = false;
    const show = i => {
      at = (i + slides.length) % slides.length;
      elapsed = 0;
      slides.forEach((s, k) => {
        if (k === at) { s.classList.remove('gone', 'on'); void s.offsetWidth; s.classList.add('on'); }
        else if (s.classList.contains('on')) { s.classList.remove('on'); s.classList.add('gone'); setTimeout(() => s.classList.remove('gone'), 420); }
      });
      segs.forEach((g, k) => { g.classList.toggle('done', k < at); g.classList.remove('now'); });
      void rc.offsetWidth;
      segs[at].classList.add('now'); rc.style.setProperty('--dur', `${DUR}ms`);
      const p = pals[at];
      fields.forEach((f, k) => f.style.setProperty('--c', p[k]));
      rc.style.setProperty('--base', baseOf(p));
      peeks.forEach((el, k) => { if (el) el.style.background = peekBg(pals[(at + 1 + k) % pals.length]); });
      countUp(slides[at]);
    };
    show(0);
    rc.querySelector('.rc-tap.prev').addEventListener('click', () => show(at - 1));
    rc.querySelector('.rc-tap.next').addEventListener('click', () => show(at + 1));
    // Holding a story pauses it, like in the app.
    rc.addEventListener('pointerdown', () => { held = true; });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach(ev => rc.addEventListener(ev, () => { held = false; }));
    let last = performance.now();
    const loop = now => {
      const dt = now - last; last = now;
      const live = onScreen(rc);
      if (live && !started) { started = true; show(0); }
      const run = live && !held && !reduce;
      rc.classList.toggle('held', !run);
      if (run) { elapsed += dt; if (elapsed >= DUR) show(at + 1); }
      requestAnimationFrame(loop);
    };
    requestAnimationFrame(loop);
  }

  // ---------- Feature cards: small live bits ----------
  const fm = watch(document.querySelector('.mini.formats'));
  if (fm && !reduce) {
    const chips = [...fm.querySelectorAll('span')];
    let k = 0;
    setInterval(() => { if (!onScreen(fm)) return; chips[k].classList.remove('on'); k = (k + 1) % chips.length; chips[k].classList.add('on'); }, 1400);
  }
  const sl = watch(document.querySelector('.mini.sleep'));
  if (sl) {
    const arc = sl.querySelector('.sleep-arc'), txt = sl.querySelector('.sleep-t b');
    const TOTAL = 18 * 60;
    let rem = TOTAL;
    const paint = () => {
      const s = Math.max(0, Math.ceil(rem));
      txt.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
      arc.style.strokeDashoffset = String(100 * (1 - rem / TOTAL));
    };
    paint();
    if (!reduce) setInterval(() => { if (!onScreen(sl)) return; rem -= 2.4; if (rem <= 0) rem = TOTAL; paint(); }, 100);
  }
})();

// ---------- Motion details: scroll progress, the section you're in, a phone that leans toward you, magnetic buttons ----------
(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const fine = matchMedia('(hover: hover) and (pointer: fine)').matches;

  // A thin bar under the top edge that fills as you read down the page
  const bar = document.createElement('div');
  bar.className = 'progress'; bar.setAttribute('aria-hidden', 'true');
  document.body.appendChild(bar);

  // Phones in the sections drift a little against the scroll, so the page has depth
  const phones = reduce ? [] : [...document.querySelectorAll('.section .phone')];
  const drift = () => {
    const mid = innerHeight / 2;
    for (const p of phones) {
      const r = p.getBoundingClientRect(), was = +(p.dataset.py || 0);
      if (r.bottom < -200 || r.top > innerHeight + 200) continue;
      const d = (r.top - was + r.height / 2 - mid) / innerHeight;
      const y = Math.max(-40, Math.min(40, d * -48));
      p.dataset.py = y.toFixed(1);
      p.style.translate = `0 ${y.toFixed(1)}px`;
    }
  };
  let queued = false;
  const onScroll = () => {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => {
      queued = false;
      const h = document.documentElement.scrollHeight - innerHeight;
      bar.style.setProperty('--p', h > 0 ? Math.min(1, scrollY / h).toFixed(4) : '0');
      drift();
    });
  };
  addEventListener('scroll', onScroll, { passive: true });
  addEventListener('resize', onScroll);
  onScroll();

  // The nav underlines the section you're reading
  const links = [...document.querySelectorAll('.nav-links a[href^="#"]')];
  const linkFor = new Map(links.map(a => [a.getAttribute('href').slice(1), a]));
  const spy = new IntersectionObserver(es => es.forEach(e => {
    if (!e.isIntersecting) return;
    const a = linkFor.get(e.target.id);
    links.forEach(l => l.classList.toggle('on', l === a));
  }), { rootMargin: '-45% 0px -50% 0px' });
  document.querySelectorAll('main > section, main > div').forEach(s => spy.observe(s));

  // The hero phone floats, leans toward the pointer and catches the light
  const hero = document.querySelector('.hero');
  const phone = hero && hero.querySelector('.phone');
  if (phone && !reduce) {
    const glare = document.createElement('div');
    glare.className = 'glare'; glare.setAttribute('aria-hidden', 'true');
    phone.querySelector('.screen').appendChild(glare);
    let aimX = 0, aimY = 0, rx = 0, ry = 0, raf = 0, shown = true;
    if (fine) {
      hero.addEventListener('pointermove', e => {
        const r = phone.getBoundingClientRect();
        aimY = Math.max(-1, Math.min(1, (e.clientX - (r.left + r.width / 2)) / (innerWidth / 2))) * 11;
        aimX = Math.max(-1, Math.min(1, (e.clientY - (r.top + r.height / 2)) / (innerHeight / 2))) * -8;
        glare.style.setProperty('--gx', `${((e.clientX - r.left) / r.width) * 100}%`);
        glare.style.setProperty('--gy', `${((e.clientY - r.top) / r.height) * 100}%`);
        glare.classList.add('on');
      });
      hero.addEventListener('pointerleave', () => { aimX = aimY = 0; glare.classList.remove('on'); });
    }
    const tick = now => {
      raf = 0;
      if (!shown || document.hidden) return;
      rx += (aimX - rx) * 0.07; ry += (aimY - ry) * 0.07;
      const fy = Math.sin(now / 1100) * 7;
      phone.style.transform = `perspective(1300px) rotateX(${rx.toFixed(2)}deg) rotateY(${ry.toFixed(2)}deg) translateY(${fy.toFixed(2)}px)`;
      raf = requestAnimationFrame(tick);
    };
    const start = () => { if (!raf) raf = requestAnimationFrame(tick); };
    new IntersectionObserver(([e]) => { shown = e.isIntersecting; if (shown) start(); }).observe(hero);
    document.addEventListener('visibilitychange', start);
  }

  if (fine && !reduce) {
    // Big buttons lean toward the pointer
    document.querySelectorAll('.hero .btn, .download .btn-volt, .web-card .btn').forEach(b => {
      b.addEventListener('pointermove', e => {
        const r = b.getBoundingClientRect();
        b.style.translate = `${(((e.clientX - r.left) / r.width) - 0.5) * 12}px ${(((e.clientY - r.top) / r.height) - 0.5) * 8}px`;
      });
      b.addEventListener('pointerleave', () => { b.style.translate = ''; });
    });
    // Feature cards: a soft light follows the pointer
    document.querySelectorAll('.feat').forEach(c => c.addEventListener('pointermove', e => {
      const r = c.getBoundingClientRect();
      c.style.setProperty('--mx', `${e.clientX - r.left}px`);
      c.style.setProperty('--my', `${e.clientY - r.top}px`);
    }));
  }
})();

/* ---------- The latest version, straight from the releases ---------- */
(function () {
  const ver = document.getElementById('latestVer');
  if (!ver || !window.fetch) return;
  fetch('https://api.github.com/repos/siddhantmallah/sonora/releases/latest', { headers: { Accept: 'application/vnd.github+json' } })
    .then((r) => (r.ok ? r.json() : null))
    .then((rel) => {
      const tag = rel && typeof rel.tag_name === 'string' ? rel.tag_name.replace(/^v/, '') : '';
      if (!/^[0-9]+(\.[0-9]+)*$/.test(tag) || tag === ver.textContent) return;
      ver.textContent = tag;
      const blurb = ver.nextSibling; // the 1.10.0 highlights no longer describe a newer release
      if (blurb && blurb.nodeType === 3) blurb.textContent = '. ';
    })
    .catch(() => {});
})();
