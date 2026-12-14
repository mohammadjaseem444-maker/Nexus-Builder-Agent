package com.example.data.ai

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.local.WorkspaceManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class RuntimeTestResult(
    val workspaceName: String,
    val projectType: String, // "WEB_APP" | "ANDROID_COMPOSE" | "BACKEND_SCRIPT"
    val passed: Boolean,
    val consoleErrors: List<String>,
    val warnings: List<String>,
    val domSummary: String,
    val interactionReport: String,
    val durationMs: Long
) {
    fun toToolReport(): String = buildString {
        appendLine("RUNTIME TEST RESULT [${if (passed) "PASSED" else "FAILED"}] ($projectType, ${durationMs}ms)")
        appendLine("DOM/Structure: $domSummary")
        if (interactionReport.isNotBlank()) {
            appendLine("Interaction Check: $interactionReport")
        }
        if (consoleErrors.isNotEmpty()) {
            appendLine("Runtime Errors (${consoleErrors.size}):")
            consoleErrors.forEach { appendLine("  - $it") }
        } else {
            appendLine("Runtime Errors: 0")
        }
        if (warnings.isNotEmpty()) {
            appendLine("Warnings (${warnings.size}):")
            warnings.forEach { appendLine("  - $it") }
        }
    }.trim()
}

