package com.assistant.personal

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume

class UniversalFileManager(private val context: Context) {

    companion object {
        fun formatReadable(raw: String): String {
            // Pre-clean multi-line LaTeX display blocks and environment wrappers
            var pre = raw
                .replace("\\[", "\n")
                .replace("\\]", "\n")
                .replace("\\(", "")
                .replace("\\)", "")
                .replace("$$", "\n")
                .replace("$", "")
                .replace(Regex("\\\\begin\\{[^}]*\\}"), "")
                .replace(Regex("\\\\end\\{[^}]*\\}"), "")
                .replace("\\\\", "\n")

            val lines = pre.lines().map { line ->
                val t = line.trim()
                if (t == "---" || t == "***" || t == "___") "────────────────────"
                else latexToReadableUnicodeStatic(line)
            }
            // Collapse 3+ consecutive blank lines into 2
            return lines.joinToString("\n")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }

        fun latexToReadableUnicodeStatic(input: String): String {
            var s = input
                .removePrefix("#### ").removePrefix("### ").removePrefix("## ").removePrefix("# ")
                .replace("\\(", "")
                .replace("\\)", "")
                .replace("\\[", "")
                .replace("\\]", "")
                .replace("$$", "")
                .replace("$", "")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")

            // Escaped punctuation
            s = s.replace("\\{", "{").replace("\\}", "}")
                .replace("\\%", "%").replace("\\&", "&").replace("\\_", "_")

            // Remove sizing/layout commands
            val stripCmds = listOf(
                "\\displaystyle", "\\textstyle", "\\scriptstyle",
                "\\limits", "\\nolimits",
                "\\left", "\\right", "\\bigl", "\\bigr", "\\Bigl", "\\Bigr",
                "\\big", "\\Big", "\\hline", "\\centering", "\\noindent"
            )
            stripCmds.forEach { cmd -> s = s.replace(cmd, "") }

            // Italic markdown *word* without touching G*
            s = s.replace(Regex("\\*([A-Za-z0-9()\\[\\],.:;\\s-]{1,45})\\*"), "$1")

            // Section & text-style wrappers
            s = s.replace(Regex("\\\\(?:sub)*section\\*?\\{([^}]*)\\}"), "$1")
            s = s.replace(Regex("\\\\(?:textbf|textit|text|textrm|mathrm|mathbf|mathbb|mathcal|mathit|mathsf|operatorname|underline|overline)\\{([^}]*)\\}"), "$1")

            // Fractions, binomials, roots
            s = replaceTwoArgCmdStatic(s, "\\frac") { a, b ->
                val num = if (a.contains(" ") || a.contains("+") || a.contains("-")) "($a)" else a
                val den = if (b.contains(" ") || b.contains("+") || b.contains("-")) "($b)" else b
                "$num/$den"
            }
            s = replaceTwoArgCmdStatic(s, "\\binom") { a, b -> "C($a, $b)" }
            s = replaceOneArgCmdStatic(s, "\\sqrt") { a -> "√($a)" }

            val replacements = listOf(
                "\\not\\le" to "≰", "\\not\\ge" to "≱", "\\not\\in" to "∉",
                "\\le" to "≤", "\\leq" to "≤", "\\ge" to "≥", "\\geq" to "≥",
                "\\neq" to "≠", "\\ne" to "≠", "\\implies" to "⇒", "\\iff" to "⇔",
                "\\rightarrow" to "→", "\\to" to "→", "\\leftarrow" to "←", "\\leftrightarrow" to "↔",
                "\\times" to "×", "\\cdot" to "·", "\\div" to "÷", "\\pm" to "±",
                "\\approx" to "≈", "\\equiv" to "≡", "\\cong" to "≅",
                "\\in" to "∈", "\\notin" to "∉",
                "\\subset" to "⊂", "\\subseteq" to "⊆", "\\cup" to "∪", "\\cap" to "∩",
                "\\emptyset" to "∅", "\\varnothing" to "∅",
                "\\forall" to "∀", "\\exists" to "∃", "\\neg" to "¬", "\\land" to "∧", "\\lor" to "∨",
                "\\sum" to "∑", "\\prod" to "∏", "\\int" to "∫", "\\infty" to "∞",
                "\\lceil" to "⌈", "\\rceil" to "⌉", "\\lfloor" to "⌊", "\\rfloor" to "⌋",
                "\\langle" to "⟨", "\\rangle" to "⟩",
                "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\delta" to "δ",
                "\\epsilon" to "ε", "\\varepsilon" to "ε", "\\theta" to "θ", "\\lambda" to "λ",
                "\\mu" to "μ", "\\pi" to "π", "\\rho" to "ρ", "\\sigma" to "σ",
                "\\tau" to "τ", "\\phi" to "φ", "\\chi" to "χ", "\\psi" to "ψ", "\\omega" to "ω",
                "\\Gamma" to "Γ", "\\Delta" to "Δ", "\\Theta" to "Θ", "\\Lambda" to "Λ",
                "\\Pi" to "Π", "\\Sigma" to "Σ", "\\Phi" to "Φ", "\\Psi" to "Ψ", "\\Omega" to "Ω",
                "\\quad" to "  ", "\\qquad" to "    ", "\\," to " ", "\\;" to " ", "\\:" to " ", "\\!" to ""
            )
            replacements.forEach { (k, v) -> s = s.replace(k, v) }

            val supMap = mapOf(
                '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
                '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
                '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
                'n' to 'ⁿ', 'i' to 'ⁱ'
            )
            val subMap = mapOf(
                '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
                '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
                '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
                'i' to 'ᵢ', 'j' to 'ⱼ', 'n' to 'ₙ', 'k' to 'ₖ', 'a' to 'ₐ', 'e' to 'ₑ'
            )
            s = replaceScriptStatic(s, '^', supMap)
            s = replaceScriptStatic(s, '_', subMap)
            return s.replace(Regex("\\s{2,}"), " ").trim()
        }

        private fun replaceOneArgCmdStatic(text: String, cmd: String, transform: (String) -> String): String {
            var s = text
            var idx = s.indexOf("$cmd{")
            while (idx != -1) {
                val (arg, endIdx) = readBracedStatic(s, idx + cmd.length) ?: break
                s = s.substring(0, idx) + transform(arg) + s.substring(endIdx)
                idx = s.indexOf("$cmd{")
            }
            return s
        }

        private fun replaceTwoArgCmdStatic(text: String, cmd: String, transform: (String, String) -> String): String {
            var s = text
            var idx = s.indexOf("$cmd{")
            while (idx != -1) {
                val (a, afterA) = readBracedStatic(s, idx + cmd.length) ?: break
                val (b, afterB) = readBracedStatic(s, afterA) ?: break
                s = s.substring(0, idx) + transform(a, b) + s.substring(afterB)
                idx = s.indexOf("$cmd{")
            }
            return s
        }

        private fun readBracedStatic(s: String, openIdx: Int): Pair<String, Int>? {
            if (openIdx >= s.length || s[openIdx] != '{') return null
            var depth = 0
            for (i in openIdx until s.length) {
                if (s[i] == '{') depth++
                else if (s[i] == '}') {
                    depth--
                    if (depth == 0) return s.substring(openIdx + 1, i) to (i + 1)
                }
            }
            return null
        }

        private fun replaceScriptStatic(text: String, marker: Char, map: Map<Char, Char>): String {
            val sb = StringBuilder()
            var i = 0
            while (i < text.length) {
                if (text[i] == marker && i + 1 < text.length) {
                    if (text[i + 1] == '{') {
                        val braced = readBracedStatic(text, i + 1)
                        if (braced != null) {
                            val content = braced.first
                            if (content.all { it in map || it == ' ' }) {
                                content.forEach { ch -> sb.append(map[ch] ?: ch) }
                            } else {
                                sb.append(marker).append('(').append(content).append(')')
                            }
                            i = braced.second
                            continue
                        }
                    } else {
                        val next = text[i + 1]
                        if (next in map) {
                            sb.append(map[next])
                            i += 2
                            continue
                        }
                    }
                }
                sb.append(text[i])
                i++
            }
            return sb.toString()
        }
    }

    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp")
    private val audioExts = setOf("mp3", "wav", "m4a", "aac", "ogg", "flac", "opus")
    private val videoExts = setOf("mp4", "mkv", "mov", "avi", "webm", "3gp")
    private val docExts = setOf("pdf", "txt", "md", "tex", "csv", "json", "html", "xml", "doc", "docx", "xls", "xlsx", "ppt", "pptx")

