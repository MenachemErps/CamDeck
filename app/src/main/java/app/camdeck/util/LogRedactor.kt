package app.camdeck.util

/**
 * Removes secrets from a log line before it is kept. No Android in here, so every rule can be tested.
 *
 * The event log is shown in Settings, can be exported, and ends up in bug reports, so a camera address with its login, an API key or
 * a token must never be written to it. Before this only the AI keys were removed (AiKeys.scrub). Now every line goes through here:
 *  - the user and password in a camera address ("rtsp:" followed by user, password and host) are replaced by asterisks;
 *  - "password=...", "token: ...", "x-api-key: ...", "Authorization: Bearer ..." keep their name and lose the value;
 *  - "?key=...", "&token=..." in an address lose the value;
 *  - keys that are recognisable by how they start (OpenAI and Anthropic "sk-", Google "AIza", GitHub "ghp_") are masked anywhere.
 */
object LogRedactor {
    private const val MASK = "***"

    /** The login inside an address. The password may contain "@", so it runs to the last "@" before the next "/" or space. */
    private val urlLogin = Regex("""(://)([^/\s:@]+):([^/\s]+)@""")

    /** A named secret: password=abc, token: "abc", x-api-key: abc, Authorization: Bearer abc. */
    private val named = Regex(
        """(?i)\b(password|passwd|pwd|pass|token|secret|api[_-]?key|apikey|x-api-key|authorization|access_token)(\s*[=:]\s*)("?)(?:(?:bearer|basic)\s+)?[^\s&",;]+"""
    )

    /** A secret in the query part of an address: ?key=abc&x=1. */
    private val queryKey = Regex("""([?&](?:key|apikey|api_key|token|access_token)=)[^&\s]+""", RegexOption.IGNORE_CASE)

    /** Keys that can be recognised by how they start. */
    private val known = Regex("""\b(?:sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{20,}|gh[pousr]_[A-Za-z0-9]{20,})""")

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var s = text
        s = urlLogin.replace(s) { m -> m.groupValues[1] + MASK + ":" + MASK + "@" }
        s = named.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + MASK }
        s = queryKey.replace(s) { m -> m.groupValues[1] + MASK }
        s = known.replace(s, MASK)
        return s
    }
}
