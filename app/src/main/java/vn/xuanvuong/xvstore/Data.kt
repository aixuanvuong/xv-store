package vn.xuanvuong.xvstore

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.StatFs
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Scan(val flagged: Int, val engines: Int, val date: String)
data class Apk(val name: String, val abi: String, val url: String, val size: Long, val sha256: String? = null, val scan: Scan? = null) {
    val report: String? get() = sha256?.let { "https://www.virustotal.com/gui/file/$it" }
}

internal fun spaceNeeded(size: Long, downloaded: Long): Long = (size - downloaded).coerceAtLeast(0L) + size + 20_000_000L
data class Release(val tag: String, val date: String)

data class AppArt(val banner: String?, val feature: String?, val icon: String?, val shots: List<String>) {
    val wall: String? get() = shots.firstOrNull() ?: feature ?: banner
    val tile: String? get() = banner ?: feature ?: shots.firstOrNull()
    val gallery: List<String> get() = (shots + listOfNotNull(feature, banner)).distinct()
}

data class App(
    val id: String,
    val repo: String,
    val name: String,
    val pkg: String,
    val versionCode: Long,
    val versionName: String?,
    val minSdk: Int?,
    val room: String,
    val note: String,
    val desc: String,
    val maker: String,
    val stars: Int,
    val licence: String?,
    val archived: Boolean,
    val streams: Boolean,
    val version: String,
    val date: String,
    val certSha256: String?,
    val art: AppArt,
    val apks: List<Apk>,
    val releases: List<Release>,
    val forkOf: String?,
    val parentStars: Int,
    val added: String? = null,
    val basedOn: String? = null,
    val pushed: String? = null,
    val downloads: Int = 0,
    val perms: List<String> = emptyList(),
    val trend: Int = 0,
    val code: Int? = null,
    val source: String = "github",
) {
    val runsHere: Boolean get() = unsupported(this) == null
    val playStore: Boolean get() = source == "playstore"
}

data class Pack(val id: String, val title: String, val repos: List<String>, val by: String? = null) {
    val apps: List<App> get() = repos.mapNotNull { Catalog.byRepo(it) }
}

object Catalog {
    var apps by mutableStateOf<List<App>>(emptyList())
        private set
    var packs by mutableStateOf<List<Pack>>(emptyList())
        private set
    var generated: String = ""
        private set
    var trendSince: String? = null
        private set
    var mirrors: List<String> = emptyList()
        private set

    suspend fun load(ctx: Context) {
        if (apps.isNotEmpty()) return
        reload(ctx)
    }

    suspend fun reload(ctx: Context) {
        val (root, list) = withContext(Dispatchers.IO) {
            val bundled = JSONObject(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() })
            val fetched = runCatching { JSONObject(CatalogUpdate.file(ctx).readText()) }.getOrNull()
            val root = if (fetched != null && fetched.getString("generated") > bundled.getString("generated")) fetched else bundled
            val list = root.getJSONArray("apps")
            root to (0 until list.length()).map { parse(list.getJSONObject(it)) }.filter { it.apks.isNotEmpty() || it.playStore }
        }
        generated = root.getString("generated")
        trendSince = root.optString("trendSince").ifEmpty { null }
        mirrors = root.optJSONArray("mirrors")?.let { m -> (0 until m.length()).map { m.getString(it) } }.orEmpty()
        packs = root.optJSONArray("packs")?.objects()?.map { p ->
            Pack(p.getString("id"), p.getString("title"), p.getJSONArray("repos").let { r -> (0 until r.length()).map { r.getString(it) } }, p.optString("by").ifBlank { null })
        }.orEmpty()
        apps = list
    }

    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    internal fun parse(o: JSONObject): App {
        val art = o.optJSONObject("art") ?: JSONObject()
        val shots = art.optJSONArray("shots")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        return App(
            id = o.optString("id").ifEmpty { o.getString("package") },
            repo = o.optString("repo").ifEmpty { "playstore/" + o.getString("package") },
            name = o.getString("name"),
            pkg = o.getString("package"), versionCode = o.optLong("versionCode"), versionName = o.str("versionName"),
            minSdk = if (o.has("minSdk") && !o.isNull("minSdk")) o.getInt("minSdk") else null,
            room = o.getString("room"), note = o.optString("note"), desc = o.optString("desc"),
            maker = o.optString("maker"), stars = o.optInt("stars"), licence = o.str("licence"),
            archived = o.optBoolean("archived"),
            streams = STREAMS.containsMatchIn(listOf(o.getString("name"), o.getString("note"), o.optString("desc"), o.getString("repo"), o.getString("package"), o.optJSONArray("topics")?.toString().orEmpty()).joinToString(" ")),
            version = o.optString("version"), date = o.optString("date"),
            certSha256 = o.str("certSha256"),
            art = AppArt(art.str("banner"), art.str("feature"), art.str("icon"), shots),
            apks = o.optJSONArray("apks")?.objects().orEmpty().map {
                Apk(
                    it.getString("name"), it.getString("abi").let { a -> if (a == "any") abiOf(it.getString("name")) else a }, it.getString("url"), it.getLong("size"),
                    it.str("sha256"), it.optJSONObject("vt")?.let { v -> Scan(v.getInt("bad"), v.getInt("of"), v.getString("on")) },
                )
            },
            releases = o.optJSONArray("releases")?.objects().orEmpty().map { Release(it.getString("tag"), it.optString("date")) },
            forkOf = o.str("forkOf"), parentStars = o.optInt("parentStars"), added = o.str("added"), basedOn = o.str("basedOn"),
            pushed = o.str("pushed"), downloads = o.optInt("downloads"),
            perms = o.optJSONArray("perms")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            trend = o.optInt("trend"), code = if (o.has("code")) o.getInt("code") else null,
            source = o.optString("source").ifEmpty { "github" },
        )
    }

    private val STREAMS = Regex("iptv|\\bm3u8?\\b|xtream|debrid|torbox|torrserv|stremio|cloudstream|live ?tv\\b|电视直播|直播源|tvbox", RegexOption.IGNORE_CASE)

    fun shown(a: App) = !(Prefs.hideStreams && a.streams)

    fun added(): List<App> {
        val since = LocalDate.parse(generated.take(10)).minusDays(60).toString()
        return visible.filter { (it.added ?: "") >= since }.sortedWith(compareByDescending<App> { it.added }.thenByDescending { it.stars })
    }

    val visible: List<App> get() = apps.filter { (it.playStore || it.stars >= Prefs.minStars || it.parentStars >= Prefs.minStars) && shown(it) }

    fun trending(): List<App> = visible.filter { it.trend > 0 }.sortedByDescending { it.trend }

    fun byCode(code: String): App? = apps.firstOrNull { it.code?.toString() == code }

    fun forksOf(a: App): List<App> = apps.filter { it.forkOf == a.repo }

    fun byRepo(repo: String): App? = apps.firstOrNull { it.repo == repo }

    fun sibling(a: App, i: Installed): App? =
        apps.firstOrNull { it.pkg == a.pkg && it.id != a.id && it.certSha256 != null && it.certSha256 in i.certs }

    fun byId(id: String): App? = apps.firstOrNull { it.id == id } ?: SelfUpdate.app?.takeIf { it.id == id }
}

