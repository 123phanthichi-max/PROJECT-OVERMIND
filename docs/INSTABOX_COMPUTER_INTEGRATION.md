# InstaBox Computer and Terminal Integration

## Terminal pairing without Machine ID/API key

The Android app now has a one-time pairing flow for InstaBox accounts that expose a web terminal but do not provide Machine ID/API key values.

1. Deploy `infra/room-relay` to Cloudflare Workers with Durable Objects.
2. Enter the deployed HTTPS Worker URL in the app's InstaBox Pairing card.
3. Create a pairing code. The app stores its app token encrypted with Android Keystore.
4. Open the official InstaBox Terminal page, paste the generated bootstrap command, and run it.
5. The bridge claims the code once and polls the Worker over outbound HTTPS. Keep the terminal process open.
6. The app reports online only while a recent bridge heartbeat is received.

Pairing codes are 12 random safe-alphabet characters and expire after five minutes. App and bridge receive distinct tokens; Durable Objects store only token hashes. The bridge token stays in process memory. If the terminal process stops, create a new pairing code. Commands are argv arrays, shell execution is rejected, the executable is allowlisted, the working directory is confined to `/data/home/project`, and timeout/output/queue sizes are bounded.

The terminal bridge supports terminal execution and existing file/resource/project helpers built on argv execution. It does not need Machine ID or API key.

## Browser and desktop computer use

Browser/computer-use is separate from terminal pairing. Existing browser actions and desktop streaming still call the InstaBox provider API and its computer-use service. Pairing the terminal does not connect those endpoints. Until a supported provider-side bridge is added, do not claim browser/computer actions are working for an account without provider API access.

When provider integration is configured:
- Agent computer-use actions go through `AgentToolRegistry` and the InstaBox computer-use service.
- `run_steps` validates the isolated Chromium PID/window and returns a fresh screenshot for multimodal observation.
- The embedded desktop stream is view-only and uses a temporary HTTPS view link.
- Tool access is disabled by default and must be granted in Permission Center.
- Authentication, payment, purchase, posting, sending, deletion, and other impactful actions are blocked by the current validator.

## Vision and reflex

- Android MediaProjection uses a foreground service, requires explicit screen-capture consent, and can be stopped from its notification.
- The rolling perception pipeline uses a latest-wins single-frame buffer, capped frame size and a maximum 1 FPS cadence.
- The current deterministic reflex engine is diagnostic only. It can request allowed read-only status/resource checks. It cannot click, type, navigate, execute shell commands or modify files.
- Desktop watch remains a bounded provider-API operation, not a persistent cloud vision daemon.

## Deployment and verification limits

Cloudflare deployment, an actual InstaBox terminal session, browser provider access, and live vision endpoint credentials cannot be verified by GitHub unit tests. A successful CI run proves only repository tests. Do not mark end-to-end connection complete until the Worker is deployed and the user has run the pairing command on the actual InstaBox machine.
