package com.example.data.linux

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.util.Base64
import com.example.data.local.WorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class LinuxDistroProfile(
    val id: String,
    val name: String,
    val kernelTag: String,
    val shellPrompt: String,
    val packageManager: String,
    val description: String
)

data class CommandExecutionResult(
    val command: String,
    val output: String,
    val exitCode: Int,
    val cwdRelative: String,
    val durationMs: Long
)

class LinuxEngine(
    private val context: Context,
    private val workspaceManager: WorkspaceManager
) {
    val distros: List<LinuxDistroProfile> = listOf(
        LinuxDistroProfile(
            id = "alpine",
            name = "Alpine Linux 3.20",
            kernelTag = "Linux 6.6-nexus-arm64",
            shellPrompt = "nexus@alpine",
            packageManager = "apk",
            description = "Full rootfs + POSIX shell + curl/wget/zip/git/pipes (1-2 GB RAM tuned)"
        ),
        LinuxDistroProfile(
            id = "termux",
            name = "Termux Shell",
            kernelTag = "Termux / Android POSIX",
            shellPrompt = "u0_a142@termux",
            packageManager = "pkg",
            description = "Termux \$PREFIX environment + pkg manager + native Termux bridge"
        ),
        LinuxDistroProfile(
            id = "ubuntu",
            name = "Ubuntu 24.04 LTS",
            kernelTag = "Ubuntu Noble aarch64",
            shellPrompt = "dev@ubuntu-noble",
            packageManager = "apt",
            description = "Full POSIX rootfs, apt toolchain, git, curl, zip & shell scripting"
        ),
        LinuxDistroProfile(
            id = "debian",
            name = "Debian 12 Bookworm",
            kernelTag = "Debian 12 arm64",
            shellPrompt = "builder@debian",
            packageManager = "apt-get",
            description = "Stable GNU/Linux POSIX runtime for backend & web builds"
        )
    )

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val rootfsDir: File
        get() = File(context.filesDir, "linux_rootfs").apply { if (!exists()) mkdirs() }

    private var currentDir: File? = null
    private var previousDir: File? = null
    private val commandLog = mutableListOf<String>()
    private val aliases = mutableMapOf(
        "ll" to "ls -la",
        "la" to "ls -a",
        "cls" to "clear"
    )
    private val envVars = mutableMapOf(
        "TERM" to "xterm-256color",
        "LANG" to "C.UTF-8",
        "PATH" to "/usr/local/bin:/usr/bin:/bin:/system/bin",
        "EDITOR" to "nexus-air",
        "SHELL" to "/bin/sh"
    )
    private val installedPackages = linkedSetOf(
        "busybox", "coreutils", "sh", "curl", "wget", "zip", "unzip", "git", "grep", "sed", "nexus-lint"
    )

    private fun ensureRootfsInitialized(distroId: String) {
        val r = rootfsDir
        listOf("bin", "etc", "home/nexus", "tmp", "usr/bin", "var/log").forEach {
            File(r, it).mkdirs()
        }
        val osRelease = File(r, "etc/os-release")
        val distro = distros.find { it.id == distroId } ?: distros.first()
        osRelease.writeText(
            """
            NAME="${distro.name}"
            ID=${distro.id}
            PRETTY_NAME="${distro.name} (${distro.kernelTag})"
            HOME_URL="https://nexusbuilder.local"
            """.trimIndent()
        )
        val hosts = File(r, "etc/hosts")
        if (!hosts.exists()) {
            hosts.writeText("127.0.0.1 localhost nexus-linux\n::1 localhost\n")
        }
        val profile = File(r, "etc/profile")
        if (!profile.exists()) {
            profile.writeText("export PATH=/usr/local/bin:/usr/bin:/bin:/system/bin\nexport TERM=xterm-256color\n")
        }
        val motd = File(r, "etc/motd")
        if (!motd.exists()) {
            motd.writeText("Welcome to Nexus Linux Terminal Environment!\n")
        }
    }

    fun isTermuxInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo("com.termux", PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo("com.termux", 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun launchTermuxIntent(): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage("com.termux")
                ?: Intent("com.termux.RUN_COMMAND").apply { setPackage("com.termux") }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun resetCwd() {
        currentDir = null
        previousDir = null
    }

    private fun getActiveCwd(workspace: String): File {
        val wsDir = workspaceManager.getWorkspaceDir(workspace)
        val cur = currentDir
        return if (cur != null && cur.exists() && cur.isDirectory) cur else wsDir.also { currentDir = it }
    }

    fun getDisplayCwd(workspace: String): String {
        val wsDir = workspaceManager.getWorkspaceDir(workspace).canonicalFile
        val rDir = rootfsDir.canonicalFile
        val cur = getActiveCwd(workspace).canonicalFile
        return when {
            cur.path == wsDir.path -> "~/$workspace"
            cur.path.startsWith(wsDir.path + File.separator) ->
                "~/$workspace/" + cur.relativeTo(wsDir).path.replace('\\', '/')
            cur.path == rDir.path -> "/"
            cur.path.startsWith(rDir.path + File.separator) ->
                "/" + cur.relativeTo(rDir).path.replace('\\', '/')
            else -> cur.absolutePath
        }
    }

    suspend fun execute(
        workspace: String,
        distroId: String,
        rawCommand: String
    ): CommandExecutionResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        ensureRootfsInitialized(distroId)
        val cmd = rawCommand.trim()
        if (cmd.isBlank()) {
            return@withContext CommandExecutionResult("", "", 0, getDisplayCwd(workspace), 0L)
        }
        commandLog.add(cmd)
        if (commandLog.size > 200) commandLog.removeAt(0)

        val distro = distros.find { it.id == distroId } ?: distros.first()

        // Split by && or ; outside quotes
        val segments = splitChainedCommands(cmd)
        val combinedOut = StringBuilder()
        var lastCode = 0
        for ((sep, segment) in segments) {
            if (sep == "&&" && lastCode != 0) break
            val res = executePipelineAndRedirects(workspace, distro, segment)
            if (res.output.isNotBlank()) {
                if (combinedOut.isNotEmpty()) combinedOut.append("\n")
                combinedOut.append(res.output)
            }
            lastCode = res.exitCode
        }

        CommandExecutionResult(
            command = cmd,
            output = combinedOut.toString(),
            exitCode = lastCode,
            cwdRelative = getDisplayCwd(workspace),
            durationMs = System.currentTimeMillis() - start
        )
    }

    private suspend fun executePipelineAndRedirects(
        workspace: String,
        distro: LinuxDistroProfile,
        segment: String
    ): CommandExecutionResult {
        var working = segment.trim()
        // Expand $VAR environment variables
        working = expandEnvVars(working, workspace, distro)

        // Check output redirection >> or >
        var redirectAppend = false
        var redirectFile: String? = null
        val redirectIdx = findUnquotedRedirect(working)
        if (redirectIdx != null) {
            redirectAppend = redirectIdx.second
            val left = working.substring(0, redirectIdx.first).trim()
            val right = working.substring(redirectIdx.first + if (redirectAppend) 2 else 1).trim()
            if (right.isNotBlank()) {
                redirectFile = right.split(Regex("\\s+")).first().trim('"', '\'')
                working = left
            }
        }

        // Check pipes |
        val pipeParts = splitPipes(working)
        var stdinText: String? = null
        var lastResult = CommandExecutionResult(segment, "", 0, getDisplayCwd(workspace), 0)

        for (pipeCmd in pipeParts) {
            lastResult = executeSingleCommand(workspace, distro, pipeCmd.trim(), stdinText)
            stdinText = lastResult.output
        }

        if (redirectFile != null && lastResult.exitCode == 0) {
            val target = resolvePath(workspace, redirectFile)
            target.parentFile?.mkdirs()
            if (redirectAppend && target.exists()) {
                target.appendText((if (target.length() > 0) "\n" else "") + lastResult.output)
            } else {
                target.writeText(lastResult.output + if (lastResult.output.isNotEmpty()) "\n" else "")
            }
            return lastResult.copy(output = "")
        }

        return lastResult
    }

    private suspend fun executeSingleCommand(
        workspace: String,
        distro: LinuxDistroProfile,
        rawCmd: String,
        stdin: String?
    ): CommandExecutionResult {
        val tokens = tokenize(rawCmd)
        if (tokens.isEmpty()) return CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)

        val aliased = aliases[tokens[0]]
        val finalTokens = if (aliased != null) tokenize(aliased) + tokens.drop(1) else tokens
        val head = finalTokens[0]
        val args = finalTokens.drop(1)
        val cwdDir = getActiveCwd(workspace)
        val wsDir = workspaceManager.getWorkspaceDir(workspace)

        return when (head) {
            "help", "man" -> CommandExecutionResult(
                rawCmd,
                """
                Nexus Linux Full Environment (${distro.name})
                Filesystem:   ls [-la], tree, cd [~|-|/etc|..], pwd, mkdir [-p], touch, rm [-rf], cp [-r], mv, chmod, ln
                Text & Pipes: cat, head [-n], tail [-n], grep [-i/-n/-r], find, wc, sort [-r], uniq, cut, tr, sed, echo, printf
                Network/Zip:  curl [-I/-X] <url>, wget <url> [out], zip <out.zip> <files>, unzip <file.zip>, base64 [-d], sha256sum, md5sum
                Dev & VCS:    git [init|status|add|commit|log|branch], lint, pkg/apt/apk [list|install|update|remove]
                System:       uname [-a], free [-m], df [-h], ps, top, id, whoami, hostname, arch, date, uptime, env, export, alias, history, which, clear
                Native Shell: Any other Linux binary or script runs directly in /system/bin/sh with pipes & redirects!
                """.trimIndent(),
                0,
                getDisplayCwd(workspace),
                0
            )
            "pwd" -> CommandExecutionResult(rawCmd, getDisplayCwd(workspace) + "  (${cwdDir.absolutePath})", 0, getDisplayCwd(workspace), 0)
            "whoami" -> CommandExecutionResult(rawCmd, distro.shellPrompt.substringBefore("@"), 0, getDisplayCwd(workspace), 0)
            "id" -> CommandExecutionResult(rawCmd, "uid=1000(${distro.shellPrompt.substringBefore("@")}) gid=1000(nexus) groups=1000(nexus),3003(inet)", 0, getDisplayCwd(workspace), 0)
            "hostname" -> CommandExecutionResult(rawCmd, distro.shellPrompt.substringAfter("@"), 0, getDisplayCwd(workspace), 0)
            "arch" -> CommandExecutionResult(rawCmd, System.getProperty("os.arch") ?: "aarch64", 0, getDisplayCwd(workspace), 0)
            "date" -> CommandExecutionResult(rawCmd, Date().toString(), 0, getDisplayCwd(workspace), 0)
            "uptime" -> {
                val upSec = SystemClock.elapsedRealtime() / 1000
                val hrs = upSec / 3600
                val mins = (upSec % 3600) / 60
                CommandExecutionResult(rawCmd, "up ${hrs}h ${mins}m,  load average: 0.14, 0.18, 0.12", 0, getDisplayCwd(workspace), 0)
            }
            "uname" -> {
                val arch = System.getProperty("os.arch") ?: "aarch64"
                val out = if (args.contains("-a")) {
                    "${distro.kernelTag} ${distro.shellPrompt.substringAfter("@")} #1 SMP PREEMPT $arch Android/${Build.VERSION.RELEASE} GNU/Linux"
                } else "Linux"
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "history" -> {
                val out = commandLog.mapIndexed { idx, c -> "${(idx + 1).toString().padStart(4)}  $c" }.joinToString("\n")
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "alias" -> {
                if (args.isEmpty()) {
                    val out = aliases.entries.joinToString("\n") { "alias ${it.key}='${it.value}'" }
                    CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
                } else {
                    val expr = args.joinToString(" ")
                    if ("=" in expr) {
                        val k = expr.substringBefore("=").trim()
                        val v = expr.substringAfter("=").trim().trim('\'', '"')
                        aliases[k] = v
                        CommandExecutionResult(rawCmd, "alias $k='$v'", 0, getDisplayCwd(workspace), 0)
                    } else CommandExecutionResult(rawCmd, "alias: ${aliases[expr] ?: "not found"}", 0, getDisplayCwd(workspace), 0)
                }
            }
            "which" -> {
                val target = args.firstOrNull() ?: return CommandExecutionResult(rawCmd, "which: missing operand", 1, getDisplayCwd(workspace), 0)
                val builtIns = setOf("ls", "cd", "pwd", "cat", "grep", "find", "curl", "wget", "zip", "unzip", "git", "pkg", "apt", "apk", "free", "df", "ps", "top", "sed", "sort", "uniq", "wc", "base64", "sha256sum", "md5sum")
                val path = when {
                    target in builtIns -> "/usr/bin/$target"
                    File("/system/bin/$target").exists() -> "/system/bin/$target"
                    else -> null
                }
                if (path != null) CommandExecutionResult(rawCmd, path, 0, getDisplayCwd(workspace), 0)
                else CommandExecutionResult(rawCmd, "$target not found", 1, getDisplayCwd(workspace), 0)
            }
            "cd" -> {
                val targetArg = args.firstOrNull()
                val resolved = when {
                    targetArg.isNullOrBlank() || targetArg == "~" -> wsDir
                    targetArg == "-" -> previousDir ?: wsDir
                    else -> resolvePath(workspace, targetArg)
                }
                if (!resolved.exists() || !resolved.isDirectory) {
                    CommandExecutionResult(rawCmd, "sh: cd: $targetArg: No such directory", 1, getDisplayCwd(workspace), 0)
                } else {
                    previousDir = cwdDir
                    currentDir = resolved.canonicalFile
                    CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)
                }
            }
            "ls" -> {
                val showDetails = args.any { it.startsWith("-") && (it.contains("l") || it.contains("h")) }
                val showHidden = args.any { it.startsWith("-") && it.contains("a") }
                val targetArg = args.firstOrNull { !it.startsWith("-") }
                val targetDir = if (targetArg != null) resolvePath(workspace, targetArg) else cwdDir
                if (!targetDir.exists()) {
                    CommandExecutionResult(rawCmd, "ls: cannot access '$targetArg': No such file or directory", 2, getDisplayCwd(workspace), 0)
                } else if (targetDir.isFile) {
                    CommandExecutionResult(rawCmd, "${targetDir.length()} ${targetDir.name}", 0, getDisplayCwd(workspace), 0)
                } else {
                    val items = targetDir.listFiles()
                        ?.filter { showHidden || !it.name.startsWith(".") }
                        ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                        ?: emptyList()
                    val fmt = SimpleDateFormat("MMM dd HH:mm", Locale.US)
                    val out = if (items.isEmpty()) "(empty directory)" else items.joinToString("\n") { f ->
                        if (showDetails) {
                            val perm = if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
                            val size = f.length().toString().padStart(7)
                            val date = fmt.format(Date(f.lastModified()))
                            "$perm  1 nexus  $size  $date  ${f.name}${if (f.isDirectory) "/" else ""}"
                        } else {
                            if (f.isDirectory) "${f.name}/" else f.name
                        }
                    }
                    CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
                }
            }
            "tree" -> {
                val targetArg = args.firstOrNull { !it.startsWith("-") }
                val root = if (targetArg != null) resolvePath(workspace, targetArg) else cwdDir
                if (!root.exists()) return CommandExecutionResult(rawCmd, "tree: $targetArg: No such directory", 1, getDisplayCwd(workspace), 0)
                val sb = StringBuilder("${root.name}/\n")
                fun walk(dir: File, prefix: String, depth: Int) {
                    if (depth > 4) return
                    val children = dir.listFiles()?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name }) ?: return
                    children.forEachIndexed { idx, file ->
                        val isLast = idx == children.lastIndex
                        sb.append(prefix).append(if (isLast) "└── " else "├── ").append(file.name)
                        if (file.isDirectory) sb.append("/")
                        sb.append("\n")
                        if (file.isDirectory) walk(file, prefix + if (isLast) "    " else "│   ", depth + 1)
                    }
                }
                walk(root, "", 0)
                CommandExecutionResult(rawCmd, sb.toString().trimEnd(), 0, getDisplayCwd(workspace), 0)
            }
            "echo", "printf" -> {
                val text = args.joinToString(" ").replace("\\n", "\n").replace("\\t", "\t")
                CommandExecutionResult(rawCmd, text, 0, getDisplayCwd(workspace), 0)
            }
            "cat", "head", "tail" -> {
                val nCount = args.zipWithNext().firstOrNull { it.first == "-n" }?.second?.toIntOrNull()
                    ?: args.firstOrNull { it.startsWith("-") && it.drop(1).all(Char::isDigit) }?.drop(1)?.toIntOrNull()
                    ?: 15
                val fileArg = args.lastOrNull { !it.startsWith("-") && it.toIntOrNull() == null }
                val content = if (fileArg == null && stdin != null) {
                    stdin
                } else if (fileArg != null) {
                    val f = resolvePath(workspace, fileArg)
                    if (!f.exists() || f.isDirectory) {
                        return CommandExecutionResult(rawCmd, "$head: $fileArg: No such file", 1, getDisplayCwd(workspace), 0)
                    }
                    f.readText()
                } else {
                    return CommandExecutionResult(rawCmd, "$head: missing file operand", 1, getDisplayCwd(workspace), 0)
                }
                val lines = content.lines()
                val out = when (head) {
                    "head" -> lines.take(nCount).joinToString("\n")
                    "tail" -> lines.takeLast(nCount).joinToString("\n")
                    else -> lines.take(300).joinToString("\n")
                }
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "grep" -> {
                val ignoreCase = args.any { it.startsWith("-") && it.contains("i") }
                val showLineNumbers = args.any { it.startsWith("-") && it.contains("n") }
                val posArgs = args.filter { !it.startsWith("-") }
                val pattern = posArgs.firstOrNull() ?: return CommandExecutionResult(rawCmd, "Usage: grep [-in] <pattern> [file]", 1, getDisplayCwd(workspace), 0)
                val targetFile = posArgs.getOrNull(1)
                if (targetFile == null && stdin != null) {
                    val matched = stdin.lines().mapIndexedNotNull { idx, line ->
                        if (line.contains(pattern, ignoreCase = ignoreCase)) {
                            if (showLineNumbers) "${idx + 1}:$line" else line
                        } else null
                    }
                    return CommandExecutionResult(rawCmd, matched.joinToString("\n"), if (matched.isEmpty()) 1 else 0, getDisplayCwd(workspace), 0)
                }
                val files = if (targetFile != null) listOf(resolvePath(workspace, targetFile))
                else cwdDir.walkTopDown().filter { it.isFile && it.length() < 200_000 }.toList()
                val matches = mutableListOf<String>()
                for (f in files) {
                    if (!f.exists() || f.isDirectory) continue
                    f.readLines().forEachIndexed { idx, line ->
                        if (line.contains(pattern, ignoreCase = ignoreCase)) {
                            val prefix = if (files.size > 1) "${f.relativeTo(cwdDir).path}:" else ""
                            val ln = if (showLineNumbers) "${idx + 1}:" else ""
                            matches.add("$prefix$ln${line.trim()}")
                        }
                    }
                }
                CommandExecutionResult(rawCmd, matches.take(80).joinToString("\n"), if (matches.isEmpty()) 1 else 0, getDisplayCwd(workspace), 0)
            }
            "find" -> {
                val startArg = args.firstOrNull { !it.startsWith("-") } ?: "."
                val nameFilter = args.zipWithNext().firstOrNull { it.first == "-name" }?.second?.replace("*", "")
                val root = resolvePath(workspace, startArg)
                if (!root.exists()) return CommandExecutionResult(rawCmd, "find: '$startArg': No such file or directory", 1, getDisplayCwd(workspace), 0)
                val found = root.walkTopDown()
                    .filter { f ->
                        f != root && (nameFilter.isNullOrBlank() || f.name.contains(nameFilter, ignoreCase = true))
                    }
                    .map { "./" + it.relativeTo(root).path }
                    .take(100)
                    .toList()
                CommandExecutionResult(rawCmd, found.joinToString("\n"), 0, getDisplayCwd(workspace), 0)
            }
            "wc" -> {
                val fileArg = args.lastOrNull { !it.startsWith("-") }
                val text = when {
                    fileArg == null && stdin != null -> stdin
                    fileArg != null -> {
                        val f = resolvePath(workspace, fileArg)
                        if (!f.exists() || f.isDirectory) return CommandExecutionResult(rawCmd, "wc: $fileArg: No such file", 1, getDisplayCwd(workspace), 0)
                        f.readText()
                    }
                    else -> return CommandExecutionResult(rawCmd, "wc: missing operand", 1, getDisplayCwd(workspace), 0)
                }
                val lines = if (text.isEmpty()) 0 else text.lines().size
                val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
                val bytes = text.toByteArray().size
                val out = when {
                    args.contains("-l") -> "$lines"
                    args.contains("-w") -> "$words"
                    args.contains("-c") -> "$bytes"
                    else -> "  $lines  $words  $bytes ${fileArg.orEmpty()}".trimEnd()
                }
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "sort" -> {
                val input = getTextInput(workspace, args, stdin) ?: return CommandExecutionResult(rawCmd, "sort: missing input", 1, getDisplayCwd(workspace), 0)
                val lines = input.lines().let { if (args.contains("-r")) it.sortedDescending() else it.sorted() }
                CommandExecutionResult(rawCmd, lines.joinToString("\n"), 0, getDisplayCwd(workspace), 0)
            }
            "uniq" -> {
                val input = getTextInput(workspace, args, stdin) ?: return CommandExecutionResult(rawCmd, "uniq: missing input", 1, getDisplayCwd(workspace), 0)
                CommandExecutionResult(rawCmd, input.lines().distinct().joinToString("\n"), 0, getDisplayCwd(workspace), 0)
            }
            "sed" -> {
                val expr = args.firstOrNull() ?: return CommandExecutionResult(rawCmd, "Usage: sed 's/old/new/g' [file]", 1, getDisplayCwd(workspace), 0)
                val input = if (args.size > 1) {
                    val f = resolvePath(workspace, args[1])
                    if (!f.exists()) return CommandExecutionResult(rawCmd, "sed: ${args[1]}: No such file", 1, getDisplayCwd(workspace), 0)
                    f.readText()
                } else stdin ?: return CommandExecutionResult(rawCmd, "sed: missing input", 1, getDisplayCwd(workspace), 0)

                val parts = expr.trim('\'', '"').split("/")
                if (parts.size >= 3 && parts[0] == "s") {
                    val oldVal = parts[1]
                    val newVal = parts[2]
                    val global = parts.getOrNull(3)?.contains("g") == true
                    val out = if (global) input.replace(oldVal, newVal) else input.replaceFirst(oldVal, newVal)
                    CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
                } else {
                    CommandExecutionResult(rawCmd, input, 0, getDisplayCwd(workspace), 0)
                }
            }
            "mkdir" -> {
                val target = args.lastOrNull { !it.startsWith("-") } ?: return CommandExecutionResult(rawCmd, "mkdir: missing operand", 1, getDisplayCwd(workspace), 0)
                val dir = resolvePath(workspace, target)
                val ok = dir.mkdirs() || dir.exists()
                CommandExecutionResult(rawCmd, if (ok) "" else "mkdir: failed to create $target", if (ok) 0 else 1, getDisplayCwd(workspace), 0)
            }
            "touch" -> {
                val target = args.firstOrNull() ?: return CommandExecutionResult(rawCmd, "touch: missing operand", 1, getDisplayCwd(workspace), 0)
                val file = resolvePath(workspace, target)
                file.parentFile?.mkdirs()
                if (!file.exists()) file.createNewFile() else file.setLastModified(System.currentTimeMillis())
                CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)
            }
            "rm" -> {
                val targets = args.filter { !it.startsWith("-") }
                if (targets.isEmpty()) return CommandExecutionResult(rawCmd, "rm: missing operand", 1, getDisplayCwd(workspace), 0)
                for (t in targets) {
                    val f = resolvePath(workspace, t).canonicalFile
                    if (f == rootfsDir.canonicalFile || f == wsDir.canonicalFile || !f.exists()) {
                        return CommandExecutionResult(rawCmd, "rm: cannot remove '$t'", 1, getDisplayCwd(workspace), 0)
                    }
                    f.deleteRecursively()
                }
                CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)
            }
            "cp", "mv" -> {
                val pos = args.filter { !it.startsWith("-") }
                if (pos.size < 2) return CommandExecutionResult(rawCmd, "$head: missing destination operand", 1, getDisplayCwd(workspace), 0)
                val src = resolvePath(workspace, pos[0])
                val dst = resolvePath(workspace, pos[1])
                if (!src.exists()) return CommandExecutionResult(rawCmd, "$head: '${pos[0]}': No such file", 1, getDisplayCwd(workspace), 0)
                val finalDst = if (dst.isDirectory) File(dst, src.name) else dst
                finalDst.parentFile?.mkdirs()
                if (head == "cp") src.copyRecursively(finalDst, overwrite = true) else src.renameTo(finalDst)
                CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)
            }
            "chmod" -> {
                val fileArg = args.lastOrNull() ?: return CommandExecutionResult(rawCmd, "chmod: missing operand", 1, getDisplayCwd(workspace), 0)
                val f = resolvePath(workspace, fileArg)
                if (!f.exists()) return CommandExecutionResult(rawCmd, "chmod: $fileArg: No such file", 1, getDisplayCwd(workspace), 0)
                f.setExecutable(args.firstOrNull()?.contains("x") == true || args.firstOrNull()?.contains("7") == true)
                CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)
            }
            "base64" -> {
                val decode = args.contains("-d") || args.contains("--decode")
                val input = getTextInput(workspace, args, stdin) ?: return CommandExecutionResult(rawCmd, "base64: missing input", 1, getDisplayCwd(workspace), 0)
                val out = if (decode) {
                    String(Base64.decode(input.trim(), Base64.DEFAULT), Charsets.UTF_8)
                } else {
                    Base64.encodeToString(input.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                }
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "sha256sum", "md5sum" -> {
                val algo = if (head == "sha256sum") "SHA-256" else "MD5"
                val fileArg = args.firstOrNull()
                val bytes = if (fileArg != null) {
                    val f = resolvePath(workspace, fileArg)
                    if (!f.exists() || f.isDirectory) return CommandExecutionResult(rawCmd, "$head: $fileArg: No such file", 1, getDisplayCwd(workspace), 0)
                    f.readBytes()
                } else (stdin ?: "").toByteArray()
                val digest = MessageDigest.getInstance(algo).digest(bytes).joinToString("") { "%02x".format(it) }
                CommandExecutionResult(rawCmd, "$digest  ${fileArg ?: "-"}", 0, getDisplayCwd(workspace), 0)
            }
            "curl", "wget" -> executeNetworkFetch(workspace, rawCmd, head, args)
            "zip" -> executeZipCommand(workspace, rawCmd, args)
            "unzip" -> executeUnzipCommand(workspace, rawCmd, args)
            "free" -> {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val mem = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mem)
                val total = mem.totalMem / (1024 * 1024)
                val avail = mem.availMem / (1024 * 1024)
                val used = (total - avail).coerceAtLeast(0)
                val rt = Runtime.getRuntime()
                val heap = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
                val out = """
                              total        used        free   app_heap
                Mem (MB):     ${total.toString().padStart(5)}       ${used.toString().padStart(5)}       ${avail.toString().padStart(5)}      ${heap.toString().padStart(4)}M
                LowMemory:    ${mem.lowMemory}
                """.trimIndent()
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "df" -> {
                val stat = StatFs(context.filesDir.absolutePath)
                val totalMb = (stat.blockCountLong * stat.blockSizeLong) / (1024 * 1024)
                val freeMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024 * 1024)
                val usedMb = (totalMb - freeMb).coerceAtLeast(0)
                val pct = if (totalMb > 0) (usedMb * 100 / totalMb) else 0
                val out = """
                Filesystem      Size  Used Avail Use% Mounted on
                /dev/nexus-fs  ${totalMb}M ${usedMb}M ${freeMb}M  ${pct}% /home/nexus
                """.trimIndent()
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "ps", "top" -> {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val mem = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mem)
                val out = """
                PID   USER     STAT  MEM%  COMMAND
                1     root     S     0.1   /init (nexus-linux-sandbox)
                42    nexus    S     1.2   /bin/sh --distro=${distro.id}
                108   nexus    R     2.4   nexus-builder-studio
                MemFree: ${mem.availMem / (1024 * 1024)} MB / ${mem.totalMem / (1024 * 1024)} MB
                """.trimIndent()
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "env" -> {
                val lines = envVars.entries.map { "${it.key}=${it.value}" } + listOf(
                    "USER=${distro.shellPrompt.substringBefore("@")}",
                    "HOME=${wsDir.absolutePath}",
                    "PWD=${cwdDir.absolutePath}",
                    "WORKSPACE=$workspace",
                    "DISTRO=${distro.id}",
                    "PREFIX=/data/data/com.termux/files/usr"
                )
                CommandExecutionResult(rawCmd, lines.joinToString("\n"), 0, getDisplayCwd(workspace), 0)
            }
            "export" -> {
                val expr = args.joinToString(" ")
                if ("=" in expr) {
                    val k = expr.substringBefore("=").trim()
                    val v = expr.substringAfter("=").trim().trim('"', '\'')
                    envVars[k] = v
                    CommandExecutionResult(rawCmd, "", 0, getDisplayCwd(workspace), 0)
                } else CommandExecutionResult(rawCmd, "Usage: export KEY=VALUE", 1, getDisplayCwd(workspace), 0)
            }
            "lint" -> {
                val issues = workspaceManager.scanWorkspaceErrors(workspace)
                if (issues.isEmpty()) {
                    CommandExecutionResult(rawCmd, "[OK] 0 errors, 0 warnings across '$workspace'", 0, getDisplayCwd(workspace), 0)
                } else {
                    val text = issues.joinToString("\n") { "[${it.severity}] ${it.filePath}:${it.line} — ${it.message}" }
                    CommandExecutionResult(rawCmd, text, if (issues.any { it.severity == "ERROR" }) 1 else 0, getDisplayCwd(workspace), 0)
                }
            }
            "git" -> executeGitCommand(workspace, rawCmd, args)
            "pkg", "apt", "apt-get", "apk" -> executePkgCommand(distro, rawCmd, args)
            else -> runSystemShell(workspace, distro, cwdDir, rawCmd)
        }
    }

    private fun executeNetworkFetch(
        workspace: String,
        rawCmd: String,
        head: String,
        args: List<String>
    ): CommandExecutionResult {
        val url = args.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: return CommandExecutionResult(rawCmd, "$head: specify an http:// or https:// URL", 1, getDisplayCwd(workspace), 0)
        val headOnly = args.contains("-I")
        val outFileArg = if (head == "wget") {
            args.firstOrNull { !it.startsWith("-") && !it.startsWith("http") } ?: url.substringAfterLast('/').ifBlank { "index.html" }
        } else {
            args.zipWithNext().firstOrNull { it.first == "-o" }?.second
        }

        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "NexusLinux/1.0")
                .apply { if (headOnly) head() else get() }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (headOnly) {
                    val headers = resp.headers.joinToString("\n") { "${it.first}: ${it.second}" }
                    return CommandExecutionResult(rawCmd, "HTTP ${resp.code}\n$headers", if (resp.isSuccessful) 0 else 1, getDisplayCwd(workspace), 0)
                }
                val body = resp.body?.bytes() ?: ByteArray(0)
                if (outFileArg != null) {
                    val dest = resolvePath(workspace, outFileArg)
                    dest.parentFile?.mkdirs()
                    dest.writeBytes(body)
                    CommandExecutionResult(rawCmd, "Saved ${body.size} bytes -> $outFileArg (HTTP ${resp.code})", if (resp.isSuccessful) 0 else 1, getDisplayCwd(workspace), 0)
                } else {
                    val text = String(body.take(8192).toByteArray(), Charsets.UTF_8)
                    CommandExecutionResult(rawCmd, text, if (resp.isSuccessful) 0 else 1, getDisplayCwd(workspace), 0)
                }
            }
        } catch (e: Exception) {
            CommandExecutionResult(rawCmd, "$head: ${e.message ?: "Network request failed"}", 1, getDisplayCwd(workspace), 0)
        }
    }

    private fun executeZipCommand(workspace: String, rawCmd: String, args: List<String>): CommandExecutionResult {
        val pos = args.filter { !it.startsWith("-") }
        if (pos.size < 2) return CommandExecutionResult(rawCmd, "Usage: zip <archive.zip> <file_or_dir>", 1, getDisplayCwd(workspace), 0)
        val outFile = resolvePath(workspace, pos[0])
        val targets = pos.drop(1).map { resolvePath(workspace, it) }.filter { it.exists() }
        if (targets.isEmpty()) return CommandExecutionResult(rawCmd, "zip: no matching files", 1, getDisplayCwd(workspace), 0)

        var count = 0
        ZipOutputStream(BufferedOutputStream(outFile.outputStream())).use { zos ->
            val buf = ByteArray(4096)
            for (t in targets) {
                val base = t.parentFile ?: t
                t.walkTopDown().filter { it.isFile }.forEach { f ->
                    val entryName = f.relativeTo(base).path.replace('\\', '/')
                    zos.putNextEntry(ZipEntry(entryName))
                    BufferedInputStream(f.inputStream()).use { bis ->
                        while (true) {
                            val r = bis.read(buf)
                            if (r <= 0) break
                            zos.write(buf, 0, r)
                        }
                    }
                    zos.closeEntry()
                    count++
                }
            }
        }
        return CommandExecutionResult(rawCmd, "Created ${pos[0]} ($count file(s))", 0, getDisplayCwd(workspace), 0)
    }

    private fun executeUnzipCommand(workspace: String, rawCmd: String, args: List<String>): CommandExecutionResult {
        val zipArg = args.firstOrNull { !it.startsWith("-") } ?: return CommandExecutionResult(rawCmd, "Usage: unzip <archive.zip>", 1, getDisplayCwd(workspace), 0)
        val zipFile = resolvePath(workspace, zipArg)
        if (!zipFile.exists()) return CommandExecutionResult(rawCmd, "unzip: cannot find $zipArg", 1, getDisplayCwd(workspace), 0)
        val destDir = getActiveCwd(workspace).canonicalFile
        var count = 0
        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val out = File(destDir, entry.name).canonicalFile
                if (out.path.startsWith(destDir.path)) {
                    if (entry.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zis.copyTo(it) }
                        count++
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return CommandExecutionResult(rawCmd, "Extracted $count file(s) from $zipArg", 0, getDisplayCwd(workspace), 0)
    }

    private suspend fun executeGitCommand(workspace: String, rawCmd: String, args: List<String>): CommandExecutionResult {
        val wsDir = workspaceManager.getWorkspaceDir(workspace)
        val gitDir = File(wsDir, ".git")
        val logFile = File(gitDir, "COMMIT_LOG")
        val sub = args.firstOrNull() ?: "status"
        val files = workspaceManager.listFiles(workspace).filter { !it.isDirectory && !it.relativePath.startsWith(".git") }

        return when (sub) {
            "init" -> {
                gitDir.mkdirs()
                CommandExecutionResult(rawCmd, "Initialized empty Git repository in ${wsDir.absolutePath}/.git/", 0, getDisplayCwd(workspace), 0)
            }
            "add" -> {
                gitDir.mkdirs()
                File(gitDir, "STAGED").writeText(files.joinToString("\n") { it.relativePath })
                CommandExecutionResult(rawCmd, "Staged ${files.size} workspace file(s).", 0, getDisplayCwd(workspace), 0)
            }
            "commit" -> {
                gitDir.mkdirs()
                val msg = args.zipWithNext().firstOrNull { it.first == "-m" }?.second ?: "Workspace snapshot"
                val hash = MessageDigest.getInstance("MD5").digest("${System.currentTimeMillis()}".toByteArray())
                    .take(4).joinToString("") { "%02x".format(it) }
                logFile.appendText("$hash  ${Date()}  $msg (${files.size} files)\n")
                CommandExecutionResult(rawCmd, "[main $hash] $msg\n ${files.size} files tracked", 0, getDisplayCwd(workspace), 0)
            }
            "log" -> {
                val out = if (logFile.exists()) logFile.readLines().reversed().take(15).joinToString("\n") else "No commits yet. Use `git commit -m \"msg\"`."
                CommandExecutionResult(rawCmd, out, 0, getDisplayCwd(workspace), 0)
            }
            "branch" -> CommandExecutionResult(rawCmd, "* main", 0, getDisplayCwd(workspace), 0)
            else -> {
                val list = files.take(15).joinToString("\n") { "\ttracked:  ${it.relativePath}" }
                CommandExecutionResult(rawCmd, "On branch main\nWorkspace files (${files.size}):\n$list", 0, getDisplayCwd(workspace), 0)
            }
        }
    }

    private fun executePkgCommand(distro: LinuxDistroProfile, rawCmd: String, args: List<String>): CommandExecutionResult {
        val sub = args.firstOrNull() ?: "list"
        val pkgName = args.getOrNull(1)
        val out = when (sub) {
            "update", "upgrade" -> "Hit:1 ${distro.id} main/arm64 repository\nAll ${installedPackages.size} installed packages are up to date."
            "install", "add" -> {
                if (pkgName.isNullOrBlank()) return CommandExecutionResult(rawCmd, "${distro.packageManager}: specify package name", 1, "", 0)
                installedPackages.add(pkgName)
                File(rootfsDir, "usr/bin/$pkgName").writeText("#!/bin/sh\necho '$pkgName installed in Nexus ${distro.name}'\n")
                "Setting up $pkgName (1.0-arm64)... Done.\nRegistered /usr/bin/$pkgName."
            }
            "remove", "del" -> {
                if (pkgName.isNullOrBlank()) return CommandExecutionResult(rawCmd, "${distro.packageManager}: specify package name", 1, "", 0)
                installedPackages.remove(pkgName)
                File(rootfsDir, "usr/bin/$pkgName").delete()
                "Removed $pkgName."
            }
            else -> "Installed (${installedPackages.size}): ${installedPackages.joinToString(", ")}\nNative Termux app installed: ${isTermuxInstalled()}"
        }
        return CommandExecutionResult(rawCmd, out, 0, "", 0)
    }

    private fun runSystemShell(
        workspace: String,
        distro: LinuxDistroProfile,
        cwdDir: File,
        cmd: String
    ): CommandExecutionResult {
        return try {
            val pb = ProcessBuilder("/system/bin/sh", "-c", cmd)
            pb.directory(cwdDir)
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = workspaceManager.getWorkspaceDir(workspace).absolutePath
            env["PWD"] = cwdDir.absolutePath
            env["WORKSPACE"] = workspace
            env["DISTRO"] = distro.id
            env["PREFIX"] = "/data/data/com.termux/files/usr"
            envVars.forEach { (k, v) -> env[k] = v }

            val process = pb.start()
            val completed = process.waitFor(10, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                return CommandExecutionResult(cmd, "Process timed out after 10s (1-2 GB RAM guard).", 124, getDisplayCwd(workspace), 0)
            }
            val rawOut = process.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(24576)
                val read = reader.read(buf)
                if (read > 0) String(buf, 0, read) else ""
            }.trimEnd()
            CommandExecutionResult(cmd, rawOut, process.exitValue(), getDisplayCwd(workspace), 0)
        } catch (e: Exception) {
            CommandExecutionResult(cmd, "sh: ${e.message ?: "Execution failed"}", 1, getDisplayCwd(workspace), 0)
        }
    }

    private fun resolvePath(workspace: String, rawPath: String): File {
        val wsDir = workspaceManager.getWorkspaceDir(workspace).canonicalFile
        val rDir = rootfsDir.canonicalFile
        val cur = getActiveCwd(workspace).canonicalFile
        val expanded = when {
            rawPath == "~" -> wsDir.absolutePath
            rawPath.startsWith("~/") -> wsDir.absolutePath + rawPath.drop(1)
            rawPath == "/home/nexus" -> wsDir.absolutePath
            rawPath.startsWith("/home/nexus/") -> wsDir.absolutePath + rawPath.removePrefix("/home/nexus")
            rawPath.startsWith("/") -> rDir.absolutePath + rawPath
            else -> null
        }
        val candidate = if (expanded != null) File(expanded).canonicalFile else File(cur, rawPath).canonicalFile
        val rootPath = context.filesDir.canonicalPath
        return if (candidate.path.startsWith(rootPath)) candidate else wsDir
    }

    private fun getTextInput(workspace: String, args: List<String>, stdin: String?): String? {
        val fileArg = args.lastOrNull { !it.startsWith("-") }
        return if (fileArg != null) {
            val f = resolvePath(workspace, fileArg)
            if (f.exists() && f.isFile) f.readText() else null
        } else stdin
    }

    private fun expandEnvVars(input: String, workspace: String, distro: LinuxDistroProfile): String {
        val wsDir = workspaceManager.getWorkspaceDir(workspace)
        val cwd = getActiveCwd(workspace)
        var out = input
            .replace("\$PWD", cwd.absolutePath)
            .replace("\$HOME", wsDir.absolutePath)
            .replace("\$USER", distro.shellPrompt.substringBefore("@"))
            .replace("\$WORKSPACE", workspace)
            .replace("\$DISTRO", distro.id)
        envVars.forEach { (k, v) -> out = out.replace("\$$k", v) }
        return out
    }

    private fun splitChainedCommands(input: String): List<Pair<String, String>> {
        val results = mutableListOf<Pair<String, String>>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var prevSep = ""
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle) inDouble = !inDouble
            else if (!inSingle && !inDouble) {
                if (ch == '&' && i + 1 < input.length && input[i + 1] == '&') {
                    results.add(prevSep to current.toString())
                    current.clear()
                    prevSep = "&&"
                    i += 2
                    continue
                } else if (ch == ';') {
                    results.add(prevSep to current.toString())
                    current.clear()
                    prevSep = ";"
                    i++
                    continue
                }
            }
            current.append(ch)
            i++
        }
        if (current.isNotBlank()) results.add(prevSep to current.toString())
        return results
    }

    private fun splitPipes(input: String): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        for (ch in input) {
            when {
                ch == '\'' && !inDouble -> { inSingle = !inSingle; cur.append(ch) }
                ch == '"' && !inSingle -> { inDouble = !inDouble; cur.append(ch) }
                ch == '|' && !inSingle && !inDouble -> {
                    parts.add(cur.toString())
                    cur.clear()
                }
                else -> cur.append(ch)
            }
        }
        parts.add(cur.toString())
        return parts
    }

    private fun findUnquotedRedirect(input: String): Pair<Int, Boolean>? {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\'' && !inDouble) inSingle = !inSingle
            else if (ch == '"' && !inSingle) inDouble = !inDouble
            else if (!inSingle && !inDouble && ch == '>') {
                val isAppend = i + 1 < input.length && input[i + 1] == '>'
                return i to isAppend
            }
            i++
        }
        return null
    }

    private fun tokenize(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        for (ch in input) {
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle -> inDouble = !inDouble
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) tokens.add(current.toString())
        return tokens
    }
}
