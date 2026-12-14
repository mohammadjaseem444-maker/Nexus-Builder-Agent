package com.example.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSource(
    val title: String,
    val snippet: String,
    val url: String
)

class WebSearchService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun search(query: String): List<WebSource> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val results = mutableListOf<WebSource>()

        // 1. DuckDuckGo Instant Answer API
        runCatching {
            val ddgUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
            val req = Request.Builder()
                .url(ddgUrl)
                .header("User-Agent", "NexusBuilder/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val json = JSONObject(body)
                        val abstractText = json.optString("AbstractText")
                        val abstractUrl = json.optString("AbstractURL")
                        val heading = json.optString("Heading").ifBlank { cleanQuery }
                        if (abstractText.isNotBlank() && abstractUrl.isNotBlank()) {
                            results.add(WebSource(heading, abstractText, abstractUrl))
                        }
                        val related = json.optJSONArray("RelatedTopics")
                        if (related != null) {
                            for (i in 0 until minOf(related.length(), 4)) {
                                val item = related.optJSONObject(i) ?: continue
                                val text = item.optString("Text")
                                val firstUrl = item.optString("FirstURL")
                                if (text.isNotBlank() && firstUrl.isNotBlank()) {
                                    results.add(
                                        WebSource(
                                            title = text.substringBefore(" - ").take(60),
                                            snippet = text,
                                            url = firstUrl
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Wikipedia OpenSearch fallback/supplement
        if (results.size < 3) {
            runCatching {
                val wikiUrl = "https://en.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=3&format=json"
                val req = Request.Builder()
                    .url(wikiUrl)
                    .header("User-Agent", "NexusBuilder/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val arr = JSONArray(body)
                        if (arr.length() >= 4) {
                            val titles = arr.getJSONArray(1)
                            val descriptions = arr.getJSONArray(2)
                            val urls = arr.getJSONArray(3)
                            for (i in 0 until titles.length()) {
                                val title = titles.optString(i)
                                val desc = descriptions.optString(i).ifBlank { "Reference article on $title" }
                                val url = urls.optString(i)
                                if (title.isNotBlank() && url.isNotBlank()) {
                                    results.add(WebSource(title, desc, url))
                                }
                            }
                        }
                    }
                }
            }
        }

        results.distinctBy { it.url }.take(5)
    }
}
