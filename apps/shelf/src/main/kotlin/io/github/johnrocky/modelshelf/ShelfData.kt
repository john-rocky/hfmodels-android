package io.github.johnrocky.modelshelf

import io.github.johnrocky.hfmodels.ModelRef
import io.github.johnrocky.hfmodels.catalog.Catalog
import java.time.LocalDate
import org.json.JSONArray

enum class Task(val title: String, val modelId: String, val modelName: String, val purpose: String) {
    Talk("Talk", "litert-community/LFM3-1.7B-LiteRT", "LFM3-1.7B", "Ask questions and work through ideas."),
    Look("Look", "litert-community/MiniCPM-V-4.7-1B", "MiniCPM-V-4.7-1B", "Read signs and answer questions about photos."),
    Listen("Listen", "mlboydaisuke/parakeet-tdt-0.6b-v3-8s-LiteRT", "Parakeet TDT 0.6B v3 (8 s)", "Dictate, and the text fills in live."),
    Speak("Read to me", "litert-community/Kokoro-82M", "Kokoro-82M", "Hear your text in an English voice."),
}

data class Offer(
    val task: Task,
    /** Pinned to the catalog's commit: the Hub's newest descriptor may not cover this runtime yet. */
    val ref: ModelRef,
    val bytes: Long,
    val hashes: Set<String>,
    val licence: String,
    val licenceUrl: String,
    val phones: List<String>,
)

fun catalogOffers(catalog: Catalog, variants: Map<Task, String> = emptyMap()): Map<Task, Offer> = Task.entries.associateWith { task ->
    val entry = requireNotNull(catalog.defaultBinding(task.modelId))
    val variant = requireNotNull(entry.descriptor.variant(variants[task]))
    val licence = requireNotNull(entry.descriptor.license)
    Offer(
        task, ModelRef(task.modelId, revision = entry.modelCommit, variant = variant.id),
        variant.files.sumOf { it.bytes }, variant.files.map { it.sha256 }.toSet(),
        when (licence.id) {
            "lfm-1.0" -> "LFM Open License v1.0"
            "apache-2.0" -> "Apache 2.0"
            "cc-by-4.0" -> "CC BY 4.0"
            else -> licence.id
        }, requireNotNull(licence.url),
        variant.profiles.flatMap { it.verification }.filter { it.result == "PASS" }
            .map { it.device }.distinct().sorted(),
    )
}

val talkExamples = listOf(
    "Write a two-sentence text to my landlord: the kitchen tap drips.",
    "Make this polite, in one sentence: send me the report today.",
    "Shorten this for a text message: I will be arriving approximately ten minutes late.",
)

data class PhotoExample(val file: String, val label: String, val question: String)
val photoExamples = listOf(
    PhotoExample("sign.webp", "Grass sign", "What does this sign say?"),
    PhotoExample("object.jpg", "Chess", "What game is this? Answer in one sentence."),
    PhotoExample("scene.jpg", "Coast", "What kind of building is this? Answer in one sentence."),
)

data class WallEntry(
    val task: Task,
    val modelId: String,
    val variant: String,
    val question: String,
    val photo: PhotoExample?,
    val answer: String,
    val phone: String?,
    val backend: String?,
    val date: LocalDate,
)

fun readWall(json: String): List<WallEntry> {
    val rows = JSONArray(json)
    return List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val task = Task.valueOf(row.getString("task"))
        val input = row.getJSONObject("input")
        val answer = row.getString("recorded_answer")
        val photo = if (task == Task.Look) photoExamples.single { it.file == input.getString("photo") } else null
        val phone = row.optString("phone").takeIf { it.isNotBlank() }
        val backend = row.optString("backend").takeIf { it.isNotBlank() }
        val modelId = row.getString("model_id").also { require(it == task.modelId) }
        require(answer.isBlank() || (phone != null && backend != null))
        WallEntry(task, modelId, row.getString("variant"), input.getString("question"), photo,
            answer, phone, backend, LocalDate.parse(row.getString("date")))
    }.sortedByDescending { it.date }
}
