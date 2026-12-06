package com.vitrola.app

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Conexão do projeto Supabase. A chave publishable foi feita para ficar dentro do app. */
object Config {
    const val URL = "https://wncsuljdpihfqvelqupz.supabase.co"
    const val KEY = "sb_publishable_uQ3cfHhwTCPQa5YnCgoHeg__rTri7o8"
    const val BUCKET = "music"
}

class HttpError(val code: Int, msg: String) : IOException(msg)

/** Acesso ao Supabase pela API REST: login, tabelas e arquivos. Chamar fora da thread principal. */
class Cloud(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("auth", Context.MODE_PRIVATE)
    private val json = "application/json".toMediaType()
    private val lock = Mutex()
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val loggedIn get() = prefs.getString("refresh", null) != null
    val email: String? get() = prefs.getString("email", null)

    private fun save(j: JSONObject) {
        val exp = if (j.has("expires_at")) j.getLong("expires_at")
        else System.currentTimeMillis() / 1000 + j.optLong("expires_in", 3600)
        prefs.edit().apply {
            putString("access", j.getString("access_token"))
            putString("refresh", j.getString("refresh_token"))
            putLong("exp", exp)
            j.optJSONObject("user")?.let { putString("email", it.optString("email")) }
        }.apply()
    }

    private fun auth(grant: String, body: JSONObject): JSONObject {
        val req = Request.Builder()
            .url("${Config.URL}/auth/v1/token?grant_type=$grant")
            .header("apikey", Config.KEY)
            .post(body.toString().toRequestBody(json))
            .build()
        val r = try { http.newCall(req).execute() } catch (e: IOException) {
            throw HttpError(0, "Sem conexão com a internet.")
        }
        r.use {
            val j = runCatching { JSONObject(it.body?.string().orEmpty()) }.getOrDefault(JSONObject())
            if (!it.isSuccessful) {
                val m = j.optString("error_description").ifEmpty { j.optString("msg") }.ifEmpty { j.optString("message") }
                throw HttpError(it.code, if (m.contains("invalid login", true)) "E-mail ou senha incorretos." else m.ifEmpty { "Erro ${it.code}" })
            }
            return j
        }
    }

    fun login(email: String, password: String) =
        save(auth("password", JSONObject().put("email", email).put("password", password)))

    fun logout() = prefs.edit().clear().apply()

    private fun refreshNow() {
        val rt = prefs.getString("refresh", null) ?: throw HttpError(401, "Entre de novo na sua conta.")
        try {
            save(auth("refresh_token", JSONObject().put("refresh_token", rt)))
        } catch (e: HttpError) {
            if (e.code in 400..499) logout()
            throw e
        }
    }

    private suspend fun token(force: Boolean = false): String = lock.withLock {
        if (force || prefs.getLong("exp", 0) * 1000 < System.currentTimeMillis() + 60_000) refreshNow()
        prefs.getString("access", null) ?: throw HttpError(401, "Entre de novo na sua conta.")
    }

    private suspend fun call(path: String, build: Request.Builder.() -> Unit = {}): Response {
        fun req(t: String) = Request.Builder().url(Config.URL + path)
            .header("apikey", Config.KEY).header("Authorization", "Bearer $t").apply(build).build()
        var r = http.newCall(req(token())).execute()
        if (r.code == 401) { r.close(); r = http.newCall(req(token(force = true))).execute() }
        if (!r.isSuccessful) {
            val t = r.body?.string().orEmpty(); r.close()
            val m = runCatching { JSONObject(t).let { it.optString("message").ifEmpty { it.optString("error") } } }.getOrDefault("")
            throw HttpError(r.code, m.ifEmpty { "Erro ${r.code}" })
        }
        return r
    }

    suspend fun rows(table: String): JSONArray =
        call("/rest/v1/$table?select=*").use { JSONArray(it.body!!.string()) }

    suspend fun update(table: String, id: String, body: JSONObject) {
        call("/rest/v1/$table?id=eq.$id") {
            patch(body.toString().toRequestBody(json)); header("Prefer", "return=minimal")
        }.close()
    }

    /** Endereço temporário (6 h) para tocar um arquivo pela internet. */
    suspend fun signedUrl(path: String): String =
        call("/storage/v1/object/sign/${Config.BUCKET}/$path") {
            post(JSONObject().put("expiresIn", 21600).toString().toRequestBody(json))
        }.use {
            val j = JSONObject(it.body!!.string())
            Config.URL + "/storage/v1" + j.optString("signedURL").ifEmpty { j.optString("signedUrl") }
        }

    suspend fun download(path: String, dest: File, progress: (Long, Long) -> Unit = { _, _ -> }) {
        call("/storage/v1/object/authenticated/${Config.BUCKET}/$path").use { r ->
            val body = r.body ?: throw IOException("resposta vazia")
            val total = body.contentLength()
            val tmp = File(dest.path + ".part")
            tmp.outputStream().use { out ->
                body.byteStream().use { inp ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                        progress(done, total)
                    }
                }
            }
            if (!tmp.renameTo(dest)) { tmp.delete(); throw IOException("não consegui salvar o arquivo") }
        }
    }
}
