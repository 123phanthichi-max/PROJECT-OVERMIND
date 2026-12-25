# Hybrid Agent Architecture

PROJECT-OVERMIND uses a unified Hybrid Agent Core in controlled mode.

## Components

- **Core / Commander:** receives the mission, classifies it and coordinates work.
- **Model router:** existing per-role API routes remain the source of model/provider configuration. Task classification recommends FAST, DEEP or VISION capability tiers; it does not invent endpoints or silently change credentials.
- **Tool Engine:** AgentToolRegistry executes only allowlisted tools enabled in Permission Center.
- **Vision:** computer-use tools return fresh screenshots to the configured multimodal endpoint. A text-only observation is not treated as a screenshot.
- **Reflex:** deterministic VisionReflexPolicy may request bounded, read-only diagnostics. It cannot click, type, navigate or run shell commands by itself.
- **Memory / Message Bus:** existing stores retain mission history and agent handoffs.

## Controlled autonomy

Controlled mode is the default. Tool permissions are explicit opt-ins. Mutating workspace actions are disabled by default; InstaBox and browser tools remain disabled until granted. The model cannot grant itself permission. Missing permission means stop and report, not retry through another route.

Sensitive external actions (authentication, posting, purchases, payments, destructive actions and age-restricted content) remain blocked by the existing computer-use validator and policy.

## Hybrid routing policy

The local classifier chooses a task profile:
- QUICK -> FAST / Commander
- REASONING -> DEEP / Commander
- RESEARCH -> DEEP / Researcher
- BUILD -> DEEP / Builder
- COMPUTER -> VISION / Builder

This profile is advisory routing metadata, not a capability grant. Existing role-specific model routes remain authoritative until an explicit provider/model selection is configured.

## Credit

Each permitted tool invocation costs 10 local demo credits. A failed runtime attempt is charged because execution was invoked. Permission and role checks happen before debit. This client-side balance is not tamper-resistant billing; public monetization requires a server-authoritative ledger with idempotency.

## Limitations

This layer adds deterministic task classification and controlled-mode policy. It does not create model consciousness, train models, guarantee model quality, or replace end-to-end tests against a connected InstaBox VM and multimodal endpoint.
