package com.hongguo.android

import com.hongguo.account.protocol.RankBoard
import com.hongguo.account.protocol.RankPage
import com.hongguo.account.protocol.RelatedWork
import com.hongguo.account.protocol.UpcomingRankPage
import com.hongguo.account.protocol.WebsiteCatalogClient
import com.hongguo.account.protocol.RelatedWorksClient
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import com.hongguo.api.service.Client
import com.hongguo.api.service.AppSource
import com.hongguo.api.service.PlaybackDevice
import com.hongguo.api.service.PublicEpisodeSource
import com.hongguo.api.service.Stream
import com.hongguo.api.service.ProgressiveMedia
import com.hongguo.api.util.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class DramaCard(
    val id: String,
    val title: String,
    val cover: String,
    val episodeCount: Int,
    val summary: String,
)

data class Episode(val id: String, val index: Int, val title: String)

/** One entry of the detail payload's celebrities list; upstream may omit any field. */
data class CastMember(
    val id: String,
    val name: String,
    val role: String,
    val avatar: String,
    val intro: String,
)

data class DramaDetail(
    val id: String,
    val title: String,
    val cover: String,
    val summary: String,
    val episodes: List<Episode>,
    /** Empty when the platform returns no cast data; the detail page hides the section then. */
    val cast: List<CastMember> = emptyList(),
    /** Official heat text from the detail payload, e.g. "红果热度值8480万". */
    val heatText: String = "",
    /** Numeric heat, shown when the text is absent. */
    val hotScore: Long = 0,
    /** Followers/favorites count from the detail payload. */
    val favorites: Long = 0,
)

data class DramaPage(val items: List<DramaCard>, val hasMore: Boolean, val nextOffset: Int)
data class PreparedVideo(
    val episodeId: String,
    val path: String,
    val requestId: Long = 0,
    val session: ProgressiveMedia.Session? = null,
    val qualityLabel: String = "",
)

/** UI uses the on-device Java core directly; no localhost service is involved. */
class DramaRepository {
    suspend fun discover(feed: HomeFeed, offset: Int, seenIds: List<String>): DramaPage =
        runInterruptible(Dispatchers.IO) {
            val start = offset.coerceAtLeast(0)
            val seen = DiscoveryMapper.seenTail(seenIds)
            when (feed) {
                HomeFeed.RECOMMEND -> {
                    val page = Client.browsePage("short_play", mapOf("sort" to "hot_score", "limit" to "18"), seen, start)
                    DiscoveryMapper.page(page.items, page.hasMore, page.nextSkip, start, seen)
                }
                HomeFeed.GUESS -> throw IllegalStateException("Đề xuất cá nhân được tải từ luồng tài khoản")
                HomeFeed.LATEST -> {
                    val page = Client.latestPage("short_play", false, DiscoveryMapper.PAGE_SIZE, start == 0, seen, start)
                    DiscoveryMapper.page(page.items, page.hasMore, page.nextSkip, start, seen)
                }
                HomeFeed.COMIC -> {
                    val page = Client.rankPage("recommend", DiscoveryMapper.PAGE_SIZE, start)
                    DiscoveryMapper.page(page.items, page.hasMore, page.nextOffset, start, seen)
                }
            }
        }

    suspend fun filters(genre: String): List<FilterGroup> = runInterruptible(Dispatchers.IO) {
        DiscoveryMapper.filterGroups(Client.filters(genre))
    }

    suspend fun browse(selection: BrowseSelection, offset: Int, seenIds: List<String>): DramaPage =
        runInterruptible(Dispatchers.IO) {
            val start = offset.coerceAtLeast(0)
            val seen = DiscoveryMapper.seenTail(seenIds)
            val page = Client.browsePage(selection.genre, DiscoveryMapper.options(selection), seen, start)
            DiscoveryMapper.page(page.items, page.hasMore, page.nextSkip, start, seen)
        }

