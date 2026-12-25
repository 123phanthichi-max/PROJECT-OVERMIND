# OVERMIND shared room relay

This optional Cloudflare Worker provides short-lived, code-based shared chat rooms for the Android Agent Room screen.

## Deploy

1. Create a Cloudflare Workers project and install Wrangler.
2. From this folder run `npx wrangler deploy`.
3. Copy the deployed HTTPS worker URL into OVERMIND > Room > Relay URL.
4. Create a room on one device and join with the generated 12-character code on another.

## API

- `GET /health`
- `POST /rooms` creates a room with a 24-hour lifetime.
- `GET /rooms/{code}/messages?after={sequence}` polls messages.
- `POST /rooms/{code}/messages` posts a bounded message.

The room code is a bearer capability: anyone who has it can read and post to that room. Share it only with intended participants. The service stores up to 300 messages per room, applies a per-sender rate limit, deduplicates client message IDs, and expires rooms after 24 hours. Do not share passwords, API keys, private tokens, or sensitive personal information.

This relay synchronizes the room transcript only. It does not remotely execute agents, share provider credentials, or make two devices' local mission runtimes identical. Local orchestration and tool permissions remain on each device.
