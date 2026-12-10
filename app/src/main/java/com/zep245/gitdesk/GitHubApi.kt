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

data class RepoId(val owner: String, val name: String) {
    val web: String get() = "https://github.com/$owner/$name"
}

data class PullItem(
    val number: Int,
    val title: String,
    val author: String,
    val head: String,
    val base: String,
    val url: String,
    val draft: Boolean,
)

data class IssueItem(val number: Int, val title: String, val author: String, val url: String, val comments: Int)

/** "https://github.com/owner/repo.git" -> RepoId(owner, repo) */
fun repoIdFromUrl(url: String?): RepoId? {
    if (url == null) return null
    val m = Regex("github\\.com[:/]+([^/]+)/([^/]+?)(\\.git)?/*$").find(url.trim()) ?: return null
    return RepoId(m.groupValues[1], m.groupValues[2])
}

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

    private fun sendJson(path: String, token: String, body: JSONObject): JSONObject {
        val c = URL("https://api.github.com$path").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val (code, text) = read(c)
        if (code == 401) throw IOException("Your GitHub sign-in expired. Please sign out and sign in again.")
        if (code !in 200..299) {
            val msg = try {
                val j = JSONObject(text)
                val first = j.optJSONArray("errors")?.optJSONObject(0)?.optString("message")
                if (!first.isNullOrBlank()) first else j.optString("message")
            } catch (e: Exception) {
                ""
            }
            throw IOException("GitHub error $code: $msg")
        }
        return JSONObject(text)
    }

    fun defaultBranch(token: String, id: RepoId): String =
        JSONObject(getJson("/repos/${id.owner}/${id.name}", token)).optString("default_branch", "main")

    fun pulls(token: String, id: RepoId): List<PullItem> {
        val arr = JSONArray(getJson("/repos/${id.owner}/${id.name}/pulls?state=open&per_page=50", token))
        return (0 until arr.length()).map { i ->
            val j = arr.getJSONObject(i)
            PullItem(
                number = j.getInt("number"),
                title = j.getString("title"),
                author = j.getJSONObject("user").getString("login"),
                head = j.getJSONObject("head").getString("ref"),
                base = j.getJSONObject("base").getString("ref"),
                url = j.getString("html_url"),
                draft = j.optBoolean("draft"),
            )
        }
    }

    fun issues(token: String, id: RepoId): List<IssueItem> {
        val arr = JSONArray(getJson("/repos/${id.owner}/${id.name}/issues?state=open&per_page=50", token))
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { !it.has("pull_request") } // GitHub lists PRs as issues too
            .map { j ->
                IssueItem(
                    number = j.getInt("number"),
                    title = j.getString("title"),
                    author = j.getJSONObject("user").getString("login"),
                    url = j.getString("html_url"),
                    comments = j.optInt("comments"),
                )
            }
    }

    fun createPull(token: String, id: RepoId, title: String, body: String, head: String, base: String): String =
        sendJson(
            "/repos/${id.owner}/${id.name}/pulls",
            token,
            JSONObject().put("title", title).put("body", body).put("head", head).put("base", base),
        ).getString("html_url")

    fun createIssue(token: String, id: RepoId, title: String, body: String): String =
        sendJson(
            "/repos/${id.owner}/${id.name}/issues",
            token,
            JSONObject().put("title", title).put("body", body),
        ).getString("html_url")
}
