package app.gamenative.utils

import android.content.Context
import app.gamenative.BuildConfig
import app.gamenative.PrefManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Request
import timber.log.Timber

object ManifestRepository {
    // How long a fetched list of downloadable components (FEX, Proton, DXVK, drivers) is served before it is
    // fetched again. GameNative adds builds during the day (FEX 2611-gn-7 appeared about 18 h after the
    // copy a phone had fetched), and a stale copy is only refreshed in the background, so a new entry shows
    // up one app start after this expires.
    private const val REFRESH_AFTER_MS = 6 * 60 * 60 * 1000L
    private const val MANIFEST_URL = "https://raw.githubusercontent.com/utkarshdalal/GameNative/refs/heads/master/manifest.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshLock = Mutex()

    // Components this build adds on top of the shared upstream list (fetched from MANIFEST_URL), so new
    // defaults can be offered and downloaded without editing that list. Entries whose id is already in
    // the fetched list are ignored.
    private const val LOCAL_EXTRAS_ASSET = "manifest_extras.json"

    @Volatile
    private var localExtras: ManifestData? = null

    suspend fun loadManifest(context: Context): ManifestData =
        mergeExtras(loadBaseManifest(context), loadLocalExtras(context))

    private fun loadLocalExtras(context: Context): ManifestData {
        localExtras?.let { return it }
        val parsed = try {
            context.assets.open(LOCAL_EXTRAS_ASSET).bufferedReader().use { parseManifest(it.readText()) }
        } catch (e: Exception) {
            Timber.w(e, "ManifestRepository: no local extras")
            null
        } ?: ManifestData.empty()
        localExtras = parsed
        return parsed
    }

    /** [base] with each of [extras]' entries, marked [ManifestEntry.pinned], put first in its type's list unless that id is already there. */
    fun mergeExtras(base: ManifestData, extras: ManifestData): ManifestData {
        if (extras.items.isEmpty()) return base
        val items = LinkedHashMap(base.items)
        for ((type, entries) in extras.items) {
            val existing = items[type].orEmpty()
            val ids = existing.mapTo(HashSet()) { it.id.lowercase() }
            val added = entries.filter { ids.add(it.id.lowercase()) }.map { it.copy(pinned = true) }
            if (added.isNotEmpty()) items[type] = added + existing
        }
        return base.copy(items = items)
    }

    private suspend fun loadBaseManifest(context: Context): ManifestData {
        if (BuildConfig.DEBUG) {
            readLocalManifest(context)?.let {
                Timber.i("ManifestRepository: using local debug manifest")
                return it
            }
        }

        val cachedJson = PrefManager.componentManifestJson
        val cachedManifest = parseManifest(cachedJson) ?: ManifestData.empty()
        val lastFetchedAt = PrefManager.componentManifestFetchedAt
        val isStale = System.currentTimeMillis() - lastFetchedAt >= REFRESH_AFTER_MS

        if (cachedJson.isNotEmpty() && !isStale) {
            return cachedManifest
        }

        // A usable cache is served immediately and refreshed in the background, so a game launch
        // never waits on GitHub; only a first run with no cache blocks on the fetch.
        if (parseManifest(cachedJson) != null) {
            refreshScope.launch { refresh() }
            return cachedManifest
        }

        return refresh() ?: cachedManifest
    }

    private suspend fun refresh(): ManifestData? = refreshLock.withLock {
        if (PrefManager.componentManifestJson.isNotEmpty() &&
            System.currentTimeMillis() - PrefManager.componentManifestFetchedAt < REFRESH_AFTER_MS
        ) {
            return@withLock parseManifest(PrefManager.componentManifestJson)
        }
        val fetched = fetchManifestJson() ?: return@withLock null
        val parsed = parseManifest(fetched) ?: return@withLock null
        PrefManager.componentManifestJson = fetched
        PrefManager.componentManifestFetchedAt = System.currentTimeMillis()
        parsed
    }

    private suspend fun fetchManifestJson(): String? = withContext(Dispatchers.IO) {
    try {
        val request = Request.Builder().url(MANIFEST_URL).build()
        Net.http.newCall(request).execute().use { response ->
            response.takeIf { it.isSuccessful }?.body?.string()
        }
    } catch (e: Exception) {
        Timber.e(e, "ManifestRepository: fetch failed")
        null
    }
}

    private fun readLocalManifest(context: Context): ManifestData? = try {
        context.assets.open("manifest.json").bufferedReader().use { parseManifest(it.readText()) }
    } catch (e: Exception) {
        null
    }

    fun parseManifest(jsonString: String?): ManifestData? {
        if (jsonString.isNullOrBlank()) return null
        return try {
            json.decodeFromString<ManifestData>(jsonString)
        } catch (e: Exception) {
            Timber.e(e, "ManifestRepository: parse failed")
            null
        }
    }
}
