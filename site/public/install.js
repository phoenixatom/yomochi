import { addonsFor, backup, inspect, install, scan } from "/kobo.js";

const $ = (id) => document.getElementById(id);
const show = (id, on = true) => { $(id).hidden = !on; };
const make = (tag, props = {}, ...children) => { const e = Object.assign(document.createElement(tag), props); e.append(...children); return e; };
const size = (bytes) => (bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : `${Math.max(1, Math.round(bytes / 1e6))} MB`);

const credit = (a) => make("a", { href: a.url, target: "_blank", rel: "noopener", textContent: `by ${a.by}, ${size(a.bytes)}` });
const loadPackages = async () => (await fetch("/packages/packages.json", { cache: "no-store" })).json();

// The same list as the tick boxes, readable before a Kobo is connected.
loadPackages().then((p) => $("extras").replaceChildren(...p.addons.map((a) => make("li", {}, make("b", { textContent: a.name }), make("small", { textContent: a.description }), credit(a)))));

let root, kobo, packages, addons = [], found, busy = false;
addEventListener("beforeunload", (e) => { if (busy) e.preventDefault(); });

if (!("showDirectoryPicker" in window)) { show("unsupported"); show("connect", false); }

$("choose").onclick = async () => {
  const fail = (message) => { $("chooseError").textContent = message; show("chooseError"); };
  show("chooseError", false);
  try { root = await showDirectoryPicker({ id: "kobo", mode: "readwrite" }); }
  catch (e) { if (e.name !== "AbortError") fail("The browser wouldn’t open that folder. Choose the drive itself."); return; }
  try {
    kobo = await inspect(root);
    if (!kobo) return fail("That isn’t a Kobo. Choose the drive named KOBOeReader, not a folder in it.");
    packages = await loadPackages();
    addons = await addonsFor(root, kobo, packages);
  } catch { return fail("Couldn’t read that drive. Unplug the Kobo, connect it again and retry."); }

  $("model").textContent = kobo.model;
  $("facts").replaceChildren(...[["Software", kobo.firmware], ["Yomochi", kobo.installed ? "Installed" : kobo.ezkobo ? "Replaces EzKobo, its old name" : "Not installed"], ["NickelMenu", kobo.nickelMenu ? "Installed" : "Comes with it"]]
    .flatMap(([k, v]) => [make("dt", { textContent: k }), make("dd", { textContent: v })]));
  $("addons").replaceChildren(...addons.map((a) => make("li", {}, make("label", {},
    make("input", { type: "checkbox", value: a.id }),
    make("span", {}, make("b", { textContent: a.name }), a.installed ? make("i", { textContent: "Installed. Tick to update" }) : "", make("small", { textContent: `${a.description} ` }))),
    credit(a))));
  $("remove").disabled = !(kobo.installed || kobo.ezkobo);
  show("options", kobo.supported); show("tooNew", !kobo.supported);
  show("found"); show("connect", false); show("preview", false);
  label();
  if (!kobo.supported) return;
  scan(root, (n) => { $("backupSize").textContent = `Counting… ${n} files`; }).then((r) => {
    found = r;
    $("backupSize").textContent = `${r.files.length.toLocaleString()} files, ${size(r.bytes)}: books, progress, highlights and settings.`;
  });
};

const label = () => { $("install").textContent = ($("backup").checked ? "Back Up and " : "") + (kobo?.installed || kobo?.ezkobo ? "Update" : "Install"); };
$("backup").onchange = label;

function progress(text, fraction) { $("status").textContent = text; $("bar").value = fraction ?? 0; }

async function saveBackup() {
  const name = `${kobo.model} ${new Date().toLocaleDateString("sv")}.zip`;
  const target = await showSaveFilePicker({ id: "kobo-backup", startIn: "downloads", suggestedName: name, types: [{ description: "ZIP archive", accept: { "application/zip": [".zip"] } }] });
  if (await root.resolve(target)) throw new Error("Save the backup on this computer, not on the Kobo.");
  progress("Reading the Kobo…");
  found = await scan(root);
  const started = Date.now();
  const result = await backup(found, await target.createWritable(), (f) => {
    const left = f > 0.03 ? Math.ceil(((Date.now() - started) / f) * (1 - f) / 60000) : 0;
    progress(`Backing up…${left > 1 ? ` about ${left} minutes left` : ""}`, f);
  });
  if ((await target.getFile()).size !== result.size) throw new Error("The backup didn’t save completely. Check the space on this computer and try again.");
  return { ...result, name: target.name };
}

let skipBackup = false;
$("install").onclick = async () => {
  const chosen = addons.filter((a) => document.querySelector(`#addons input[value="${a.id}"]`).checked);
  busy = true;
  $("options").disabled = true;
  $("status").className = "note";
  show("working");
  try {
    if ($("backup").checked && !skipBackup) {
      const saved = await saveBackup();
      $("saved").textContent = `Your backup is saved as ${saved.name}.`;
      if (saved.failed.length) {
        skipBackup = true; // the next click goes on without repeating it
        $("status").className = "bad";
        $("status").textContent = `The backup is saved, but ${saved.failed.length === 1 ? "1 file" : `${saved.failed.length} files`} couldn’t be read: ${saved.failed.slice(0, 3).join(", ")}${saved.failed.length > 3 ? "…" : ""}. Install anyway?`;
        $("install").textContent = "Install Anyway";
        return;
      }
    }
    await install(root, kobo, chosen, packages, { progress });
    show("done"); show("found", false);
    $("done").scrollIntoView({ block: "center" });
  } catch (e) {
    if (e.name === "AbortError") { show("working", false); return; } // the save window was closed
    $("status").className = "bad";
    $("status").textContent = e.name === "Error" ? e.message : "Couldn’t save the backup. Check the space on this computer and try again. Nothing on the Kobo was changed.";
  } finally {
    busy = false;
    $("options").disabled = false;
    $("bar").value = 0;
  }
};

$("remove").onclick = async (e) => {
  e.target.disabled = true;
  await root.getDirectoryHandle(kobo.installed ? "yomochi-uninstall" : "ezkobo-uninstall", { create: true });
  e.target.textContent = "Eject and restart the Kobo to finish";
};