    fun formatReadableText(raw: String): String = formatReadable(raw)

    fun matchesCategory(file: File, category: String): Boolean {
        if (file.isDirectory) return category.equals("all", true)
        val ext = file.extension.lowercase()
        return when (category.lowercase()) {
            "photos", "images", "image", "photo" -> ext in imageExts
            "audio", "audios", "music" -> ext in audioExts
            "video", "videos" -> ext in videoExts
            "docs", "documents", "document" -> ext in docExts
            else -> true
        }
    }

    fun searchByCategoryAndQuery(
        category: String = "all",
        query: String = "",
        limit: Int = 80
    ): List<StorageFileItem> {
        val root = Environment.getExternalStorageDirectory()
        if (!root.exists()) return emptyList()
        val q = query.trim().lowercase()
        val results = mutableListOf<StorageFileItem>()

        root.walkTopDown()
            .onEnter { !it.name.startsWith(".") && it.name != "Android" }
            .forEach { file ->
                if (results.size >= limit) return results
                if (file != root && !file.isDirectory && matchesCategory(file, category)) {
                    if (q.isEmpty() || file.name.lowercase().contains(q)) {
                        results.add(
                            StorageFileItem(
                                name = file.name,
                                path = file.absolutePath,
                                isDirectory = false,
                                sizeBytes = file.length()
                            )
                        )
                    }
                }
            }
        return results
    }

