package com.dwk.flowmoney

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal const val MAX_FIELD_CHARS = 120

internal data class GeminiCategorizationItem(
    val ref: Int,
    val merchant: String,
    val description: String?,
    val amountDollars: String,
    val accountName: String?,
    val city: String?,
    val state: String?,
    val categories: List<String>,
)

internal fun signedDollars(cents: Int): String {
    val sign = if (cents < 0) "-" else ""
    val abs = kotlin.math.abs(cents.toLong())
    return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
}

internal fun geminiField(value: String?): String? {
    val clipped = value?.trim()?.take(MAX_FIELD_CHARS).orEmpty()
    return clipped.takeIf { it.isNotBlank() }
}

internal fun buildRequestBody(
    items: List<GeminiCategorizationItem>,
    modelId: String = DEFAULT_GEMINI_MODEL.id,
): String {
    val instruction =
        "you are labelling US bank/credit-card statement lines; the description often carries a store number and CITY STATE; choose exactly one label from the provided list for each item; do not invent labels."
    val itemsJson = JSONArray()
    for (item in items) {
        itemsJson.put(
            JSONObject()
                .put("ref", item.ref)
                .put("merchant", item.merchant)
                .put("description", item.description ?: JSONObject.NULL)
                .put("amountDollars", item.amountDollars)
                .put("accountName", item.accountName ?: JSONObject.NULL)
                .put("city", item.city ?: JSONObject.NULL)
                .put("state", item.state ?: JSONObject.NULL)
                .put("categories", JSONArray(item.categories)),
        )
    }
    val prompt = instruction + "\n" + JSONObject().put("items", itemsJson).toString()
    val generationConfig =
        if (modelId == DEFAULT_GEMINI_MODEL.id) {
            // The request 1.1.8 sends every day; keep it byte for byte.
            JSONObject()
                .put("temperature", 0)
                .put("responseMimeType", "application/json")
                .put("responseSchema", categorySchema { it.uppercase() })
        } else {
            JSONObject().put(
                "responseFormat",
                JSONObject().put(
                    "text",
                    JSONObject().put("mimeType", "APPLICATION_JSON").put("schema", categorySchema { it }),
                ),
            )
        }
    // These models think at "high" by default, which is slow and costly for picking a label.
    if (modelId == "gemini-helium" || modelId.startsWith("gemini-4-")) {
        generationConfig.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
    }
    return JSONObject()
        .put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", prompt)),
                ),
            ),
        )
        .put("generationConfig", generationConfig)
        .toString()
}

private fun categorySchema(typeName: (String) -> String): JSONObject {
    fun typed(type: String) = JSONObject().put("type", typeName(type))
    val itemSchema =
        typed("object")
            .put(
                "properties",
                JSONObject()
                    .put("ref", typed("integer"))
                    .put("category", typed("string")),
            )
            .put("required", JSONArray().put("ref").put("category"))
    return typed("object")
        .put("properties", JSONObject().put("items", typed("array").put("items", itemSchema)))
        .put("required", JSONArray().put("items"))
}

/**
 * The usable labels by ref. An invented label, an unknown ref or a repeated ref is left out, or makes a
 * [strict] answer fail. "Other" is a valid answer that labels nothing.
 */
internal fun parseCategories(
    body: String,
    items: List<GeminiCategorizationItem>,
    strict: Boolean = false,
): Map<Int, String> {
    val known = items.associateBy { it.ref }
    return try {
        val candidate = JSONObject(body).getJSONArray("candidates").getJSONObject(0)
        if (candidate.optString("finishReason", "STOP") != "STOP") {
            throw GeminiException(GeminiFailure.BAD_RESPONSE)
        }
        val parts = candidate.getJSONObject("content").getJSONArray("parts")
        val text =
            (0 until parts.length())
                .map(parts::getJSONObject)
                .filterNot { it.optBoolean("thought") }
                .joinToString("") { it.optString("text") }
        val entries = JSONObject(text).getJSONArray("items")
        val valid =
            (0 until entries.length())
                .map(entries::getJSONObject)
                .groupBy({ it.typed<Int>("ref") }, { it.typed<String>("category") })
                .mapNotNull { (ref, answers) ->
                    val answer = answers.singleOrNull()
                    known[ref]?.categories?.firstOrNull { it.equals(answer, ignoreCase = true) }?.let { ref to it }
                }.toMap()
        val usable =
            if (strict) {
                entries.length() == items.size && valid.size == items.size
            } else {
                valid.isNotEmpty() || items.isEmpty()
            }
        if (!usable) throw GeminiException(GeminiFailure.BAD_RESPONSE)
        valid.filterValues { it != "Other" }
    } catch (_: JSONException) {
        throw GeminiException(GeminiFailure.BAD_RESPONSE)
    }
}

/** `getInt` and `getString` would convert 1.5 to 1 and 1 to "1". */
private inline fun <reified T> JSONObject.typed(name: String): T =
    get(name) as? T ?: throw GeminiException(GeminiFailure.BAD_RESPONSE)

