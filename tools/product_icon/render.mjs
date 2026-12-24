// Draws the Play icon of the one-time product `trip_video`: the Passport
// style's own cover and paper, a gold globe with a play mark, the red route.
//   node tools/product_icon/render.mjs      (needs `fastlane setup_store_shots`)
// Writes playstore/trip_video-icon.png, 512x512, no transparency, no text.
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import path from "node:path";

const here = path.dirname(fileURLToPath(import.meta.url));
const { chromium } = createRequire(path.join(here, "../store_shots/render.mjs"))("playwright");

// The wavy security print of passport paper.
const waves = (step, amp, len, color, width) => {
  let d = "";
  for (let y = -20; y < 540; y += step) {
    d += `M-10 ${y}`;
    for (let x = -10; x <= 522; x += 6)
      d += `L${x} ${(y + amp * Math.sin((x / len) * 2 * Math.PI + y * 0.045)).toFixed(1)}`;
  }
  return `<path d="${d}" fill="none" stroke="${color}" stroke-width="${width}"/>`;
};

// Globe: centre, radius; meridians as ellipses, parallels as lines.
const X = 256, Y = 226, R = 122;
const meridians = [0.38, 0.76].map((k) => `<ellipse cx="${X}" cy="${Y}" rx="${R * k}" ry="${R}"/>`).join("");
const parallels = [-0.62, 0, 0.62].map((k) => {
  const w = R * Math.sqrt(1 - k * k);
  return `<path d="M${X - w} ${Y + R * k}H${X + w}"/>`;
}).join("");

const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">
<defs>
  <linearGradient id="paper" x1="0" y1="0" x2=".35" y2="1">
    <stop offset="0" stop-color="#FBDCE6"/><stop offset=".5" stop-color="#E4E2F7"/><stop offset="1" stop-color="#C4EBDD"/>
  </linearGradient>
  <linearGradient id="cover" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0" stop-color="#1B2C63"/><stop offset="1" stop-color="#0B1538"/>
  </linearGradient>
  <linearGradient id="gold" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0" stop-color="#FBE3A0"/><stop offset="1" stop-color="#D9A544"/>
  </linearGradient>
  <filter id="shadow" x="-20%" y="-20%" width="140%" height="150%">
    <feDropShadow dx="0" dy="12" stdDeviation="14" flood-color="#1B2C63" flood-opacity=".38"/>
  </filter>
  <clipPath id="book"><rect x="88" y="40" width="336" height="432" rx="34"/></clipPath>
</defs>
<rect width="512" height="512" fill="url(#paper)"/>
${waves(13, 7, 120, "#8C7FC0", 1.3).replace("<path", '<path opacity=".45"')}
<g filter="url(#shadow)"><rect x="88" y="40" width="336" height="432" rx="34" fill="url(#cover)"/></g>
<g clip-path="url(#book)">
  ${waves(12, 5, 90, "#5C74C4", 1).replace("<path", '<path opacity=".28"')}
  <rect x="88" y="40" width="20" height="432" fill="#070E29" opacity=".45"/>
</g>
<g fill="none" stroke="url(#gold)" stroke-width="5">
  <circle cx="${X}" cy="${Y}" r="${R}" stroke-width="8"/>${meridians}
</g>
<g fill="none" stroke="#E9C06A" stroke-width="5">${parallels}</g>
<circle cx="${X}" cy="${Y}" r="62" fill="#101C48"/>
<path d="M236 190v72l60-36z" fill="url(#gold)" stroke="url(#gold)" stroke-width="14" stroke-linejoin="round"/>
<path d="M150 404C196 440 236 372 280 404S342 424 362 396" fill="none" stroke="#E8315B" stroke-width="11" stroke-linecap="round"/>
<g fill="#fff" stroke="#E8315B" stroke-width="8"><circle cx="150" cy="404" r="12"/><circle cx="362" cy="396" r="12"/></g>
</svg>`;

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 512, height: 512 } });
await page.setContent(`<style>body{margin:0}svg{display:block}</style>${svg}`);
await page.screenshot({ path: path.join(here, "../../playstore/trip_video-icon.png") });
await browser.close();
