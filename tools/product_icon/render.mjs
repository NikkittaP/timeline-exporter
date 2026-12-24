// Draws the Play icon of the one-time product `trip_video`: a play mark inside
// a ring, half of it the red route, on the Passport style's navy and gold.
//   node tools/product_icon/render.mjs      (needs `fastlane setup_store_shots`)
// Writes playstore/trip_video-icon.png, 512x512, no transparency, no text.
//
// Play cuts the picture to a hexagon standing on its point and shows it small.
// Measured on the Console's preview: the hexagon is about 459x496 of the 512,
// its safe zone 357x395. So the background fills the square, everything else
// stays in the safe zone, and there are no thin lines.
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import path from "node:path";

const here = path.dirname(fileURLToPath(import.meta.url));
const { chromium } = createRequire(path.join(here, "../store_shots/render.mjs"))("playwright");

// Ring: centre, radius; the route's ends sit on its diagonal, D from the centre.
const C = 256, R = 146, D = R * Math.SQRT1_2;
const from = `${C - D} ${C + D}`, to = `${C + D} ${C - D}`;

const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" viewBox="0 0 512 512">
<defs>
  <linearGradient id="cover" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0" stop-color="#2A418F"/><stop offset="1" stop-color="#0B1538"/>
  </linearGradient>
  <linearGradient id="gold" gradientUnits="userSpaceOnUse" x1="150" y1="150" x2="370" y2="370">
    <stop offset="0" stop-color="#FFE9A8"/><stop offset="1" stop-color="#E9B550"/>
  </linearGradient>
</defs>
<rect width="512" height="512" fill="url(#cover)"/>
<path d="M${from}A${R} ${R} 0 0 0 ${to}" fill="none" stroke="url(#gold)" stroke-width="22"/>
<path d="M${from}A${R} ${R} 0 0 1 ${to}" fill="none" stroke="#FF3D68" stroke-width="26"/>
<g fill="#fff" stroke="#FF3D68" stroke-width="15">
  <circle cx="${C - D}" cy="${C + D}" r="22"/><circle cx="${C + D}" cy="${C - D}" r="22"/>
</g>
<path d="M208 190v132l114-66z" fill="url(#gold)" stroke="url(#gold)" stroke-width="24" stroke-linejoin="round"/>
</svg>`;

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 512, height: 512 } });
await page.setContent(`<style>body{margin:0}svg{display:block}</style>${svg}`);
await page.screenshot({ path: path.join(here, "../../playstore/trip_video-icon.png") });
await browser.close();
