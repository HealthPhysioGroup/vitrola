package com.vitrola.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * Atualização dentro do app: lê app-version.json no site, baixa o APK novo e pede ao Android para instalar.
 * O Android só aceita a atualização se ela tiver a mesma assinatura do app instalado.
 */
object Updater {
    private const val BASE = "https://healthphysiogroup.github.io/vitrola/"

    data class Info(val code: Long, val name: String, val notes: String, val url: String)

    val available = MutableStateFlow<Info?>(null)
    val progress = MutableStateFlow<Float?>(null)

    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    fun currentName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    /** Devolve a versão nova, se houver. */
    suspend fun check(ctx: Context): Info? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(BASE + "app-version.json?t=" + System.currentTimeMillis()).build()
            Library.cloud.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val j = JSONObject(r.body!!.string())
                val url = j.optString("url", "vitrola.apk")
                val full = if (url.startsWith("https://")) url else BASE + url
                Info(j.optLong("versionCode"), j.optString("versionName"), j.optString("notes"), full)
                    .takeIf { it.code > currentCode(ctx) && full.startsWith(BASE) }
            }
        }.getOrNull().also { available.value = it }
    }

    /** O Android exige que a pessoa permita, uma vez, que a Vitrola instale atualizações. */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Baixa e entrega ao instalador do Android. Lança exceção com mensagem em português se algo falhar. */
    suspend fun install(ctx: Context, info: Info) = withContext(Dispatchers.IO) {
        val file = File(ctx.cacheDir, "vitrola-update.apk")
        try {
            progress.value = 0f
            val req = Request.Builder().url(info.url).build()
            Library.cloud.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IllegalStateException("não consegui baixar a atualização (${r.code})")
                val body = r.body!!
                val total = body.contentLength()
                file.outputStream().use { out ->
                    body.byteStream().use { inp ->
                        val buf = ByteArray(64 * 1024); var done = 0L
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) progress.value = done.toFloat() / total
                        }
                    }
                }
            }
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName)
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                s.openWrite("vitrola.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags)
                s.commit(pending.intentSender)
            }
        } finally {
            progress.value = null
            file.delete()
        }
    }
}

/** Resposta do instalador: pede confirmação quando o Android exige, ou avisa se falhou. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Library.messages.tryEmit("A atualização não foi instalada. $msg".trim())
            }
        }
    }
}
