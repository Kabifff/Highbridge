// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Drives the built web app (web/build/dist/wasmJs/productionExecutable) in Firefox and Chromium with simulated radios
// (fake-radios.js), checking that USB and Bluetooth connections, sending and receiving work end to end.
//   cd web/e2e && npm install && npx playwright install firefox chromium && node run.mjs
// Screens are drawn on a canvas, so the test clicks by position at a fixed 1280×800 window.
import { chromium, firefox } from 'playwright';
import { createServer } from 'node:http';
import { readFile, mkdir } from 'node:fs/promises';
import { extname, join, resolve } from 'node:path';

const dist = resolve(process.env.HB_DIST || '../build/dist/wasmJs/productionExecutable');
const out = resolve('out');
await mkdir(out, { recursive: true });
const types = { '.html': 'text/html', '.js': 'text/javascript', '.mjs': 'text/javascript', '.wasm': 'application/wasm', '.png': 'image/png', '.json': 'application/json', '.webmanifest': 'application/manifest+json' };
const server = createServer(async (req, res) => {
  const p = join(dist, decodeURIComponent(new URL(req.url, 'http://x').pathname).replace(/\/$/, '/index.html'));
  try { const body = await readFile(p); res.writeHead(200, { 'content-type': types[extname(p)] || 'application/octet-stream' }); res.end(body); }
  catch { res.writeHead(404); res.end('not found'); }
});
await new Promise(r => server.listen(0, '127.0.0.1', r));
const url = `http://127.0.0.1:${server.address().port}/`;

