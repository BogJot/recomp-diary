package com.bogjot.recomp

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Sends a food photo to the Claude Messages API with the user's own API key. */
object ClaudeApi {
    private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
    private const val MODEL = "claude-sonnet-5-5"

    /** Returns {"ok":true,"text":...} or {"ok":false,"error":...,"message":...}. Runs network I/O: call off the main thread. */
    fun analyzePhoto(apiKey: String, photo: File, prompt: String): JSONObject {
        val image = Base64.encodeToString(photo.readBytes(), Base64.NO_WRAP)
        val content = JSONArray()
            .put(
                JSONObject()
                    .put("type", "image")
                    .put(
                        "source",
                        JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", image)
                    )
            )
            .put(JSONObject().put("type", "text").put("text", prompt))
        val body = JSONObject()
            .put("model", MODEL)
            .put("max_tokens", 1024)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 90_000
                doOutput = true
                setRequestProperty("content-type", "application/json")
                setRequestProperty("x-api-key", apiKey)
                setRequestProperty("anthropic-version", "2023-06-01")
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (status in 200..299) {
                val blocks = JSONObject(text).optJSONArray("content") ?: JSONArray()
                val answer = StringBuilder()
                for (i in 0 until blocks.length()) {
                    val block = blocks.optJSONObject(i) ?: continue
                    if (block.optString("type") == "text") answer.append(block.optString("text"))
                }
                JSONObject().put("ok", true).put("text", answer.toString())
            } else {
                val error = try {
                    JSONObject(text).optJSONObject("error")
                } catch (_: Exception) {
                    null
                }
                JSONObject()
                    .put("ok", false)
                    .put("status", status)
                    .put("error", error?.optString("type")?.takeIf { it.isNotEmpty() } ?: "http_$status")
                    .put("message", error?.optString("message") ?: "")
            }
        } catch (_: java.io.IOException) {
            JSONObject().put("ok", false).put("error", "network")
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", "failed").put("message", e.message ?: "")
        } finally {
            connection?.disconnect()
        }
    }
}
