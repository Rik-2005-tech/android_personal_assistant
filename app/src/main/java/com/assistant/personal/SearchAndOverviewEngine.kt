package com.assistant.personal

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class SearchSource(
    val title: String,
    val url: String
)

data class LocalSearchMatch(
    val category: String,
    val title: String,
    val detail: String
)

data class UniversalSearchResult(
    val overview: String,
    val sources: List<SearchSource>,
    val localMatches: List<LocalSearchMatch>
)

object SearchAndOverviewEngine {

    suspend fun searchEverything(
        query: String,
        apiKey: String,
        context: Context? = null,
        memory: AssistantMemoryStore? = null,
        contacts: List<ContactItem>,
        messages: List<ScoredSms>,
        emails: List<ScoredEmail>,
        tasks: List<TaskItem>,
        notes: List<MemoryNote>,
        fileManager: UniversalFileManager
    ): UniversalSearchResult = withContext(Dispatchers.IO) {
        val q = query.trim()
        val localMatches = buildList {
            contacts.filter { it.name.contains(q, true) || it.phone.contains(q, true) }.take(5).forEach {
                add(LocalSearchMatch("Contact", it.name, "${it.phone} ${it.email}".trim()))
            }
            messages.filter { it.sms.senderName.contains(q, true) || it.sms.body.contains(q, true) }.take(5).forEach {
                add(LocalSearchMatch("SMS", it.sms.senderName, it.sms.body.take(120)))
            }
            emails.filter { it.email.subject.contains(q, true) || it.email.from.contains(q, true) || it.email.preview.contains(q, true) }.take(5).forEach {
                add(LocalSearchMatch("Email", it.email.subject, "${it.email.from}: ${it.email.preview.take(100)}"))
            }
            tasks.filter { it.title.contains(q, true) }.take(5).forEach {
                add(LocalSearchMatch("Task", it.title, if (it.done) "Completed" else "Pending"))
            }
            notes.filter { it.text.contains(q, true) }.take(5).forEach {
                add(LocalSearchMatch("Note", "Memory Note", it.text.take(120)))
            }
            runCatching { fileManager.searchByCategoryAndQuery("All", q) }.getOrDefault(emptyList()).take(6).forEach {
                add(LocalSearchMatch("File", it.name, it.path))
            }
        }

        val mode = memory?.getAiMode() ?: "Auto"
        if (apiKey.isBlank() || mode == "Groq" || mode == "OpenRouter" || mode == "Ollama") {
            if (context != null && memory != null) {
                val localPrompt = "Answer concisely and clearly:\nQuery: $q"
                val localRes = LocalAiEngine.generateWithConfiguredEngine(context, memory, localPrompt)
                if (localRes.isSuccess) {
                    return@withContext UniversalSearchResult(UniversalFileManager.formatReadable(localRes.getOrThrow()), emptyList(), localMatches)
                }
            }
            val fallback = if (localMatches.isEmpty()) {
                "Add a Gemini API key, Ollama URL, or On-Device .task model in Compose to unlock AI Overviews."
            } else {
                "Found ${localMatches.size} local match(es) on your phone. Configure Gemini, Ollama, or On-Device AI in Compose for an AI Overview."
            }
            return@withContext UniversalSearchResult(fallback, emptyList(), localMatches)
        }

        val localSummary = localMatches.take(8).joinToString("\n") { "[${it.category}] ${it.title}: ${it.detail}" }
        val prompt = buildString {
            append("Give a clear, well-structured AI Overview answering the user's search query using live web search")
            if (localSummary.isNotBlank()) append(" and relevant local phone matches")
            append(". Keep it concise, accurate, and easy to scan. Use plain readable text and Unicode math symbols (≤, ≥, ≠, ⇒, ×, ∑, Δ, χ, ², ⁿ) — NEVER use LaTeX delimiters ($...$, $$...$$, \\(...\\), \\[...\\]) or Markdown **asterisks**.\n\nQuery: $q")
            if (localSummary.isNotBlank()) append("\n\nLocal Phone Matches:\n$localSummary")
        }

        val (overviewText, sources) = callGeminiWithSearch(prompt, apiKey)
        UniversalSearchResult(UniversalFileManager.formatReadable(overviewText), sources, localMatches)
    }

