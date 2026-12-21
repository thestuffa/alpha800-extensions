// A small ADB client over WebUSB: connect with an RSA key kept in this browser, run a command, install an APK.
// Protocol: https://android.googlesource.com/platform/packages/modules/adb/+/HEAD/protocol.txt

const CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43,
  WRTE = 0x45545257;
const VERSION = 0x01000001;
const MAX_PAYLOAD = 256 * 1024;
const AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;
export const USB_FILTER = { classCode: 0xff, subclassCode: 0x42, protocolCode: 0x01 };

const text = new TextEncoder();
const untext = new TextDecoder();

// RSA key, made once per browser and kept in localStorage. The bike computer asks once to allow it.

const KEY = "alpha800-installer-adbkey";

function b64urlToBigInt(s) {
  const bin = atob(s.replace(/-/g, "+").replace(/_/g, "/"));
  let hex = "";
  for (let i = 0; i < bin.length; i++) hex += bin.charCodeAt(i).toString(16).padStart(2, "0");
  return BigInt("0x" + hex);
}

function bigIntToBytes(value, length, littleEndian) {
  const out = new Uint8Array(length);
  for (let i = 0; i < length; i++) {
    out[littleEndian ? i : length - 1 - i] = Number(value & 0xffn);
    value >>= 8n;
  }
  return out;
}

function modPow(base, exponent, modulus) {
  let result = 1n;
  base %= modulus;
  while (exponent > 0n) {
    if (exponent & 1n) result = (result * base) % modulus;
    base = (base * base) % modulus;
    exponent >>= 1n;
  }
  return result;
}

export async function loadKey() {
  let jwk = JSON.parse(localStorage.getItem(KEY) || "null");
  if (!jwk) {
    const pair = await crypto.subtle.generateKey({ name: "RSASSA-PKCS1-v1_5", modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]), hash: "SHA-1" }, true, ["sign", "verify"]);
    jwk = await crypto.subtle.exportKey("jwk", pair.privateKey);
    localStorage.setItem(KEY, JSON.stringify(jwk));
  }
  return { n: b64urlToBigInt(jwk.n), d: b64urlToBigInt(jwk.d), e: b64urlToBigInt(jwk.e) };
}

// The device's token is used as a SHA-1 digest: PKCS#1 v1.5 padding around it, then the private key.
const SHA1_PREFIX = [0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14];

export function sign(key, token) {
  const em = new Uint8Array(256);
  em[1] = 0x01;
  const t = SHA1_PREFIX.length + token.length;
  em.fill(0xff, 2, 256 - t - 1);
  em[256 - t - 1] = 0;
  em.set(SHA1_PREFIX, 256 - t);
  em.set(token, 256 - token.length);
  let m = 0n;
  for (const b of em) m = (m << 8n) | BigInt(b);
  return bigIntToBytes(modPow(m, key.d, key.n), 256, false);
}

// Android's RSAPublicKey struct: word count, -1/n mod 2^32, n and (2^2048)^2 mod n as little-endian words, e.
export function publicKey(key, name) {
  const out = new Uint8Array(524);
  const view = new DataView(out.buffer);
  view.setUint32(0, 64, true);
  const n0 = key.n & 0xffffffffn;
  let inv = n0;
  for (let i = 0; i < 5; i++) inv = (inv * (2n - n0 * inv)) & 0xffffffffn;
  view.setUint32(4, Number((0x100000000n - inv) & 0xffffffffn), true);
  out.set(bigIntToBytes(key.n, 256, true), 8);
  out.set(bigIntToBytes((1n << 4096n) % key.n, 256, true), 264);
  view.setUint32(520, Number(key.e), true);
  let bin = "";
  for (const b of out) bin += String.fromCharCode(b);
  return text.encode(btoa(bin) + " " + name + "\0");
}

// USB transport.

export class Adb {
  constructor(device, endpointIn, endpointOut, packetSize) {
    this.device = device;
    this.in = endpointIn;
    this.out = endpointOut;
    this.packetSize = packetSize;
    this.maxPayload = 4096;
    this.nextId = 1;
    this.streams = new Map();
    this.waiting = null;
    this.closed = false;
    this.sending = Promise.resolve();
  }

