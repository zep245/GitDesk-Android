package com.zep245.gitdesk

import android.content.Context

/** Small saved settings: the OAuth Client ID and the signed-in user. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("gitdesk", Context.MODE_PRIVATE)

    private fun get(key: String): String? = sp.getString(key, null)
    private fun put(key: String, value: String?) = sp.edit().putString(key, value).apply()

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

    fun signOut() {
        sp.edit().remove("token").remove("login").remove("name").remove("email").apply()
    }
}
