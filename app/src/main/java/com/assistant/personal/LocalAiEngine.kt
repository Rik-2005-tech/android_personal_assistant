package com.assistant.personal

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object LocalAiEngine {

    suspend fun generateWithConfiguredEngine(
        context: Context,
        memory: AssistantMemoryStore,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val mode = memory.getAiMode()
        val geminiKey = memory.getGeminiApiKey()
        val groqKey = memory.getGroqApiKey()
        val openRouterKey = memory.getOpenRouterApiKey()
        val ollamaUrl = memory.getOllamaUrl()
        val ollamaModel = memory.getOllamaModel()

        when (mode) {
            "Gemini" -> callGeminiText(geminiKey, prompt)
            "Groq" -> callGroq(groqKey, prompt)
            "OpenRouter" -> callOpenRouter(openRouterKey, prompt)
            "Ollama" -> callOllama(ollamaUrl, ollamaModel, prompt)
            else -> {
                if (geminiKey.isNotBlank()) {
                    val gem = callGeminiText(geminiKey, prompt)
                    if (gem.isSuccess) return@withContext gem
                }
                if (groqKey.isNotBlank()) {
                    val groq = callGroq(groqKey, prompt)
                    if (groq.isSuccess) return@withContext groq
                }
                if (openRouterKey.isNotBlank()) {
                    val orRes = callOpenRouter(openRouterKey, prompt)
                    if (orRes.isSuccess) return@withContext orRes
                }
                if (ollamaUrl.isNotBlank()) {
                    val oll = callOllama(ollamaUrl, ollamaModel, prompt)
                    if (oll.isSuccess) return@withContext oll
                }
                Result.failure(
                    IllegalStateException(
                        "No cloud AI key ready. Add a Gemini, Groq, or OpenRouter API key in Compose."
                    )
                )
            }
        }
    }

    suspend fun callGroq(apiKey: String, prompt: String): Result<String> =
        callOpenAiCompatible(
            endpoint = "https://api.groq.com/openai/v1/chat/completions",
            apiKey = apiKey,
            model = "openai/gpt-oss-120b",
            prompt = prompt,
            providerLabel = "Groq"
        )

    suspend fun callOpenRouter(apiKey: String, prompt: String): Result<String> =
        callOpenAiCompatible(
            endpoint = "https://openrouter.ai/api/v1/chat/completions",
            apiKey = apiKey,
            model = "openrouter/free",
            prompt = prompt,
            providerLabel = "OpenRouter"
        )

    private suspend fun callOpenAiCompatible(
        endpoint: String,
        apiKey: String,
        model: String,
        prompt: String,
        providerLabel: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("$providerLabel API key is blank."))
        }
        runCatching {
            val url = URL(endpoint)
            val payload = JSONObject().apply {
                put("model", model)
                put(
                    "messages",
                    JSONArray().put(
                        JSONObject().put("role", "user").put("content", prompt)
                    )
                )
            }.toString()
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                connectTimeout = 15000
                readTimeout = 45000
                doOutput = true
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) error("$providerLabel HTTP $code: ${raw.take(180)}")
            UniversalFileManager.formatReadable(
                JSONObject(raw)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
            )
                .ifBlank { error("Empty response from $providerLabel.") }
        }
    }

    suspend fun callOllama(baseUrl: String, model: String, prompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (baseUrl.isBlank()) return@withContext Result.failure(IllegalArgumentException("Ollama URL is empty."))
            runCatching {
                val url = URL("${baseUrl.trimEnd('/')}/api/generate")
                val payload = JSONObject()
                    .put("model", model.ifBlank { "llama3.2" })
                    .put("prompt", prompt)
                    .put("stream", false)
                    .toString()
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 8000
                    readTimeout = 45000
                    doOutput = true
                }
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
                if (code !in 200..299) error("Ollama HTTP $code: ${raw.take(180)}")
                JSONObject(raw).optString("response", "").trim()
                    .ifBlank { error("Empty response from Ollama.") }
            }
        }

    private fun callGeminiText(apiKey: String, prompt: String): Result<String> {
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("Gemini API key is blank."))
        return runCatching {
            val endpoint =
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
            val payload = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            ).toString()
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 15000
                readTimeout = 45000
                doOutput = true
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) error("Gemini HTTP $code: ${raw.take(180)}")
            val candidate = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
            val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
                    }
                }
            }.trim().ifBlank { error("Empty Gemini response.") }.let { UniversalFileManager.formatReadable(it) }
        }
    }
}
