package com.zep245.gitdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun LoginScreen(prefs: Prefs, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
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

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Welcome to GitDesk", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Sign in to GitHub to start.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Button(onClick = {
                        clipboard.setText(AnnotatedString(c.userCode))
                        openExternal(c.verificationUri)
                    }) { Text("Copy code and open GitHub") }
                    Text("2. Paste the code on GitHub and click Authorize.\n3. Come back here. This page moves on by itself.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Waiting for GitHub…")
                    }
                    TextButton(onClick = { job?.cancel(); code = null; busy = false }) { Text("Cancel") }
                }
            } else {
                SectionCard {
                    Text("Sign in with a token", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Easiest way, no OAuth App needed.\n" +
                            "1. Click \"Create token on GitHub\". The right boxes are already ticked.\n" +
                            "2. Choose an expiration, scroll down, click \"Generate token\".\n" +
                            "3. Copy the token (starts with ghp_) and paste it here.",
                    )
                    OutlinedButton(onClick = {
                        openExternal("https://github.com/settings/tokens/new?description=GitDesk&scopes=repo,workflow,read:user")
                    }) { Text("Create token on GitHub") }
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it.trim() },
                        label = { Text("Token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { tokenSignIn() },
                        enabled = token.isNotBlank() && !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    ) { Text(if (busy) "Please wait…" else "Sign in") }
                }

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
                            "Needs your own OAuth App (GitHub → Settings → Developer settings → OAuth Apps), " +
                                "with \"Enable Device Flow\" ticked.",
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
                        ) { Text("Sign in with GitHub") }
                    }
                }
            }
        }
    }
}