object Help {
    private val brands = listOf("google", "sony", "xiaomi", "tcl", "philips", "hisense", "nvidia", "amazon", "onn", "jio", "airtel", "tata", "skyworth", "toshiba", "sharp", "panasonic")
    private val operators = setOf("jio", "airtel", "tata")

    val brand: String get() = Build.MANUFACTURER.lowercase().let { m -> brands.firstOrNull { it in m } ?: "other" }
    val operator: Boolean get() = brand in operators || Build.MODEL.lowercase().let { "jio" in it || "airtel" in it }
    val url: String get() = "https://aixuanvuong.github.io/xv-store/help.html#$brand"

    fun applies(message: String) = message in listOf(
        str(R.string.err_allow_install), str(R.string.err_blocked), str(R.string.err_install_timeout),
    ) || message.startsWith(str(R.string.err_allow_install_stuck, "").take(20))
}

object CatalogUpdate {
    private const val BASE = "https://aixuanvuong.github.io/xv-store/"
    private const val KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEDnxLJJ+Pf+7Gf4I8dSZ2Ih5ZYgWiPJaCzxOlGlnvEUYddlj+hnjTbo8w5D7kr6s+L8S/2Gp7Bjix3Io+GKw40w=="
    private const val EVERY = 12 * 60 * 60 * 1000L

    var news by mutableStateOf<List<App>>(emptyList())

    fun file(ctx: Context) = File(ctx.filesDir, "catalog.json")

    suspend fun check(ctx: Context) {
        val prefs = ctx.getSharedPreferences("catalog", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("at", 0) < EVERY) return
        val fresh = withContext(Dispatchers.IO) {
            runCatching {
                val latest = JSONObject(fetchText(BASE + "version.json")).getString("generated")
                if (latest <= Catalog.generated) return@runCatching false
                val bytes = fetchBytes(BASE + "catalog.json")
                val sig = android.util.Base64.decode(fetchText(BASE + "catalog.sig").trim(), android.util.Base64.DEFAULT)
                if (!verify(bytes, sig)) return@runCatching false
                if (JSONObject(String(bytes)).getString("generated") <= Catalog.generated) return@runCatching false
                val part = File(file(ctx).path + ".part")
                part.writeBytes(bytes)
                part.renameTo(file(ctx))
            }.getOrNull()
        } ?: return
        prefs.edit().putLong("at", now).apply()
        if (!fresh) return
        val known = Catalog.apps.mapTo(HashSet()) { it.repo.lowercase() }
        Catalog.reload(ctx)
        if (known.isNotEmpty()) news = added(known, Catalog.visible)
    }

    internal fun added(known: Set<String>, apps: List<App>) =
        apps.filter { it.forkOf == null && it.repo.lowercase() !in known }.sortedByDescending { it.stars }

    fun verify(data: ByteArray, sig: ByteArray): Boolean = runCatching {
        val key = java.security.KeyFactory.getInstance("EC")
            .generatePublic(java.security.spec.X509EncodedKeySpec(android.util.Base64.decode(KEY, android.util.Base64.DEFAULT)))
        verify(data, sig, key)
    }.getOrDefault(false)

