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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    data class FileDiff(val dir: File, val path: String) : Screen()
    data class Commit(val dir: File, val id: String) : Screen()
    data class Hub(val dir: File, val newPr: Boolean) : Screen()
}

// GitHub-style colors
private val GhDark = darkColorScheme(
    primary = Color(0xFF2F81F7), onPrimary = Color.White,
    secondary = Color(0xFF238636), onSecondary = Color.White,
    background = Color(0xFF0D1117), onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF0D1117), onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF161B22), onSurfaceVariant = Color(0xFF8D96A0),
    surfaceContainerLowest = Color(0xFF0D1117), surfaceContainerLow = Color(0xFF161B22),
    surfaceContainer = Color(0xFF161B22), surfaceContainerHigh = Color(0xFF1C2128),
    surfaceContainerHighest = Color(0xFF21262D),
    outline = Color(0xFF30363D), outlineVariant = Color(0xFF30363D),
    error = Color(0xFFF85149), onError = Color.White,
)
private val GhLight = lightColorScheme(
    primary = Color(0xFF0969DA), onPrimary = Color.White,
    secondary = Color(0xFF1F883D), onSecondary = Color.White,
    background = Color.White, onBackground = Color(0xFF1F2328),
    surface = Color.White, onSurface = Color(0xFF1F2328),
    surfaceVariant = Color(0xFFF6F8FA), onSurfaceVariant = Color(0xFF59636E),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F8FA),
    surfaceContainer = Color(0xFFF6F8FA), surfaceContainerHigh = Color(0xFFEFF2F5),
    surfaceContainerHighest = Color(0xFFEAEEF2),
    outline = Color(0xFFD0D7DE), outlineVariant = Color(0xFFD0D7DE),
    error = Color(0xFFCF222E), onError = Color.White,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // JGit looks for ~/.gitconfig; give it a real home folder on Android.
        System.setProperty("user.home", filesDir.absolutePath)
        val prefs = Prefs(this)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) GhDark else GhLight) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App(prefs) }
            }
        }
    }
}

@Composable
fun App(prefs: Prefs) {
    var screen by remember { mutableStateOf<Screen>(if (prefs.token == null) Screen.Login else Screen.Home) }
    // One draft per repository: commit text and ticks survive opening a diff.
    val drafts = remember { mutableMapOf<String, RepoDraft>() }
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
            RepoScreen(
                prefs,
                s.dir,
                draft = drafts.getOrPut(s.dir.absolutePath) { RepoDraft() },
                onBack = { screen = Screen.Home },
                onDiff = { screen = Screen.FileDiff(s.dir, it) },
                onCommit = { screen = Screen.Commit(s.dir, it) },
                onHub = { screen = Screen.Hub(s.dir, it) },
            )
        }
        is Screen.FileDiff -> {
            BackHandler { screen = Screen.Repo(s.dir) }
            DiffScreen(s.dir, path = s.path, commitId = null, onBack = { screen = Screen.Repo(s.dir) })
        }
        is Screen.Commit -> {
            BackHandler { screen = Screen.Repo(s.dir) }
            DiffScreen(s.dir, path = null, commitId = s.id, onBack = { screen = Screen.Repo(s.dir) })
        }
        is Screen.Hub -> {
            BackHandler { screen = Screen.Repo(s.dir) }
            HubScreen(prefs, s.dir, startNewPr = s.newPr, onBack = { screen = Screen.Repo(s.dir) })
        }
    }
}

@Composable
fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

