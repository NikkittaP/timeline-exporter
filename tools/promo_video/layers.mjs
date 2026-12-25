// Draws the still layers of the promo clips (background, captions, masks, end card).
// usage: node layers.mjs play|ios|ipad OUT_DIR
import { createRequire } from 'module';
import { readFileSync, mkdirSync } from 'fs';
import { fileURLToPath } from 'url';
import path from 'path';
const here = path.dirname(fileURLToPath(import.meta.url));
const shots = path.join(here, '../store_shots/');
const { chromium } = createRequire(shots)('playwright');
const [store, out] = process.argv.slice(2);
mkdirSync(out, { recursive: true });
const cfg = JSON.parse(readFileSync(path.join(here, 'clips.json')))[store];
const { w: W, h: H } = cfg;
const b64 = f => readFileSync(f).toString('base64');
const font = w => `@font-face{font-family:Inter;font-weight:${w};src:url(data:font/woff2;base64,${b64(path.join(shots, `node_modules/@fontsource/inter/files/inter-latin-${w}-normal.woff2`))})}`;
const css = `${font(500)}${font(700)}*{margin:0;box-sizing:border-box}body{width:${W}px;height:${H}px;font-family:Inter;color:#fff;overflow:hidden;position:relative}`;
const bg = `background:radial-gradient(900px 700px at 15% 0%,#43246Fcc,transparent),radial-gradient(900px 800px at 100% 45%,#8E2F6E88,transparent),radial-gradient(900px 900px at 0% 100%,#2A2466,transparent),#0C0A22`;
const p = cfg.phone, r = p.radius, b = p.bezel;
const cap = (t, shade, at = { left: 50, w: W - 100, top: cfg.captionTop, h: cfg.captionHeight, size: cfg.captionSize }) => `${shade ? `<div style="position:absolute;inset:0 0 auto;height:${cfg.captionTop + 420}px;background:linear-gradient(#07061800 ${cfg.captionTop - 20}px,#070618cc ${cfg.captionTop + 50}px,#070618cc ${cfg.captionTop + 150}px,#07061800)"></div>` : ''}
 <div style="position:absolute;left:${at.left}px;width:${at.w}px;top:${at.top}px;height:${at.h}px;display:flex;align-items:center;justify-content:center;text-align:center;font-weight:700;font-size:${at.size}px;line-height:1.14;letter-spacing:-.022em;text-wrap:balance">${t}</div>`;
const icon = `data:image/png;base64,${b64(path.join(here, '../../assets/app-icon.png'))}`;
const pages = {
  bg: `<body style="${bg}">`,
  phone: `<body><div style="position:absolute;left:${p.x - b}px;top:${p.y - b}px;width:${p.w + 2 * b}px;height:${p.h + 2 * b}px;border-radius:${r + b}px;background:#05040f;box-shadow:0 0 0 2px #ffffff30,0 30px 90px #000a"></div>`,
  mask: `<body style="background:#000"><div style="position:absolute;left:0;top:0;width:${p.w}px;height:${p.h}px;border-radius:${r}px;background:#fff"></div>`,
  dot: `<body><div style="position:absolute;left:2px;top:2px;width:76px;height:76px;border-radius:50%;background:#FF8FC077;border:4px solid #fff"></div>`,
  end: `<body style="${bg};display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center">
   <img src="${icon}" style="width:260px;border-radius:58px;box-shadow:0 20px 80px #000a">
   <div style="font-weight:700;font-size:${cfg.captionSize + 8}px;letter-spacing:-.025em;margin-top:56px">Timeline Exporter</div>
   <div style="font-weight:500;font-size:44px;color:#F2A6CF;margin-top:24px">Processed on your device</div>
   <div style="font-weight:500;font-size:32px;color:#B9B3DA;margin-top:150px">Requires saved Timeline data</div>`,
};
// Where the film ends on a canvas taller than it: its top melts into the background.
if (cfg.film) pages.filmtop = `<body><div style="position:absolute;inset:0 0 auto;height:${cfg.film.y + 150}px;background:linear-gradient(#0C0A22 ${cfg.film.y + 4}px,#0C0A2200)"></div>`;
// The films as cards with rounded corners, on a canvas wider than them.
const boxMask = b => `<body style="background:#000"><div style="position:absolute;left:0;top:0;width:${b.w}px;height:${b.h}px;border-radius:${b.radius}px;background:#fff"></div>`;
const sizes = { mask: p, dot: { w: 80, h: 80 } };
if (cfg.card) {
  Object.assign(pages, { cardmask: boxMask(cfg.card), stylemask: boxMask(cfg.styles) });
  Object.assign(sizes, { cardmask: cfg.card, stylemask: cfg.styles });
}
cfg.captions.forEach((c, i) => pages[`cap${i}`] = `<body>${cap(c.text, c.shade, c.box)}`);
const br = await chromium.launch();
const page = await br.newPage({ viewport: { width: W, height: H } });
for (const [n, html] of Object.entries(pages)) {
  await page.setContent(`<style>${css}</style>${html}`);
  await page.evaluate(() => document.fonts.ready);
  const clip = sizes[n] && { x: 0, y: 0, width: sizes[n].w, height: sizes[n].h };
  await page.screenshot({ path: path.join(out, n + '.png'), omitBackground: true, clip });
}
await br.close();
