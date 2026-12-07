package io.github.johnrocky.hfmodels.samples.look

import org.json.JSONArray
import org.json.JSONObject

/** One box a model returned: its label and its corners as fractions of the picture's width and height. */
data class Box(val label: String, val x1: Float, val y1: Float, val x2: Float, val y2: Float)

/**
 * Reads the boxes in a detection answer. The prompt is the one the LFM2.5-VL model cards give
 * ([prompt]); the models answer with a JSON array of `{"label": …, "bbox": [x1, y1, x2, y2]}`:
 *
 * - LFM2.5-VL-450M and -1.6B give fractions of the picture (0 to 1), as the prompt asks.
 * - LFM2.5-VL-3B gives thousandths (0 to 1000) and sometimes names the key `bbox_2d`.
 *
 * A box whose numbers go above 1.5 is read as thousandths. An answer cut off by the token limit (a model that
 * repeats one box until it stops) is read up to its last complete object. A box that is repeated, empty, outside
 * the picture or not four numbers is left out. No Android types: the JVM tests run it.
 */
object Boxes {
    fun prompt(query: String): String =
        "Detect all instances of: $query. Response must be a JSON array: " +
            "[{\"label\": ..., \"bbox\": [x1, y1, x2, y2]}, ...]. Coordinates are normalized to [0,1]."

    fun parse(answer: String): List<Box> {
        val objects = objects(answer)
        val out = LinkedHashSet<Box>()
        for (o in objects) {
            val arr = o.optJSONArray("bbox") ?: o.optJSONArray("bbox_2d") ?: continue
            if (arr.length() != 4) continue
            val v = FloatArray(4)
            var ok = true
            for (i in 0 until 4) {
                val d = arr.optDouble(i, Double.NaN)
                if (d.isNaN()) { ok = false; break }
                v[i] = d.toFloat()
            }
            if (!ok) continue
            val scale = if (v.any { it > 1.5f }) 1000f else 1f
            val x1 = (minOf(v[0], v[2]) / scale).coerceIn(0f, 1f)
            val y1 = (minOf(v[1], v[3]) / scale).coerceIn(0f, 1f)
            val x2 = (maxOf(v[0], v[2]) / scale).coerceIn(0f, 1f)
            val y2 = (maxOf(v[1], v[3]) / scale).coerceIn(0f, 1f)
            if (x2 - x1 < 0.005f || y2 - y1 < 0.005f) continue
            out += Box(o.optString("label", ""), x1, y1, x2, y2)
        }
        return out.toList()
    }

    /** The complete `{…}` objects of the answer, in order, whether or not the array around them was closed. */
    private fun objects(answer: String): List<JSONObject> {
        val start = answer.indexOf('[')
        if (start >= 0) {
            val end = answer.lastIndexOf(']')
            if (end > start) runCatching { JSONArray(answer.substring(start, end + 1)) }.getOrNull()?.let { a ->
                return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            }
        }
        // Not a closed array: take each balanced object.
        val list = ArrayList<JSONObject>()
        var depth = 0
        var from = -1
        var inString = false
        var escaped = false
        for ((i, c) in answer.withIndex()) {
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> { if (depth == 0) from = i; depth++ }
                '}' -> if (depth > 0) {
                    depth--
                    if (depth == 0 && from >= 0) runCatching { JSONObject(answer.substring(from, i + 1)) }.getOrNull()?.let(list::add)
                }
            }
        }
        return list
    }
}
