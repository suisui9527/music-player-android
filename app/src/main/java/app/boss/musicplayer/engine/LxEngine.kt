package app.boss.musicplayer.engine

import android.content.Context
import android.util.Base64
import android.util.Log
import app.boss.musicplayer.model.Song
import app.boss.musicplayer.model.SourcePlugin
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.evaluate
import java.io.IOException
import java.net.InetAddress
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Runs imported source scripts in a fresh QuickJS runtime per call.
 *
 * Each call evaluates, in one script: script-info injection + lx-shim.js
 * asset + the source code + a driver snippet. The driver waits briefly for
 * the script's `inited` (LX) or a global `source` object (own format),
 * invokes the handler, and reports a JSON string back through
 * __hostResult (also returned as the evaluate() result via top-level
 * await). Whichever arrives first wins, so a script that leaves a long
 * setTimeout pending cannot stall the caller; the runtime is then
 * interrupted and closed. Hard cap: [TIMEOUT_MS] per call.
 *
 * Network access from scripts goes through __hostRequest (OkHttp) and is
 * restricted to [SourcePlugin.approvedDomains] (exact host or subdomain;
 * empty list = no network), with private/loopback addresses blocked and
 * every redirect hop re-validated. Note: DNS is checked before connecting
 * but OkHttp resolves again, so this is not a full DNS-rebinding defence.
 *
 * Own-format contract: `globalThis.source = { search(keyword, page),
 * playUrl(musicInfo, quality), lyric(musicInfo) }`, functions may return
 * values or Promises. ES-module `export default { ... }` is also accepted.
 */
class LxEngine(context: Context) {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var shimCache: String? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Platforms + qualities declared in the script's `inited`, one entry
     * per platform formatted as "platform:quality1,quality2"
     * (e.g. "wy:128k,320k,flac"; just "platform" when no qualities).
     * For own-format sources, returns their declared `platforms` list
     * (plain platform keys), or an empty list when undeclared.
     * Throws IllegalStateException when the script never inits.
     */
    suspend fun probe(source: SourcePlugin): List<String> {
        val value = runDriver(source, mode = "probe")
        val obj = value as? JsonObject ?: return emptyList()
        val sources = obj["sources"] as? JsonObject
        if (sources != null) {
            return sources.entries.map { (platform, descriptor) ->
                val qualities = ((descriptor as? JsonObject)?.get("qualitys")
                    ?: (descriptor as? JsonObject)?.get("qualities")) as? JsonArray
                val list = qualities?.mapNotNull { (it as? JsonPrimitive)?.content }
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
                if (list.isEmpty()) platform else platform + ":" + list.joinToString(",")
            }
        }
        val platforms = obj["platforms"] as? JsonArray
        return platforms?.mapNotNull { (it as? JsonPrimitive)?.content }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    }

    /** Resolves a playable http(s) URL, or throws IllegalStateException. */
    suspend fun musicUrl(source: SourcePlugin, song: Song, quality: String): String {
        val value = runDriver(
            source,
            mode = "musicUrl",
            platform = song.platform,
            quality = quality,
            musicInfoJson = song.musicInfoJson,
        )
        val url = extractUrl(value)
        if (url.isNullOrBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) {
            throw IllegalStateException("音源「${source.name}」未返回有效的播放地址")
        }
        return url
    }

    /**
     * Raw LRC text, or null only when the source answered successfully
     * with no lyric for this song (confirmed empty: an explicit null /
     * blank answer, or an object whose "lyric" field is present and
     * null/blank). Anything else that cannot be read as a lyric answer
     * throws, so callers report 暂未获取到歌词 instead of claiming the
     * song has none (review §5.1-2): a missing lyric method (driver
     * throws), an object with no "lyric" field, a "lyric" field of the
     * wrong type (e.g. an array), or a method that returns undefined
     * (driver throws for lyric mode). Preload already wraps this in
     * runCatching.
     */
    suspend fun lyric(source: SourcePlugin, song: Song): String? {
        val value = try {
            runDriver(
                source,
                mode = "lyric",
                platform = song.platform,
                musicInfoJson = song.musicInfoJson,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "lyric from ${source.name} failed", e)
            throw e
        }
        return when (value) {
            null -> null
            is JsonPrimitive -> value.content.takeIf { it.isNotBlank() }
            is JsonObject -> {
                if (!value.containsKey("lyric")) {
                    throw IllegalStateException(
                        "音源「${source.name}」返回的歌词格式无法识别"
                    )
                }
                when (val lyricEl = value["lyric"]) {
                    // Explicit null is an answered "no lyric".
                    is JsonNull -> null
                    is JsonPrimitive -> lyricEl.content.takeIf { it.isNotBlank() }
                    // Present but the wrong type (e.g. [] or {}) is not
                    // an empty answer: it is an unreadable one.
                    else -> throw IllegalStateException(
                        "音源「${source.name}」返回的歌词格式无法识别"
                    )
                }
            }
            else -> throw IllegalStateException(
                "音源「${source.name}」返回的歌词格式无法识别"
            )
        }
    }

