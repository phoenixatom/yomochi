import assert from "node:assert/strict";
import { test } from "node:test";
import worker, { LIMITS } from "../src/index.js";

// From internal/remote/remote_test.go.
const box = "06504da6d8253c12d443e055b449ccc4";
const token = "dheVv82a3VFEXjHbc5whRj9pzfJF98jXSOnE4QaWJ9s";
const id = (n) => n.toString(16).padStart(32, "0");

function setup() {
  const store = new Map();
  const env = {
    BOXES: {
      async list({ prefix = "" } = {}) {
        return { truncated: false, objects: [...store.values()].filter((o) => o.key.startsWith(prefix)) };
      },
      async put(key, body) {
        const bytes = new Uint8Array(await new Response(body).arrayBuffer());
        store.set(key, { key, size: bytes.length, uploaded: new Date(), body: bytes });
      },
      async get(key) { return store.get(key) ?? null; },
      async delete(keys) { for (const k of [keys].flat()) store.delete(k); },
    },
  };
  const call = (method, path, { body, auth = token, size } = {}) =>
    worker.fetch(new Request(`https://relay.test/v1/box/${path}`, {
      method, body, duplex: "half",
      headers: { ...(auth && { Authorization: `Bearer ${auth}` }), ...(body && { "Content-Length": String(size ?? body.length) }) },
    }), env);
  return { store, env, call };
}

test("a book waits until it's collected", async () => {
  const { call } = setup();
  assert.equal((await call("PUT", `${box}/${id(1)}`, { body: "secret" })).status, 201);
  const { items } = await (await call("GET", box)).json();
  assert.deepEqual(items.map((i) => [i.id, i.size]), [[id(1), 6]]);
  assert.equal(await (await call("GET", `${box}/${id(1)}`)).text(), "secret");
  assert.equal((await call("DELETE", `${box}/${id(1)}`)).status, 204);
  assert.equal((await call("GET", `${box}/${id(1)}`)).status, 404);
  assert.deepEqual((await (await call("GET", box)).json()).items, []);
});

test("only the right token opens a box", async () => {
  const { call } = setup();
  for (const auth of [null, "nope", (token[0] === "A" ? "B" : "A") + token.slice(1)]) {
    for (const method of ["GET", "DELETE"]) assert.equal((await call(method, `${box}/${id(1)}`, { auth })).status, 401);
  }
  assert.equal((await call("GET", "f".repeat(32))).status, 401);
  assert.equal((await call("GET", "../secrets")).status, 404);
});

test("limits", async () => {
  const { call, store } = setup();
  assert.equal((await call("PUT", `${box}/${id(1)}`, { body: "x", size: LIMITS.item + 1 })).status, 413);
  for (let n = 0; n < LIMITS.items; n++) assert.equal((await call("PUT", `${box}/${id(n)}`, { body: "x" })).status, 201);
  assert.equal((await call("PUT", `${box}/${id(99)}`, { body: "x" })).status, 507);
  assert.equal((await call("PUT", `${box}/${id(3)}`, { body: "again" })).status, 201, "sending one again is fine");
  store.get(`${box}/${id(0)}`).size = LIMITS.box;
  assert.equal((await call("PUT", `${box}/${id(3)}`, { body: "x" })).status, 507);
});

test("old books disappear", async () => {
  const { call, env, store } = setup();
  await call("PUT", `${box}/${id(1)}`, { body: "old" });
  await call("PUT", `${box}/${id(2)}`, { body: "new" });
  store.get(`${box}/${id(1)}`).uploaded = new Date(Date.now() - LIMITS.age - 1000);
  assert.equal((await call("GET", `${box}/${id(1)}`)).status, 404);
  await worker.scheduled({}, env);
  assert.deepEqual([...store.keys()], [`${box}/${id(2)}`]);
});
