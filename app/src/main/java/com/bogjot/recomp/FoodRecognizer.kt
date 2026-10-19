package com.bogjot.recomp

import android.content.Context
import android.graphics.BitmapFactory
import com.google.mlkit.common.model.LocalModel
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.custom.CustomImageLabelerOptions
import org.json.JSONArray
import org.json.JSONObject

/**
 * Recognises food on the current photo with Google's open AIY food classifier,
 * entirely on the phone: no internet and no account needed.
 */
object FoodRecognizer {
    private const val MODEL_PATH = "ml/food_v1.tflite"

    @Volatile
    private var labeler: ImageLabeler? = null

    fun available(context: Context): Boolean = try {
        context.assets.open(MODEL_PATH).close()
        true
    } catch (_: Exception) {
        false
    }

    private fun client(): ImageLabeler {
        labeler?.let { return it }
        val model = LocalModel.Builder().setAssetFilePath(MODEL_PATH).build()
        val options = CustomImageLabelerOptions.Builder(model)
            .setConfidenceThreshold(0.02f)
            .setMaxResultCount(10)
            .build()
        return ImageLabeling.getClient(options).also { labeler = it }
    }

    /** Calls [done] on the main thread with {"ok":true,"labels":[{"label","index","score"}]} or {"ok":false,"error"}. */
    fun recognize(context: Context, done: (JSONObject) -> Unit) {
        val bitmap = try {
            BitmapFactory.decodeFile(PhotoStore.currentFile(context).absolutePath)
        } catch (_: Throwable) {
            null
        }
        if (bitmap == null) {
            done(JSONObject().put("ok", false).put("error", "no_photo"))
            return
        }
        try {
            client().process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { labels ->
                    val list = JSONArray()
                    for (label in labels) {
                        list.put(
                            JSONObject()
                                .put("label", label.text)
                                .put("index", label.index)
                                .put("score", label.confidence.toDouble())
                        )
                    }
                    done(JSONObject().put("ok", true).put("labels", list))
                }
                .addOnFailureListener { e ->
                    done(JSONObject().put("ok", false).put("error", "failed").put("message", e.message ?: ""))
                }
        } catch (e: Exception) {
            done(JSONObject().put("ok", false).put("error", "failed").put("message", e.message ?: ""))
        }
    }
}
