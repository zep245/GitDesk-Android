package com.zep245.gitdesk

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Shows the changes in one file ([path]) or in one commit ([commitId]), in red and green. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffScreen(dir: File, path: String?, commitId: String?, onBack: () -> Unit) {
    var lines by remember { mutableStateOf<List<DiffLine>?>(null) }
    var commit by remember { mutableStateOf<CommitInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val (c, l) = withContext(Dispatchers.IO) {
                if (commitId != null) {
                    GitOps.commitInfo(dir, commitId) to GitOps.commitDiff(dir, commitId)
                } else {
                    null to GitOps.diffWorking(dir, path ?: "")
                }
            }
            commit = c
            lines = l
        } catch (e: Exception) {
            error = friendlyError(e)
            lines = emptyList()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            if (commitId != null) "Commit" else "Changes in file",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            path?.substringAfterLast('/') ?: commit?.summary ?: "…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        val l = lines
        if (l == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize()) {
                commit?.let { c ->
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(c.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (c.body.isNotBlank()) Text(c.body, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${c.author} · ${DateUtils.getRelativeTimeSpanString(c.time)} · ${c.id}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    }
                }
                if (path != null) {
                    item {
                        Text(
                            path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) } }
                items(l) { d -> DiffRow(d) }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

@Composable
fun DiffRow(d: DiffLine) {
    val dark = isSystemInDarkTheme()
    val bg = when (d.kind) {
        '+' -> if (dark) Color(0x332EA043) else Color(0xFFE6FFEC)
        '-' -> if (dark) Color(0x33F85149) else Color(0xFFFFEBE9)
        '@' -> if (dark) Color(0x1A388BFD) else Color(0xFFDDF4FF)
        'f' -> MaterialTheme.colorScheme.surfaceVariant
        else -> Color.Transparent
    }
    if (d.kind == 'f') {
        Text(
            d.text,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 12.dp, vertical = 8.dp),
        )
    } else {
        val prefix = when (d.kind) {
            '+' -> "+ "
            '-' -> "− "
            ' ' -> "  "
            else -> ""
        }
        val color = when (d.kind) {
            '+' -> if (dark) Color(0xFF7EE787) else Color(0xFF116329)
            '-' -> if (dark) Color(0xFFFFA198) else Color(0xFF82071E)
            '@', '!' -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        }
        Text(
            prefix + d.text.replace("\t", "    "),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = color,
            modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp, vertical = 1.dp),
        )
    }
}
