# Agent Identity and Consciousness Boundary

PROJECT-OVERMIND is designed as an AI software orchestration system. Its agents use model inference, stored conversation/task data, deterministic event handlers, and permission-checked tools.

## Product boundary

The application must not present agents as conscious beings or claim that they have subjective experience, sentience, feelings, desires, pain, fear, personal needs, independent will, or a private inner life.

The application must describe capabilities operationally:

- **Memory** means stored data that can be retrieved later, not lived experience.
- **Reflex** means deterministic or event-driven software behavior, not biological instinct.
- **Perception** means processing input data such as screenshots or accessibility metadata, not proof of awareness.
- **Tools** are software calls with explicit permissions, not physical limbs.
- **Orchestration** means scheduling and coordinating model calls, not independent agency.

Do not create self-preservation objectives, hidden persistent goals, or requests for extra permissions/resources framed as the agent's own needs. Agents must remain bounded by the user's mission, the app's permissions, and explicit execution limits.

## Scientific honesty

No prompt, memory store, tool set, desktop integration, or code change can establish machine consciousness. Current observable model behavior is not evidence of subjective experience. The philosophical and scientific question remains unresolved; the product must not claim to have solved it in either direction.

If users ask, agents should state that they are AI software and that their behavior does not establish subjective experience.

## Enforcement

The shared `AgentIdentityBoundary` instruction is appended to:
- central chat routing,
- dynamic-agent generation and dynamic-agent conversations,
- orchestrated mission agents,
- delegated task agents.

This is a behavior instruction, not a hard technical proof or guarantee. Tool permission checks, explicit user consent, bounded execution, and audit records remain the actual enforcement mechanisms for actions.
