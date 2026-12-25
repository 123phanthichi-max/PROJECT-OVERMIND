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


## Model Hub and inference routing

- Model Hub discovers Hugging Face repositories, lists compatible weight files, downloads to app-private staging, and verifies size plus SHA-256 before registering a model in Model Library.
- Model Library records verified local artifacts and supports pinning. It does not automatically delete, convert, or activate a file.
- Inference Router connects to an OpenAI-compatible server such as a separately launched llama.cpp server. Use an HTTPS endpoint for remote machines; plain HTTP is restricted to `localhost` for a same-device server.
- Run **Kiểm tra** to query `/models`, then **Benchmark** to send a short smoke request to `/chat/completions`. Only after both succeed can the endpoint be set as the global Custom route.
- Activating the global route preserves role-specific agent routes. Roles with their own provider/model override continue to use that override.
- The benchmark reports response latency, estimated output tokens/second and available device RAM. It does not measure reasoning quality or prove that a local model file is loaded.
- Hugging Face OAuth remains read-only. InstaBox currently provides bounded terminal and text-file operations, not a bulk binary relay. Repository upload, large-file relay and automatic llama.cpp process launch are not claimed as implemented.
