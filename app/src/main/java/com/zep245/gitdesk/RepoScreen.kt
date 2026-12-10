package com.zep245.gitdesk

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Kept while you look at a diff or PRs, so your commit text and ticks are not lost. */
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoScreen(
    prefs: Prefs,
    dir: File,
    draft: RepoDraft,
    onBack: () -> Unit,
    onDiff: (String) -> Unit,
    onCommit: (String) -> Unit,
    onHub: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var info by remember { mutableStateOf<RepoInfo?>(null) }
    var history by remember { mutableStateOf<List<CommitInfo>>(emptyList()) }
    var web by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var toDiscard by remember { mutableStateOf<FileChange?>(null) }
    var showBranches by remember { mutableStateOf(false) }
    var branchList by remember { mutableStateOf<List<BranchInfo>>(emptyList()) }
    var newBranch by remember { mutableStateOf("") }
    var branchMenu by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        val (i, h) = withContext(Dispatchers.IO) { GitOps.info(dir, prefs) to GitOps.history(dir) }
        web = withContext(Dispatchers.IO) { repoIdFromUrl(GitOps.originUrl(dir))?.web }
        val now = i.changes.map { it.path }.toSet()
        // Keep old choices; new changed files start ticked (like GitHub Desktop).
        draft.selected = (draft.selected intersect now) + (now - draft.known)
        draft.known = now
        info = i
        history = h
    }

    fun reloadSafe() {
        scope.launch {
            try {
                reload()
            } catch (e: Exception) {
                status = friendlyError(e)
                isError = true
            }
        }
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
    fun undo() = run("Undoing") {
        val (s, d) = withContext(Dispatchers.IO) { GitOps.undoLastCommit(dir) }
        draft.summary = s
        draft.description = d
        draft.tab = 0
        "Undid the last commit. Its files are back in Changes, and its message is in the commit box."
    }
    fun openBranches() {
        showBranches = true
        scope.launch {
            try {
                branchList = withContext(Dispatchers.IO) { GitOps.branches(dir) }
            } catch (e: Exception) {
                status = friendlyError(e)
                isError = true
            }
        }
    }

    LifecycleResumeEffect(dir) {
        reloadSafe()
        onPauseOrDispose { }
    }

    val changes = info?.changes ?: emptyList()
    val branch = info?.branch ?: "…"
    val ahead = info?.ahead ?: 0
    val behind = info?.behind ?: 0

    // ---------- dialogs

    toDiscard?.let { c ->
        AlertDialog(
            onDismissRequest = { toDiscard = null },
            title = { Text("Discard changes?") },
            text = { Text("Your changes to ${c.path} will be lost. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    toDiscard = null
                    run("Discarding") {
                        withContext(Dispatchers.IO) { GitOps.discard(dir, c) }
                        "Discarded changes to ${c.path}"
                    }
                }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toDiscard = null }) { Text("Cancel") } },
        )
    }

    toDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete branch $name?") },
            text = { Text("This deletes the branch on your phone only. Commits that are not merged or pushed will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    run("Deleting branch") {
                        withContext(Dispatchers.IO) { GitOps.deleteBranch(dir, name) }
                        "Deleted branch $name"
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }

    if (showBranches) {
        ModalBottomSheet(onDismissRequest = { showBranches = false }) {
            Column(
                Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Branches", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newBranch,
                        onValueChange = { newBranch = it.replace(" ", "-") },
                        placeholder = { Text("new-branch-name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = newBranch.isNotBlank() && busy == null,
                        onClick = {
                            val n = newBranch.trim()
                            showBranches = false
                            newBranch = ""
                            run("Creating branch") {
                                withContext(Dispatchers.IO) { GitOps.createBranch(dir, n) }
                                "Created branch $n and switched to it. Tap Push origin to publish it."
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    ) { Text("Create") }
                }
                Text(
                    "A new branch starts from $branch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(branchList) { b ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !b.isCurrent && busy == null) {
                                    showBranches = false
                                    run("Switching branch") {
                                        withContext(Dispatchers.IO) { GitOps.switchBranch(dir, b) }
                                        "Switched to ${b.name.removePrefix("origin/")}"
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (b.isCurrent) "✓" else "",
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(28.dp),
                            )
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                Text(b.name, fontWeight = if (b.isCurrent) FontWeight.Bold else FontWeight.Normal)
                                Text(
                                    when {
                                        b.isCurrent -> "Current branch"
                                        b.isRemote -> "On GitHub only · tap to get it"
                                        else -> "Tap to switch"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!b.isCurrent) {
                                Box {
                                    IconButton(onClick = { branchMenu = b.name }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "Branch options")
                                    }
                                    DropdownMenu(expanded = branchMenu == b.name, onDismissRequest = { branchMenu = null }) {
                                        DropdownMenuItem(
                                            text = { Text("Merge into $branch") },
                                            onClick = {
                                                branchMenu = null
                                                showBranches = false
                                                run("Merging") {
                                                    withContext(Dispatchers.IO) { GitOps.mergeInto(dir, b.name, prefs) }
                                                }
                                            },
                                        )
                                        if (!b.isRemote) {
                                            DropdownMenuItem(
                                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                                onClick = {
                                                    branchMenu = null
                                                    toDelete = b.name
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }

    // ---------- screen

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Current repository",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(dir.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { reloadSafe() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Fetch origin") }, onClick = { menuOpen = false; fetch() })
                            DropdownMenuItem(text = { Text("Pull origin") }, onClick = { menuOpen = false; pull() })
                            DropdownMenuItem(text = { Text("Push origin") }, onClick = { menuOpen = false; push() })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Branches…") }, onClick = { menuOpen = false; openBranches() })
                            DropdownMenuItem(
                                text = { Text("Undo last commit") },
                                enabled = ahead > 0,
                                onClick = { menuOpen = false; undo() },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Create pull request") }, onClick = { menuOpen = false; onHub(true) })
                            DropdownMenuItem(text = { Text("Pull requests & issues") }, onClick = { menuOpen = false; onHub(false) })
                            web?.let { url ->
                                DropdownMenuItem(text = { Text("Open on GitHub ↗") }, onClick = { menuOpen = false; uri.openUri(url) })
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).imePadding().fillMaxSize()) {
            // Toolbar like GitHub Desktop: current branch (tap to change) + one sync button
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).clickable { openBranches() }) {
                    Text(
                        "Current branch ▾",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("⎇ $branch", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val (label, action) = when {
                    behind > 0 -> "Pull origin ↓$behind" to { pull() }
                    ahead > 0 -> "Push origin ↑$ahead" to { push() }
                    else -> "Fetch origin" to { fetch() }
                }
                Button(
                    onClick = action,
                    enabled = busy == null,
                    shape = RoundedCornerShape(6.dp),
                ) { Text(label) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
            status?.let {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        it,
                        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { status = null }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Hide message", modifier = Modifier.size(16.dp))
                    }
                }
            }

            TabRow(selectedTabIndex = draft.tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(selected = draft.tab == 0, onClick = { draft.tab = 0 }, text = { Text("Changes (${changes.size})") })
                Tab(selected = draft.tab == 1, onClick = { draft.tab = 1 }, text = { Text("History") })
            }

            if (draft.tab == 0) {
                if (info != null && changes.isEmpty()) {
                    Column(Modifier.weight(1f).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No local changes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Edit the files in ${dir.absolutePath} with any app, then come back here.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        if (changes.isNotEmpty()) {
                            item {
                                val allPaths = changes.map { it.path }.toSet()
                                val allOn = draft.selected.containsAll(allPaths)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { draft.selected = if (allOn) emptySet() else allPaths }
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = allOn,
                                        onCheckedChange = { draft.selected = if (it) allPaths else emptySet() },
                                    )
                                    Column {
                                        Text("${changes.size} changed file(s)", fontWeight = FontWeight.Bold)
                                        Text(
                                            "Tap a file to see what changed",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        items(changes, key = { it.path }) { c ->
                            val on = c.path in draft.selected
                            Row(
                                Modifier.fillMaxWidth().clickable { onDiff(c.path) }.padding(start = 8.dp),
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
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                KindBadge(c.kind)
                                IconButton(onClick = { toDiscard = c }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Discard changes",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Commit box (Summary + Description), like GitHub Desktop
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(12.dp),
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
                        minLines = 2,
                        maxLines = 5,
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
                                "Committed ${files.size} file(s) to $branch. Tap Push origin to send it to GitHub."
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
                if (history.isEmpty()) {
                    Text("No commits yet.", Modifier.padding(24.dp))
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(history) { h ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onCommit(h.fullId) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text(h.summary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${h.author} · ${DateUtils.getRelativeTimeSpanString(h.time)} · ${h.id}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
    }
}
