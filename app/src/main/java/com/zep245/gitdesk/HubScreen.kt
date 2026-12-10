package com.zep245.gitdesk

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Pull requests and issues of the repository on GitHub. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubScreen(prefs: Prefs, dir: File, startNewPr: Boolean, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val token = prefs.token ?: ""
    var id by remember { mutableStateOf<RepoId?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var pulls by remember { mutableStateOf<List<PullItem>?>(null) }
    var issues by remember { mutableStateOf<List<IssueItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var form by remember { mutableIntStateOf(if (startNewPr) 1 else 0) } // 0 = lists, 1 = new PR, 2 = new issue
    var branch by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var created by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val rid = withContext(Dispatchers.IO) { repoIdFromUrl(GitOps.originUrl(dir)) }
            ?: throw IOException("This repository is not on GitHub.")
        id = rid
        branch = withContext(Dispatchers.IO) { GitOps.currentBranch(dir) }
        if (base.isBlank()) base = withContext(Dispatchers.IO) { GitHubApi.defaultBranch(token, rid) }
        pulls = withContext(Dispatchers.IO) { GitHubApi.pulls(token, rid) }
        issues = withContext(Dispatchers.IO) { GitHubApi.issues(token, rid) }
    }

    LaunchedEffect(Unit) {
        try {
            load()
        } catch (e: Exception) {
            error = friendlyError(e)
            if (pulls == null) pulls = emptyList()
            if (issues == null) issues = emptyList()
        }
    }

    fun submit() {
        val rid = id ?: return
        busy = true
        error = null
        scope.launch {
            try {
                val url = withContext(Dispatchers.IO) {
                    if (form == 1) GitHubApi.createPull(token, rid, title.trim(), body.trim(), branch, base.trim())
                    else GitHubApi.createIssue(token, rid, title.trim(), body.trim())
                }
                tab = if (form == 1) 0 else 1
                created = url
                form = 0
                title = ""
                body = ""
                load()
            } catch (e: Exception) {
                error = friendlyError(e)
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Pull requests & issues",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            id?.let { "${it.owner}/${it.name}" } ?: dir.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (form != 0) form = 0 else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    id?.let { rid -> TextButton(onClick = { uri.openUri(rid.web) }) { Text("Open ↗") } }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).imePadding().fillMaxSize()) {
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            created?.let { url ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Created!", color = MaterialTheme.colorScheme.secondary, modifier = Modifier.weight(1f))
                    TextButton(onClick = { uri.openUri(url) }) { Text("Open on GitHub") }
                }
            }

            if (form != 0) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        if (form == 1) "New pull request" else "New issue",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (form == 1) {
                        Text("From branch: $branch", style = MaterialTheme.typography.bodyLarge)
                        OutlinedTextField(
                            value = base,
                            onValueChange = { base = it.trim() },
                            label = { Text("Into branch (base)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Push your branch first. The base must be a different branch, for example main.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Description") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { form = 0 }) { Text("Cancel") }
                        Button(
                            onClick = { submit() },
                            enabled = !busy && title.isNotBlank() && id != null,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                        ) { Text(if (busy) "Creating…" else if (form == 1) "Create pull request" else "Create issue") }
                    }
                }
            } else {
                TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Pull requests (${pulls?.size ?: "…"})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Issues (${issues?.size ?: "…"})") })
                }
                Box(Modifier.weight(1f)) {
                    if (tab == 0) {
                        val l = pulls
                        when {
                            l == null -> CircularProgressIndicator(Modifier.padding(24.dp))
                            l.isEmpty() -> Text("No open pull requests.", Modifier.padding(24.dp))
                            else -> LazyColumn {
                                items(l) { pr ->
                                    Column(
                                        Modifier.fillMaxWidth().clickable { uri.openUri(pr.url) }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                    ) {
                                        Text(pr.title, fontWeight = FontWeight.Bold)
                                        Text(
                                            "#${pr.number} · ${pr.author} · ${pr.head} → ${pr.base}" +
                                                if (pr.draft) " · Draft" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    } else {
                        val l = issues
                        when {
                            l == null -> CircularProgressIndicator(Modifier.padding(24.dp))
                            l.isEmpty() -> Text("No open issues.", Modifier.padding(24.dp))
                            else -> LazyColumn {
                                items(l) { issue ->
                                    Column(
                                        Modifier.fillMaxWidth().clickable { uri.openUri(issue.url) }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                    ) {
                                        Text(issue.title, fontWeight = FontWeight.Bold)
                                        Text(
                                            "#${issue.number} · ${issue.author} · ${issue.comments} comment(s)",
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
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { form = 1; created = null },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                        modifier = Modifier.weight(1f),
                    ) { Text("New pull request") }
                    OutlinedButton(onClick = { form = 2; created = null }, modifier = Modifier.weight(1f)) {
                        Text("New issue")
                    }
                }
            }
        }
    }
}
