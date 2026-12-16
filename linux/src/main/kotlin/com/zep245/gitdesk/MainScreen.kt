package com.zep245.gitdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the right side shows. */
sealed class Pane {
    object None : Pane()
    data class FileDiff(val path: String) : Pane()
    data class Commit(val id: String) : Pane()
    data class Hub(val newPr: Boolean) : Pane()
}

/** Kept per repository, so your commit text and ticks are not lost when you switch. */
class RepoDraft {
    var summary by mutableStateOf("")
    var description by mutableStateOf("")
    var selected by mutableStateOf(setOf<String>())
    var known by mutableStateOf(setOf<String>())
    var tab by mutableIntStateOf(0)
}

@Composable
fun KindBadge(kind: Char) {
    val (label, color) = when (kind) {
        'A' -> "+" to Color(0xFF3FB950)
        'M' -> "•" to Color(0xFFD29922)
        'D' -> "−" to Color(0xFFF85149)
        else -> "!" to Color(0xFFA371F7)
    }
    Box(
        Modifier.size(20.dp).border(1.5.dp, color, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium) }
}

/** A toolbar block like GitHub Desktop: small label on top, value below. */
@Composable
fun ToolbarButton(
    label: String,
    value: String,
    width: Dp,
    enabled: Boolean = true,
    highlight: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(if (highlight) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun MainScreen(prefs: Prefs, dark: Boolean, onToggleTheme: () -> Unit, onSignOut: () -> Unit) {
    var repos by remember { mutableStateOf(GitOps.knownRepos(prefs)) }
    var current by remember {
        mutableStateOf(
            prefs.lastRepo?.let { File(it) }?.takeIf { it in repos } ?: repos.firstOrNull()
        )
    }
    val drafts = remember { mutableMapOf<String, RepoDraft>() }
    var showClone by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }

    fun open(dir: File) {
        prefs.repos = prefs.repos + dir.absolutePath
        repos = GitOps.knownRepos(prefs)
        current = dir
        prefs.lastRepo = dir.absolutePath
    }

    fun remove(dir: File) {
        prefs.repos = prefs.repos - dir.absolutePath
        repos = GitOps.knownRepos(prefs)
        current = repos.firstOrNull()
        prefs.lastRepo = current?.absolutePath
    }

    val repoSelector: @Composable () -> Unit = {
        var menu by remember { mutableStateOf(false) }
        Box {
            ToolbarButton("Current repository ▾", current?.name ?: "None", 260.dp) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                repos.forEach { r ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(r.name, fontWeight = if (r == current) FontWeight.Bold else FontWeight.Normal)
                                Text(
                                    r.parent ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = { menu = false; open(r) },
                    )
                }
                if (repos.isNotEmpty()) HorizontalDivider()
                DropdownMenuItem(text = { Text("Clone repository…") }, onClick = { menu = false; showClone = true })
                DropdownMenuItem(text = { Text("Add local repository…") }, onClick = { menu = false; showAdd = true })
                current?.let { c ->
                    DropdownMenuItem(text = { Text("Remove \"${c.name}\" from list") }, onClick = { menu = false; remove(c) })
                }
            }
        }
    }

    if (showClone) CloneDialog(prefs, onDismiss = { showClone = false }) { showClone = false; open(it) }
    if (showAdd) AddLocalDialog(onDismiss = { showAdd = false }) { showAdd = false; open(it) }

    val dir = current
    if (dir == null) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().height(60.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repoSelector()
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onToggleTheme) { Text(if (dark) "Light theme" else "Dark theme") }
                TextButton(onClick = onSignOut) { Text("Sign out") }
                Spacer(Modifier.width(8.dp))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Let's get started!", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("Signed in as @${prefs.login}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(
                        onClick = { showClone = true },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    ) { Text("Clone a repository from GitHub") }
                    OutlinedButton(onClick = { showAdd = true }) { Text("Add an existing repository from your computer") }
                }
            }
        }
    } else {
        key(dir.absolutePath) {
            RepoView(
                prefs = prefs,
                dir = dir,
                draft = drafts.getOrPut(dir.absolutePath) { RepoDraft() },
                dark = dark,
                repoSelector = repoSelector,
                onToggleTheme = onToggleTheme,
                onSignOut = onSignOut,
            )
        }
    }
}

