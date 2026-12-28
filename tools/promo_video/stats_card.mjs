// Draws the "where it's at right now" picture for a post, in the look of the September 2026 update video.
// usage: node stats_card.mjs OUT.png
import { createRequire } from 'module';
import { readFileSync } from 'fs';
import { fileURLToPath } from 'url';
import path from 'path';
const here = path.dirname(fileURLToPath(import.meta.url));
const shots = path.join(here, '../store_shots/');
const { chromium } = createRequire(shots)('playwright');

// Installs and devices: Play Console KPIs of 26 December 2026 (5.4K and 2.59K), rounded down as in the post.
// People and shipped requests: docs/feedback/FEEDBACK.md in the project folder, 28 December 2026.
const eyebrow = 'Six months in';
const stats = [
  ['5K+', 'installs'],
  ['2.5K+', 'active devices'],
  ['18', 'languages supported'],
  ['39', 'people who sent feedback', 'from Brazil to Japan'],
];
const shipped = '15 of their requests';

const font = w => `@font-face{font-family:Inter;font-weight:${w};src:url(data:font/woff2;base64,${readFileSync(path.join(shots, `node_modules/@fontsource/inter/files/inter-latin-${w}-normal.woff2`)).toString('base64')})}`;
const html = `<style>${[400, 600, 700, 900].map(font).join('')}
*{margin:0;box-sizing:border-box}
body{width:1080px;height:1920px;overflow:hidden;font-family:Inter;color:#0B1B2E;display:flex;flex-direction:column;align-items:center;text-align:center;padding-top:308px;
 background:radial-gradient(circle at 540px 560px,#CFDFFC 0,#D9E5FB 560px,#E0EAFD 780px,#E5EDFD 900px,#EAF1FD 1080px,#F1F6FE 1220px,#F8FBFF 1420px)}
b{color:#1567E8;font-weight:inherit}
.eye{font-weight:700;font-size:30px;line-height:40px;letter-spacing:.17em;margin-right:-.17em;text-transform:uppercase;color:#1567E8}
h1{font-weight:900;font-size:84px;line-height:100px;letter-spacing:-.03em;margin-top:22px}
.stats{margin-top:62px}
.row{display:flex;justify-content:center;align-items:center;gap:36px;height:198px}
.n{font-weight:900;font-size:114px;line-height:1;letter-spacing:-.04em;color:#1567E8}
.l{text-align:left;font-weight:600;font-size:40px;line-height:48px;letter-spacing:-.01em}
.l small{display:block;font-weight:400;font-size:30px;line-height:42px;color:#5B6B82;letter-spacing:0}
.ship{margin-top:52px;font-weight:600;font-size:42px;line-height:64px;letter-spacing:-.01em}
.ship div{font-weight:900;font-size:46px;letter-spacing:-.025em}
</style><div class="eye">${eyebrow}</div><h1>Where it's at<br>right <b>now</b></h1>
<div class="stats">${stats.map(([n, l, s]) => `<div class="row"><div class="n">${n}</div><div class="l">${l}${s ? `<small>${s}</small>` : ''}</div></div>`).join('')}</div>
<div class="ship">${shipped}<div>already <b>shipped</b></div></div>`;
const br = await chromium.launch();
const page = await br.newPage({ viewport: { width: 1080, height: 1920 }, deviceScaleFactor: 2 });
await page.setContent(html);
await page.evaluate(() => document.fonts.ready);
await page.screenshot({ path: process.argv[2] });
await br.close();
