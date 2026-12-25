# Open-source AI repository research for PROJECT-OVERMIND

**Reviewed:** 2026-12-24  
**Purpose:** Learn from public implementations and adapt architecture patterns to OVERMIND. This is a design reference, not a dependency or source-code import list.

## Repositories reviewed

| Repository | License verified from repository | Useful ideas | Fit for OVERMIND |
|---|---|---|---|
| [JetBrains/koog](https://github.com/JetBrains/koog) | Apache-2.0 | Fault-tolerant agent workflows, resumable checkpoints, history compression, model switching, MCP, tracing and RAG. | High. Reuse the design ideas around run traces, explicit checkpoints and reliable model fallback. Do not replace the existing orchestrator without a migration plan. |
| [google/adk-kotlin](https://github.com/google/adk-kotlin) | Apache-2.0 | Runner/event model, sessions and state, modular tools, multi-agent composition, Android and on-device/cloud agent paths. | High. Useful reference for a typed event stream and a future hybrid cloud/local agent runtime. |
| [NeuroMarshal/LocalChat](https://github.com/NeuroMarshal/LocalChat) | Apache-2.0 | Pure-Kotlin core separated from Android UI, bounded lexical retrieval, BM25/trigram search, optional semantic RAG and visible tool-call cards. | High. A lightweight local retrieval layer can be added without forcing a large inference engine or model download. |
| [Sanuu7/AndroidHarness](https://github.com/Sanuu7/AndroidHarness) | MIT | Android-first coding agent, transparent tool cards, workspace boundaries, approvals, resumable goal loops and diff-oriented changes. | Very high. Especially relevant to the Builder + InstaBox workflow. Adapt the inspectable activity feed and resumable mission concepts, not its broad shell-control surface. |
| [NickMonrad/kernel-ai-assistant](https://github.com/NickMonrad/kernel-ai-assistant) | Apache-2.0 | Brain-Memory-Action separation, deterministic intent routing, local persistent memory, semantic recall and native skills. | High. Good long-term direction for memory and Android-native actions, while keeping model decisions separate from permission-checked execution. |
| [langchain4j/langchain4j](https://github.com/langchain4j/langchain4j) | Apache-2.0 | Provider adapters, tool calling, structured outputs, guardrails, RAG, observability and model-independent tests. | Medium-high. Good reference for contracts and tests; a full dependency may be unnecessary for the current Android app. |

## Design decisions

1. **Keep the existing Kotlin orchestrator for now.** OVERMIND already has Commander, Researcher, Builder, Critic, a Message Bus, permission checks, model failover and an agent vault. Replacing it with a framework would create migration risk and may increase APK size.
2. **Make execution observable.** Expose stage state, tool activity, short results and failures in the unified chat. This borrows the event-stream and tool-card ideas from Koog, ADK and AndroidHarness.
3. **Add durable recovery incrementally.** Persist a mission checkpoint and a bounded event history before attempting automatic resume. A restored app must never silently repeat a non-idempotent tool call.
4. **Prefer lightweight retrieval first.** Start with lexical search and bounded local indexes inspired by LocalChat. Semantic embeddings remain optional and must be downloaded only after an explicit user choice.
5. **Keep model output untrusted.** All actions still pass through OVERMIND's role allowlist, permission center, workspace confinement and InstaBox command validation.
6. **Do not import model weights or heavy native runtimes by default.** The app targets modest Android hardware; optional local inference should be a separate, opt-in capability.

## First adaptation in this change

Add a compact, expandable **Mission Trace** card to the unified chat. It presents the existing agent stages, current status, details and a bounded output/tool-audit preview. It uses the current in-memory stage stream and adds no new dependency, permission or background service.

## License and reuse note

This change records repository URLs, observed architecture patterns and license identifiers only. It does not copy source files or vendor code from these projects. If future work copies or adapts code, preserve the upstream copyright and license notices, record the exact source revision, and review any bundled third-party dependencies separately.

## Source repositories

- https://github.com/JetBrains/koog
- https://github.com/google/adk-kotlin
- https://github.com/NeuroMarshal/LocalChat
- https://github.com/Sanuu7/AndroidHarness
- https://github.com/NickMonrad/kernel-ai-assistant
- https://github.com/langchain4j/langchain4j
