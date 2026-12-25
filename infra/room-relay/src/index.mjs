const ROOM_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_MESSAGES = 300;
const MAX_BODY_BYTES = 8192;
const ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

export function isValidRoomId(value) {
  return typeof value === "string" && /^[A-HJ-NP-Z2-9]{12}$/.test(value);
}

export function validateMessage(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("invalid_message");
  const sender = typeof value.sender === "string" ? value.sender.trim() : "";
  const recipient = typeof value.recipient === "string" ? value.recipient.trim() : "";
  const content = typeof value.content === "string" ? value.content.trim() : "";
  const clientMessageId = typeof value.clientMessageId === "string" ? value.clientMessageId.trim() : "";
  if (!sender || sender.length > 40 || !/^[\p{L}\p{N} _.-]+$/u.test(sender)) throw new Error("invalid_sender");
  if (!recipient || recipient.length > 40 || !/^[\p{L}\p{N} _.-]+$/u.test(recipient)) throw new Error("invalid_recipient");
  if (!content || content.length > 4000) throw new Error("invalid_content");
  if (!clientMessageId || clientMessageId.length > 80 || !/^[A-Za-z0-9_-]+$/.test(clientMessageId)) throw new Error("invalid_client_message_id");
  return { sender, recipient, content, clientMessageId };
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "access-control-allow-origin": "*",
      "access-control-allow-methods": "GET,POST,OPTIONS",
      "access-control-allow-headers": "content-type"
    }
  });
}

function randomRoomId() {
  const bytes = crypto.getRandomValues(new Uint8Array(12));
  return Array.from(bytes, byte => ROOM_ALPHABET[byte & 31]).join("");
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return json({ ok: true });
    if (url.pathname === "/health" && request.method === "GET") {
      return json({ service: "overmind-room-relay", version: 1, status: "ok" });
    }
    if (url.pathname === "/rooms" && request.method === "POST") {
      const roomId = randomRoomId();
      const stub = env.ROOMS.get(env.ROOMS.idFromName(roomId));
      const initialized = await stub.fetch("https://room.internal/init", { method: "POST" });
      if (!initialized.ok) return json({ error: "room_initialization_failed" }, 503);
      const room = await initialized.json();
      return json({ roomId, expiresAt: room.expiresAt }, 201);
    }
    const match = url.pathname.match(/^\/rooms\/([A-HJ-NP-Z2-9]{12})\/messages$/);
    if (!match) return json({ error: "not_found" }, 404);
    const roomId = match[1];
    if (!isValidRoomId(roomId)) return json({ error: "invalid_room_id" }, 400);
    const stub = env.ROOMS.get(env.ROOMS.idFromName(roomId));
    if (request.method === "GET") {
      const after = Number(url.searchParams.get("after") || "0");
      if (!Number.isSafeInteger(after) || after < 0) return json({ error: "invalid_cursor" }, 400);
      return stub.fetch("https://room.internal/messages?after=" + after, { method: "GET" });
    }
    if (request.method === "POST") {
      const raw = await request.text();
      if (new TextEncoder().encode(raw).byteLength > MAX_BODY_BYTES) return json({ error: "body_too_large" }, 413);
      let body;
      try { body = JSON.parse(raw); } catch { return json({ error: "invalid_json" }, 400); }
      let message;
      try { message = validateMessage(body); } catch (error) {
        return json({ error: String(error.message || "invalid_message") }, 400);
      }
      return stub.fetch("https://room.internal/messages", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(message)
      });
    }
    return json({ error: "method_not_allowed" }, 405);
  }
};

export class RoomHub {
  constructor(state) { this.state = state; }

  async fetch(request) {
    const url = new URL(request.url);
    return this.state.blockConcurrencyWhile(async () => {
      const now = Date.now();
      let meta = await this.state.storage.get("meta");
      if (url.pathname === "/init" && request.method === "POST") {
        if (!meta || meta.expiresAt <= now) {
          await this.state.storage.deleteAll();
          meta = { createdAt: now, expiresAt: now + ROOM_TTL_MS, nextSequence: 1 };
          await this.state.storage.put("meta", meta);
          await this.state.storage.put("messages", []);
        }
        return json({ expiresAt: meta.expiresAt });
      }
      if (!meta || meta.expiresAt <= now) {
        await this.state.storage.deleteAll();
        return json({ error: "room_expired" }, 410);
      }
      if (url.pathname === "/messages" && request.method === "GET") {
        const after = Number(url.searchParams.get("after") || "0");
        const messages = (await this.state.storage.get("messages")) || [];
        const filtered = messages.filter(item => item.sequence > after);
        return json({
          messages: filtered,
          cursor: messages.length ? messages[messages.length - 1].sequence : after,
          expiresAt: meta.expiresAt
        });
      }
      if (url.pathname === "/messages" && request.method === "POST") {
        let body;
        try { body = validateMessage(await request.json()); } catch (error) {
          return json({ error: String(error.message || "invalid_message") }, 400);
        }
        const rateKey = "rate:" + body.sender.toLowerCase();
        const rate = await this.state.storage.get(rateKey) || { startedAt: now, count: 0 };
        const activeRate = now - rate.startedAt >= 60_000 ? { startedAt: now, count: 0 } : rate;
        if (activeRate.count >= 40) return json({ error: "rate_limited" }, 429);
        const messages = (await this.state.storage.get("messages")) || [];
        const duplicate = messages.find(item => item.clientMessageId === body.clientMessageId && item.sender === body.sender);
        if (duplicate) return json({ message: duplicate, duplicate: true });
        const message = {
          sequence: meta.nextSequence,
          clientMessageId: body.clientMessageId,
          sender: body.sender,
          recipient: body.recipient,
          content: body.content,
          createdAt: now
        };
        messages.push(message);
        await this.state.storage.put("messages", messages.slice(-MAX_MESSAGES));
        await this.state.storage.put(rateKey, { startedAt: activeRate.startedAt, count: activeRate.count + 1 });
        meta = { ...meta, nextSequence: meta.nextSequence + 1 };
        await this.state.storage.put("meta", meta);
        return json({ message });
      }
      return json({ error: "not_found" }, 404);
    });
  }
}
