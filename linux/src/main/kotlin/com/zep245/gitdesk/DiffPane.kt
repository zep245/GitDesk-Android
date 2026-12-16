package com.zep245.gitdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Right side: the changes in one file ([path]) or one commit ([commitId]). [version] reloads it. */
@Composable
fun DiffPane(dir: File, path: String?, commitId: String?, version: Int, dark: Boolean) {
    var lines by remember(path, commitId) { mutableStateOf<List<DiffLine>?>(null) }
    var commit by remember(path, commitId) { mutableStateOf<CommitInfo?>(null) }
    var error by remember(path, commitId) { mutableStateOf<String?>(null) }

    LaunchedEffect(path, commitId, version) {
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
            error = null
        } catch (e: Exception) {
            error = friendlyError(e)
            lines = emptyList()
        }
    }

    val l = lines
    if (l == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize()) {
            commit?.let { c ->
                item {
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(c.summary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (c.body.isNotBlank()) Text(c.body)
                        Text(
                            "${c.author} · ${relativeTime(c.time)} · ${c.id}",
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
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) } }
            items(l) { d -> DiffRow(d, dark) }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
fun DiffRow(d: DiffLine, dark: Boolean) {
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
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = color,
            modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 12.dp, vertical = 1.dp),
        )
    }
}
