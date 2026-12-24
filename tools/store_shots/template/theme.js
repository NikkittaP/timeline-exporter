// Aurora template — layout + styles for Play Store screenshots.
// Pure HTML/CSS: tweak here without touching the renderer.

/* The App Store look (palette "calm": true): one smooth blue-to-white
   gradient with a single soft light, no grain, no peach glow; a thin
   graphite frame with a light metal edge and a short, soft shadow; and the
   note card the purchase prerequisite carries. The Play set never sets it. */
function calmCss(pal, d) {
  return `
.frame{background:linear-gradient(180deg,${pal.bgTop} 0%,${pal.bg} 46%,${pal.bgBottom} 100%)}
.g1{opacity:${pal.glow1o}}
.g2,.g3,.grain{display:none}
.eyebrow{letter-spacing:.16em}
/* Japanese and Korean break between phrases and words, not inside them. */
.frame:lang(ja) :is(.title,.sub,.note){word-break:auto-phrase}
.frame:lang(ko) :is(.title,.sub,.note){word-break:keep-all}
.phone{box-shadow:0 0 0 ${d.edge ?? 3}px ${d.edgeColor ?? '#C9CED6'},
  0 40px 90px -40px rgba(14,26,43,.30),0 12px 30px -14px rgba(14,26,43,.18)}
.phone::after{border-color:rgba(255,255,255,.10)}
.note{display:inline-flex;align-items:flex-start;gap:.55em;text-align:start;font-weight:500;color:${pal.ink};
  background:rgba(255,255,255,.82);border:1px solid ${pal.noteEdge};border-radius:.9em;padding:.62em .95em;
  box-shadow:0 6px 18px -10px rgba(14,26,43,.25);text-wrap:pretty;max-width:100%}
.note svg{flex:none;width:1.15em;height:1.15em;margin-top:.12em;color:${pal.accent}}
`;
}

export function css(cfg, pal, fontCss) {
  const dark = !!pal.dark;
  return `
${fontCss}
*{box-sizing:border-box;margin:0;padding:0}
html,body{background:#0c0c10}
body{-webkit-font-smoothing:antialiased;text-rendering:optimizeLegibility}

.frame{position:relative;overflow:hidden;background:${pal.bg};isolation:isolate}${pal.calm ? calmCss(pal, cfg.device) : ''}
.glow{position:absolute;border-radius:50%;filter:blur(120px)}
.g1{width:120%;height:57%;left:-33%;top:-22%;background:radial-gradient(closest-side,${pal.glow1},transparent 70%);opacity:${pal.glow1o ?? .85}}
.g2{width:111%;height:52%;right:-35%;top:3%;background:radial-gradient(closest-side,${pal.glow2},transparent 70%);opacity:${pal.glow2o ?? .45}}
.g3{width:130%;height:60%;left:-24%;bottom:-24%;background:radial-gradient(closest-side,${pal.glow3},transparent 70%);opacity:${pal.glow3o ?? .55}}
.grain{position:absolute;inset:0;opacity:${dark ? .18 : .35};background-image:radial-gradient(${dark ? '#ffffff10' : '#00000012'} 1px,transparent 1px);background-size:4px 4px}

.head{position:absolute;z-index:3;text-align:center}
.eyebrow{font-weight:700;letter-spacing:.22em;text-transform:uppercase;color:${pal.eyebrow}}
.title{font-weight:800;letter-spacing:-.035em;color:${pal.ink};text-wrap:balance;word-break:normal;overflow-wrap:break-word}
.title em{font-style:normal;color:${pal.accent}}
.sub{font-weight:500;color:${pal.muted};text-wrap:balance}

/* script-specific typography ------------------------------------------- */
.s-cjk .title,.s-cjk .sub{letter-spacing:0;word-break:normal;line-break:strict}
.s-cjk .eyebrow{letter-spacing:.14em}
.s-cjk.ko .title,.s-cjk.ko .sub{word-break:keep-all}
.s-arabic .title,.s-arabic .sub,.s-arabic .eyebrow{letter-spacing:0}
.s-arabic .eyebrow{text-transform:none}
.s-indic .title{letter-spacing:-.01em}
.s-thai .title,.s-thai .sub{letter-spacing:0}

.dev{position:absolute;left:50%;transform:translateX(-50%);z-index:2}
.phone{position:relative;background:${cfg.device.bodyColor};box-shadow:
  0 2px 0 rgba(255,255,255,.18) inset,
  0 60px 120px -30px rgba(0,0,0,${dark ? .7 : .45}),
  0 18px 40px -12px rgba(0,0,0,${dark ? .55 : .30})}
.phone::after{content:'';position:absolute;inset:0;border:1px solid rgba(255,255,255,.14);pointer-events:none;border-radius:inherit}
.screen{position:relative;overflow:hidden;background:#fff;width:100%;height:100%}
/* The capture is laid in at its own aspect and pulled up by the height of the
   device's status bar, so the emulator's bar is off the top of the screen and
   .sysbar takes its place. min-height guards the sub-pixel gap that rounding
   the phone's height can leave at the bottom. */
.screen img{display:block;position:absolute;top:0;left:0;width:100%;height:auto;min-height:100%}

/* Our own status bar. Height, type size and colours are set by STYLE_BAR in
   render.mjs once the device's real width is known; the background is sampled
   from the capture's own pixels just below the bar. Under dir=rtl the flex row
   reverses on its own, which is where an Arabic status bar puts the clock. */
.sysbar{position:absolute;top:0;left:0;right:0;z-index:2;display:flex;align-items:center;
  justify-content:space-between;font-weight:600;line-height:1}
.sysbar .sb-time{font-variant-numeric:tabular-nums;letter-spacing:0;white-space:nowrap}
.sysbar .sb-icons{display:flex;align-items:center}
.sysbar svg{display:block}

/* the trip video ------------------------------------------------------- */
/* A video is shown on its own, a rounded picture with a thin light edge. */
.film{position:relative;overflow:hidden;flex:none;background:#0b0a1c;
  box-shadow:0 0 0 ${dark ? 2 : 1}px rgba(255,255,255,${dark ? .22 : .5}),0 50px 110px -30px rgba(${dark ? '255,70,150,.42' : '14,26,43,.50'}),0 18px 44px -14px rgba(0,0,0,.42)}
.film img{display:block;width:100%;height:100%;object-fit:cover}
.trio{position:absolute;z-index:2;left:0;right:0;display:flex;justify-content:center;align-items:flex-start}
.trio .item{flex:none;display:flex;flex-direction:column;align-items:center;text-align:center}
.trio .name{font-weight:700;color:${pal.ink}}
.trio .once{font-weight:500;color:${pal.muted}}
.wide .head{text-align:start}

/* feature graphic ------------------------------------------------------- */
.fg{position:relative;overflow:hidden;background:${pal.bg};display:flex;align-items:center}
.fg .txt{position:relative;z-index:3;width:51%}
.fg .t1{font-weight:800;letter-spacing:-.035em;color:${pal.ink}}
.fg .t2{font-weight:500;color:${pal.muted};margin-top:14px}
.fg .t3{font-weight:700;color:${pal.accent};margin-top:16px}
/* The globe out of the video's last scene; its night sky is the background. */
.fg .globe{position:absolute;z-index:2;background-repeat:no-repeat;
  -webkit-mask-image:radial-gradient(closest-side,#000 93%,transparent 100%)}
`;
}

