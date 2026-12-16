package com.zep245.gitdesk

import java.awt.Desktop
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import javax.swing.JFileChooser

/** Opens a web page or a folder with the desktop's default app (xdg-open). */
fun openExternal(target: String) {
    try {
        ProcessBuilder("xdg-open", target).inheritIO().start()
    } catch (e: Exception) {
        try {
            if (target.startsWith("http")) Desktop.getDesktop().browse(URI(target))
            else Desktop.getDesktop().open(File(target))
        } catch (_: Exception) {
        }
    }
}

/** Opens a terminal in [dir], trying the common Linux terminals. */
fun openTerminal(dir: File) {
    val terminals = listOf(
        listOf("x-terminal-emulator"),
        listOf("gnome-terminal", "--working-directory=${dir.absolutePath}"),
        listOf("konsole", "--workdir", dir.absolutePath),
        listOf("xfce4-terminal", "--working-directory=${dir.absolutePath}"),
        listOf("kitty", "--directory", dir.absolutePath),
        listOf("alacritty", "--working-directory", dir.absolutePath),
        listOf("xterm"),
    )
    for (cmd in terminals) {
        try {
            ProcessBuilder(cmd).directory(dir).start()
            return
        } catch (_: Exception) {
        }
    }
}

/** Shows the folder picker. Returns the chosen folder or null. */
fun chooseFolder(start: String): String? {
    val fc = JFileChooser(start).apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        dialogTitle = "Choose a folder"
    }
    return if (fc.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) fc.selectedFile.absolutePath else null
}

/** "5 min ago", "3 days ago", or a date. */
fun relativeTime(ms: Long): String {
    val s = (System.currentTimeMillis() - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        s < 86400L * 30 -> "${s / 86400} days ago"
        else -> SimpleDateFormat("d MMM yyyy").format(Date(ms))
    }
}