    internal fun verify(data: ByteArray, sig: ByteArray, key: java.security.PublicKey): Boolean = runCatching {
        java.security.Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(data)
            verify(sig)
        }
    }.getOrDefault(false)
}

internal fun githubSha256(asset: JSONObject): String? =
    asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }

internal fun Apk.toJson(): JSONObject = JSONObject().put("name", name).put("abi", abi).put("url", url).put("size", size).put("sha256", sha256)

internal fun apkFrom(o: JSONObject) = Apk(o.getString("name"), o.getString("abi"), o.getString("url"), o.getLong("size"), o.optString("sha256").takeIf { it.isNotEmpty() })

object SelfUpdate {
    private const val REPO = "aixuanvuong/xv-store"
    private const val CERT = "e1b971c9f3efa07d9ef1fdcb47bb671df3c37e03f1d54bcbf497a37e52e8bc84"
    private const val ICON = "https://raw.githubusercontent.com/$REPO/main/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png"
    private const val EVERY = 12 * 60 * 60 * 1000L
    private const val FORCED_EVERY = 5 * 60 * 1000L

    internal fun fresh(now: Long, at: Long, force: Boolean): Boolean = now - at in 0 until if (force) FORCED_EVERY else EVERY

    var app by mutableStateOf<App?>(null)
        private set

    fun ready(ctx: Context): Boolean = app?.let { a -> Device.installed(ctx, a.pkg)?.behind(a) } == true

    fun shouldPrompt(ctx: Context): Boolean =
        ready(ctx) && app?.let { ignoredTag(ctx) != it.version } == true

    fun ignore(ctx: Context, tag: String) {
        selfPrefs(ctx).edit().putString("ignored", tag).apply()
    }

    private fun ignoredTag(ctx: Context): String? = selfPrefs(ctx).getString("ignored", null)

    private fun selfPrefs(ctx: Context) = ctx.getSharedPreferences("self", Context.MODE_PRIVATE)

    suspend fun check(ctx: Context, force: Boolean = false) {
        val prefs = ctx.getSharedPreferences("self", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val fresh = fresh(now, prefs.getLong("at", 0), force)
        val cached = prefs.getString("release", null)?.takeIf { fresh }?.let { it to prefs.getString("repo", null) }
        val (release, repo) = cached ?: withContext(Dispatchers.IO) {
            runCatching { fetchText("https://api.github.com/repos/$REPO/releases/latest") to fetchText("https://api.github.com/repos/$REPO") }.getOrNull()
        }?.also { (r, p) -> prefs.edit().putLong("at", now).putString("release", r).putString("repo", p).apply() } ?: return
        runCatching { app = parse(ctx, JSONObject(release), repo?.let { JSONObject(it) }) }
    }

    private fun parse(ctx: Context, rel: JSONObject, repo: JSONObject?): App? {
        val own = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val tag = rel.getString("tag_name")
        val assets = rel.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
        val date = rel.getString("published_at").take(10)
        val desc = repo?.optString("description").orEmpty()
        return App(
            id = "xvstore", repo = REPO, name = "XV Store", pkg = ctx.packageName,
            versionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(own) + if (newer(tag.removePrefix("v"), own.versionName.orEmpty())) 1 else 0,
            versionName = tag.removePrefix("v"), minSdk = 23, room = "App stores", note = desc, desc = desc,
            maker = REPO.substringBefore('/'), stars = repo?.optInt("stargazers_count") ?: 0, licence = "GPL-3.0",
            archived = false, streams = false, version = tag, date = date, certSha256 = CERT,
            art = AppArt(null, null, ICON, emptyList()),
            apks = listOf(Apk(apk.getString("name"), "any", apk.getString("browser_download_url"), apk.getLong("size"), githubSha256(apk))),
            releases = listOf(Release(tag, date)), forkOf = null, parentStars = 0,
        )
    }

    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

}

fun fetchBytes(url: String): ByteArray {
    val conn = URL(url).openConnection() as HttpURLConnection
    return try {
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "XVStore (+https://github.com/aixuanvuong/xv-store)")
        if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
        conn.inputStream.use { it.readBytes() }
    } finally {
        conn.disconnect()
    }
}

class RateLimited(val until: Long) : java.io.IOException("GitHub rate limit")

fun fetchText(url: String, token: String = if (url.startsWith(GitHub.API)) Prefs.githubToken else ""): String {
    if (url.startsWith(GitHub.API) && GitHub.limited) throw RateLimited(GitHub.limitedUntil)
    val conn = URL(url).openConnection() as HttpURLConnection
    return try {
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "XVStore (+https://github.com/aixuanvuong/xv-store)")
        if (token.isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer $token")
        val code = conn.responseCode
        if (code == 401 && token.isNotEmpty()) return fetchText(url, "")
        if ((code == 403 || code == 429) && url.startsWith(GitHub.API) && conn.getHeaderField("X-RateLimit-Remaining") == "0") {
            val reset = conn.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()?.times(1000) ?: (System.currentTimeMillis() + 60 * 60 * 1000L)
            GitHub.limitedUntil = reset
            throw RateLimited(reset)
        }
        if (code !in 200..299) error("HTTP $code")
        conn.inputStream.bufferedReader().use { it.readText() }
    } finally {
        conn.disconnect()
    }
}

