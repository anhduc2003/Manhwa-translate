package com.manhwatranslate.jcc

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JccRepositoryTest {

    @Test
    fun `repository loads bundled seed selection cycles and failed refresh keeps seed`(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("jcc_assistant", 0).edit().clear().commit()
        val cache = File(context.cacheDir, "jcc-meta-test-${System.nanoTime()}.json")
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("offline")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = JccMetaRepository(
            context = context,
            scope = scope,
            client = offlineClient,
            cacheFile = cache,
            seedLoader = { File("src/main/assets/jcc/meta_seed.json").readText() },
            dictionaryLoader = { JccMetaParser.parseDictionary(File("src/main/assets/jcc/zh_vi_names.json").readText()) },
        )
        var waited = 0
        while (waited < 15_000 && repo.state.value.snapshot == null) {
            delay(50)
            waited += 50
        }
        val snapshot = repo.state.value.snapshot
        assertNotNull("seed should load without network", snapshot)
        assertTrue(snapshot!!.comps.size >= 10)
        val firstId = snapshot.comps.first().id
        assertEquals(firstId, repo.selectedCompId.value)

        val second = repo.cycleComp(1)
        assertEquals(snapshot.comps[1].id, second)
        assertEquals(snapshot.comps[1].id, repo.selectedCompId.value)
        repo.cycleComp(-1)
        assertEquals(firstId, repo.selectedCompId.value)
        assertEquals("loading the bundled seed must not hit the network", 0L, repo.state.value.lastAttemptAt)

        repo.refreshIfStale()
        waited = 0
        while (waited < 15_000 && repo.state.value.lastAttemptAt == 0L) {
            delay(50)
            waited += 50
        }
        assertTrue("refresh should have been attempted", repo.state.value.lastAttemptAt > 0L)
        assertNotNull("failed refresh keeps bundled seed", repo.state.value.snapshot)
        assertNotNull("failure is surfaced", repo.state.value.error)
        assertTrue(repo.state.value.error!!.isNotBlank())
        assertTrue("failed refresh must not overwrite cache", !cache.exists() || cache.length() == 0L)
        scope.cancel()
        cache.delete()
    }

    @Test
    fun `cached snapshot without icons inherits bundled icon assets`(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("jcc_assistant", 0).edit().clear().commit()
        val seed = JccMetaParser.parseSnapshot(File("src/main/assets/jcc/meta_seed.json").readText())
        val first = seed.comps.first()
        val cached = seed.copy(
            fetchedAt = seed.fetchedAt + 1_000L,
            comps = listOf(
                first.copy(
                    units = first.units.map { it.copy(iconUrl = "", iconAsset = "") },
                ),
            ),
        )
        val cache = File(context.cacheDir, "jcc-meta-test-${System.nanoTime()}.json").apply {
            writeText(JccMetaParser.json.encodeToString(JccMetaSnapshot.serializer(), cached))
        }
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("offline")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = JccMetaRepository(
            context = context,
            scope = scope,
            client = offlineClient,
            cacheFile = cache,
            seedLoader = { File("src/main/assets/jcc/meta_seed.json").readText() },
            dictionaryLoader = { JccNameDictionary.Empty },
        )
        var waited = 0
        while (waited < 15_000 && repo.state.value.snapshot == null) {
            delay(50)
            waited += 50
        }
        val units = repo.state.value.snapshot!!.comps.first().units
        assertTrue("cached units should inherit bundled assets", units.all { it.iconAsset.startsWith("jcc/heroes/") })
        assertTrue("cached units should inherit icon urls", units.all { it.iconUrl.startsWith("https://") })
        scope.cancel()
        cache.delete()
    }

    @Test
    fun `selected comp is restored from preferences`(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("jcc_assistant", 0).edit().clear().commit()
        val cache = File(context.cacheDir, "jcc-meta-test-${System.nanoTime()}.json")
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("offline")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val seedLoader = { File("src/main/assets/jcc/meta_seed.json").readText() }
        val dictionaryLoader = { JccNameDictionary.Empty }

        val firstScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val firstRepo = JccMetaRepository(
            context = context,
            scope = firstScope,
            client = offlineClient,
            cacheFile = cache,
            seedLoader = seedLoader,
            dictionaryLoader = dictionaryLoader,
        )
        var waited = 0
        while (waited < 15_000 && firstRepo.state.value.snapshot == null) {
            delay(50)
            waited += 50
        }
        firstRepo.selectComp("jcc_161")
        assertEquals("jcc_161", firstRepo.selectedCompId.value)
        firstScope.cancel()

        val secondScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val secondRepo = JccMetaRepository(
            context = context,
            scope = secondScope,
            client = offlineClient,
            cacheFile = cache,
            seedLoader = seedLoader,
            dictionaryLoader = dictionaryLoader,
        )
        waited = 0
        while (waited < 15_000 && secondRepo.state.value.snapshot == null) {
            delay(50)
            waited += 50
        }
        assertEquals("jcc_161", secondRepo.selectedCompId.value)
        secondScope.cancel()
        cache.delete()
    }
}
