package com.example.data.local

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class WorkspaceFileItem(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long
)

data class CodeErrorItem(
    val filePath: String,
    val line: Int,
    val severity: String, // "ERROR" | "WARN"
    val message: String
)

class WorkspaceManager(private val context: Context) {

    val workspacesRoot: File
        get() = File(context.filesDir, "nexus_workspaces").apply { if (!exists()) mkdirs() }

    fun getWorkspaceDir(workspaceName: String): File {
        val safeName = workspaceName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "saas-starter" }
        return File(workspacesRoot, safeName).apply { if (!exists()) mkdirs() }
    }

    suspend fun ensureStarterWorkspaces() = withContext(Dispatchers.IO) {
        val saasDir = getWorkspaceDir("saas-starter")
        if (saasDir.listFiles().isNullOrEmpty()) {
            writeFile("saas-starter", "index.html", STARTER_SAAS_HTML)
            writeFile("saas-starter", "styles.css", STARTER_SAAS_CSS)
            writeFile("saas-starter", "app.js", STARTER_SAAS_JS)
            writeFile("saas-starter", "server.js", STARTER_SERVER_JS)
            writeFile("saas-starter", "package.json", STARTER_PACKAGE_JSON)
            writeFile("saas-starter", "README.md", "# Nexus SaaS Starter\nFull-stack SaaS landing + Express API workspace.\n")
        }
        val androidDir = getWorkspaceDir("android-compose-kit")
        if (androidDir.listFiles().isNullOrEmpty()) {
            writeFile("android-compose-kit", "MainScreen.kt", STARTER_COMPOSE_KT)
            writeFile("android-compose-kit", "build.gradle.kts", "// Android Compose lightweight module\n")
        }
    }

    suspend fun listWorkspaces(): List<String> = withContext(Dispatchers.IO) {
        ensureStarterWorkspaces()
        workspacesRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            ?.sorted()
            ?: listOf("saas-starter")
    }

    suspend fun createWorkspace(name: String, template: String = "Full-Stack Web"): String = withContext(Dispatchers.IO) {
        val safe = name.trim().replace(Regex("[^a-zA-Z0-9._-]"), "-").ifBlank { "project-${System.currentTimeMillis() % 10000}" }
        val dir = getWorkspaceDir(safe)
        if (dir.listFiles().isNullOrEmpty()) {
            when {
                template.contains("Android", ignoreCase = true) -> {
                    writeFile(safe, "MainActivity.kt", STARTER_COMPOSE_KT)
                    writeFile(safe, "README.md", "# $safe\nAndroid Jetpack Compose starter.\n")
                }
                template.contains("Python", ignoreCase = true) -> {
                    writeFile(safe, "main.py", "from fastapi import FastAPI\n\napp = FastAPI(title=\"$safe\")\n\n@app.get(\"/health\")\ndef health():\n    return {\"status\": \"ok\", \"service\": \"$safe\"}\n")
                    writeFile(safe, "requirements.txt", "fastapi>=0.115.0\nuvicorn>=0.30.0\n")
                }
                else -> {
                    writeFile(safe, "index.html", STARTER_SAAS_HTML.replace("NexusFlow SaaS", safe))
                    writeFile(safe, "styles.css", STARTER_SAAS_CSS)
                    writeFile(safe, "app.js", STARTER_SAAS_JS)
                    writeFile(safe, "package.json", STARTER_PACKAGE_JSON)
                }
            }
        }
        safe
    }

    suspend fun listFiles(workspaceName: String): List<WorkspaceFileItem> = withContext(Dispatchers.IO) {
        val root = getWorkspaceDir(workspaceName)
        val result = mutableListOf<WorkspaceFileItem>()
        fun walk(dir: File) {
            val children = dir.listFiles()?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }) ?: return
            for (child in children) {
                val rel = child.relativeTo(root).path.replace('\\', '/')
                result.add(
                    WorkspaceFileItem(
                        relativePath = rel,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isDirectory) 0L else child.length(),
                        lastModified = child.lastModified()
                    )
                )
                if (child.isDirectory) {
                    walk(child)
                }
            }
        }
        walk(root)
        result
    }

    suspend fun readFile(workspaceName: String, relativePath: String): String = withContext(Dispatchers.IO) {
        val file = resolveSafe(workspaceName, relativePath) ?: return@withContext ""
        if (!file.exists() || file.isDirectory) return@withContext ""
        file.readText(Charsets.UTF_8)
    }

    suspend fun writeFile(workspaceName: String, relativePath: String, content: String): Boolean = withContext(Dispatchers.IO) {
        val file = resolveSafe(workspaceName, relativePath) ?: return@withContext false
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        true
    }

    suspend fun createFolder(workspaceName: String, relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val dir = resolveSafe(workspaceName, relativePath) ?: return@withContext false
        dir.mkdirs()
    }

    suspend fun deleteFileOrFolder(workspaceName: String, relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val target = resolveSafe(workspaceName, relativePath) ?: return@withContext false
        if (target == getWorkspaceDir(workspaceName)) return@withContext false
        target.deleteRecursively()
    }

    suspend fun renameFile(workspaceName: String, oldRelPath: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        val oldFile = resolveSafe(workspaceName, oldRelPath) ?: return@withContext false
        val cleanName = newName.trim().replace("/", "").replace("..", "")
        if (cleanName.isBlank()) return@withContext false
        val newFile = File(oldFile.parentFile, cleanName)
        oldFile.renameTo(newFile)
    }

    suspend fun importFromUri(workspaceName: String, uri: Uri, targetFileName: String): Boolean = withContext(Dispatchers.IO) {
        val dest = resolveSafe(workspaceName, targetFileName) ?: return@withContext false
        dest.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return@withContext false
        true
    }

    suspend fun exportProjectZipToUri(workspaceName: String, destUri: Uri): Int = withContext(Dispatchers.IO) {
        val root = getWorkspaceDir(workspaceName)
        var count = 0
        context.contentResolver.openOutputStream(destUri)?.use { out ->
            ZipOutputStream(BufferedOutputStream(out)).use { zos ->
                val files = root.walkTopDown().filter { it.isFile }.toList()
                val buffer = ByteArray(4096)
                for (file in files) {
                    val entryName = file.relativeTo(root).path.replace('\\', '/')
                    zos.putNextEntry(ZipEntry(entryName))
                    BufferedInputStream(file.inputStream()).use { bis ->
                        while (true) {
                            val read = bis.read(buffer)
                            if (read <= 0) break
                            zos.write(buffer, 0, read)
                        }
                    }
                    zos.closeEntry()
                    count++
                }
            }
        }
        count
    }

    suspend fun exportSingleFileToUri(workspaceName: String, relativePath: String, destUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val src = resolveSafe(workspaceName, relativePath) ?: return@withContext false
        if (!src.exists() || src.isDirectory) return@withContext false
        context.contentResolver.openOutputStream(destUri)?.use { out ->
            src.inputStream().use { it.copyTo(out) }
        } ?: return@withContext false
        true
    }

    suspend fun buildWebPreviewHtml(workspaceName: String): String = withContext(Dispatchers.IO) {
        val html = readFile(workspaceName, "index.html").ifBlank {
            """
            <!DOCTYPE html>
            <html>
            <head><meta name="viewport" content="width=device-width,initial-scale=1"/></head>
            <body style="background:#070B14;color:#F1F5F9;font-family:sans-serif;padding:24px;">
              <h2>No index.html in '$workspaceName'</h2>
              <p>Ask Nexus AI Studio to build a web or SaaS app, or create <code>index.html</code> in Air Files.</p>
            </body>
            </html>
            """.trimIndent()
        }
        var composed = html

        val linkRegex = Regex("""<link\b[^>]*href=["']([^"']+\.css(?:\?[^"']*)?)["'][^>]*>""", RegexOption.IGNORE_CASE)
        composed = linkRegex.replace(composed) { match ->
            val href = match.groupValues[1].substringBefore("?").trimStart('.', '/')
            val cssFile = resolveSafe(workspaceName, href)
            val cssText = if (cssFile != null && cssFile.exists() && cssFile.isFile) cssFile.readText(Charsets.UTF_8) else ""
            if (cssText.isNotBlank()) "<style>\n$cssText\n</style>" else match.value
        }

        val scriptRegex = Regex("""<script\b[^>]*src=["']([^"']+\.js(?:\?[^"']*)?)["'][^>]*>\s*</script>""", RegexOption.IGNORE_CASE)
        composed = scriptRegex.replace(composed) { match ->
            val src = match.groupValues[1].substringBefore("?").trimStart('.', '/')
            val jsFile = resolveSafe(workspaceName, src)
            val jsText = if (jsFile != null && jsFile.exists() && jsFile.isFile) jsFile.readText(Charsets.UTF_8) else ""
            if (jsText.isNotBlank()) "<script>\n$jsText\n</script>" else match.value
        }

        composed
    }

    suspend fun scanWorkspaceErrors(workspaceName: String): List<CodeErrorItem> = withContext(Dispatchers.IO) {
        val errors = mutableListOf<CodeErrorItem>()
        val files = listFiles(workspaceName).filter { !it.isDirectory }
        for (item in files) {
            if (item.sizeBytes > 200_000) continue
            val content = readFile(workspaceName, item.relativePath)
            val lines = content.lines()
            when {
                item.name.endsWith(".json") -> {
                    try {
                        JSONObject(content)
                    } catch (e: Exception) {
                        errors.add(
                            CodeErrorItem(
                                filePath = item.relativePath,
                                line = 1,
                                severity = "ERROR",
                                message = "Invalid JSON: ${e.message ?: "Syntax error"}"
                            )
                        )
                    }
                }
                item.name.endsWith(".js") || item.name.endsWith(".ts") || item.name.endsWith(".kt") || item.name.endsWith(".css") -> {
                    var balance = 0
                    var parenBalance = 0
                    lines.forEachIndexed { idx, line ->
                        for (ch in line) {
                            when (ch) {
                                '{' -> balance++
                                '}' -> balance--
                                '(' -> parenBalance++
                                ')' -> parenBalance--
                            }
                        }
                        if (line.contains("TODO") || line.contains("FIXME")) {
                            errors.add(CodeErrorItem(item.relativePath, idx + 1, "WARN", "Unresolved ${if (line.contains("FIXME")) "FIXME" else "TODO"} marker"))
                        }
                        if (line.contains("sk-") || line.contains("AIzaSy")) {
                            errors.add(CodeErrorItem(item.relativePath, idx + 1, "ERROR", "Possible hardcoded secret detected — move to environment variable"))
                        }
                    }
                    if (balance != 0) {
                        errors.add(CodeErrorItem(item.relativePath, lines.size, "ERROR", "Unbalanced curly braces (delta: $balance)"))
                    }
                    if (parenBalance != 0) {
                        errors.add(CodeErrorItem(item.relativePath, lines.size, "WARN", "Unbalanced parentheses (delta: $parenBalance)"))
                    }
                }
                item.name.endsWith(".html") -> {
                    if (!content.contains("</html>", ignoreCase = true)) {
                        errors.add(CodeErrorItem(item.relativePath, lines.size, "WARN", "Missing closing </html> tag"))
                    }
                    if (!content.contains("<meta name=\"viewport\"", ignoreCase = true)) {
                        errors.add(CodeErrorItem(item.relativePath, 1, "WARN", "Missing mobile viewport meta tag"))
                    }
                }
            }
        }
        errors
    }

    private fun resolveSafe(workspaceName: String, relativePath: String): File? {
        val root = getWorkspaceDir(workspaceName).canonicalFile
        val cleaned = relativePath.trimStart('/').replace("..", "")
        if (cleaned.isBlank()) return null
        val candidate = File(root, cleaned).canonicalFile
        if (!candidate.path.startsWith(root.path)) return null
        return candidate
    }

    companion object {
        private val STARTER_SAAS_HTML = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>NexusFlow SaaS</title>
  <link rel="stylesheet" href="styles.css" />
</head>
<body>
  <main class="container">
    <span class="pill">LIVE SAAS WORKSPACE</span>
    <h1>NexusFlow SaaS</h1>
    <p>Full-stack AI workspace running locally in Nexus Builder.</p>
    <div class="stats">
      <div class="card"><strong id="users">1,420</strong><span>Active Users</span></div>
      <div class="card"><strong id="mrr">$18.4k</strong><span>Monthly MRR</span></div>
    </div>
    <button id="deployBtn" onclick="triggerPulse()">Simulate Deploy Pulse</button>
    <p id="status" class="status">Ready on mobile Linux sandbox</p>
  </main>
  <script src="app.js"></script>
</body>
</html>
""".trimIndent()

        private val STARTER_SAAS_CSS = """
body {
  margin: 0;
  font-family: system-ui, -apple-system, sans-serif;
  background: #070B14;
  color: #F1F5F9;
}
.container {
  max-width: 520px;
  margin: 0 auto;
  padding: 28px 20px;
}
.pill {
  display: inline-block;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(34, 211, 238, 0.14);
  color: #22D3EE;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.08em;
}
h1 { margin: 14px 0 8px; font-size: 28px; }
p { color: #94A3B8; line-height: 1.5; }
.stats { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin: 20px 0; }
.card {
  background: #111A2E;
  border: 1px solid #28385C;
  border-radius: 14px;
  padding: 16px;
}
.card strong { display: block; font-size: 22px; color: #22D3EE; }
.card span { font-size: 12px; color: #94A3B8; }
button {
  width: 100%;
  padding: 14px;
  border: none;
  border-radius: 12px;
  background: linear-gradient(135deg, #22D3EE, #10B981);
  color: #04121F;
  font-weight: 700;
  font-size: 15px;
}
.status { margin-top: 14px; font-size: 13px; color: #10B981; }
""".trimIndent()

        private val STARTER_SAAS_JS = """
let clicks = 0;
function triggerPulse() {
  clicks++;
  const status = document.getElementById('status');
  const users = document.getElementById('users');
  users.textContent = (1420 + clicks * 17).toLocaleString();
  status.textContent = 'Deployment #' + clicks + ' verified at ' + new Date().toLocaleTimeString();
}
""".trimIndent()

        private val STARTER_SERVER_JS = """
// Express-compatible SaaS API server blueprint
import http from 'node:http';

const server = http.createServer((req, res) => {
  if (req.url === '/api/health') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ status: 'healthy', runtime: 'nexus-linux' }));
    return;
  }
  res.writeHead(200, { 'Content-Type': 'text/plain' });
  res.end('Nexus SaaS API Ready');
});

server.listen(3000, () => console.log('Listening on :3000'));
""".trimIndent()

        private val STARTER_PACKAGE_JSON = """
{
  "name": "nexus-saas-starter",
  "version": "1.0.0",
  "type": "module",
  "scripts": {
    "start": "node server.js"
  }
}
""".trimIndent()

        private val STARTER_COMPOSE_KT = """
package com.example.generated

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun MainScreen() {
    var count by remember { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        Text("Nexus Compose Kit", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { count++ }) {
            Text("Build Count: ${'$'}count")
        }
    }
}
""".trimIndent()
    }
}