/* Status bar drawn by us, in place of the emulator's. Tight viewBoxes so each
   icon keeps its own width when only the height is set. Material 24dp glyphs. */
const SB_ICON = {
  wifi:     '<svg viewBox="1 5 22 15" fill="currentColor"><path d="M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 3.93 7.07 3.93 1 9zm8 8l3 3 3-3c-1.65-1.66-4.34-1.66-6 0zm-4-4l2 2c2.76-2.76 7.24-2.76 10 0l2-2C15.14 9.14 8.86 9.14 5 13z"/></svg>',
  cellular: '<svg viewBox="2 2 20 20" fill="currentColor"><path d="M2 22h20V2z"/></svg>',
  battery:  '<svg viewBox="6.6 2 10.8 20" fill="currentColor"><path d="M15.67 4H14V2h-4v2H8.33C7.6 4 7 4.6 7 5.33v15.34C7 21.4 7.6 22 8.33 22h7.34c.73 0 1.33-.6 1.33-1.33V5.33C17 4.6 16.4 4 15.67 4z"/></svg>',
};

export function sysbarHtml(cfg, cap) {
  const sb = cfg.statusBar;
  if (!sb || sb.enabled === false || !cap.crop) return '';
  const icons = ['wifi', 'cellular', 'battery'].filter(k => sb[k] !== false).map(k => SB_ICON[k]).join('');
  return `<div class="sysbar" style="height:${cap.barPct}%">` +
         `<span class="sb-time">${sb.clock ?? '9:41'}</span>` +
         `<span class="sb-icons">${icons}</span></div>`;
}

const INFO = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="12" cy="12" r="9.5"/><path d="M12 11v6"/><circle cx="12" cy="7.4" r=".6" fill="currentColor"/></svg>';

const accent = (s) => String(s).replace(/\{(.+?)\}/g, '<em>$1</em>');

