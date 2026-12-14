package com.example.data.connectors

import android.util.Base64
import com.example.data.local.WorkspaceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GitHubRepoItem(
    val fullName: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val htmlUrl: String
)

data class GitHubAccountStatus(
    val username: String,
    val repos: List<GitHubRepoItem>
)

data class GitHubWorkflowStatus(
    val latestStatus: String,
    val latestConclusion: String,
    val runUrl: String,
    val latestReleaseApkUrl: String = ""
)

class GitHubConnectorService(
    private val workspaceManager: WorkspaceManager
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyAndFetchRepos(token: String): GitHubAccountStatus = withContext(Dispatchers.IO) {
        val clean = token.trim()
        require(clean.isNotBlank()) { "GitHub Personal Access Token is required." }

        val userReq = Request.Builder()
            .url("https://api.github.com/user")
            .header("Authorization", "Bearer $clean")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "NexusBuilder-Android")
            .build()

        val username = client.newCall(userReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(body).optString("message") }.getOrNull()
                throw IllegalStateException("GitHub auth failed (${resp.code}): ${msg ?: "Invalid token"}")
            }
            JSONObject(body).optString("login").ifBlank { "github-user" }
        }

        val reposReq = Request.Builder()
            .url("https://api.github.com/user/repos?sort=updated&per_page=25")
            .header("Authorization", "Bearer $clean")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "NexusBuilder-Android")
            .build()

        val repos = client.newCall(reposReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return@use emptyList()
            val arr = JSONArray(body)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                GitHubRepoItem(
                    fullName = obj.optString("full_name"),
                    isPrivate = obj.optBoolean("private", false),
                    defaultBranch = obj.optString("default_branch", "main"),
                    htmlUrl = obj.optString("html_url")
                )
            }
        }

        GitHubAccountStatus(username = username, repos = repos)
    }

    suspend fun createRepo(token: String, repoName: String, isPrivate: Boolean): GitHubRepoItem =
        withContext(Dispatchers.IO) {
            val clean = token.trim()
            val payload = JSONObject().apply {
                put("name", repoName.trim().replace(" ", "-"))
                put("private", isPrivate)
                put("auto_init", true)
                put("description", "Built with Nexus Builder Android")
            }
            val req = Request.Builder()
                .url("https://api.github.com/user/repos")
                .header("Authorization", "Bearer $clean")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "NexusBuilder-Android")
                .post(payload.toString().toRequestBody(jsonType))
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { JSONObject(body).optString("message") }.getOrNull()
                    throw IllegalStateException("Repo create failed: ${msg ?: resp.code}")
                }
                val obj = JSONObject(body)
                GitHubRepoItem(
                    fullName = obj.optString("full_name"),
                    isPrivate = obj.optBoolean("private", false),
                    defaultBranch = obj.optString("default_branch", "main"),
                    htmlUrl = obj.optString("html_url")
                )
            }
        }

    suspend fun pushWorkspaceFiles(
        token: String,
        ownerRepo: String,
        workspaceName: String,
        commitMessage: String = "Push from Nexus Builder"
    ): Int = withContext(Dispatchers.IO) {
        val clean = token.trim()
        val files = workspaceManager.listFiles(workspaceName)
            .filter { !it.isDirectory && it.sizeBytes <= 250_000L && !it.relativePath.startsWith(".git/") }
            .take(35)

        var pushed = 0
        for (item in files) {
            val content = workspaceManager.readFile(workspaceName, item.relativePath)
            val b64 = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val apiUrl = "https://api.github.com/repos/$ownerRepo/contents/${item.relativePath}"

            val existingSha = runCatching {
                val getReq = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer $clean")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "NexusBuilder-Android")
                    .build()
                client.newCall(getReq).execute().use { r ->
                    if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()).optString("sha") else ""
                }
            }.getOrDefault("")

            val putPayload = JSONObject().apply {
                put("message", commitMessage)
                put("content", b64)
                if (existingSha.isNotBlank()) put("sha", existingSha)
            }

            val putReq = Request.Builder()
                .url(apiUrl)
                .header("Authorization", "Bearer $clean")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "NexusBuilder-Android")
                .put(putPayload.toString().toRequestBody(jsonType))
                .build()

            client.newCall(putReq).execute().use { r ->
                if (!r.isSuccessful) {
                    val err = runCatching { JSONObject(r.body?.string().orEmpty()).optString("message") }.getOrNull()
                    throw IllegalStateException("Failed pushing ${item.relativePath}: ${err ?: r.code}")
                }
                pushed++
            }
        }
        pushed
    }

    suspend fun fetchActionsAndRelease(token: String, ownerRepo: String): GitHubWorkflowStatus =
        withContext(Dispatchers.IO) {
            val clean = token.trim()
            val runsReq = Request.Builder()
                .url("https://api.github.com/repos/$ownerRepo/actions/runs?per_page=1")
                .header("Authorization", "Bearer $clean")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "NexusBuilder-Android")
                .build()

            var status = "No runs yet"
            var conclusion = ""
            var runUrl = "https://github.com/$ownerRepo/actions"
            client.newCall(runsReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val runs = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs")
                    if (runs != null && runs.length() > 0) {
                        val first = runs.getJSONObject(0)
                        status = first.optString("status", "unknown")
                        conclusion = first.optString("conclusion", "")
                        runUrl = first.optString("html_url", runUrl)
                    }
                }
            }

            val relReq = Request.Builder()
                .url("https://api.github.com/repos/$ownerRepo/releases/latest")
                .header("Authorization", "Bearer $clean")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "NexusBuilder-Android")
                .build()

            var apkUrl = ""
            client.newCall(relReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val assets = JSONObject(resp.body?.string().orEmpty()).optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val asset = assets.getJSONObject(i)
                            val dl = asset.optString("browser_download_url")
                            if (dl.endsWith(".apk", ignoreCase = true)) {
                                apkUrl = dl
                                break
                            }
                        }
                    }
                }
            }

            GitHubWorkflowStatus(
                latestStatus = status,
                latestConclusion = conclusion,
                runUrl = runUrl,
                latestReleaseApkUrl = apkUrl
            )
        }
}
