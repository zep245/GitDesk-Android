package com.zep245.gitdesk

import java.io.File
import java.util.Properties

/** Settings saved in ~/.config/gitdesk/config.properties (only you can read it). */
class Prefs {
    private val dir = File(
        System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.config"),
        "gitdesk",
    )
    private val file = File(dir, "config.properties")
    private val p = Properties().apply {
        if (file.exists()) file.inputStream().use { load(it) }
    }

    private fun get(key: String): String? = p.getProperty(key)

    private fun put(key: String, value: String?) {
        if (value == null) p.remove(key) else p.setProperty(key, value)
        save()
    }

    private fun save() {
        dir.mkdirs()
        file.outputStream().use { p.store(it, "GitDesk settings") }
        // The token is secret: make the file readable by you only.
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
    }

    var clientId: String
        get() = get("client_id") ?: ""
        set(v) = put("client_id", v)
    var token: String?
        get() = get("token")
        set(v) = put("token", v)
    var login: String?
        get() = get("login")
        set(v) = put("login", v)
    var name: String?
        get() = get("name")
        set(v) = put("name", v)
    var email: String?
        get() = get("email")
        set(v) = put("email", v)
    var lastRepo: String?
        get() = get("last_repo")
        set(v) = put("last_repo", v)
    var dark: Boolean
        get() = get("theme") != "light"
        set(v) = put("theme", if (v) "dark" else "light")
    var repos: List<String>
        get() = get("repos")?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = put("repos", v.distinct().joinToString("\n"))

    fun signOut() {
        listOf("token", "login", "name", "email").forEach { p.remove(it) }
        save()
    }
}