export function frameHtml(cfg, slot, t, cap, ctx) {
  const w = slot.w, h = slot.h;
  const d = { ...cfg.device, ...(slot.device || {}) };
  const k = slot.typeScale ?? (Math.min(w, h) / 1080);
  const ty = { ...cfg.type, ...(slot.type || {}) };
  const sc = ctx.script;
  const landscape = cap.aspect < 1;

  // Device geometry is finalised in the browser (fitDevice) once the headline
  // has been auto-fitted — that is what keeps phone and tablet frames balanced.
  const geo = {
    aspect: cap.aspect,
    maxW: Math.round(w * (landscape ? (d.maxWidthRatioLandscape ?? 0.86) : (d.maxWidthRatio ?? 0.92))),
    minW: Math.round(w * (landscape ? 0.55 : (d.minWidthRatio ?? 0.42))),
    prefW: Math.round(w * (landscape ? 0.8 : d.widthRatio)),
    bezelRatio: d.bezel / 676,
    radiusRatio: d.radius / 676,
    bleed: Math.round(d.bleedBottom * k),
    // set: the whole device stays on screen, this far above the bottom edge
    margin: d.bottomMargin == null ? null : Math.round(h * d.bottomMargin),
    gap: Math.round(h * 0.030)
  };

  return `
<div class="frame ${ctx.scriptClass}" dir="${ctx.dir}"${ctx.lang ? ` lang="${ctx.lang}"` : ''} style="width:${w}px;height:${h}px">
  <div class="glow g1"></div><div class="glow g2"></div><div class="glow g3"></div><div class="grain"></div>
  <div class="head" style="left:${Math.round(w * (d.side ?? .072))}px;right:${Math.round(w * (d.side ?? .072))}px;top:${Math.round(h * (d.top ?? .058))}px">
    ${t.eyebrow ? `<div class="eyebrow" style="font-size:${Math.round(ty.eyebrow * k)}px;margin-bottom:${Math.round(h * .0115)}px">${t.eyebrow}</div>` : ''}
    <div class="title" style="font-size:${Math.round(ty.titleMax * k)}px;line-height:${sc?.titleLh ?? 1.02}">${accent(t.title)}</div>
    ${t.sub ? `<div class="sub" style="font-size:${Math.round(ty.subMax * k)}px;line-height:${sc?.subLh ?? 1.35};margin-top:${Math.round(h * .0125)}px">${accent(t.sub)}</div>` : ''}
    ${t.note ? `<div class="note-wrap" style="margin-top:${Math.round(h * (landscape ? .022 : .016))}px"><div class="note" style="font-size:${Math.round(ty.noteMax * k)}px;line-height:${sc?.subLh ?? 1.35}">${INFO}<span>${t.note}</span></div></div>` : ''}
  </div>
  <div class="dev" data-geo='${JSON.stringify(geo)}' style="bottom:${-geo.bleed}px">
    <div class="phone"><div class="screen"><img src="${cap.src}" style="transform:translateY(-${cap.cropPct}%)">${sysbarHtml(cfg, cap)}</div></div>
  </div>
</div>`;
}

const GLOWS = '<div class="glow g1"></div><div class="glow g2"></div><div class="glow g3"></div><div class="grain"></div>';

function headHtml(ty, k, h, t, sc) {
  return `
    ${t.eyebrow ? `<div class="eyebrow" style="font-size:${Math.round(ty.eyebrow * k)}px;margin-bottom:${Math.round(h * .0115)}px">${t.eyebrow}</div>` : ''}
    <div class="title" style="font-size:${Math.round(ty.titleMax * k)}px;line-height:${sc?.titleLh ?? 1.02}">${accent(t.title)}</div>
    ${t.sub ? `<div class="sub" style="font-size:${Math.round(ty.subMax * k)}px;line-height:${sc?.subLh ?? 1.35};margin-top:${Math.round(h * .0125)}px">${accent(t.sub)}</div>` : ''}`;
}

const frameOpen = (w, h, ctx, extra = '') =>
  `<div class="frame ${ctx.scriptClass} ${extra}" dir="${ctx.dir}"${ctx.lang ? ` lang="${ctx.lang}"` : ''} style="width:${w}px;height:${h}px">${GLOWS}`;

/* The video in a landscape frame: the words on one side, the upright picture
   as tall as the frame allows on the other. */
export function filmWideHtml(cfg, slot, t, cap, ctx) {
  const w = slot.w, h = slot.h;
  const k = slot.typeScale ?? (Math.min(w, h) / 1080);
  const ty = { ...cfg.type, ...(slot.type || {}) };
  const fh = Math.round(h * .9), fw = Math.round(fh / cap.aspect);
  const pad = Math.round(w * .07), gap = Math.round(w * .055);
  return `
${frameOpen(w, h, ctx, 'wide')}
  <div style="position:absolute;inset:0;z-index:3;display:flex;align-items:center;gap:${gap}px;padding:0 ${pad}px">
    <div class="head" style="position:static;flex:1;min-width:0">${headHtml(ty, k, h, t, ctx.script)}</div>
    <div class="film" style="width:${fw}px;height:${fh}px;border-radius:${Math.round(fw * .055)}px"><img src="${cap.src}"></div>
  </div>
</div>`;
}