  /** Opens the device's ADB interface and authenticates. onPrompt() is called when the rider must tap Allow. */
  static async connect(device, onPrompt) {
    await device.open();
    let found = null;
    for (const config of device.configurations) {
      for (const iface of config.interfaces) {
        for (const alt of iface.alternates) {
          if (alt.interfaceClass === 0xff && alt.interfaceSubclass === 0x42 && alt.interfaceProtocol === 0x01) {
            found = { config, iface, alt };
          }
        }
      }
    }
    if (!found) throw new Error("This USB device has no ADB interface. Is USB debugging on?");
    if (!device.configuration || device.configuration.configurationValue !== found.config.configurationValue) {
      await device.selectConfiguration(found.config.configurationValue);
    }
    try {
      await device.claimInterface(found.iface.interfaceNumber);
    } catch (e) {
      throw new Error("The device is busy. Close other Android tools on this computer (run \"adb kill-server\") "
        + "and try again.");
    }
    if (found.alt.alternateSetting !== 0) {
      await device.selectAlternateInterface(found.iface.interfaceNumber, found.alt.alternateSetting);
    }
    const epIn = found.alt.endpoints.find(e => e.type === "bulk" && e.direction === "in");
    const epOut = found.alt.endpoints.find(e => e.type === "bulk" && e.direction === "out");
    const adb = new Adb(device, epIn.endpointNumber, epOut.endpointNumber, epOut.packetSize);
    adb.readLoop();
    await adb.handshake(onPrompt);
    return adb;
  }

  async close() {
    this.closed = true;
    try { await this.device.close(); } catch (e) { /* already gone */ }
  }

  /** Queues a message: a header and its payload must go out back to back. */
  send(command, arg0, arg1, payload = new Uint8Array(0)) {
    const sent = this.sending.then(() => this.write(command, arg0, arg1, payload));
    this.sending = sent.catch(() => {});
    return sent;
  }

  async write(command, arg0, arg1, payload) {
    const header = new Uint8Array(24);
    const view = new DataView(header.buffer);
    let sum = 0;
    for (const b of payload) sum = (sum + b) >>> 0;
    view.setUint32(0, command, true);
    view.setUint32(4, arg0, true);
    view.setUint32(8, arg1, true);
    view.setUint32(12, payload.length, true);
    view.setUint32(16, sum, true);
    view.setUint32(20, (command ^ 0xffffffff) >>> 0, true);
    await this.device.transferOut(this.out, header);
    if (payload.length) {
      await this.device.transferOut(this.out, payload);
      // WebUSB doesn't end a transfer that fills whole packets; adbd waits for that zero-length packet.
      if (payload.length % this.packetSize === 0) await this.device.transferOut(this.out, new Uint8Array(0));
    }
  }

  async receive(length) {
    const parts = [];
    let got = 0;
    while (got < length) {
      const r = await this.device.transferIn(this.in, length - got);
      if (r.status !== "ok") throw new Error("USB read failed: " + r.status);
      const chunk = new Uint8Array(r.data.buffer, r.data.byteOffset, r.data.byteLength);
      if (!chunk.length) continue;
      parts.push(chunk);
      got += chunk.length;
    }
    if (parts.length === 1) return parts[0];
    const out = new Uint8Array(got);
    let at = 0;
    for (const p of parts) { out.set(p, at); at += p.length; }
    return out;
  }

  async readLoop() {
    try {
      while (!this.closed) {
        const header = await this.receive(24);
        const view = new DataView(header.buffer, header.byteOffset, 24);
        const message = { command: view.getUint32(0, true), arg0: view.getUint32(4, true),
          arg1: view.getUint32(8, true), data: new Uint8Array(0) };
        const length = view.getUint32(12, true);
        if (length) message.data = await this.receive(length);
        this.dispatch(message);
      }
    } catch (e) {
      this.closed = true;
      const error = new Error("The bike computer was disconnected.");
      if (this.waiting) this.waiting.reject(error);
      for (const stream of this.streams.values()) stream.fail(error);
    }
  }

  dispatch(m) {
    if (m.command === CNXN || m.command === AUTH) {
      const w = this.waiting;
      this.waiting = null;
      if (w) w.resolve(m);
      return;
    }
    const stream = this.streams.get(m.arg1);
    if (!stream) {
      if (m.command === WRTE) this.send(CLSE, 0, m.arg0);
      return;
    }
    if (m.command === OKAY) stream.okay(m.arg0);
    else if (m.command === WRTE) {
      stream.output.push(m.data);
      this.send(OKAY, stream.localId, m.arg0);
    } else if (m.command === CLSE) {
      this.streams.delete(stream.localId);
      stream.finish();
    }
  }

