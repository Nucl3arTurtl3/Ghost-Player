package org.imdtv.iptvtv.data.backup

import android.content.SharedPreferences
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.DeviceCode
import org.imdtv.iptvtv.data.files.SharedFile
import org.imdtv.iptvtv.data.security.Secrets
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

/** Google answered with an error; [reason] is its own word for it. */
class DriveException(val code: Int, val reason: String) : IOException("Google Drive: $reason ($code)")

/**
 * Backups in the user's own Google Drive, in a folder called Ghost Cable TV Backups. The sign-in (a code entered on a phone) only
 * gives access to files Ghost Cable TV made, on this TV or another one. It stays on this TV: never in a backup or a sync.
 */
class GoogleDrive(
    private val http: OkHttpClient, private val prefs: SharedPreferences, private val clientId: String, private val clientSecret: String,
    private val auth: HttpUrl = "https://oauth2.googleapis.com/".toHttpUrl(), private val api: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
    private val now: () -> Long = System::currentTimeMillis, private val pause: suspend (Long) -> Unit = { delay(it) },
) : org.imdtv.iptvtv.data.sync.SyncStore {
    /** The Google account's address; null = not connected. */
    val account: StateFlow<String?> get() = _account
    private val _account = MutableStateFlow(prefs.getString("user", null))
    private val lock = Mutex()
    private var access: String? = null // lasts an hour, so it isn't kept
    private var until = 0L

    /** Signs in: [show] gets the code, then this waits until it's entered. False = refused or run out. */
    suspend fun connect(show: (DeviceCode) -> Unit): Boolean {
        val c = form("device/code", "client_id" to clientId, "scope" to SCOPE)
        val code = DeviceCode(c.text("device_code")!!, c.text("user_code")!!, c.text("verification_url")!!, c.long("expires_in")?.toInt() ?: 1800, c.long("interval")?.toInt() ?: 5)
        show(code)
        var wait = code.interval
        val end = now() + code.expiresIn * 1000L
        while (now() < end) {
            pause(wait * 1000L)
            val t = try {
                form("token", "client_id" to clientId, "client_secret" to clientSecret, "device_code" to code.device, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
            } catch (e: IOException) {
                if (e is DriveException && e.reason == "slow_down") wait += 5
                else if (e is DriveException && e.reason != "authorization_pending" && e.code < 500) return false
                continue // not entered yet, or the network was away for a moment
            }
            // Google lets the user untick the access and still finish.
            if (SCOPE !in t.text("scope").orEmpty().split(' ')) return false
            val refresh = t.text("refresh_token") ?: return false
            lock.withLock { keep(t) }
            val user = json(call(get("drive/v3/about", "fields" to "user(emailAddress)"), t.text("access_token")))["user"]?.jsonObject?.text("emailAddress").orEmpty()
            prefs.edit().putString("refresh", Secrets.encrypt(refresh)).putString("user", user).commit()
            _account.value = user
            return true
        }
        return false
    }

    suspend fun disconnect() {
        val refresh = Secrets.decrypt(prefs.getString("refresh", null))
        lock.withLock { forget() }
        // Best effort: signed out here either way, and the user can also remove the app in their Google account.
        if (refresh != null) try { form("revoke", "token" to refresh) } catch (e: CancellationException) { throw e } catch (_: IOException) {}
    }

    /** Saves [text] and returns the name it got: the same day twice is "name (1).json", as on the box. */
    suspend fun save(text: String, date: LocalDate = LocalDate.now()): String {
        val taken = list().map { it.name }.toSet()
        val first = backupFileName(date)
        val name = generateSequence(0) { it + 1 }.map { n -> if (n == 0) first else first.replace(".json", " ($n).json") }.first { it !in taken }
        create(name, text, folder("Ghost Cable TV Backups"), JSON)
        return name
    }

    private suspend fun create(name: String, text: String, folder: String, type: okhttp3.MediaType) {
        val meta = buildJsonObject { put("name", name); putJsonArray("parents") { add(JsonPrimitive(folder)) } }
        val body = MultipartBody.Builder().setType("multipart/related".toMediaType()).addPart(meta.toString().toRequestBody(JSON)).addPart(text.toRequestBody(type)).build()
        signedIn(Request.Builder().url(url("upload/drive/v3/files", "uploadType" to "multipart")).post(body).build())
    }

    override suspend fun syncFiles() = files("name contains '${org.imdtv.iptvtv.data.sync.SYNC_FILE}' and trashed = false").map { f ->
        org.imdtv.iptvtv.data.sync.SyncFile(f.text("name").orEmpty(), f.text("id")!!, f.text("modifiedTime").orEmpty()) }
    override suspend fun readSync(id: String) = signedIn(get("drive/v3/files/$id", "alt" to "media"))
    override suspend fun writeSync(name: String, text: String, id: String?) {
        if (id == null) create(name, text, folder("Ghost Cable TV Sync"), TEXT)
        else signedIn(Request.Builder().url(url("upload/drive/v3/files/$id", "uploadType" to "media")).patch(text.toRequestBody(TEXT)).build())
    }
    override suspend fun deleteSync(id: String) { signedIn(Request.Builder().url(url("drive/v3/files/$id")).delete().build()) }

    /** Newest first. */
    suspend fun list(): List<SharedFile> = files("name contains 'iptv-backup-' and mimeType != '$FOLDER' and trashed = false").map { f ->
        SharedFile(f.text("name").orEmpty(), Uri.fromParts(SCHEME, f.text("id"), null), NAME, f.long("size") ?: 0, f.text("modifiedTime")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0)
    }

    suspend fun read(uri: Uri): String = signedIn(get("drive/v3/files/${uri.schemeSpecificPart}", "alt" to "media"))

    private suspend fun folder(name: String): String = (files("name = '$name' and mimeType = '$FOLDER' and trashed = false").firstOrNull()
        ?: json(signedIn(Request.Builder().url(url("drive/v3/files")).post(buildJsonObject { put("name", name); put("mimeType", FOLDER) }.toString().toRequestBody(JSON)).build())))
        .text("id")!!

    // shortcut: the newest 100 backups, read more pages if anyone keeps more
    private suspend fun files(query: String): List<JsonObject> =
        json(signedIn(get("drive/v3/files", "q" to query, "orderBy" to "modifiedTime desc", "pageSize" to "100", "fields" to "files(id,name,size,modifiedTime)")))["files"]?.jsonArray.orEmpty().map { it.jsonObject }

    private suspend fun signedIn(r: Request): String {
        val t = token(null)
        return try { call(r, t) } catch (e: DriveException) { if (e.code != 401) throw e; call(r, token(refused = t)) }
    }

    private suspend fun token(refused: String?): String = lock.withLock {
        access?.takeIf { it != refused && now() < until }?.let { return@withLock it }
        val refresh = Secrets.decrypt(prefs.getString("refresh", null)) ?: throw signedOut()
        val t = try { form("token", "client_id" to clientId, "client_secret" to clientSecret, "refresh_token" to refresh, "grant_type" to "refresh_token") }
            catch (e: DriveException) { if (e.reason != "invalid_grant") throw e; forget(); throw signedOut() } // run out, or taken off the account
        keep(t)
    }

    private fun keep(t: JsonObject): String { until = now() + ((t.long("expires_in") ?: 3600) - 60) * 1000; return t.text("access_token")!!.also { access = it } }
    private fun forget() { access = null; prefs.edit().clear().commit(); _account.value = null }
    private fun signedOut() = BackupException("Signed out of Google Drive", R.string.drive_expired)

    private suspend fun form(path: String, vararg fields: Pair<String, String>): JsonObject =
        json(call(Request.Builder().url(auth.newBuilder().addPathSegments(path).build()).post(FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()).build(), null))
    private fun url(path: String, vararg q: Pair<String, String>) = api.newBuilder().addPathSegments(path).apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
    private fun get(path: String, vararg q: Pair<String, String>) = Request.Builder().url(url(path, *q)).build()

    private suspend fun call(r: Request, access: String?): String = withContext(Dispatchers.IO) {
        http.newCall(if (access == null) r else r.newBuilder().header("Authorization", "Bearer $access").build()).execute().use { a ->
            val body = a.body?.string().orEmpty()
            if (!a.isSuccessful) throw DriveException(a.code, reason(body) ?: a.message)
            body
        }
    }
    /** Sign-in errors are {"error":"word"}, Drive's are {"error":{"message":"…"}}. */
    private fun reason(body: String): String? = runCatching { json(body)["error"].let { (it as? JsonObject)?.text("message") ?: it?.jsonPrimitive?.contentOrNull } }.getOrNull()

    private fun json(s: String): JsonObject = if (s.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(s).jsonObject
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.longOrNull

    companion object {
        const val SCHEME = "gdrive"
        const val NAME = "Google Drive"
        private const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val FOLDER = "application/vnd.google-apps.folder"
        private val TEXT = "text/plain".toMediaType()
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