/* The three styles of the video, named. Landscape: side by side. Upright: two
   above and the third in front below, overlapping only their empty feet. */
export function stylesHtml(cfg, slot, t, stills, ctx, wide) {
  const w = slot.w, h = slot.h;
  const k = slot.typeScale ?? (Math.min(w, h) / 1080);
  const d = { ...cfg.device, ...(slot.device || {}) };
  const ty = { ...cfg.type, ...(slot.type || {}) };
  const side = Math.round(w * (d.side ?? .072));
  const nameH = Math.round(48 * k), gap = Math.round(18 * k), onceH = t.once ? Math.round(36 * k) : 0;
  const top = Math.round(h * (wide ? (h / w > .7 ? .27 : ctx.script ? .32 : .30) : h / w > 2 ? .235 : .22));
  const OVERLAP = .17;
  const fh = wide ? Math.round(h * (h / w > .7 ? .355 : .32) * stills[0].aspect)
    : Math.round(Math.min(w * .43 * stills[0].aspect,
      (h - top - onceH - 2 * (nameH + gap) - h * .035) / (2 - OVERLAP)));
  const fw = Math.round(fh / stills[0].aspect);
  const pic = (i) => `<div class="film" style="width:${fw}px;height:${fh}px;border-radius:${Math.round(fw * .06)}px"><img src="${stills[i].src}"></div>`;
  const name = (i) => `<div class="name" style="font-size:${Math.round((wide ? 28 : 36) * k)}px;line-height:${nameH}px">${t.labels[i]}</div>`;
  const once = (i) => i === 2 && t.once ? `<div class="once" style="font-size:${Math.round((wide ? 21 : 26) * k)}px;line-height:${onceH}px">${t.once}</div>` : '';
  const item = (i, html, extra = '') => `<div class="item" style="width:${fw}px;${extra}">${html}</div>`;
  const row = wide
    ? `<div class="trio" style="top:${top}px;gap:${Math.round(w * .044)}px">${[0, 1, 2].map(i => item(i, pic(i) + `<div style="height:${gap}px"></div>` + name(i) + once(i))).join('')}</div>`
    // the names stand on the pictures they belong to; the front one's is under it
    : `<div class="trio" style="top:${top}px;gap:${Math.round(w * .05)}px;align-items:flex-end">${[0, 2].map(i => item(i, name(i) + once(i) + `<div style="height:${gap}px"></div>` + pic(i))).join('')}</div>
  <div class="trio" style="z-index:3;top:${Math.round(top + nameH + onceH + gap + fh * (1 - OVERLAP))}px">${item(1, pic(1) + `<div style="height:${gap}px"></div>` + name(1))}</div>`;
  return `
${frameOpen(w, h, ctx)}
  <div class="head" style="left:${side}px;right:${side}px;top:${Math.round(h * (d.top ?? .058))}px">${headHtml(ty, k, h, t, ctx.script)}</div>
  ${row}
</div>`;
}
export function featureHtml(cfg, fg, meta, cap, ctx) {
  const w = fg.w, h = fg.h;
  const pad = Math.round(w * .062);
  // The globe in the still: its centre and radius, as parts of the width.
  const { x, y, r } = fg.globe;
  const D = Math.round(h * .94), scale = D / (2 * r);
  const side = ctx.dir === 'rtl' ? 'left' : 'right';
  return `
<div class="fg ${ctx.scriptClass}" dir="${ctx.dir}" style="width:${w}px;height:${h}px">
  ${GLOWS}
  <div class="txt" style="padding-inline-start:${pad}px">
    <div class="t1" style="font-size:${Math.round(w * .068)}px;line-height:${ctx.script?.titleLh ?? 1.05}">${accent(meta.title)}</div>
    <div class="t2" style="font-size:${Math.round(w * .0225)}px;line-height:${ctx.script?.subLh ?? 1.35}">${meta.sub.replace(/([→←]) */, (_, a) => `${a}<br><bdi dir="ltr">`)}</bdi></div>
    <div class="t3" style="font-size:${Math.round(w * .034)}px;line-height:${ctx.script?.subLh ?? 1.35}">${meta.line.replace(/[{}]/g, '')}</div>
  </div>
  <div class="globe" style="${side}:${Math.round(w * .02)}px;top:${Math.round((h - D) / 2)}px;width:${D}px;height:${D}px;background-image:url(${cap.src});background-size:${scale}px auto;background-position:${D / 2 - x * scale}px ${D / 2 - y * scale}px"></div>
</div>`;
}
