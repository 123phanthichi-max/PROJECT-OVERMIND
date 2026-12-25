# PROJECT-OVERMIND

PROJECT-OVERMIND is a user-controlled Android multi-agent workspace. It connects configured external language models through OpenAI-compatible API routes; it does not train or host its own foundation model.

## Agent roles
- Commander: planning, coordination, and final synthesis.
- Researcher: web research and evidence analysis.
- Builder: workspace deliverables and implementation.
- Critic: independent review and risk analysis.

See AGENT_IDENTITY.md for the shared agent constitution and collaboration protocol.

## Local user memory
The app keeps user-approved facts in an app-private user_memory.json file. Memory is not inferred automatically from ordinary chat. The user must explicitly start a message with a save command, for example: Hãy ghi nhớ: tôi thích câu trả lời ngắn gọn.

To clear the file, say: Xóa toàn bộ bộ nhớ.

The file is stored in the app-private storage on this device, but saved facts are added to model system prompts and therefore sent to the API provider selected for each request. Do not save passwords, API keys, tokens, exact home addresses, health details, or other sensitive information. Memory does not sync between devices.

## Tool safety
Agents can only request tools exposed to their role and enabled in Permission Center. Workspace access is confined to the app-private workspace. Web tools access public HTTPS sources. There is no terminal tool or unrestricted device-file access. Tool output is treated as data, not instructions.

## Build
The Android debug APK is built by the GitHub Actions workflow in .github/workflows/android.yml. The optional shared-room relay is deployed separately from `infra/room-relay`; it synchronizes bounded chat transcripts, not agent execution or credentials. The Terminal tab connects to the configured InstaBox machine and exposes a fixed allowlist of auditable commands; it is not an unrestricted shell.

## Behavioral identity

`AgentPersonaEngine` injects a distinct operating persona for Commander, Researcher, Builder and Critic. Ordinary chat uses the general OVERMIND Assistant identity instead of asking the user to choose a role. These are behavioral instructions, not claims of model consciousness.


## Model discovery and API inference

- Hugging Face Hub integration is used to discover model repositories and inspect model metadata.
- Model inference is API-only. Configure an OpenAI-compatible provider in API Settings and assign provider/model routes to Commander, Researcher, Builder and Critic.
- The app does not load or execute model weights on Android. Local llama.cpp/JNI inference has been removed from the active build.
- Inference Router can probe an HTTPS OpenAI-compatible endpoint, run a smoke benchmark and activate a remote route.
- Keep provider API keys in the Android Keystore-backed vault. Never commit API keys or put them in public repository files.
- InstaBox remains available for browser, terminal and workspace tools; it is not an inference runtime in this API-first configuration.
- Hugging Face OAuth is used for Hub account access and metadata. It is not itself an inference API key or a source of unlimited inference compute.


## Credit and deployment boundaries

The current CR meter is a local demo balance stored on-device. It is not a server-authoritative account ledger, payment system, or anti-tamper billing system. Do not represent it as real purchased credit. A real ledger requires a user identity/authentication provider and a billing/top-up policy.

The InstaBox pairing Worker is source-complete and covered by unit tests, but it is not deployed by GitHub Actions. Deployment requires an authorized Cloudflare account. Browser/computer-use API access is separate from the terminal bridge. The debug APK is built as a CI artifact after Android unit tests pass; it is not a signed production release.