data class ReleaseInfo(val tag: String, val notes: String, val apks: List<Apk>, val date: String = "")

object GitHub {
    const val API = "https://api.github.com/"
    private const val KEPT = 400
    private val releases = HashMap<String, ReleaseInfo>()
    private var saved: File? = null

    var limitedUntil by mutableLongStateOf(0L)
    val limited get() = System.currentTimeMillis() < limitedUntil

    fun limitMessage() = str(R.string.github_limit, java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(limitedUntil)))

    fun init(ctx: Context) = use(File(ctx.filesDir, "releases"))

    internal fun use(dir: File) {
        saved = dir.apply { mkdirs() }
    }

    private fun savedFile(key: String) = saved?.let { File(it, java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { b -> "%02x".format(b) } + ".json") }

    internal fun load(key: String): ReleaseInfo? = runCatching {
        val o = JSONObject(savedFile(key)!!.readText())
        ReleaseInfo(o.getString("tag"), o.getString("notes"), o.getJSONArray("apks").let { a ->
            (0 until a.length()).map { apkFrom(a.getJSONObject(it)) }
        }, o.optString("date"))
    }.getOrNull()

    internal fun keep(key: String, info: ReleaseInfo) {
        val dir = saved ?: return
        runCatching {
            val apks = JSONArray(info.apks.map { it.toJson() })
            savedFile(key)!!.writeText(JSONObject().put("tag", info.tag).put("notes", info.notes).put("date", info.date).put("apks", apks).toString())
            val files = dir.listFiles().orEmpty()
            if (files.size > KEPT) files.sortedBy { it.lastModified() }.take(files.size - KEPT).forEach { it.delete() }
        }
    }
    private val shots = HashMap<String, List<String>>()
    private val skip = Regex("debug|unsigned|(^|[-_.])root[-_.]|geckoIncluded|test", RegexOption.IGNORE_CASE)
    private val tvHint = Regex("(^|[-_.])(tv|androidtv|atv|leanback|firetv)([-_.]|$)", RegexOption.IGNORE_CASE)
    private val phoneHint = Regex("(^|[-_.])(mobile|phone|wear|auto)([-_.]|$)", RegexOption.IGNORE_CASE)
    private val notShot = Regex(
        "shields\\.io|badge|/workflows/|codecov|logo|icon|favicon|banner|sponsor|buymeacoffee|ko-fi|paypal|liberapay|opencollective|" +
            "google-play|play\\.google|f-droid|fdroid|get-it-on|izzy|obtainium|star-history|contrib\\.rocks|readme-stats|visitor|emoji|\\.svg",
        RegexOption.IGNORE_CASE,
    )

    suspend fun release(repo: String, tag: String): ReleaseInfo? {
        val key = "$repo@$tag"
        releases[key]?.let { return it }
        val info = withContext(Dispatchers.IO) {
            load(key) ?: runCatching {
                val o = JSONObject(fetchText("${API}repos/$repo/releases/tags/${java.net.URLEncoder.encode(tag, "UTF-8")}"))
                info(o, tag).also { keep(key, it) }
            }.getOrNull()
        } ?: return null
        releases[key] = info
        return info
    }

    suspend fun latest(repo: String): ReleaseInfo? {
        val key = "$repo@latest"
        releases[key]?.let { return it }
        val info = withContext(Dispatchers.IO) {
            runCatching {
                val o = JSONObject(fetchText("${API}repos/$repo/releases/latest"))
                if (o.optBoolean("prerelease") || o.optBoolean("draft")) null else info(o, o.getString("tag_name"))
            }.getOrNull()
        } ?: return null
        releases[key] = info
        return info
    }

    internal fun info(o: JSONObject, tag: String): ReleaseInfo {
        val assets = o.getJSONArray("assets")
        val all = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter { it.getString("name").endsWith(".apk", true) && !skip.containsMatchIn(it.getString("name")) }
            .map { Apk(it.getString("name"), abiOf(it.getString("name")), it.getString("browser_download_url"), it.getLong("size"), githubSha256(it)) }
        val tv = all.filter { tvHint.containsMatchIn(it.name) }
        val apks = tv.ifEmpty { all.filterNot { phoneHint.containsMatchIn(it.name) }.ifEmpty { all } }
        return ReleaseInfo(tag, plain(o.optString("body")), apks, o.optString("published_at").take(10))
    }

    suspend fun screenshots(repo: String): List<String> {
        shots[repo]?.let { return it }
        val found = withContext(Dispatchers.IO) {
            listOf("README.md", "readme.md", "Readme.md").firstNotNullOfOrNull { name ->
                runCatching { fetchText("https://raw.githubusercontent.com/$repo/HEAD/$name") }.getOrNull()
            }?.let { imagesIn(repo, it) }
        } ?: return emptyList()
        shots[repo] = found
        return found
    }

    private fun imagesIn(repo: String, md: String): List<String> {
        val markdown = Regex("!\\[[^\\]]*]\\(\\s*<?([^)\\s>]+)").findAll(md).map { it.range.first to it.groupValues[1] }
        val html = Regex("<img[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(md).map { it.range.first to it.groupValues[1] }
        return (markdown + html).sortedBy { it.first }.map { resolve(repo, it.second) }
            .filter { url ->
                !notShot.containsMatchIn(url) && (Regex("\\.(png|jpe?g|webp|gif)($|\\?)", RegexOption.IGNORE_CASE).containsMatchIn(url) ||
                    "user-attachments/assets" in url || "user-images.githubusercontent.com" in url)
            }
            .distinct().take(8).toList()
    }

    private fun resolve(repo: String, src: String): String {
        val blob = Regex("^https?://github\\.com/([^/]+/[^/]+)/(?:blob|raw)/(.+?)(\\?.*)?$").find(src)
        return when {
            blob != null -> "https://raw.githubusercontent.com/${blob.groupValues[1]}/${blob.groupValues[2]}"
            src.startsWith("http") -> src
            src.startsWith("//") -> "https:$src"
            else -> "https://raw.githubusercontent.com/$repo/HEAD/${src.removePrefix("./").removePrefix("/")}"
        }
    }

    private fun plain(md: String): String {
        val lines = md.replace("\r", "").lineSequence().map { it.trim() }
            .filterNot { it.startsWith("<!--") || it.startsWith("![") || it.matches(Regex("^([-*_])\\1{2,}$")) || "Full Changelog" in it }
            .map { line ->
                line.replace(Regex("^#{1,6}\\s*"), "")
                    .replace(Regex("^[*+-]\\s+"), "• ")
                    .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "")
                    .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
                    .replace(Regex("<[^>]+>"), "")
                    .replace(Regex("(\\*\\*|__|`)"), "")
                    .replace(Regex("https?://\\S+"), "")
                    .trim()
            }
        val out = mutableListOf<String>()
        for (l in lines) if (l.isNotEmpty() || (out.isNotEmpty() && out.last().isNotEmpty())) out.add(l)
        return out.joinToString("\n").trim()
    }
}