    /**
     * Own-format only: runs `source.search(keyword, page)` and returns its
     * result as a JSON string (expected: array of song-like objects).
     * LX sources have no search action and will throw.
     */
    suspend fun search(source: SourcePlugin, keyword: String, page: Int = 1): String {
        val value = runDriver(source, mode = "search", keyword = keyword, page = page)
        return value?.toString() ?: "[]"
    }

    // ------------------------------------------------------------ execution

    private suspend fun runDriver(
        source: SourcePlugin,
        mode: String,
        platform: String = "",
        quality: String = "",
        musicInfoJson: String = "{}",
        keyword: String = "",
        page: Int = 1,
    ): JsonElement? {
        val code = buildString {
            append("globalThis.__lxScriptInfo = ")
            append(scriptInfoJson(source))
            append(";\n")
            append(shim())
            append("\n;\n")
            append(prepareCode(source))
            append("\n;\n")
            append(driverJs(mode, platform, quality, musicInfoJson, keyword, page))
        }

        val resultRef = AtomicReference<String?>(null)
        val quickJs = QuickJs.create(Dispatchers.Default)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // Literal adapts whether the property is Int or Long.
            quickJs.evaluationTimeoutMillis = 20_000
            with(quickJs) {
                asyncFunction("__hostRequest") { args ->
                    hostRequestJson(args.getOrNull(0)?.toString() ?: "{}", source.approvedDomains)
                }
                asyncFunction("__hostDelay") { args ->
                    val ms = (args.getOrNull(0) as? Number)?.toLong() ?: 0L
                    delay(ms.coerceIn(0L, TIMEOUT_MS))
                    Unit
                }
                function("__hostLog") { args ->
                    Log.d(TAG, "[${source.name}] " + (args.getOrNull(0)?.toString() ?: ""))
                    Unit
                }
                function("__hostResult") { args ->
                    resultRef.set(args.getOrNull(0)?.toString())
                    Unit
                }
                function("__hostMd5") { args ->
                    hashHex("MD5", (args.getOrNull(0)?.toString() ?: "").toByteArray(Charsets.UTF_8))
                }
                function("__hostSha256") { args ->
                    hashHex("SHA-256", (args.getOrNull(0)?.toString() ?: "").toByteArray(Charsets.UTF_8))
                }
                function("__hostHashB64") { args ->
                    val algo = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() } ?: "MD5"
                    hashHex(algo, base64Decode(args.getOrNull(1)?.toString() ?: ""))
                }
                function("__hostCrypto") { args ->
                    hostCryptoJson(args.getOrNull(0)?.toString() ?: "{}")
                }
            }

