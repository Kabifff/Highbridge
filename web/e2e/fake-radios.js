// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Simulated radios for browser tests: navigator.serial and navigator.bluetooth stand-ins that answer like a
// MeshCore companion (firmware 1.18 companion protocol) and a Meshtastic radio (protobufs) at the byte level,
// so Highbridge's real link and radio code runs unchanged. Loaded before the page by web/e2e/run.mjs.
(() => {
  const te = new TextEncoder(), td = new TextDecoder();
  const le16 = v => [v & 255, (v >>> 8) & 255];
  const le32 = v => [v & 255, (v >>> 8) & 255, (v >>> 16) & 255, (v >>> 24) & 255];
  const fixed = (s, n) => { const o = new Array(n).fill(0); te.encode(s).slice(0, n).forEach((b, i) => o[i] = b); return o; };
  const u32 = (b, o) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24)) >>> 0;
  const cstr = (b, o, n) => { let e = o; while (e < o + n && e < b.length && b[e] !== 0) e++; return td.decode(new Uint8Array(b.slice(o, e))); };
  const now = () => Math.floor(Date.now() / 1000);
  const F = window.__fake = { log: [], usb: 'meshcore', ble: 'meshcore' };
  const log = s => F.log.push(s);

  // ---------------- MeshCore companion ----------------
  class MeshCoreFake {
    constructor(name) {
      this.name = name; this.out = () => {}; this.sent = []; this.inbox = []; this.rx = [];
      this.pub = Array.from({ length: 32 }, (_, i) => 0xA0 + i);
      this.channels = { 0: { name: 'Public', secret: new Array(16).fill(0) } };
      this.contacts = [{ key: Array.from({ length: 32 }, (_, i) => 0x10 + i), type: 1, name: 'Alice Riverside' },
                       { key: Array.from({ length: 32 }, (_, i) => 0x40 + i), type: 2, name: 'Cathedral Hill Repeater' }];
    }
    selfInfo() { return [5, 1, 22, 22, ...this.pub, ...le32(44953700), ...le32(-93090000), 0, 0, 0, 0, ...le32(910525), ...le32(62500), 7, 5, ...te.encode(this.name)]; }
    handle(f) {
      const c = f[0];
      log('mc<' + c);
      switch (c) {
        case 1: return [this.selfInfo()];
        case 22: return [[13, 14, 175, 40, ...le32(123456), ...fixed(this.name.startsWith('Whisper') ? '08-Nov-2026' : '29 Nov 2026', 12), ...fixed('Heltec V4', 40), ...fixed(this.name.startsWith('Whisper') ? '1.5.1' : 'v1.18.0', 20), 0, 0]];
        case 6: return [[0]];
        case 5: return [[9, ...le32(now())]];
        case 4: return [[2, ...le32(this.contacts.length)], ...this.contacts.map(k =>
          [3, ...k.key, k.type, 0, 1, ...new Array(64).fill(0), ...fixed(k.name, 32), ...le32(now() - 120), ...le32(0), ...le32(0), ...le32(now())]), [4, ...le32(0)]];
        case 31: { const i = f[1]; if (i >= 8) return [[1, 2]]; const ch = this.channels[i];
          return [[18, i, ...fixed(ch ? ch.name : '', 32), ...(ch ? ch.secret : new Array(16).fill(0))]]; }
        case 32: { const i = f[1]; const name = cstr(f, 2, 32); this.channels[i] = { name, secret: f.slice(34, 50) }; if (!name) delete this.channels[i]; log('mc set channel ' + i + ' ' + name); return [[0]]; }
        case 10: return [this.inbox.length ? this.inbox.shift() : [10]];
        case 3: { const text = td.decode(new Uint8Array(f.slice(7))); this.sent.push({ channel: f[2], text }); log('mc sent ch' + f[2] + ': ' + text); return [[0]]; }
        case 2: { const text = td.decode(new Uint8Array(f.slice(13))); this.sent.push({ to: f.slice(7, 13), text }); const ack = 0x1234567 + this.sent.length;
          setTimeout(() => this.push([0x82, ...le32(ack), ...le32(420)]), 300); return [[6, 0, ...le32(ack), ...le32(5000)]]; }
        case 8: this.name = td.decode(new Uint8Array(f.slice(1))); return [[0]];
        case 20: return [[12, ...le16(4012), ...le32(120), ...le32(1024)]];
        case 7: return [[0]];
        case 40: return [[21, ...te.encode('gps:0')]];
        case 43: return [[23, ...le32(0), ...le32(1000)]];
        case 59: return [[25, 0x1e, 0]];
        case 64: return [[28]];
        case 66: return [[29, ...te.encode('Unknown command')]];
        default: return [[1, 1]];
      }
    }
    push(frame) { this.out(frame); }
    /** A channel message from someone else arrives. */
    channelMessage(idx, from, text) { this.inbox.push([17, 24, 0, 0, idx, 1, 0, ...le32(now()), ...te.encode(from + ': ' + text)]); this.push([0x83]); }
    directMessage(fromIdx, text) { this.inbox.push([16, 24, 0, 0, ...this.contacts[fromIdx].key.slice(0, 6), 0, 0, ...le32(now()), ...te.encode(text)]); this.push([0x83]); }
  }

  // ---------------- Meshtastic ----------------
  const pb = {
    varint(n) { const o = []; let v = BigInt.asUintN(64, BigInt(n)); do { let b = Number(v & 0x7fn); v >>= 7n; if (v) b |= 0x80; o.push(b); } while (v); return o; },
    key(f, wt) { return pb.varint((f << 3) | wt); },
    u(f, n) { return [...pb.key(f, 0), ...pb.varint(n)]; },
    fx32(f, n) { return [...pb.key(f, 5), ...le32(n)]; },
    bytes(f, a) { return [...pb.key(f, 2), ...pb.varint(a.length), ...a]; },
    str(f, s) { return pb.bytes(f, [...te.encode(s)]); },
    msg(f, ...parts) { return pb.bytes(f, parts.flat()); },
    decode(b) {
      let i = 0; const out = {};
      while (i < b.length) {
        let key = 0, s = 0, x;
        do { x = b[i++]; key |= (x & 0x7f) << s; s += 7; } while (x & 0x80);
        const f = key >>> 3, wt = key & 7; let v;
        if (wt === 0) { let n = 0n, sh = 0n; do { x = b[i++]; n |= BigInt(x & 0x7f) << sh; sh += 7n; } while (x & 0x80); v = Number(BigInt.asUintN(32, n)); }
        else if (wt === 5) { v = u32(b, i); i += 4; }
        else if (wt === 1) { i += 8; v = 0; }
        else if (wt === 2) { let len = 0, sh = 0; do { x = b[i++]; len |= (x & 0x7f) << sh; sh += 7; } while (x & 0x80); v = b.slice(i, i + len); i += len; }
        (out[f] = out[f] || []).push(v);
      }
      return out;
    },
  };
  const W7_KEY = [0x88,0xce,0x3a,0x56,0xbb,0xbf,0x89,0x36,0x11,0x26,0x6e,0x0d,0x6b,0x24,0x92,0x74,0x87,0x85,0xac,0xe4,0xcf,0x12,0x09,0x47,0x8c,0x4e,0x40,0x9b,0x7b,0x2a,0x87,0xec];

  class MeshtasticFake {
    constructor(name) { this.name = name; this.me = 0x1a2b3c4d; this.out = () => {}; this.sent = []; }
    node(num, id, long, short) { return pb.msg(4, pb.u(1, num), pb.msg(2, pb.str(1, id), pb.str(2, long), pb.str(3, short)), pb.fx32(5, now() - 60)); }
    handle(t) {
      const m = pb.decode(t);
      if (m[3]) {
        const id = m[3][0]; log('mt want_config ' + id);
        this.out(pb.msg(3, pb.u(1, this.me)));
        this.out(pb.msg(13, pb.str(1, '2.7.15'), pb.u(5, 1)));
        this.out(this.node(this.me, '!1a2b3c4d', this.name, 'HBT'));
        this.out(this.node(0x0badcafe, '!0badcafe', 'West 7th Relay', 'W7R'));
        this.out(this.node(0x00c0ffee, '!00c0ffee', 'Harriet Island', 'HI'));
        this.out(pb.msg(10, pb.u(1, 0), pb.msg(2, pb.bytes(2, [1]), pb.str(3, '')), pb.u(3, 1)));
        this.out(pb.msg(10, pb.u(1, 1), pb.msg(2, pb.bytes(2, W7_KEY), pb.str(3, 'West7th')), pb.u(3, 2)));
        this.out(pb.u(7, id));
      }
      if (m[1]) {
        const p = pb.decode(m[1][0]); const d = p[4] ? pb.decode(p[4][0]) : {};
        const pid = p[6] ? p[6][0] : 0;
        if (d[1] && d[1][0] === 1) {
          const text = td.decode(new Uint8Array(d[2][0])); this.sent.push({ to: p[2] ? p[2][0] : 0, channel: p[3] ? p[3][0] : 0, text }); log('mt sent: ' + text);
          if (p[10] && p[10][0]) setTimeout(() => this.out(pb.msg(2, pb.fx32(1, p[2] && p[2][0] !== 0xffffffff ? p[2][0] : this.me), pb.fx32(2, this.me),
            pb.msg(4, pb.u(1, 5), pb.bytes(2, []), pb.fx32(6, pid)), pb.fx32(6, (Math.random() * 0xffffffff) >>> 0))), 300);
        }
      }
    }
    text(from, channel, text, to = 0xffffffff) {
      this.out(pb.msg(2, pb.fx32(1, from), pb.fx32(2, to), pb.u(3, channel), pb.msg(4, pb.u(1, 1), pb.bytes(2, [...te.encode(text)])),
        pb.fx32(6, (Math.random() * 0xffffffff) >>> 0), pb.fx32(7, now()), pb.u(9, 2), pb.u(15, 3)));
    }
  }

  // ---------------- USB (Web Serial) ----------------
  class FakePort extends EventTarget {
    constructor() { super(); this.readable = null; this.writable = null; }
    getInfo() { return { usbVendorId: 0x10c4, usbProductId: 0xea60 }; }
    async open() {
      if (this.readable) throw new DOMException('The port is already open.', 'InvalidStateError');
      const radio = this.radio = F.usb === 'meshtastic' ? (F.mt = F.mt || new MeshtasticFake('Test Base')) : (F.mc = F.mc || new MeshCoreFake('Highbridge Desk'));
      let ctl; this.readable = new ReadableStream({ start: c => { ctl = c; } });
      const send = bytes => { try { ctl.enqueue(new Uint8Array(bytes)); } catch (e) {} };
      if (radio instanceof MeshtasticFake) {
        radio.out = p => send([0x94, 0xc3, p.length >> 8, p.length & 255, ...p]);
        let st = 0, len = 0, buf = [];
        this.writable = new WritableStream({ write: chunk => { for (const b of chunk) {
          if (st === 0) st = b === 0x94 ? 1 : 0; else if (st === 1) st = b === 0xc3 ? 2 : 0; else if (st === 2) { len = b << 8; st = 3; }
          else if (st === 3) { len |= b; buf = []; st = len ? 4 : 0; } else { buf.push(b); if (buf.length === len) { st = 0; radio.handle(buf); } } } } });
      } else {
        radio.out = f => send([0x3e, ...le16(f.length), ...f]);
        let st = 0, len = 0, buf = [];
        this.writable = new WritableStream({ write: chunk => { for (const b of chunk) {
          if (st === 0) { if (b === 0x3c) st = 1; } else if (st === 1) { len = b; st = 2; } else if (st === 2) { len |= b << 8; buf = []; st = 3; }
          else { buf.push(b); if (buf.length === len) { st = 0; radio.handle(buf).forEach(r => radio.out(r)); } } } } });
      }
      log('usb open ' + F.usb);
    }
    async setSignals() {}
    async close() { this.readable = null; this.writable = null; log('usb close'); }
  }
  const port = new FakePort();
  Object.defineProperty(navigator, 'serial', { configurable: true, value: { requestPort: async () => port, getPorts: async () => [port], addEventListener() {} } });

  // ---------------- Bluetooth (Web Bluetooth) ----------------
  if (!F.noBluetooth && !navigator.userAgent.includes('Firefox/')) {
    const MT = '6ba1b218-15a8-461f-9fa8-5dcae273eafd', NUS = '6e400001-b5a3-f393-e0a9-e50e24dcca9e';
    class Char extends EventTarget {
      constructor(uuid, onWrite, onRead) { super(); this.uuid = uuid; this.properties = { write: true, notify: true, read: true }; this.onWrite = onWrite; this.onRead = onRead; }
      async writeValueWithResponse(v) { const a = [...new Uint8Array(v.buffer || v, v.byteOffset || 0, v.byteLength)]; this.onWrite && this.onWrite(a); }
      async writeValueWithoutResponse(v) { return this.writeValueWithResponse(v); }
      async readValue() { const a = this.onRead ? this.onRead() : []; return new DataView(new Uint8Array(a).buffer); }
      async startNotifications() { return this; }
      notify(a) { const v = new DataView(new Uint8Array(a).buffer); const ev = new Event('characteristicvaluechanged'); Object.defineProperty(ev, 'target', { value: { value: v } }); this.dispatchEvent(ev); }
    }
    const makeDevice = kind => {
      const dev = new EventTarget();
      dev.id = 'fake-' + kind;
      const services = {};
      if (kind === 'meshtastic') {
        const radio = F.mtBle = new MeshtasticFake('Highbridge Pocket');
        const queue = [];
        const fromNum = new Char('ed9da18c-a800-4f66-a670-aa7547e34453');
        radio.out = p => { queue.push(p); fromNum.notify(le32(queue.length)); };
        services[MT] = { 'f75c76d2-129e-4dad-a1dd-7866124401e7': new Char('to', a => radio.handle(a)),
                         '2c55e69e-4993-11ed-b878-0242ac120002': new Char('from', null, () => queue.length ? queue.shift() : []),
                         'ed9da18c-a800-4f66-a670-aa7547e34453': fromNum };
        dev.name = 'Meshtastic_c3d4';
      } else {
        const radio = F.mcBle = new MeshCoreFake(kind === 'whisper' ? 'Whisper-7Q2K' : 'MeshCore-Pocket');
        const tx = new Char('tx');
        radio.out = f => setTimeout(() => tx.notify(f), 5);
        services[NUS] = { '6e400002-b5a3-f393-e0a9-e50e24dcca9e': new Char('rx', a => radio.handle(a).forEach(r => radio.out(r))),
                          '6e400003-b5a3-f393-e0a9-e50e24dcca9e': tx };
        dev.name = radio.name;
      }
      dev.gatt = {
        connected: false,
        async connect() { this.connected = true; log('ble connect ' + kind); return this; },
        disconnect() { this.connected = false; dev.dispatchEvent(new Event('gattserverdisconnected')); },
        async getPrimaryService(uuid) {
          const s = services[uuid]; if (!s) throw new DOMException('No Services matching UUID found in Device.', 'NotFoundError');
          return { uuid, async getCharacteristic(c) { const ch = s[c]; if (!ch) throw new DOMException('No Characteristics matching UUID', 'NotFoundError'); return ch; } };
        },
      };
      return dev;
    };
    Object.defineProperty(navigator, 'bluetooth', { configurable: true, value: {
      requestDevice: async () => makeDevice(F.ble), getAvailability: async () => true, addEventListener() {} } });
  }
})();
