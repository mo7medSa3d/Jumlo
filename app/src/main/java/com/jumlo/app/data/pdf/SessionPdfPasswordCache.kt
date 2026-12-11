package com.jumlo.app.data.pdf

import java.util.concurrent.ConcurrentHashMap

/**
 * Memory-only session cache for PDF passwords (unlocked in current session or created by Protect PDF).
 * Never written to disk, DataStore, or Room.
 */
object SessionPdfPasswordCache {
    private val passwords = ConcurrentHashMap<String, String>()
    private const val MAX_ENTRIES = 64

    fun remember(key: String, password: String) {
        if (key.isBlank() || password.isEmpty()) return
        if (passwords.size >= MAX_ENTRIES) {
            passwords.keys.firstOrNull()?.let { passwords.remove(it) }
        }
        passwords[key] = password
    }

    fun rememberMultiple(keys: Iterable<String>, password: String) {
        if (password.isEmpty()) return
        keys.forEach { remember(it, password) }
    }

    fun get(key: String): String? = passwords[key]

    fun getAny(vararg keys: String?): String? = keys.firstNotNullOfOrNull { k ->
        if (k.isNullOrBlank()) null else passwords[k]
    }

    fun clear() {
        passwords.clear()
    }
}