fun abiOf(name: String): String {
    val n = name.lowercase()
    listOf("arm64-v8a", "armeabi-v7a", "x86_64").firstOrNull { it in n }?.let { return it }
    return when {
        "arm64" in n || "aarch64" in n -> "arm64-v8a"
        "armv7" in n || "arm32" in n -> "armeabi-v7a"
        Regex("(^|[-_.])(x64|x86-64|amd64)([-_.]|$)").containsMatchIn(n) -> "x86_64"
        "x86" in n -> "x86"
        "universal" in n -> "universal"
        else -> "any"
    }
}

internal fun fits(app: App, sdk: Int = Build.VERSION.SDK_INT, abis: List<String> = Build.SUPPORTED_ABIS.toList()): Boolean =
    (app.minSdk ?: 0) <= sdk && (app.apks.isEmpty() || app.apks.any { it.abi in abis || it.abi == "any" || it.abi == "universal" })

internal fun rankResults(found: List<Pair<App, Boolean>>, fits: (App) -> Boolean): List<Pair<App, Boolean>> {
    val repos = found.map { it.first.repo }.toSet()
    return found.sortedWith(
        compareByDescending<Pair<App, Boolean>> { fits(it.first) }
            .thenBy { (it.first.forkOf ?: it.first.basedOn) in repos }
            .thenByDescending { it.second }
            .thenByDescending { it.first.stars }
    )
}

fun unsupported(app: App): String? {
    val sdk = app.minSdk ?: 0
    if (sdk > Build.VERSION.SDK_INT) return str(R.string.unsupported_android, app.name, androidName(sdk), androidName(Build.VERSION.SDK_INT))
    if (app.apks.isNotEmpty() && app.apks.none { it.abi in Build.SUPPORTED_ABIS || it.abi == "any" || it.abi == "universal" }) {
        return str(R.string.unsupported_cpu, app.name, app.apks.map { abiLabel(it.abi) }.distinct().joinToString(", "), abiLabel(Build.SUPPORTED_ABIS.first()))
    }
    return null
}

fun pickApk(app: App, supported: List<String> = Build.SUPPORTED_ABIS.toList()): Apk {
    for (abi in supported) app.apks.firstOrNull { it.abi == abi }?.let { return it }
    return app.apks.firstOrNull { it.abi == "universal" } ?: app.apks.firstOrNull { it.abi == "any" } ?: app.apks.first()
}

object L {
    private lateinit var app: Context
    private var current by mutableStateOf<android.content.res.Resources?>(null)
    val res: android.content.res.Resources get() = current!!
    val ready get() = current != null

    fun init(ctx: Context) {
        app = ctx.applicationContext
        use(Prefs.languages[Prefs.language])
    }

