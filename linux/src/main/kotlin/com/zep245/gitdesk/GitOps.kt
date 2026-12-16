package com.zep245.gitdesk

import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.api.errors.StashApplyFailureException
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.lib.AnyObjectId
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.RepositoryState
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.AbstractTreeIterator
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.filter.PathFilter
import java.io.ByteArrayOutputStream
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
    val fullId: String,
    val id: String,
    val summary: String,
    val body: String,
    val author: String,
    val time: Long, // milliseconds
)

/** One line of a diff. kind: '+' added, '-' removed, ' ' same, '@' hunk header, 'f' file name, '!' note */
data class DiffLine(val kind: Char, val text: String)

data class BranchInfo(val name: String, val isRemote: Boolean, val isCurrent: Boolean)

private const val MAX_DIFF_LINES = 4000

/** Turns "git diff" text into lines we can colour. */
private fun parseDiff(raw: String): List<DiffLine> {
    val out = mutableListOf<DiffLine>()
    var inHeader = false
    for (line in raw.lineSequence()) {
        if (out.size >= MAX_DIFF_LINES) {
            out += DiffLine('!', "… the diff is very long, the rest is hidden")
            break
        }
        when {
            line.startsWith("diff --git ") -> {
                inHeader = true
                out += DiffLine('f', line.substringAfter(" b/", line.removePrefix("diff --git ")))
            }
            line.startsWith("@@") -> {
                inHeader = false
                out += DiffLine('@', line)
            }
            line.startsWith("Binary files") -> out += DiffLine('!', "Binary file: changes can't be shown")
            inHeader -> {}
            line.startsWith("\\ No newline") -> {}
            line.startsWith("+") -> out += DiffLine('+', line.substring(1))
            line.startsWith("-") -> out += DiffLine('-', line.substring(1))
            line.startsWith(" ") -> out += DiffLine(' ', line.substring(1))
            line.isEmpty() -> {}
            else -> out += DiffLine(' ', line)
        }
    }
    return out
}

