package com.sv.edgeai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class DailyTask(
    val id: Long,
    val title: String,
    val done: Boolean = false
)

object TaskStore {
    private const val FILE = "sv_edge_ai_tasks"
    private const val KEY = "tasks_json"

    fun list(context: Context): MutableList<DailyTask> {
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val out = mutableListOf<DailyTask>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(DailyTask(o.optLong("id", i.toLong()), o.optString("title", ""), o.optBoolean("done", false)))
            }
        }
        return out
    }

    private fun save(context: Context, items: List<DailyTask>) {
        val arr = JSONArray()
        for (t in items) {
            arr.put(JSONObject().put("id", t.id).put("title", t.title).put("done", t.done))
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun add(context: Context, title: String) {
        if (title.isBlank()) return
        val items = list(context)
        items.add(0, DailyTask(System.currentTimeMillis(), title.trim(), false))
        save(context, items)
    }

    fun toggle(context: Context, id: Long) {
        val items = list(context).map { if (it.id == id) it.copy(done = !it.done) else it }
        save(context, items)
    }

    fun completeByText(context: Context, query: String): Boolean {
        val q = query.trim().lowercase()
        var matched = false
        val items = list(context).map {
            if (!matched && it.title.lowercase().contains(q)) {
                matched = true
                it.copy(done = true)
            } else it
        }
        if (matched) save(context, items)
        return matched
    }

    fun delete(context: Context, id: Long) {
        val items = list(context).filterNot { it.id == id }
        save(context, items)
    }

    fun summaryForAi(context: Context): String {
        val items = list(context)
        if (items.isEmpty()) return "Vazifalar ro'yxati bo'sh."
        return items.joinToString("
") { (if (it.done) "[Bajarildi] " else "[Qilinmagan] ") + it.title }
    }
}