            val deferred = scope.async { quickJs.evaluate<String>(code) }
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (true) {
                currentCoroutineContext().ensureActive()
                resultRef.get()?.let { return parseDriverResult(it, source) }
                val evaluated = withTimeoutOrNull(50L) { deferred.await() }
                if (evaluated != null) {
                    return parseDriverResult(resultRef.get() ?: evaluated, source)
                }
                if (System.currentTimeMillis() >= deadline) {
                    throw IllegalStateException(
                        "音源「${source.name}」执行超时（${TIMEOUT_MS / 1000}s）",
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "音源「${source.name}」执行失败: ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        } finally {
            runCatching { quickJs.interruptEvaluation() }
            scope.cancel()
            runCatching { quickJs.close() }
        }
    }

    private fun parseDriverResult(json: String, source: SourcePlugin): JsonElement? {
        val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject
            ?: throw IllegalStateException("音源「${source.name}」返回了无法解析的结果")
        val ok = (root["ok"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
        if (!ok) {
            val error = (root["error"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: "unknown error"
            throw IllegalStateException("音源「${source.name}」: $error")
        }
        return root["value"]?.takeIf { it !is JsonNull }
    }

    private fun extractUrl(value: JsonElement?): String? = when (value) {
        is JsonPrimitive -> value.content
        is JsonObject -> {
            (value["url"] as? JsonPrimitive)?.content
                ?: ((value["data"] as? JsonObject)?.get("url") as? JsonPrimitive)?.content
                ?: ((value["result"] as? JsonObject)?.get("url") as? JsonPrimitive)?.content
        }
        else -> null
    }

    private fun shim(): String {
        shimCache?.let { return it }
        val text = appContext.assets.open("lx-shim.js").bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        shimCache = text
        return text
    }

    private fun scriptInfoJson(source: SourcePlugin): String = JSONObject()
        .put("name", source.name)
        .put("description", "")
        .put("version", source.version)
        .put("author", source.author)
        .put("homepage", "")
        .put("rawScript", source.code)
        .toString()

    /** Light ESM unwrapping for own-format sources; LX code is untouched. */
    private fun prepareCode(source: SourcePlugin): String {
        if (source.kind != "own") return source.code
        var code = source.code
        code = code.replace(Regex("""(?m)^\s*import\s+[^;\n]*;?\s*$"""), "")
        code = code.replace(Regex("""(?m)^\s*export\s+default\s+"""), "globalThis.source = ")
        code = code.replace(
            Regex("""(?m)^(\s*)export\s+(async\s+function|function|const|let|var|class)\b"""),
            "$1$2",
        )
        code = code.replace(Regex("""(?m)^\s*export\s*\{[^}]*\};?\s*$"""), "")
        return code
    }

    private fun driverJs(
        mode: String,
        platform: String,
        quality: String,
        musicInfoJson: String,
        keyword: String,
        page: Int,
    ): String {
        val musicInfo = runCatching { JSONObject(musicInfoJson).toString() }
            .getOrDefault("{}")
        return """
            await (async () => {
              const MODE = ${JSONObject.quote(mode)};
              const PLATFORM = ${JSONObject.quote(platform)};
              const QUALITY = ${JSONObject.quote(quality)};
              const KEYWORD = ${JSONObject.quote(keyword)};
              const PAGE = $page;
              const MUSICINFO = $musicInfo;
              const state = globalThis.__lxState || {};
              const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
              const ownSource = () => {
                const candidates = [];
                if (typeof globalThis.source !== 'undefined') candidates.push(globalThis.source);
                if (typeof source !== 'undefined') candidates.push(source);
                if (globalThis.module && globalThis.module.exports) {
                  candidates.push(globalThis.module.exports);
                }
                for (const c of candidates) {
                  if (c && typeof c === 'object' &&
                      (typeof c.playUrl === 'function' ||
                       typeof c.search === 'function' ||
                       typeof c.lyric === 'function')) return c;
                }
                return null;
              };
              try {
                const deadline = Date.now() + 4000;
                while (!state.inited && !state.handler && !ownSource() &&
                       Date.now() < deadline) {
                  await sleep(50);
                }
                if (MODE === 'probe' && state.handler && !state.inited) {
                  const initedDeadline = Date.now() + 1500;
                  while (!state.inited && Date.now() < initedDeadline) await sleep(50);
                }
                let value;
                if (MODE === 'probe') {
                  if (state.inited && state.inited.sources) {
                    value = { sources: state.inited.sources };
                  } else {
                    const own = ownSource();
                    if (own) {
                      value = { own: true, platforms: own.platforms || own.sources || null };
                    } else {
                      throw new Error('音源未发送 inited（初始化失败或格式不支持）');
                    }
                  }
                } else if (state.handler) {
                  if (MODE === 'search') throw new Error('LX 音源不支持 search');
                  const info = MODE === 'musicUrl'
                    ? { type: QUALITY, musicInfo: MUSICINFO }
                    : { musicInfo: MUSICINFO };
                  value = await state.handler({ source: PLATFORM, action: MODE, info: info });
                } else {
                  const own = ownSource();
                  if (!own) throw new Error('音源未注册 request 处理器');
                  if (MODE === 'musicUrl') {
                    if (typeof own.playUrl !== 'function') throw new Error('own 音源缺少 playUrl');
                    value = await own.playUrl(MUSICINFO, QUALITY);
                  } else if (MODE === 'lyric') {
                    // A source with no lyric method has not answered
                    // anything: throw so the caller reports 暂未获取到歌词
                    // instead of treating the missing method as
                    // confirmed 无歌词 (review §5.1-2).
                    if (typeof own.lyric !== 'function') throw new Error('own 音源缺少 lyric');
                    value = await own.lyric(MUSICINFO);
                  } else if (MODE === 'search') {
                    if (typeof own.search !== 'function') throw new Error('own 音源缺少 search');
                    value = await own.search(KEYWORD, PAGE);
                  }
                }
                // A lyric method that returns undefined has not
                // answered anything: that is unknown, not confirmed
                // empty, so throw instead of letting it collapse to
                // null below (§5.1-2). An explicit null return still
                // reaches the caller as null (confirmed empty).
                if (MODE === 'lyric' && value === undefined) {
                  throw new Error('音源 lyric 未返回歌词');
                }
                const out = JSON.stringify({ ok: true, value: value === undefined ? null : value });
                if (typeof __hostResult === 'function') __hostResult(out);
                return out;
              } catch (e) {
                const out = JSON.stringify({
                  ok: false,
                  error: String((e && e.message) || e)
                });
                if (typeof __hostResult === 'function') __hostResult(out);
                return out;
              }
            })();
        """.trimIndent()
    }

    // --------------------------------------------------------- host request

    /**
     * __hostRequest payload: {url, method, headers, body, timeout}.
     * Returns {statusCode, statusMessage, headers, bodyText} or {error}.
     * Errors are returned, not thrown, so the shim can pass them to the
     * script's callback in LX style.
     */
    private suspend fun hostRequestJson(payloadJson: String, approvedDomains: List<String>): String =
        withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject(payloadJson)
                val startUrl = payload.optString("url").toHttpUrlOrNull()
                    ?: throw IOException("invalid url: ${payload.optString("url")}")
                var method = payload.optString("method", "GET").uppercase()
                    .ifBlank { "GET" }
                var bodyText: String? = if (payload.isNull("body")) null else payload.optString("body")
                val headers = payload.optJSONObject("headers") ?: JSONObject()
                val timeoutMs = payload.optLong("timeout", 0L)
                    .let { if (it <= 0L) 15_000L else it.coerceIn(1_000L, 19_000L) }
                val client = httpClient.newBuilder()
                    .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .build()

                var currentUrl: HttpUrl = startUrl
                var hops = 0
                while (true) {
                    validateUrl(currentUrl, approvedDomains)
                    val builder = Request.Builder().url(currentUrl)
                    var hasUserAgent = false
                    val keys = headers.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        val lower = name.lowercase()
                        if (lower in setOf("host", "content-length", "connection", "accept-encoding")) {
                            continue
                        }
                        if (lower == "user-agent") hasUserAgent = true
                        runCatching { builder.header(name, headers.optString(name)) }
                    }
                    if (!hasUserAgent) builder.header("User-Agent", DEFAULT_USER_AGENT)
                    val contentType = headers.optString("Content-Type")
                        .ifBlank { headers.optString("content-type") }
                    if (method == "GET" || method == "HEAD") {
                        builder.method(method, null)
                    } else {
                        builder.method(
                            method,
                            (bodyText ?: "").toRequestBody(contentType.toMediaTypeOrNull()),
                        )
                    }

                    var redirectTo: HttpUrl? = null
                    var result: String? = null
                    client.newCall(builder.build()).execute().use { response ->
                        val location = response.header("Location")
                        if (response.code in REDIRECT_CODES && !location.isNullOrBlank()) {
                            if (hops >= MAX_REDIRECTS) throw IOException("too many redirects")
                            redirectTo = currentUrl.resolve(location)
                                ?: throw IOException("invalid redirect location")
                            if (response.code == 303 ||
                                ((response.code == 301 || response.code == 302) && method == "POST")
                            ) {
                                method = "GET"
                                bodyText = null
                            }
                        } else {
                            val bytes = readCapped(response.body?.byteStream())
                            val charset = response.body?.contentType()?.charset(Charsets.UTF_8)
                                ?: Charsets.UTF_8
                            val responseHeaders = JSONObject()
                            for (name in response.headers.names()) {
                                responseHeaders.put(
                                    name.lowercase(),
                                    response.headers.values(name).joinToString(", "),
                                )
                            }
                            result = JSONObject()
                                .put("statusCode", response.code)
                                .put("statusMessage", response.message)
                                .put("headers", responseHeaders)
                                .put("bodyText", String(bytes, charset))
                                .toString()
                        }
                    }
                    val next = redirectTo
                    if (next == null) {
                        return@withContext result
                            ?: JSONObject().put("error", "empty response").toString()
                    }
                    currentUrl = next
                    hops++
                }
                JSONObject().put("error", "too many redirects").toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JSONObject()
                    .put("error", e.message ?: e.javaClass.simpleName)
                    .toString()
            }
        }

    private fun readCapped(stream: java.io.InputStream?): ByteArray {
        if (stream == null) return ByteArray(0)
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > MAX_RESPONSE_BYTES) {
                throw IOException("response too large (>${MAX_RESPONSE_BYTES / 1024 / 1024}MB)")
            }
        }
        return out.toByteArray()
    }

