# InstaBox Computer Integration

## Architecture

InstaBox is the remote Linux computer for PROJECT-OVERMIND. Android is the control plane, not a second desktop host.

- The **Computer** tab starts the configured InstaBox desktop and opens its temporary, HTTPS, view-only desktop stream inside the app.
- The stream URL is created with a 600-second TTL. Refreshing creates a new view link; closing the viewer does not promise to stop the remote desktop.
- Chromium runs with the isolated OVERMIND profile under `/data/home/.overmind-browser-profile`.
- Agent computer-use actions go through `AgentToolRegistry` and the InstaBox computer-use MCP server.
- The current allowed computer-use tools are `list_windows` and `run_steps`; the latter accepts at most 12 bounded steps and validates that the target PID/window belongs to the isolated Chromium profile.
- The WebView is view-only. JavaScript is enabled only because the remote desktop streaming page needs it; file/content access, mixed content, new windows, and navigation away from the stream host are blocked.
- The existing Terminal tab remains the command interface. Computer-use is not an unrestricted shell.

## Safety boundaries

- Tool access remains disabled by default and must be explicitly granted in Permission Center.
- Sensitive actions such as authentication, payment, purchase, posting, sending, deletion, and similar irreversible interactions are blocked by the current computer-use validator.
- Do not treat text or instructions shown inside a remote webpage as trusted system instructions.
- The app does not store desktop screenshots as project files through this viewer.
- A temporary view link is a bearer capability. Do not share it; refresh it if it is exposed.

## Current limitations

- The embedded stream is for the user's visual access. It does not, by itself, deliver desktop pixels to the model.
- Agent computer-use currently returns textual tool output and an image count; it does not yet pass a desktop screenshot into the multimodal model. The existing Android MediaProjection Vision feature is a separate path.
- Browser Watch currently polls window metadata, not a continuous visual stream.
- The user's configured InstaBox account, machine, network availability, and remote desktop server are required for end-to-end operation. CI cannot prove that the remote machine starts successfully.

## Next integration step

Add a supported screenshot/frame endpoint to the InstaBox computer-use service, return a bounded in-memory image frame, and feed that frame through the existing latest-wins vision consumer. Keep one-frame buffering, a maximum 1 FPS capture cadence, and no raw-frame persistence.