    fun use(tag: String) {
        @Suppress("DEPRECATION")
        val system = android.content.res.Resources.getSystem().configuration.let { if (Build.VERSION.SDK_INT >= 24) it.locales[0] else it.locale }
        val picked = if (tag.isEmpty()) system else Locale.forLanguageTag(tag)
        val locale = if (picked.language == "ar") Locale.Builder().setLocale(picked).setUnicodeLocaleKeyword("nu", "latn").build() else picked
        Locale.setDefault(locale)
        val config = android.content.res.Configuration(app.resources.configuration).apply { setLocale(locale) }
        current = app.createConfigurationContext(config).resources
    }

    val rtl get() = res.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL

    fun wrap(s: String): String = when {
        !rtl -> s
        s.firstNotNullOfOrNull { strong(it) } == true -> "\u200F$s\u200F"
        else -> "\u2066$s\u2069"
    }

    private fun strong(c: Char): Boolean? = when (Character.getDirectionality(c)) {
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> false
        else -> null
    }

    fun isolate(args: Array<out Any>): Array<out Any> =
        if (rtl) Array(args.size) { args[it].let { a -> if (a is String) wrap(a) else a } } else args

    fun name(tag: String): String =
        if (tag.isEmpty()) str(R.string.lang_match)
        else Locale.forLanguageTag(tag).let { it.getDisplayName(it).replaceFirstChar { c -> c.titlecase(it) } }
}

fun str(id: Int, vararg args: Any): String = L.res.getString(id, *L.isolate(args))
fun plural(id: Int, n: Int, vararg args: Any): String = L.res.getQuantityString(id, n, *L.isolate(args))

private val roomNames = mapOf(
    "Launchers" to R.string.room_launchers, "Screensavers" to R.string.room_screensavers, "VPN & network" to R.string.room_vpn,
    "Streaming" to R.string.room_streaming, "Video players" to R.string.room_players, "App stores" to R.string.room_stores, "Games" to R.string.room_games,
    "Music" to R.string.room_music, "Video" to R.string.room_video, "Smart home" to R.string.room_home,
    "Photos" to R.string.room_photos, "Reading" to R.string.room_reading, "Learning" to R.string.room_learning,
    "Chat & social" to R.string.room_chat, "AI" to R.string.room_ai, "Browsers" to R.string.room_browsers,
    "Files & downloads" to R.string.room_files, "Tools" to R.string.room_tools, "Other" to R.string.room_other,
    "Camera" to R.string.room_camera, "Voice" to R.string.room_voice,
)

fun roomName(room: String) = roomNames[room]?.let { str(it) } ?: room

fun abiLabel(abi: String): String = when (abi) {
    "arm64-v8a" -> str(R.string.abi_arm64)
    "armeabi-v7a" -> str(R.string.abi_arm32)
    "x86_64" -> str(R.string.abi_x86_64)
    "x86" -> "x86"
    else -> abi
}

private val androidNames = mapOf(
    21 to "5", 22 to "5.1", 23 to "6", 24 to "7", 25 to "7.1", 26 to "8", 27 to "8.1", 28 to "9",
    29 to "10", 30 to "11", 31 to "12", 32 to "12L", 33 to "13", 34 to "14", 35 to "15", 36 to "16",
)

fun androidName(sdk: Int) = "Android ${androidNames[sdk] ?: "API $sdk"}"

object Fmt {
    private fun fmt(pattern: Int, d: String) =
        LocalDate.parse(d.take(10)).format(DateTimeFormatter.ofPattern(str(pattern), Locale.getDefault()))
    fun date(d: String) = fmt(R.string.fmt_date, d)
    fun shortDate(d: String) = fmt(R.string.fmt_short_date, d)
    fun monthYear(d: String) = fmt(R.string.fmt_month_year, d)
    fun mb(bytes: Long): String = L.wrap(String.format(Locale.getDefault(), "%.1f MB", bytes / 1_000_000.0))
    fun gb(bytes: Long): String = L.wrap(String.format(Locale.getDefault(), "%.1f GB", bytes / 1_000_000_000.0))
    fun size(bytes: Long): String = if (bytes >= 1_000_000_000) gb(bytes) else mb(bytes)
    fun speed(perSecond: Long): String = L.wrap(
        if (perSecond >= 1_000_000) String.format(Locale.getDefault(), "%.1f MB/s", perSecond / 1_000_000.0)
        else String.format(Locale.getDefault(), "%d KB/s", maxOf(perSecond / 1000, 1))
    )
    fun eta(seconds: Long): String = when {
        seconds < 60 -> str(R.string.eta_seconds, maxOf(seconds, 1L))
        seconds < 3600 -> str(R.string.eta_minutes, (seconds + 30) / 60)
        else -> str(R.string.eta_hours, seconds / 3600, seconds % 3600 / 60)
    }
    fun count(n: Int): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(n)
    fun downloads(n: Int): String = "↓ " + if (n >= 1_000_000) String.format(Locale.getDefault(), "%.1fM", n / 1_000_000.0).replace(Regex("[.,]0M$"), "M") else stars(n)
    fun stars(n: Int): String = if (n >= 1000) String.format(Locale.getDefault(), "%.1fk", n / 1000.0).replace(Regex("[.,]0k$"), "k") else "$n"
}

object Images {
    private val memory = object : LruCache<String, ImageBitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val locks = HashMap<String, Mutex>()
    private lateinit var dir: File

