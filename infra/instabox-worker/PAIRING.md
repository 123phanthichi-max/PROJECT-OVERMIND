# OVERMIND InstaBox pairing bridge

This foreground, outbound-only bridge supports InstaBox accounts without Machine ID/API key access. Android creates a one-time code; the user runs the generated bootstrap command in the InstaBox terminal; the bridge claims the code and polls the Worker for permission-gated argv jobs.

## Security model
- Pairing codes contain 12 random safe-alphabet characters and expire after 5 minutes. A code is single-use.
- Android app and cloud bridge receive distinct 256-bit tokens. The Durable Object stores only SHA-256 hashes. Android encrypts its app token with Android Keystore. The bridge keeps its device token in process memory only; restarting the terminal requires a fresh pairing code.
- Requests use HTTPS and bearer authentication. The bridge opens no inbound port.
- Commands are argv arrays, never shell strings. The executable is allowlisted and cwd is confined to /data/home/project. Shell executables are not allowed.
- Queue depth is bounded; command timeout is at most 600 seconds; output is capped. Tool permissions and role checks remain in AgentToolRegistry.
- The bridge runs in the foreground. Keep the terminal session open. Ctrl+C stops it.

## Deploy
Requires a Cloudflare account with Workers and Durable Objects enabled and Wrangler authenticated. A repository commit cannot deploy this service without the account's deployment authorization.

From infra/room-relay:
```bash
npx wrangler login
npx wrangler deploy
```
Save the deployed HTTPS Worker URL and enter it in the app's Relay URL field. Existing shared-room transcript routes remain available.

## Pair
1. Enter the deployed relay URL in the app and create a pairing code.
2. Open the official InstaBox terminal page, paste the generated command, and run it.
3. Keep the terminal process open. The app reports connected after the bridge claims the code.
4. Unclaimed codes expire after five minutes.

The bootstrap script is fetched from this repository branch, so the InstaBox VM must be able to read the public GitHub raw URL.

## Routes
- POST /pairings
- POST /pairings/{code}/claim
- GET /machines/{code}/status
- POST /machines/{code}/commands
- GET /machines/{code}/commands/next
- POST /machines/{code}/results/{id}
- GET /machines/{code}/commands/{id}
- POST /machines/{code}/disconnect

## Known limitation
This bridge implements terminal argv execution and helpers built on it. It does not implement the separate InstaBox browser/computer-use API or start the desktop streaming service. Those browser tools remain unavailable without their provider integration. The Worker must be deployed before the app can pair.