  next() {
    return new Promise((resolve, reject) => { this.waiting = { resolve, reject }; });
  }

  async handshake(onPrompt) {
    const key = await loadKey();
    let reply = this.next();
    await this.send(CNXN, VERSION, MAX_PAYLOAD, text.encode("host::alpha800-installer\0"));
    let m = await reply;
    let sentSignature = false;
    while (m.command === AUTH && m.arg0 === AUTH_TOKEN) {
      reply = this.next();
      if (!sentSignature) {
        sentSignature = true;
        await this.send(AUTH, AUTH_SIGNATURE, 0, sign(key, m.data));
      } else {
        // The device doesn't know this browser's key yet: it asks the rider.
        onPrompt && onPrompt();
        await this.send(AUTH, AUTH_RSAPUBLICKEY, 0, publicKey(key, "alpha800-installer"));
      }
      m = await reply;
    }
    if (m.command !== CNXN) throw new Error("The bike computer refused the connection.");
    this.maxPayload = Math.min(MAX_PAYLOAD, m.arg1);
    this.banner = untext.decode(m.data);
  }

  /** Runs a service ("exec:…", "shell:…"), writes input if given, and returns everything it printed. */
  async run(service, input, onProgress) {
    if (this.closed) throw new Error("The bike computer was disconnected.");
    const localId = this.nextId++;
    const stream = new Stream(localId);
    this.streams.set(localId, stream);
    const opened = stream.waitOkay();
    await this.send(OPEN, localId, 0, text.encode(service + "\0"));
    await opened;
    if (input) {
      for (let at = 0; at < input.length; at += this.maxPayload) {
        const chunk = input.subarray(at, Math.min(input.length, at + this.maxPayload));
        const acked = stream.waitOkay();
        await this.send(WRTE, localId, stream.remoteId, chunk);
        await acked;
        onProgress && onProgress(Math.min(input.length, at + chunk.length) / input.length);
      }
    }
    await stream.done;
    await this.send(CLSE, localId, stream.remoteId);
    return untext.decode(concat(stream.output));
  }

  /** Installed packages and their versionCode: Map name → number (0 if the device doesn't say). */
  async packages() {
    const out = await this.run("shell:pm list packages --show-versioncode");
    const installed = new Map();
    for (const line of out.split("\n")) {
      const m = line.trim().match(/^package:(\S+)(?:\s+versionCode:(\d+))?/);
      if (m) installed.set(m[1], Number(m[2] || 0));
    }
    return installed;
  }

  /** Installs or updates an APK. Returns the package manager's answer; throws when it isn't "Success". */
  async install(apk, onProgress) {
    const out = (await this.run("exec:cmd package install -r -S " + apk.length, apk, onProgress)).trim();
    if (!/Success/.test(out)) throw new Error(friendlyInstallError(out));
    return out;
  }
}

class Stream {
  constructor(localId) {
    this.localId = localId;
    this.remoteId = 0;
    this.output = [];
    this.okayWaiter = null;
    this.done = new Promise((resolve, reject) => { this.finish = resolve; this.fail = reject; });
    this.done.catch(() => {});
  }

  waitOkay() {
    return new Promise((resolve, reject) => {
      this.okayWaiter = { resolve, reject };
      this.done.then(() => reject(new Error("The bike computer closed the connection.")), reject);
    });
  }

  okay(remoteId) {
    this.remoteId = remoteId;
    const w = this.okayWaiter;
    this.okayWaiter = null;
    if (w) w.resolve();
  }
}

function concat(parts) {
  const total = parts.reduce((n, p) => n + p.length, 0);
  const out = new Uint8Array(total);
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}

function friendlyInstallError(out) {
  if (/INSTALL_FAILED_UPDATE_INCOMPATIBLE/.test(out)) {
    return "A version signed by someone else is installed. Uninstall it on the bike computer first.";
  }
  if (/INSTALL_FAILED_VERSION_DOWNGRADE/.test(out)) return "A newer version is already installed.";
  if (/INSTALL_PARSE_FAILED|INSTALL_FAILED_INVALID_APK/.test(out)) return "This file isn't a valid APK.";
  if (/INSTALL_FAILED_INSUFFICIENT_STORAGE/.test(out)) return "Not enough space on the bike computer.";
  if (/INSTALL_FAILED_OLDER_SDK/.test(out)) return "This extension needs a newer Android version.";
  return out || "The install failed.";
}