    fun init(ctx: Context) { dir = File(ctx.cacheDir, "img").apply { mkdirs() } }

    fun cached(url: String, maxWidth: Int): ImageBitmap? = memory.get("$maxWidth|$url")

    suspend fun load(url: String, maxWidth: Int): ImageBitmap? {
        val key = "$maxWidth|$url"
        memory.get(key)?.let { return it }
        val lock = synchronized(locks) { locks.getOrPut(url) { Mutex() } }
        return lock.withLock {
            memory.get(key) ?: withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(dir, hash(url))
                    if (!file.exists()) download(url, file)
                    decode(file, maxWidth)?.also { memory.put(key, it) }
                }.getOrNull()
            }
        }
    }

    private fun download(url: String, file: File) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "XVStore (+https://github.com/aixuanvuong/xv-store)")
        }
        try {
            if (conn.responseCode !in 200..299) return
            val part = File(file.path + ".part")
            conn.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            part.renameTo(file)
        } finally {
            conn.disconnect()
        }
    }

    private fun decode(file: File, maxWidth: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
    }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

data class Installed(val versionCode: Long, val versionName: String?, val certs: Set<String>, val system: Boolean = false) {
    fun behind(a: App): Boolean = !a.playStore && versionCode < a.versionCode && !sameVersionName(versionName, a.versionName)
}

internal fun sameVersionName(a: String?, b: String?): Boolean {
    val x = a?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
    val y = b?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
    return x.isNotEmpty() && x == y
}

object Device {
    var tick by mutableIntStateOf(0)

    private var snapshotTick = -1
    private var snapshot: Map<String, Installed> = emptyMap()

    fun all(ctx: Context): Map<String, Installed> {
        if (snapshotTick != tick) {
            @Suppress("DEPRECATION")
            snapshot = ctx.packageManager.getInstalledPackages(if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)
                .associate { it.packageName to Installed(androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it), it.versionName, certs(it), (it.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0) }
            snapshotTick = tick
        }
        return snapshot
    }

    fun installed(ctx: Context, pkg: String): Installed? = all(ctx)[pkg]

    fun installedAs(ctx: Context, a: App): Installed? = installed(ctx, a.pkg)?.takeIf { i ->
        a.certSha256 == null || i.certs.isEmpty() || a.certSha256 in i.certs || Catalog.sibling(a, i) == null
    }