const nav = { radios: [40, 95], chats: [40, 155], nodes: [40, 215], channels: [40, 275], settings: [40, 335] };
const failures = [];
const check = (name, ok, detail = '') => { console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' ' + detail}`); if (!ok) failures.push(name); };
const wait = (page, ms) => page.waitForTimeout(ms);
async function until(page, fn, ms = 15000, arg) {
  const end = Date.now() + ms;
  while (Date.now() < end) { if (await page.evaluate(fn, arg).catch(() => false)) return true; await wait(page, 250); }
  return false;
}

async function run(engine, launch) {
  const browser = await launch();
  // ONLY=late-ble simulates an extension becoming available after the first render.
  const lateBle = engine === 'late-ble';
  const page = await browser.newPage({ viewport: { width: 1280, height: 800 },
    ...(lateBle ? { userAgent: 'Mozilla/5.0 (iPad; CPU OS 18_2 like Mac OS X) AppleWebKit/605.1.15 Version/18.2 Mobile/15E148 Safari/604.1' } : {}) });
  const errors = [];
  let bridgeLoaded = false;
  page.on('response', response => {
    if (new URL(response.url()).pathname.endsWith('/west_seventh.png') && response.ok()) bridgeLoaded = true;
  });
  page.on('pageerror', e => errors.push(e.message));
  page.on('console', m => { if (m.text().startsWith('Highbridge:')) console.log('   [' + engine + '] ' + m.text()); });
  if (lateBle) await page.addInitScript(() => Object.defineProperty(navigator, 'bluetooth', { configurable: true, value: undefined }));
  else await page.addInitScript({ path: 'fake-radios.js' });
  await page.goto(url);
  check(`${engine}: app loads`, await until(page, () => !document.getElementById('loading'), 30000));
  await wait(page, 1500);
  await page.screenshot({ path: `${out}/${engine}-1-radios.png` });
  if (lateBle) {
    await page.evaluate(await readFile('fake-radios.js', 'utf8'));
    await page.evaluate(() => { window.__fake.ble = 'meshtastic'; });
    await page.mouse.click(790, 295);
    check('Bluetooth available after first render', await until(page, () => window.__fake.log.some(l => l.startsWith('mt want_config'))));
    check('no page errors', !errors.length, errors.join(' | '));
    return browser.close();
  }

  // USB: MeshCore companion in Chromium, Meshtastic in Firefox (both kinds are tried across the two runs).
  const usbKind = engine === 'firefox' ? 'meshtastic' : 'meshcore';
  await page.evaluate(k => { window.__fake.usb = k; }, usbKind);
  await page.mouse.click(334, 295); // Connect by USB
  const connected = await until(page, k => (window.__fake.log || []).some(l => l.startsWith(k === 'meshcore' ? 'mc<31' : 'mt want_config')), 20000, usbKind);
  check(`${engine}: USB ${usbKind} radio detected and connected`, connected, JSON.stringify((await page.evaluate(() => window.__fake.log)).slice(-8)));
  await wait(page, 3000);
  await page.screenshot({ path: `${out}/${engine}-2-usb-connected.png` });

  // Bluetooth (Chromium only): a Meshtastic radio alongside the USB MeshCore one.
  if (engine !== 'firefox') {
    await page.evaluate(() => { window.__fake.ble = 'meshtastic'; });
    await page.mouse.click(790, 295); // Connect by Bluetooth
    check(`${engine}: Bluetooth Meshtastic radio connected`, await until(page, () => (window.__fake.log || []).some(l => l.startsWith('mt want_config')), 20000));
    await wait(page, 3000);
    await page.screenshot({ path: `${out}/${engine}-3-bluetooth.png` });
  }

  // Chats: open the first channel, send a message, receive one.
  await page.mouse.click(...nav.chats);
  await wait(page, 1200);
  await page.screenshot({ path: `${out}/${engine}-4-chats.png` });
  check(`${engine}: High Bridge artwork loaded`, bridgeLoaded);
  // The 340px list includes a 109px panorama and 8px of vertical padding above the filters.
  await page.mouse.click(250, 257);
  await wait(page, 1200);
  await page.mouse.click(700, 728);
  await wait(page, 400);
  const text = `Hello from ${engine} on the High Bridge`;
  await page.keyboard.type(text, { delay: Number(process.env.TYPE_DELAY || 60) });
  await page.keyboard.press('Enter');
  const sent = await until(page, t => [window.__fake.mc, window.__fake.mt, window.__fake.mcBle, window.__fake.mtBle].some(r => r && r.sent.some(s => s.text.includes(t))), 10000, text);
  check(`${engine}: message sent through the radio`, sent);
  await page.evaluate(k => {
    if (k === 'meshcore') { window.__fake.mc.channelMessage(0, 'Alice Riverside', 'Hi! Heard you from Cherokee Park'); window.__fake.mtBle && window.__fake.mtBle.text(0x0badcafe, 1, 'West 7th says hi over Bluetooth'); }
    else window.__fake.mt.text(0x0badcafe, 0, 'Hi! Heard you from Cherokee Park');
  }, usbKind);
  await wait(page, 2500);
  const saved = await page.evaluate(() => localStorage.getItem('highbridge.messages.v1') || '');
  check(`${engine}: received message stored`, saved.includes('Heard you from Cherokee Park'), saved.slice(0, 300));
  check(`${engine}: sent message stored`, saved.includes(text));
  if (usbKind === 'meshtastic') check(`${engine}: Meshtastic delivery confirmed`, await until(page, () => (localStorage.getItem('highbridge.messages.v1') || '').includes('"st":"delivered"'), 8000));
  await page.screenshot({ path: `${out}/${engine}-5-thread.png` });

  for (const [name, xy] of Object.entries({ nodes: nav.nodes, channels: nav.channels, settings: nav.settings })) {
    await page.mouse.click(...xy); await wait(page, 1200);
    await page.screenshot({ path: `${out}/${engine}-6-${name}.png` });
    // The first node's own page (a click on its name).
    if (name === 'nodes') { await page.mouse.click(450, 253); await wait(page, 1200); await page.screenshot({ path: `${out}/${engine}-6-node-page.png` }); }
  }
  // Join a private MeshCore channel that already exists, by its name and secret: it goes in the first free slot.
  if (engine !== 'firefox') {
    const secret = '00112233445566778899aabbccddeeff';
    await page.mouse.click(...nav.channels); await wait(page, 1200);
    await page.mouse.click(500, 601); await wait(page, 800); // open "Join by name and key"
    await page.mouse.move(700, 600); await page.mouse.wheel(0, 3000); await wait(page, 800);
    await page.mouse.click(460, 575); await wait(page, 400); await page.keyboard.type('Block Club', { delay: 60 });
    await page.mouse.click(890, 575); await wait(page, 400); await page.keyboard.type(secret, { delay: 60 });
    await page.screenshot({ path: `${out}/${engine}-6-join.png` });
    await page.mouse.click(293, 652);
    check(`${engine}: private channel joined by name and secret`, await until(page, s => { const c = window.__fake.mc.channels[1]; return !!c && c.name === 'Block Club' && c.secret.map(b => b.toString(16).padStart(2, '0')).join('') === s; }, 10000, secret),
      JSON.stringify(await page.evaluate(() => window.__fake.mc.channels)));
    await wait(page, 1500);
    await page.screenshot({ path: `${out}/${engine}-6-joined.png` });
  }
  // WhisperOS over Bluetooth replaces the USB MeshCore radio (one radio per protocol) and is labelled as WhisperOS.
  if (engine !== 'firefox') {
    await page.mouse.click(...nav.radios); await wait(page, 800);
    await page.evaluate(() => { window.__fake.ble = 'whisper'; });
    await page.mouse.click(790, 295);
    check(`${engine}: Bluetooth WhisperOS radio connected`, await until(page, () => (window.__fake.log || []).includes('ble connect whisper') && window.__fake.mcBle && window.__fake.mcBle.sent !== undefined && (window.__fake.log || []).filter(l => l === 'mc<10').length >= 2, 20000));
    await wait(page, 2500);
    await page.screenshot({ path: `${out}/${engine}-7-whisperos.png` });
  }
  check(`${engine}: no page errors`, errors.length === 0, errors.join(' | '));
  await browser.close();
}

const chromeArgs = { executablePath: process.env.CHROME_PATH || undefined, args: ['--enable-unsafe-swiftshader'] };
const firefoxPrefs = { firefoxUserPrefs: { 'webgl.force-enabled': true }, headless: process.env.HEADED !== '1' };
try {
  if (process.env.ONLY === 'late-ble') await run('late-ble', () => chromium.launch(chromeArgs));
  if (!process.env.ONLY || process.env.ONLY === 'chromium') await run('chromium', () => chromium.launch(chromeArgs));
  if (!process.env.ONLY || process.env.ONLY === 'firefox') await run('firefox', () => firefox.launch(firefoxPrefs));
} finally { server.close(); }
console.log(failures.length ? `\n${failures.length} FAILED` : '\nALL PASSED');
process.exit(failures.length ? 1 : 0);
