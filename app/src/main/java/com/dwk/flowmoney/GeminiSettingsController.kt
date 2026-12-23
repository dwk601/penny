package com.dwk.flowmoney

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface GeminiModelList {
    data object NotLoaded : GeminiModelList

    data object Loading : GeminiModelList

    data class Loaded(
        val models: List<GeminiModel>,
    ) : GeminiModelList

    data class Failed(
        val failure: GeminiFailure,
    ) : GeminiModelList
}

internal sealed interface GeminiCandidate {
    val model: GeminiModel

    data class Testing(
        override val model: GeminiModel,
    ) : GeminiCandidate

    data class Failed(
        override val model: GeminiModel,
        val failure: GeminiFailure,
    ) : GeminiCandidate

    data class Saved(
        override val model: GeminiModel,
    ) : GeminiCandidate
}

internal data class GeminiSettingsState(
    /** Null until [GeminiSettingsController.load] has read the key store. */
    val keySaved: Boolean? = null,
    val keyError: String? = null,
    val selection: GeminiModelSelection = GeminiModelSelection(),
    val models: GeminiModelList = GeminiModelList.NotLoaded,
    val candidate: GeminiCandidate? = null,
    val lastRun: GeminiRunStatus = GeminiRunStatus(),
) {
    /** Models that already worked, offered without a test so a failing one is never a trap. */
    val switchBackModels: List<GeminiModel>
        get() =
            listOfNotNull(selection.previous, DEFAULT_GEMINI_MODEL)
                .distinctBy { it.id }
                .filter { it.id != selection.current.id }
}

/** Drives the Gemini settings card. Call every method from [scope]'s single thread. */
internal class GeminiSettingsController(
    private val scope: CoroutineScope,
    private val keyStore: GeminiApiKeyStore,
    private val modelStore: GeminiModelStore,
    private val statusStore: GeminiRunStatusStore,
    private val client: GeminiClient,
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        scope = scope,
        keyStore = GeminiApiKeyStore(context.applicationContext),
        modelStore = GeminiModelStore(context),
        statusStore = GeminiRunStatusStore(context),
        client = GeminiClient(),
    )

    private val mutableState = MutableStateFlow(GeminiSettingsState())
    val state: StateFlow<GeminiSettingsState> = mutableState.asStateFlow()

    private var listJob: Job? = null
    private var probeJob: Job? = null

    /** Reads saved settings; call again to pick up the outcome of a later sync. */
    fun load() {
        scope.launch {
            val keySaved = withContext(Dispatchers.IO) { keyStore.hasKey() }
            mutableState.update {
                it.copy(keySaved = keySaved, selection = modelStore.load(), lastRun = statusStore.load())
            }
        }
    }

    fun saveKey(apiKey: String) =
        changeKey(saved = true, error = "Couldn't save the key. Paste it again and save.") {
            keyStore.save(apiKey.trim())
        }

    fun removeKey() =
        changeKey(saved = false, error = "Couldn't remove the key. Try again.") {
            keyStore.delete()
        }

    fun loadModels() {
        listJob?.cancel()
        mutableState.update {
            it.copy(
                models = GeminiModelList.Loading,
                candidate = it.candidate as? GeminiCandidate.Testing,
            )
        }
        listJob =
            scope.launch {
                val result =
                    try {
                        GeminiModelList.Loaded(client.listModels(readKey()))
                    } catch (failure: GeminiException) {
                        GeminiModelList.Failed(failure.failure)
                    }
                mutableState.update { it.copy(models = result) }
            }
    }

    /** Saves the default model at once; any other is saved only if it answers a test. */
    fun selectModel(model: GeminiModel) {
        if (model.id == DEFAULT_GEMINI_MODEL.id) {
            switchBack(model)
            return
        }
        probeJob?.cancel()
        mutableState.update { it.copy(candidate = GeminiCandidate.Testing(model)) }
        probeJob =
            scope.launch {
                try {
                    client.probe(readKey(), model.id)
                } catch (failure: GeminiException) {
                    mutableState.update { it.copy(candidate = GeminiCandidate.Failed(model, failure.failure)) }
                    return@launch
                }
                save(model)
            }
    }

    /** Saves one of [GeminiSettingsState.switchBackModels] without any request. */
    fun switchBack(model: GeminiModel) {
        probeJob?.cancel()
        scope.launch { save(model) }
    }

    private suspend fun save(model: GeminiModel) =
        geminiConfigurationLock.withLock {
            modelStore.select(model)
            statusStore.clear()
            mutableState.update {
                it.copy(
                    selection = modelStore.load(),
                    candidate = GeminiCandidate.Saved(model),
                    lastRun = statusStore.load(),
                )
            }
        }

    /** Waits for a pending key change so a request never goes out with the old key. */
    private suspend fun readKey(): String =
        geminiConfigurationLock.withLock { withContext(Dispatchers.IO) { keyStore.read() } }
            ?: throw GeminiException(GeminiFailure.INVALID_KEY)

    private fun changeKey(
        saved: Boolean,
        error: String,
        change: () -> Unit,
    ) {
        // Anything still in flight belongs to the old key.
        listJob?.cancel()
        probeJob?.cancel()
        mutableState.update {
            it.copy(keyError = null, models = GeminiModelList.NotLoaded, candidate = null)
        }
        scope.launch {
            geminiConfigurationLock.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        change()
                        statusStore.clear()
                    }
                    mutableState.update { it.copy(keySaved = saved, lastRun = GeminiRunStatus()) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    mutableState.update { it.copy(keyError = error) }
                }
            }
        }
    }
}
