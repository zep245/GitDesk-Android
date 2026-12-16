package com.zep245.gitdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Clone: pick one of your GitHub repositories (or paste a URL) and a folder. */
@Composable
fun CloneDialog(prefs: Prefs, onDismiss: () -> Unit, onCloned: (File) -> Unit) {
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<RemoteRepo>?>(null) }
    var filter by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<RemoteRepo?>(null) }
    var url by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf(GitOps.root.absolutePath) }
    var progress by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            all = withContext(Dispatchers.IO) { GitHubApi.repos(prefs.token ?: "") }
        } catch (e: Exception) {
            error = friendlyError(e)
            all = emptyList()
        }
    }

    fun doClone() {
        val cloneUrl = url.trim().ifBlank { picked?.cloneUrl } ?: return
        val name = if (url.isNotBlank()) {
            url.trim().trimEnd('/').substringAfterLast('/').substringAfterLast(':').removeSuffix(".git").ifBlank { "repo" }
        } else picked?.name ?: "repo"
        progress = "Starting…"
        error = null
        scope.launch {
            try {
                val dir = withContext(Dispatchers.IO) {
                    val d = GitOps.freeDir(File(parent), name)
                    GitOps.clone(GitOps.sshToHttps(cloneUrl) ?: cloneUrl, d, prefs, UiProgress { progress = it })
                    d
                }
                onCloned(dir)
            } catch (e: Exception) {
                error = friendlyError(e)
            } finally {
                progress = null
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text("Clone a repository") },
        text = {
            Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val p = progress
                if (p != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Cloning… $p")
                } else {
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = { Text("Search your GitHub repositories") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Box(Modifier.fillMaxWidth().height(240.dp)) {
                        val list = all
                        if (list == null) {
                            CircularProgressIndicator(Modifier.align(Alignment.Center))
                        } else {
                            LazyColumn {
                                items(list.filter { it.fullName.contains(filter, ignoreCase = true) }) { r ->
                                    val on = picked == r && url.isBlank()
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface)
                                            .clickable { picked = r; url = "" }
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(r.fullName, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (r.isPrivate) Text("Private", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("…or repository URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = parent,
                            onValueChange = { parent = it },
                            label = { Text("Clone into folder") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { chooseFolder(parent)?.let { parent = it } }) { Text("Choose…") }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { doClone() },
                enabled = progress == null && (url.isNotBlank() || picked != null) && parent.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
            ) { Text("Clone") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = progress == null) { Text("Cancel") } },
    )
}

/** Add a repository that is already on this computer. */
@Composable
fun AddLocalDialog(onDismiss: () -> Unit, onAdded: (File) -> Unit) {
    var path by remember { mutableStateOf(System.getProperty("user.home")) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add local repository") },
        text = {
            Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose a folder that already has a git repository in it.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = path,
                        onValueChange = { path = it; error = null },
                        label = { Text("Folder") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { chooseFolder(path)?.let { path = it; error = null } }) { Text("Choose…") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val f = File(path.trim())
                if (GitOps.isRepo(f)) onAdded(f) else error = "This folder is not a git repository (no .git folder)."
            }) { Text("Add repository") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Branches: create, switch, merge into current, delete. */
@Composable
fun BranchDialog(
    dir: File,
    current: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onSwitch: (BranchInfo) -> Unit,
    onMerge: (BranchInfo) -> Unit,
    onDelete: (BranchInfo) -> Unit,
) {
    var list by remember { mutableStateOf<List<BranchInfo>?>(null) }
    var newBranch by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        list = try {
            withContext(Dispatchers.IO) { GitOps.branches(dir) }
        } catch (e: Exception) {
            emptyList()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Branches") },
        text = {
            Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        onClick = { onCreate(newBranch.trim()) },
                        enabled = newBranch.isNotBlank() && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    ) { Text("New branch") }
                }
                Text(
                    "A new branch starts from $current.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Filter") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Box(Modifier.fillMaxWidth().height(300.dp)) {
                    val l = list
                    if (l == null) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    } else {
                        LazyColumn {
                            items(l.filter { it.name.contains(filter, ignoreCase = true) }) { b ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(enabled = !b.isCurrent && !busy) { onSwitch(b) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (b.isCurrent) "✓" else "",
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.width(28.dp),
                                    )
                                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                        Text(b.name, fontWeight = if (b.isCurrent) FontWeight.Bold else FontWeight.Normal)
                                        Text(
                                            when {
                                                b.isCurrent -> "Current branch"
                                                b.isRemote -> "On GitHub only · click to get it"
                                                else -> "Click to switch"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (!b.isCurrent) {
                                        Box {
                                            TextButton(onClick = { menu = b.name }) { Text("⋮") }
                                            DropdownMenu(expanded = menu == b.name, onDismissRequest = { menu = null }) {
                                                DropdownMenuItem(
                                                    text = { Text("Merge into $current") },
                                                    onClick = { menu = null; onMerge(b) },
                                                )
                                                if (!b.isRemote) {
                                                    DropdownMenuItem(
                                                        text = { Text("Delete…", color = MaterialTheme.colorScheme.error) },
                                                        onClick = { menu = null; onDelete(b) },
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
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Simple yes/no question. */
@Composable
fun ConfirmDialog(title: String, text: String, action: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text(action, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onNo) { Text("Cancel") } },
    )
}
