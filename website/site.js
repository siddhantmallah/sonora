// Radioly site: liquid hero, a goo playground you can drag, a visualizer, word-by-word lyrics, a crossfade and Recap stories.
(() => {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const dpr = () => Math.min(devicePixelRatio || 1, 2);

  // Reveal on scroll
  const io = new IntersectionObserver(es => es.forEach(e => { if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); } }), { threshold: 0.15 });
  document.querySelectorAll('.reveal').forEach(el => io.observe(el));

  // Pause animations for things that are off screen
  const visible = new WeakMap();
  const vo = new IntersectionObserver(es => es.forEach(e => visible.set(e.target, e.isIntersecting)));
  const watch = el => { if (el) { visible.set(el, false); vo.observe(el); } return el; };
  const onScreen = el => visible.get(el) && !document.hidden;

  // ---------- Hero: drifting liquid that leans toward the pointer ----------
  const hero = document.getElementById('heroGoo');
  if (hero) {
    watch(hero);
    const cols = ['#efff1a', '#ff3d8b', '#8b5cff', '#38e1ff', '#efff1a', '#ff3d8b'];
    const blobs = cols.map((c, i) => {
      const s = document.createElement('span');
      const r = 120 + (i % 3) * 60;
      s.style.cssText = `width:${r}px;height:${r}px;--c:${c};left:${-r / 2}px;top:${-r / 2}px`;
      hero.appendChild(s);
      return { el: s, r, a: Math.random() * 6.28, sp: 0.00012 + Math.random() * 0.00018, ox: 0.3 + Math.random() * 0.6, oy: 0.2 + Math.random() * 0.6 };
    });
    let px = 0.7, py = 0.5, tx = 0.7, ty = 0.5;
    addEventListener('pointermove', e => { tx = e.clientX / innerWidth; ty = e.clientY / innerHeight; }, { passive: true });
    const tick = t => {
      if (onScreen(hero) || !visible.has(hero)) {
        px += (tx - px) * 0.04; py += (ty - py) * 0.04;
        const w = hero.clientWidth, h = hero.clientHeight;
        blobs.forEach((b, i) => {
          const a = b.a + t * b.sp * (reduce ? 0 : 1);
          const pull = i === 0 ? 0.55 : 0.12;
          const x = (b.ox + Math.cos(a) * 0.18) * (1 - pull) + px * pull;
          const y = (b.oy + Math.sin(a * 1.3) * 0.2) * (1 - pull) + py * pull;
          b.el.style.transform = `translate(${x * w}px, ${y * h}px)`;
        });
      }
      requestAnimationFrame(tick);
    };
    requestAnimationFrame(tick);
  }

  // ---------- Goo playground: drag drops, they merge and spring back apart ----------
  const pg = document.getElementById('playground');
  const layer = document.getElementById('gooLayer');
  if (pg && layer) {
    watch(pg);
    const spec = [['#efff1a', 120], ['#ff3d8b', 90], ['#38e1ff', 80], ['#8b5cff', 100], ['#12b886', 70]];
    const drops = spec.map(([c, r], i) => {
      const el = document.createElement('div');
      el.className = 'blob';
      el.style.cssText = `width:${r}px;height:${r}px;background:${c}`;
      layer.appendChild(el);
      return { el, r, x: 0, y: 0, vx: 0, vy: 0, hx: 0, hy: 0, i };
    });
    const home = () => {
      const w = pg.clientWidth, h = pg.clientHeight;
      const pts = [[0.5, 0.45], [0.22, 0.3], [0.78, 0.3], [0.25, 0.7], [0.75, 0.68]];
      drops.forEach((d, i) => { d.hx = pts[i][0] * w; d.hy = pts[i][1] * h; if (!d.x) { d.x = d.hx; d.y = d.hy; } });
    };
    home(); addEventListener('resize', home);
    let grab = null, gx = 0, gy = 0;
    const pos = e => { const r = pg.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; };
    pg.addEventListener('pointerdown', e => {
      const [x, y] = pos(e);
      let best = null, bd = 1e9;
      drops.forEach(d => { const dd = Math.hypot(d.x - x, d.y - y); if (dd < d.r * 0.8 && dd < bd) { bd = dd; best = d; } });
      if (!best) { // grab the nearest anyway, it flows to the finger
        drops.forEach(d => { const dd = Math.hypot(d.x - x, d.y - y); if (dd < bd) { bd = dd; best = d; } });
      }
      grab = best; gx = x; gy = y; pg.setPointerCapture(e.pointerId);
    });
    pg.addEventListener('pointermove', e => { if (grab) [gx, gy] = pos(e); });
    const drop = () => { grab = null; };
    pg.addEventListener('pointerup', drop); pg.addEventListener('pointercancel', drop);
    let last = performance.now();
    const step = t => {
      const dt = Math.min(32, t - last) / 16.67; last = t;
      if (onScreen(pg)) {
        drops.forEach(d => {
          let fx, fy;
          if (d === grab) { fx = (gx - d.x) * 0.25; fy = (gy - d.y) * 0.25; }
          else {
            const wob = reduce ? 0 : 6;
            fx = (d.hx + Math.cos(t / 900 + d.i) * wob - d.x) * 0.02;
            fy = (d.hy + Math.sin(t / 1100 + d.i * 2) * wob - d.y) * 0.02;
          }
          d.vx = (d.vx + fx * dt) * 0.82; d.vy = (d.vy + fy * dt) * 0.82;
          d.x += d.vx * dt; d.y += d.vy * dt;
          const sp = Math.min(0.35, Math.hypot(d.vx, d.vy) / 60);
          const ang = Math.atan2(d.vy, d.vx);
          d.el.style.transform = `translate(${d.x - d.r / 2}px, ${d.y - d.r / 2}px) rotate(${ang}rad) scale(${1 + sp}, ${1 - sp * 0.6})`;
        });
      }
      requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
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
  if (viz) {
    const ctx = viz.getContext('2d');
    const fit = () => { viz.width = viz.clientWidth * dpr(); viz.height = viz.clientHeight * dpr(); };
    fit(); addEventListener('resize', fit);
    const sm = new Array(48).fill(0);
    const draw = t => {
      if (onScreen(viz)) {
        const W = viz.width, H = viz.height, cx = W / 2, cy = H * 0.45, R = Math.min(W, H) * 0.2;
        const { bands, kick } = signal(reduce ? 0 : t);
        bands.forEach((v, i) => sm[i] += (v - sm[i]) * 0.3);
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
              const y = cy + Math.sin(f * 12 + t / (300 + k * 120) + k) * b * H * 0.22 * Math.sin(f * Math.PI);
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

  // ---------- Smart mix: two waveforms crossing over ----------
  const mix = watch(document.getElementById('mix'));
  if (mix) {
    const ctx = mix.getContext('2d');
    const fit = () => { mix.width = mix.clientWidth * dpr(); mix.height = mix.clientHeight * dpr(); };
    fit(); addEventListener('resize', fit);
    const draw = t => {
      if (onScreen(mix)) {
        const W = mix.width, H = mix.height, mid = H / 2;
        ctx.clearRect(0, 0, W, H);
        const head = reduce ? 0.5 : (t / 6000) % 1;
        const bars = 90, bw = W / bars;
        for (let i = 0; i < bars; i++) {
          const f = i / (bars - 1);
          const a = Math.max(0, Math.min(1, (0.75 - f) / 0.5)); // song A fades out
          const b = Math.max(0, Math.min(1, (f - 0.25) / 0.5)); // song B fades in
          const env = n => 0.35 + 0.65 * Math.abs(Math.sin(i * n) * Math.cos(i * 0.31 + n));
          const ha = env(0.9) * a * H * 0.42, hb = env(1.7) * b * H * 0.42;
          const past = f < head;
          ctx.fillStyle = past ? 'rgba(255,61,139,.95)' : 'rgba(255,61,139,.35)';
          ctx.fillRect(i * bw, mid - ha, bw - 2, ha);
          ctx.fillStyle = past ? 'rgba(56,225,255,.95)' : 'rgba(56,225,255,.35)';
          ctx.fillRect(i * bw, mid, bw - 2, hb);
        }
        ctx.fillStyle = '#efff1a'; ctx.fillRect(head * W - 1, 0, 2 * dpr(), H);
        ctx.setLineDash([4 * dpr(), 6 * dpr()]); ctx.strokeStyle = 'rgba(255,255,255,.3)';
        ctx.beginPath(); ctx.moveTo(W / 2, 0); ctx.lineTo(W / 2, H); ctx.stroke(); ctx.setLineDash([]);
      }
      requestAnimationFrame(draw);
    };
    requestAnimationFrame(draw);
  }

  // ---------- Recap: a deck of stories that turns ----------
  const st = watch(document.getElementById('stories'));
  if (st) {
    const cards = [...st.querySelectorAll('.story')];
    let top = 0;
    const lay = () => cards.forEach((c, i) => {
      const k = (i - top + cards.length) % cards.length;
      c.style.zIndex = String(cards.length - k);
      c.style.transform = `translateX(${k * 34}px) translateY(${k * 10}px) rotate(${k * 5 - 2}deg) scale(${1 - k * 0.06})`;
      c.style.opacity = k > 2 ? '0' : String(1 - k * 0.18);
    });
    lay();
    st.addEventListener('click', () => { top = (top + 1) % cards.length; lay(); });
    setInterval(() => { if (onScreen(st) && !reduce) { top = (top + 1) % cards.length; lay(); } }, 2600);
  }
})();
