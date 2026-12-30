// Mailboxes for books on their way to a Kobo. It never sees what's in them:
// books are encrypted by the sender and decrypted on the Kobo. The protocol is
// in docs/remote.md.

export const LIMITS = {
  item: 95 * 1024 * 1024, // Workers accept request bodies up to 100 MB
  box: 300 * 1024 * 1024,
  items: 20,
  age: 7 * 24 * 60 * 60 * 1000,
};

class Refused extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

export default {
  async fetch(request, env) {
    const response = await respond(request, env);
    // Any web page may use it: the token is what counts, not where it's from.
    const headers = new Headers(response.headers);
    headers.set("Access-Control-Allow-Origin", "*");
    return new Response(response.body, { status: response.status, headers });
  },

  async scheduled(_event, env) {
    let cursor;
    do {
      const page = await env.BOXES.list({ cursor });
      const old = page.objects.filter(expired).map((o) => o.key);
      if (old.length) await env.BOXES.delete(old);
      cursor = page.truncated ? page.cursor : undefined;
    } while (cursor);
  },
};

async function respond(request, env) {
  if (request.method === "OPTIONS") {
    return new Response(null, {
      status: 204,
      headers: { "Access-Control-Allow-Methods": "GET, PUT, DELETE", "Access-Control-Allow-Headers": "Authorization, Content-Type", "Access-Control-Max-Age": "86400" },
    });
  }
  try {
    return await handle(request, env);
  } catch (e) {
    if (e instanceof Refused) return Response.json({ error: e.message }, { status: e.status });
    console.error(e);
    return Response.json({ error: "something went wrong" }, { status: 500 });
  }
}

async function handle(request, env) {
  const { pathname } = new URL(request.url);
  if (pathname === "/") return Response.redirect("https://yomochi.seastack.mv/", 302);

  const match = pathname.match(/^\/v1\/box\/([0-9a-f]{32})(?:\/([0-9a-f]{32}))?$/);
  if (!match) throw new Refused(404, "not found");
  const [, box, item] = match;

  const limiter = request.method === "PUT" ? env.WRITES : env.READS;
  const address = request.headers.get("CF-Connecting-IP") ?? "local";
  if (limiter && !(await limiter.limit({ key: address })).success) throw new Refused(429, "too many requests, try again in a minute");
  await authorize(request, box);

  const key = `${box}/${item}`;
  switch (item ? request.method : `${request.method} box`) {
    case "GET box": {
      const objects = await waiting(env, box);
      return Response.json({
        items: objects.map((o) => ({ id: o.key.slice(box.length + 1), size: o.size, uploaded: o.uploaded.getTime() })),
      });
    }
    case "PUT": {
      const size = Number(request.headers.get("Content-Length") ?? NaN);
      if (!request.body || !Number.isInteger(size) || size <= 0) throw new Refused(411, "the size of the book is required");
      if (size > LIMITS.item) throw new Refused(413, "books sent from anywhere can be up to 95 MB");
      const others = (await waiting(env, box)).filter((o) => o.key !== key);
      const used = others.reduce((sum, o) => sum + o.size, 0);
      if (others.length >= LIMITS.items || used + size > LIMITS.box) {
        throw new Refused(507, "too many books are waiting; turn on Wi-Fi on the Kobo so it can collect them");
      }
      // Fails if the sender stops early: R2 only keeps complete objects.
      await env.BOXES.put(key, request.body);
      return Response.json({ id: item }, { status: 201 });
    }
    case "GET": {
      const object = await env.BOXES.get(key);
      if (!object || expired(object)) throw new Refused(404, "no such book");
      return new Response(object.body, {
        headers: { "Content-Type": "application/octet-stream", "Content-Length": String(object.size), "Cache-Control": "no-store" },
      });
    }
    case "DELETE":
      await env.BOXES.delete(key);
      return new Response(null, { status: 204 });
    default:
      throw new Refused(405, "method not allowed");
  }
}

// A box is named after a hash of its token, so holding the token is the proof.
async function authorize(request, box) {
  const token = request.headers.get("Authorization")?.match(/^Bearer ([A-Za-z0-9_-]{43})$/)?.[1];
  if (token) {
    const bytes = Uint8Array.from(atob(token.replaceAll("-", "+").replaceAll("_", "/")), (c) => c.charCodeAt(0));
    const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes)).slice(0, 16);
    if ([...hash].map((b) => b.toString(16).padStart(2, "0")).join("") === box) return;
  }
  throw new Refused(401, "wrong link code");
}

const expired = (object) => Date.now() - object.uploaded.getTime() > LIMITS.age;

async function waiting(env, box) {
  const { objects } = await env.BOXES.list({ prefix: `${box}/` });
  return objects.filter((o) => !expired(o)).sort((a, b) => a.uploaded - b.uploaded);
}
