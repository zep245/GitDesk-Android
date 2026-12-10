package com.zep245.gitdesk

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed class Screen {
    object Login : Screen()
    object Home : Screen()
    object Clone : Screen()
    data class Repo(val dir: File) : Screen()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // JGit looks for ~/.gitconfig; give it a real home folder on Android.
        System.setProperty("user.home", filesDir.absolutePath)
        val prefs = Prefs(this)
        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { App(prefs) }
            }
        }
    }
}

@Composable
fun App(prefs: Prefs) {
    var screen by remember { mutableStateOf<Screen>(if (prefs.token == null) Screen.Login else Screen.Home) }
    when (val s = screen) {
        Screen.Login -> LoginScreen(prefs) { screen = Screen.Home }
        Screen.Home -> HomeScreen(
            prefs,
            onSignOut = { prefs.signOut(); screen = Screen.Login },
            onClone = { screen = Screen.Clone },
            onOpen = { screen = Screen.Repo(it) },
        )
        Screen.Clone -> {
            BackHandler { screen = Screen.Home }
            CloneScreen(prefs, onBack = { screen = Screen.Home }, onCloned = { screen = Screen.Repo(it) })
        }
        is Screen.Repo -> {
            BackHandler { screen = Screen.Home }
            RepoScreen(prefs, s.dir, onBack = { screen = Screen.Home })
        }
    }
}

