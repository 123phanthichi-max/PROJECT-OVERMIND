# Hybrid Agent Architecture

PROJECT-OVERMIND uses a unified Hybrid Agent Core in controlled mode.

## Components

- **Core / Commander:** receives the mission, classifies it and coordinates work.
- **Model router:** existing per-role API routes remain the source of model/provider configuration. Task classification recommends FAST, DEEP or VISION capability tiers; it does not invent endpoints or silently change credentials.
- **Tool Engine:** AgentToolRegistry executes only allowlisted tools enabled in Permission Center.
- **Vision:** computer-use tools return fresh screenshots to the configured multimodal endpoint. A text-only observation is not treated as a screenshot.
- **Reflex:** after a successful browser observation/watch, VisionReflexPolicy can request only `instabox.status` or `instabox.resources` when the same role has separately enabled that diagnostic permission. A per-mission cooldown prevents repeated diagnostics. It cannot click, type, navigate or run shell commands by itself.
- **Observe → decide → act → verify:** `run_steps` returns a fresh screenshot to the configured vision endpoint; the resulting observation is fed back to the model, which may request another permission-gated tool. The loop records tool results and stops on duplicate requests or exhausted credits.
- **Memory / Message Bus:** existing stores retain mission history and agent handoffs.

## Controlled autonomy

Controlled mode is the default. Tool permissions are explicit opt-ins. All workspace mutations, including formatting and line transforms, are disabled by default; InstaBox and browser tools remain disabled until granted. The model cannot grant itself permission. Missing permission means stop and report, not retry through another route.

Sensitive external actions (authentication, posting, purchases, payments, destructive actions and age-restricted content) remain blocked by the existing computer-use validator and policy.

## Hybrid routing policy

The local classifier chooses a task profile:
- QUICK -> FAST / Commander
- REASONING -> DEEP / Commander
- RESEARCH -> DEEP / Researcher
- BUILD -> DEEP / Builder
- COMPUTER -> VISION / Builder

This profile is advisory routing metadata, not a capability grant. The Commander stage and approved board tasks select the profile's configured model route; tool permissions continue to use the actual agent role, not the selected model route.

## Credit

Each permitted tool invocation costs 10 local demo credits. There is no fixed per-task tool-call count; the remaining balance is the budget. Exact repeated requests are stopped to prevent duplicate loops. A missing permission or insufficient credit stops the agent loop immediately instead of allowing it to keep requesting alternate tools. A failed runtime attempt is charged because execution was invoked. Permission and role checks happen before debit. This client-side balance is not tamper-resistant billing; public monetization requires a server-authoritative ledger with idempotency.

## Limitations

The current InstaBox API client still expects an InstaBox Machine ID and API key. The proposed terminal-page + one-time pairing-code bridge is not implemented yet, so accounts that do not have those credentials cannot use this connection path. The local credit meter is also not server-authoritative. This layer does not create model consciousness, train models, guarantee model quality, or replace end-to-end tests against a connected InstaBox VM and multimodal endpoint.