class AppRuntimeTester(
    private val context: Context,
    private val workspaceManager: WorkspaceManager
) {
    suspend fun runWorkspaceTest(
        workspaceName: String,
        clickSelector: String = ""
    ): RuntimeTestResult {
        val start = System.currentTimeMillis()
        val files = workspaceManager.listFiles(workspaceName).filter { !it.isDirectory }
        val hasHtml = files.any { it.name.endsWith(".html", ignoreCase = true) }

        if (!hasHtml) {
            return verifyNonWebWorkspace(workspaceName, files.map { it.relativePath }, start)
        }

        val composedHtml = workspaceManager.buildWebPreviewHtml(workspaceName)
        val staticIssues = workspaceManager.scanWorkspaceErrors(workspaceName)
        val missingLocalRefs = findMissingLocalAssets(workspaceName, composedHtml, files.map { it.relativePath })

        val runtimeBundle = runHeadlessWebViewTest(composedHtml, clickSelector)
        val allErrors = (runtimeBundle.errors + missingLocalRefs + staticIssues.filter { it.severity == "ERROR" }.map {
            "${it.filePath}:${it.line} ${it.message}"
        }).distinct()
        val allWarnings = (runtimeBundle.warnings + staticIssues.filter { it.severity != "ERROR" }.map {
            "${it.filePath}:${it.line} ${it.message}"
        }).distinct()

        val passed = allErrors.isEmpty() && !runtimeBundle.isBlankScreen
        return RuntimeTestResult(
            workspaceName = workspaceName,
            projectType = "WEB_APP",
            passed = passed,
            consoleErrors = if (runtimeBundle.isBlankScreen && allErrors.isEmpty()) {
                listOf("Blank screen detected: rendered body text & visible content length is 0.")
            } else allErrors,
            warnings = allWarnings,
            domSummary = runtimeBundle.domSummary,
            interactionReport = runtimeBundle.interactionReport,
            durationMs = System.currentTimeMillis() - start
        )
    }

    private suspend fun findMissingLocalAssets(
        workspaceName: String,
        html: String,
        existingPaths: List<String>
    ): List<String> {
        val missing = mutableListOf<String>()
        val refRegex = Regex("""(?:src|href)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val normalized = existingPaths.map { it.trimStart('/') }.toSet()

        for (m in refRegex.findAll(html)) {
            val rawRef = m.groupValues[1].trim()
            if (rawRef.isBlank() ||
                rawRef.startsWith("http://") ||
                rawRef.startsWith("https://") ||
                rawRef.startsWith("data:") ||
                rawRef.startsWith("#") ||
                rawRef.startsWith("mailto:") ||
                rawRef.startsWith("tel:")
            ) continue
            val cleanRef = rawRef.substringBefore("?").substringBefore("#").trimStart('.', '/')
            if (cleanRef.isNotBlank() && cleanRef !in normalized) {
                missing.add("Missing workspace asset referenced in HTML: '$rawRef'")
            }
        }
        return missing
    }

    private data class WebViewProbeOutput(
        val errors: List<String>,
        val warnings: List<String>,
        val domSummary: String,
        val interactionReport: String,
        val isBlankScreen: Boolean
    )

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runHeadlessWebViewTest(
        rawHtml: String,
        clickSelector: String
    ): WebViewProbeOutput = withContext(Dispatchers.Main) {
        val consoleErrors = mutableListOf<String>()
        val consoleWarnings = mutableListOf<String>()
        val pageFinished = CompletableDeferred<Unit>()

        // Inject lightweight error listener right after <head> or at start so early JS throws are caught
        val probeBootstrap = """
            <script>
            window.__nexusErrors = [];
            window.addEventListener('error', function(e) {
              window.__nexusErrors.push('Uncaught Error: ' + (e.message || 'unknown') + ' (line ' + (e.lineno || 0) + ')');
            });
            window.addEventListener('unhandledrejection', function(e) {
              window.__nexusErrors.push('Unhandled Promise: ' + (e.reason && e.reason.message ? e.reason.message : String(e.reason)));
            });
            </script>
        """.trimIndent()

        val instrumentedHtml = if (rawHtml.contains("<head>", ignoreCase = true)) {
            rawHtml.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>\n$probeBootstrap")
        } else {
            probeBootstrap + "\n" + rawHtml
        }

        val webView = WebView(context)
        try {
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.allowFileAccess = false
            // Mobile viewport dimensions for responsive layout verification
            webView.layout(0, 0, 1080, 1920)

            webView.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                    if (cm != null) {
                        val lineInfo = "${cm.message()} (line ${cm.lineNumber()})"
                        when (cm.messageLevel()) {
                            ConsoleMessage.MessageLevel.ERROR -> consoleErrors.add("console.error: $lineInfo")
                            ConsoleMessage.MessageLevel.WARNING -> consoleWarnings.add("console.warn: $lineInfo")
                            else -> Unit
                        }
                    }
                    return true
                }
            }

            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!pageFinished.isCompleted) pageFinished.complete(Unit)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        consoleErrors.add("Main frame load error: ${error?.description}")
                    }
                }
            }

            webView.loadDataWithBaseURL(
                "https://nexus.local/",
                instrumentedHtml,
                "text/html",
                "UTF-8",
                null
            )

            withTimeoutOrNull(4500L) { pageFinished.await() }
            delay(280L)

            val escapedSelector = clickSelector.replace("'", "\\'")
            val inspectScript = """
                (function() {
                  var beforeText = (document.body ? document.body.innerText : '').trim();
                  var buttons = document.querySelectorAll('button, [role="button"], input[type="submit"]').length;
                  var inputs = document.querySelectorAll('input, textarea, select').length;
                  var links = document.querySelectorAll('a').length;
                  var docW = document.documentElement ? document.documentElement.scrollWidth : 0;
                  var winW = window.innerWidth || 390;
                  var overflowPx = Math.max(0, docW - winW);
                  var clickMsg = 'No clickable button found';
                  var targetEl = '$escapedSelector' ? document.querySelector('$escapedSelector') : document.querySelector('button, [role="button"]');
                  if (targetEl) {
                    var label = (targetEl.innerText || targetEl.id || targetEl.tagName || 'btn').trim().slice(0, 32);
                    try {
                      targetEl.click();
                      var afterText = (document.body ? document.body.innerText : '').trim();
                      var changed = afterText !== beforeText;
                      clickMsg = 'Clicked "' + label + '" -> OK' + (changed ? ' (DOM updated)' : '');
                    } catch (err) {
                      window.__nexusErrors.push('Click crash on "' + label + '": ' + err.message);
                      clickMsg = 'Clicked "' + label + '" -> CRASH: ' + err.message;
                    }
                  }
                  return JSON.stringify({
                    title: document.title || '(untitled)',
                    textLen: beforeText.length,
                    htmlLen: document.body ? document.body.innerHTML.length : 0,
                    buttons: buttons,
                    inputs: inputs,
                    links: links,
                    overflowPx: overflowPx,
                    errors: window.__nexusErrors || [],
                    clickMsg: clickMsg
                  });
                })();
            """.trimIndent()

            val evalDeferred = CompletableDeferred<String>()
            webView.evaluateJavascript(inspectScript) { res ->
                if (!evalDeferred.isCompleted) evalDeferred.complete(res ?: "{}")
            }
            val rawJson = withTimeoutOrNull(2500L) { evalDeferred.await() } ?: "{}"
            val unquoted = unquoteJsString(rawJson)
            val json = runCatching { JSONObject(unquoted) }.getOrNull() ?: JSONObject()

            val jsErrArr = json.optJSONArray("errors")
            if (jsErrArr != null) {
                for (i in 0 until jsErrArr.length()) {
                    val err = jsErrArr.optString(i)
                    if (err.isNotBlank()) consoleErrors.add(err)
                }
            }

            val textLen = json.optInt("textLen", 0)
            val htmlLen = json.optInt("htmlLen", 0)
            val overflowPx = json.optInt("overflowPx", 0)
            if (overflowPx > 12) {
                consoleWarnings.add("Mobile layout horizontal overflow detected (+${overflowPx}px wider than viewport)")
            }

            val domSummary = "Title='${json.optString("title")}', renderedChars=$textLen, " +
                "buttons=${json.optInt("buttons")}, inputs=${json.optInt("inputs")}, links=${json.optInt("links")}, overflow=${overflowPx}px"
            val interactionReport = json.optString("clickMsg", "Checked")

            return@withContext WebViewProbeOutput(
                errors = consoleErrors.distinct(),
                warnings = consoleWarnings.distinct(),
                domSummary = domSummary,
                interactionReport = interactionReport,
                isBlankScreen = (textLen == 0 && htmlLen < 20)
            )
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private suspend fun verifyNonWebWorkspace(
        workspaceName: String,
        paths: List<String>,
        startMs: Long
    ): RuntimeTestResult {
        val issues = workspaceManager.scanWorkspaceErrors(workspaceName)
        val isAndroid = paths.any { it.endsWith(".kt") || it.endsWith(".kts") }
        val errors = issues.filter { it.severity == "ERROR" }.map { "${it.filePath}:${it.line} — ${it.message}" }.toMutableList()
        val warnings = issues.filter { it.severity != "ERROR" }.map { "${it.filePath}:${it.line} — ${it.message}" }.toMutableList()

        if (isAndroid) {
            val hasComposeEntry = paths.any { it.endsWith(".kt") }
            if (!hasComposeEntry) {
                errors.add("No Kotlin source files found in Android workspace.")
            }
            warnings.add("On-device static verification ran (full Gradle APK compilation runs via GitHub Actions CI).")
        }

        return RuntimeTestResult(
            workspaceName = workspaceName,
            projectType = if (isAndroid) "ANDROID_COMPOSE" else "BACKEND_SCRIPT",
            passed = errors.isEmpty(),
            consoleErrors = errors,
            warnings = warnings,
            domSummary = "${paths.size} workspace file(s) inspected (${paths.take(5).joinToString(", ")})",
            interactionReport = if (isAndroid) "Static Kotlin/Compose & syntax verification completed" else "Syntax & structure verification completed",
            durationMs = System.currentTimeMillis() - startMs
        )
    }

    private fun unquoteJsString(raw: String): String {
        val t = raw.trim()
        if (t.length >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            return runCatching {
                JSONObject("{\"v\":$t}").getString("v")
            }.getOrDefault(t.removeSurrounding("\""))
        }
        return t
    }
}