private fun toInfo(c: RevCommit): CommitInfo {
    val full = c.fullMessage.trim()
    return CommitInfo(
        fullId = c.name,
        id = c.name.take(7),
        summary = c.shortMessage,
        body = full.substringAfter("\n", "").trim(),
        author = c.authorIdent.name,
        time = c.commitTime * 1000L,
    )
}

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
    /** Default folder for new clones: ~/GitDesk */
    val root: File get() = File(System.getProperty("user.home"), "GitDesk")

    fun isRepo(dir: File): Boolean = File(dir, ".git").exists()

    /** Repositories in the list (saved in settings). On first start, picks up ~/GitDesk. */
    fun knownRepos(p: Prefs): List<File> {
        if (p.repos.isEmpty()) {
            val found = root.listFiles()?.filter { isRepo(it) }?.map { it.absolutePath } ?: emptyList()
            if (found.isNotEmpty()) p.repos = found
        }
        return p.repos.map { File(it) }.filter { isRepo(it) }.sortedBy { it.name.lowercase() }
    }

    fun freeDir(parent: File, name: String): File {
        parent.mkdirs()
        var dir = File(parent, name)
        var i = 2
        while (dir.exists()) {
            dir = File(parent, "$name-$i")
            i++
        }
        return dir
    }

    /** git@github.com:owner/repo.git -> https://github.com/owner/repo.git */
    fun sshToHttps(url: String?): String? {
        if (url == null) return null
        val m = Regex("^(?:ssh://)?git@github\\.com[:/](.+?)(?:\\.git)?/?$").find(url.trim()) ?: return null
        return "https://github.com/${m.groupValues[1]}.git"
    }

    /** Switches origin from an SSH address to HTTPS, so the token sign-in works. */
    fun useHttps(dir: File): String = Git.open(dir).use { git ->
        val c = git.repository.config
        val https = sshToHttps(c.getString("remote", "origin", "url")) ?: throw IOException("Origin is not a GitHub SSH address.")
        c.setString("remote", "origin", "url", https)
        c.save()
        "Origin now uses $https"
    }

    private fun creds(p: Prefs) = UsernamePasswordCredentialsProvider(p.login ?: "git", p.token ?: "")

    /** Name/email for commits (only if the repository has none of its own). */
    private fun prepare(git: Git, p: Prefs) {
        val c = git.repository.config
        var changed = false
        if (c.getString("user", null, "name").isNullOrBlank()) {
            c.setString("user", null, "name", p.name ?: p.login ?: "GitDesk")
            changed = true
        }
        if (c.getString("user", null, "email").isNullOrBlank()) {
            c.setString("user", null, "email", p.email ?: "")
            changed = true
        }
        if (changed) c.save()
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
        git.log().setMaxCount(max).call().map { toInfo(it) }
    }

    fun commitInfo(dir: File, fullId: String): CommitInfo = Git.open(dir).use { git ->
        RevWalk(git.repository).use { rw -> toInfo(rw.parseCommit(git.repository.resolve(fullId))) }
    }

    fun currentBranch(dir: File): String = Git.open(dir).use { it.repository.branch ?: "" }

    fun originUrl(dir: File): String? = Git.open(dir).use {
        it.repository.config.getString("remote", "origin", "url")
    }

    // ------------------------------------------------------------ diff

    /** What changed in one file, compared with the last commit. */
    fun diffWorking(dir: File, path: String): List<DiffLine> = Git.open(dir).use { git ->
        val repo = git.repository
        val out = ByteArrayOutputStream()
        repo.newObjectReader().use { reader ->
            val head = repo.resolve("HEAD^{tree}")
            val oldSide: AbstractTreeIterator =
                if (head != null) CanonicalTreeParser().also { it.reset(reader, head) } else EmptyTreeIterator()
            DiffFormatter(out).use { f ->
                f.setRepository(repo)
                f.setPathFilter(PathFilter.create(path))
                f.format(oldSide, FileTreeIterator(repo))
            }
        }
        val lines = parseDiff(out.toString("UTF-8"))
        lines.ifEmpty { listOf(DiffLine('!', "No text changes to show.")) }
    }

    /** What one commit changed, compared with its parent. */
    fun commitDiff(dir: File, fullId: String): List<DiffLine> = Git.open(dir).use { git ->
        val repo = git.repository
        RevWalk(repo).use { rw ->
            val c = rw.parseCommit(repo.resolve(fullId))
            val parentTree: AnyObjectId? = if (c.parentCount > 0) rw.parseCommit(c.getParent(0)).tree else null
            val out = ByteArrayOutputStream()
            DiffFormatter(out).use { f ->
                f.setRepository(repo)
                f.format(parentTree, c.tree as AnyObjectId)
            }
            parseDiff(out.toString("UTF-8")).ifEmpty { listOf(DiffLine('!', "This commit has no file changes.")) }
        }
    }

    // ------------------------------------------------------------ branches

    fun branches(dir: File): List<BranchInfo> = Git.open(dir).use { git ->
        val current = git.repository.branch
        val local = git.branchList().call().map { Repository.shortenRefName(it.name) }
        val remote = git.branchList().setListMode(ListBranchCommand.ListMode.REMOTE).call()
            .map { Repository.shortenRefName(it.name) }
            .filter { it.startsWith("origin/") && it != "origin/HEAD" && it.removePrefix("origin/") !in local }
        local.sorted().map { BranchInfo(it, false, it == current) } +
            remote.sorted().map { BranchInfo(it, true, false) }
    }

    fun switchBranch(dir: File, b: BranchInfo) {
        Git.open(dir).use { git ->
            try {
                if (b.isRemote) {
                    git.checkout()
                        .setCreateBranch(true)
                        .setName(b.name.removePrefix("origin/"))
                        .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                        .setStartPoint(b.name)
                        .call()
                } else {
                    git.checkout().setName(b.name).call()
                }
            } catch (e: CheckoutConflictException) {
                throw IOException(
                    "Can't switch: you have changes in ${e.conflictingPaths.joinToString()}. Commit or discard them first."
                )
            }
        }
    }

    fun createBranch(dir: File, name: String) {
        if (!Repository.isValidRefName("refs/heads/$name")) {
            throw IOException("\"$name\" is not a valid branch name. Use letters, numbers, - and /.")
        }
        Git.open(dir).use { it.checkout().setCreateBranch(true).setName(name).call() }
    }

    fun deleteBranch(dir: File, name: String) {
        Git.open(dir).use { it.branchDelete().setBranchNames(name).setForce(true).call() }
    }

    /** Merges branch [from] into the current branch. */
    fun mergeInto(dir: File, from: String, p: Prefs): String = Git.open(dir).use { git ->
        prepare(git, p)
        val repo = git.repository
        val ref = repo.findRef(from) ?: throw IOException("Branch $from not found.")
        val current = repo.branch
        val r = git.merge()
            .include(ref)
            .setCommit(true)
            .setMessage("Merge branch '$from' into $current")
            .call()
        when (r.mergeStatus) {
            MergeResult.MergeStatus.ALREADY_UP_TO_DATE -> "$current already has everything from $from"
            MergeResult.MergeStatus.FAST_FORWARD,
            MergeResult.MergeStatus.FAST_FORWARD_SQUASHED,
            MergeResult.MergeStatus.MERGED,
            MergeResult.MergeStatus.MERGED_SQUASHED ->
                "Merged $from into $current. Tap Push origin to send it to GitHub."
            MergeResult.MergeStatus.CONFLICTING ->
                "Merged with conflicts in: ${r.conflicts?.keys?.joinToString() ?: ""}. " +
                    "Fix those files (remove the <<<<<<< ======= >>>>>>> marks), then commit."
            MergeResult.MergeStatus.FAILED ->
                throw IOException(
                    "Merge stopped because of your changes in: ${r.failingPaths?.keys?.joinToString() ?: ""}. " +
                        "Commit or discard them first."
                )
            else -> "Merge result: ${r.mergeStatus}"
        }
    }

    /** Like "Undo" in GitHub Desktop: removes the last commit but keeps its changes. Returns summary + description. */
    fun undoLastCommit(dir: File): Pair<String, String> = Git.open(dir).use { git ->
        val repo = git.repository
        RevWalk(repo).use { rw ->
            val headId = repo.resolve("HEAD") ?: throw IOException("No commits yet.")
            val head = rw.parseCommit(headId)
            if (head.parentCount == 0) throw IOException("This is the first commit, so it can't be undone here.")
            if (head.parentCount > 1) throw IOException("The last commit is a merge, so it can't be undone here.")
            git.reset().setMode(ResetCommand.ResetType.SOFT).setRef("HEAD~1").call()
            val info = toInfo(head)
            info.summary to info.body
        }
    }

    /** Commits only the files in [paths], like the checkboxes in GitHub Desktop. */
    fun commit(dir: File, paths: List<String>, summary: String, description: String, p: Prefs) =
        Git.open(dir).use { git ->
            prepare(git, p)
            // Start from a clean index so only the chosen files go in.
            // (Not while finishing a merge: that would forget the merge.)
            val state = git.repository.repositoryState
            val merging = state == RepositoryState.MERGING || state == RepositoryState.MERGING_RESOLVED
            if (git.repository.resolve("HEAD") != null && !merging) git.reset().call()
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
        text.contains("git@github.com", true) || text.contains("ssh://", true) ->
            "This repository uses an SSH address. GitDesk signs in over HTTPS: open ⋮ (top right) → \"Use HTTPS for origin\", then try again."
        text.contains("workflow` scope", true) || text.contains("workflow' scope", true) ||
            text.contains("workflow scope", true) ->
            "This commit changes a GitHub Actions workflow file, and your sign-in has no \"workflow\" permission. " +
                "Tap Sign out on the home screen, then sign in again."
        text.contains("not authorized", true) || text.contains("Authentication is required", true) ->
            "GitHub did not accept your sign-in. Sign out and sign in again."
        else -> chain.firstNotNullOfOrNull { it.message } ?: e.javaClass.simpleName
    }
}
