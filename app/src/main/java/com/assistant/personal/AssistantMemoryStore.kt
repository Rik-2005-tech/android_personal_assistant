package com.assistant.personal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AssistantMemoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("assistant_memory_prefs", Context.MODE_PRIVATE)

    fun getGeminiApiKey(): String = prefs.getString("gemini_api_key", "") ?: ""

    fun saveGeminiApiKey(key: String) {
        prefs.edit().putString("gemini_api_key", key.trim()).apply()
    }

    fun getGmailCredentials(): Pair<String, String> {
        val email = prefs.getString("gmail_address", "") ?: ""
        val pw = prefs.getString("gmail_app_password", "") ?: ""
        return email to pw
    }

    fun saveGmailCredentials(email: String, appPassword: String) {
        prefs.edit()
            .putString("gmail_address", email.trim())
            .putString("gmail_app_password", appPassword.filterNot { it.isWhitespace() })
            .apply()
    }

    fun isMonitorEnabled(): Boolean = prefs.getBoolean("monitor_enabled", true)

    fun setMonitorEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("monitor_enabled", enabled).apply()
    }

    fun loadTasks(): List<TaskItem> {
        val raw = prefs.getString("tasks_json", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { idx ->
            val obj = arr.getJSONObject(idx)
            TaskItem(
                id = obj.getString("id"),
                title = obj.getString("title"),
                done = obj.optBoolean("done", false),
                createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
            )
        }
    }

    fun saveTasks(tasks: List<TaskItem>) {
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("done", t.done)
                put("createdAtMillis", t.createdAtMillis)
            })
        }
        prefs.edit().putString("tasks_json", arr.toString()).apply()
    }

    fun addTask(title: String): List<TaskItem> {
        val updated = listOf(TaskItem(id = System.currentTimeMillis().toString(), title = title.trim())) + loadTasks()
        saveTasks(updated)
        return updated
    }

    fun toggleTask(id: String): List<TaskItem> {
        val updated = loadTasks().map { if (it.id == id) it.copy(done = !it.done) else it }
        saveTasks(updated)
        return updated
    }

    fun completeTaskByTitle(query: String): Pair<List<TaskItem>, String?> {
        val tasks = loadTasks()
        val q = query.trim().lowercase()
        val target = tasks.firstOrNull { !it.done && (q.isBlank() || it.title.lowercase().contains(q)) }
            ?: return tasks to null
        val updated = tasks.map { if (it.id == target.id) it.copy(done = true) else it }
        saveTasks(updated)
        return updated to target.title
    }

    fun deleteTask(id: String): List<TaskItem> {
        val updated = loadTasks().filterNot { it.id == id }
        saveTasks(updated)
        return updated
    }

    fun loadNotes(): List<MemoryNote> {
        val raw = prefs.getString("notes_json", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { idx ->
            val obj = arr.getJSONObject(idx)
            MemoryNote(
                id = obj.getString("id"),
                text = obj.getString("text"),
                createdAtMillis = obj.optLong("createdAtMillis", System.currentTimeMillis())
            )
        }
    }

    fun addNote(text: String): List<MemoryNote> {
        val updated = listOf(MemoryNote(id = System.currentTimeMillis().toString(), text = text.trim())) + loadNotes()
        val arr = JSONArray()
        updated.forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id)
                put("text", n.text)
                put("createdAtMillis", n.createdAtMillis)
            })
        }
        prefs.edit().putString("notes_json", arr.toString()).apply()
        return updated
    }

    fun hasSeenTour(): Boolean = prefs.getBoolean("has_seen_tour", false)

    fun setSeenTour(seen: Boolean) {
        prefs.edit().putBoolean("has_seen_tour", seen).apply()
    }

    fun getAiMode(): String = prefs.getString("ai_mode", "Auto") ?: "Auto"
    fun saveAiMode(mode: String) { prefs.edit().putString("ai_mode", mode).apply() }

    fun getOllamaUrl(): String = prefs.getString("ollama_url", "http://192.168.1.100:11434") ?: "http://192.168.1.100:11434"
    fun saveOllamaUrl(url: String) { prefs.edit().putString("ollama_url", url.trim().trimEnd('/')).apply() }

    fun getOllamaModel(): String = prefs.getString("ollama_model", "llama3.2") ?: "llama3.2"
    fun saveOllamaModel(model: String) { prefs.edit().putString("ollama_model", model.trim()).apply() }

    fun getOnDeviceModelPath(): String = prefs.getString("on_device_model_path", "") ?: ""
    fun saveOnDeviceModelPath(path: String) { prefs.edit().putString("on_device_model_path", path.trim()).apply() }

    fun getGroqApiKey(): String = prefs.getString("groq_api_key", "") ?: ""
    fun saveGroqApiKey(key: String) { prefs.edit().putString("groq_api_key", key.trim()).apply() }

    fun getOpenRouterApiKey(): String = prefs.getString("openrouter_api_key", "") ?: ""
    fun saveOpenRouterApiKey(key: String) { prefs.edit().putString("openrouter_api_key", key.trim()).apply() }

    fun deleteTaskByQuery(query: String): Pair<List<TaskItem>, String?> {
        val tasks = loadTasks()
        val q = query.trim().lowercase()
        val target = tasks.firstOrNull { q.isBlank() || it.title.lowercase().contains(q) }
            ?: return tasks to null
        val updated = tasks.filterNot { it.id == target.id }
        saveTasks(updated)
        return updated to target.title
    }

    fun deleteNote(id: String): List<MemoryNote> {
        val updated = loadNotes().filterNot { it.id == id }
        val arr = JSONArray()
        updated.forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id)
                put("text", n.text)
                put("createdAtMillis", n.createdAtMillis)
            })
        }
        prefs.edit().putString("notes_json", arr.toString()).apply()
        return updated
    }

    fun deleteNoteByQuery(query: String): Pair<List<MemoryNote>, String?> {
        val notes = loadNotes()
        val q = query.trim().lowercase()
        val target = notes.firstOrNull { q.isBlank() || it.text.lowercase().contains(q) }
            ?: return notes to null
        val updated = deleteNote(target.id)
        return updated to target.text
    }

    fun loadAlarms(): List<AlarmItem> {
        val raw = prefs.getString("alarms_json", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { idx ->
            val obj = arr.getJSONObject(idx)
            AlarmItem(
                id = obj.getString("id"),
                label = obj.optString("label", "Alarm"),
                dateStr = obj.optString("dateStr", ""),
                hour24 = obj.optInt("hour24", 7),
                minute = obj.optInt("minute", 0),
                enabled = obj.optBoolean("enabled", true),
                isMeetingAlarm = obj.optBoolean("isMeetingAlarm", false)
            )
        }
    }

    fun saveAlarms(alarms: List<AlarmItem>) {
        val arr = JSONArray()
        alarms.forEach { a ->
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("label", a.label)
                put("dateStr", a.dateStr)
                put("hour24", a.hour24)
                put("minute", a.minute)
                put("enabled", a.enabled)
                put("isMeetingAlarm", a.isMeetingAlarm)
            })
        }
        prefs.edit().putString("alarms_json", arr.toString()).apply()
    }

    fun addAlarm(
        label: String,
        hour24: Int,
        minute: Int,
        dateStr: String = "",
        isMeetingAlarm: Boolean = false
    ): List<AlarmItem> {
        val item = AlarmItem(
            id = System.currentTimeMillis().toString(),
            label = label.trim().ifBlank { "Assistant Alarm" },
            dateStr = dateStr.trim(),
            hour24 = hour24.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            enabled = true,
            isMeetingAlarm = isMeetingAlarm
        )
        val updated = listOf(item) + loadAlarms()
        saveAlarms(updated)
        return updated
    }

    fun toggleAlarm(id: String): List<AlarmItem> {
        val updated = loadAlarms().map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        saveAlarms(updated)
        return updated
    }

    fun deleteAlarm(id: String): List<AlarmItem> {
        val updated = loadAlarms().filterNot { it.id == id }
        saveAlarms(updated)
        return updated
    }

    fun deleteAlarmByQuery(query: String): Pair<List<AlarmItem>, String?> {
        val alarms = loadAlarms()
        val q = query.trim().lowercase()
        val target = alarms.firstOrNull { q.isBlank() || it.label.lowercase().contains(q) }
            ?: return alarms to null
        val updated = deleteAlarm(target.id)
        return updated to target.label
    }
}