    /** 真人短剧用官方今日标记，漫剧和 AI 剧沿用官网近 7 天上架范围。 */
    suspend fun calendarLatest(genre: String, offset: Int, seenIds: List<String>): DramaPage =
        runInterruptible(Dispatchers.IO) {
            val start = offset.coerceAtLeast(0)
            val seen = DiscoveryMapper.seenTail(seenIds)
            val page = Client.latestPage(genre, genre == "short_play", DiscoveryMapper.PAGE_SIZE, start == 0, seen, start)
            DiscoveryMapper.page(page.items, page.hasMore, page.nextSkip, start, seen)
        }

    suspend fun calendarRecent14(genre: String, offset: Int, seenIds: List<String>): DramaPage =
        runInterruptible(Dispatchers.IO) {
            val start = offset.coerceAtLeast(0)
            val seen = DiscoveryMapper.seenTail(seenIds)
            val page = Client.browsePage(genre, mapOf("sort" to "online_time", "days" to "days_14", "limit" to DiscoveryMapper.PAGE_SIZE.toString()), seen, start)
            DiscoveryMapper.page(page.items, page.hasMore, page.nextSkip, start, seen)
        }

    suspend fun search(query: String, offset: Int): DramaPage = runInterruptible(Dispatchers.IO) {
        val page = Client.searchPage(query, 20, offset)
        val cards = page.items.mapNotNull { raw ->
            val item = Json.optObj(raw) ?: return@mapNotNull null
            val id = Json.optStr(item["series_id"], "")
            if (id.isBlank()) return@mapNotNull null
            DramaCard(
                id = id,
                title = Json.optStr(item["title"], "Phim chưa đặt tên"),
                cover = Json.optStr(item["cover"], ""),
                episodeCount = Json.optInt(item["episode_cnt"], 0),
                summary = Json.optStr(item["abstract"], ""),
            )
        }
        DramaPage(cards, page.hasMore, page.nextSkip)
    }

    private val publicHttp by lazy { OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build() }
    private val relatedClient by lazy { RelatedWorksClient(publicHttp) }
    private val websiteClient by lazy { WebsiteCatalogClient(publicHttp) }

    suspend fun rank(board: RankBoard, page: Int): RankPage = runInterruptible(Dispatchers.IO) { websiteClient.rank(board, page) }

    internal suspend fun calendarUpcoming(page: Int): UpcomingRankPage =
        runInterruptible(Dispatchers.IO) { websiteClient.upcomingRank(page) }

    suspend fun actorRank(board: ActorRankBoard, cursor: ActorRankCursor?): ActorRankPage = runInterruptible(Dispatchers.IO) {
        ActorRankCatalog.page(board, cursor)
    }

    suspend fun suggestions(query: String): List<String> = runInterruptible(Dispatchers.IO) { websiteClient.suggestions(query) }

    suspend fun related(id: String): List<RelatedWork> = runInterruptible(Dispatchers.IO) { relatedClient.related(id) }

    /** 待上线作品的预计上线文案；查不到时为空。 */
    suspend fun upcomingRelease(work: RelatedWork): String = runInterruptible(Dispatchers.IO) {
        val release = Client.upcomingRelease(work.series.id, work.series.title) ?: return@runInterruptible ""
        releaseLabel(Json.optStr(release["text"], ""), Json.optLong(release["publish_at"], 0))
    }