// ---------------------------------------------------------------- Login

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(prefs: Prefs, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    var clientId by remember { mutableStateOf(prefs.clientId) }
    var code by remember { mutableStateOf<DeviceCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun signIn() {
        prefs.clientId = clientId
        error = null
        busy = true
        job = scope.launch {
            try {
                val dc = withContext(Dispatchers.IO) { GitHubApi.startDeviceFlow(clientId) }
                code = dc
                var interval = dc.interval.toLong()
                val deadline = System.currentTimeMillis() + dc.expiresIn * 1000L
                while (System.currentTimeMillis() < deadline) {
                    delay(interval * 1000)
                    when (val r = withContext(Dispatchers.IO) { GitHubApi.pollToken(clientId, dc.deviceCode) }) {
                        is PollResult.Token -> {
                            val u = withContext(Dispatchers.IO) { GitHubApi.user(r.token) }
                            prefs.token = r.token
                            prefs.login = u.login
                            prefs.name = u.name
                            prefs.email = u.email
                            onDone()
                            return@launch
                        }
                        PollResult.Pending -> {}
                        PollResult.SlowDown -> interval += 5
                    }
                }
                throw IOException("The code expired. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendlyError(e)
                code = null
            } finally {
                busy = false
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("GitDesk") }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Sign in to GitHub", style = MaterialTheme.typography.headlineSmall)
            val c = code
            if (c == null) {
                Text(
                    "First time only:\n" +
                        "1. On GitHub, open Settings → Developer settings → OAuth Apps → New OAuth App.\n" +
                        "2. Any name and URL is fine (for example https://github.com).\n" +
                        "3. After you create it, tick \"Enable Device Flow\" and save.\n" +
                        "4. Copy the Client ID and paste it below.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it.trim() },
                    label = { Text("OAuth App Client ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { signIn() },
                    enabled = clientId.isNotBlank() && !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "Please wait…" else "Sign in with GitHub") }
            } else {
                Text("1. Copy this code:")
                Text(
                    c.userCode,
                    style = MaterialTheme.typography.displaySmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(c.userCode))
                        uriHandler.openUri(c.verificationUri)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Copy code and open GitHub") }
                Text("2. Paste the code on GitHub and tap Authorize.\n3. Come back here. This page moves on by itself.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Waiting for GitHub…")
                }
                TextButton(onClick = { job?.cancel(); code = null; busy = false }) { Text("Cancel") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

// ---------------------------------------------------------------- Home

fun hasStorageAccess(ctx: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED

fun requestStorage(ctx: Context, launcher: ManagedActivityResultLauncher<String, Boolean>) {
    if (Build.VERSION.SDK_INT >= 30) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
            )
        } catch (e: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    } else {
        launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(prefs: Prefs, onSignOut: () -> Unit, onClone: () -> Unit, onOpen: (File) -> Unit) {
    val ctx = LocalContext.current
    var hasAccess by remember { mutableStateOf(hasStorageAccess(ctx)) }
    var repos by remember { mutableStateOf(listOf<File>()) }
    fun refresh() {
        hasAccess = hasStorageAccess(ctx)
        repos = if (hasAccess) GitOps.localRepos() else emptyList()
    }
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("GitDesk") },
                actions = { TextButton(onClick = onSignOut) { Text("Sign out") } },
            )
        },
        floatingActionButton = {
            if (hasAccess) {
                ExtendedFloatingActionButton(
                    onClick = onClone,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Clone") },
                )
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text("Signed in as ${prefs.login}", style = MaterialTheme.typography.bodyMedium) }
            if (!hasAccess) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Allow file access", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "GitDesk keeps your repositories in a GitDesk folder on your phone, " +
                                    "so you can edit the files with any app. Android needs your OK for this."
                            )
                            Button(onClick = { requestStorage(ctx, launcher) }) { Text("Allow") }
                        }
                    }
                }
            } else {
                item {
                    Text("Your repositories", style = MaterialTheme.typography.titleMedium)
                    Text("Folder: ${GitOps.root.absolutePath}", style = MaterialTheme.typography.bodySmall)
                }
                if (repos.isEmpty()) {
                    item { Text("No repositories yet. Tap Clone to get one from GitHub.") }
                }
                items(repos) { dir ->
                    Card(onClick = { onOpen(dir) }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            dir.name,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
    }
}

// ---------------------------------------------------------------- Clone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloneScreen(prefs: Prefs, onBack: () -> Unit, onCloned: (File) -> Unit) {
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<RemoteRepo>?>(null) }
    var filter by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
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

    fun doClone(cloneUrl: String, name: String) {
        progress = "Starting…"
        error = null
        scope.launch {
            try {
                val dir = withContext(Dispatchers.IO) {
                    val d = GitOps.freeDir(name)
                    GitOps.clone(cloneUrl, d, prefs, UiProgress { progress = it })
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Clone a repository") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val p = progress
            if (p != null) {
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Cloning… $p")
            } else {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Repository URL (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = url.isNotBlank(),
                    onClick = {
                        val u = url.trim()
                        val name = u.trimEnd('/').substringAfterLast('/').removeSuffix(".git").ifBlank { "repo" }
                        doClone(u, name)
                    },
                ) { Text("Clone URL") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Search your GitHub repositories") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val list = all
                if (list == null) {
                    CircularProgressIndicator()
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        items(list.filter { it.fullName.contains(filter, ignoreCase = true) }) { r ->
                            ListItem(
                                headlineContent = { Text(r.fullName) },
                                supportingContent = if (r.description.isNotBlank()) {
                                    { Text(r.description, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                } else null,
                                trailingContent = if (r.isPrivate) {
                                    { Text("Private", style = MaterialTheme.typography.labelSmall) }
                                } else null,
                                modifier = Modifier.clickable { doClone(r.cloneUrl, r.name) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Repository

@Composable
fun KindBadge(kind: Char) {
    val (label, color) = when (kind) {
        'A' -> "+" to Color(0xFF2DA44E)
        'M' -> "•" to Color(0xFFBF8700)
        'D' -> "−" to Color(0xFFCF222E)
        else -> "!" to Color(0xFF8250DF)
    }
    Box(
        Modifier.size(22.dp).border(1.5.dp, color, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = color, fontWeight = FontWeight.Bold) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoScreen(prefs: Prefs, dir: File, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<RepoInfo?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    suspend fun reload() {
        val i = withContext(Dispatchers.IO) { GitOps.info(dir) }
        val now = i.changes.map { it.path }.toSet()
        val before = info?.changes?.map { it.path }?.toSet() ?: emptySet()
        // Keep old choices; new changed files start ticked (like GitHub Desktop).
        selected = (selected intersect now) + (now - before)
        info = i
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

    LifecycleResumeEffect(dir) {
        reloadSafe()
        onPauseOrDispose { }
    }

    val changes = info?.changes ?: emptyList()
    val branch = info?.branch ?: "…"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(dir.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Branch: $branch", style = MaterialTheme.typography.bodySmall)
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
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).imePadding().fillMaxSize()) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val ahead = info?.ahead ?: 0
                val behind = info?.behind ?: 0
                OutlinedButton(enabled = busy == null, onClick = {
                    run("Fetching") {
                        withContext(Dispatchers.IO) { GitOps.fetch(dir, prefs, UiProgress { busy = "Fetching: $it" }) }
                    }
                }) { Text("Fetch") }
                OutlinedButton(enabled = busy == null, onClick = {
                    run("Pulling") {
                        withContext(Dispatchers.IO) { GitOps.pull(dir, prefs, UiProgress { busy = "Pulling: $it" }) }
                    }
                }) { Text(if (behind > 0) "Pull ↓$behind" else "Pull") }
                Button(enabled = busy == null, onClick = {
                    run("Pushing") {
                        withContext(Dispatchers.IO) { GitOps.push(dir, prefs, UiProgress { busy = "Pushing: $it" }) }
                    }
                }) { Text(if (ahead > 0) "Push ↑$ahead" else "Push") }
            }

            busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            status?.let {
                Text(
                    it,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            Text(
                "Changes (${changes.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (info != null && changes.isEmpty()) {
                Text(
                    "No changes. Edit the files in ${dir.absolutePath} with any app, then come back here.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            LazyColumn(Modifier.weight(1f)) {
                if (changes.isNotEmpty()) {
                    item {
                        val allPaths = changes.map { it.path }.toSet()
                        val allOn = selected.containsAll(allPaths)
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { selected = if (allOn) emptySet() else allPaths }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = allOn, onCheckedChange = { selected = if (it) allPaths else emptySet() })
                            Text("Select all", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                items(changes, key = { it.path }) { c ->
                    val on = c.path in selected
                    fun toggle() {
                        selected = if (on) selected - c.path else selected + c.path
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { toggle() }.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = { toggle() })
                        KindBadge(c.kind)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            c.path,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            HorizontalDivider()
            Column(Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    label = { Text("Summary (required)") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = busy == null && message.isNotBlank() && selected.isNotEmpty(),
                    onClick = {
                        val files = selected.toList()
                        val msg = message.trim()
                        run("Committing") {
                            withContext(Dispatchers.IO) { GitOps.commit(dir, files, msg, prefs) }
                            message = ""
                            "Committed ${files.size} file(s) to $branch. Tap Push to send to GitHub."
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Commit to $branch") }
            }
        }
    }
}