// ---------------------------------------------------------------- Login

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(prefs: Prefs, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    var token by remember { mutableStateOf("") }
    var clientId by remember { mutableStateOf(prefs.clientId) }
    var showOAuth by remember { mutableStateOf(prefs.clientId.isNotBlank()) }
    var code by remember { mutableStateOf<DeviceCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    suspend fun finish(t: String) {
        val u = withContext(Dispatchers.IO) { GitHubApi.user(t) }
        prefs.token = t
        prefs.login = u.login
        prefs.name = u.name
        prefs.email = u.email
        onDone()
    }

    fun tokenSignIn() {
        error = null
        busy = true
        scope.launch {
            try {
                finish(token.trim())
            } catch (e: Exception) {
                error = "That token did not work. Check that you copied all of it. (${friendlyError(e)})"
            } finally {
                busy = false
            }
        }
    }

    fun browserSignIn() {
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
                            finish(r.token)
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

    Scaffold(topBar = { TopAppBar(title = { Text("GitDesk", fontWeight = FontWeight.Bold) }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Sign in to GitHub", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val c = code
            if (c != null) {
                SectionCard {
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
            } else {

            // Option 1: token (no OAuth App needed)
            SectionCard {
                Text("Sign in with a token", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Easiest way, no OAuth App needed.\n" +
                        "1. Tap \"Create token on GitHub\". The right boxes are already ticked.\n" +
                        "2. Choose an expiration, scroll down, tap \"Generate token\".\n" +
                        "3. Copy the token (starts with ghp_) and paste it here.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = {
                        uriHandler.openUri(
                            "https://github.com/settings/tokens/new?description=GitDesk&scopes=repo,workflow,read:user"
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Create token on GitHub") }
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim() },
                    label = { Text("Token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { tokenSignIn() },
                    enabled = token.isNotBlank() && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "Please wait…" else "Sign in") }
            }

            // Option 2: browser sign-in with your own OAuth App
            SectionCard {
                Row(
                    Modifier.fillMaxWidth().clickable { showOAuth = !showOAuth },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Sign in with browser (OAuth App)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(if (showOAuth) "▲" else "▼")
                }
                if (showOAuth) {
                    Text(
                        "Needs your own OAuth App (Settings → Developer settings → OAuth Apps), " +
                            "with \"Enable Device Flow\" ticked.",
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
                        onClick = { browserSignIn() },
                        enabled = clientId.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Sign in with GitHub") }
                }
            }
            }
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
                title = {
                    Column {
                        Text("GitDesk", fontWeight = FontWeight.Bold)
                        Text(
                            "@${prefs.login}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = { TextButton(onClick = onSignOut) { Text("Sign out") } },
            )
        },
        floatingActionButton = {
            if (hasAccess) {
                ExtendedFloatingActionButton(
                    onClick = onClone,
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Clone repository") },
                )
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!hasAccess) {
                item {
                    SectionCard {
                        Text("Allow file access", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "GitDesk keeps your repositories in a GitDesk folder on your phone, " +
                                "so you can edit the files with any app. Android needs your OK for this."
                        )
                        Button(onClick = { requestStorage(ctx, launcher) }) { Text("Allow") }
                    }
                }
            } else {
                item {
                    Text("Your repositories", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        GitOps.root.absolutePath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (repos.isEmpty()) {
                    item { Text("No repositories yet. Tap \"Clone repository\" to get one from GitHub.") }
                }
                items(repos) { dir ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            .clickable { onOpen(dir) }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("▣", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(dir.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item { Spacer(Modifier.height(80.dp)) }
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
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Search your GitHub repositories") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable { doClone(r.cloneUrl, r.name) },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        }
                        item {
                            Spacer(Modifier.height(16.dp))
                            Text("Or clone by URL", style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(
                                value = url,
                                onValueChange = { url = it },
                                label = { Text("https://github.com/owner/repo.git") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                enabled = url.isNotBlank(),
                                onClick = {
                                    val u = url.trim()
                                    val name = u.trimEnd('/').substringAfterLast('/').removeSuffix(".git")
                                        .ifBlank { "repo" }
                                    doClone(u, name)
                                },
                            ) { Text("Clone URL") }
                            Spacer(Modifier.height(24.dp))
                        }
                    }
                }
            }
        }
    }
}
