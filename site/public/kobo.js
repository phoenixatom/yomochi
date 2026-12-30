// Backs up a Kobo connected over USB and copies Yomochi and add-ons onto it.
// `root` is the drive, as a FileSystemDirectoryHandle.
const MODELS = {
  310: "Touch", 320: "Touch", 330: "Glo", 340: "Mini", 350: "Aura HD", 360: "Aura", 370: "Aura H2O", 371: "Glo HD", 372: "Touch 2.0",
  373: "Aura ONE", 374: "Aura H2O", 375: "Aura", 376: "Clara HD", 377: "Forma", 378: "Aura H2O", 379: "Aura", 380: "Forma", 381: "Aura ONE",
  382: "Nia", 383: "Sage", 384: "Libra H2O", 386: "Clara 2E", 387: "Elipsa", 388: "Libra 2", 389: "Elipsa 2E", 390: "Libra Colour",
  391: "Clara BW", 393: "Clara Colour", 395: "Clara BW",
};
const utf8 = new TextEncoder();
const missing = (e) => { if (e.name === "NotFoundError" || e.name === "TypeMismatchError") return null; throw e; };

/** The file or folder at path, or null. */
export async function find(root, path) {
  const parts = path.split("/"), last = parts.pop();
  let dir = root;
  for (const part of parts) if (!(dir = await dir.getDirectoryHandle(part).catch(missing))) return null;
  return (await dir.getFileHandle(last).catch(missing)) ?? (await dir.getDirectoryHandle(last).catch(missing));
}

async function write(root, path, data) {
  const parts = path.split("/"), name = parts.pop();
  let dir = root;
  for (const part of parts) dir = await dir.getDirectoryHandle(part, { create: true });
  const file = await dir.getFileHandle(name, { create: true });
  const out = await file.createWritable();
  await out.write(data);
  await out.close(); // replaces the file in one go
  return file;
}