    fun getMimeType(file: File): String {
        val ext = file.extension.lowercase()
        if (ext == "tex") return "text/plain"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    fun openFileWithSystemApp(filePath: String): Boolean {
        val file = File(filePath)
        if (!file.exists()) return false
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, getMimeType(file))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun shareFile(filePath: String): Boolean {
        val file = File(filePath)
        if (!file.exists()) return false
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = getMimeType(file)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun renameOrMoveFile(oldPath: String, newNameOrPath: String): File? {
        val src = File(oldPath)
        if (!src.exists()) return null
        val dest = if (newNameOrPath.startsWith("/")) {
            File(newNameOrPath)
        } else {
            File(src.parentFile, newNameOrPath)
        }
        dest.parentFile?.mkdirs()
        return if (src.renameTo(dest)) dest else null
    }

    suspend fun readAnyFileText(filePath: String, apiKey: String = "", maxChars: Int = 12000): String =
        withContext(Dispatchers.IO) {
            val file = File(filePath)
            if (!file.exists() || !file.isFile) return@withContext "File not found: $filePath"
            val ext = file.extension.lowercase()
            try {
                when (ext) {
                    "docx" -> readOpenXmlText(file, "word/document.xml", "t").take(maxChars)
                    "pptx" -> readPptxText(file).take(maxChars)
                    "xlsx" -> readXlsxText(file).take(maxChars)
                    "pdf" -> readPdfWithRenderer(file, apiKey).take(maxChars)
                    "png", "jpg", "jpeg", "webp", "bmp" -> readImageWithVision(file, apiKey).take(maxChars)
                    else -> {
                        val text = file.readText(Charsets.UTF_8)
                        text.take(maxChars).ifBlank { "(Empty file)" }
                    }
                }
            } catch (e: Exception) {
                "Unable to read ${file.name}: ${e.message}"
            }
        }

    private fun readOpenXmlText(file: File, targetEntry: String, textTag: String): String {
        val sb = StringBuilder()
        ZipInputStream(FileInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == targetEntry) {
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    extractXmlText(xml, textTag, sb)
                    break
                }
                entry = zis.nextEntry
            }
        }
        return sb.toString().trim().ifBlank { "No readable text found in ${file.name}." }
    }