    private fun validateUrl(url: HttpUrl, approvedDomains: List<String>) {
        val host = url.host.lowercase()
        if (!isApproved(host, approvedDomains)) {
            throw IOException("domain not approved: $host")
        }
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
            throw IOException("blocked local host: $host")
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            ?: throw IOException("cannot resolve host: $host")
        if (addresses.any {
                it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress ||
                    it.isMulticastAddress || it.isAnyLocalAddress
            }
        ) {
            throw IOException("blocked private address for host: $host")
        }
    }

    private fun isApproved(host: String, approvedDomains: List<String>): Boolean {
        if (approvedDomains.isEmpty()) return false
        return approvedDomains.any { raw ->
            val domain = raw.trim().lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore(':')
                .removePrefix("*.")
                .trimEnd('.')
            domain.isNotEmpty() && (host == domain || host.endsWith(".$domain"))
        }
    }

    // ---------------------------------------------------------- host crypto

    private fun hashHex(algo: String, bytes: ByteArray): String {
        val digest = MessageDigest.getInstance(algo).digest(bytes)
        return digest.joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }

    private fun base64Decode(text: String): ByteArray =
        runCatching { Base64.decode(text, Base64.DEFAULT) }.getOrDefault(ByteArray(0))

    private fun base64Encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    /** __hostCrypto payloads: {op:"aes",mode,data,key,iv} / {op:"rsa",data,key,keyIsPem}. */
    private fun hostCryptoJson(payloadJson: String): String {
        return try {
            val payload = JSONObject(payloadJson)
            val result = when (payload.optString("op")) {
                "aes" -> aesEncrypt(payload)
                "rsa" -> rsaEncrypt(payload)
                else -> throw IOException("unknown crypto op: ${payload.optString("op")}")
            }
            JSONObject().put("ok", true).put("result", base64Encode(result)).toString()
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("error", e.message ?: e.javaClass.simpleName)
                .toString()
        }
    }

