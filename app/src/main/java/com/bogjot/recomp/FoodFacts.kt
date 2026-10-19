package com.bogjot.recomp

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Looks up packaged food by barcode in the open Open Food Facts database. */
object FoodFacts {
    private const val FIELDS =
        "code,product_name,product_name_ru,product_name_en,generic_name,brands,nutriments,serving_quantity"
    private const val USER_AGENT = "RecompDiary/1.0 (Android; github.com/BogJot/recomp-diary)"

    /**
     * Returns {"ok":true,"code","name","brand","kcal","p","f","c","serving"} with values per 100 g
     * (null when the database has no number), or {"ok":false,"code","error":"not_found"|"network"|"bad_code"}.
     * Runs network I/O: call off the main thread.
     */
    fun lookup(rawCode: String): JSONObject {
        val code = rawCode.filter { it.isDigit() }
        if (code.length < 6) return JSONObject().put("ok", false).put("code", code).put("error", "bad_code")

        var connection: HttpURLConnection? = null
        return try {
            val url = URL("https://world.openfoodfacts.org/api/v2/product/$code.json?fields=$FIELDS")
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = try {
                JSONObject(text)
            } catch (_: Exception) {
                JSONObject()
            }
            val product = json.optJSONObject("product")
            if (status == 404 || json.optInt("status", 0) != 1 || product == null) {
                return JSONObject().put("ok", false).put("code", code).put("error", "not_found")
            }
            if (status !in 200..299) {
                return JSONObject().put("ok", false).put("code", code).put("error", "network")
            }

            val nutriments = product.optJSONObject("nutriments") ?: JSONObject()
            var kcal = number(nutriments, "energy-kcal_100g")
            if (kcal == null) number(nutriments, "energy_100g")?.let { kcal = it / 4.184 }

            val name = listOf("product_name_ru", "product_name", "generic_name", "product_name_en")
                .map { product.optString(it).trim() }
                .firstOrNull { it.isNotEmpty() } ?: ""
            val brand = product.optString("brands").split(",").firstOrNull()?.trim() ?: ""

            JSONObject()
                .put("ok", true)
                .put("code", code)
                .put("name", name)
                .put("brand", brand)
                .put("kcal", kcal ?: JSONObject.NULL)
                .put("p", number(nutriments, "proteins_100g") ?: JSONObject.NULL)
                .put("f", number(nutriments, "fat_100g") ?: JSONObject.NULL)
                .put("c", number(nutriments, "carbohydrates_100g") ?: JSONObject.NULL)
                .put("serving", number(product, "serving_quantity") ?: JSONObject.NULL)
        } catch (_: Exception) {
            JSONObject().put("ok", false).put("code", code).put("error", "network")
        } finally {
            connection?.disconnect()
        }
    }

    private fun number(obj: JSONObject, key: String): Double? {
        val value = when (val raw = obj.opt(key)) {
            is Number -> raw.toDouble()
            is String -> raw.replace(',', '.').trim().toDoubleOrNull()
            else -> null
        }
        return value?.takeIf { !it.isNaN() && !it.isInfinite() && it >= 0 }
    }
}
