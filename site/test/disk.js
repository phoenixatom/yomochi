// The browser's file system API, over a real folder.
import * as fs from "node:fs/promises";
import { join } from "node:path";
const named = async (promise) => { try { return await promise; } catch (e) { throw Object.assign(new Error(e.message), { name: e.code === "ENOENT" || e.code === "ENOTDIR" ? "NotFoundError" : "NotReadableError" }); } };

class Disk { constructor(path, kind) { this.path = path; this.kind = kind; this.name = path.split("/").pop(); } }
class DiskFile extends Disk {
  async getFile() {
    const stat = await named(fs.stat(this.path));
    if (stat.size && this.unreadable) throw Object.assign(new Error("I/O"), { name: "NotReadableError" });
    return Object.assign(await (await import("node:fs")).openAsBlob(this.path), { lastModified: stat.mtimeMs, name: this.name });
  }
  async createWritable() {
    const temp = this.path + ".crswap", file = await fs.open(temp, "w");
    let at = 0;
    return {
      write: async (what) => {
        const { position = at, data } = what?.type === "write" ? what : { data: what };
        const bytes = Buffer.from(await new Blob([data]).arrayBuffer());
        await file.write(bytes, 0, bytes.length, position);
        at = position + bytes.length;
      },
      truncate: (size) => file.truncate(size),
      close: async () => { await file.close(); await fs.rename(temp, this.path); },
    };
  }
}
export class DiskFolder extends Disk {
  constructor(path) { super(path, "directory"); }
  async #get(name, kind, create) {
    const path = join(this.path, name);
    if (create) await (kind === "file" ? fs.writeFile(path, "", { flag: "a" }) : fs.mkdir(path, { recursive: true }));
    const stat = await named(fs.stat(path));
    if (stat.isFile() !== (kind === "file")) throw Object.assign(new Error(name), { name: "TypeMismatchError" });
    return kind === "file" ? new DiskFile(path, "file") : new DiskFolder(path);
  }
  getFileHandle(name, { create } = {}) { return this.#get(name, "file", create); }
  getDirectoryHandle(name, { create } = {}) { return this.#get(name, "directory", create); }
  removeEntry(name) { return named(fs.rm(join(this.path, name))); }
  async *entries() { for (const e of await fs.readdir(this.path, { withFileTypes: true })) yield [e.name, e.isFile() ? new DiskFile(join(this.path, e.name), "file") : new DiskFolder(join(this.path, e.name))]; }
  async *values() { for await (const [, handle] of this.entries()) yield handle; }
}
