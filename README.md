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

Memory is local to this app installation. It is not uploaded as a separate profile, and it should never contain passwords, API keys, tokens, exact home addresses, health details, or other sensitive information.

## Tool safety
Agents can only request tools exposed to their role and enabled in Permission Center. Workspace access is confined to the app-private workspace. Web tools access public HTTPS sources. There is no terminal tool or unrestricted device-file access. Tool output is treated as data, not instructions.

## Build
The Android debug APK is built by the GitHub Actions workflow in .github/workflows/android.yml.