    suspend fun details(card: DramaCard): DramaDetail = runInterruptible(Dispatchers.IO) {
        val result = Client.getEpisodes(card.id)
        val meta = Json.optObj(result["meta"]) ?: emptyMap<String, Any>()
        val episodes = Json.optArr(result["episodes"]).mapNotNull { raw ->
            val item = Json.optObj(raw) ?: return@mapNotNull null
            val id = Json.optStr(item["vid"], "")
            if (id.isBlank()) return@mapNotNull null
            Episode(id, Json.optInt(item["index"], 0), Json.optStr(item["title"], ""))
        }.sortedBy { it.index }
        if (episodes.isEmpty()) throw IOException("EMPTY_EPISODES")
        // Client normalizes celebrity rows to Chinese keys (演员/角色/头像/简介); upstream rows
        // carry the English names, so both spellings are accepted here.
        val cast = Json.optArr(meta["celebrities"]).mapNotNull { raw ->
            val item = Json.optObj(raw) ?: return@mapNotNull null
            val name = Json.optStr(item["nickname"], "").ifBlank { Json.optStr(item["演员"], "") }.trim()
            if (name.isBlank()) return@mapNotNull null
            CastMember(
                id = Json.optStr(item["celebrity_id"], name),
                name = name,
                role = Json.optStr(item["role_name"], "").ifBlank { Json.optStr(item["角色"], "") }.trim(),
                avatar = cleanUrl(Json.optStr(item["avatar"], "").ifBlank { Json.optStr(item["头像"], "") }),
                intro = Json.optStr(item["intro"], "").ifBlank { Json.optStr(item["简介"], "") }.replace(Regex("<[^>]+>"), "").trim(),
            )
        }
        DramaDetail(
            id = card.id,
            title = Json.optStr(meta["title"], card.title),
            cover = Json.optStr(meta["cover"], card.cover),
            summary = Json.optStr(meta["abstract"], card.summary),
            episodes = episodes,
            cast = cast,
            heatText = Json.optStr(meta["heat_text"], "").trim(),
            hotScore = Json.optLong(meta["hot_score"], 0),
            favorites = Json.optLong(meta["followed_cnt"], 0),
        )
    }

    /** Detail payloads escape separators; covers keep working after unescaping them. */
    private fun cleanUrl(value: String) = value.replace("\\/", "/").replace("\\u002F", "/").replace("&amp;", "&")