@Composable
fun RepoView(
    prefs: Prefs,
    dir: File,
    draft: RepoDraft,
    dark: Boolean,
    repoSelector: @Composable () -> Unit,
    onToggleTheme: () -> Unit,
    onSignOut: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<RepoInfo?>(null) }
    var history by remember { mutableStateOf<List<CommitInfo>>(emptyList()) }
    var origin by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var pane by remember { mutableStateOf<Pane>(Pane.None) }
    var version by remember { mutableIntStateOf(0) }
    var toDiscard by remember { mutableStateOf<FileChange?>(null) }
    var showBranches by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<BranchInfo?>(null) }

    suspend fun reload() {
        val (i, h) = withContext(Dispatchers.IO) { GitOps.info(dir, prefs) to GitOps.history(dir) }
        origin = withContext(Dispatchers.IO) { GitOps.originUrl(dir) }
        val now = i.changes.map { it.path }.toSet()
        // Keep old choices; new changed files start ticked (like GitHub Desktop).
        draft.selected = (draft.selected intersect now) + (now - draft.known)
        draft.known = now
        if (info != i) version++
        info = i
        history = h
        val p = pane
        if (p is Pane.FileDiff && p.path !in now) pane = Pane.None
    }

    fun run(label: String, action: suspend () -> String) {
        if (busy != null) return
        busy = label
        status = null
        scope.launch {
            try {
                status = action()
                isError = false
            } catch (e: Exception) {
                status = friendlyError(e)
                isError = true
            } finally {
                busy = null
                try {
                    reload()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun fetch() = run("Fetching") {
        withContext(Dispatchers.IO) { GitOps.fetch(dir, prefs, UiProgress { busy = "Fetching: $it" }) }
    }
    fun pull() = run("Pulling") {
        withContext(Dispatchers.IO) { GitOps.pull(dir, prefs, UiProgress { busy = "Pulling: $it" }) }
    }
    fun push() = run("Pushing") {
        withContext(Dispatchers.IO) { GitOps.push(dir, prefs, UiProgress { busy = "Pushing: $it" }) }
    }

    // Look for changes every few seconds (you edit files in other apps).
    LaunchedEffect(dir) {
        while (true) {
            if (busy == null) {
                try {
                    reload()
                } catch (e: Exception) {
                    if (info == null) {
                        status = friendlyError(e)
                        isError = true
                    }
                }
            }
            delay(3000)
        }
    }

    val changes = info?.changes ?: emptyList()
    val branch = info?.branch ?: "…"
    val ahead = info?.ahead ?: 0
    val behind = info?.behind ?: 0
    val web = repoIdFromUrl(origin)?.web
    val isSsh = GitOps.sshToHttps(origin) != null

    // ---------- dialogs

    toDiscard?.let { c ->
        ConfirmDialog(
            "Discard changes?",
            "Your changes to ${c.path} will be lost. This cannot be undone.",
            "Discard",
            onYes = {
                toDiscard = null
                run("Discarding") {
                    withContext(Dispatchers.IO) { GitOps.discard(dir, c) }
                    "Discarded changes to ${c.path}"
                }
            },
            onNo = { toDiscard = null },
        )
    }
    toDelete?.let { b ->
        ConfirmDialog(
            "Delete branch ${b.name}?",
            "This deletes the branch on this computer only. Commits that are not merged or pushed will be lost.",
            "Delete",
            onYes = {
                toDelete = null
                run("Deleting branch") {
                    withContext(Dispatchers.IO) { GitOps.deleteBranch(dir, b.name) }
                    "Deleted branch ${b.name}"
                }
            },
            onNo = { toDelete = null },
        )
    }
    if (showBranches) {
        BranchDialog(
            dir = dir,
            current = branch,
            busy = busy != null,
            onDismiss = { showBranches = false },
            onCreate = { n ->
                showBranches = false
                run("Creating branch") {
                    withContext(Dispatchers.IO) { GitOps.createBranch(dir, n) }
                    "Created branch $n and switched to it. Click Push origin to publish it."
                }
            },
            onSwitch = { b ->
                showBranches = false
                run("Switching branch") {
                    withContext(Dispatchers.IO) { GitOps.switchBranch(dir, b) }
                    "Switched to ${b.name.removePrefix("origin/")}"
                }
            },
            onMerge = { b ->
                showBranches = false
                run("Merging") { withContext(Dispatchers.IO) { GitOps.mergeInto(dir, b.name, prefs) } }
            },
            onDelete = { b -> toDelete = b },
        )
    }

    Column(Modifier.fillMaxSize()) {
        // ---------- toolbar
        Row(
            Modifier.fillMaxWidth().height(60.dp).background(MaterialTheme.colorScheme.surfaceVariant),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repoSelector()
            VerticalDivider(color = MaterialTheme.colorScheme.outline)
            ToolbarButton("Current branch ▾", branch, 240.dp) { showBranches = true }
            VerticalDivider(color = MaterialTheme.colorScheme.outline)
            when {
                behind > 0 -> ToolbarButton("Pull origin", "↓ $behind new commit(s)", 220.dp, busy == null, true) { pull() }
                ahead > 0 -> ToolbarButton("Push origin", "↑ $ahead commit(s) to send", 220.dp, busy == null, true) { push() }
                else -> ToolbarButton("Fetch origin", "Check GitHub for changes", 220.dp, busy == null) { fetch() }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.weight(1f))
            Box {
                TextButton(onClick = { menuOpen = true }) { Text("⋮  More", fontWeight = FontWeight.Bold) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Fetch origin") }, onClick = { menuOpen = false; fetch() })
                    DropdownMenuItem(text = { Text("Pull origin") }, onClick = { menuOpen = false; pull() })
                    DropdownMenuItem(text = { Text("Push origin") }, onClick = { menuOpen = false; push() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Branches…") }, onClick = { menuOpen = false; showBranches = true })
                    DropdownMenuItem(
                        text = { Text("Undo last commit") },
                        enabled = ahead > 0,
                        onClick = {
                            menuOpen = false
                            run("Undoing") {
                                val (s, d) = withContext(Dispatchers.IO) { GitOps.undoLastCommit(dir) }
                                draft.summary = s
                                draft.description = d
                                draft.tab = 0
                                "Undid the last commit. Its files are back in Changes, and its message is in the commit box."
                            }
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Create pull request") }, onClick = { menuOpen = false; pane = Pane.Hub(true) })
                    DropdownMenuItem(text = { Text("Pull requests & issues") }, onClick = { menuOpen = false; pane = Pane.Hub(false) })
                    web?.let { url ->
                        DropdownMenuItem(text = { Text("Open on GitHub ↗") }, onClick = { menuOpen = false; openExternal(url) })
                    }
                    if (isSsh) {
                        DropdownMenuItem(text = { Text("Use HTTPS for origin") }, onClick = {
                            menuOpen = false
                            run("Changing origin") { withContext(Dispatchers.IO) { GitOps.useHttps(dir) } }
                        })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Show in file manager") }, onClick = { menuOpen = false; openExternal(dir.absolutePath) })
                    DropdownMenuItem(text = { Text("Open in terminal") }, onClick = { menuOpen = false; openTerminal(dir) })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(if (dark) "Light theme" else "Dark theme") }, onClick = { menuOpen = false; onToggleTheme() })
                    DropdownMenuItem(text = { Text("Sign out (@${prefs.login})") }, onClick = { menuOpen = false; onSignOut() })
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        busy?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        status?.let {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    it,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { status = null }) { Text("✕") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        }

        Row(Modifier.fillMaxSize()) {
            // ---------- left side: Changes / History
            Column(Modifier.width(360.dp).fillMaxHeight()) {
                TabRow(selectedTabIndex = draft.tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(selected = draft.tab == 0, onClick = { draft.tab = 0 }, text = { Text("Changes (${changes.size})") })
                    Tab(selected = draft.tab == 1, onClick = { draft.tab = 1 }, text = { Text("History") })
                }
                if (draft.tab == 0) {
                    LazyColumn(Modifier.weight(1f)) {
                        if (changes.isNotEmpty()) {
                            item {
                                val allPaths = changes.map { it.path }.toSet()
                                val allOn = draft.selected.containsAll(allPaths)
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = allOn,
                                        onCheckedChange = { draft.selected = if (it) allPaths else emptySet() },
                                    )
                                    Text("${changes.size} changed file(s)", fontWeight = FontWeight.Bold)
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        items(changes, key = { it.path }) { c ->
                            val on = c.path in draft.selected
                            val open = pane == Pane.FileDiff(c.path)
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (open) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable { pane = Pane.FileDiff(c.path) }
                                    .padding(start = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = on,
                                    onCheckedChange = {
                                        draft.selected = if (on) draft.selected - c.path else draft.selected + c.path
                                    },
                                )
                                Text(
                                    c.path,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(6.dp))
                                KindBadge(c.kind)
                                TextButton(onClick = { toDiscard = c }) {
                                    Text("✕", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    // Commit box (Summary + Description), like GitHub Desktop
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = draft.summary,
                            onValueChange = { draft.summary = it.replace("\n", " ") },
                            placeholder = { Text("Summary (required)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draft.description,
                            onValueChange = { draft.description = it },
                            placeholder = { Text("Description") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = busy == null && draft.summary.isNotBlank() && draft.selected.isNotEmpty(),
                            onClick = {
                                val files = draft.selected.toList()
                                val s = draft.summary.trim()
                                val d = draft.description.trim()
                                run("Committing") {
                                    withContext(Dispatchers.IO) { GitOps.commit(dir, files, s, d, prefs) }
                                    draft.summary = ""
                                    draft.description = ""
                                    "Committed ${files.size} file(s) to $branch. Click Push origin to send it to GitHub."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (draft.selected.isEmpty()) "Commit to $branch"
                                else "Commit ${draft.selected.size} file(s) to $branch"
                            )
                        }
                    }
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        if (history.isEmpty()) item { Text("No commits yet.", Modifier.padding(16.dp)) }
                        items(history) { h ->
                            val open = pane == Pane.Commit(h.fullId)
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(if (open) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable { pane = Pane.Commit(h.fullId) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text(h.summary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${h.author} · ${relativeTime(h.time)} · ${h.id}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }

            VerticalDivider(color = MaterialTheme.colorScheme.outline)

            // ---------- right side
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (val p = pane) {
                    is Pane.FileDiff -> DiffPane(dir, path = p.path, commitId = null, version = version, dark = dark)
                    is Pane.Commit -> DiffPane(dir, path = null, commitId = p.id, version = 0, dark = dark)
                    is Pane.Hub -> key(p.newPr) { HubPane(prefs, dir, startNewPr = p.newPr, onClose = { pane = Pane.None }) }
                    Pane.None -> Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        if (info != null && changes.isEmpty()) {
                            Text("No local changes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Edit files in ${dir.absolutePath} with any editor. GitDesk sees the changes by itself.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { openExternal(dir.absolutePath) }) { Text("Show in file manager") }
                                OutlinedButton(onClick = { openTerminal(dir) }) { Text("Open in terminal") }
                                web?.let { url -> OutlinedButton(onClick = { openExternal(url) }) { Text("Open on GitHub ↗") } }
                            }
                        } else {
                            Text(
                                if (draft.tab == 0) "Click a file to see what changed" else "Click a commit to see its changes",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
