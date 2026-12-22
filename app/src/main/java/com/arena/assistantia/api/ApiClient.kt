package com.arena.assistantia.api

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class ApiClient {
    fun send(
        configuration: ApiConfiguration,
        apiKey: String?,
        messages: List<ChatMessage>
    ): String {
        require(configuration.model.isNotBlank()) { "Indique le nom du modèle à utiliser." }
        require(messages.isNotEmpty()) { "Écris un message avant d'envoyer." }
        if (configuration.provider.requiresApiKey && apiKey.isNullOrBlank()) {
            throw IllegalArgumentException("Ajoute une clé API pour ${configuration.provider.title}.")
        }

        val request = createRequest(configuration, apiKey, messages)
        val connection = URL(request.url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            request.headers.forEach { (name, value) ->
                connection.setRequestProperty(name, value)
            }

            connection.outputStream.use { output ->
                output.write(request.body.toByteArray(Charsets.UTF_8))
            }

            val statusCode = connection.responseCode
            val responseStream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val responseBody = responseStream?.use(::readLimited) ?: ""
            if (statusCode !in 200..299) {
                val detail = runCatching {
                    JSONObject(responseBody).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: responseBody.take(MAX_ERROR_CHARS)
                throw ApiException("Erreur API HTTP $statusCode: $detail")
            }
            return request.parseResponse(responseBody)
        } finally {
            connection.disconnect()
        }
    }

    private fun createRequest(
        configuration: ApiConfiguration,
        apiKey: String?,
        messages: List<ChatMessage>
    ): Request {
        val provider = configuration.provider
        val baseUrl = validateBaseUrl(configuration.baseUrl, provider)
        return when (provider) {
            ApiProvider.OPENAI, ApiProvider.OPENAI_COMPATIBLE, ApiProvider.OLLAMA ->
                openAiCompatibleRequest(provider, baseUrl, configuration.model, apiKey, messages)
            ApiProvider.ANTHROPIC ->
                anthropicRequest(baseUrl, configuration.model, apiKey.orEmpty(), messages)
            ApiProvider.GEMINI ->
                geminiRequest(baseUrl, configuration.model, apiKey.orEmpty(), messages)
        }
    }

    private fun openAiCompatibleRequest(
        provider: ApiProvider,
        baseUrl: String,
        model: String,
        apiKey: String?,
        messages: List<ChatMessage>
    ): Request {
        val headers = if (apiKey.isNullOrBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().apply {
                messages.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) }
            })
            .put("stream", false)

        return Request(
            url = appendEndpoint(baseUrl, "chat/completions"),
            headers = headers,
            body = body.toString(),
            parseResponse = { response ->
                val choices = JSONObject(response).optJSONArray("choices")
                    ?: throw ApiException("La réponse du fournisseur ne contient pas de choix.")
                choices.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                    ?.takeIf { it.isNotBlank() }
                    ?: throw ApiException("Le fournisseur a renvoyé une réponse vide.")
            }
        )
    }

    private fun anthropicRequest(
        baseUrl: String,
        model: String,
        apiKey: String,
        messages: List<ChatMessage>
    ): Request {
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val conversation = messages.filter { it.role != "system" }
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", MAX_RESPONSE_TOKENS)
            .put("messages", JSONArray().apply {
                conversation.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) }
            })
        if (system.isNotBlank()) body.put("system", system)

        return Request(
            url = appendEndpoint(baseUrl, "messages"),
            headers = mapOf("x-api-key" to apiKey, "anthropic-version" to ANTHROPIC_API_VERSION),
            body = body.toString(),
            parseResponse = { response ->
                val content = JSONObject(response).optJSONArray("content")
                    ?: throw ApiException("La réponse Anthropic ne contient pas de contenu.")
                (0 until content.length())
                    .mapNotNull { content.optJSONObject(it)?.takeIf { item -> item.optString("type") == "text" }?.optString("text") }
                    .joinToString("")
                    .takeIf { it.isNotBlank() }
                    ?: throw ApiException("Anthropic a renvoyé une réponse vide.")
            }
        )
    }

    private fun geminiRequest(
        baseUrl: String,
        model: String,
        apiKey: String,
        messages: List<ChatMessage>
    ): Request {
        val contents = JSONArray().apply {
            messages.filter { it.role != "system" }.forEach { message ->
                put(
                    JSONObject()
                        .put("role", if (message.role == "assistant") "model" else "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", message.content)))
                )
            }
        }
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val body = JSONObject().put("contents", contents)
        if (system.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }

        return Request(
            url = geminiEndpoint(baseUrl, model),
            headers = mapOf("x-goog-api-key" to apiKey),
            body = body.toString(),
            parseResponse = { response ->
                val candidates = JSONObject(response).optJSONArray("candidates")
                    ?: throw ApiException("La réponse Gemini ne contient aucun candidat.")
                val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw ApiException("La réponse Gemini ne contient pas de texte.")
                (0 until parts.length())
                    .mapNotNull { parts.optJSONObject(it)?.optString("text") }
                    .joinToString("")
                    .takeIf { it.isNotBlank() }
                    ?: throw ApiException("Gemini a renvoyé une réponse vide.")
            }
        )
    }

    private fun validateBaseUrl(value: String, provider: ApiProvider): String {
        val normalized = value.trim().trimEnd('/')
        require(normalized.isNotBlank()) { "Indique l'URL de base du fournisseur." }
        val uri = runCatching { URI(normalized) }.getOrElse {
            throw IllegalArgumentException("L'URL de base n'est pas valide.")
        }
        require(uri.isAbsolute && uri.host != null) { "L'URL doit être absolue et contenir un nom d'hôte." }
        require(uri.userInfo == null) { "N'inclus pas d'identifiants dans l'URL." }
        val isPrivateHttp = uri.scheme == "http" && isLocalHost(uri.host)
        require(uri.scheme == "https" || isPrivateHttp) {
            "Utilise HTTPS. HTTP n'est autorisé que pour un service local (par exemple Ollama)."
        }
        if (provider == ApiProvider.OPENAI || provider == ApiProvider.ANTHROPIC || provider == ApiProvider.GEMINI) {
            require(uri.scheme == "https") { "Ce fournisseur exige une URL HTTPS." }
        }
        return normalized
    }

    private fun isLocalHost(host: String): Boolean {
        val normalized = host.lowercase()
        if (normalized == "localhost" || normalized == "10.0.2.2" || normalized == "::1") return true
        if (normalized.endsWith(".local")) return true
        val octets = normalized.split(".").mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        return octets[0] == 10 ||
            (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 127)
    }

    private fun appendEndpoint(baseUrl: String, endpoint: String): String {
        return if (baseUrl.endsWith("/$endpoint", ignoreCase = true)) {
            baseUrl
        } else {
            "$baseUrl/$endpoint"
        }
    }

    private fun geminiEndpoint(baseUrl: String, model: String): String {
        if (baseUrl.contains("{model}")) return baseUrl.replace("{model}", model)
        if (baseUrl.endsWith(":generateContent", ignoreCase = true)) return baseUrl
        val endpointBase = if (baseUrl.endsWith("/models", ignoreCase = true)) baseUrl else "$baseUrl/models"
        return "$endpointBase/${model}:generateContent"
    }

    private fun readLimited(stream: java.io.InputStream): String {
        val result = StringBuilder()
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            val buffer = CharArray(4096)
            var total = 0
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_RESPONSE_CHARS) throw ApiException("Réponse API trop volumineuse.")
                result.append(buffer, 0, count)
            }
        }
        return result.toString()
    }

    private data class Request(
        val url: String,
        val headers: Map<String, String>,
        val body: String,
        val parseResponse: (String) -> String
    )

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 60_000
        const val MAX_RESPONSE_CHARS = 1_000_000
        const val MAX_ERROR_CHARS = 500
        const val MAX_RESPONSE_TOKENS = 2048
        const val ANTHROPIC_API_VERSION = "2023-06-01"
    }
}

class ApiException(message: String) : Exception(message)
