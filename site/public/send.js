import { normalizeCode, send, waiting } from "/mailbox.js";

const $ = (id) => document.getElementById(id);
const KEY = "yomochi-link";
let queue = Promise.resolve();
let watching = 0;

$("code").value = localStorage.getItem(KEY) ?? "";
$("remember").checked = !!$("code").value;
// The code can come in the link itself; what's after # never reaches a server.
if (location.hash.length > 20) { $("code").value = location.hash.slice(1); history.replaceState(null, "", location.pathname); }

async function code() {
  const code = await normalizeCode($("code").value);
  const typed = $("code").value.replace(/[^a-z0-9]/gi, "").length;
  $("codeNote").classList.toggle("bad", !code && typed >= 20);
  if (!code && typed >= 20) $("codeNote").textContent = "That code has a typo somewhere. Check it against your Kobo.";
  else if (code) $("codeNote").textContent = "Looks right.";
  if (code && $("remember").checked) localStorage.setItem(KEY, $("code").value.trim());
  else localStorage.removeItem(KEY);
  return code;
}
$("code").addEventListener("input", code);
$("remember").addEventListener("change", code);

async function add(files) {
  const to = await code();
  if (!to) { $("codeNote").textContent = "Enter your Kobo’s link code first."; $("codeNote").classList.add("bad"); $("code").focus(); return; }
  for (const file of files) {
    const row = document.createElement("li"), name = document.createElement("span"), state = document.createElement("span");
    name.textContent = file.name; state.className = "note"; state.textContent = "Waiting";
    row.append(name, state); $("list").append(row);
    queue = queue.then(async () => {
      if (file.size > 95e6) { state.textContent = "Too big (95 MB at most)"; state.className = "bad"; return; }
      state.textContent = "Sending…";
      try {
        const id = await send(to, file);
        state.textContent = "Waiting for the Kobo";
        watch(to, id, state);
      } catch (e) { state.textContent = e.message; state.className = "bad"; }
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
