package eu.kanade.tachiyomi.animeextension.id.doronime

import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import keiyoushi.annotation.Source
import keiyoushi.utils.ParsedAnimeHttpLegacySource
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parallelMapNotNullBlocking
import keiyoushi.utils.tryParse
import keiyoushi.utils.useAsJsoup
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Doronime (doroni.me) — Indonesian anime download site (fansub).
 *
 * Selectors verified 1 Dec 2026 from raw HTML (Wayback snapshots:
 * homepage 2026-10-14, episode 2026-10-13, detail 2024-03-09 — same BEM
 * template as the live site, confirmed by live-browser inspection):
 *
 * - Home / latest: https://doroni.me/?page=N
 *   Card: div.Card > div.Card__image > a[href=/anime/<slug>/episode-XX]
 *         > picture > img[src=/images/episode/...]
 *         + div.Card__caption > h6.Card__caption-title > a (title)
 *         + small "Oleh: <author>" / "Rilis: 1 hari yang lalu"
 *   Container: div.Content__tabs-body.Card__container.form-row
 * - Carousel (popular): the card IS the link:
 *   a.Card.Card--column[href=/anime/<slug>] > div.Card__image picture img
 *   + div.Card__badge span.Badge (status / TV / rating)
 *   + div.Card__caption > small (title)
 * - Search: GET https://doroni.me/search?s=<query>
 *   (form#SearchForm, input name="s"); results use the same div.Card grid.
 * - Detail: article.Content__tabs-content
 *   Title: h5.Content__title (NOT h1)
 *   Thumbnail: div.Content__header-image img[src=/images/anime/...]
 *   Info: div.Content__header-caption-item > <b>Label:</b> <span>value</span>
 *   Synopsis: div.Content__tabs (header "Sinopsis") >
 *             div.Content__tabs-body div.Content__tabs-content p
 *   Episodes: div.Content__table-body.form-row, columns:
 *     div.col > a[href=/anime/<slug>/<ep-slug>] ("BD Episode 12"),
 *     div.col-9 > a (full title), date div ("Nov 08, 2023"),
 *     a.Button.btn.btn-primary ("Download", same href).
 *   Episode slugs vary: episode-08, bd-episode-12, bd-batch, bd-ova-part-2.
 * - Episode page: article.Content__tabs-content, h5.Content__title.
 *   Download: div.Download__container > div.Download__group >
 *     div.Download__group-title ("1080p"/"720p"/"480p") +
 *     div.Download__link > span > a[href=/download?id=<encrypted>]
 *     with text "GDrive"/"GD" or "AceFile"/"AF" (Gofile is a <del>, no link).
 *
 * IMPORTANT LIMITATION — this is a DOWNLOAD site, not a streaming site.
 * Episode pages have no <video>, no mp4/m3u8 and no embed. Each episode
 * only offers MKV downloads (1080p / 720p / 480p) from Google Drive (GD),
 * Acefile (AF) and Gofile/MiteDrive (GF, link-less).
 * Download links are Laravel-encrypted: /download?id=<base64 JSON>
 * -> /download page (5s JS countdown + "Ambil Link") -> /go/<base64 id>
 * -> sfl.gl shortlink (?api=...&url=<target>) protected by Cloudflare Turnstile.
 *
 * videoListParse() therefore only returns Google Drive direct-download links
 * (drive.google.com/uc?export=download&id=...), resolved by following the
 * redirect chain and reading the `url` parameter of the sfl.gl redirect
 * WITHOUT loading sfl.gl itself (so Turnstile is never hit). Acefile links
 * are skipped: acefile.co/f/... is a file-host page, not a playable video.
 * Drive links for large MKV files may still hit Google's virus-scan confirm
 * page and fail in the player; softsub MKV also needs an external player
 * (mpv/VLC) per the site's own note. If no Drive link resolves, the episode
 * shows no videos — that is expected for this site, not a bug in the parser.
 *
 * Cloudflare note: direct requests from a datacenter IP get 403 on doroni.me,
 * but the site loads fine from a real browser / phone (residential IP).
 */
@Source
abstract class Doronime :
    ParsedAnimeHttpLegacySource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val preferences by getPreferencesLazy()

    override fun headersBuilder() = super.headersBuilder()
        .set("Referer", "$baseUrl/")

    // ============================== Popular ===============================
    // Carousel cards on the homepage: the <a class="Card"> itself is the card.

    override fun popularAnimeRequest(page: Int): Request = GET("$baseUrl/?page=$page", headers)

    override fun popularAnimeSelector() = "a.Card"

    override fun popularAnimeFromElement(element: Element): SAnime = SAnime.create().apply {
        setUrlWithoutDomain(element.attr("href"))
        thumbnail_url = element.selectFirst("div.Card__image img")?.attr("abs:src") ?: ""
        title = element.selectFirst("div.Card__caption small")?.text()?.trim()
            ?: element.attr("title").ifBlank { element.text() }.trim()
    }

    override fun popularAnimeNextPageSelector() = "a[href*=?page=]:containsOwn(›), a:containsOwn(Next)"

    override fun popularAnimeParse(response: Response): AnimesPage {
        val page = super.popularAnimeParse(response)
        return AnimesPage(
            page.animes.filter { ANIME_URL_REGEX.matches(it.url) }.distinctBy { it.url },
            page.hasNextPage,
        )
    }

    // =============================== Latest ===============================
    // "Anime Terbaru" grid: div.Card inside div.Content__tabs-body.Card__container.

    override fun latestUpdatesRequest(page: Int): Request = GET("$baseUrl/?page=$page", headers)

    override fun latestUpdatesSelector() = "div.Content__tabs-body.Card__container div.Card"

    override fun latestUpdatesFromElement(element: Element): SAnime = SAnime.create().apply {
        val link = element.selectFirst("div.Card__image a") ?: element.selectFirst("a[href]")!!
        val episodeHref = link.attr("href") // /anime/<slug>/episode-09-uncen
        setUrlWithoutDomain(episodeHref.substringBefore("/episode-"))
        thumbnail_url = element.selectFirst("div.Card__image img")?.attr("abs:src") ?: ""
        val rawTitle = element.selectFirst("h6.Card__caption-title a")?.text()
            ?: link.attr("title").ifBlank { link.text() }
        title = rawTitle
            .substringBefore(" Episode ")
            .removeSuffix(" Subtitle Indonesia")
            .trim()
    }

    override fun latestUpdatesNextPageSelector() = popularAnimeNextPageSelector()

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val page = super.latestUpdatesParse(response)
        return AnimesPage(
            page.animes.filter { ANIME_URL_REGEX.matches(it.url) }.distinctBy { it.url },
            page.hasNextPage,
        )
    }

    // =============================== Search ===============================

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val url = "$baseUrl/search".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("s", query)
            .apply { if (page > 1) addQueryParameter("page", page.toString()) }
            .build()
        return GET(url, headers)
    }

    // Same div.Card grid as Latest; result links go straight to /anime/<slug>.
    override fun searchAnimeSelector() = "div.Content__tabs-body.Card__container div.Card"

    override fun searchAnimeFromElement(element: Element): SAnime = SAnime.create().apply {
        val link = element.selectFirst("div.Card__image a") ?: element.selectFirst("a[href]")!!
        val href = link.attr("href")
        setUrlWithoutDomain(
            if ("/episode-" in href) href.substringBefore("/episode-") else href,
        )
        thumbnail_url = element.selectFirst("div.Card__image img")?.attr("abs:src") ?: ""
        val rawTitle = element.selectFirst("h6.Card__caption-title a")?.text()
            ?: element.selectFirst("div.Card__caption small")?.text()
            ?: link.attr("title").ifBlank { link.text() }
        title = rawTitle
            .substringBefore(" Episode ")
            .removeSuffix(" Subtitle Indonesia")
            .trim()
    }

    override fun searchAnimeNextPageSelector() = popularAnimeNextPageSelector()

    override fun searchAnimeParse(response: Response): AnimesPage {
        val page = super.searchAnimeParse(response)
        return AnimesPage(
            page.animes.filter { ANIME_URL_REGEX.matches(it.url) }.distinctBy { it.url },
            page.hasNextPage,
        )
    }

    // =========================== Anime Details ============================

    override fun animeDetailsParse(document: Document): SAnime = SAnime.create().apply {
        title = document.selectFirst("h5.Content__title")?.text()
            ?.removeSuffix(" Subtitle Indonesia")?.trim()
            ?: document.selectFirst("h1")?.text().orEmpty()
        thumbnail_url = document.selectFirst("div.Content__header-image img")?.attr("abs:src")
            ?: document.selectFirst("img[src*=/images/anime/]")?.attr("abs:src")
            ?: ""
        status = when (document.getInfo("Status")) {
            "Ongoing" -> SAnime.ONGOING
            "Completed" -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
        genre = document.select("div.Content__header-caption-item a[href*=/genre/]")
            .eachText().joinToString(", ")
            .ifBlank { document.getInfo("Genre") ?: "" }
        artist = document.getInfo("Studio")
        author = document.getInfo("Produser")
        description = buildString {
            document.getInfo("Indonesia", cut = false)?.let { append("$it\n") }
            document.getInfo("Type", cut = false)?.let { append("$it\n") }
            document.getInfo("Total Episode", cut = false)?.let { append("$it\n") }
            document.getInfo("Tanggal Tayang", cut = false)?.let { append("$it\n") }
            document.getInfo("Season", cut = false)?.let { append("$it\n") }
            document.getInfo("Durasi", cut = false)?.let { append("$it\n") }
            document.getInfo("Skor MAL", cut = false)?.let { append("$it\n") }
            append("\n\nSinopsis:\n")
            append(document.synopsis())
        }.trim()
    }

    /** div.Content__header-caption-item > <b>Label:</b> <span>value</span> */
    private fun Document.getInfo(label: String, cut: Boolean = true): String? {
        val item = select("div.Content__header-caption-item").firstOrNull {
            it.selectFirst("b")?.text()?.trim()?.removeSuffix(":") == label
        } ?: return null
        val text = item.text().trim()
        return if (cut) text.substringAfter(":", "").trim().ifBlank { null } else text
    }

    private fun Document.synopsis(): String {
        val tab = select("div.Content__tabs").firstOrNull {
            it.selectFirst("div.Content__tabs-header")?.text()?.contains("Sinopsis") == true
        } ?: return ""
        return tab.select("div.Content__tabs-body p").eachText().joinToString("\n\n")
    }

    // ============================== Episodes ==============================

    override fun episodeListSelector() = "div.Content__table-body.form-row"

    override fun episodeFromElement(element: Element): SEpisode = SEpisode.create().apply {
        val links = element.select("a[href]")
        val link = links.firstOrNull()!!
        val href = link.attr("href") // /anime/<slug>/bd-episode-12 | /episode-08 | /bd-batch
        setUrlWithoutDomain(href)
        val shortName = element.selectFirst("div.col a")?.text()?.trim().orEmpty()
        val fullTitle = element.selectFirst("div.col-9 a")?.text()?.trim().orEmpty()
        name = fullTitle.ifBlank { shortName }.ifBlank { "Episode" }
        val slug = href.substringAfterLast("/")
        episode_number = EPISODE_NUMBER_REGEX.find(slug)?.groupValues?.get(1)?.toFloatOrNull()
            ?: EPISODE_NUMBER_REGEX.find(shortName)?.groupValues?.get(1)?.toFloatOrNull()
            ?: 0F
        val dateText = element.select("div").firstOrNull {
            DATE_REGEX.containsMatchIn(it.ownText())
        }?.ownText().orEmpty()
        date_upload = DATE_REGEX.find(dateText)?.value?.let { date ->
            DATE_FORMATS.firstNotNullOfOrNull { fmt -> fmt.tryParse(date) }
        } ?: 0L
    }

    override fun episodeListParse(response: Response): List<SEpisode> {
        return super.episodeListParse(response)
            .distinctBy { it.url }
            .sortedByDescending { it.episode_number }
    }

    // ============================ Video Links =============================

    override fun videoListSelector() = "div.Download__container a[href*=/download?id=]"

    override fun videoListParse(response: Response): List<Video> {
        val doc = response.useAsJsoup()
        // Only Google Drive links can (sometimes) play directly. Acefile /
        // Gofile are file-host pages, not video URLs — skip them.
        val gdLinks = doc.select(videoListSelector())
            .filter { it.text().contains("GDrive", ignoreCase = true) }
            .distinctBy { it.attr("href") }

        return gdLinks.parallelMapNotNullBlocking { link ->
            // Quality lives in the sibling div.Download__group-title
            // ("1080p"/"720p"/"480p") of this link's Download__group.
            val group = link.parents().firstOrNull {
                it.hasClass("Download__group")
            }
            val quality = group?.selectFirst("div.Download__group-title")?.text()?.trim()
                ?: QUALITY_REGEX.find(link.parent()?.text().orEmpty())?.value
                ?: PREF_QUALITY_DEFAULT
            runCatching { resolveDriveLink(link.attr("href"), quality) }.getOrNull()
        }.distinctBy { it.videoUrl }
    }

    /**
     * /download?id=<encrypted> -> /go/<id> -> sfl.gl/st/?api=...&url=<target>
     * The target is read from the redirect's `url` query parameter, so the
     * Cloudflare Turnstile page on sfl.gl itself is never loaded.
     */
    private fun resolveDriveLink(downloadHref: String, quality: String): Video? {
        val downloadUrl = if (downloadHref.startsWith("http")) downloadHref else baseUrl + downloadHref
        val noRedirectClient = client.newBuilder().followRedirects(false).build()

        // 1. /download page — the /go/ link is revealed by JS after a 5s
        // countdown, but it is usually already present (hidden) in the HTML.
        val downloadDoc = client.newCall(GET(downloadUrl, headers)).execute().useAsJsoup()
        val goHref = downloadDoc.selectFirst("a[href*=/go/]")?.attr("href")
            ?: GO_REGEX.find(downloadDoc.html())?.groupValues?.get(1)
            ?: return null
        val goUrl = if (goHref.startsWith("http")) goHref else baseUrl + goHref

        // 2. /go/<id> — only works in the same session / with the download
        // page as referer; a fresh navigation is bounced to the homepage.
        val goHeaders = headersBuilder().set("Referer", downloadUrl).build()
        val location = noRedirectClient.newCall(GET(goUrl, goHeaders)).execute().use { resp ->
            resp.header("Location")
                ?: resp.body?.string()?.let { body ->
                    SFL_URL_REGEX.find(body)?.groupValues?.get(1)
                        ?: DRIVE_ID_REGEX.find(body)?.groupValues?.get(1)?.let { "https://drive.google.com/uc?export=download&id=$it" }
                }
        } ?: return null

        // 3. Location is sfl.gl/st/?api=...&url=<target> — decode the target.
        val target = location.toHttpUrlOrNull()?.queryParameter("url")
            ?.let { URLDecoder.decode(it, "UTF-8") }
            ?: location
        if ("drive.google.com" !in target) return null
        val driveId = DRIVE_ID_REGEX.find(target)?.groupValues?.get(1) ?: return null
        val directUrl = "https://drive.google.com/uc?export=download&id=$driveId"
        return Video(videoUrl = directUrl, videoTitle = "Google Drive - $quality", headers = headers)
    }

    override fun videoFromElement(element: Element) = throw UnsupportedOperationException()

    // ============================== Settings ==============================

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        ListPreference(screen.context).apply {
            key = PREF_QUALITY_KEY
            title = PREF_QUALITY_TITLE
            entries = PREF_QUALITY_ENTRIES
            entryValues = PREF_QUALITY_ENTRIES
            setDefaultValue(PREF_QUALITY_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)
    }

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(PREF_QUALITY_KEY, PREF_QUALITY_DEFAULT)!!
        return sortedWith(compareByDescending { it.videoTitle.contains(quality) })
    }

    companion object {
        private val ANIME_URL_REGEX = Regex("""/anime/[^/]+""")
        private val EPISODE_NUMBER_REGEX = Regex("""(\d+)""")
        private val DATE_REGEX = Regex("""\w{3} \d{2}, \d{4}|\d{2} \w{3} \d{4}""")
        private val QUALITY_REGEX = Regex("""1080p|720p|480p""")
        private val GO_REGEX = Regex("""["'](/go/[A-Za-z0-9+/=]+)["']""")
        private val SFL_URL_REGEX = Regex("""sfl\.gl/st/\?[^"'\s]*url=([^"'\s&]+)""")
        private val DRIVE_ID_REGEX = Regex("""[?&]id=([A-Za-z0-9_-]{10,})""")

        private val DATE_FORMATS = listOf(
            SimpleDateFormat("MMM dd, yyyy", Locale.ENGLISH),
            SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH),
        )

        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_TITLE = "Preferred quality"
        private const val PREF_QUALITY_DEFAULT = "1080p"
        private val PREF_QUALITY_ENTRIES = arrayOf("1080p", "720p", "480p")
    }
}
