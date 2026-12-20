# OpenCode-inspired DroidPilot architecture

This document maps OpenCode concepts to the native Android implementation. It is an adaptation, not a port of OpenCode's Bun/TypeScript runtime.

## Design constraints

- Keep the app native: Kotlin, Jetpack Compose, Android lifecycle and storage APIs.
- Keep provider credentials in Android Keystore-backed storage.
- Keep Python execution in the isolated Android sandbox service.
- Keep MCP as the common tool contract; do not create a second unrelated tool system.
- Treat web pages, attachments, model output and plugin metadata as untrusted input.
- Enforce permissions in the execution layer, not only in the system prompt or tool list.

## OpenCode concept mapping

| OpenCode | DroidPilot today | Target adaptation |
|---|---|---|
| Primary agents: Build / Plan | Build/Plan plus user-managed named profiles with prompt, optional model override and per-profile ordered permissions | Per-profile permissions and persistent session selection (implemented) |
| Tool registry and execution loop | Embedded MCP registry and bounded tool-call loop | Typed tool lifecycle, progress events, cancellation and structured outputs |
| Permissions: allow / ask / deny | Phone-specific settings; Plan mode hard-denies side effects | Central policy rules by tool/resource, approval UI, session-scoped and persistent grants |
| Sessions and messages | JSON-backed ChatHistoryStore and conversation selector | Durable message/tool event timeline, resume after process death, fork and rename |
| Streaming and events | OpenAI-compatible and Anthropic Messages SSE text/tool-call streaming, live tool progress and a Stop control that disconnects the active provider request and rejects pending approvals | Reconnect-safe persisted event timeline |
| Compaction | Deterministic context-budget compaction with an extracted summary of older turns, preserved recent messages and intact tool-call/result boundaries | Provider-generated rolling summaries, model-aware token accounting and user-editable checkpoints |
| Snapshots / undo | Generated files and workspace export; no general file rollback | Per-task workspace snapshots and safe undo for files the app itself changed |
| MCP servers | Embedded local MCP JSON-RPC runtime | Remote MCP transports, authentication, connection state and per-server permissions |
| Plugins | Declarative manifests and instruction plugins | Capability-scoped executable adapters only after sandbox and signature verification |
| Subagents | Synchronous delegated child runs: Explore, General and Reviewer; each receives a bounded copy of recent user/assistant context, runs in Plan mode, has a fixed read-only tool allowlist and cannot delegate recursively | Background child sessions, durable child transcripts, independent model overrides and parent notifications |\n| Skills | User instruction records | Discoverable SKILL.md-style workflows loaded only when relevant |
| Commands | No slash-command dispatcher | User-defined prompt templates with validated arguments |
| Provider/model catalog | User-managed OpenAI-compatible and Anthropic providers | Model capability metadata, context limits, tool/image/streaming support and tested fallback rules |

## Agent modes implemented

### Build

- May use the currently registered tools.
- Explicit code-execution requests require the Python tool in the OpenAI-compatible flow.
- Existing phone-control settings remain an additional safety gate.

### Plan

- Only exposes web.search, web.open, phone.status and phone.read_screen when those tools are registered.
- Does not expose Python execution, file/PDF creation, or device-mutating tools.
- Rejects a tool call outside the mode's allowlist even if a model emits one anyway.
- Uses a mode-specific system instruction and can be switched from the chat composer.

The allowlist is intentionally conservative. Add a tool to Plan only after its handler is verified to be read-only.

## Recommended implementation sequence

1. **Agent and tool policy foundation** — Build/Plan modes, execution-time allowlist enforced by the MCP protocol, validated custom primary-agent profiles, per-profile ALLOW/ASK/DENY rules, persistent profile storage, profile management UI, and per-conversation chat selection (implemented).
2. **Central permission service** — ordered allow/ask/deny rules, pending approval records, one-time and session grants, and a visible approval/rejection UI. A denial must never be silently retried as an allowed operation.
3. **Streaming agent loop** — OpenAI-compatible and Anthropic Messages API SSE text and partial tool-call assembly, visible tool status/results, and cooperative cancellation are implemented. Stop disconnects the active provider HTTP request and releases pending approval waits. An already-running synchronous tool handler is allowed to finish before the loop stops. Next: persisted/reconnect-safe events.
4. **Session timeline** — chat messages and the tool execution timeline are persisted per conversation and restored when that conversation is reopened. Persist active execution state and safely resume unfinished sessions after Android process recreation.
5. **Context management** — deterministic character-budget compaction is implemented: older turns are converted into a labelled extraction, recent messages are retained, attachment binary data is excluded from summaries, and tool calls are kept with their matching results. Next: provider-generated rolling summaries, model-aware token accounting and editable checkpoints.
6. **Workspace and undo** — project roots using Storage Access Framework; capture only files changed by DroidPilot; preview a rollback before applying it. This is not a substitute for backups.
7. **Subagents** — a first synchronous delegation path is implemented: Explore, General and Reviewer run as isolated child model calls with bounded context, Plan-mode enforcement, read-only MCP allowlists and no recursive delegation. Next: background execution, durable child sessions, model overrides and parent notifications.\n8. **Skills and commands** — discoverable SKILL.md-style workflows, validated slash-command templates and argument expansion.
8. **Remote MCP and executable extensions** — transport/authentication, signatures, capability declarations and isolated execution before third-party code is enabled.

## Security invariants

- A tool omitted from the model's advertised tool list must still be rejected at execution time.\n- Subagents receive a fresh prompt, bounded untrusted parent context and an explicit read-only allowlist; they never inherit the parent's complete tool registry or permission grants.
- Plan mode cannot run side-effecting tools.
- Unknown tools and malformed arguments fail closed.
- Plugin-declared permissions are not proof of granted permissions.
- No arbitrary downloaded plugin code executes in the app process.
- Approval decisions are explicit and auditable; no success message is shown until the handler confirms success.
- Snapshot rollback must identify affected files and warn that external side effects cannot be undone.

## Official OpenCode references

- Agents: https://opencode.ai/docs/agents/
- Tools: https://opencode.ai/docs/tools/
- Permissions and policies: https://opencode.ai/docs/permissions/ and https://opencode.ai/docs/policies/
- Providers: https://opencode.ai/docs/providers/
- MCP servers: https://opencode.ai/docs/mcp-servers/
- Plugins: https://opencode.ai/docs/plugins/
- Skills: https://opencode.ai/docs/skills/
- Commands: https://opencode.ai/docs/commands/
- Sessions and API: https://opencode.ai/docs/build/api
- Compaction: https://opencode.ai/docs/compaction/
- Snapshots: https://opencode.ai/docs/snapshots/
- Attachments: https://opencode.ai/docs/attachments/
