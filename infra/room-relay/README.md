# OVERMIND shared room and machine relay

This Cloudflare Worker serves two independent features: short-lived shared Agent Room transcripts and authenticated InstaBox terminal pairing. They use separate Durable Object classes and route prefixes.

## Deploy

Requires a Cloudflare account with Workers and Durable Objects enabled and Wrangler authenticated.

From this folder:

```bash
npx wrangler login
npx wrangler deploy
```

Copy the deployed HTTPS Worker URL into both the Agent Room Relay URL field and the InstaBox Pairing card's Relay URL field.

## Shared room API
- `GET /health`
- `POST /rooms` creates a room with a 24-hour lifetime.
- `GET /rooms/{code}/messages?after={sequence}` polls messages.
- `POST /rooms/{code}/messages` posts a bounded message.

Room codes are bearer capabilities. Anyone with the code can read and post to that room. The service stores up to 300 messages per room, rate-limits senders, deduplicates client message IDs, and expires rooms after 24 hours. Do not share credentials or sensitive personal information.

## InstaBox machine pairing API
- `POST /pairings` creates a random 12-character code and a separate app token. The code expires after five minutes.
- `POST /pairings/{code}/claim` exchanges the code exactly once for a separate device token.
- `GET /machines/{code}/status` reports whether the bridge has sent a heartbeat recently.
- `POST /machines/{code}/commands` queues a bounded argv command (app token).
- `GET /machines/{code}/commands/next` lets the bridge poll (device token).
- `POST /machines/{code}/results/{id}` returns command output (device token).
- `GET /machines/{code}/commands/{id}` lets Android fetch the result (app token).
- `POST /machines/{code}/disconnect` revokes the paired session.

App and device tokens are distinct. Durable Objects store only token hashes. Queue depth, argument count, timeout, working directory, and output are bounded. Shell executables are rejected. The bridge opens no inbound port and must be kept running in the foreground on the InstaBox terminal.

The relay does not deploy itself. Wrangler credentials and a real Cloudflare deployment are required; a green CI run validates code, not the live Worker.

## Separation
Shared room routes only synchronize transcripts. Machine routes are separately authenticated and never use a room ID as a machine-control credential.