export async function hash(blob) {
  const sum = new Uint8Array(await crypto.subtle.digest("SHA-256", await blob.arrayBuffer()));
  return [...sum].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** True if version a is at least b, like "4.45.23792" and "4.21.15015". */
export function atLeast(a, b) {
  const x = a.split(".").map(Number), y = b.split(".").map(Number);
  for (let i = 0; i < y.length; i++) if (x[i] !== y[i]) return x[i] > y[i];
  return true;
}

/** What's on the drive, or null if it isn't a Kobo. */
export async function inspect(root) {
  const version = await find(root, ".kobo/version");
  if (version?.kind !== "file") return null;
  const fields = (await (await version.getFile()).text()).trim().split(",");
  const firmware = fields[2] ?? "", id = fields.at(-1).slice(-3);
  const pending = await find(root, ".kobo/KoboRoot.tgz");
  return {
    id,
    model: MODELS[id] ? `Kobo ${MODELS[id]}` : "Kobo",
    firmware,
    supported: firmware.startsWith("4."),
    nickelMenu: !!(await find(root, ".adds/nm/doc")),
    installed: !!(await find(root, ".adds/yomochi")),
    // Its former name; installing Yomochi replaces it.
    ezkobo: !!(await find(root, ".adds/ezkobo")),
    // An update that's still waiting: "ours", "other" or null.
    pending: pending ? ((await isOurs(await pending.getFile())) ? "ours" : "other") : null,
  };
}

async function isOurs(file) {
  try { return (await untar(file)).some((e) => /^usr\/local\/(yomochi|ezkobo)\/\1$/.test(e.name)); } catch { return false; }
}

/** Add-ons that work on this Kobo, each with `installed`. */
export async function addonsFor(root, kobo, packages) {
  const fits = packages.addons.filter((a) => (!a.models || a.models.includes(kobo.id)) && (!a.minFirmware || atLeast(kobo.firmware, a.minFirmware)));
  return Promise.all(fits.map(async (a) => ({ ...a, installed: !!(await find(root, a.detect)) })));
}

// ---- Packages

async function unzipped(blob) {
  return new Uint8Array(await new Response(blob.stream().pipeThrough(new DecompressionStream("gzip"))).arrayBuffer());
}

function* entries(tar) {
  const text = (at, length) => new TextDecoder().decode(tar.subarray(at, at + length)).split("\0")[0];
  for (let at = 0; at + 512 <= tar.length && tar[at]; ) {
    const size = parseInt(text(at + 124, 12), 8), prefix = text(at + 345, 155), end = at + 512 + Math.ceil(size / 512) * 512;
    if (!(size >= 0) || end > tar.length) throw new Error("bad archive");
    yield { name: (prefix ? prefix + "/" : "") + text(at, 100), data: tar.subarray(at + 512, at + 512 + size), end };
    at = end;
  }
}
async function untar(blob) { return [...entries(await unzipped(blob))]; }

/** One KoboRoot.tgz with the files of several. */
export async function merge(blobs) {
  const parts = [];
  for (const blob of blobs) {
    const tar = await unzipped(blob);
    parts.push(tar.subarray(0, [...entries(tar)].at(-1).end));
  }
  parts.push(new Uint8Array(1024));
  return new Response(new Blob(parts).stream().pipeThrough(new CompressionStream("gzip"))).blob();
}

async function download(names, packages, base, progress) {
  const parts = [];
  for (const name of names) {
    progress(parts.length / names.length);
    const response = await fetch(base + name).catch(() => null);
    if (!response?.ok) throw new Error("Couldn’t download everything. Check your connection and try again. Nothing on the Kobo was changed.");
    const blob = await response.blob();
    if ((await hash(blob)) !== packages.files[name]) throw new Error("A download was damaged. Try again. Nothing on the Kobo was changed.");
    parts.push(blob);
  }
  return new Blob(parts);
}

// ---- Settings

// Keeps the Kobo from importing the add-ons' own pictures and texts as books.
const EXCLUDE = String.raw`ExcludeSyncFolders=(\\.(?!kobo|adobe).+|([^.][^/]*/)+\\..+)`;

export function excludeFolders(conf) {
  if (/^ExcludeSyncFolders=/m.test(conf)) return conf; // set already; it's the owner's
  const eol = conf.includes("\r\n") ? "\r\n" : "\n";
  if (/^\[FeatureSettings\]\r?$/m.test(conf)) return conf.replace(/^\[FeatureSettings\]\r?\n?/m, () => `[FeatureSettings]${eol}${EXCLUDE}${eol}`);
  return conf + (conf && !conf.endsWith("\n") ? eol : "") + `${conf ? eol : ""}[FeatureSettings]${eol}${EXCLUDE}${eol}`;
}

async function hasMenuItem(root, command) {
  const nm = await find(root, ".adds/nm");
  if (nm?.kind !== "directory") return false;
  for await (const file of nm.values()) if (file.kind === "file" && file.name !== "doc" && (await (await file.getFile()).text()).includes(command)) return true;
  return false;
}

// ---- Installing

/**
 * Copies Yomochi and the chosen add-ons. Everything is downloaded and checked
 * first, and KoboRoot.tgz, which starts the update, is written last.
 */
export async function install(root, kobo, chosen, packages, { base = "/packages/", progress = () => {} } = {}) {
  if (kobo.pending) {
    throw new Error(kobo.pending === "ours"
      ? "Yomochi is already on this Kobo, waiting to be installed. Eject and unplug the Kobo so it can finish."
      : "Another update is waiting to be installed. Eject and unplug the Kobo so it can finish, then try again.");
  }
  const system = [], loose = [];
  const all = [{ kind: "system", name: "Yomochi", parts: [kobo.nickelMenu ? "KoboRoot.tgz" : "KoboRoot-with-NickelMenu.tgz"] }, ...chosen];
  for (const item of all) {
    const blob = await download(item.parts, packages, base, (f) => progress(`Downloading ${item.name}…`, f));
    if (item.kind === "system") system.push(blob);
    else loose.push(...(await untar(blob)));
  }
  const package_ = system.length > 1 ? await merge(system) : system[0];

  const reader = ".adds/koreader/koreader.sh";
  if (loose.some((f) => f.name === reader)) {
    if (!(await hasMenuItem(root, reader))) {
      loose.push({ name: ".adds/nm/koreader", data: utf8.encode(`menu_item :main :KOReader :cmd_spawn :quiet :exec /mnt/onboard/${reader}\n`) });
    }
    const conf = await find(root, ".kobo/Kobo/Kobo eReader.conf");
    const before = conf ? new TextDecoder("utf-8", { fatal: true }).decode(await (await conf.getFile()).arrayBuffer()) : "";
    const after = excludeFolders(before);
    if (after !== before) await write(root, ".kobo/Kobo/Kobo eReader.conf", after);
  }
  try {
    for (const [i, file] of loose.entries()) {
      progress("Copying to the Kobo… don’t unplug it.", i / loose.length);
      await write(root, file.name, file.data);
    }
    progress("Finishing… don’t unplug the Kobo.", 1);
    const written = await write(root, ".kobo/KoboRoot.tgz", package_);
    if ((await hash(await written.getFile())) !== (await hash(package_))) throw new Error("mismatch");
  } catch {
    const dir = await root.getDirectoryHandle(".kobo").catch(() => null);
    await dir?.removeEntry("KoboRoot.tgz").catch(() => {}); // never leave half of one
    throw new Error("Couldn’t copy everything to the Kobo. Check the cable and its free space, and try again. It won’t install a half-finished copy.");
  }
}

// ---- Backup

const SKIP = new Set([".Spotlight-V100", ".Trashes", ".fseventsd", "System Volume Information"]);

/** Every file and folder on the drive, and what couldn't be read. */
export async function scan(root, progress = () => {}) {
  const files = [], folders = [], unreadable = [];
  let bytes = 0;
  async function walk(dir, path) {
    try {
      for await (const [name, handle] of dir.entries()) {
        if (!path && SKIP.has(name)) continue;
        const full = path + name;
        if (handle.kind === "directory") { folders.push(full + "/"); await walk(handle, full + "/"); continue; }
        try {
          bytes += (await handle.getFile()).size;
          files.push({ path: full, handle });
          if (files.length % 50 === 0) progress(files.length);
        } catch { unreadable.push(full); }
      }
    } catch { unreadable.push(path || "/"); }
  }
  await walk(root, "");
  return { files, folders, unreadable, bytes };
}

const CRC = new Uint32Array(256).map((_, n) => { for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1; return n; });
function crc32(data, crc = 0) {
  crc = ~crc;
  for (let i = 0; i < data.length; i++) crc = CRC[(crc ^ data[i]) & 255] ^ (crc >>> 8);
  return ~crc >>> 0;
}

function record(length, fill) {
  const bytes = new Uint8Array(length), view = new DataView(bytes.buffer);
  let at = 0;
  fill({ u16: (v) => { view.setUint16(at, v, true); at += 2; }, u32: (v) => { view.setUint32(at, v, true); at += 4; }, u64: (v) => { view.setBigUint64(at, BigInt(v), true); at += 8; } });
  return bytes;
}

/**
 * Writes everything into one uncompressed ZIP (books are compressed already).
 * `out` is a FileSystemWritableFileStream. Returns what couldn't be read.
 */
export async function backup({ files, folders, unreadable, bytes }, out, progress = () => {}) {
  const big = 16 << 20, central = [], failed = [...unreadable];
  let at = 0, done = 0, waiting = [], held = 0;
  const flush = async () => { if (held) await out.write({ type: "write", position: at - held, data: new Blob(waiting) }); waiting = []; held = 0; };
  const put = async (...parts) => { for (const p of parts) { waiting.push(p); held += p.length; at += p.length; } if (held > big) await flush(); };

  const local = (e) => record(30, ({ u16, u32 }) => { u32(0x04034b50); u16(20); u16(0x800); u16(0); u16(e.time); u16(e.date); u32(e.crc); u32(e.size); u32(e.size); u16(e.name.length); u16(0); });
  const entry = (path, size, modified) => {
    const d = new Date(Math.max(modified, 315619200000)); // ZIP starts in 1980
    return { name: utf8.encode(path), size, crc: 0, at, time: (d.getHours() << 11) | (d.getMinutes() << 5) | (d.getSeconds() >> 1), date: ((d.getFullYear() - 1980) << 9) | ((d.getMonth() + 1) << 5) | d.getDate() };
  };

  for (const path of folders) { const e = entry(path, 0, Date.now()); central.push(e); await put(local(e), e.name); }
  for (const { path, handle } of files) {
    const start = at;
    try {
      const file = await handle.getFile(), e = entry(path, file.size, file.lastModified);
      if (file.size <= big) {
        const data = new Uint8Array(await file.arrayBuffer());
        e.crc = crc32(data);
        await put(local(e), e.name, data);
      } else {
        await flush();
        at += 30 + e.name.length; // the header needs the checksum, so it goes in last
        for (let from = 0; from < file.size; from += big) {
          const data = new Uint8Array(await file.slice(from, from + big).arrayBuffer());
          e.crc = crc32(data, e.crc);
          await out.write({ type: "write", position: at, data });
          at += data.length;
          progress((done + from) / bytes);
        }
        await out.write({ type: "write", position: start, data: new Blob([local(e), e.name]) });
      }
      central.push(e);
      done += file.size;
    } catch (error) {
      if (error.name !== "NotReadableError" && error.name !== "NotFoundError") throw error; // the backup itself can't be written
      failed.push(path);
      at = start;
    }
    progress(Math.min(done / bytes, 1));
  }

  const begin = at;
  for (const e of central) {
    const far = e.at >= 0xffffffff;
    await put(record(46, ({ u16, u32 }) => { u32(0x02014b50); u16(45); u16(far ? 45 : 20); u16(0x800); u16(0); u16(e.time); u16(e.date); u32(e.crc); u32(e.size); u32(e.size); u16(e.name.length); u16(far ? 12 : 0); u16(0); u16(0); u16(0); u32(0); u32(far ? 0xffffffff : e.at); }), e.name);
    if (far) await put(record(12, ({ u16, u64 }) => { u16(1); u16(8); u64(e.at); }));
  }
  const size = at - begin, end = at;
  if (begin + size >= 0xffffffff || central.length >= 0xffff) {
    await put(record(56, ({ u16, u32, u64 }) => { u32(0x06064b50); u64(44); u16(45); u16(45); u32(0); u32(0); u64(central.length); u64(central.length); u64(size); u64(begin); }));
    await put(record(20, ({ u32, u64 }) => { u32(0x07064b50); u32(0); u64(end); u32(1); }));
  }
  await put(record(22, ({ u16, u32 }) => { u32(0x06054b50); u16(0); u16(0); const n = Math.min(central.length, 0xffff); u16(n); u16(n); u32(Math.min(size, 0xffffffff)); u32(Math.min(begin, 0xffffffff)); u16(0); }));
  await flush();
  await out.truncate(at);
  await out.close();
  return { failed, files: files.length - (failed.length - unreadable.length), size: at };
}