    private fun aesEncrypt(payload: JSONObject): ByteArray {
        val mode = payload.optString("mode", "aes-128-cbc").lowercase()
        val transformation = when {
            mode.contains("ecb") -> "AES/ECB/PKCS5Padding"
            mode.contains("cfb") -> "AES/CFB/NoPadding"
            mode.contains("ofb") -> "AES/OFB/NoPadding"
            mode.contains("ctr") -> "AES/CTR/NoPadding"
            else -> "AES/CBC/PKCS5Padding"
        }
        val data = base64Decode(payload.optString("data"))
        val key = base64Decode(payload.optString("key"))
        if (key.size !in setOf(16, 24, 32)) {
            throw IOException("invalid AES key length: ${key.size}")
        }
        val cipher = Cipher.getInstance(transformation)
        val keySpec = SecretKeySpec(key, "AES")
        if (transformation.contains("ECB")) {
            cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        } else {
            val ivRaw = base64Decode(payload.optString("iv"))
            val iv = ByteArray(16)
            System.arraycopy(ivRaw, 0, iv, 0, minOf(ivRaw.size, 16))
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(iv))
        }
        return cipher.doFinal(data)
    }

    private fun rsaEncrypt(payload: JSONObject): ByteArray {
        val data = base64Decode(payload.optString("data"))
        val keyText = payload.optString("key")
        val keyBytes = if (payload.optBoolean("keyIsPem") || keyText.contains("-----")) {
            base64Decode(
                keyText
                    .replace(Regex("-----BEGIN [^-]+-----"), "")
                    .replace(Regex("-----END [^-]+-----"), "")
                    .replace(Regex("\\s"), ""),
            )
        } else {
            base64Decode(keyText)
        }
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(keyBytes))
        val keySize = ((publicKey as? RSAPublicKey)?.modulus?.bitLength() ?: 1024) / 8
        // LX pads on the left with zeros to the key size (RSA_NO_PADDING).
        val padded = if (data.size >= keySize) {
            data.copyOfRange(data.size - keySize, data.size)
        } else {
            ByteArray(keySize - data.size) + data
        }
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return cipher.doFinal(padded)
    }

    private companion object {
        const val TAG = "LxEngine"
        const val TIMEOUT_MS = 20_000L
        const val MAX_REDIRECTS = 5
        const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Mobile Safari/537.36"
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
