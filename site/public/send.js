import { normalizeCode, send, waiting } from "/mailbox.js";
import { findKobos, permission, sendTo } from "/nearby.js";

const $ = (id) => document.getElementById(id);
const make = (tag, props = {}, ...children) => { const e = Object.assign(document.createElement(tag), props); e.append(...children); return e; };
const KEY = "yomochi-link";
let queue = Promise.resolve();
let watching = 0;
let kobos = [];

$("code").value = localStorage.getItem(KEY) ?? "";
$("remember").checked = !!$("code").value;
// The code can come in the link itself; what's after # never reaches a server.
if (location.hash.length > 20) { $("code").value = location.hash.slice(1); history.replaceState(null, "", location.pathname); }

const say = (note, text, bad = false) => { $(note).textContent = text; $(note).classList.toggle("bad", bad); };

// Where to send: a Kobo on this Wi-Fi, or one with a link code.
const chosen = () => document.querySelector("input[name=to]:checked")?.value;
function showChoice() {
  const kobo = kobos.find((k) => k.host === chosen());
  $("pinField").hidden = !kobo?.locked;
  $("codeField").hidden = chosen() !== "code";
}
$("kobos").addEventListener("change", showChoice);
if ($("code").value) $("useCode").checked = true;

const row = (k) => {
  const facts = [k.battery && `${k.battery.level}%`, k.free && `${(k.free / 1e9).toFixed(1)} GB free`, k.locked && "Needs its PIN"].filter(Boolean).join(", ");
  return make("li", { className: "near" }, make("label", {}, make("input", { type: "radio", name: "to", value: k.host }), make("span", {}, make("b", { textContent: k.displayName || k.name }), make("small", { textContent: facts }))));
};

async function find() {
  $("find").disabled = true;
  say("findNote", (await permission()) === "prompt" ? "Your browser asks if this site can look for devices on your network. Choose Allow." : "Looking…");
  try {
    kobos = await findKobos();
    if (!kobos.length) throw new Error("none");
    const before = chosen();
    document.querySelectorAll("#kobos .near").forEach((e) => e.remove());
    $("kobos").prepend(...kobos.map(row));
    ([...document.querySelectorAll("#kobos .near input")].find((i) => i.value === before) ?? document.querySelector("#kobos .near input")).checked = true;
    say("findNote", kobos.length === 1 ? "Found 1 Kobo on this Wi-Fi." : `Found ${kobos.length} Kobos on this Wi-Fi.`);
    $("find").textContent = "Look Again";
    $("direct").hidden = true;
  } catch {
    say("findNote", (await permission()) === "denied"
      ? "This site isn’t allowed to look for devices on your network. You can change that in the browser’s settings for this site."
      : "No Kobo found. Check that it’s awake with Wi-Fi on, on the same network as this device, and has the latest Yomochi.", true);
    $("direct").hidden = false;
  }
  $("find").disabled = false;
  showChoice();
}
$("find").onclick = find;
permission().then((state) => {
  if (state === "granted") find();
  if (state) return;
  $("find").hidden = true; // Safari and Firefox can't, but they can open the Kobo's own page
  say("findNote", "To send to a Kobo on the same Wi-Fi with this browser, open the Kobo’s own page.");
  $("direct").hidden = false;
});

async function code() {
  const code = await normalizeCode($("code").value);
  const typed = $("code").value.replace(/[^a-z0-9]/gi, "").length;
  if (!code && typed >= 20) say("codeNote", "That code has a typo somewhere. Check it against your Kobo.", true);
  else if (code) say("codeNote", "Looks right.");
  else $("codeNote").classList.remove("bad");
  if (code && $("remember").checked) localStorage.setItem(KEY, $("code").value.trim());
  else localStorage.removeItem(KEY);
  return code;
}
$("code").addEventListener("input", code);
$("remember").addEventListener("change", code);

/** Returns a function that sends one file, or null if something's missing. */
async function destination() {
  const kobo = kobos.find((k) => k.host === chosen());
  if (kobo) {
    const pin = $("pin").value.trim();
    if (kobo.locked && !pin) { $("pin").focus(); say("pinNote", "Enter the Kobo’s PIN first.", true); return null; }
    say("pinNote", "It’s in the app’s settings, or tap Yomochi status in the Kobo’s menu.");
    return async (file, state) => {
      const done = await sendTo(kobo.host, file, pin, (f) => { state.textContent = f < 1 ? `Sending… ${Math.round(f * 100)}%` : "Adding to the library…"; });
      state.textContent = done.skipped ? "Already on the Kobo" : "On the Kobo";
    };
  }
  if (chosen() !== "code") { say("findNote", "Choose a Kobo first.", true); $("find").focus(); return null; }
  const to = await code();
  if (!to) { say("codeNote", "Enter your Kobo’s link code first.", true); $("code").focus(); return null; }
  return async (file, state) => {
    if (file.size > 95e6) throw new Error("Too big (95 MB at most)");
    const id = await send(to, file);
    state.textContent = "Waiting for the Kobo";
    watch(to, id, state);
  };
}

async function add(files) {
  const deliver = await destination();
  if (!deliver) return;
  for (const file of files) {
    const state = make("span", { className: "note", textContent: "Waiting" });
    $("list").append(make("li", {}, make("span", { textContent: file.name }), state));
    queue = queue.then(async () => {
      state.textContent = "Sending…";
      try { await deliver(file, state); } catch (e) { state.textContent = e.message; state.className = "bad"; }
    });
  }
}

async function watch(to, id, state) {
  const until = Date.now() + 30 * 60 * 1000;
  watching++;
  while (Date.now() < until) {
    await new Promise((r) => setTimeout(r, 10000 * watching));
    if (document.hidden) continue;
    const items = await waiting(to).catch(() => null);
    if (items && !items.some((i) => i.id === id)) { state.textContent = "On the Kobo"; break; }
  }
  watching--;
}

$("files").addEventListener("change", (e) => { add([...e.target.files]); e.target.value = ""; });
const drop = $("drop");
for (const type of ["dragover", "dragleave", "drop"]) drop.addEventListener(type, (e) => { e.preventDefault(); drop.classList.toggle("over", type === "dragover"); if (type === "drop") add([...e.dataTransfer.files]); });
code();
showChoice();
