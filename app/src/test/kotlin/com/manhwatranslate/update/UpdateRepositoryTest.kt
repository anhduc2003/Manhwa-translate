package com.manhwatranslate.update

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The automatic check runs whenever the app comes to the foreground, not only on a cold start,
 * and a release published while the app was open or in the background is offered without a
 * manual check from Settings.
 */
@RunWith(RobolectricTestRunner::class)
class UpdateRepositoryTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var store: DataStore<Preferences>
    private var now = 1_000_000L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(context.filesDir, "update-test-${System.nanoTime()}.preferences_pb") },
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    private fun releaseJson(tag: String): String {
        val version = tag.removePrefix("v")
        val assets = listOf(
            "app-arm64-v8a-release.apk" to 179_000_000L,
            "app-armeabi-v7a-release.apk" to 162_000_000L,
            "app-universal-release.apk" to 311_000_000L,
            "SHA256SUMS.txt" to 367L,
        ).joinToString(",") { (name, size) ->
            """{"name":"$name","size":$size,"browser_download_url":"https://github.com/anhduc2003/Manhwa-translate/releases/download/$tag/$name"}"""
        }
        return """{"tag_name":"$tag","name":"Manhwa Translate $version","body":"notes","published_at":"2026-12-22T08:09:49Z","html_url":"https://github.com/anhduc2003/Manhwa-translate/releases/tag/$tag","assets":[$assets]}"""
    }

    private fun repository(current: String = "2.6.50") = UpdateRepository(
        context = context,
        checker = UpdateChecker(
            currentVersionName = current,
            apiUrl = server.url("/latest").toString(),
            abis = listOf("arm64-v8a"),
        ),
        downloader = UpdateDownloader(context),
        scope = scope,
        clock = { now },
        store = store,
    )

    private fun awaitPhase(repository: UpdateRepository, phase: UpdatePhase): UpdateState = runBlocking {
        withTimeout(5_000) { repository.state.first { it.phase == phase } }
    }

    @Test
    fun `the first foreground check offers a newer release`() {
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        val repository = repository()

        repository.checkOnForeground()

        val state = awaitPhase(repository, UpdatePhase.AVAILABLE)
        assertEquals("2.6.51", state.info?.versionName)
        assertTrue("the dialog should open for a release found on launch", state.dialogVisible)
    }

    @Test
    fun `a second foreground within the interval does not ask GitHub again`() {
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.50")))
        val repository = repository()

        repository.checkOnForeground()
        awaitPhase(repository, UpdatePhase.UP_TO_DATE)
        server.takeRequest(1, TimeUnit.SECONDS)
        repository.checkOnForeground()
        assertFalse(
            "a check inside the interval should not reach GitHub",
            server.takeRequest(300, TimeUnit.MILLISECONDS) != null,
        )
        assertEquals(1, server.requestCount)

        now += UpdateRepository.AUTO_CHECK_INTERVAL_MS + 1
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        repository.checkOnForeground()
        val state = awaitPhase(repository, UpdatePhase.AVAILABLE)
        assertEquals("2.6.51", state.info?.versionName)
        assertTrue(state.dialogVisible)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a failed check does not silence the next foreground`() {
        server.enqueue(MockResponse().setResponseCode(500))
        val repository = repository()

        repository.checkOnForeground()
        awaitPhase(repository, UpdatePhase.FAILED)

        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        repository.checkOnForeground()

        val state = awaitPhase(repository, UpdatePhase.AVAILABLE)
        assertEquals("2.6.51", state.info?.versionName)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a release published while the app was in the background is offered on return`() {
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.50")))
        val repository = repository()
        repository.checkOnForeground()
        awaitPhase(repository, UpdatePhase.UP_TO_DATE)

        now += UpdateRepository.AUTO_CHECK_INTERVAL_MS + 1
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        repository.checkOnForeground()

        val state = awaitPhase(repository, UpdatePhase.AVAILABLE)
        assertEquals("2.6.51", state.info?.versionName)
        assertTrue(state.dialogVisible)
    }

    @Test
    fun `the last check time survives a restart`() {
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.50")))
        val first = repository()
        first.checkOnForeground()
        awaitPhase(first, UpdatePhase.UP_TO_DATE)
        runBlocking {
            withTimeout(5_000) {
                store.data.first { it[UpdateRepository.LAST_CHECKED_AT] == now }
            }
        }

        server.takeRequest(1, TimeUnit.SECONDS)
        val second = repository()
        runBlocking { withTimeout(5_000) { second.state.first { it.lastCheckedAt > 0 } } }
        now += 60_000L
        second.checkOnForeground()

        assertFalse(
            "the stored check time should throttle the next launch",
            server.takeRequest(300, TimeUnit.MILLISECONDS) != null,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a skip tapped before the stored prefs load is kept`() {
        // The stored prefs load asynchronously at startup; a reader who taps "Bỏ qua bản này"
        // before that load lands must not have the skip wiped by the old stored value.
        val gate = CompletableDeferred<Unit>()
        val emitted = CompletableDeferred<Unit>()
        val slow = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                gate.await()
                emitted.complete(Unit)
                emit(store.data.first())
            }

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                store.updateData(transform)
        }
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        val repository = UpdateRepository(
            context = context,
            checker = UpdateChecker(
                currentVersionName = "2.6.50",
                apiUrl = server.url("/latest").toString(),
                abis = listOf("arm64-v8a"),
            ),
            downloader = UpdateDownloader(context),
            scope = scope,
            clock = { now },
            store = slow,
        )
        repository.checkOnForeground()
        awaitPhase(repository, UpdatePhase.AVAILABLE)
        repository.skipVersion()
        gate.complete(Unit)
        runBlocking {
            withTimeout(5_000) { emitted.await() }
            delay(150)
        }

        assertEquals("2.6.51", repository.state.value.skippedVersion)
    }

    @Test
    fun `a skipped version is not offered in a dialog again`() {
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        val repository = repository()
        repository.checkOnForeground()
        awaitPhase(repository, UpdatePhase.AVAILABLE)

        repository.skipVersion()
        assertFalse(repository.state.value.dialogVisible)

        now += UpdateRepository.AUTO_CHECK_INTERVAL_MS + 1
        server.enqueue(MockResponse().setBody(releaseJson("v2.6.51")))
        repository.checkOnForeground()
        val state = runBlocking {
            withTimeout(5_000) {
                repository.state.first { it.phase == UpdatePhase.AVAILABLE && it.lastCheckedAt == now }
            }
        }
        assertEquals("2.6.51", state.info?.versionName)
        assertFalse("a skipped release should not pop the dialog again", state.dialogVisible)
    }
}
