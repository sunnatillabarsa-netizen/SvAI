package com.sv.edgeai

import android.content.Context

object Prefs {
    private const val FILE = "sv_edge_ai_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_SPEAK = "jarvis_speak"

    val MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-2.5-flash-lite"
    )

    fun getApiKey(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_API, "") ?: ""

    fun setApiKey(context: Context, key: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_API, key.trim()).apply()
    }

    fun getModel(context: Context): String {
        val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY_MODEL, MODELS[0]) ?: MODELS[0]
        if (saved == "gemini-2.5-flash" || saved.isBlank()) {
            setModel(context, MODELS[0])
            return MODELS[0]
        }
        return saved
    }

    fun setModel(context: Context, model: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_MODEL, model).apply()
    }

    fun isSpeakEnabled(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_SPEAK, true)

    fun setSpeakEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_SPEAK, enabled).apply()
    }
}
