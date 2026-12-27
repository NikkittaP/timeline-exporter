// Draws the still layers of the Google Ads clips (background, captions, end card).
// usage: node ads_layers.mjs SPEC.json OUT_DIR   (SPEC is written by ads.py)
import { createRequire } from 'module';
import { readFileSync } from 'fs';
import { fileURLToPath } from 'url';
import path from 'path';
const here = path.dirname(fileURLToPath(import.meta.url));
const shots = path.join(here, '../store_shots/');
const { chromium } = createRequire(shots)('playwright');
const [spec, out] = process.argv.slice(2);
const { w: W, h: H, caption: c, captions, end } = JSON.parse(readFileSync(spec));
const b64 = f => readFileSync(f).toString('base64');
const font = w => `@font-face{font-family:Inter;font-weight:${w};src:url(data:font/woff2;base64,${b64(path.join(shots, `node_modules/@fontsource/inter/files/inter-latin-${w}-normal.woff2`))})}`;
const css = `${font(500)}${font(700)}*{margin:0;box-sizing:border-box}body{width:${W}px;height:${H}px;font-family:Inter;color:#fff;overflow:hidden;position:relative}`;
const bg = `background:radial-gradient(900px 700px at 15% 0%,#43246Fcc,transparent),radial-gradient(900px 800px at 100% 45%,#8E2F6E88,transparent),radial-gradient(900px 900px at 0% 100%,#2A2466,transparent),#0C0A22`;
const icon = `data:image/png;base64,${b64(path.join(here, '../../assets/app-icon.png'))}`;
const line = (t, size, weight, color, top) => t ? `<div style="font-weight:${weight};font-size:${size}px;color:${color};letter-spacing:-.02em;margin-top:${top}px">${t}</div>` : '';
const pages = {
  bg: `<body style="${bg}">`,
  end: `<body style="${bg};display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding-bottom:${H > W ? 100 : 0}px">
    <img src="${icon}" style="width:${H > W ? 280 : 220}px;border-radius:22%;box-shadow:0 20px 80px #000a">
    ${line(end.title, 100, 700, '#fff', 52)}${line(end.line, 62, 500, '#E4DFF5', 40)}${line(end.cta, 80, 700, '#F2A6CF', 44)}${line(end.note, 38, 500, '#C9C4E4', 64)}`,
};
captions.forEach((t, i) => pages['cap' + i] = `<body><div style="position:absolute;left:${c.x}px;width:${c.w}px;top:${c.y}px;height:${c.h}px;display:flex;align-items:center;justify-content:center;text-align:center;font-weight:700;font-size:${c.size}px;line-height:1.12;letter-spacing:-.025em;text-wrap:balance;text-shadow:0 2px 22px #0009"><div>${t}</div></div>`);
const br = await chromium.launch();
const page = await br.newPage({ viewport: { width: W, height: H } });
for (const [n, html] of Object.entries(pages)) {
  await page.setContent(`<style>${css}</style>${html}`);
  await page.evaluate(() => document.fonts.ready);
  if (n.startsWith('cap')) await page.evaluate(() => {   // never more than two lines
    const box = document.body.lastElementChild, text = box.firstChild;
    if (text.querySelector('br')) text.style.whiteSpace = 'nowrap';
    let size = parseFloat(getComputedStyle(box).fontSize);
    while (text.scrollWidth > box.clientWidth || text.offsetHeight > size * 2.4) box.style.fontSize = --size + 'px';
  });
  await page.screenshot({ path: path.join(out, n + '.png'), omitBackground: true });
}
await br.close();
