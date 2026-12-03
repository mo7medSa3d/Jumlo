package com.jumlo.app.core

import java.util.Locale

/** External shares start a compatible workspace; in-workspace pickers keep their existing tool. */
object ExternalIntakePolicy {
    private val officeMimes = setOf(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    )

    fun toolFor(mimeTypes: List<String?>): String? = when {
        mimeTypes.isEmpty() -> null
        mimeTypes.all { it.equals("application/pdf", true) } -> if (mimeTypes.size == 1) "pdf_04" else "pdf_03"
        mimeTypes.all { it?.startsWith("image/", true) == true } -> "pdf_02"
        mimeTypes.size == 1 && mimeTypes.single()?.lowercase(Locale.ROOT) in officeMimes -> "office_to_pdf"
        mimeTypes.size == 1 -> OutputWorkflowPolicy.reuseTool(mimeTypes.single().orEmpty())
        else -> "file_07"
    }

    fun jobId(value: String?): String? = value?.takeIf(OutputWorkflowPolicy::isId)
}
