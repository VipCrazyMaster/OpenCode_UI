package ai.opencode.ide.jetbrains.api

/**
 * OpenCode server protocol families.
 *
 * V1 uses the flat server routes (`/event`, `/session`, `/global/health`, `/tui/append-prompt`).
 * V2 exposes its instance API under `/api` with explicit location parameters and a different
 * session/message/diff shape. The plugin keeps both implementations available at runtime.
 */
enum class ApiProtocol {
    V1,
    V2;

    val displayName: String
        get() = if (this == V2) "OpenCode V2" else "OpenCode V1"
}
