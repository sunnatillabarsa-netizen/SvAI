package com.sv.edgeai

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class AttachmentPickerActivity : ComponentActivity() {

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) handleUri(uri) else FloatingAiService.onAttachmentCancelled()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        picker.launch(arrayOf("image/*", "application/pdf", "text/*", "audio/*"))
    }

    private fun handleUri(uri: Uri) {
        try {
            val mime = contentResolver.getType(uri) ?: "application/octet-stream"
            val name = getFileName(uri)
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null || bytes.isEmpty()) {
                FloatingAiService.onAttachmentCancelled()
                return
            }
            if (bytes.size > 15 * 1024 * 1024) {
                Toast.makeText(this, "Fayl 15 MB dan kichik bo'lishi kerak", Toast.LENGTH_SHORT).show()
                FloatingAiService.onAttachmentCancelled()
                return
            }
            FloatingAiService.onAttachmentPicked(AttachmentData(name, mime, bytes))
        } catch (_: Exception) {
            FloatingAiService.onAttachmentCancelled()
        }
    }

    private fun getFileName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) return cursor.getString(idx) ?: "fayl"
        }
        return uri.lastPathSegment ?: "fayl"
    }
}