    private fun readPptxText(file: File): String {
        val slides = sortedMapOf<Int, String>()
        ZipInputStream(FileInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.startsWith("ppt/slides/slide") && entry.name.endsWith(".xml")) {
                    val num = entry.name.replace(Regex("[^0-9]"), "").toIntOrNull() ?: 0
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    val sb = StringBuilder()
                    extractXmlText(xml, "t", sb)
                    slides[num] = sb.toString().trim()
                }
                entry = zis.nextEntry
            }
        }
        return slides.entries.joinToString("\n\n") { (num, text) -> "--- Slide $num ---\n$text" }
            .ifBlank { "No readable text found in ${file.name}." }
    }

    private fun readXlsxText(file: File): String {
        val sharedStrings = mutableListOf<String>()
        val sheets = sortedMapOf<String, String>()
        ZipInputStream(FileInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "xl/sharedStrings.xml") {
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    val factory = XmlPullParserFactory.newInstance()
                    val parser = factory.newPullParser().apply { setInput(StringReader(xml)) }
                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        if (event == XmlPullParser.START_TAG && parser.name.endsWith("t")) {
                            sharedStrings.add(parser.nextText())
                        }
                        event = parser.next()
                    }
                } else if (entry.name.startsWith("xl/worksheets/sheet") && entry.name.endsWith(".xml")) {
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    val sb = StringBuilder()
                    extractXmlText(xml, "v", sb)
                    sheets[entry.name] = sb.toString().trim()
                }
                entry = zis.nextEntry
            }
        }
        return buildString {
            if (sharedStrings.isNotEmpty()) {
                append("Values/Labels:\n").append(sharedStrings.joinToString(" | ")).append("\n\n")
            }
            sheets.forEach { (name, vals) -> append("$name:\n$vals\n") }
        }.trim().ifBlank { "No readable cells found in ${file.name}." }
    }

    private fun extractXmlText(xml: String, textTag: String, sb: StringBuilder) {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = true
        val parser = factory.newPullParser().apply { setInput(StringReader(xml)) }
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name
                if (tag == textTag) {
                    val txt = parser.nextText()
                    if (txt.isNotBlank()) sb.append(txt).append(" ")
                } else if (tag == "p" || tag == "row") {
                    sb.append("\n")
                }
            }
            event = parser.next()
        }
    }

    private fun readPdfWithRenderer(file: File, apiKey: String): String {
        if (apiKey.isBlank()) {
            return "ERROR_NO_GEMINI_KEY: Add your Gemini API Key in Compose so I can read PDF '${file.name}'."
        }
        val sb = StringBuilder()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val totalPages = renderer.pageCount
                val count = totalPages.coerceAtMost(12)
                if (count == 0) return "Empty PDF: ${file.name}"
                val batchSize = 3
                var start = 0
                while (start < count) {
                    val end = (start + batchSize).coerceAtMost(count)
                    val batchBitmaps = mutableListOf<Bitmap>()
                    for (i in start until end) {
                        renderer.openPage(i).use { page ->
                            val targetW = 800
                            val scale = (targetW.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1.0f, 1.8f)
                            val w = (page.width * scale).toInt()
                            val h = (page.height * scale).toInt()
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            batchBitmaps.add(bmp)
                        }
                    }
                    val prompt = "Extract ALL exact questions, text, headings, and mathematical equations from pages ${start + 1} to $end of '${file.name}' verbatim in reading order. Do not skip any question numbers."
                    val chunk = callGeminiVision(prompt, batchBitmaps, apiKey)
                    batchBitmaps.forEach { it.recycle() }
                    sb.append("--- Pages ${start + 1}-${end} of $totalPages ---\n").append(chunk).append("\n\n")
                    start = end
                }
            }
        }
        return sb.toString().trim().ifBlank { "Unable to read ${file.name}." }
    }

    private fun readImageWithVision(file: File, apiKey: String): String {
        if (apiKey.isBlank()) {
            return "Image '${file.name}' (${file.length() / 1024} KB). Add your Gemini API Key in Compose to read text or describe this image."
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return "Could not decode image ${file.name}."
        val maxDim = 1280
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val ratio = maxDim.toFloat() / maxOf(bmp.width, bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true).also {
                if (it != bmp) bmp.recycle()
            }
        } else bmp
        val result = callGeminiVision(
            "Transcribe all visible text, equations, and key details from this image accurately.",
            listOf(scaled),
            apiKey
        )
        scaled.recycle()
        return result
    }

    private fun callGeminiVision(prompt: String, bitmaps: List<Bitmap>, apiKey: String): String {
        return runCatching {
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            bitmaps.forEach { bmp ->
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 72, baos)
                val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                parts.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().put("mimeType", "image/jpeg").put("data", b64)
                    )
                )
            }
            val body = JSONObject().put(
                "contents",
                JSONArray().put(JSONObject().put("parts", parts))
            ).toString()
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 20000
                readTimeout = 35000
                doOutput = true
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) return "Vision read error ($code): ${raw.take(180)}"
            val candidate = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
            val respParts = candidate?.optJSONObject("content")?.optJSONArray("parts")
            buildString {
                if (respParts != null) {
                    for (i in 0 until respParts.length()) {
                        append(respParts.optJSONObject(i)?.optString("text", "").orEmpty())
                    }
                }
            }.trim().ifBlank { "No text extracted." }
        }.getOrElse { "File vision read failed: ${it.message}" }
    }

    suspend fun generateAndSaveFile(
        fileName: String,
        title: String,
        content: String,
        tts: TextToSpeech? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val docsDir = File(Environment.getExternalStorageDirectory(), "Documents").apply { mkdirs() }
            val outFile = if (fileName.startsWith("/")) File(fileName) else File(docsDir, fileName)
            outFile.parentFile?.mkdirs()

            val ext = outFile.extension.lowercase()
            val cleaned = cleanGeneratedContent(ext, title, content)

            when (ext) {
                "pdf" -> createPdfFile(outFile, title, cleaned)
                "png", "jpg", "jpeg" -> createImageCardFile(outFile, title, cleaned)
                "wav" -> {
                    val ok = createAudioWavFile(outFile, cleaned, tts)
                    if (!ok) return@withContext Result.failure(IllegalStateException("TTS audio synthesis failed."))
                }
                else -> outFile.writeText(cleaned, Charsets.UTF_8)
            }
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun cleanGeneratedContent(ext: String, title: String, raw: String): String {
        var text = raw.trim()
        // Strip markdown code fences such as ```latex ... ```, ```json ... ```, ```csv ... ```
        if (text.startsWith("```")) {
            val firstNewline = text.indexOf('\n')
            if (firstNewline != -1) {
                text = text.substring(firstNewline + 1)
            }
            if (text.endsWith("```")) {
                text = text.substring(0, text.length - 3)
            }
            text = text.trim()
        }

        if (ext == "tex") {
            val hasDocClass = text.contains("\\documentclass")
            val hasBeginDoc = text.contains("\\begin{document}")
            if (!hasDocClass || !hasBeginDoc) {
                val safeTitle = title.ifBlank { "Document" }.replace("&", "\\&").replace("_", "\\_")
                text = """
\documentclass[11pt,a4paper]{article}
\usepackage[utf8]{inputenc}
\usepackage[T1]{fontenc}
\usepackage{amsmath,amssymb,amsfonts}
\usepackage{geometry}
\usepackage{booktabs}
\usepackage{hyperref}
\geometry{margin=1in}

\title{$safeTitle}
\date{\today}

\begin{document}
\maketitle

$text

\end{document}
                """.trimIndent()
            } else if (!text.contains("\\end{document}")) {
                text += "\n\\end{document}\n"
            }
        }
        return text
    }

    private fun createPdfFile(outFile: File, title: String, body: String) {
        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 44f
        val maxTextWidth = pageWidth - margin * 2

        val titlePaint = Paint().apply {
            color = Color.parseColor("#0B1F4D")
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val headingPaint = Paint().apply {
            color = Color.parseColor("#1A237E")
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val bodyPaint = Paint().apply {
            color = Color.parseColor("#212121")
            textSize = 11f
            isAntiAlias = true
        }
        val dividerPaint = Paint().apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = 1f
        }
        val footerPaint = Paint().apply {
            color = Color.GRAY
            textSize = 9.5f
            isAntiAlias = true
        }

        data class StyledLine(val text: String, val isHeading: Boolean, val isDivider: Boolean = false)

        val styledLines = mutableListOf<StyledLine>()
        body.lines().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                styledLines.add(StyledLine("", false, isDivider = true))
                return@forEach
            }
            val isHeading = trimmed.startsWith("#") ||
                trimmed.startsWith("\\section") ||
                trimmed.startsWith("\\subsection") ||
                (trimmed.startsWith("**") && trimmed.endsWith("**") && trimmed.length > 4)

            val readable = latexToReadableUnicodeStatic(trimmed)
            if (readable.isBlank()) {
                styledLines.add(StyledLine("", false))
            } else {
                val paint = if (isHeading) headingPaint else bodyPaint
                wrapText(readable, paint, maxTextWidth).forEach { w ->
                    styledLines.add(StyledLine(w, isHeading))
                }
            }
        }

        val cleanTitle = latexToReadableUnicodeStatic(title)
        var pageNum = 1
        var lineIdx = 0

        while (lineIdx < styledLines.size || pageNum == 1) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas
            var y = 56f

            if (pageNum == 1 && cleanTitle.isNotBlank()) {
                wrapText(cleanTitle, titlePaint, maxTextWidth).forEach { tLine ->
                    canvas.drawText(tLine, margin, y, titlePaint)
                    y += 24f
                }
                y += 8f
            }

            while (lineIdx < styledLines.size && y < pageHeight - 54f) {
                val sl = styledLines[lineIdx]
                when {
                    sl.isDivider -> {
                        y += 4f
                        canvas.drawLine(margin, y, pageWidth - margin, y, dividerPaint)
                        y += 12f
                    }
                    sl.isHeading -> {
                        y += 4f
                        canvas.drawText(sl.text, margin, y, headingPaint)
                        y += 19f
                    }
                    else -> {
                        canvas.drawText(sl.text, margin, y, bodyPaint)
                        y += 16.5f
                    }
                }
                lineIdx++
            }
            canvas.drawText("Page $pageNum", pageWidth - margin - 35f, pageHeight - 24f, footerPaint)
            doc.finishPage(page)
            if (lineIdx >= styledLines.size) break
            pageNum++
        }

        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
    }

    private fun latexToReadableUnicode(input: String): String {
        var s = input
            .removePrefix("### ").removePrefix("## ").removePrefix("# ")
            .replace("$$", "")
            .replace("$", "")
            .replace("**", "")

        // Remove italic wrappers like *(a)* or *non-planar* without touching G*
        s = s.replace(Regex("\\*([A-Za-z0-9()\\[\\],.:;\\s-]{1,40})\\*"), "$1")

        // Replace \section{...}, \textbf{...}, \textit{...}, \text{...}, \operatorname{...}
        s = s.replace(Regex("\\\\(?:sub)*section\\*?\\{([^}]*)\\}"), "$1")
        s = s.replace(Regex("\\\\(?:textbf|textit|text|mathrm|mathbf|operatorname)\\{([^}]*)\\}"), "$1")

        // Replace \frac{num}{den} and \binom{n}{k}
        s = replaceTwoArgCmd(s, "\\frac") { a, b ->
            val num = if (a.contains(" ") || a.contains("+") || a.contains("-")) "($a)" else a
            val den = if (b.contains(" ") || b.contains("+") || b.contains("-")) "($b)" else b
            "$num/$den"
        }
        s = replaceTwoArgCmd(s, "\\binom") { a, b -> "C($a, $b)" }
        s = replaceOneArgCmd(s, "\\sqrt") { a -> "√($a)" }

        val replacements = listOf(
            "\\not\\le" to "≰",
            "\\not\\ge" to "≱",
            "\\not\\in" to "∉",
            "\\le" to "≤",
            "\\leq" to "≤",
            "\\ge" to "≥",
            "\\geq" to "≥",
            "\\neq" to "≠",
            "\\ne" to "≠",
            "\\implies" to "⇒",
            "\\iff" to "⇔",
            "\\rightarrow" to "→",
            "\\to" to "→",
            "\\leftarrow" to "←",
            "\\times" to "×",
            "\\cdot" to "·",
            "\\div" to "÷",
            "\\pm" to "±",
            "\\approx" to "≈",
            "\\equiv" to "≡",
            "\\in" to "∈",
            "\\notin" to "∉",
            "\\subset" to "⊂",
            "\\subseteq" to "⊆",
            "\\cup" to "∪",
            "\\cap" to "∩",
            "\\emptyset" to "∅",
            "\\forall" to "∀",
            "\\exists" to "∃",
            "\\sum" to "∑",
            "\\prod" to "∏",
            "\\int" to "∫",
            "\\infty" to "∞",
            "\\lceil" to "⌈",
            "\\rceil" to "⌉",
            "\\lfloor" to "⌊",
            "\\rfloor" to "⌋",
            "\\alpha" to "α",
            "\\beta" to "β",
            "\\gamma" to "γ",
            "\\delta" to "δ",
            "\\epsilon" to "ε",
            "\\theta" to "θ",
            "\\lambda" to "λ",
            "\\mu" to "μ",
            "\\pi" to "π",
            "\\sigma" to "σ",
            "\\phi" to "φ",
            "\\chi" to "χ",
            "\\omega" to "ω",
            "\\Delta" to "Δ",
            "\\Sigma" to "Σ",
            "\\Omega" to "Ω",
            "\\quad" to "  ",
            "\\qquad" to "    ",
            "\\," to " ",
            "\\;" to " ",
            "\\:" to " "
        )
        replacements.forEach { (k, v) -> s = s.replace(k, v) }

        // Superscripts & subscripts
        val supMap = mapOf(
            '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
            '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
            '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
            'n' to 'ⁿ', 'i' to 'ⁱ'
        )
        val subMap = mapOf(
            '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
            '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
            '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
            'i' to 'ᵢ', 'j' to 'ⱼ', 'n' to 'ₙ', 'k' to 'ₖ', 'a' to 'ₐ', 'e' to 'ₑ'
        )
        s = replaceScript(s, '^', supMap)
        s = replaceScript(s, '_', subMap)

        return s.replace(Regex("\\s{2,}"), " ").trim()
    }

    private fun replaceOneArgCmd(text: String, cmd: String, transform: (String) -> String): String {
        var s = text
        var idx = s.indexOf("$cmd{")
        while (idx != -1) {
            val (arg, endIdx) = readBraced(s, idx + cmd.length) ?: break
            s = s.substring(0, idx) + transform(arg) + s.substring(endIdx)
            idx = s.indexOf("$cmd{")
        }
        return s
    }

    private fun replaceTwoArgCmd(text: String, cmd: String, transform: (String, String) -> String): String {
        var s = text
        var idx = s.indexOf("$cmd{")
        while (idx != -1) {
            val (a, afterA) = readBraced(s, idx + cmd.length) ?: break
            val (b, afterB) = readBraced(s, afterA) ?: break
            s = s.substring(0, idx) + transform(a, b) + s.substring(afterB)
            idx = s.indexOf("$cmd{")
        }
        return s
    }

    private fun readBraced(s: String, openIdx: Int): Pair<String, Int>? {
        if (openIdx >= s.length || s[openIdx] != '{') return null
        var depth = 0
        for (i in openIdx until s.length) {
            if (s[i] == '{') depth++
            else if (s[i] == '}') {
                depth--
                if (depth == 0) return s.substring(openIdx + 1, i) to (i + 1)
            }
        }
        return null
    }

    private fun replaceScript(text: String, marker: Char, map: Map<Char, Char>): String {
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            if (text[i] == marker && i + 1 < text.length) {
                if (text[i + 1] == '{') {
                    val braced = readBraced(text, i + 1)
                    if (braced != null) {
                        val content = braced.first
                        if (content.all { it in map || it == ' ' }) {
                            content.forEach { ch -> sb.append(map[ch] ?: ch) }
                        } else {
                            sb.append(marker).append('(').append(content).append(')')
                        }
                        i = braced.second
                        continue
                    }
                } else {
                    val next = text[i + 1]
                    if (next in map) {
                        sb.append(map[next])
                        i += 2
                        continue
                    }
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
    }

    private fun createImageCardFile(outFile: File, title: String, body: String) {
        val width = 1080
        val height = 1080
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.parseColor("#0F172A"))

        val cardPaint = Paint().apply {
            color = Color.parseColor("#1E293B")
            isAntiAlias = true
        }
        canvas.drawRoundRect(60f, 60f, width - 60f, height - 60f, 36f, 36f, cardPaint)

        val titlePaint = Paint().apply {
            color = Color.parseColor("#38BDF8")
            textSize = 52f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isAntiAlias = true
        }
        val bodyPaint = Paint().apply {
            color = Color.WHITE
            textSize = 34f
            isAntiAlias = true
        }

        var y = 170f
        if (title.isNotBlank()) {
            canvas.drawText(title.take(36), 110f, y, titlePaint)
            y += 85f
        }
        wrapText(body, bodyPaint, width - 220f).take(16).forEach { line ->
            canvas.drawText(line, 110f, y, bodyPaint)
            y += 48f
        }

        val fmt = if (outFile.extension.lowercase() == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        FileOutputStream(outFile).use { bmp.compress(fmt, 95, it) }
        bmp.recycle()
    }

    private suspend fun createAudioWavFile(
        outFile: File,
        spokenText: String,
        tts: TextToSpeech?
    ): Boolean = suspendCancellableCoroutine { cont ->
        if (tts == null) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val uttId = "wav_${System.currentTimeMillis()}"
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId && cont.isActive) cont.resume(true)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId && cont.isActive) cont.resume(false)
            }
        })
        val res = tts.synthesizeToFile(spokenText, null, outFile, uttId)
        if (res != TextToSpeech.SUCCESS && cont.isActive) {
            cont.resume(false)
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        text.lines().forEach { paragraph ->
            if (paragraph.isBlank()) {
                result.add("")
                return@forEach
            }
            var current = ""
            paragraph.split(" ").forEach { word ->
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current = candidate
                } else {
                    if (current.isNotEmpty()) result.add(current)
                    current = word
                }
            }
            if (current.isNotEmpty()) result.add(current)
        }
        return result
    }
}
