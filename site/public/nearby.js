// Finds Kobos on this Wi-Fi and sends them books directly. Needs a browser
// that lets a website reach devices on the network once the visitor allows it.
const ANY = "yomochi.local"; // every Kobo with Yomochi answers to this name

/** "granted", "prompt", "denied", or null if this browser can't do it. */
export async function permission() {
  for (const name of ["local-network", "local-network-access"]) {
    try { return (await navigator.permissions.query({ name })).state; } catch { /* not this name */ }
  }
  return null;
}

const get = async (host, path, ms) => {
  const res = await fetch(`http://${host}/api/${path}`, { signal: AbortSignal.timeout(ms), cache: "no-store" });
  if (!res.ok) throw new Error(`${host} answered ${res.status}`);
  return res.json();
};

/** The Kobos that answer: [{ host, displayName, battery, free, locked, ... }]. */
export async function findKobos() {
  // The browser may be asking for permission meanwhile, so give that time.
  const { hosts } = await get(ANY, "kobos", (await permission()) === "prompt" ? 90000 : 8000);
  const found = await Promise.allSettled(hosts.map(async (host) => ({ ...(await get(host, "info", 8000)), host })));
  return found.filter((f) => f.status === "fulfilled").map((f) => f.value);
}

/** Sends a File. onProgress gets 0 to 1. */
export function sendTo(host, file, pin, onProgress) {
  return new Promise((resolve, reject) => {
    const x = new XMLHttpRequest();
    x.open("PUT", `http://${host}/api/books/${encodeURIComponent(file.name)}`);
    if (pin) x.setRequestHeader("X-Yomochi-PIN", pin);
    x.upload.onprogress = (e) => { if (e.lengthComputable) onProgress(e.loaded / e.total); };
    x.onerror = () => reject(new Error("Lost the Kobo. Check that it’s awake and on Wi-Fi."));
    x.onload = () => {
      let body = {};
      try { body = JSON.parse(x.responseText); } catch { /* no details */ }
      if (x.status < 300) return resolve(body);
      reject(Object.assign(new Error(x.status === 401 ? "Wrong PIN" : body.error ?? `The Kobo answered ${x.status}.`), { status: x.status }));
    };
    x.send(file);
  });
}
