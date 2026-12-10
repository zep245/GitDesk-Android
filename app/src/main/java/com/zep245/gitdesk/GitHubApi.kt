package com.zep245.gitdesk

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val interval: Int,
    val expiresIn: Int,
)

data class GitHubUser(val login: String, val name: String, val email: String)

data class RemoteRepo(
    val fullName: String,
    val name: String,
    val cloneUrl: String,
    val isPrivate: Boolean,
    val description: String,
)

sealed class PollResult {
    data class Token(val token: String) : PollResult()
    object Pending : PollResult()
    object SlowDown : PollResult()
}

/** Talks to GitHub: sign-in with the "device flow" and a few REST calls. */
object GitHubApi {

    private fun read(c: HttpURLConnection): Pair<Int, String> {
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        return code to text
    }

    private fun postForm(url: String, form: Map<String, String>): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        val body = form.entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        c.outputStream.use { it.write(body.toByteArray()) }
        val (code, text) = read(c)
        if (code == 404) throw IOException("The Client ID is wrong. Copy it again from your OAuth App on GitHub.")
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IOException("GitHub error $code")
        }
    }

    private fun getJson(path: String, token: String): String {
        val c = URL("https://api.github.com$path").openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        val (code, text) = read(c)
        if (code == 401) throw IOException("Your GitHub sign-in expired. Please sign out and sign in again.")
        if (code !in 200..299) throw IOException("GitHub error $code")
        return text
    }

    private fun friendly(j: JSONObject): String = when (j.optString("error")) {
        "device_flow_disabled" ->
            "Device Flow is off for this OAuth App. On GitHub, open the OAuth App settings and tick \"Enable Device Flow\"."
        "incorrect_client_credentials", "unauthorized_client" ->
            "The Client ID is wrong. Copy it again from your OAuth App on GitHub."
        "expired_token" -> "The code expired. Please try again."
        "access_denied" -> "Sign-in was cancelled."
        else -> j.optString("error_description", j.optString("error", "Unknown error"))
    }

    fun startDeviceFlow(clientId: String): DeviceCode {
        val j = postForm(
            "https://github.com/login/device/code",
            mapOf("client_id" to clientId, "scope" to "repo workflow read:user"),
        )
        if (j.has("error")) throw IOException(friendly(j))
        return DeviceCode(
            j.getString("device_code"),
            j.getString("user_code"),
            j.getString("verification_uri"),
            j.optInt("interval", 5),
            j.optInt("expires_in", 900),
        )
    }

    fun pollToken(clientId: String, deviceCode: String): PollResult {
        val j = postForm(
            "https://github.com/login/oauth/access_token",
            mapOf(
                "client_id" to clientId,
                "device_code" to deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
            ),
        )
        if (j.has("access_token")) return PollResult.Token(j.getString("access_token"))
        return when (j.optString("error")) {
            "authorization_pending" -> PollResult.Pending
            "slow_down" -> PollResult.SlowDown
            else -> throw IOException(friendly(j))
        }
    }

    fun user(token: String): GitHubUser {
        val j = JSONObject(getJson("/user", token))
        val login = j.getString("login")
        val id = j.getLong("id")
        val name = if (j.isNull("name") || j.getString("name").isBlank()) login else j.getString("name")
        val email = if (j.isNull("email") || j.getString("email").isBlank())
            "$id+$login@users.noreply.github.com" else j.getString("email")
        return GitHubUser(login, name, email)
    }

    fun repos(token: String): List<RemoteRepo> {
        val out = mutableListOf<RemoteRepo>()
        for (page in 1..10) {
            val arr = JSONArray(getJson("/user/repos?per_page=100&sort=updated&page=$page", token))
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                out += RemoteRepo(
                    fullName = r.getString("full_name"),
                    name = r.getString("name"),
                    cloneUrl = r.getString("clone_url"),
                    isPrivate = r.optBoolean("private"),
                    description = if (r.isNull("description")) "" else r.getString("description"),
                )
            }
            if (arr.length() < 100) break
        }
        return out
    }
}
