// Encrypts a book in the browser and puts it in a Kobo's mailbox.
// The protocol is in docs/remote.md.
const RELAY = "https://yomochi-relay.seastack.mv";
const CHUNK = 1 << 20;
const ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
const utf8 = new TextEncoder();
const hex = (bytes) => [...bytes].map((b) => b.toString(16).padStart(2, "0")).join("");

/** The code as used for keys, or null if it isn't one (or has a typo). */
export async function normalizeCode(text) {
  const code = text.toUpperCase().replace(/[^A-Z0-9]/g, "").replaceAll("O", "0").replace(/[IL]/g, "1");
  if (code.length !== 20 || ![...code].every((c) => ALPHABET.includes(c))) return null;
  const sum = new Uint8Array(await crypto.subtle.digest("SHA-256", utf8.encode(code.slice(0, 19))));
  return code[19] === ALPHABET[sum[0] & 31] ? code : null;
}

async function derive(secret, info, salt = new Uint8Array()) {
  const key = await crypto.subtle.importKey("raw", secret, "HKDF", false, ["deriveBits"]);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info: utf8.encode(info) }, key, 256));
}

export async function deriveKeys(code) {
  const token = await derive(utf8.encode(code), "yomochi/1 token");
  return {
    box: hex(new Uint8Array(await crypto.subtle.digest("SHA-256", token)).slice(0, 16)),
    token: btoa(String.fromCharCode(...token)).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", ""),
    key: await derive(utf8.encode(code), "yomochi/1 key"),
  };
}

export async function encrypt(key, name, file, salt = crypto.getRandomValues(new Uint8Array(16))) {
  const aes = await crypto.subtle.importKey("raw", await derive(key, "yomochi/1 file", salt), "AES-GCM", false, ["encrypt"]);
  const head = utf8.encode(JSON.stringify({ name }));
  const plain = new Blob([new Uint8Array([head.length >> 8, head.length & 255]), head, file]);
  const parts = [utf8.encode("YOM1"), salt];
  for (let n = 0, start = 0; ; n++, start += CHUNK) {
    const last = start + CHUNK >= plain.size;
    const iv = new Uint8Array(12);
    new DataView(iv.buffer).setUint32(7, n);
    iv[11] = last ? 1 : 0;
    parts.push(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, aes, await plain.slice(start, start + CHUNK).arrayBuffer()));
    if (last) return new Blob(parts);
  }
}

export async function request(code, method, item = "", body, relay = RELAY) {
  const { box, token } = await deriveKeys(code);
  const res = await fetch(`${relay}/v1/box/${box}${item && "/" + item}`, { method, body, headers: { Authorization: `Bearer ${token}` } });
  if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error ?? `The mailbox answered ${res.status}.`);
  return res;
}

/** Sends a File. Returns its id, which stays in `waiting` until the Kobo collects it. */
export async function send(code, file, relay = RELAY) {
  const { key } = await deriveKeys(code);
  const id = hex(crypto.getRandomValues(new Uint8Array(16)));
  await request(code, "PUT", id, await encrypt(key, file.name, file), relay);
  return id;
}

export async function waiting(code, relay = RELAY) {
  return (await (await request(code, "GET", "", undefined, relay)).json()).items;
}