    fun archiveCerts(ctx: Context, file: File): Set<String> {
        val pm = ctx.packageManager
        val pi = if (Build.VERSION.SDK_INT >= 28) pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) else null
        val viaSigning = pi?.let { certs(it) }.orEmpty()
        if (viaSigning.isNotEmpty()) return viaSigning
        @Suppress("DEPRECATION")
        val old = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES)
        @Suppress("DEPRECATION")
        return old?.signatures?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
    }

    private fun certs(pi: PackageInfo): Set<String> {
        if (Build.VERSION.SDK_INT < 28) {
            @Suppress("DEPRECATION")
            return pi.signatures?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
        }
        val si = pi.signingInfo ?: return emptySet()
        val all = (si.apkContentsSigners.orEmpty().toList() + si.signingCertificateHistory.orEmpty().toList())
        return all.map { sha256(it.toByteArray()) }.toSet()
    }

    fun permissions(ctx: Context, pkg: String): List<String> = runCatching {
        val pi = ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        pi.requestedPermissions?.toList().orEmpty()
    }.getOrElse { emptyList() }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    val model: String get() = if (Build.MODEL.startsWith(Build.MANUFACTURER, true)) Build.MODEL else "${Build.MANUFACTURER.replaceFirstChar { it.titlecase() }} ${Build.MODEL}"
    val android: String get() = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val cpu: String get() = Build.SUPPORTED_ABIS.joinToString(", ")

    fun ownVersion(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()

    fun reportUrl(ctx: Context): String {
        fun q(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        return "https://github.com/aixuanvuong/xv-store/issues/new?tv=${q(model)}&android=${q(android)}&cpu=${q(cpu)}&version=${q(ownVersion(ctx))}"
    }

    fun freeBytes(ctx: Context): Long = StatFs(ctx.filesDir.path).availableBytes
    fun totalBytes(ctx: Context): Long = StatFs(ctx.filesDir.path).totalBytes

    fun cacheDir(ctx: Context) = File(ctx.cacheDir, "apks")
    fun sharedCacheDir(ctx: Context): File? = ctx.externalCacheDir?.let { File(it, "apks") }
    private fun cacheDirs(ctx: Context) = listOfNotNull(cacheDir(ctx), sharedCacheDir(ctx))
    fun cacheBytes(ctx: Context): Long = cacheDirs(ctx).sumOf { d -> d.listFiles()?.sumOf { it.length() } ?: 0L }
    fun clearCache(ctx: Context) { cacheDirs(ctx).forEach { d -> d.listFiles()?.forEach { it.delete() } } }
}

object Prefs {
    val accents = listOf(
        Triple(R.string.accent_sage, 0xFF3F6F55, 0xFF7DB592),
        Triple(R.string.accent_red, 0xFFC23B2E, 0xFFE8735F),
        Triple(R.string.accent_ochre, 0xFFB97A1E, 0xFFE8A33D),
        Triple(R.string.accent_plum, 0xFF5B4B8A, 0xFFA597E0),
        Triple(R.string.accent_none, 0xFF8E8E93, 0xFFAEAEB2),
    )
    var accent by mutableIntStateOf(0)
        private set

    var hideStreams by mutableStateOf(true)
        private set

    var autoCheckSelf by mutableStateOf(true)
        private set

    var githubToken by mutableStateOf("")
        private set

    fun saveGithubToken(token: String) {
        githubToken = token.trim()
        file.edit().putString("githubToken", githubToken).apply()
    }

    var appSort by mutableIntStateOf(0)
        private set

    val mirrorModes = listOf(R.string.off, R.string.mirror_auto, R.string.mirror_always)
    var mirror by mutableIntStateOf(0)
        private set

    fun nextMirror() {
        mirror = (mirror + 1) % mirrorModes.size
        file.edit().putInt("mirror", mirror).apply()
    }

    private fun inChina(): Boolean =
        java.util.Locale.getDefault().country == "CN" ||
            java.util.TimeZone.getDefault().id in setOf("Asia/Shanghai", "Asia/Chongqing", "Asia/Harbin", "Asia/Urumqi", "PRC")

    val starSteps = listOf(10, 5, 0)
    var minStars by mutableIntStateOf(10)
        private set

    fun nextStars() {
        minStars = starSteps[(starSteps.indexOf(minStars) + 1) % starSteps.size]
        file.edit().putInt("minStars", minStars).apply()
    }

    fun toggleStreams() {
        hideStreams = !hideStreams
        file.edit().putBoolean("hideStreams", hideStreams).apply()
    }

    fun toggleAutoCheck() {
        autoCheckSelf = !autoCheckSelf
        file.edit().putBoolean("autoCheckSelf", autoCheckSelf).apply()
    }

    fun nextAppSort() {
        appSort = (appSort + 1) % 3
        file.edit().putInt("appSort", appSort).apply()
    }

    val themes = listOf(R.string.theme_match, R.string.theme_light, R.string.theme_dark)
    var theme by mutableIntStateOf(0)
        private set
    var systemDark by mutableStateOf(false)
    val dark: Boolean get() = when (theme) { 1 -> false; 2 -> true; else -> systemDark }
    private lateinit var file: android.content.SharedPreferences

    val acceptedKeys = mutableStateMapOf<String, String>()

    fun acceptKey(pkg: String, cert: String) {
        acceptedKeys[pkg] = cert
        file.edit().putString("key.$pkg", cert).apply()
    }

    val tags = mutableStateMapOf<String, String>()
    val prevs = mutableStateMapOf<String, String>()

    fun tagOf(pkg: String) = tags[pkg]
    fun prevOf(pkg: String) = prevs[pkg]

    fun setTags(pkg: String, tag: String, prev: String?) {
        tags[pkg] = tag
        if (prev != null) prevs[pkg] = prev else prevs.remove(pkg)
        val e = file.edit().putString("ver.$pkg", tag)
        if (prev != null) e.putString("prev.$pkg", prev) else e.remove("prev.$pkg")
        e.apply()
    }

    fun forgetKey(pkg: String) {
        acceptedKeys.remove(pkg)
        file.edit().remove("key.$pkg").apply()
    }

    fun init(ctx: Context) {
        file = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        file.all.forEach { (k, v) ->
            if (v !is String) return@forEach
            when {
                k.startsWith("key.") -> acceptedKeys[k.removePrefix("key.")] = v
                k.startsWith("ver.") -> tags[k.removePrefix("ver.")] = v
                k.startsWith("prev.") -> prevs[k.removePrefix("prev.")] = v
            }
        }
        accent = file.getInt("accent", 2).coerceIn(accents.indices)
        theme = file.getInt("theme", 2).coerceIn(themes.indices)
        hideStreams = file.getBoolean("hideStreams", true)
        minStars = file.getInt("minStars", 10).takeIf { it in starSteps } ?: 10
        autoCheckSelf = file.getBoolean("autoCheckSelf", true)
        githubToken = file.getString("githubToken", "").orEmpty()
        appSort = file.getInt("appSort", 0).coerceIn(0..2)
        mirror = file.getInt("mirror", if (inChina()) 1 else 0).coerceIn(mirrorModes.indices)
        language = file.getInt("language", languages.indexOf("vi")).coerceIn(languages.indices)
    }

    fun nextTheme() {
        theme = (theme + 1) % themes.size
        file.edit().putInt("theme", theme).apply()
    }

    val languages = listOf("", "vi", "en", "de", "zh-CN", "zh-TW", "ja", "es", "ar", "ru", "tr")
    var language by mutableIntStateOf(0)
        private set

    fun nextLanguage() {
        language = (language + 1) % languages.size
        file.edit().putInt("language", language).apply()
        L.use(languages[language])
    }

    fun nextAccent() {
        accent = (accent + 1) % accents.size
        file.edit().putInt("accent", accent).apply()
    }
}
