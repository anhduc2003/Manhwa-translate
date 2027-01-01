package com.manhwatranslate.jcc

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Owns the Golden Spatula meta snapshot. A compact seed is bundled in assets so the assistant
 * works offline on first launch; while the app is alive it periodically refreshes live data from
 * dataj.cc (statistical comps, 4x7 boards, augments) and jcc.datatft.com (curated tips and boards),
 * keeping the last good snapshot on disk when the network fails.
 */
class JccMetaRepository(
    context: Context,
    private val scope: CoroutineScope,
    private val client: OkHttpClient = defaultClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheFile: File = File(context.filesDir, "jcc_meta.json"),
    private val seedLoader: () -> String? = { readAsset(context, "jcc/meta_seed.json") },
    private val dictionaryLoader: () -> JccNameDictionary = {
        readAsset(context, "jcc/zh_vi_names.json")
            ?.let { runCatching { JccMetaParser.parseDictionary(it) }.getOrNull() }
            ?: JccNameDictionary.Empty
    },
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("jcc_assistant", Context.MODE_PRIVATE)

    @Volatile private var dictionary: JccNameDictionary = JccNameDictionary.Empty
    @Volatile private var lastRefreshAt: Long = 0L

    private val _state = MutableStateFlow(JccMetaState())
    val state: StateFlow<JccMetaState> = _state.asStateFlow()

    private val _selectedCompId = MutableStateFlow(prefs.getString(KEY_SELECTED_COMP, null))
    val selectedCompId: StateFlow<String?> = _selectedCompId.asStateFlow()

    private var refreshJob: Job? = null
    private val refreshLock = Any()
    private val loadJob: Job = scope.launch(Dispatchers.IO) { loadLocal() }

    init {
        scope.launch {
            while (isActive) {
                delay(CHECK_INTERVAL_MS)
                refreshIfStale()
            }
        }
    }

    val nameDictionary: JccNameDictionary get() = dictionary

    fun selectComp(id: String) {
        val snapshot = _state.value.snapshot ?: return
        if (snapshot.comps.none { it.id == id }) return
        _selectedCompId.value = id
        prefs.edit().putString(KEY_SELECTED_COMP, id).apply()
    }

    /** Cycles through comps for the in-game panel arrows; returns the new selection. */
    fun cycleComp(delta: Int): String? {
        val comps = _state.value.snapshot?.comps.orEmpty()
        if (comps.isEmpty()) return _selectedCompId.value
        val current = comps.indexOfFirst { it.id == _selectedCompId.value }
        val next = if (current < 0) 0 else ((current + delta) % comps.size + comps.size) % comps.size
        val id = comps[next].id
        selectComp(id)
        return id
    }

    fun refreshIfStale(force: Boolean = false) {
        val now = clock()
        val snapshot = _state.value.snapshot
        if (!force && snapshot != null && lastRefreshAt > 0L && now - lastRefreshAt < AUTO_REFRESH_MS) return
        if (_state.value.refreshing) return
        synchronized(refreshLock) {
            if (refreshJob?.isActive == true) return
            refreshJob = scope.launch(Dispatchers.IO) {
                loadJob.join()
                if (!force) {
                    val refreshedAt = lastRefreshAt
                    val current = _state.value.snapshot
                    if (current != null && refreshedAt > 0L && clock() - refreshedAt < AUTO_REFRESH_MS) return@launch
                }
                refreshInternal()
            }
        }
    }

    fun refreshNow() = refreshIfStale(force = true)

    private suspend fun loadLocal() {
        val loadedDictionary = runCatching { dictionaryLoader() }.getOrDefault(JccNameDictionary.Empty)
        dictionary = loadedDictionary

        val cached = cacheFile.takeIf { it.isFile }
            ?.let { file -> runCatching { JccMetaParser.parseSnapshot(file.readText()) }.getOrNull() }
            ?.takeIf { it.comps.isNotEmpty() }
        val seed = runCatching { seedLoader()?.let { JccMetaParser.parseSnapshot(it) } }.getOrNull()
            ?.takeIf { it.comps.isNotEmpty() }
        val chosen = when {
            cached != null && (seed == null || cached.fetchedAt >= seed.fetchedAt) -> cached
            seed != null -> seed
            else -> cached
        }
        if (chosen != null) {
            val fromCache = chosen === cached
            val snapshot = if (seed != null) mergeBundledIcons(chosen, seed) else chosen
            lastRefreshAt = if (fromCache) chosen.fetchedAt else 0L
            _state.update {
                it.copy(
                    phase = JccMetaPhase.READY,
                    snapshot = snapshot,
                    refreshing = false,
                )
            }
            ensureSelection(snapshot)
        } else {
            _state.update {
                it.copy(phase = JccMetaPhase.READY, error = "Chưa có dữ liệu meta, hãy cập nhật.")
            }
        }
    }

    private fun mergeBundledIcons(chosen: JccMetaSnapshot, seed: JccMetaSnapshot): JccMetaSnapshot {
        val assetsById = HashMap<String, String>()
        val assetsByName = HashMap<String, String>()
        val urlsById = HashMap<String, String>()
        val urlsByName = HashMap<String, String>()
        for (unit in seed.comps.flatMap { it.units }) {
            if (unit.iconAsset.isNotBlank()) {
                if (unit.id.isNotBlank()) assetsById.putIfAbsent(unit.id, unit.iconAsset)
                if (unit.name.isNotBlank()) assetsByName.putIfAbsent(unit.name, unit.iconAsset)
            }
            if (unit.iconUrl.isNotBlank()) {
                if (unit.id.isNotBlank()) urlsById.putIfAbsent(unit.id, unit.iconUrl)
                if (unit.name.isNotBlank()) urlsByName.putIfAbsent(unit.name, unit.iconUrl)
            }
        }
        val comps = chosen.comps.map { comp ->
            comp.copy(
                units = comp.units.map { unit ->
                    val asset = unit.iconAsset.ifBlank {
                        assetsById[unit.id].orEmpty().ifBlank { assetsByName[unit.name].orEmpty() }
                    }
                    val url = unit.iconUrl.ifBlank {
                        urlsById[unit.id].orEmpty().ifBlank { urlsByName[unit.name].orEmpty() }
                    }
                    if (asset == unit.iconAsset && url == unit.iconUrl) unit else unit.copy(iconAsset = asset, iconUrl = url)
                },
            )
        }
        return chosen.copy(comps = comps)
    }

    private fun ensureSelection(snapshot: JccMetaSnapshot) {
        val current = _selectedCompId.value
        if (current != null && snapshot.comps.any { it.id == current }) return
        val fallback = snapshot.comps.firstOrNull()?.id ?: return
        _selectedCompId.value = fallback
        prefs.edit().putString(KEY_SELECTED_COMP, fallback).apply()
    }

    private suspend fun refreshInternal() {
        val now = clock()
        _state.update { it.copy(refreshing = true, error = null, lastAttemptAt = now) }
        try {
            val snapshot = fetchLive(now)
            persist(snapshot)
            lastRefreshAt = now
            _state.update {
                it.copy(
                    phase = JccMetaPhase.READY,
                    snapshot = snapshot,
                    refreshing = false,
                    error = null,
                    lastAttemptAt = now,
                )
            }
            ensureSelection(snapshot)
        } catch (cancelled: CancellationException) {
            _state.update { it.copy(refreshing = false) }
            throw cancelled
        } catch (error: Throwable) {
            _state.update {
                it.copy(
                    phase = if (it.snapshot != null) JccMetaPhase.READY else JccMetaPhase.ERROR,
                    refreshing = false,
                    error = error.message?.take(160)?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName,
                    lastAttemptAt = now,
                )
            }
        }
    }

    private suspend fun fetchLive(now: Long): JccMetaSnapshot = coroutineScope {
        val compRsc = JccMetaParser.extractRsc(getText(DATAJ_COMP_URL, dataJHeaders()))
        val rows = JccMetaParser.parseDataJCompRows(compRsc)
        if (rows.isEmpty()) throw IOException("DataJ không trả về đội hình nào")
        val versions = JccMetaParser.parseDataJVersions(compRsc)
        val latest = versions.firstOrNull()
        val season = latest?.setId ?: 19
        val patch = latest?.gameVersion.orEmpty()
        val selectedRows = selectRows(rows)

        val iconsDeferred = async {
            runCatching {
                JccMetaParser.parseDataJHeroIcons(
                    getText("$DATAJ_BASE/api/web/gamedata?setId=$season", dataJApiHeaders()),
                )
            }.getOrNull()
        }
        val hexDeferred = async { getText(DATAJ_HEX_URL, dataJHeaders()) }
        val equipDeferred = async { getText(DATAJ_EQUIP_URL, dataJHeaders()) }
        val rankDeferred = async { runCatching { fetchRank(season) }.getOrNull() }
        val tablesDeferred = async { runCatching { fetchTables(season) }.getOrNull() }

        val details = ArrayList<Pair<DataJCompRow, DetailBundle>>()
        for (chunk in selectedRows.chunked(DETAIL_CONCURRENCY)) {
            val chunkResults = chunk.map { row ->
                async { row to fetchDetail(row) }
            }.awaitAll()
            details += chunkResults
        }

        val hexRows = JccMetaParser.parseDataJHexRows(JccMetaParser.extractRsc(hexDeferred.await()))
        val equipNames = JccMetaParser.parseDataJEquipNames(JccMetaParser.extractRsc(equipDeferred.await()))
        val rank = rankDeferred.await()
        val tables = tablesDeferred.await()
        val dict = dictionaryOrLoad()
        val liveIcons = iconsDeferred.await() ?: DataJHeroIcons()
        val fallbackIcons = HashMap<String, String>()
        val fallbackAssets = HashMap<String, String>()
        for (unit in _state.value.snapshot?.comps.orEmpty().flatMap { it.units }) {
            if (unit.iconUrl.isNotBlank()) {
                if (unit.id.isNotBlank()) fallbackIcons.putIfAbsent(unit.id, unit.iconUrl)
                if (unit.name.isNotBlank()) fallbackIcons.putIfAbsent(unit.name, unit.iconUrl)
            }
            if (unit.iconAsset.isNotBlank()) {
                if (unit.id.isNotBlank()) fallbackAssets.putIfAbsent(unit.id, unit.iconAsset)
                if (unit.name.isNotBlank()) fallbackAssets.putIfAbsent(unit.name, unit.iconAsset)
            }
        }
        fun heroIcon(heroId: String, name: String): String =
            liveIcons.url(heroId, name).ifBlank { fallbackIcons[heroId].orEmpty() }
                .ifBlank { fallbackIcons[name].orEmpty() }
        fun heroAsset(heroId: String, name: String): String =
            fallbackAssets[heroId].orEmpty().ifBlank { fallbackAssets[name].orEmpty() }

        val datatftRows = rank?.rows.orEmpty().map { row ->
            val names = row.heroes.mapNotNull { ref -> tables?.heroName(ref) }.filter { it.isNotBlank() }
            row to names
        }
        val matchedStrategies = matchStrategies(details, datatftRows)
        val strategies = HashMap<Long, DatatftStrategy>()
        val matchedIds = matchedStrategies.values.filterNotNull().distinct()
        for (chunk in matchedIds.chunked(STRATEGY_CONCURRENCY)) {
            val fetched = chunk.map { id ->
                async { id to fetchStrategy(id) }
            }.awaitAll()
            for ((id, strategy) in fetched) {
                if (strategy != null) strategies[id] = strategy
            }
        }

        val comps = details.mapNotNull { (row, bundle) ->
            buildComp(
                row = row,
                bundle = bundle,
                strategy = strategies[matchedStrategies[row.compId]],
                tables = tables,
                equipNames = equipNames,
                dict = dict,
                iconUrl = { heroId, name -> heroIcon(heroId, name) },
                iconAsset = { heroId, name -> heroAsset(heroId, name) },
            )
        }
        if (comps.isEmpty()) throw IOException("Không dựng được đội hình từ dữ liệu meta")

        val augments = buildAugments(hexRows, comps, dict)
        JccMetaSnapshot(
            schema = 1,
            season = season,
            patch = patch,
            updatedAt = rank?.updatedAt?.takeIf { it.isNotBlank() } ?: java.text.SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss",
                java.util.Locale.US,
            ).format(java.util.Date(now)),
            fetchedAt = now,
            source = "dataj.cc + jcc.datatft.com",
            comps = comps,
            augments = augments,
        )
    }

    private data class DetailBundle(
        val detail: DataJCompDetail,
        val recommendedHexes: List<DataJRecAugment>,
    )

    private data class RankBundle(
        val rows: List<DatatftRankRow>,
        val updatedAt: String,
    )

    private fun selectRows(rows: List<DataJCompRow>): List<DataJCompRow> {
        val tierRank = mapOf("S" to 0, "A" to 1, "B" to 2, "C" to 3, "D" to 4)
        val sorted = rows.sortedWith(
            compareBy<DataJCompRow>(
                { tierRank[it.tier.uppercase()] ?: 9 },
                { it.avgPlacement },
                { -it.sampleCount },
            ),
        )
        val meaningful = sorted.filter { it.sampleCount >= 100 }.take(MAX_COMPS)
        return if (meaningful.size >= 12) meaningful else sorted.take(MAX_COMPS)
    }

    private suspend fun fetchDetail(row: DataJCompRow): DetailBundle {
        return runCatching {
            val rsc = JccMetaParser.extractRsc(getText("$DATAJ_COMP_URL/${row.compId}", dataJHeaders()))
            val detail = JccMetaParser.parseDataJDetail(rsc)
                ?: DataJCompDetail(
                    compId = row.compId,
                    name = row.name,
                    heroes = row.heroes,
                    traits = row.traits,
                    avgPlacement = row.avgPlacement,
                    top4Rate = row.top4Rate,
                    winRate = row.winRate,
                    pickRate = row.pickRate,
                    sampleCount = row.sampleCount,
                    tier = row.tier,
                )
            val hexes = JccMetaParser.parseDataJRecommendedHexes(rsc)
            DetailBundle(detail, hexes)
        }.getOrElse {
            DetailBundle(
                DataJCompDetail(
                    compId = row.compId,
                    name = row.name,
                    heroes = row.heroes,
                    traits = row.traits,
                    avgPlacement = row.avgPlacement,
                    top4Rate = row.top4Rate,
                    winRate = row.winRate,
                    pickRate = row.pickRate,
                    sampleCount = row.sampleCount,
                    tier = row.tier,
                ),
                emptyList(),
            )
        }
    }

    private suspend fun fetchRank(season: Int): RankBundle {
        val raw = postJson(
            DATATFT_RANK_URL,
            "{\"season\":\"$season\"}",
            datatftHeaders(),
        )
        val rows = JccMetaParser.parseDatatftRank(raw)
        val updatedAt = runCatching {
            val root = JccMetaParser.json.parseToJsonElement(raw).jsonObject
            val data = root["data"] as? JsonObject
            (data?.get("updateTime") as? JsonPrimitive)?.content.orEmpty()
        }.getOrDefault("")
        return RankBundle(rows, updatedAt)
    }

    private suspend fun fetchTables(season: Int): DatatftCodeTables {
        val home = getText("$DATATFT_BASE/", mapOf("User-Agent" to USER_AGENT, "Referer" to "$DATATFT_BASE/"))
        val indexPath = Regex("src=\"(/assets/index-[^\"]+\\.js)\"").find(home)?.groupValues?.get(1)
            ?: return DatatftCodeTables()
        val indexJs = getText("$DATATFT_BASE$indexPath", mapOf("User-Agent" to USER_AGENT, "Referer" to "$DATATFT_BASE/"))
        val loadData = Regex("assets/loadData-[a-zA-Z0-9_\\-]+\\.js").find(indexJs)?.value
            ?: return DatatftCodeTables()
        val loadJs = getText("$DATATFT_BASE/$loadData", mapOf("User-Agent" to USER_AGENT, "Referer" to "$DATATFT_BASE/"))
        val h5Name = Regex("h5-data-cn-$season-[a-zA-Z0-9_\\-]+\\.json").find(loadJs)?.value
            ?: return DatatftCodeTables()
        val h5Json = getText("$DATATFT_BASE/assets/$h5Name", mapOf("User-Agent" to USER_AGENT, "Referer" to "$DATATFT_BASE/"))
        return JccMetaParser.parseDatatftTables(h5Json, season)
    }

    private suspend fun fetchStrategy(id: Long): DatatftStrategy? = runCatching {
        JccMetaParser.parseDatatftStrategy(
            postJson(DATATFT_STRATEGY_URL, "{\"id\":$id}", datatftHeaders()),
        )
    }.getOrNull()

    private fun matchStrategies(
        details: List<Pair<DataJCompRow, DetailBundle>>,
        datatftRows: List<Pair<DatatftRankRow, List<String>>>,
    ): Map<String, Long?> {
        val result = HashMap<String, Long?>()
        for ((row, bundle) in details) {
            val names = bundle.detail.heroes.map { it.heroName }.filter { it.isNotBlank() }.toSet()
                .ifEmpty { row.heroes.map { it.heroName }.filter { it.isNotBlank() }.toSet() }
            var bestId: Long? = null
            var bestScore = 0
            for ((dt, dtNames) in datatftRows) {
                val overlap = names.intersect(dtNames.toSet()).size
                val titleBonus = if (JccText.normalize(dt.title) == JccText.normalize(row.name)) 1 else 0
                val score = overlap * 10 + titleBonus
                if (score > bestScore) {
                    bestScore = score
                    bestId = dt.id
                }
            }
            val overlap = bestId?.let { id ->
                val dtNames = datatftRows.firstOrNull { it.first.id == id }?.second.orEmpty().toSet()
                names.intersect(dtNames).size
            } ?: 0
            result[row.compId] = if (overlap >= 2) bestId else null
        }
        return result
    }

    private fun buildComp(
        row: DataJCompRow,
        bundle: DetailBundle,
        strategy: DatatftStrategy?,
        tables: DatatftCodeTables?,
        equipNames: Map<String, String>,
        dict: JccNameDictionary,
        iconUrl: (heroId: String, name: String) -> String = { _, _ -> "" },
        iconAsset: (heroId: String, name: String) -> String = { _, _ -> "" },
    ): JccComp? {
        val detail = bundle.detail
        val name = detail.name.ifBlank { row.name }
        if (name.isBlank()) return null
        val decoded = strategy?.let { JccMetaParser.decodeTeamUrl(it.teamUrl, tables ?: DatatftCodeTables()) }
        val dtPositions = decoded?.cells.orEmpty().associateBy { it.name }

        val equipsByCompHero = HashMap<String, MutableList<String>>()
        val equipsByHero = HashMap<String, MutableList<String>>()
        for (equip in detail.equips) {
            val equipName = equipNames[equip.equipId] ?: continue
            if (equip.compHeroId.isNotBlank()) {
                equipsByCompHero.getOrPut(equip.compHeroId) { ArrayList() }.add(equipName)
            }
            if (equip.heroId.isNotBlank()) {
                equipsByHero.getOrPut(equip.heroId) { ArrayList() }.add(equipName)
            }
        }

        val units = ArrayList<JccCompUnit>()
        val seenUnits = HashSet<String>()
        val heroes = detail.heroes.ifEmpty { row.heroes }
            .sortedWith(
                compareBy<DataJHeroRow>(
                    { if (it.isCarry) 0 else if (it.isSubCarry) 1 else if (it.isCore) 2 else 3 },
                    { -it.price },
                ),
            )
        for (hero in heroes) {
            val heroName = hero.heroName.trim()
            if (heroName.isBlank() || !seenUnits.add(JccText.normalize(heroName))) continue
            val rawItems = equipsByCompHero[hero.id]
                ?: equipsByHero[hero.heroId]
                ?: emptyList()
            val items = rawItems.take(3).map {
                JccName(it, dict.vi(JccNameKind.ITEM, it), dict.recipe(it))
            }
            var boardRow = -1
            var boardCol = -1
            val position = hero.position?.split(",")?.takeIf { it.size == 2 }
            if (position != null) {
                val r = position[0].trim().toIntOrNull()?.minus(1)
                val c = position[1].trim().toIntOrNull()?.minus(1)
                if (r != null && c != null && r in 0 until JccBoard.ROWS && c in 0 until JccBoard.COLS) {
                    boardRow = r
                    boardCol = c
                }
            }
            val dtCell = dtPositions[heroName]
            if (boardRow < 0 && dtCell != null) {
                boardRow = dtCell.row
                boardCol = dtCell.col
            }
            val stars = if (hero.heroStarNum == 3) 3 else dtCell?.stars ?: 2
            units += JccCompUnit(
                id = hero.heroId,
                name = heroName,
                nameVi = dict.vi(JccNameKind.CHAMPION, heroName),
                iconUrl = iconUrl(hero.heroId, heroName),
                iconAsset = iconAsset(hero.heroId, heroName),
                cost = hero.price,
                isCarry = hero.isCarry,
                isSubCarry = hero.isSubCarry,
                isCore = hero.isCore,
                stars = stars,
                row = boardRow,
                col = boardCol,
                items = items,
            )
        }
        if (units.size < 2) return null

        val traitNames = (detail.traits.ifEmpty { row.traits }).distinct()
        val traits = traitNames.map { JccName(it, dict.vi(JccNameKind.TRAIT, it)) }

        val compAugments = ArrayList<JccCompAugment>()
        val seenAugments = HashSet<String>()
        for (rec in bundle.recommendedHexes) {
            val key = JccText.normalize(rec.name)
            if (!seenAugments.add(key)) continue
            compAugments += JccCompAugment(
                name = rec.name,
                nameVi = dict.vi(JccNameKind.AUGMENT, rec.name),
                pickRate = rec.pickRate,
                pickCount = rec.pickCount,
            )
        }
        for (augmentName in decoded?.augments.orEmpty()) {
            val key = JccText.normalize(augmentName)
            if (!seenAugments.add(key)) continue
            compAugments += JccCompAugment(
                name = augmentName,
                nameVi = dict.vi(JccNameKind.AUGMENT, augmentName),
            )
        }

        val tips = ArrayList<JccTip>()
        if (strategy != null) {
            val fields = listOf(
                "Tổng quan" to strategy.core,
                "Khởi đầu" to strategy.open,
                "Đầu trận" to strategy.earlyDesc,
                "Giữa trận" to strategy.midDesc,
                "Cuối trận" to strategy.finalDesc,
            )
            for ((stage, raw) in fields) {
                val text = raw.replace(Regex("\\s+"), " ").trim()
                if (text.isNotEmpty()) tips += JccTip(stage = stage, text = text.take(600))
            }
        }

        return JccComp(
            id = "jcc_${row.compId}",
            name = name,
            nameVi = dict.heuristicCompName(name),
            tier = (detail.tier.ifBlank { row.tier }).uppercase().ifBlank { "B" },
            avgPlacement = detail.avgPlacement,
            top4Rate = detail.top4Rate,
            winRate = detail.winRate,
            pickRate = detail.pickRate,
            sampleCount = detail.sampleCount,
            units = units,
            traits = traits,
            augments = compAugments,
            tips = tips,
            gameCode = detail.gameCode.ifBlank { strategy?.jccCode.orEmpty() },
            source = "dataj.cc" + if (strategy != null) " + jcc.datatft.com" else "",
            difficulty = strategy?.difficulty.orEmpty(),
            style = strategy?.tags?.joinToString(" ").orEmpty(),
        )
    }

    private fun buildAugments(
        hexRows: List<DataJHexRow>,
        comps: List<JccComp>,
        dict: JccNameDictionary,
    ): List<JccAugment> {
        val result = ArrayList<JccAugment>()
        val seen = HashSet<String>()
        for (row in hexRows) {
            val key = JccText.normalize(row.name)
            if (!seen.add(key)) continue
            result += JccAugment(
                id = row.hexId,
                name = row.name,
                nameVi = dict.vi(JccNameKind.AUGMENT, row.name),
                avgPlacement = row.avgPlacement,
                top4Rate = row.top4Rate,
                winRate = row.winRate,
                sampleCount = row.sampleCount,
                roundStats = row.roundStats.map {
                    JccAugmentRound(
                        label = it.label,
                        avgPlacement = it.avgPlacement,
                        top4Rate = it.top4Rate,
                        winRate = it.winRate,
                        sampleCount = it.sampleCount,
                    )
                },
            )
        }
        for (comp in comps) {
            for (augment in comp.augments) {
                val key = JccText.normalize(augment.name)
                if (!seen.add(key)) continue
                result += JccAugment(
                    name = augment.name,
                    nameVi = augment.nameVi.ifBlank { dict.vi(JccNameKind.AUGMENT, augment.name) },
                )
            }
        }
        return result
    }

    private fun dictionaryOrLoad(): JccNameDictionary {
        val current = dictionary
        if (current !== JccNameDictionary.Empty) return current
        val loaded = runCatching { dictionaryLoader() }.getOrDefault(JccNameDictionary.Empty)
        dictionary = loaded
        return loaded
    }

    private fun persist(snapshot: JccMetaSnapshot) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val temp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
            temp.writeText(JccMetaParser.json.encodeToString(JccMetaSnapshot.serializer(), snapshot))
            if (!temp.renameTo(cacheFile)) {
                cacheFile.writeText(temp.readText())
                temp.delete()
            }
        }
    }

    private suspend fun getText(url: String, headers: Map<String, String>): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (key, value) -> builder.header(key, value) }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} từ ${java.net.URI(url).host}")
            response.body?.string() ?: throw IOException("Phản hồi rỗng từ ${java.net.URI(url).host}")
        }
    }

    private suspend fun postJson(url: String, body: String, headers: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(url)
                .post(body.toRequestBody(JSON_MEDIA))
            headers.forEach { (key, value) -> builder.header(key, value) }
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} từ ${java.net.URI(url).host}")
                response.body?.string() ?: throw IOException("Phản hồi rỗng từ ${java.net.URI(url).host}")
            }
        }

    private fun dataJHeaders(): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "zh-CN,zh;q=0.9",
    )

    private fun dataJApiHeaders(): Map<String, String> = dataJHeaders() + mapOf(
        "Accept" to "application/json, text/plain, */*",
        "Referer" to "$DATAJ_BASE/",
    )

    private fun datatftHeaders(): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Referer" to "$DATATFT_BASE/",
        "Origin" to DATATFT_BASE,
        "Content-Type" to "application/json",
        "Accept" to "application/json, text/plain, */*",
        "Accept-Language" to "zh-CN",
        "App-Platform" to "jcc",
    )

    private companion object {
        const val KEY_SELECTED_COMP = "selected_comp_id"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val DATAJ_BASE = "https://www.dataj.cc"
        const val DATAJ_COMP_URL = "$DATAJ_BASE/comp"
        const val DATAJ_HEX_URL = "$DATAJ_BASE/hex"
        const val DATAJ_EQUIP_URL = "$DATAJ_BASE/equip"
        const val DATATFT_BASE = "https://jcc.datatft.com"
        const val DATATFT_API = "https://api.datatft.com"
        const val DATATFT_RANK_URL = "$DATATFT_API/team/rank"
        const val DATATFT_STRATEGY_URL = "$DATATFT_API/team/strategy"
        const val MAX_COMPS = 16
        const val DETAIL_CONCURRENCY = 4
        const val STRATEGY_CONCURRENCY = 4
        const val AUTO_REFRESH_MS = 30 * 60 * 1000L
        const val CHECK_INTERVAL_MS = 15 * 60 * 1000L
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        fun readAsset(context: Context, path: String): String? =
            runCatching { context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
    }
}
