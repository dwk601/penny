package com.dwk.flowmoney

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal data class GeminiModel(
    val id: String,
    val name: String,
)

internal val DEFAULT_GEMINI_MODEL = GeminiModel("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite")

/** [code] is persisted in the run status; never rename one. */
internal enum class GeminiFailure(
    val code: String,
) {
    INVALID_KEY("invalid_key"),
    MODEL_UNAVAILABLE("model_unavailable"),
    UNSUPPORTED("unsupported_request"),
    QUOTA("quota"),
    NETWORK("network"),
    SERVICE("service"),
    BAD_RESPONSE("bad_response"),
    ;

    /** [model] is null when listing models. */
    fun message(model: GeminiModel?): String {
        val name = model?.name ?: "Gemini"
        val nextStep =
            if (model == null || model.id == DEFAULT_GEMINI_MODEL.id) {
                "Pick another model or check the key in Google AI Studio."
            } else {
                "Pick another model or switch back to ${DEFAULT_GEMINI_MODEL.name}."
            }
        return when (this) {
            INVALID_KEY -> "Google rejected this API key. Remove it and save a new one from Google AI Studio."
            MODEL_UNAVAILABLE ->
                if (model == null) {
                    "This key can't list Gemini models. Check the key in Google AI Studio."
                } else {
                    "This key can't use $name. $nextStep"
                }
            UNSUPPORTED -> "$name didn't accept Penny's request. $nextStep"
            QUOTA -> "Your Gemini quota is used up. Try again later or check billing in Google AI Studio."
            NETWORK -> "Penny couldn't reach Gemini. Check your connection and try again."
            SERVICE -> "Gemini is having problems. Try again later."
            BAD_RESPONSE -> "$name sent an answer Penny couldn't use. $nextStep"
        }
    }
}

internal class GeminiException(
    val failure: GeminiFailure,
) : IOException("Gemini request failed: ${failure.code}")

internal data class GeminiModelPage(
    val models: List<GeminiModel>,
    val nextPageToken: String?,
)

private val MODEL_ID = Regex("gemini-[a-z0-9][a-z0-9.-]{0,80}")
private val NON_TEXT_MODEL =
    Regex("image|banana|tts|audio|live|transcribe|translate|embedding|omni|robotics|computer-use")
private const val MAX_MODEL_NAME_CHARS = 60

/** Every answer is read through here. Deep nesting overflows the stack of the recursive JSON parser. */
internal inline fun <T> readGeminiJson(read: () -> T): T =
    try {
        read()
    } catch (_: JSONException) {
        throw GeminiException(GeminiFailure.BAD_RESPONSE)
    } catch (_: StackOverflowError) {
        throw GeminiException(GeminiFailure.BAD_RESPONSE)
    }

internal fun parseModelPage(body: String): GeminiModelPage =
    readGeminiJson {
        val page = JSONObject(body)
        val entries = page.optJSONArray("models")
        val models =
            (0 until (entries?.length() ?: 0)).mapNotNull { index ->
                val entry = checkNotNull(entries).getJSONObject(index)
                val id = entry.getString("name").removePrefix("models/")
                val methods = entry.optJSONArray("supportedGenerationMethods")
                val generates =
                    methods != null && (0 until methods.length()).any { methods.getString(it) == "generateContent" }
                if (!generates || !MODEL_ID.matches(id) || NON_TEXT_MODEL.containsMatchIn(id)) {
                    null
                } else {
                    val name = entry.optString("displayName").trim().take(MAX_MODEL_NAME_CHARS)
                    GeminiModel(id, name.ifBlank { id })
                }
            }
        GeminiModelPage(models, page.optString("nextPageToken").ifBlank { null })
    }

/**
 * Orders changes of the key or model with the runs that use them. Each change starts a new generation, so a
 * run that began in an older one sends and writes nothing, even after switching away and back.
 * Never hold the lock during a request.
 */
internal object GeminiConfiguration {
    private val lock = Mutex()
    private var generation = 0L

    suspend fun <T> read(block: suspend (generation: Long) -> T): T = lock.withLock { block(generation) }

    suspend fun <T> change(block: suspend () -> T): T =
        lock.withLock {
            generation++
            block()
        }

    /** Runs [block], or returns null when the key or model changed since [generation]. */
    suspend fun <T> ifCurrent(
        generation: Long,
        block: suspend () -> T,
    ): T? = lock.withLock { if (generation == this.generation) block() else null }
}

internal data class GeminiModelSelection(
    val current: GeminiModel = DEFAULT_GEMINI_MODEL,
    val previous: GeminiModel? = null,
) {
    fun selecting(model: GeminiModel) =
        GeminiModelSelection(current = model, previous = if (model.id == current.id) previous else current)
}

internal interface GeminiModelStore {
    fun load(): GeminiModelSelection

    fun select(model: GeminiModel)

    class InMemory : GeminiModelStore {
        private var selection = GeminiModelSelection()

        override fun load() = selection

        override fun select(model: GeminiModel) {
            selection = selection.selecting(model)
        }
    }
}

internal fun GeminiModelStore(context: Context): GeminiModelStore = SharedPreferencesGeminiModelStore(context)

private class SharedPreferencesGeminiModelStore(
    context: Context,
) : GeminiModelStore {
    private val prefs = context.applicationContext.getSharedPreferences("gemini_model", Context.MODE_PRIVATE)

    override fun load() =
        GeminiModelSelection(
            current = read("current") ?: DEFAULT_GEMINI_MODEL,
            previous = read("previous"),
        )

    override fun select(model: GeminiModel) {
        val selection = load().selecting(model)
        val editor = prefs.edit()
        editor.putString("currentId", selection.current.id).putString("currentName", selection.current.name)
        selection.previous?.let { editor.putString("previousId", it.id).putString("previousName", it.name) }
        editor.apply()
    }

    private fun read(slot: String): GeminiModel? {
        val id = prefs.getString("${slot}Id", null)?.takeIf(MODEL_ID::matches) ?: return null
        return GeminiModel(id, prefs.getString("${slot}Name", null) ?: id)
    }
}
