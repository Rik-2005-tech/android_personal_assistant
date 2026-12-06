package com.assistant.personal

import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GeminiAgent(
    private val repo: PhoneSyncRepository,
    private val fileManager: UniversalFileManager,
    private val memory: AssistantMemoryStore,
    private val deviceActions: CalendarAndDeviceActions,
    private val health: HealthCareManager,
    private val ttsProvider: () -> TextToSpeech?
) {
    private val sensitiveTools = setOf(
        "send_email",
        "send_sms",
        "delete_file",
        "delete_calendar_event",
        "delete_vital",
        "delete_medication",
        "delete_task",
        "delete_note",
        "delete_alarm",
        "place_call",
        "call_emergency_sos"
    )

    private fun toolDecl(
        name: String,
        description: String,
        properties: Map<String, Pair<String, String>> = emptyMap(),
        required: List<String> = emptyList()
    ): JSONObject {
        val propsObj = JSONObject()
        properties.forEach { (k, typeAndDesc) ->
            propsObj.put(
                k,
                JSONObject()
                    .put("type", typeAndDesc.first)
                    .put("description", typeAndDesc.second)
            )
        }
        val paramsObj = JSONObject()
            .put("type", "OBJECT")
            .put("properties", propsObj)
        if (required.isNotEmpty()) {
            paramsObj.put("required", JSONArray(required))
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", paramsObj)
    }

    private fun buildToolDeclarations(): JSONArray {
        return JSONArray().apply {
            put(toolDecl("search_contacts", "Search phone contacts by name, phone, or email.", mapOf("query" to ("STRING" to "Name, phone, or email query")), listOf("query")))
            put(toolDecl("save_contact", "Save a new contact to the phone.", mapOf("name" to ("STRING" to "Full name"), "phone" to ("STRING" to "Phone number"), "email" to ("STRING" to "Email address")), listOf("name")))
            put(toolDecl("place_call", "Place a phone call to a number or contact phone.", mapOf("phone" to ("STRING" to "Phone number to call")), listOf("phone")))
            put(toolDecl("read_emails", "Fetch and score recent Gmail inbox emails.", mapOf("limit" to ("INTEGER" to "Max emails to fetch (default 10)"))))
            put(toolDecl("send_email", "Send an email to a recipient.", mapOf("toEmail" to ("STRING" to "Recipient email"), "subject" to ("STRING" to "Subject"), "body" to ("STRING" to "Email body")), listOf("toEmail", "subject", "body")))
            put(toolDecl("read_sms", "Read and score recent SMS messages from the phone.", mapOf("limit" to ("INTEGER" to "Max SMS to read"))))
            put(toolDecl("send_sms", "Send an SMS text message to a phone number.", mapOf("phone" to ("STRING" to "Recipient phone number"), "body" to ("STRING" to "Message text")), listOf("phone", "body")))
            put(toolDecl("search_files", "Search any files (photos, audio, video, documents) in internal storage.", mapOf("category" to ("STRING" to "all, photos, audio, video, or docs"), "query" to ("STRING" to "Optional filename keyword"))))
            put(toolDecl("open_file", "Open or play any photo, audio, video, PDF, or document in its Android app.", mapOf("path" to ("STRING" to "Full file path")), listOf("path")))
            put(toolDecl("share_file", "Share any file (photo, audio, PDF, etc.) via Android share sheet.", mapOf("path" to ("STRING" to "Full file path")), listOf("path")))
            put(toolDecl("rename_or_move_file", "Rename or move any file in internal storage.", mapOf("oldPath" to ("STRING" to "Current file path"), "newNameOrPath" to ("STRING" to "New filename or full destination path")), listOf("oldPath", "newNameOrPath")))
            put(toolDecl("read_file", "Read and extract full text from any file (.pdf, .docx, .xlsx, .pptx, .tex, .txt, .md, .csv, .json, .html, or image .png/.jpg) in internal storage.", mapOf("path" to ("STRING" to "Full file path")), listOf("path")))
            put(toolDecl("generate_and_save_file", "Generate and save any type of file (.pdf, .tex LaTeX, .png, .jpg, .wav audio, .txt, .md, .csv, .json, .html) from user details or a read source file.", mapOf("fileName" to ("STRING" to "Filename with extension e.g. report.pdf, paper.tex, card.png, note.wav, data.csv"), "title" to ("STRING" to "Document or card title"), "content" to ("STRING" to "Full raw file content without markdown code fences; for .tex provide complete compilable LaTeX from \\documentclass to \\end{document}")), listOf("fileName", "title", "content")))
            put(toolDecl("delete_file", "Delete any file (photo, audio, video, document) from internal storage.", mapOf("path" to ("STRING" to "Full file path")), listOf("path")))
            put(toolDecl("get_calendar_events", "Get upcoming calendar events with their event IDs.", mapOf("hoursAhead" to ("INTEGER" to "Hours ahead to check (default 336)"))))
            put(toolDecl("create_calendar_event", "Create a Google Calendar event on an exact date.", mapOf("title" to ("STRING" to "Event title"), "date" to ("STRING" to "Optional date in YYYY-MM-DD format (e.g. 2026-12-09)"), "hour24" to ("INTEGER" to "Hour 0-23"), "minute" to ("INTEGER" to "Minute 0-59"), "durationMinutes" to ("INTEGER" to "Duration in minutes (default 30)"), "tomorrow" to ("BOOLEAN" to "True if tomorrow and no date given")), listOf("title", "hour24", "minute")))
            put(toolDecl("delete_calendar_event", "Delete a calendar event by its event ID (get ID from get_calendar_events).", mapOf("eventId" to ("INTEGER" to "Calendar event ID")), listOf("eventId")))
            put(toolDecl("add_task", "Add a to-do task or reminder.", mapOf("title" to ("STRING" to "Task description")), listOf("title")))
            put(toolDecl("complete_task", "Mark an open task as completed.", mapOf("titleQuery" to ("STRING" to "Part of task title")), listOf("titleQuery")))
            put(toolDecl("remember_note", "Save a personal fact or note to long-term memory.", mapOf("text" to ("STRING" to "Note text")), listOf("text")))
            put(toolDecl("recall_notes", "Retrieve all saved personal memory notes and open tasks."))
            put(toolDecl("get_health_summary", "Get today's hydration, medications, vitals, and emergency contact summary."))
            put(toolDecl("log_water", "Log glasses of water drunk today.", mapOf("glasses" to ("INTEGER" to "Number of glasses (default 1)"))))
            put(toolDecl("add_medication", "Add a daily medication reminder.", mapOf("name" to ("STRING" to "Medicine name"), "timeLabel" to ("STRING" to "HH:mm 24-hour time")), listOf("name", "timeLabel")))
            put(toolDecl("mark_medication_taken", "Mark a medication as taken today.", mapOf("name" to ("STRING" to "Medicine name")), listOf("name")))
            put(toolDecl("log_vitals", "Log vitals like BP, heart rate, weight, or sleep.", mapOf("summary" to ("STRING" to "Vitals text")), listOf("summary")))
            put(toolDecl("call_emergency_sos", "Call the saved Emergency SOS contact immediately."))
            put(toolDecl("set_alarm", "Set a deletable alarm (and system alarm clock).", mapOf("label" to ("STRING" to "Alarm label"), "date" to ("STRING" to "Optional YYYY-MM-DD date"), "hour24" to ("INTEGER" to "Hour 0-23"), "minute" to ("INTEGER" to "Minute 0-59"), "isMeetingAlarm" to ("BOOLEAN" to "True if for a meeting")), listOf("hour24", "minute")))
            put(toolDecl("list_alarms", "List all saved alarms and meeting alarms with their IDs."))
            put(toolDecl("delete_alarm", "Delete an alarm or meeting alarm by label or ID.", mapOf("query" to ("STRING" to "Alarm label or ID")), listOf("query")))
            put(toolDecl("delete_vital", "Delete a medical/vital log entry by keyword or ID.", mapOf("query" to ("STRING" to "Text in the vital log or ID")), listOf("query")))
            put(toolDecl("delete_medication", "Delete a medication reminder by name.", mapOf("name" to ("STRING" to "Medication name")), listOf("name")))
            put(toolDecl("delete_task", "Delete a to-do task by title.", mapOf("query" to ("STRING" to "Part of task title")), listOf("query")))
            put(toolDecl("delete_note", "Delete a saved memory note by keyword.", mapOf("query" to ("STRING" to "Part of note text")), listOf("query")))
            put(toolDecl("schedule_google_meet", "Schedule a Google Meet meeting in Google Calendar, set a deletable meeting alarm, and share the Meet link & details with participants.", mapOf("title" to ("STRING" to "Meeting title"), "date" to ("STRING" to "Optional YYYY-MM-DD date"), "hour24" to ("INTEGER" to "Hour 0-23"), "minute" to ("INTEGER" to "Minute 0-59"), "durationMinutes" to ("INTEGER" to "Duration in minutes (default 30)"), "participants" to ("STRING" to "Comma-separated participant names, emails, or phone numbers"), "meetLink" to ("STRING" to "Optional Google Meet URL (defaults to https://meet.google.com/new)")), listOf("title", "hour24", "minute", "participants")))
            put(toolDecl("set_timer", "Start a countdown timer.", mapOf("seconds" to ("INTEGER" to "Duration in seconds")), listOf("seconds")))
            put(toolDecl("open_app", "Open any installed Android app by name.", mapOf("appName" to ("STRING" to "App name e.g. WhatsApp, YouTube")), listOf("appName")))
            put(toolDecl("ui_read_screen", "Read visible text on the current screen (requires Accessibility Service)."))
            put(toolDecl("ui_tap_text", "Tap an on-screen button or label by text (requires Accessibility Service).", mapOf("text" to ("STRING" to "Visible button/label text")), listOf("text")))
            put(toolDecl("ui_scroll_or_nav", "Scroll forward, go back, or go home on the device UI.", mapOf("action" to ("STRING" to "scroll, back, or home")), listOf("action")))
        }
    }

    suspend fun runTask(
        userGoal: String,
        apiKey: String,
        stepsToday: Int,
        maxSteps: Int = 10,
        onStep: (String) -> Unit,
        confirmAction: suspend (String) -> Boolean,
        onDataChanged: () -> Unit
    ): String {
        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm (EEE)", Locale.getDefault()).format(Date())
        val notesSummary = memory.loadNotes().take(10).joinToString(" | ") { it.text }
        val tasksSummary = memory.loadTasks().filter { !it.done }.take(10).joinToString(" | ") { it.title }
        val systemText = """
            You are an autonomous, intelligent Android Personal Assistant.
            Current local time: $nowStr
            Saved memory notes: ${notesSummary.ifBlank { "none" }}
            Open tasks: ${tasksSummary.ifBlank { "none" }}
            ${health.buildHealthSummary(stepsToday)}

            You can search, read, open, play, share, rename, and delete ANY file type (.pdf, .docx, .xlsx, .pptx, .tex, images, audio, video, text) in internal storage, and generate & save files (.pdf, .tex LaTeX, .png, .jpg, .wav audio, .txt, .md, .csv, .json, .html) using generate_and_save_file.
            CRITICAL FILE RULES:
            - Whenever the user asks to read a file or generate a new file based on an existing file, ALWAYS call search_files (if path is not given) and read_file FIRST. NEVER invent or guess questions that were not in read_file; if read_file returns an error, report the error and stop.
            - Never wrap generated file content in ``` markdown code fences.
            - For .tex (LaTeX) files, always write complete, valid, compilable LaTeX starting with \documentclass and ending with \end{document}.
            - For .pdf files and chat answers, write clean readable text using Unicode math (≤, ≥, ⇒, ∑, ⌈ ⌉, ², ⁿ) rather than raw LaTeX $...$, $$...$$, ###, or ** markdown.
            Chain tool calls as needed and give a clear, concise final answer.
        """.trimIndent()

        val contents = JSONArray().put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userGoal)))
        )
        val tools = JSONArray().put(JSONObject().put("functionDeclarations", buildToolDeclarations()))

        for (step in 1..maxSteps) {
            val responseJson = callGemini(apiKey, systemText, contents, tools)
                ?: return "Unable to reach Gemini API. Check your API key and internet connection."

            val candidate = responseJson.optJSONArray("candidates")?.optJSONObject(0)
                ?: return "No response from Gemini."
            val modelContent = candidate.optJSONObject("content") ?: return "Empty response."
            contents.put(modelContent)

            val parts = modelContent.optJSONArray("parts") ?: JSONArray()
            val functionCalls = mutableListOf<JSONObject>()
            val textParts = mutableListOf<String>()

            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.has("functionCall")) {
                    functionCalls.add(part.getJSONObject("functionCall"))
                } else if (part.has("text")) {
                    textParts.add(part.getString("text"))
                }
            }

            if (functionCalls.isEmpty()) {
                return textParts.joinToString("\n").trim().ifBlank { "Done." }
            }

            val responseParts = JSONArray()
            for (fc in functionCalls) {
                val name = fc.getString("name")
                val args = fc.optJSONObject("args") ?: JSONObject()
                onStep("[Agent Step $step] $name($args)")

                val resultJson = if (name in sensitiveTools) {
                    val approved = confirmAction("Allow assistant to run '$name' with $args?")
                    if (!approved) {
                        JSONObject().put("status", "cancelled_by_user")
                    } else {
                        executeTool(name, args, stepsToday, apiKey, onDataChanged)
                    }
                } else {
                    executeTool(name, args, stepsToday, apiKey, onDataChanged)
                }

                responseParts.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject()
                            .put("name", name)
                            .put("response", JSONObject().put("result", resultJson))
                    )
                )
            }

            contents.put(JSONObject().put("role", "user").put("parts", responseParts))
        }

        return "Reached maximum reasoning steps ($maxSteps). Check the log for completed actions."
    }

    private suspend fun executeTool(
        name: String,
        args: JSONObject,
        stepsToday: Int,
        apiKey: String,
        onDataChanged: () -> Unit
    ): JSONObject {
        val out = JSONObject()
        try {
            when (name) {
                "search_contacts" -> {
                    val q = args.optString("query", "")
                    val hits = repo.syncContacts().filter {
                        it.name.contains(q, true) || it.phone.contains(q) || it.email.contains(q, true)
                    }.take(10)
                    val arr = JSONArray()
                    hits.forEach { c ->
                        arr.put(JSONObject().put("name", c.name).put("phone", c.phone).put("email", c.email))
                    }
                    out.put("contacts", arr)
                }
                "save_contact" -> {
                    val ok = repo.savePhoneContact(args.optString("name"), args.optString("phone"), args.optString("email"))
                    if (ok) onDataChanged()
                    out.put("saved", ok)
                }
                "place_call" -> out.put("called", repo.placeCall(args.optString("phone")))
                "read_emails" -> {
                    val (em, pw) = memory.getGmailCredentials()
                    if (em.isBlank() || pw.isBlank()) {
                        out.put("error", "Gmail App Password not configured in Mail tab.")
                    } else {
                        val res = GmailClient.fetchInbox(em, pw, limit = args.optInt("limit", 10))
                        res.onSuccess { list ->
                            val arr = JSONArray()
                            list.forEach {
                                arr.put(JSONObject().put("from", it.email.from).put("subject", it.email.subject).put("score", it.score).put("preview", it.email.preview))
                            }
                            out.put("emails", arr)
                        }.onFailure { out.put("error", it.message) }
                    }
                }
                "send_email" -> {
                    val (em, pw) = memory.getGmailCredentials()
                    val to = args.optString("toEmail")
                    val subj = args.optString("subject")
                    val body = args.optString("body")
                    if (em.isNotBlank() && pw.isNotBlank()) {
                        val res = GmailClient.sendEmail(em, pw, to, subj, body)
                        out.put("sent", res.isSuccess).put("detail", res.getOrElse { it.message })
                    } else {
                        repo.launchEmailIntent(to, subj, body)
                        out.put("sent", "opened_email_app")
                    }
                }
                "read_sms" -> {
                    val contacts = repo.syncContacts()
                    val sms = repo.syncMessages(contacts, limit = args.optInt("limit", 15))
                    val arr = JSONArray()
                    sms.forEach {
                        arr.put(JSONObject().put("sender", it.sms.senderName).put("body", it.sms.body).put("score", it.score))
                    }
                    out.put("messages", arr)
                }
                "send_sms" -> {
                    val (ok, detail) = repo.sendSmsWithDetail(args.optString("phone"), args.optString("body"))
                    out.put("sent", ok).put("detail", detail)
                }
                "search_files" -> {
                    val cat = args.optString("category", "all")
                    val q = args.optString("query", "")
                    val hits = fileManager.searchByCategoryAndQuery(cat, q, limit = 30)
                    val arr = JSONArray()
                    hits.forEach { arr.put(JSONObject().put("name", it.name).put("path", it.path).put("sizeBytes", it.sizeBytes)) }
                    out.put("files", arr)
                }
                "open_file" -> out.put("opened", fileManager.openFileWithSystemApp(args.optString("path")))
                "share_file" -> out.put("shared", fileManager.shareFile(args.optString("path")))
                "rename_or_move_file" -> {
                    val moved = fileManager.renameOrMoveFile(args.optString("oldPath"), args.optString("newNameOrPath"))
                    if (moved != null) onDataChanged()
                    out.put("newPath", moved?.absolutePath ?: "failed")
                }
                "read_file" -> out.put("content", fileManager.readAnyFileText(args.optString("path"), apiKey, 25000))
                "generate_and_save_file" -> {
                    val res = fileManager.generateAndSaveFile(
                        fileName = args.optString("fileName"),
                        title = args.optString("title"),
                        content = args.optString("content"),
                        tts = ttsProvider()
                    )
                    if (res.isSuccess) onDataChanged()
                    out.put("savedPath", res.getOrNull()?.absolutePath ?: "failed: ${res.exceptionOrNull()?.message}")
                }
                "delete_file" -> {
                    val ok = repo.deleteStorageFile(args.optString("path"))
                    if (ok) onDataChanged()
                    out.put("deleted", ok)
                }
                "get_calendar_events" -> {
                    val evs = deviceActions.getUpcomingEvents(args.optInt("hoursAhead", 336))
                    val arr = JSONArray()
                    evs.forEach { arr.put(JSONObject().put("id", it.id).put("title", it.title).put("startMillis", it.startMillis).put("location", it.location)) }
                    out.put("events", arr)
                }
                "create_calendar_event" -> {
                    val start = deviceActions.parseEventTimestamp(
                        dateStr = args.optString("date", ""),
                        hour24 = args.optInt("hour24", 10),
                        minute = args.optInt("minute", 0),
                        tomorrow = args.optBoolean("tomorrow", false)
                    )
                    val ok = deviceActions.createQuickEvent(
                        title = args.optString("title", "Event"),
                        startMillis = start,
                        durationMinutes = args.optInt("durationMinutes", 30)
                    )
                    if (ok) onDataChanged()
                    out.put("created", ok)
                }
                "delete_calendar_event" -> {
                    val ok = deviceActions.deleteEvent(args.optLong("eventId", -1L))
                    if (ok) onDataChanged()
                    out.put("deleted", ok)
                }
                "add_task" -> {
                    memory.addTask(args.optString("title"))
                    onDataChanged()
                    out.put("added", true)
                }
                "complete_task" -> {
                    val (_, title) = memory.completeTaskByTitle(args.optString("titleQuery"))
                    onDataChanged()
                    out.put("completed", title ?: "not_found")
                }
                "remember_note" -> {
                    memory.addNote(args.optString("text"))
                    onDataChanged()
                    out.put("saved", true)
                }
                "recall_notes" -> {
                    val arr = JSONArray()
                    memory.loadNotes().forEach { arr.put(it.text) }
                    out.put("notes", arr)
                }
                "get_health_summary" -> out.put("summary", health.buildHealthSummary(stepsToday))
                "log_water" -> {
                    val total = health.addWaterGlass(args.optInt("glasses", 1))
                    onDataChanged()
                    out.put("waterGlasses", total)
                }
                "add_medication" -> {
                    health.addMedication(args.optString("name"), "", args.optString("timeLabel", "09:00"))
                    onDataChanged()
                    out.put("added", true)
                }
                "mark_medication_taken" -> {
                    val (_, med) = health.markMedicationTakenByName(args.optString("name"))
                    onDataChanged()
                    out.put("marked", med ?: "not_found")
                }
                "log_vitals" -> {
                    health.addVital(args.optString("summary"))
                    onDataChanged()
                    out.put("logged", true)
                }
                "call_emergency_sos" -> {
                    val (eName, ePhone) = health.getEmergencyContact()
                    if (ePhone.isBlank()) out.put("error", "No emergency contact set")
                    else out.put("called", repo.placeCall(ePhone)).put("name", eName)
                }
                "set_alarm" -> {
                    val h = args.optInt("hour24", 7).coerceIn(0, 23)
                    val m = args.optInt("minute", 0).coerceIn(0, 59)
                    val lbl = args.optString("label", "Assistant Alarm")
                    val d = args.optString("date", "")
                    val isMeet = args.optBoolean("isMeetingAlarm", false)
                    memory.addAlarm(lbl, h, m, d, isMeet)
                    val sysOk = deviceActions.setAlarm(h, m, lbl)
                    onDataChanged()
                    out.put("savedDeletableAlarm", true).put("systemAlarmLaunched", sysOk)
                }
                "list_alarms" -> {
                    val arr = JSONArray()
                    memory.loadAlarms().forEach {
                        arr.put(JSONObject().put("id", it.id).put("label", it.label).put("date", it.dateStr).put("time", String.format(Locale.US, "%02d:%02d", it.hour24, it.minute)).put("enabled", it.enabled).put("isMeetingAlarm", it.isMeetingAlarm))
                    }
                    out.put("alarms", arr)
                }
                "delete_alarm" -> {
                    val q = args.optString("query")
                    val (_, deletedLabel) = memory.deleteAlarmByQuery(q)
                    onDataChanged()
                    out.put("deleted", deletedLabel ?: "not_found")
                }
                "delete_vital" -> {
                    val (_, deletedSum) = health.deleteVitalByQuery(args.optString("query"))
                    onDataChanged()
                    out.put("deleted", deletedSum ?: "not_found")
                }
                "delete_medication" -> {
                    val (_, deletedMed) = health.deleteMedicationByName(args.optString("name"))
                    onDataChanged()
                    out.put("deleted", deletedMed ?: "not_found")
                }
                "delete_task" -> {
                    val (_, deletedTask) = memory.deleteTaskByQuery(args.optString("query"))
                    onDataChanged()
                    out.put("deleted", deletedTask ?: "not_found")
                }
                "delete_note" -> {
                    val (_, deletedNote) = memory.deleteNoteByQuery(args.optString("query"))
                    onDataChanged()
                    out.put("deleted", deletedNote ?: "not_found")
                }
                "schedule_google_meet" -> {
                    val title = args.optString("title", "Google Meet")
                    val dateStr = args.optString("date", "")
                    val h = args.optInt("hour24", 10).coerceIn(0, 23)
                    val m = args.optInt("minute", 0).coerceIn(0, 59)
                    val dur = args.optInt("durationMinutes", 30)
                    val rawParts = args.optString("participants", "")
                    val meetLink = args.optString("meetLink", "").ifBlank { "https://meet.google.com/new" }

                    val contacts = repo.syncContacts(500)
                    val tokens = rawParts.split(",", ";").map { it.trim() }.filter { it.isNotBlank() }
                    val resolvedEmails = mutableListOf<String>()
                    val resolvedPhones = mutableListOf<String>()
                    tokens.forEach { tok ->
                        when {
                            tok.contains("@") -> resolvedEmails.add(tok)
                            tok.count(Char::isDigit) >= 6 -> resolvedPhones.add(tok)
                            else -> {
                                val c = contacts.firstOrNull { it.name.contains(tok, true) }
                                if (c != null) {
                                    if (c.email.contains("@")) resolvedEmails.add(c.email)
                                    if (c.phone.any(Char::isDigit)) resolvedPhones.add(c.phone)
                                }
                            }
                        }
                    }

                    val startMs = deviceActions.parseEventTimestamp(dateStr, h, m, false)
                    val (calOk, evId) = deviceActions.createGoogleMeetMeeting(title, startMs, dur, resolvedEmails, meetLink)

                    // Set deletable meeting alarm 10 minutes before meeting
                    val alarmCal = java.util.Calendar.getInstance().apply {
                        timeInMillis = startMs - 10 * 60_000L
                    }
                    val alarmDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(alarmCal.time)
                    memory.addAlarm(
                        label = "Meet: $title",
                        hour24 = alarmCal.get(java.util.Calendar.HOUR_OF_DAY),
                        minute = alarmCal.get(java.util.Calendar.MINUTE),
                        dateStr = alarmDate,
                        isMeetingAlarm = true
                    )

                    val whenStr = SimpleDateFormat("EEE, MMM d h:mm a", Locale.getDefault()).format(Date(startMs))
                    val shareMsg = "Google Meet Invitation: $title\nWhen: $whenStr ($dur min)\nJoin Link: $meetLink"
                    val (gmUser, gmPass) = memory.getGmailCredentials()
                    var emailsSent = 0
                    if (gmUser.isNotBlank() && gmPass.isNotBlank()) {
                        resolvedEmails.distinct().forEach { to ->
                            if (GmailClient.sendEmail(gmUser, gmPass, to, "Google Meet: $title", shareMsg).isSuccess) {
                                emailsSent++
                            }
                        }
                    }
                    var smsSent = 0
                    resolvedPhones.distinct().forEach { ph ->
                        if (repo.sendSmsWithDetail(ph, shareMsg).first) smsSent++
                    }

                    onDataChanged()
                    out.put("calendarCreated", calOk)
                        .put("eventId", evId)
                        .put("meetLink", meetLink)
                        .put("meetingAlarmSet", true)
                        .put("emailsSent", emailsSent)
                        .put("smsSent", smsSent)
                        .put("resolvedEmails", JSONArray(resolvedEmails))
                        .put("resolvedPhones", JSONArray(resolvedPhones))
                }
                "set_timer" -> out.put("set", deviceActions.setTimer(args.optInt("seconds", 60)))
                "open_app" -> out.put("opened", deviceActions.openAppByName(args.optString("appName")))
                "ui_read_screen" -> {
                    val svc = AssistantAccessibilityService.instance
                    out.put("screenText", svc?.readVisibleScreenText() ?: "Accessibility Service not enabled.")
                }
                "ui_tap_text" -> {
                    val svc = AssistantAccessibilityService.instance
                    out.put("tapped", svc?.tapByText(args.optString("text")) ?: false)
                }
                "ui_scroll_or_nav" -> {
                    val svc = AssistantAccessibilityService.instance
                    val act = args.optString("action").lowercase()
                    val ok = when (act) {
                        "scroll" -> svc?.scrollForward() ?: false
                        "back" -> svc?.goBack() ?: false
                        "home" -> svc?.goHome() ?: false
                        else -> false
                    }
                    out.put("performed", ok)
                }
                else -> out.put("error", "Unknown tool $name")
            }
        } catch (e: Exception) {
            out.put("error", e.message ?: "Execution failed")
        }
        return out
    }

    private suspend fun callGemini(
        apiKey: String,
        systemInstruction: String,
        contents: JSONArray,
        tools: JSONArray
    ): JSONObject? = withContext(Dispatchers.IO) {
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put("contents", contents)
            .put("tools", tools)

        try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 15000
                readTimeout = 45000
                doOutput = true
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@withContext null
            JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (_: Exception) {
            null
        }
    }
}
