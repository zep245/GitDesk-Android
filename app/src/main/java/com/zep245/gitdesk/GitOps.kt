package com.zep245.gitdesk

import android.os.Environment
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.File
import java.io.IOException

data class FileChange(val path: String, val kind: Char) // A = new, M = modified, D = deleted, C = conflict

data class RepoInfo(
    val branch: String,
    val ahead: Int,
    val behind: Int,
    val changes: List<FileChange>,
)

/** Turns JGit progress into short text like "Receiving objects 42%". */
class UiProgress(private val onText: (String) -> Unit) : ProgressMonitor {
    private var task = ""
    private var total = 0
    private var done = 0
    private var lastPercent = -1

    override fun start(totalTasks: Int) {}
    override fun beginTask(title: String?, totalWork: Int) {
        task = title ?: ""
        total = totalWork
        done = 0
        lastPercent = -1
        onText(task)
    }
    override fun update(completed: Int) {
        done += completed
        if (total > 0) {
            val p = (done * 100L / total).toInt()
            if (p != lastPercent) {
                lastPercent = p
                onText("$task $p%")
            }
        }
    }
    override fun endTask() {}
    override fun isCancelled(): Boolean = false
}

/** All git work. Every function here is slow: call it from a background thread. */
object GitOps {
    val root: File get() = File(Environment.getExternalStorageDirectory(), "GitDesk")

    fun localRepos(): List<File> =
        root.listFiles()?.filter { File(it, ".git").isDirectory }?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    fun freeDir(name: String): File {
        root.mkdirs()
        var dir = File(root, name)
        var i = 2
        while (dir.exists()) {
            dir = File(root, "$name-$i")
            i++
        }
        return dir
    }

    private fun creds(p: Prefs) = UsernamePasswordCredentialsProvider(p.login ?: "git", p.token ?: "")

    private fun setIdentity(git: Git, p: Prefs) {
        val c = git.repository.config
        c.setString("user", null, "name", p.name ?: p.login ?: "GitDesk")
        c.setString("user", null, "email", p.email ?: "")
        c.save()
    }

    fun clone(url: String, dir: File, p: Prefs, progress: ProgressMonitor) {
        try {
            Git.cloneRepository()
                .setURI(url)
                .setDirectory(dir)
                .setCredentialsProvider(creds(p))
                .setProgressMonitor(progress)
                .call()
                .use { setIdentity(it, p) }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    fun info(dir: File): RepoInfo = Git.open(dir).use { git ->
        val repo = git.repository
        val branch = repo.branch ?: "(none)"
        val tracking = try {
            BranchTrackingStatus.of(repo, branch)
        } catch (e: Exception) {
            null
        }
        val s = git.status().call()
        val map = linkedMapOf<String, Char>()
        s.untracked.forEach { map[it] = 'A' }
        s.added.forEach { map[it] = 'A' }
        s.modified.forEach { map[it] = 'M' }
        s.changed.forEach { map[it] = 'M' }
        s.missing.forEach { map[it] = 'D' }
        s.removed.forEach { map[it] = 'D' }
        s.conflicting.forEach { map[it] = 'C' }
        RepoInfo(
            branch = branch,
            ahead = tracking?.aheadCount ?: 0,
            behind = tracking?.behindCount ?: 0,
            changes = map.map { FileChange(it.key, it.value) }.sortedBy { it.path },
        )
    }

    /** Commits only the files in [paths], like the checkboxes in GitHub Desktop. */
    fun commit(dir: File, paths: List<String>, message: String, p: Prefs) = Git.open(dir).use { git ->
        setIdentity(git, p)
        // Start from a clean index so only the chosen files go in.
        if (git.repository.resolve("HEAD") != null) git.reset().call()
        for (path in paths) {
            if (File(dir, path).exists()) {
                git.add().addFilepattern(path).call()
            } else {
                git.rm().setCached(true).addFilepattern(path).call()
            }
        }
        val name = p.name ?: p.login ?: "GitDesk"
        val email = p.email ?: ""
        git.commit()
            .setMessage(message)
            .setAuthor(name, email)
            .setCommitter(name, email)
            .call()
    }

    fun fetch(dir: File, p: Prefs, progress: ProgressMonitor): String = Git.open(dir).use { git ->
        git.fetch().setRemote("origin").setCredentialsProvider(creds(p)).setProgressMonitor(progress).call()
        "Fetched from GitHub"
    }

    fun pull(dir: File, p: Prefs, progress: ProgressMonitor): String = Git.open(dir).use { git ->
        setIdentity(git, p)
        val r = git.pull()
            .setRemote("origin")
            .setCredentialsProvider(creds(p))
            .setProgressMonitor(progress)
            .call()
        if (!r.isSuccessful) {
            val conflicts = r.mergeResult?.conflicts?.keys
            if (!conflicts.isNullOrEmpty()) {
                throw IOException("Pull found conflicts in: ${conflicts.joinToString()}. Fix those files, then commit.")
            }
            throw IOException("Pull failed: ${r.mergeResult?.mergeStatus ?: "unknown reason"}")
        }
        when (r.mergeResult?.mergeStatus?.toString()) {
            "ALREADY_UP_TO_DATE" -> "Already up to date"
            null -> "Pulled"
            else -> "Pulled new commits from GitHub"
        }
    }

    fun push(dir: File, p: Prefs, progress: ProgressMonitor): String = Git.open(dir).use { git ->
        val repo = git.repository
        val branch = repo.branch ?: throw IOException("No branch to push.")
        val results = git.push()
            .setRemote("origin")
            .add(branch)
            .setCredentialsProvider(creds(p))
            .setProgressMonitor(progress)
            .call()
        val problems = mutableListOf<String>()
        var upToDate = true
        for (r in results) for (u in r.remoteUpdates) {
            when (u.status) {
                RemoteRefUpdate.Status.OK -> upToDate = false
                RemoteRefUpdate.Status.UP_TO_DATE -> {}
                RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD,
                RemoteRefUpdate.Status.REJECTED_REMOTE_CHANGED ->
                    problems += "GitHub has newer commits. Tap Pull first, then Push."
                else -> problems += "${u.status} ${u.message ?: ""}".trim()
            }
        }
        if (problems.isNotEmpty()) throw IOException(problems.joinToString("\n"))
        // Make sure the branch tracks origin, so ahead/behind counts work.
        val c = repo.config
        if (c.getString("branch", branch, "remote") == null) {
            c.setString("branch", branch, "remote", "origin")
            c.setString("branch", branch, "merge", "refs/heads/$branch")
            c.save()
        }
        if (upToDate) "Nothing new to push" else "Pushed to GitHub"
    }
}

fun friendlyError(e: Throwable): String {
    val chain = generateSequence(e) { it.cause }.toList()
    val text = chain.mapNotNull { it.message }.joinToString(" ")
    return when {
        chain.any { it is java.net.UnknownHostException } -> "No internet connection."
        text.contains("not authorized", true) || text.contains("Authentication is required", true) ->
            "GitHub did not accept your sign-in. Sign out and sign in again."
        else -> chain.firstNotNullOfOrNull { it.message } ?: e.javaClass.simpleName
    }
}
