import { Adb, USB_FILTER } from "./adb.js";

// Sources publish an extensions.json with their APKs beside it, on GitHub Pages or any site that allows
// cross-origin downloads (GitHub's release files don't): { "extensions": [{ name, description, package, apk }] }.
const DEFAULT_SOURCE = new URL(".", location.href).href;   // the site this page is on
const SOURCES = "alpha800-installer-sources";
const $ = id => document.getElementById(id);

let adb = null;
let installed = new Set();
let items = [];          // { name, description, package, load: () => Promise<Uint8Array>, checked }

function sources() {
  const saved = JSON.parse(localStorage.getItem(SOURCES) || "[]");
  return [DEFAULT_SOURCE, ...saved.filter(s => s !== DEFAULT_SOURCE)];
}

function show(el, message, warn) {
  el.textContent = message || "";
  el.classList.toggle("warn", !!warn);
}

function label(source) {
  if (source === DEFAULT_SOURCE) return "ALPHA 800 extensions";
  const pages = source.match(/^https:\/\/([\w-]+)\.github\.io\/([\w.-]+)\/$/);
  return pages ? pages[1] + "/" + pages[2] : source;
}

function fillSources(selected) {
  const select = $("source");
  select.innerHTML = "";
  for (const source of sources()) select.add(new Option(label(source), source));
  select.add(new Option("Another source…", "+source"));
  select.add(new Option("APK files on this computer…", "+file"));
  select.value = selected || DEFAULT_SOURCE;
}

/** "owner/repo" (its GitHub Pages site), a site, or a link to an extensions.json. */
function sourceUrl(input) {
  input = input.trim().replace(/^https?:\/\/github\.com\//, "").replace(/\/+$/, "");
  if (/^[\w-]+\/[\w.-]+$/.test(input)) {
    const [owner, repo] = input.split("/");
    return `https://${owner.toLowerCase()}.github.io/${repo}/`;
  }
  if (/^https:\/\//.test(input)) return input.endsWith(".json") ? input : input + "/";
  return null;
}

async function loadSource(source) {
  items = [];
  render();
  show($("list"), "Loading…");
  try {
    const url = new URL(source.endsWith(".json") ? source : "extensions.json", source);
    let r;
    try {
      r = await fetch(url, { cache: "no-cache" });
    } catch (e) {
      throw new Error("Couldn't reach " + url.host + ".");
    }
    if (!r.ok) throw new Error(r.status === 404 ? "No extensions.json found there." : "The site answered " + r.status + ".");
    const json = await r.json();
    items = (json.extensions || []).filter(e => e.apk).map(e => ({
      name: e.name || e.apk, description: e.description || "", package: e.package, checked: false,
      load: async () => {
        const apk = await fetch(new URL(e.apk, url));
        if (!apk.ok) throw new Error("Download failed (" + apk.status + ").");
        return new Uint8Array(await apk.arrayBuffer());
      } }));
    show($("list"), items.length ? "" : "No extensions listed there.", !items.length);
  } catch (e) {
    show($("list"), e.message, true);
  }
  render();
}

function fromFiles(files) {
  items = [...files].map(file => ({ name: file.name, description: "", checked: true,
    load: async () => new Uint8Array(await file.arrayBuffer()) }));
  show($("list"), "");
  render();
}

// The list and the install button.

function render() {
  const list = $("list");
  list.querySelectorAll(".row").forEach(r => r.remove());
  for (const item of items) {
    const row = document.createElement("label");
    row.className = "row";
    const box = document.createElement("input");
    box.type = "checkbox";
    box.checked = item.checked;
    box.onchange = () => { item.checked = box.checked; update(); };
    const text = document.createElement("div");
    const name = document.createElement("span");
    name.className = "name";
    name.textContent = item.name;
    text.append(name);
    if (item.package && installed.has(item.package)) {
      const tag = document.createElement("span");
      tag.className = "tag";
      tag.textContent = "installed";
      text.append(tag);
    }
    if (item.description) {
      const d = document.createElement("div");
      d.className = "muted";
      d.textContent = item.description;
      text.append(d);
    }
    item.progress = document.createElement("div");
    item.progress.className = "progress";
    text.append(item.progress);
    row.append(box, text);
    list.append(row);
  }
  update();
}

function update() {
  const chosen = items.filter(i => i.checked);
  $("install").disabled = !adb || !chosen.length;
  $("install").textContent = chosen.length > 1 ? `Install ${chosen.length} extensions` : "Install";
}

// Connecting.

async function connect() {
  const status = $("device");
  try {
    const device = await navigator.usb.requestDevice({ filters: [USB_FILTER] });
    show(status, "Connecting…");
    if (adb) await adb.close();
    adb = await Adb.connect(device, () =>
      show(status, "Tap Allow on the bike computer's screen (tick \"Always allow\" to skip this next time)."));
    installed = await adb.packages();
    const xcadey = installed.has("com.xcadey.bike_computer");
    show(status, xcadey ? "Connected" : "Connected, but this device has no XCADEY app.", !xcadey);
    $("connect").textContent = "Connect another";
    render();
  } catch (e) {
    if (e.name === "NotFoundError") return; // the chooser was closed
    adb = null;
    show(status, e.message, true);
    update();
  }
}

async function install() {
  const chosen = items.filter(i => i.checked);
  const result = $("result");
  $("install").disabled = true;
  $("connect").disabled = true;
  show(result, "");
  let ok = 0;
  for (const item of chosen) {
    try {
      item.progress.textContent = "Downloading…";
      const apk = await item.load();
      const existing = item.package && installed.has(item.package);
      await adb.install(apk, f => { item.progress.textContent = `Installing… ${Math.round(f * 100)}%`; });
      item.progress.textContent = existing ? "Updated" : "Installed";
      ok++;
    } catch (e) {
      item.progress.textContent = e.message;
      item.progress.classList.add("warn");
    }
  }
  try { installed = await adb.packages(); } catch (e) { /* disconnected */ }
  $("connect").disabled = false;
  update();
  if (ok) {
    show(result, `Done. On the bike computer, open Extensions → Ride extensions, open each new extension, `
      + `tap Enable extension and allow what it asks for.`);
  } else {
    show(result, "Nothing was installed.", true);
  }
}

// Start.

if (!("usb" in navigator)) {
  $("unsupported").hidden = false;
  $("app").hidden = true;
} else {
  navigator.usb.addEventListener("disconnect", e => {
    if (adb && e.device === adb.device) {
      adb = null;
      show($("device"), "Disconnected.", true);
      $("connect").textContent = "Connect bike computer";
      update();
    }
  });
  $("connect").onclick = connect;
  $("install").onclick = install;
  $("source").onchange = () => {
    const value = $("source").value;
    if (value === "+file") {
      $("file").click();
      return;
    }
    if (value === "+source") {
      const source = sourceUrl(prompt("GitHub repository (owner/name) or link to an extensions.json") || "");
      if (!source) {
        fillSources(DEFAULT_SOURCE);
        loadSource(DEFAULT_SOURCE);
        return;
      }
      const saved = JSON.parse(localStorage.getItem(SOURCES) || "[]");
      if (!saved.includes(source)) localStorage.setItem(SOURCES, JSON.stringify([...saved, source]));
      fillSources(source);
      loadSource(source);
      return;
    }
    loadSource(value);
  };
  $("file").onchange = () => { if ($("file").files.length) fromFiles($("file").files); };
  fillSources(DEFAULT_SOURCE);
  loadSource(DEFAULT_SOURCE);
}
