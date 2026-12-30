import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import * as fs from "node:fs/promises";
import { existsSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { before, test } from "node:test";
import { DiskFolder } from "./disk.js";
import { addonsFor, atLeast, backup, excludeFolders, find, inspect, install, scan } from "../public/kobo.js";

const PACKAGES = new URL("../public/packages/", import.meta.url).pathname;
const packages = existsSync(PACKAGES + "packages.json") && JSON.parse(readFileSync(PACKAGES + "packages.json"));
const LINE = 'ExcludeSyncFolders=(\\\\.(?!kobo|adobe).+|([^.][^/]*/)+\\\\..+)';
before(() => { globalThis.fetch = async (path) => new Response(readFileSync(path)); });

async function kobo(files = {}, firmware = "4.45.23792", id = "393") {
  const dir = await fs.mkdtemp(join(tmpdir(), "kobo-"));
  files = { ".kobo/version": `N000,4.9.77,${firmware},4.9.77,4.9.77,00000000-0000-0000-0000-000000000${id}\n`, ...files };
  for (const [path, data] of Object.entries(files)) { await fs.mkdir(join(dir, path, ".."), { recursive: true }); await fs.writeFile(join(dir, path), data); }
  return { dir, root: new DiskFolder(dir) };
}
const list = (dir) => execFileSync("tar", ["-tzf", join(dir, ".kobo/KoboRoot.tgz")], { encoding: "utf8" }).trim().split("\n");
const put = (root, k, chosen) => install(root, k, chosen, packages, { base: PACKAGES });

test("versions", () => {
  assert(atLeast("4.45.23792", "4.21.15015") && atLeast("4.21.15015", "4.21.15015") && !atLeast("4.9.1", "4.21.15015"));
});

test("sync exclusion", () => {
  assert.equal(excludeFolders(""), `[FeatureSettings]\n${LINE}\n`);
  assert.equal(excludeFolders("[A]\nx=1\n"), `[A]\nx=1\n\n[FeatureSettings]\n${LINE}\n`);
  assert.equal(excludeFolders("[FeatureSettings]\r\ny=2\r\n[B]\r\n"), `[FeatureSettings]\r\n${LINE}\r\ny=2\r\n[B]\r\n`);
  assert.equal(excludeFolders("[FeatureSettings]\nExcludeSyncFolders=mine\n"), "[FeatureSettings]\nExcludeSyncFolders=mine\n");
});

test("recognises Kobos", async () => {
  assert.equal(await inspect(new DiskFolder(await fs.mkdtemp(join(tmpdir(), "not-")))), null);
  assert.equal((await inspect((await kobo({}, "5.2.1")).root)).supported, false);
  const { root } = await kobo({ ".adds/nm/doc": "", ".adds/nickelclock/uninstall": "" }, "4.20.1", "376"), k = await inspect(root);
  assert.equal(k.model, "Kobo Clara HD");
  assert.deepEqual([k.installed, k.ezkobo], [false, false]);
  const old = await inspect((await kobo({ ".adds/ezkobo/settings.json": "{}" })).root); // Yomochi's former name
  assert.deepEqual([old.installed, old.ezkobo], [false, true]);
  const offered = Object.fromEntries((await addonsFor(root, k, packages)).map((a) => [a.id, a.installed]));
  assert.deepEqual(offered, { fonts: false, clock: true, koreader: false }); // too old for the rest, and no colour screen
});

test("installs Yomochi alone, with or without NickelMenu", async () => {
  for (const [files, menu] of [[{}, true], [{ ".adds/nm/doc": "" }, false]]) {
    const { dir, root } = await kobo(files);
    await put(root, await inspect(root), []);
    assert(list(dir).includes("usr/local/yomochi/yomochi"));
    assert.equal(list(dir).includes("usr/local/Kobo/imageformats/libnm.so"), menu);
    assert.equal((await inspect(root)).pending, "ours");
    await assert.rejects(put(root, await inspect(root), []), /already on this Kobo/);
  }
});

test("installs every add-on in one go", async () => {
  const { dir, root } = await kobo({ ".kobo/Kobo/Kobo eReader.conf": "[General]\nname=é\n" }), k = await inspect(root);
  const all = await addonsFor(root, k, packages);
  assert.equal(all.length, 6);
  await put(root, k, all);
  const names = list(dir);
  for (const so of ["libnm", "libndb", "libnickelclock", "libnickeltypefix", "libnickelhome", "libnickeldissolve"]) assert(names.includes(`usr/local/Kobo/imageformats/${so}.so`), so);
  assert.equal(new Set(names).size, names.length);
  assert.match(execFileSync("tar", ["-tvzf", join(dir, ".kobo/KoboRoot.tgz"), "usr/local/yomochi/yomochi"], { encoding: "utf8" }), /^-rwxr-xr-x.*root/);
  assert.equal((await fs.readdir(join(dir, "fonts"))).length, 36);
  assert((await fs.stat(join(dir, ".adds/koreader/koreader.sh"))).size > 0);
  assert.match(await fs.readFile(join(dir, ".adds/nm/koreader"), "utf8"), /^menu_item :main :KOReader :cmd_spawn :quiet :exec \/mnt\/onboard\/.adds\/koreader\/koreader.sh\n$/);
  assert.equal(await fs.readFile(join(dir, ".kobo/Kobo/Kobo eReader.conf"), "utf8"), `[General]\nname=é\n\n[FeatureSettings]\n${LINE}\n`);
  assert.equal(execFileSync("find", [dir, "-name", "*.crswap"], { encoding: "utf8" }), "");
});

test("leaves another update alone, and an existing KOReader menu item", async () => {
  const one = await kobo({ ".kobo/KoboRoot.tgz": "other" });
  await assert.rejects(put(one.root, await inspect(one.root), []), /Another update/);
  assert.equal(await fs.readFile(join(one.dir, ".kobo/KoboRoot.tgz"), "utf8"), "other");
  const two = await kobo({ ".adds/nm/doc": "", ".adds/nm/items": "menu_item:main:Open:cmd_spawn:quiet:exec /mnt/onboard/.adds/koreader/koreader.sh" });
  const k = await inspect(two.root);
  await put(two.root, k, (await addonsFor(two.root, k, packages)).filter((a) => a.id === "koreader"));
  assert.equal(await find(two.root, ".adds/nm/koreader"), null);
});

test("a damaged download changes nothing", async () => {
  const { dir, root } = await kobo(), k = await inspect(root), good = globalThis.fetch;
  globalThis.fetch = async (path) => new Response(path.includes("fonts") ? "damaged" : readFileSync(path));
  await assert.rejects(put(root, k, (await addonsFor(root, k, packages)).filter((a) => a.id === "fonts")), /damaged/);
  globalThis.fetch = good;
  assert(!existsSync(join(dir, ".kobo/KoboRoot.tgz")) && !existsSync(join(dir, "fonts")));
});

test("backs up everything", async () => {
  const large = Buffer.alloc((40 << 20) + 5, "book");
  const { dir, root } = await kobo({ "Büch er/日本語.epub": "a", ".adds/x/empty": "", "large.pdf": large, ".kobo/KoboReader.sqlite": Buffer.alloc(3 << 20, 7), "z.txt": "z", "bad.epub": "b" });
  await fs.mkdir(join(dir, "Empty"));
  const found = await scan(root);
  found.files.find((f) => f.path === "bad.epub").handle.unreadable = true;
  const to = await fs.mkdtemp(join(tmpdir(), "backup-")), zip = await new DiskFolder(to).getFileHandle("b.zip", { create: true });
  const result = await backup(found, await zip.createWritable());
  assert.deepEqual(result.failed, ["bad.epub"]);
  assert.equal(result.size, (await fs.stat(join(to, "b.zip"))).size);
  execFileSync("unzip", ["-tq", join(to, "b.zip")]);
  execFileSync("python3", ["-I", "-m", "zipfile", "-e", join(to, "b.zip"), join(to, "out")]);
  await fs.rm(join(dir, "bad.epub"));
  execFileSync("diff", ["-r", dir, join(to, "out")]);
});

// KOBO=/path/to/a/copy node --test
test("backs up a real Kobo", { skip: !process.env.KOBO }, async () => {
  const to = await fs.mkdtemp(join(tmpdir(), "backup-")), zip = await new DiskFolder(to).getFileHandle("b.zip", { create: true });
  const found = await scan(new DiskFolder(process.env.KOBO)), start = Date.now();
  const result = await backup(found, await zip.createWritable());
  console.log(result.files, "files", Math.round(result.size / 1e6), "MB", Date.now() - start, "ms");
  assert.deepEqual(result.failed, []);
  execFileSync("python3", ["-I", "-m", "zipfile", "-e", join(to, "b.zip"), join(to, "out")]);
  execFileSync("diff", ["-r", process.env.KOBO, join(to, "out")]);
  await fs.rm(to, { recursive: true });
});
