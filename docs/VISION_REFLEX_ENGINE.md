# Vision Reflex Engine

Vision Stream can optionally run a small deterministic reflex after a new semantic observation arrives.

## Current reflexes

- Connection failures (for example HTTP 5xx, connection refused/timeouts, or a disconnected browser) request `instabox.status`.
- Memory or disk warnings request `instabox.resources`.
- All other observations do nothing.

The reflex policy is local and deterministic. It does not ask the model to invent an action, and it cannot click, type, navigate, execute shell commands, or modify files.

## Safety and controls

- Reflexes are **off by default** and can be enabled in the Vision screen.
- Each tool must also be individually enabled for the Builder role in Permission Center. If permission is off, the reflex is recorded as blocked.
- Calls reuse `AgentToolRegistry.executeCall`, so the existing role allowlist, permission checks, argument validation, audit result, and one-credit-per-invocation accounting still apply.
- A per-event cooldown prevents repeated observations from spamming diagnostics.
- The only currently eligible tools are read-only VM status and resource metrics.
- Screen capture still requires Android's MediaProjection consent. Frames remain in the rolling in-memory pipeline and are sent to the configured multimodal endpoint.

## Current limits

This is a first safe reflex layer, not general autonomous computer use. It reacts only to the explicit signal phrases in `VisionReflexPolicy`. It does not perform mouse-coordinate guessing or issue UI actions. A later computer-use action layer must add per-action risk classification, explicit approval for impactful actions, and post-action verification before enabling clicks or typing.
