package app.shilex.android.ai

import java.net.URI

data class KeyValidationResult(
    val valid: Boolean,
    val message: String? = null,
)

/**
 * Pure format validation and display redaction for provider API keys and custom base URLs.
 * Never logs or prints raw secrets.
 */
object KeyValidator {

    fun validateApiKey(provider: AiProvider, rawKey: String): KeyValidationResult {
        val key = rawKey.trim()
        if (key.isEmpty()) {
            return if (!provider.requiresKey) {
                KeyValidationResult(true)
            } else {
                KeyValidationResult(false, "Enter your ${provider.shortName} API key first.")
            }
        }
        if (key.any(Char::isWhitespace)) {
            return KeyValidationResult(false, "API key cannot contain spaces or line breaks.")
        }
        if (key.length < 16) {
            return KeyValidationResult(false, "That API key looks too short.")
        }
        return when (provider) {
            AiProvider.GEMINI -> if (!key.startsWith("AIza")) {
                KeyValidationResult(false, "Gemini API keys usually start with \"AIza\". Check the key and try again.")
            } else {
                KeyValidationResult(true)
            }
            AiProvider.OPENAI -> if (!key.startsWith("sk-")) {
                KeyValidationResult(false, "OpenAI API keys start with \"sk-\".")
            } else {
                KeyValidationResult(true)
            }
            AiProvider.CLAUDE -> if (!key.startsWith("sk-ant-")) {
                KeyValidationResult(false, "Anthropic Claude API keys start with \"sk-ant-\".")
            } else {
                KeyValidationResult(true)
            }
            AiProvider.CUSTOM -> KeyValidationResult(true)
        }
    }

    fun validateBaseUrl(rawUrl: String): KeyValidationResult {
        val url = rawUrl.trim()
        if (url.isEmpty()) return KeyValidationResult(false, "Enter the API base URL (e.g. https://openrouter.ai/api/v1).")
        val uri = runCatching { URI(url) }.getOrNull() ?: return KeyValidationResult(false, "Invalid URL format.")
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty()) return KeyValidationResult(false, "Base URL must include a host name.")
        if (scheme == "https") return KeyValidationResult(true)
        val localHost = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host.startsWith("192.168.")
        return if (scheme == "http" && localHost) {
            KeyValidationResult(true)
        } else {
            KeyValidationResult(false, "Use https:// for remote servers (http:// is allowed only for local network servers).")
        }
    }

    /** Safe masked preview showing at most prefix + last 4 chars; never exposes secret contents. */
    fun mask(rawKey: String?): String {
        val k = rawKey?.trim().orEmpty()
        if (k.isEmpty()) return "Not configured"
        if (k.length <= 10) return "••••••••"
        return "${k.take(4)}••••••••${k.takeLast(4)}"
    }
}
