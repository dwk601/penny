package com.dwk.flowmoney

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val GEMINI_CATEGORIZE_CHUNK_SIZE = 25
internal const val GEMINI_BACKLOG_REVIEW_LIMIT = 200

internal data class GeminiRunStatus(
    val lastRunAtEpochMillis: Long? = null,
    val lastLabeled: Int = 0,
    val lastQueueEmpty: Boolean = false,
    val lastFailed: Boolean = false,
    val failure: GeminiFailure? = null,
    val modelId: String? = null,
)

internal interface GeminiRunStatusStore {
    fun load(): GeminiRunStatus

    fun recordSuccess(atEpochMillis: Long, labeled: Int, queueEmpty: Boolean, modelId: String)

    fun recordFailure(atEpochMillis: Long, failure: GeminiFailure?, modelId: String)

    fun clear()

    class InMemory : GeminiRunStatusStore {
        private var current = GeminiRunStatus()

        override fun load(): GeminiRunStatus = current

        override fun recordSuccess(atEpochMillis: Long, labeled: Int, queueEmpty: Boolean, modelId: String) {
            current =
                GeminiRunStatus(
                    lastRunAtEpochMillis = atEpochMillis,
                    lastLabeled = labeled,
                    lastQueueEmpty = queueEmpty,
                    lastFailed = false,
                    modelId = modelId,
                )
        }

        override fun recordFailure(atEpochMillis: Long, failure: GeminiFailure?, modelId: String) {
            current =
                GeminiRunStatus(
                    lastRunAtEpochMillis = atEpochMillis,
                    lastFailed = true,
                    failure = failure,
                    modelId = modelId,
                )
        }

        override fun clear() {
            current = GeminiRunStatus()
        }
    }
}

internal fun GeminiRunStatusStore(context: Context): GeminiRunStatusStore =
    SharedPreferencesGeminiRunStatusStore(context)

private class SharedPreferencesGeminiRunStatusStore(
    context: Context,
) : GeminiRunStatusStore {
    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): GeminiRunStatus {
        if (!prefs.contains(KEY_LAST_RUN_AT)) return GeminiRunStatus()
        return GeminiRunStatus(
            lastRunAtEpochMillis = prefs.getLong(KEY_LAST_RUN_AT, 0L),
            lastLabeled = prefs.getInt(KEY_LAST_LABELED, 0),
            lastQueueEmpty = prefs.getBoolean(KEY_LAST_QUEUE_EMPTY, false),
            lastFailed = prefs.getBoolean(KEY_LAST_FAILED, false),
            failure = prefs.getString(KEY_LAST_FAILURE_KIND, null)
                ?.let { code -> GeminiFailure.entries.firstOrNull { it.code == code } },
            modelId = prefs.getString(KEY_LAST_MODEL, null),
        )
    }

    override fun recordSuccess(atEpochMillis: Long, labeled: Int, queueEmpty: Boolean, modelId: String) {
        prefs
            .edit()
            .putLong(KEY_LAST_RUN_AT, atEpochMillis)
            .putInt(KEY_LAST_LABELED, labeled)
            .putBoolean(KEY_LAST_QUEUE_EMPTY, queueEmpty)
            .putBoolean(KEY_LAST_FAILED, false)
            .remove(KEY_LAST_FAILURE_KIND)
            .putString(KEY_LAST_MODEL, modelId)
            .apply()
    }

    override fun recordFailure(atEpochMillis: Long, failure: GeminiFailure?, modelId: String) {
        prefs
            .edit()
            .putLong(KEY_LAST_RUN_AT, atEpochMillis)
            .putInt(KEY_LAST_LABELED, 0)
            .putBoolean(KEY_LAST_QUEUE_EMPTY, false)
            .putBoolean(KEY_LAST_FAILED, true)
            .putString(KEY_LAST_FAILURE_KIND, failure?.code)
            .putString(KEY_LAST_MODEL, modelId)
            .apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS_NAME = "gemini_status"
        const val KEY_LAST_RUN_AT = "lastRunAt"
        const val KEY_LAST_LABELED = "lastLabeled"
        const val KEY_LAST_QUEUE_EMPTY = "lastQueueEmpty"
        const val KEY_LAST_FAILED = "lastFailed"
        const val KEY_LAST_FAILURE_KIND = "lastFailureKind"
        const val KEY_LAST_MODEL = "lastModel"
    }
}