private val PROBE_ITEM =
    GeminiCategorizationItem(
        ref = 1,
        merchant = "Example Corner Grocery",
        description = "EXAMPLE CORNER GROCERY #100 SPRINGFIELD",
        amountDollars = "-12.34",
        accountName = null,
        city = null,
        state = null,
        categories = CategoryCatalog.expenseCategories,
    )

internal class GeminiClient(
    private val openConnection: (URL) -> HttpURLConnection = { url -> url.openConnection() as HttpURLConnection },
) {
    suspend fun categorize(
        apiKey: String,
        items: List<GeminiCategorizationItem>,
        modelId: String = DEFAULT_GEMINI_MODEL.id,
        strict: Boolean = false,
    ): Map<Int, String> =
        withContext(Dispatchers.IO) {
            val body = buildRequestBody(items, modelId).toByteArray(StandardCharsets.UTF_8)
            parseCategories(
                request(URL("$MODELS_ENDPOINT/$modelId:generateContent"), apiKey, body, RESPONSE_BODY_LIMIT),
                items,
                strict,
            )
        }

    /** Sends one made-up purchase so a model is only saved after it has answered a real request. */
    suspend fun probe(
        apiKey: String,
        modelId: String,
    ) {
        categorize(apiKey, listOf(PROBE_ITEM), modelId, strict = true)
    }

    suspend fun listModels(apiKey: String): List<GeminiModel> =
        withContext(Dispatchers.IO) {
            val models = linkedMapOf<String, GeminiModel>()
            val seenTokens = mutableSetOf<String>()
            var pageToken: String? = null
            do {
                ensureActive()
                val query = pageToken?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
                val page =
                    parseModelPage(
                        request(URL("$MODELS_ENDPOINT?pageSize=1000$query"), apiKey, null, LIST_BODY_LIMIT),
                    )
                page.models.forEach { models.putIfAbsent(it.id, it) }
                pageToken = page.nextPageToken
                if (pageToken != null && (!seenTokens.add(pageToken) || seenTokens.size >= MAX_LIST_PAGES)) {
                    throw GeminiException(GeminiFailure.BAD_RESPONSE)
                }
            } while (pageToken != null)
            models.values.toList()
        }

    private fun request(
        url: URL,
        apiKey: String,
        body: ByteArray?,
        responseLimit: Int,
    ): String {
        // A header rejects other characters with an exception that quotes the key.
        if (apiKey.any { it !in '!'..'~' }) throw GeminiException(GeminiFailure.INVALID_KEY)
        var connection: HttpURLConnection? = null
        try {
            val open = openConnection(url).also { connection = it }
            open.instanceFollowRedirects = false
            open.connectTimeout = 15_000
            open.readTimeout = if (body == null) 30_000 else 90_000
            open.setRequestProperty("x-goog-api-key", apiKey)
            if (body != null) {
                open.requestMethod = "POST"
                open.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                open.doOutput = true
                open.setFixedLengthStreamingMode(body.size)
                open.outputStream.use { it.write(body) }
            }
            val code = open.responseCode
            if (code !in 200..299) throw GeminiException(httpFailure(code, open))
            return StrictUtf8Reader.read(open.inputStream, responseLimit, open.contentLengthLong)
        } catch (failure: GeminiException) {
            throw failure
        } catch (_: InputTooLargeException) {
            throw GeminiException(GeminiFailure.BAD_RESPONSE)
        } catch (_: MalformedUtf8Exception) {
            throw GeminiException(GeminiFailure.BAD_RESPONSE)
        } catch (_: IOException) {
            throw GeminiException(GeminiFailure.NETWORK)
        } finally {
            connection?.disconnect()
        }
    }

    private fun httpFailure(
        code: Int,
        connection: HttpURLConnection,
    ): GeminiFailure =
        when (code) {
            400 -> if (isInvalidKey(connection)) GeminiFailure.INVALID_KEY else GeminiFailure.UNSUPPORTED
            401 -> GeminiFailure.INVALID_KEY
            403, 404 -> GeminiFailure.MODEL_UNAVAILABLE
            402, 429 -> GeminiFailure.QUOTA
            else -> GeminiFailure.SERVICE
        }

    /** Google reports a bad key as HTTP 400; only the reason code is read, never its message. */
    private fun isInvalidKey(connection: HttpURLConnection): Boolean =
        try {
            val body = connection.errorStream?.let { StrictUtf8Reader.read(it, ERROR_BODY_LIMIT) }
            val details = body?.let { JSONObject(it).optJSONObject("error")?.optJSONArray("details") }
            details != null &&
                (0 until details.length()).any { details.optJSONObject(it)?.optString("reason") == "API_KEY_INVALID" }
        } catch (_: IOException) {
            false
        } catch (_: JSONException) {
            false
        }

    private companion object {
        const val MODELS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models"
        const val RESPONSE_BODY_LIMIT = 256 * 1024
        const val LIST_BODY_LIMIT = 2 * 1024 * 1024
        const val ERROR_BODY_LIMIT = 64 * 1024
        const val MAX_LIST_PAGES = 20
    }
}
