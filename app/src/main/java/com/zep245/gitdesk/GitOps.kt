package com.zep245.gitdesk

import android.os.Environment
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.api.errors.StashApplyFailureException
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.revwalk.RevCommit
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

data class CommitInfo(
    val id: String,
    val summary: String,
    val body: String,
    val author: String,
    val time: Long, // milliseconds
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

    /**
     * Name/email for commits, and core.filemode=false.
     * Phone storage has no "executable" flag, so without this every script
     * file looks "modified" and pull can refuse to run.
     */
    private fun prepare(git: Git, p: Prefs) {
        val c = git.repository.config
        c.setString("user", null, "name", p.name ?: p.login ?: "GitDesk")
        c.setString("user", null, "email", p.email ?: "")
        c.setBoolean("core", null, "filemode", false)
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
                .use { prepare(it, p) }
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    fun info(dir: File, p: Prefs): RepoInfo = Git.open(dir).use { git ->
        prepare(git, p)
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

    fun history(dir: File, max: Int = 100): List<CommitInfo> = Git.open(dir).use { git ->
        if (git.repository.resolve("HEAD") == null) return@use emptyList()
        git.log().setMaxCount(max).call().map { c: RevCommit ->
            val full = c.fullMessage.trim()
            CommitInfo(
                id = c.name.take(7),
                summary = c.shortMessage,
                body = full.substringAfter("\n", "").trim(),
                author = c.authorIdent.name,
                time = c.commitTime * 1000L,
            )
        }
    }

    /** Commits only the files in [paths], like the checkboxes in GitHub Desktop. */
    fun commit(dir: File, paths: List<String>, summary: String, description: String, p: Prefs) =
        Git.open(dir).use { git ->
            prepare(git, p)
            // Start from a clean index so only the chosen files go in.
            if (git.repository.resolve("HEAD") != null) git.reset().call()
            for (path in paths) {
                if (File(dir, path).exists()) {
                    git.add().addFilepattern(path).call()
                } else {
                    git.rm().setCached(true).addFilepattern(path).call()
                }
            }
            val message = if (description.isBlank()) summary else "$summary\n\n${description.trim()}"
            val name = p.name ?: p.login ?: "GitDesk"
            val email = p.email ?: ""
            git.commit()
                .setMessage(message)
                .setAuthor(name, email)
                .setCommitter(name, email)
                .call()
        }

    /** Throws away local changes to one file (like "Discard changes" in GitHub Desktop). */
    fun discard(dir: File, change: FileChange) = Git.open(dir).use { git ->
        val hasHead = git.repository.resolve("HEAD") != null
        when (change.kind) {
            'A' -> {
                if (hasHead) git.reset().addPath(change.path).call()
                File(dir, change.path).delete()
            }
            else -> {
                if (hasHead) {
                    git.reset().addPath(change.path).call()
                    git.checkout().addPath(change.path).call()
                }
            }
        }
    }

    fun fetch(dir: File, p: Prefs, progress: ProgressMonitor): String = Git.open(dir).use { git ->
        git.fetch().setRemote("origin").setCredentialsProvider(creds(p)).setProgressMonitor(progress).call()
        "Fetched from GitHub"
    }

    /**
     * Pull that also works when you have uncommitted changes:
     * 1. put your changes aside (stash), 2. pull, 3. put your changes back.
     */
    fun pull(dir: File, p: Prefs, progress: ProgressMonitor): String = Git.open(dir).use { git ->
        prepare(git, p)
        val dirty = !git.status().call().isClean
        val stash = if (dirty) {
            git.stashCreate().setIncludeUntracked(true).setWorkingDirectoryMessage("GitDesk: before pull").call()
        } else null

        val pullMessage = try {
            val r = git.pull()
                .setRemote("origin")
                .setRebase(false)
                .setCredentialsProvider(creds(p))
                .setProgressMonitor(progress)
                .call()
            val m = r.mergeResult
            when {
                !r.isSuccessful && m?.mergeStatus == MergeResult.MergeStatus.CONFLICTING ->
                    "Pulled, but these files have conflicts: ${m.conflicts?.keys?.joinToString() ?: ""}. " +
                        "Open them, keep the right lines, remove the <<<<<<< ======= >>>>>>> marks, then commit."
                !r.isSuccessful && m?.mergeStatus == MergeResult.MergeStatus.FAILED ->
                    throw IOException("Pull stopped because of these files: ${m.failingPaths?.keys?.joinToString() ?: "unknown"}.")
                !r.isSuccessful ->
                    throw IOException("Pull failed: ${m?.mergeStatus ?: "unknown reason"}")
                m?.mergeStatus == MergeResult.MergeStatus.ALREADY_UP_TO_DATE -> "Already up to date"
                else -> "Pulled new commits from GitHub"
            }
        } catch (e: Exception) {
            // Pull failed: give the user's changes back before reporting the error.
            if (stash != null) {
                try {
                    git.stashApply().setStashRef(stash.name).call()
                    git.stashDrop().call()
                } catch (_: Exception) {
                }
            }
            if (e is CheckoutConflictException) {
                throw IOException("Pull stopped: your changes to ${e.conflictingPaths.joinToString()} would be overwritten.")
            }
            throw e
        }

        if (stash != null) {
            try {
                git.stashApply().setStashRef(stash.name).call()
                git.stashDrop().call()
            } catch (e: StashApplyFailureException) {
                return@use "Pulled. Your own changes and GitHub's changes touch the same lines. " +
                    "Files marked ! have conflicts: fix them, then commit. (A backup of your changes is kept in git stash.)"
            }
        }
        pullMessage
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
                else -> problems += (u.message ?: u.status.toString())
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
        text.contains("workflow` scope", true) || text.contains("workflow' scope", true) ||
            text.contains("workflow scope", true) ->
            "This commit changes a GitHub Actions workflow file, and your sign-in has no \"workflow\" permission. " +
                "Tap Sign out on the home screen, then sign in again."
        text.contains("not authorized", true) || text.contains("Authentication is required", true) ->
            "GitHub did not accept your sign-in. Sign out and sign in again."
        else -> chain.firstNotNullOfOrNull { it.message } ?: e.javaClass.simpleName
    }
}