internal class GeminiAutoCategorizer internal constructor(
    private val db: FlowMoneyDatabase,
    private val readApiKey: suspend () -> String?,
    private val requestCategories: suspend (String, List<GeminiCategorizationItem>, String) -> Map<Int, String>,
    private val now: () -> Long = System::currentTimeMillis,
    private val status: GeminiRunStatusStore,
    private val models: GeminiModelStore = GeminiModelStore.InMemory(),
    private val onTransactionsChanged: suspend () -> Unit = {},
) {
    constructor(context: Context) : this(
        db = FlowMoneyDatabase.get(context),
        readApiKey = { withContext(Dispatchers.IO) { GeminiApiKeyStore(context.applicationContext).read() } },
        requestCategories = GeminiClient()::categorize,
        status = GeminiRunStatusStore(context),
        models = GeminiModelStore(context),
        onTransactionsChanged = { PennyWidgetProvider.refreshAll(context.applicationContext) },
    )

    suspend fun categorizeOneChunk(): Int {
        val apiKey = readApiKey() ?: return 0
        val at = now()
        val modelId = models.load().current.id
        val dao = db.transactionDao()
        val swept = dao.reviewAutoCategorizedBacklog(GEMINI_BACKLOG_REVIEW_LIMIT, at)
        val rows = dao.uncategorizedSyncedTransactions(GEMINI_CATEGORIZE_CHUNK_SIZE)
        if (rows.isEmpty()) {
            commitIfCurrent(apiKey, modelId) { status.recordSuccess(at, labeled = 0, queueEmpty = true, modelId = modelId) }
            if (swept > 0) notifyTransactionsChanged()
            return 0
        }
        val items =
            rows.mapIndexed { index, row ->
                GeminiCategorizationItem(
                    ref = index + 1,
                    merchant = geminiField(row.merchant).orEmpty(),
                    description = geminiField(row.providerDescription),
                    amountDollars = signedDollars(row.cents),
                    accountName = geminiField(row.accountName),
                    city = geminiField(row.locationCity),
                    state = geminiField(row.locationState),
                    categories = CategoryCatalog.categoriesFor(row.cents < 0),
                )
            }
        val labeled =
            try {
                val byRef = requestCategories(apiKey, items, modelId)
                val categoriesById =
                    buildMap {
                        for ((ref, category) in byRef) {
                            if (ref in 1..rows.size) put(rows[ref - 1].id, category)
                        }
                    }
                commitIfCurrent(apiKey, modelId) {
                    dao.applyAutoCategories(categoriesById, at).also {
                        status.recordSuccess(at, labeled = it, queueEmpty = false, modelId = modelId)
                    }
                } ?: 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                commitIfCurrent(apiKey, modelId) {
                    status.recordFailure(at, (failure as? GeminiException)?.failure, modelId)
                }
                if (swept > 0) notifyTransactionsChanged()
                throw failure
            }
        if (swept > 0 || labeled > 0) notifyTransactionsChanged()
        return labeled
    }

    /** Runs [commit], or returns null when the key or model changed since the run began. */
    private suspend fun <T> commitIfCurrent(
        apiKey: String,
        modelId: String,
        commit: suspend () -> T,
    ): T? =
        geminiConfigurationLock.withLock {
            if (readApiKey() == apiKey && models.load().current.id == modelId) commit() else null
        }

    private suspend fun notifyTransactionsChanged() {
        try {
            onTransactionsChanged()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // The labels are already committed; a later widget refresh can recover.
        }
    }
}
