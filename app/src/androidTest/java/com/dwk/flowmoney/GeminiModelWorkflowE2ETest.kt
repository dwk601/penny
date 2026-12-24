package com.dwk.flowmoney

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class GeminiModelWorkflowE2ETest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val keyStore = GeminiApiKeyStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requests = CopyOnWriteArrayList<FakeConnection>()

    @Volatile
    private var respond: (URL) -> Reply = { Reply(200, answer("Groceries")) }

    private val client = GeminiClient { url -> FakeConnection(url, respond).also { requests += it } }

    @Before
    fun setUp() = reset()

    @After
    fun tearDown() {
        scope.cancel()
        reset()
    }

    @Test
    fun aListedModelIsTestedBeforeItIsSavedAndCanBeSwitchedBack() {
        respond = { url ->
            when {
                url.path.endsWith("/models") && url.query.contains("pageToken") -> Reply(200, secondPage)
                url.path.endsWith("/models") -> Reply(200, firstPage)
                url.path.contains("gemini-4-gone") -> Reply(404, "{}")
                else -> Reply(200, answer("Groceries"))
            }
        }
        val controller = controller()
        compose.setContent {
            val state by controller.state.collectAsState()
            MaterialTheme {
                GeminiSettings(
                    state = state,
                    enabled = true,
                    onSaveKey = controller::saveKey,
                    onRemoveKey = controller::removeKey,
                    onLoadModels = controller::loadModels,
                    onSelectModel = controller::selectModel,
                    onSwitchBack = controller::switchBack,
                )
            }
        }
        compose.runOnUiThread { controller.load() }
        awaitText("gemini_key_status", "no key saved")
        assertFalse(preferenceFile("gemini_model").exists())

        compose.onNodeWithTag("gemini_key_field").performTextInput(API_KEY)
        compose.onNodeWithTag("gemini_key_save_button").performClick()
        awaitText("gemini_key_status", "key saved")
        compose.onNodeWithTag("gemini_model_row").performClick()
        awaitTag("gemini_model_gemini-helium")
        compose.onNodeWithTag("gemini_model_${DEFAULT_GEMINI_MODEL.id}").assertIsSelected()

        val listed = (controller.state.value.models as GeminiModelList.Loaded).models.map { it.id }
        assertEquals(listOf(DEFAULT_GEMINI_MODEL.id, "gemini-4-gone", "gemini-helium"), listed)
        assertEquals("pageSize=1000&pageToken=next%26page%3D2", requests.last().url.query)

        compose.onNodeWithTag("gemini_model_gemini-4-gone").performClick()
        awaitText("gemini_model_status", "This key can't use Gemini Gone.")
        assertEquals(DEFAULT_GEMINI_MODEL, GeminiModelStore(context).load().current)

        compose.onNodeWithTag("gemini_model_gemini-helium").performClick()
        awaitText("gemini_model_status", "Now using Gemini Helium.")
        assertEquals("gemini-helium", GeminiModelStore(context).load().current.id)
        assertFalse(requests.last().sentBody().contains(API_KEY))
        requests.forEach {
            assertEquals(API_KEY, it.headers["x-goog-api-key"])
            assertFalse(it.url.toString().contains(API_KEY))
            assertTrue(it.disconnected)
        }

        compose.onNodeWithText("Close").performClick()
        respond = { Reply(429, "{}") }
        val sent = requests.size
        compose.onNodeWithText("Switch back to ${DEFAULT_GEMINI_MODEL.name}").performClick()
        awaitText("gemini_model_status", "Now using ${DEFAULT_GEMINI_MODEL.name}.")
        val restored = GeminiModelStore(context).load()
        assertEquals(DEFAULT_GEMINI_MODEL, restored.current)
        assertEquals("gemini-helium", restored.previous?.id)
        assertEquals(sent, requests.size)

        compose.onNodeWithText("Switch back to Gemini Helium").performClick()
        awaitText("gemini_model_status", "Now using Gemini Helium.")
        GeminiRunStatusStore(context).recordFailure(0, GeminiFailure.QUOTA, "gemini-helium")
        compose.runOnUiThread { controller.load() }
        awaitText("gemini_key_run_status", "Last run failed")
        compose.runOnUiThread { controller.selectModel(DEFAULT_GEMINI_MODEL) }
        assertEquals(restored.current, GeminiModelStore(context).load().current)
        assertEquals(GeminiRunStatus(), GeminiRunStatusStore(context).load())
        assertEquals(sent, requests.size)

        compose.onNodeWithTag("gemini_key_clear_button").performClick()
        awaitText("gemini_key_status", "no key saved")
        assertNull(keyStore.read())
        assertEquals(restored.current, GeminiModelStore(context).load().current)
    }

    @Test
    fun failuresAreTypedAndNeverChangeTheSelection() {
        keyStore.save(API_KEY)
        val invalidKey = """{"error":{"message":"$API_KEY","details":[{"reason":"API_KEY_INVALID"}]}}"""
        val cases =
            listOf(
                Reply(400, invalidKey) to GeminiFailure.INVALID_KEY,
                Reply(400, "{}") to GeminiFailure.UNSUPPORTED,
                Reply(401, "{}") to GeminiFailure.INVALID_KEY,
                Reply(403, "{}") to GeminiFailure.MODEL_UNAVAILABLE,
                Reply(429, "{}") to GeminiFailure.QUOTA,
                Reply(503, "{}") to GeminiFailure.SERVICE,
                Reply(200, "not json") to GeminiFailure.BAD_RESPONSE,
                Reply(200, answer("Spaceships")) to GeminiFailure.BAD_RESPONSE,
                Reply(200, reply("""{"ref":1,"category":"Groceries"},{"ref":2,"category":"Food"}""")) to GeminiFailure.BAD_RESPONSE,
                Reply(200, reply("""{"ref":1.5,"category":"Groceries"}""")) to GeminiFailure.BAD_RESPONSE,
                Reply(200, "x".repeat(300 * 1024)) to GeminiFailure.BAD_RESPONSE,
                Reply(200, "", bytes = byteArrayOf(0xC3.toByte(), 0x28)) to GeminiFailure.BAD_RESPONSE,
                Reply(200, "", offline = true) to GeminiFailure.NETWORK,
            )
        val controller = controller()

        cases.forEach { (reply, expected) ->
            respond = { reply }
            compose.runOnUiThread { controller.selectModel(HELIUM) }
            val candidate = await(controller) { it.candidate !is GeminiCandidate.Testing }.candidate
            assertEquals(GeminiCandidate.Failed(HELIUM, expected), candidate)
        }
        assertEquals(GeminiModelSelection(), GeminiModelStore(context).load())
        assertFalse(preferenceFile("gemini_model").exists())
    }

    @Test
    fun aRepeatedPageTokenEndsTheListing() {
        respond = { Reply(200, """{"models":[],"nextPageToken":"again"}""") }

        val failure = assertThrows(GeminiException::class.java) { runBlocking { client.listModels(API_KEY) } }

        assertEquals(GeminiFailure.BAD_RESPONSE, failure.failure)
        assertEquals(2, requests.size)
    }

    @Test
    fun changingOrRemovingTheKeyDiscardsAPendingTestOrListing() {
        val controller = controller()
        val keyChanges =
            listOf<Pair<String?, () -> Unit>>(
                null to { controller.removeKey() },
                OTHER_API_KEY to { controller.saveKey(OTHER_API_KEY) },
            )
        val pendingRequests =
            listOf<() -> Unit>(
                { controller.selectModel(HELIUM) },
                { controller.loadModels() },
            )

        keyChanges.forEach { (keyAfter, changeKey) ->
            pendingRequests.forEach { start ->
                keyStore.save(API_KEY)
                requests.clear()
                val started = CountDownLatch(1)
                val release = CountDownLatch(1)
                respond = {
                    started.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    Reply(200, answer("Groceries"))
                }
                compose.runOnUiThread(start)
                assertTrue(started.await(10, TimeUnit.SECONDS))

                compose.runOnUiThread(changeKey)
                release.countDown()
                compose.waitUntil(10_000) { keyStore.read() == keyAfter && requests.single().disconnected }
                compose.waitForIdle()

                assertNull(controller.state.value.candidate)
                assertEquals(GeminiModelList.NotLoaded, controller.state.value.models)
                assertEquals(GeminiModelSelection(), GeminiModelStore(context).load())
            }
        }
    }

    @Test
    fun syncRunsUseTheSavedModelAndKeepRowsReviewableWhenItFails() =
        runBlocking {
            val db = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            try {
                GeminiModelStore(context).select(HELIUM)
                db.transactionDao().upsert(purchase("first"))
                var changes = 0
                val categorizer =
                    GeminiAutoCategorizer(
                        db = db,
                        readApiKey = { API_KEY },
                        requestCategories = { key, items, model -> client.categorize(key, items, model) },
                        status = GeminiRunStatusStore(context),
                        models = GeminiModelStore(context),
                        onTransactionsChanged = { changes++ },
                    )

                assertEquals(1, categorizer.categorizeOneChunk())
                assertTrue(requests.single().url.path.endsWith("/models/gemini-helium:generateContent"))
                assertEquals(1, changes)

                db.transactionDao().upsert(purchase("second"))
                respond = { Reply(404, "{}") }
                assertThrows(GeminiException::class.java) { runBlocking { categorizer.categorizeOneChunk() } }

                val status = GeminiRunStatusStore(context).load()
                assertEquals(GeminiFailure.MODEL_UNAVAILABLE, status.failure)
                assertEquals("gemini-helium", status.modelId)
                assertNull(db.transactionDao().getAll().single { it.id == "second" }.reviewedAtEpochMillis)
                assertEquals("gemini-helium", GeminiModelStore(context).load().current.id)
                assertEquals(1, changes)
            } finally {
                db.close()
            }
        }

    @Test
    fun aRunThatOutlivesItsKeyOrModelWritesNothing() =
        runBlocking {
            val db = Room.inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java).build()
            val changes =
                listOf<Pair<(GeminiSettingsController) -> Unit, () -> Boolean>>(
                    { settings: GeminiSettingsController -> settings.removeKey() } to { keyStore.read() == null },
                    { settings: GeminiSettingsController -> settings.saveKey(OTHER_API_KEY) } to { keyStore.read() == OTHER_API_KEY },
                    { settings: GeminiSettingsController -> settings.switchBack(HELIUM) } to { GeminiModelStore(context).load().current == HELIUM },
                    { settings: GeminiSettingsController ->
                        settings.switchBack(HELIUM)
                        settings.switchBack(DEFAULT_GEMINI_MODEL)
                    } to { GeminiModelStore(context).load() == GeminiModelSelection(DEFAULT_GEMINI_MODEL, previous = HELIUM) },
                )
            try {
                val waiting = purchase("waiting")
                db.transactionDao().upsert(waiting)
                changes.forEach { (change, changed) ->
                    listOf(Reply(200, answer("Groceries")), Reply(429, "{}")).forEach { late ->
                        reset()
                        keyStore.save(API_KEY)
                        val controller = controller()
                        val status = GeminiRunStatusStore(context)
                        val started = CountDownLatch(1)
                        val release = CountDownLatch(1)
                        respond = {
                            started.countDown()
                            release.await(10, TimeUnit.SECONDS)
                            late
                        }
                        val run =
                            async(Dispatchers.IO) {
                                runCatching {
                                    GeminiAutoCategorizer(
                                        db = db,
                                        readApiKey = { keyStore.read() },
                                        requestCategories = { key, items, model -> client.categorize(key, items, model) },
                                        status = status,
                                        models = GeminiModelStore(context),
                                    ).categorizeOneChunk()
                                }
                            }
                        assertTrue(started.await(10, TimeUnit.SECONDS))
                        compose.runOnUiThread { change(controller) }
                        compose.waitUntil(10_000, changed)
                        release.countDown()

                        assertEquals(if (late.status == 200) 0 else null, run.await().getOrNull())
                        assertEquals(listOf(waiting), db.transactionDao().getAll())
                        assertEquals(GeminiRunStatus(), status.load())
                    }
                }
            } finally {
                db.close()
            }
        }

    @Test
    fun aKeyRemovedBeforeTheRequestSendsNothing() =
        runBlocking {
            val controller = controller()

            fun removeKey() {
                compose.runOnUiThread { controller.removeKey() }
                compose.waitUntil(10_000) { keyStore.read() == null }
            }
            var beforeQueueIsRead = {}
            val db =
                Room
                    .inMemoryDatabaseBuilder(context, FlowMoneyDatabase::class.java)
                    .setQueryCallback({ sql, _ -> if ("category = 'Other' ORDER BY" in sql) beforeQueueIsRead() }, Runnable::run)
                    .build()
            val waiting = purchase("waiting")
            val labelled = purchase("labelled").copy(category = "Groceries")
            val status = GeminiRunStatusStore(context)

            suspend fun run(now: () -> Long) =
                GeminiAutoCategorizer(
                    db = db,
                    readApiKey = { keyStore.read() },
                    requestCategories = { key, items, model -> client.categorize(key, items, model) },
                    now = now,
                    status = status,
                    models = GeminiModelStore(context),
                ).categorizeOneChunk()
            try {
                db.transactionDao().upsertAll(listOf(waiting, labelled))

                keyStore.save(API_KEY)
                val beforeTheBacklog =
                    withContext(Dispatchers.IO) {
                        run {
                            removeKey()
                            RUN_AT
                        }
                    }
                assertEquals(0, beforeTheBacklog)
                assertEquals(setOf(waiting, labelled), db.transactionDao().getAll().toSet())

                keyStore.save(API_KEY)
                beforeQueueIsRead = ::removeKey
                assertEquals(0, withContext(Dispatchers.IO) { run { RUN_AT } })
                assertEquals(
                    setOf(waiting, labelled.copy(reviewedAtEpochMillis = RUN_AT)),
                    db.transactionDao().getAll().toSet(),
                )

                assertEquals(0, requests.size)
                assertEquals(GeminiRunStatus(), status.load())
            } finally {
                db.close()
            }
        }

    private fun controller() =
        GeminiSettingsController(scope, keyStore, GeminiModelStore(context), GeminiRunStatusStore(context), client)

    private fun await(
        controller: GeminiSettingsController,
        predicate: (GeminiSettingsState) -> Boolean,
    ) = runBlocking { withTimeout(10_000) { controller.state.first(predicate) } }

    private fun awaitTag(tag: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitText(
        tag: String,
        text: String,
    ) {
        compose.waitUntil(10_000) {
            runCatching { compose.onNodeWithTag(tag).assertTextContains(text, substring = true) }.isSuccess
        }
    }

    private fun reset() {
        keyStore.delete()
        context.deleteSharedPreferences("gemini_model")
        context.deleteSharedPreferences("gemini_status")
    }

    private fun preferenceFile(name: String) = File(context.dataDir, "shared_prefs/$name.xml")

    private fun purchase(id: String) =
        TransactionEntity(
            id = id,
            occurredAtEpochMillis = 1_767_000_000_000L,
            merchant = "Example Corner Grocery",
            category = "Other",
            note = "",
            cents = -1_234,
            source = "simplefin",
            accountKey = "account",
            accountName = "Checking",
        )

    private class Reply(
        val status: Int,
        body: String,
        val bytes: ByteArray = body.toByteArray(),
        val offline: Boolean = false,
    )

    private class FakeConnection(
        url: URL,
        private val respond: (URL) -> Reply,
    ) : HttpURLConnection(url) {
        private val output = ByteArrayOutputStream()
        private val reply by lazy { respond(url) }
        val headers = linkedMapOf<String, String>()

        @Volatile
        var disconnected = false

        fun sentBody(): String = output.toString(Charsets.UTF_8.name())

        override fun connect() = Unit

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy() = false

        override fun setRequestProperty(
            key: String,
            value: String,
        ) {
            headers[key] = value
        }

        override fun getOutputStream(): OutputStream = output

        override fun getResponseCode(): Int = if (reply.offline) throw IOException("offline") else reply.status

        override fun getInputStream(): InputStream = ByteArrayInputStream(reply.bytes)

        override fun getErrorStream(): InputStream = ByteArrayInputStream(reply.bytes)

        override fun getContentLengthLong(): Long = reply.bytes.size.toLong()
    }

    private companion object {
        const val RUN_AT = 1_767_000_500_000L
        const val API_KEY = "test-gemini-api-key-fixture"
        const val OTHER_API_KEY = "test-gemini-api-key-replacement"
        val HELIUM = GeminiModel("gemini-helium", "Gemini Helium")

        val firstPage =
            page(
                "next&page=2",
                model(DEFAULT_GEMINI_MODEL.id, DEFAULT_GEMINI_MODEL.name),
                model("gemini-4-gone", "Gemini Gone"),
                model("gemini-nano-banana-3", "Image model"),
                model("gemini-3.8-flash-tts", "Speech model"),
                model("gemini-embedding-2", "Embeddings", method = "embedContent"),
            )
        val secondPage =
            page(
                null,
                model("gemini-4-gone", "Gemini Gone"),
                model("gemini-helium", "Gemini Helium"),
                model("gemini-live-1", "Live model"),
            )

        fun model(
            id: String,
            name: String,
            method: String = "generateContent",
        ): JSONObject =
            JSONObject()
                .put("name", "models/$id")
                .put("displayName", name)
                .put("supportedGenerationMethods", JSONArray().put(method))

        fun page(
            token: String?,
            vararg models: JSONObject,
        ): String = JSONObject().put("models", JSONArray(models.toList())).putOpt("nextPageToken", token).toString()

        fun answer(category: String): String = reply("""{"ref":1,"category":"$category"}""")

        fun reply(items: String): String {
            val text = """{"items":[$items]}"""
            val content = JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))
            return JSONObject()
                .put("candidates", JSONArray().put(JSONObject().put("content", content).put("finishReason", "STOP")))
                .toString()
        }
    }
}