    suspend fun askAboutScreen(
        appPackage: String,
        screenText: String,
        screenImagePath: String = "",
        userQuestion: String,
        apiKey: String,
        context: Context? = null,
        memory: AssistantMemoryStore? = null
    ): Pair<String, List<SearchSource>> = withContext(Dispatchers.IO) {
        val mode = memory?.getAiMode() ?: "Auto"
        if (apiKey.isBlank() || mode == "Groq" || mode == "OpenRouter" || mode == "Ollama") {
            if (context != null && memory != null) {
                val p = "Active App: $appPackage\nScreen Text:\n$screenText\n\nUser Question: $userQuestion"
                val res = LocalAiEngine.generateWithConfiguredEngine(context, memory, p)
                if (res.isSuccess) return@withContext (UniversalFileManager.formatReadable(res.getOrThrow()) to emptyList())
            }
            return@withContext ("Configure Gemini, Ollama, or On-Device Gemma in Compose to analyze your screen." to emptyList())
        }
        val prompt = buildString {
            append("You are an on-device Android Screen Assistant. The user is looking at their phone screen and asked for help.\n")
            if (appPackage.isNotBlank()) append("Active App Package: $appPackage\n")
            if (screenText.isNotBlank()) append("Captured Accessibility Text:\n$screenText\n\n")
            append("User Question: $userQuestion\n\n")
            append("Analyze the screenshot image (if attached) and screen text, and provide a direct, helpful, step-by-step answer.")
        }
        val imgFile = if (screenImagePath.isNotBlank()) File(screenImagePath) else null
        return@withContext try {
            if (imgFile != null && imgFile.exists()) {
                callGeminiVisionWithSearch(prompt, imgFile.readBytes(), apiKey)
            } else {
                callGeminiWithSearch(prompt, apiKey)
            }
        } finally {
            runCatching { imgFile?.delete() }
        }
    }

    private fun callGeminiVisionWithSearch(prompt: String, jpegBytes: ByteArray, apiKey: String): Pair<String, List<SearchSource>> {
        return runCatching {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val parts = JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }.toString()

            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 20000
                readTimeout = 45000
                doOutput = true
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                return "Screen AI error ($code): ${raw.take(200)}" to emptyList()
            }
            val candidate = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
            val respParts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            val text = buildString {
                if (respParts != null) {
                    for (i in 0 until respParts.length()) {
                        append(respParts.optJSONObject(i)?.optString("text", "").orEmpty())
                    }
                }
            }.trim().ifBlank { "No answer returned." }
            val sources = mutableListOf<SearchSource>()
            val chunks = candidate?.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
            if (chunks != null) {
                for (i in 0 until chunks.length()) {
                    val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                    val uri = web.optString("uri", "")
                    val title = web.optString("title", uri).ifBlank { uri }
                    if (uri.isNotBlank() && sources.none { it.url == uri }) {
                        sources.add(SearchSource(title, uri))
                    }
                }
            }
            UniversalFileManager.formatReadable(text) to sources
        }.getOrElse { err ->
            "Screen vision failed: ${err.message}" to emptyList()
        }
    }

    private fun callGeminiWithSearch(prompt: String, apiKey: String): Pair<String, List<SearchSource>> {
        return runCatching {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val body = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                ))
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }.toString()

            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 20000
                readTimeout = 30000
                doOutput = true
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                return "AI Overview error ($code): ${raw.take(200)}" to emptyList()
            }

            val root = JSONObject(raw)
            val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
            val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            val text = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val t = parts.optJSONObject(i)?.optString("text", "").orEmpty()
                        if (t.isNotBlank()) append(t)
                    }
                }
            }.trim().ifBlank { "No overview returned." }

            val sources = mutableListOf<SearchSource>()
            val chunks = candidate?.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
            if (chunks != null) {
                for (i in 0 until chunks.length()) {
                    val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                    val uri = web.optString("uri", "")
                    val title = web.optString("title", uri).ifBlank { uri }
                    if (uri.isNotBlank() && sources.none { it.url == uri }) {
                        sources.add(SearchSource(title, uri))
                    }
                }
            }
            UniversalFileManager.formatReadable(text) to sources
        }.getOrElse { err ->
            "Search failed: ${err.message}" to emptyList()
        }
    }
}
