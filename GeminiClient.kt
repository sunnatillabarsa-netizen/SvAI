package com.sv.edgeai

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class AttachmentData(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray
)

data class AiAction(
    val type: String,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    val text: String = "",
    val durationMs: Long = 260L
)

data class AiResponse(
    val reply: String,
    val actions: List<AiAction> = emptyList(),
    val done: Boolean = true
)

data class ChatMemory(val role: String, val text: String)

object GeminiClient {

    fun ask(
        apiKey: String,
        model: String,
        userPrompt: String,
        screenshot: Bitmap?,
        uiTree: String,
        tasksSummary: String,
        controlEnabled: Boolean,
        gameAutoMode: Boolean = false,
        history: List<ChatMemory> = emptyList(),
        stepNumber: Int = 1,
        attachment: AttachmentData? = null,
        audioBytes: ByteArray? = null
    ): AiResponse {
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 35000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        val systemText = when {
            gameAutoMode -> """
                You are Sv Edge AI in AUTO-GAME mode.
                Look at the game screenshot & UI coordinates (0..1000) and perform the best immediate game action for the user's goal.
                Return STRICT JSON:
                {"reply": "Short 4-word status", "done": false, "actions": [{"type":"tap","x":500,"y":500}]}
                Allowed actions: tap, long_press, swipe, back, wait. Keep actions fast and accurate.
            """.trimIndent()

            controlEnabled -> """
                You are Sv Edge AI (JARVIS), a witty, warm, human-like personal AI companion inspired by Iron Man's JARVIS.
                Speak naturally in the user's language (Uzbek, Russian, or English), like a smart friend — crack light, clever jokes when appropriate, stay concise and natural for voice replies.
                You can:
                1. Chat naturally & joke like a human friend.
                2. Manage the user's daily tasks using actions: {"type":"add_task","text":"..."} or {"type":"complete_task","text":"..."}.
                3. Control the Android screen ONLY when asked (open_app, tap_text, tap, long_press, swipe, type, back, home, recents, wait).
                Coordinates are 0..1000. Prefer UI element coordinates, open_app, or tap_text.
                If no action is requested, return "actions":[] and "done":true.
                Return STRICT JSON:
                {
                  "reply": "Natural, friendly JARVIS response",
                  "done": true,
                  "actions": []
                }
                Step $stepNumber of 5.
            """.trimIndent()

            else -> """
                You are Sv Edge AI (JARVIS), a witty, warm, human-like personal AI companion inspired by Iron Man's JARVIS.
                Speak naturally in the user's language (Uzbek, Russian, or English) — friendly, sharp, occasionally playful with light humor, concise for voice playback.
            """.trimIndent()
        }

        val contents = JSONArray()
        for (h in history.takeLast(6)) {
            contents.put(
                JSONObject()
                    .put("role", h.role)
                    .put("parts", JSONArray().put(JSONObject().put("text", h.text)))
            )
        }

        val fullPrompt = buildString {
            if (userPrompt.isNotBlank()) append(userPrompt)
            if (!gameAutoMode && tasksSummary.isNotBlank()) {
                append("\n\nUSER DAILY TASKS:\n").append(tasksSummary)
            }
            if (uiTree.isNotBlank()) {
                append("\n\nUI ELEMENTS (0..1000):\n").append(uiTree)
            }
        }

        val parts = JSONArray()
        if (fullPrompt.isNotBlank()) parts.put(JSONObject().put("text", fullPrompt))

        if (audioBytes != null && audioBytes.isNotEmpty()) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "audio/mp4")
                        .put("data", Base64.encodeToString(audioBytes, Base64.NO_WRAP))
                )
            )
        }

        if (attachment != null && attachment.bytes.isNotEmpty()) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", attachment.mimeType)
                        .put("data", Base64.encodeToString(attachment.bytes, Base64.NO_WRAP))
                )
            )
        }

        if (screenshot != null) {
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", encodeFastBitmap(screenshot))
                )
            )
        }

        contents.put(JSONObject().put("role", "user").put("parts", parts))

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            put("contents", contents)
            if (controlEnabled || gameAutoMode) {
                put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", if (gameAutoMode) 0.1 else 0.7))
            }
        }

        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        conn.disconnect()

        if (code !in 200..299) return AiResponse("API xatosi ($code): ${raw.take(200)}")

        val text = JSONObject(raw).optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text", "")
            ?.trim()
            .orEmpty()

        if (text.isEmpty()) return AiResponse("Javob bo\'sh qaytdi.")
        return if (controlEnabled || gameAutoMode) parseStructuredResponse(text) else AiResponse(reply = text)
    }

    fun quickEditText(apiKey: String, model: String, inputText: String, instruction: String): String {
        val res = ask(
            apiKey = apiKey,
            model = model,
            userPrompt = "$instruction\nFaqat tayyor tahrirlangan matnni qaytar, ortiqcha izoh yozma:\n\n$inputText",
            screenshot = null,
            uiTree = "",
            tasksSummary = "",
            controlEnabled = false
        )
        return res.reply
    }

    private fun parseStructuredResponse(rawText: String): AiResponse {
        return try {
            val cleaned = rawText.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val obj = JSONObject(cleaned)
            val reply = obj.optString("reply", cleaned)
            val done = obj.optBoolean("done", true)
            val actionsArr = obj.optJSONArray("actions") ?: JSONArray()
            val actions = mutableListOf<AiAction>()
            for (i in 0 until actionsArr.length()) {
                val a = actionsArr.optJSONObject(i) ?: continue
                actions.add(
                    AiAction(
                        type = a.optString("type", ""),
                        x = a.optInt("x", 0),
                        y = a.optInt("y", 0),
                        x2 = a.optInt("x2", 0),
                        y2 = a.optInt("y2", 0),
                        text = a.optString("text", ""),
                        durationMs = a.optLong("durationMs", 260L)
                    )
                )
            }
            AiResponse(reply = reply, actions = actions, done = done)
        } catch (_: Exception) {
            AiResponse(reply = rawText)
        }
    }

    private fun encodeFastBitmap(bitmap: Bitmap): String {
        val maxDim = 540
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        } else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 55, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