    suspend fun prepare(episode: Episode, seriesId: String, allowFallback: Boolean = true, quality: String = "",
                        progress: (String, Long, Long) -> Unit): PreparedVideo {
        val context = currentCoroutineContext()
        var allocated: ProgressiveMedia.Session? = null
        var handedOff = false
        try {
            val result = runInterruptible(Dispatchers.IO) {
                Stream.cachedPath(episode.id, quality)?.let { return@runInterruptible PreparedVideo(episode.id, it) }
                var opening = true
                val listener = object : Stream.Progress {
                    override fun update(stage: String, done: Long, total: Long) { progress(stage, done, total) }
                    override fun isCancelled(): Boolean = Thread.currentThread().isInterrupted || (opening && !context.isActive)
                }
                listener.update("resolving", 0, -1)
                val track = AppSource.fetch(episode.id, quality, seriesId)
                context.ensureActive()
                val qualityLabel = track.definition.orEmpty().takeUnless { it == "?" }.orEmpty()
                track.publicDurationSeconds?.let { duration ->
                    Stream.cachedPath(episode.id, quality, duration)?.let { return@runInterruptible PreparedVideo(episode.id, it, qualityLabel = qualityLabel) }
                }
                try {
                    allocated = ProgressiveMedia.open(track, listener)
                    opening = false
                    PreparedVideo(episode.id, "", session = allocated, qualityLabel = qualityLabel)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (unsupported: ProgressiveMedia.UnsupportedException) {
                    if (!allowFallback) throw unsupported
                    progress("compatibility", 0, -1)
                    val path = Stream.prepare(episode.id, quality, track, object : Stream.Progress {
                        override fun update(stage: String, done: Long, total: Long) { if (context.isActive) progress(stage, done, total) }
                        override fun isCancelled(): Boolean = !context.isActive || Thread.currentThread().isInterrupted
                    })
                    PreparedVideo(episode.id, path, qualityLabel = qualityLabel)
                }
            }
            handedOff = true
            return result
        } finally {
            if (!handedOff) allocated?.close()
        }
    }

    /** Warm only a bounded prefix; no player/decoder and no whole-episode speculative download. */
    suspend fun warmNext(video: PreparedVideo, onReader: (ProgressiveMedia.Reader?) -> Unit = {}) {
        val session = video.session ?: return
        runInterruptible(Dispatchers.IO) {
            session.newReader().use { reader ->
                onReader(reader)
                try {
                    val buffer = ByteArray(64 * 1024)
                    val limit = minOf(session.length(), 512L * 1024)
                    var position = 0L
                    while (position < limit && !Thread.currentThread().isInterrupted) {
                        val count = reader.read(position, buffer, 0, minOf(buffer.size.toLong(), limit - position).toInt())
                        if (count <= 0) break
                        position += count
                    }
                } finally { onReader(null) }
            }
        }
    }
}

/** Never expose provider response bodies, signed URLs or device identifiers in UI. */
fun readableFailure(error: Throwable, action: String): String {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    val hint = chain.joinToString(" ") { it.message.orEmpty() }.lowercase()
    chain.firstNotNullOfOrNull { it as? NoNewRecommendationsException }?.let {
        return "API đề xuất chưa trả về phim mới (đã lọc trùng ${it.remembered} phim), hãy làm mới sau hoặc đổi danh mục khác."
    }
    if (chain.any { it is PublicEpisodeSource.GuestUnavailableException }) {
        return "Dịch vụ phát tạm chưa trả về nguồn video cho tập này, tuyến web dự phòng cũng không có bản đầy đủ. Vui lòng thử lại sau."
    }
    chain.filterIsInstance<PublicEpisodeSource.GuestPlaybackException>().firstOrNull()?.message?.let { return it }
    chain.firstNotNullOfOrNull { it as? AppSource.PlaybackRejectedException }?.let {
        return it.message ?: "Dịch vụ phát từ chối yêu cầu, vui lòng thử lại sau."
    }
    if (chain.any { it is AppSource.EmptyPlaybackResponseException }) {
        return "Dịch vụ phát liên tục trả về phản hồi rỗng, vui lòng thử lại sau hoặc chọn tập khác."
    }
    val registration = chain.filterIsInstance<PlaybackDevice.RegistrationException>().firstOrNull()?.message
    return when {
        chain.any { it is UnknownHostException } -> "Không có kết nối mạng, vui lòng kiểm tra và thử lại."
        chain.any { it is SocketTimeoutException } -> "Kết nối quá hạn, vui lòng thử lại sau."
        chain.any { it is SSLException } -> "Kết nối bảo mật thất bại, vui lòng kiểm tra mạng và ngày giờ thiết bị."
        registration != null -> registration
        hint.contains("no space") || hint.contains("enospc") -> "Thiết bị không đủ dung lượng trống, vui lòng dọn dẹp và thử lại."
        hint.contains("上游未返回数据") -> "Dịch vụ nội dung tạm chưa trả về dữ liệu, vui lòng thử lại sau."
        hint.contains("empty_episodes") -> "Tạm thời không lấy được tập phim có thể phát, vui lòng thử lại sau."
        hint.contains("风控") || hint.contains("risk") || hint.contains("429") -> "Dịch vụ nguồn phim tạm giới hạn truy cập, vui lòng thử lại sau."
        hint.contains("bytevc2") -> "Tập này chỉ có nguồn ByteVC2 mà thiết bị không giải mã được, vui lòng chọn tập khác hoặc thử lại sau."
        hint.contains("官网片源时长与完整分集不符") -> "Thời lượng video từ web không khớp với tập đầy đủ, vui lòng chọn tập khác hoặc thử lại sau."
        hint.contains("无直链") || hint.contains("video_model") || hint.contains("片源") -> "Nguồn video tập này tạm không khả dụng, hãy thử lại hoặc chọn tập khác."
        hint.contains("解密") || hint.contains("cenc") || hint.contains("decrypt") ||
            hint.contains("封装") || hint.contains("媒体校验") || hint.contains("密钥格式") ||
            hint.contains("媒体索引") || hint.contains("媒体样本") -> "Định dạng media tập này tạm chưa hỗ trợ, hãy thử lại hoặc chọn tập khác."
        else -> "$action thất bại, vui lòng kiểm tra mạng và thử lại."
    }
}
