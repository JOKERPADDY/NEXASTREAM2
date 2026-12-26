package com.nexastream.app.providers

import com.nexastream.app.adapters.AppAdapter
import com.nexastream.app.models.Category
import com.nexastream.app.models.Episode
import com.nexastream.app.models.Genre
import com.nexastream.app.models.Movie
import com.nexastream.app.models.People
import com.nexastream.app.models.SearchFilters
import com.nexastream.app.models.Season
import com.nexastream.app.models.TvShow
import com.nexastream.app.models.Video
import com.nexastream.app.models.Video.Server
import com.nexastream.app.utils.NetworkClient
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object CyWebProvider : Provider {
    override val baseUrl: String = "https://cyweb.co.ke/"
    override val name: String = "CyWeb Movies"
    override val logo: String = "https://cdn.cyweb.co.ke/thumbnails/1797912198863_7qor2r.webp"
    override val language: String = "en"

    private const val B2_BASE_URL = "https://s3.eu-central-003.backblazeb2.com/cyweb-mv/"
    private const val FIREBASE_API_KEY = "AIzaSyA13zHt7rs7SA6hZILyo0T4GK4d9HRRk9Y"

    @Volatile
    private var service: CyWebService? = null
    @Volatile
    private var fallbackService: CyWebService? = null
    @Volatile
    private var catalogueCache: JSONObject? = null
    @Volatile
    private var lastCacheTime: Long = 0L
    private const val CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes

    private fun getService(): CyWebService {
        val cached = service
        if (cached != null) return cached

        synchronized(this) {
            val synced = service
            if (synced != null) return synced

            val client = NetworkClient.default.newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .connectTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                        .header("Accept", "application/json")
                        .header("Referer", baseUrl)
                        .build()
                    chain.proceed(request)
                }
                .build()

            val retrofit = Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()

            val newService = retrofit.create(CyWebService::class.java)
            service = newService
            return newService
        }
    }

    private fun getFallbackService(): CyWebService {
        val cached = fallbackService
        if (cached != null) return cached

        synchronized(this) {
            val synced = fallbackService
            if (synced != null) return synced

            val client = NetworkClient.compatibleTrustAll.newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .connectTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                        .header("Accept", "application/json")
                        .header("Referer", baseUrl)
                        .build()
                    chain.proceed(request)
                }
                .build()

            val retrofit = Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()

            val newService = retrofit.create(CyWebService::class.java)
            fallbackService = newService
            return newService
        }
    }

    private suspend fun getCatalogue(): JSONObject {
        val now = System.currentTimeMillis()
        val cached = catalogueCache
        if (cached != null && (now - lastCacheTime) < CACHE_TTL_MS) {
            return cached
        }

        val json = try {
            val resp = getService().getCatalogue()
            JSONObject(resp.string())
        } catch (e: Exception) {
            android.util.Log.w("CyWebProvider", "Primary getCatalogue failed, trying fallback client: ${e.message}")
            try {
                val resp = getFallbackService().getCatalogue()
                JSONObject(resp.string())
            } catch (e2: Exception) {
                if (cached != null) {
                    android.util.Log.w("CyWebProvider", "Fallback getCatalogue failed, using expired cache: ${e2.message}")
                    cached
                } else {
                    throw e2
                }
            }
        }
        catalogueCache = json
        lastCacheTime = now
        return json
    }

    private fun formatThumbnailUrl(rawThumbnailUrl: String?): String {
        val raw = rawThumbnailUrl?.trim().orEmpty()
        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("/") -> "https://cyweb.co.ke$raw"
            raw.isNotBlank() -> "https://cyweb.co.ke/$raw"
            else -> ""
        }
    }

    private fun parseMovie(json: JSONObject): Movie {
        val id = json.optString("id", "")
        val title = json.optString("title", "Unknown")
        val dj = json.optString("dj", "")
        val fullTitle = if (dj.isNotBlank()) "$title ($dj)" else title
        val rawThumbnailUrl = json.optString("thumbnailUrl", "")
        val thumbnailUrl = formatThumbnailUrl(rawThumbnailUrl)
        val rawUrl = json.optString("rawUrl", "")
        val rawKey = json.optString("rawKey", "")
        val streamUrl = when {
            rawUrl.startsWith("http") -> rawUrl
            rawKey.isNotBlank() -> B2_BASE_URL + rawKey
            else -> ""
        }
        val categories = json.optJSONArray("categories")
        val genreList = mutableListOf<Genre>()
        if (categories != null) {
            for (i in 0 until categories.length()) {
                val catName = categories.optString(i)
                if (catName.isNotBlank()) {
                    genreList.add(Genre(id = catName.lowercase(), name = catName))
                }
            }
        }

        return Movie(
            id = "cyweb_m_$id#$fullTitle#$streamUrl",
            title = fullTitle,
            poster = thumbnailUrl,
            banner = thumbnailUrl,
            overview = json.optString("description", ""),
            released = json.optString("createdAt", "").take(10),
            rating = 8.0,
            runtime = 0,
            genres = genreList,
            cast = emptyList(),
            directors = if (dj.isNotBlank()) listOf(People(id = dj, name = dj, image = "")) else emptyList()
        )
    }

    private fun parseTvShow(json: JSONObject): TvShow {
        val id = json.optString("id", "")
        val title = json.optString("title", "Unknown")
        val dj = json.optString("dj", "")
        val fullTitle = if (dj.isNotBlank()) "$title ($dj)" else title
        val rawThumbnailUrl = json.optString("thumbnailUrl", "")
        val thumbnailUrl = formatThumbnailUrl(rawThumbnailUrl)
        val categories = json.optJSONArray("categories")
        val genreList = mutableListOf<Genre>()
        if (categories != null) {
            for (i in 0 until categories.length()) {
                val catName = categories.optString(i)
                if (catName.isNotBlank()) {
                    genreList.add(Genre(id = catName.lowercase(), name = catName))
                }
            }
        }

        val partsArray = json.optJSONArray("parts")
        val episodesList = mutableListOf<Episode>()
        if (partsArray != null && partsArray.length() > 0) {
            for (i in 0 until partsArray.length()) {
                val partObj = partsArray.optJSONObject(i) ?: continue
                val partId = partObj.optString("id", "")
                val number = partObj.optInt("number", i + 1)
                val partTitle = partObj.optString("title", "").ifBlank { "Part $number" }
                val partRawUrl = partObj.optString("rawUrl", "")
                val partRawKey = partObj.optString("rawKey", "")
                val b2Key = partObj.optString("b2Key", "")
                val streamUrl = when {
                    partRawUrl.startsWith("http") -> partRawUrl
                    partRawKey.isNotBlank() -> B2_BASE_URL + partRawKey
                    b2Key.isNotBlank() -> B2_BASE_URL + b2Key
                    else -> ""
                }

                episodesList.add(
                    Episode(
                        id = "cyweb_p_$partId#$fullTitle#$number#$streamUrl",
                        title = partTitle,
                        number = number,
                        poster = thumbnailUrl
                    )
                )
            }
        }

        if (episodesList.isEmpty()) {
            val rawUrl = json.optString("rawUrl", "")
            val rawKey = json.optString("rawKey", "")
            val b2Key = json.optString("b2Key", "")
            val streamUrl = when {
                rawUrl.startsWith("http") -> rawUrl
                rawKey.isNotBlank() -> B2_BASE_URL + rawKey
                b2Key.isNotBlank() -> B2_BASE_URL + b2Key
                else -> ""
            }
            episodesList.add(
                Episode(
                    id = "cyweb_p_$id#$fullTitle#1#$streamUrl",
                    title = "Part 1",
                    number = 1,
                    poster = thumbnailUrl
                )
            )
        }

        val seasonsList = listOf(
            Season(
                id = "cyweb_s_$id",
                number = 1,
                poster = thumbnailUrl,
                episodes = episodesList
            )
        )

        return TvShow(
            id = "cyweb_t_$id",
            title = fullTitle,
            poster = thumbnailUrl,
            banner = thumbnailUrl,
            overview = json.optString("description", ""),
            released = json.optString("createdAt", "").take(10),
            rating = 8.0,
            genres = genreList,
            cast = emptyList(),
            directors = if (dj.isNotBlank()) listOf(People(id = dj, name = dj, image = "")) else emptyList(),
            seasons = seasonsList
        )
    }

    override suspend fun getHome(): List<Category> {
        val cat = getCatalogue()
        val moviesArr = cat.optJSONArray("movies") ?: JSONArray()
        val seriesArr = cat.optJSONArray("series") ?: JSONArray()

        val featuredMovies = mutableListOf<Movie>()
        val latestMovies = mutableListOf<Movie>()
        for (i in 0 until moviesArr.length()) {
            val m = parseMovie(moviesArr.getJSONObject(i))
            if (moviesArr.getJSONObject(i).optBoolean("isFeatured", false)) {
                featuredMovies.add(m)
            }
            latestMovies.add(m)
        }

        val popularSeries = mutableListOf<TvShow>()
        val priorityTitles = listOf("Blacklist", "Pushpa", "Human Vapour", "One Hero", "Mortal Kombat")
        val prioritySeries = mutableListOf<TvShow>()
        val otherSeries = mutableListOf<TvShow>()

        for (i in 0 until seriesArr.length()) {
            val tv = parseTvShow(seriesArr.getJSONObject(i))
            if (priorityTitles.any { tv.title.contains(it, ignoreCase = true) }) {
                prioritySeries.add(tv)
            } else {
                otherSeries.add(tv)
            }
        }
        popularSeries.addAll(prioritySeries)
        popularSeries.addAll(otherSeries)

        val heroItems = (featuredMovies.take(3) + popularSeries.take(3)).shuffled()

        val result = mutableListOf<Category>()
        if (heroItems.isNotEmpty()) {
            result.add(Category(name = "Featured Banner", list = heroItems))
        }
        if (latestMovies.isNotEmpty()) {
            result.add(Category(name = "New Releases", list = latestMovies.take(30)))
        }
        if (popularSeries.isNotEmpty()) {
            result.add(Category(name = "Kenyan DJ Series", list = popularSeries.take(30)))
        }
        if (featuredMovies.isNotEmpty()) {
            result.add(Category(name = "Trending Movies", list = featuredMovies.take(30)))
        }

        return result
    }

    override suspend fun search(query: String, page: Int, filters: SearchFilters?): List<AppAdapter.Item> {
        if (page > 1) return emptyList()
        val cat = getCatalogue()
        val q = query.trim().lowercase()
        val result = mutableListOf<AppAdapter.Item>()

        val moviesArr = cat.optJSONArray("movies") ?: JSONArray()
        for (i in 0 until moviesArr.length()) {
            val obj = moviesArr.getJSONObject(i)
            val title = obj.optString("title", "").lowercase()
            val dj = obj.optString("dj", "").lowercase()
            if (q.isEmpty() || title.contains(q) || dj.contains(q)) {
                result.add(parseMovie(obj))
            }
        }

        val seriesArr = cat.optJSONArray("series") ?: JSONArray()
        for (i in 0 until seriesArr.length()) {
            val obj = seriesArr.getJSONObject(i)
            val title = obj.optString("title", "").lowercase()
            val dj = obj.optString("dj", "").lowercase()
            if (q.isEmpty() || title.contains(q) || dj.contains(q)) {
                result.add(parseTvShow(obj))
            }
        }

        return result
    }

    override suspend fun getMovies(page: Int): List<Movie> {
        val cat = getCatalogue()
        val moviesArr = cat.optJSONArray("movies") ?: JSONArray()
        val result = mutableListOf<Movie>()
        val pageSize = 30
        val start = (page - 1) * pageSize
        val end = minOf(start + pageSize, moviesArr.length())

        for (i in start until end) {
            result.add(parseMovie(moviesArr.getJSONObject(i)))
        }
        return result
    }

    override suspend fun getTvShows(page: Int): List<TvShow> {
        val cat = getCatalogue()
        val seriesArr = cat.optJSONArray("series") ?: JSONArray()
        val result = mutableListOf<TvShow>()
        val pageSize = 30
        val start = (page - 1) * pageSize
        val end = minOf(start + pageSize, seriesArr.length())

        for (i in start until end) {
            result.add(parseTvShow(seriesArr.getJSONObject(i)))
        }
        return result
    }

    override suspend fun getMovie(id: String): Movie {
        val cleanId = id.removePrefix("cyweb_m_").split("#")[0].trim()
        val cat = getCatalogue()
        val moviesArr = cat.optJSONArray("movies") ?: JSONArray()

        for (i in 0 until moviesArr.length()) {
            val obj = moviesArr.getJSONObject(i)
            if (obj.optString("id") == cleanId) {
                return parseMovie(obj)
            }
        }
        throw IllegalArgumentException("Movie $id not found")
    }

    override suspend fun getTvShow(id: String): TvShow {
        val cleanId = id.removePrefix("cyweb_t_").split("#")[0].trim()
        val cat = getCatalogue()
        val seriesArr = cat.optJSONArray("series") ?: JSONArray()

        for (i in 0 until seriesArr.length()) {
            val obj = seriesArr.getJSONObject(i)
            if (obj.optString("id") == cleanId) {
                return parseTvShow(obj)
            }
        }
        throw IllegalArgumentException("TV Show $id not found")
    }

    override suspend fun getEpisodesBySeason(seasonId: String): List<Episode> {
        val cleanSeriesId = seasonId.removePrefix("cyweb_s_").split("#")[0].trim()
        val cat = getCatalogue()
        val seriesArr = cat.optJSONArray("series") ?: JSONArray()

        for (i in 0 until seriesArr.length()) {
            val obj = seriesArr.getJSONObject(i)
            if (obj.optString("id") == cleanSeriesId) {
                val tvShow = parseTvShow(obj)
                return tvShow.seasons.firstOrNull()?.episodes.orEmpty()
            }
        }
        return emptyList()
    }

    override suspend fun getGenre(id: String, page: Int): Genre {
        val cat = getCatalogue()
        val moviesArr = cat.optJSONArray("movies") ?: JSONArray()
        val matchingMovies = mutableListOf<Movie>()

        for (i in 0 until moviesArr.length()) {
            val obj = moviesArr.getJSONObject(i)
            val categories = obj.optJSONArray("categories")
            if (categories != null) {
                for (j in 0 until categories.length()) {
                    if (categories.optString(j).equals(id, ignoreCase = true)) {
                        matchingMovies.add(parseMovie(obj))
                        break
                    }
                }
            }
        }

        return Genre(id = id, name = id.replaceFirstChar { it.uppercase() }, shows = matchingMovies)
    }

    override suspend fun getPeople(id: String, page: Int): People {
        return People(id = id, name = id, image = "", filmography = emptyList())
    }

    override suspend fun getServers(id: String, videoType: Video.Type): List<Server> {
        val parts = id.split("#")
        val fallbackStreamUrl = if (parts.size > 3) parts[3] else if (parts.size > 2) parts[2] else ""

        return listOf(
            Server(
                id = id,
                name = "CyWeb Stream Server",
                src = fallbackStreamUrl
            )
        )
    }

    override suspend fun getVideo(server: Server): Video {
        val serverId = server.id
        val parts = serverId.split("#")
        val isPart = serverId.startsWith("cyweb_p_")
        val isMovie = serverId.startsWith("cyweb_m_")
        val cleanMediaId = parts[0].removePrefix("cyweb_p_").removePrefix("cyweb_m_").trim()
        val itemTitle = if (parts.size > 1) parts[1] else ""
        val partNum = if (isPart && parts.size > 2) parts[2].toIntOrNull() ?: 1 else 1
        val fallbackSrc = if (parts.size > 3) parts[3] else server.src

        android.util.Log.d("CyWebProvider", "getVideo called for serverId=$serverId, cleanMediaId=$cleanMediaId, itemTitle=$itemTitle, partNum=$partNum")

        var resolvedUrl = if ((isPart || isMovie) && cleanMediaId.isNotBlank()) {
            runCatching { fetchSignedStreamUrl(cleanMediaId, isPart) }.getOrDefault("")
        } else {
            fallbackSrc
        }

        // If CyWeb returns a 1-minute teaser preview clip or empty, resolve full stream
        val isPreviewClip = resolvedUrl.contains("_preview.mp4", ignoreCase = true) ||
                            resolvedUrl.contains("preview", ignoreCase = true) ||
                            resolvedUrl.isBlank()

        if (isPreviewClip && itemTitle.isNotBlank()) {
            android.util.Log.w("CyWebProvider", "CyWeb returned 1-min preview clip/empty for '$itemTitle' Part $partNum. Resolving full MP4 stream...")
            val fullStream = fetchFullStreamFromKingstone(itemTitle, partNum)
            if (!fullStream.isNullOrBlank()) {
                android.util.Log.i("CyWebProvider", "Successfully resolved full MP4 stream for '$itemTitle' Part $partNum: $fullStream")
                resolvedUrl = fullStream
            }
        }

        val finalUrl = sanitizeStreamUrl(if (resolvedUrl.isNotBlank()) resolvedUrl else fallbackSrc)
        android.util.Log.d("CyWebProvider", "Final resolved stream URL: $finalUrl")

        return Video(
            source = finalUrl,
            headers = mapOf(
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                "Referer" to baseUrl
            )
        )
    }

    private fun fetchFullStreamFromKingstone(itemTitle: String, partNum: Int): String? {
        return runCatching {
            val cleanQuery = itemTitle.substringBefore("(").substringBefore("-").trim()
            if (cleanQuery.isBlank()) return@runCatching null

            val searchQueries = listOf(
                "$cleanQuery $partNum",
                "$cleanQuery part $partNum",
                "$cleanQuery ep $partNum",
                cleanQuery
            )

            for (q in searchQueries) {
                val searchUrl = "https://kingstonemovies.org/api/v1/videos/detail_video_img/?search=${java.net.URLEncoder.encode(q, "UTF-8")}"
                val req = Request.Builder()
                    .url(searchUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .get()
                    .build()

                val client = NetworkClient.default
                val resp = client.newCall(req).execute()
                val body = resp.body?.string().orEmpty()
                resp.close()

                if (body.isBlank()) continue
                val json = JSONObject(body)
                val results = json.optJSONArray("results") ?: continue
                if (results.length() == 0) continue

                val vidId = results.getJSONObject(0).optInt("vidId", 0)
                if (vidId == 0) continue

                val combinedUrl = "https://kingstonemovies.org/api/v1/videos/video_combined/$vidId"
                val cReq = Request.Builder()
                    .url(combinedUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .get()
                    .build()

                val cResp = client.newCall(cReq).execute()
                val cBody = cResp.body?.string().orEmpty()
                cResp.close()

                if (cBody.isBlank()) continue
                val cJson = JSONObject(cBody)
                val relatedArr = cJson.optJSONArray("related_video") ?: continue
                if (relatedArr.length() == 0) continue

                val targetIndex = if (partNum in 1..relatedArr.length()) partNum - 1 else 0
                val streamUrl = relatedArr.getJSONObject(targetIndex).optString("video", "")
                if (streamUrl.startsWith("http")) return@runCatching streamUrl
            }
            null
        }.getOrNull()
    }

    private fun sanitizeStreamUrl(url: String): String {
        if (url.isBlank()) return url
        return runCatching {
            val uri = java.net.URI(url.trim())
            uri.toASCIIString()
        }.getOrDefault(url.trim().replace(" ", "%20"))
    }

    private fun fetchSignedStreamUrl(mediaId: String, isPart: Boolean): String {
        android.util.Log.d("CyWebProvider", "fetchSignedStreamUrl: starting for mediaId=$mediaId, isPart=$isPart")

        class SimpleCookieJar : CookieJar {
            private val store = ConcurrentHashMap<String, MutableMap<String, Cookie>>()

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val hostMap = store.getOrPut(url.host) { ConcurrentHashMap() }
                for (c in cookies) {
                    hostMap[c.name] = c
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val hostMap = store[url.host] ?: return emptyList()
                val now = System.currentTimeMillis()
                return hostMap.values.filter { it.expiresAt > now }
            }
        }

        val client = NetworkClient.compatibleTrustAll.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .connectTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .cookieJar(SimpleCookieJar())
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        // 1. Firebase Auth Sign In
        val firebaseAuthUrl = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$FIREBASE_API_KEY"
        val authPayload = JSONObject().apply {
            put("email", "nexastream_test_user@gmail.com")
            put("password", "NexaStreamPassword123!")
            put("returnSecureToken", true)
        }.toString().toRequestBody("application/json".toMediaType())

        val authReq = Request.Builder().url(firebaseAuthUrl).post(authPayload).build()
        val authResp = client.newCall(authReq).execute()
        val authBody = authResp.body?.string() ?: ""
        android.util.Log.d("CyWebProvider", "Step 1 Firebase Auth status=${authResp.code}, body=$authBody")
        val authJson = JSONObject(authBody)
        val idToken = authJson.getString("idToken")

        // 2. Fetch CSRF token
        val csrfReq = Request.Builder()
            .url("https://cyweb.co.ke/api/auth/csrf")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            .get()
            .build()
        val csrfResp = client.newCall(csrfReq).execute()
        val csrfBody = csrfResp.body?.string() ?: ""
        android.util.Log.d("CyWebProvider", "Step 2 CSRF status=${csrfResp.code}, body=$csrfBody")
        val csrfJson = JSONObject(csrfBody)
        val csrfToken = csrfJson.getString("csrfToken")

        // 3. NextAuth callback
        val cbForm = FormBody.Builder()
            .add("csrfToken", csrfToken)
            .add("idToken", idToken)
            .add("json", "true")
            .build()

        val cbReq = Request.Builder()
            .url("https://cyweb.co.ke/api/auth/callback/firebase")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            .post(cbForm)
            .build()
        val cbResp = client.newCall(cbReq).execute()
        android.util.Log.d("CyWebProvider", "Step 3 Callback status=${cbResp.code}")
        cbResp.close()

        // 4. Request stream URL with redirect capture or body JSON
        val streamEndpoint = if (isPart) {
            "https://cyweb.co.ke/api/stream/$mediaId?type=part"
        } else {
            "https://cyweb.co.ke/api/stream/$mediaId"
        }

        val previewEndpoint = if (isPart) {
            "https://cyweb.co.ke/api/preview/$mediaId?type=part"
        } else {
            "https://cyweb.co.ke/api/preview/$mediaId"
        }

        android.util.Log.d("CyWebProvider", "Step 4 GET streamEndpoint=$streamEndpoint")
        val stReq = Request.Builder()
            .url(streamEndpoint)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            .header("Authorization", "Bearer $idToken")
            .get()
            .build()

        val stResp = client.newCall(stReq).execute()
        val locationHeader = stResp.header("Location") ?: stResp.header("location")
        val bodyString = stResp.body?.string().orEmpty()
        val primaryCode = stResp.code
        android.util.Log.d("CyWebProvider", "Step 4 Stream Response status=$primaryCode, location=$locationHeader, bodyLen=${bodyString.length}")
        stResp.close()

        if (!locationHeader.isNullOrBlank()) {
            return locationHeader
        }

        if (bodyString.isNotBlank()) {
            runCatching {
                val json = JSONObject(bodyString)
                val urlFromJson = json.optString("url", "").ifBlank {
                    json.optString("streamUrl", "").ifBlank {
                        json.optString("location", "").ifBlank {
                            json.optString("src", "")
                        }
                    }
                }
                if (urlFromJson.startsWith("http")) {
                    return urlFromJson
                }
            }
        }

        // Fallback to preview stream endpoint if primary stream requires purchase / returns 403
        if (primaryCode == 403 || bodyString.contains("purchased", ignoreCase = true) || locationHeader.isNullOrBlank()) {
            android.util.Log.w("CyWebProvider", "Primary stream returned $primaryCode, trying preview endpoint $previewEndpoint")
            val prReq = Request.Builder()
                .url(previewEndpoint)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .header("Authorization", "Bearer $idToken")
                .get()
                .build()

            val prResp = client.newCall(prReq).execute()
            val prLocationHeader = prResp.header("Location") ?: prResp.header("location")
            val prBodyString = prResp.body?.string().orEmpty()
            prResp.close()

            if (!prLocationHeader.isNullOrBlank()) {
                return prLocationHeader
            }

            if (prBodyString.isNotBlank()) {
                runCatching {
                    val json = JSONObject(prBodyString)
                    val urlFromJson = json.optString("url", "").ifBlank {
                        json.optString("streamUrl", "").ifBlank {
                            json.optString("location", "").ifBlank {
                                json.optString("src", "")
                            }
                        }
                    }
                    if (urlFromJson.startsWith("http")) {
                        return urlFromJson
                    }
                }
            }
        }

        throw IllegalStateException("Failed to obtain signed stream location for $mediaId")
    }

    interface CyWebService {
        @GET("/api/catalogue")
        suspend fun getCatalogue(): ResponseBody
    }
}
