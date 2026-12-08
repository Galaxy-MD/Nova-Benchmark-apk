package com.novamark.omega.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class LeaderboardEntry(
    val player: String,
    val device: String,
    val cpu: String,
    val scenario: String,
    val score: Int
)

object LeaderboardClient {
    // Remplace par l'URL exacte de ton Cloudflare Worker / Pages endpoint
    private const val CLOUDFLARE_BASE_URL = "https://novamark-relay.matheo-devos71.workers.dev/"
    private const val PREFS_NAME = "novamark_local_scores"
    private const val KEY_CACHE = "cached_entries_json"

    private fun isPlaceholderUrl(): Boolean =
        CLOUDFLARE_BASE_URL.contains("ton-domaine", ignoreCase = true)

    fun loadLocalCache(context: Context): List<LeaderboardEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CACHE, "[]") ?: "[]"
        return parseEntries(raw).sortedByDescending { it.score }
    }

    private fun saveLocalCache(context: Context, entries: List<LeaderboardEntry>) {
        val arr = JSONArray()
        entries.take(30).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("player", item.player)
                    put("device", item.device)
                    put("cpu", item.cpu)
                    put("scenario", item.scenario)
                    put("score", item.score)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CACHE, arr.toString())
            .apply()
    }

    private fun parseEntries(jsonText: String): List<LeaderboardEntry> {
        return runCatching {
            val arr = JSONArray(jsonText)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        LeaderboardEntry(
                            player = obj.optString("player", "Player"),
                            device = obj.optString("device", "Android"),
                            cpu = obj.optString("cpu", "ARM"),
                            scenario = obj.optString("scenario", "VORTEX"),
                            score = obj.optInt("score", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun submitScore(context: Context, entry: LeaderboardEntry): Result<String> =
        withContext(Dispatchers.IO) {
            val updatedLocal = (listOf(entry) + loadLocalCache(context))
                .sortedByDescending { it.score }
            saveLocalCache(context, updatedLocal)

            if (isPlaceholderUrl()) {
                return@withContext Result.success("Enregistré en local (configure CLOUDFLARE_BASE_URL pour le cloud)")
            }

            runCatching {
                val url = URL("$CLOUDFLARE_BASE_URL/scores")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

                val payload = JSONObject().apply {
                    put("player", entry.player)
                    put("device", entry.device)
                    put("cpu", entry.cpu)
                    put("scenario", entry.scenario)
                    put("score", entry.score)
                }.toString()

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload)
                    writer.flush()
                }

                val code = conn.responseCode
                conn.disconnect()
                if (code !in 200..299) {
                    error("HTTP $code")
                }
                "Publié sur Cloudflare"
            }
        }

    suspend fun fetchTopScores(context: Context): Result<List<LeaderboardEntry>> =
        withContext(Dispatchers.IO) {
            val local = loadLocalCache(context)
            if (isPlaceholderUrl()) {
                return@withContext Result.success(local)
            }

            runCatching {
                val url = URL("$CLOUDFLARE_BASE_URL/scores")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                }

                val code = conn.responseCode
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                conn.disconnect()

                if (code !in 200..299) {
                    error("HTTP $code")
                }

                val remote = parseEntries(body).sortedByDescending { it.score }
                saveLocalCache(context, remote)
                remote
            }.recoverCatching { err ->
                if (local.isNotEmpty()) local else throw err
            }
        }
}
