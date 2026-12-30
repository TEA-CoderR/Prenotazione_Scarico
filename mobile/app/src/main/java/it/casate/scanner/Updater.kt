package it.casate.scanner

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer app published by the CI (version.json next to the APK in the release "scanner-latest"). */
/**
 * minCode = the oldest version that may still be used (minVersionCode in version.json, 2026-12-26): a release published
 * as «强制更新» (forced) sets it to its own number, the normal ones after it keep it. Older scanners must update first.
 */
data class AppUpdate(val versionCode: Long, val versionName: String, val sha256: String, val size: Long, val notes: String,
                     val minCode: Long = 0) {
    companion object {
        fun parse(o: JSONObject): AppUpdate? {
            val code = o.optLong("versionCode", 0)
            if (code <= 0) return null
            return AppUpdate(code, o.optString("versionName", "1.0.$code"), o.optString("sha256").lowercase(),
                o.optLong("size", 0), o.optString("notes"), o.optLong("minVersionCode", 0))
        }

        /** Newer than what is installed? */
        fun isNewer(u: AppUpdate?, installed: Long) = u != null && u.versionCode > installed

        /** This scanner is older than the oldest allowed version (and there is something newer to install). */
        fun mustUpdate(u: AppUpdate?, installed: Long) = u != null && u.minCode > installed && u.versionCode > installed
    }
}

/**
 * The app updates itself like the desktop program: asks the platform for the latest version, downloads the
 * APK, checks its sha256 and installs it with the system installer (same signature → data and pairing stay).
 * The first time Android asks once to allow "install unknown apps" for this app; after that, on Android 12+,
 * updates install without questions.
 */
object Updater {
    const val ACTION = "it.casate.scanner.INSTALL_RESULT"
    const val EXTRA_AUTO = "auto"
    const val GITHUB = "https://github.com/TEA-CoderR/Prenotazione_Scarico/releases/download/scanner-latest/"

    @Suppress("DEPRECATION")
    fun installed(ctx: Context): Long {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
    }

    @Suppress("DEPRECATION")
    fun installedName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    private fun get(url: String, timeout: Int = 15_000): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        return c
    }

    /** Latest version: from the platform (<site>/app/version), else straight from GitHub. null = none / offline. */
    fun latest(baseUrl: String): AppUpdate? {
        for (u in listOf("$baseUrl/app/version", GITHUB + "version.json")) {
            val r = runCatching {
                val c = get(u)
                try {
                    if (c.responseCode != 200) null
                    else AppUpdate.parse(JSONObject(c.inputStream.bufferedReader().use { it.readText() }))
                } finally { c.disconnect() }
            }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    /** Downloads the APK into the app's cache and checks it; progress 0–100. */
    fun download(ctx: Context, baseUrl: String, u: AppUpdate, progress: (Int) -> Unit): File {
        val out = File(ctx.cacheDir, "update-${u.versionCode}.apk")
        ctx.cacheDir.listFiles()?.filter { it.name.startsWith("update-") && it != out }?.forEach { it.delete() }
        if (out.exists() && u.sha256.isNotEmpty() && sha256(out) == u.sha256) return out
        var last: Exception? = null
        for (url in listOf("$baseUrl/app", GITHUB + "casate-scanner.apk")) {
            try {
                val c = get(url)
                try {
                    if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
                    val total = c.contentLengthLong.takeIf { it > 0 } ?: u.size
                    val md = MessageDigest.getInstance("SHA-256")
                    c.inputStream.use { inp ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var shown = -1
                            while (true) {
                                val k = inp.read(buf)
                                if (k < 0) break
                                o.write(buf, 0, k)
                                md.update(buf, 0, k)
                                done += k
                                val pc = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
                                if (pc != shown) { shown = pc; progress(pc) }
                            }
                        }
                    }
                    val got = md.digest().joinToString("") { "%02x".format(it) }
                    if (u.sha256.isNotEmpty() && got != u.sha256) {
                        out.delete()
                        throw IllegalStateException("File scaricato non valido (controllo non superato)")
                    }
                    return out
                } finally { c.disconnect() }
            } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("Download non riuscito")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val k = i.read(b); if (k < 0) break; md.update(b, 0, k) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Android must allow this app to install apps (asked once, in the system settings). */
    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Can the night update install by itself on this scanner? Sent to the platform with every call (X-Auto-Update)
     * so the office sees which scanners still need a tap. ok = yes (tap = older versions: they asked once after a
     * manual install, fixed 2026-12-26); perm = «install unknown apps» not allowed yet; old = Android < 12 always
     * asks; nojob = the night job is not scheduled.
     */
    fun autoState(ctx: Context): String = when {
        Build.VERSION.SDK_INT < 31 -> "old"
        !canInstall(ctx) -> "perm"
        ctx.getSystemService(JobScheduler::class.java)?.getPendingJob(AutoUpdate.JOB_ID) == null -> "nojob"
        else -> "ok"
    }

    /** Hands the APK to the system installer; the result arrives in [InstallReceiver]. auto = the night update (nobody to ask). */
    fun install(ctx: Context, apk: File, auto: Boolean = false) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("casate-scanner.apk", 0, apk.length()).use { o ->
                apk.inputStream().use { it.copyTo(o) }
                s.fsync(o)
            }
            val intent = Intent(ctx, InstallReceiver::class.java).setAction(ACTION).putExtra(EXTRA_AUTO, auto)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }
}

/** What the system installer says: ask the user when needed, show a clear message when it fails. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // night update: nobody is there to confirm → the morning banner «Aggiorna» does it with one tap
                if (intent.getBooleanExtra(Updater.EXTRA_AUTO, false)) {
                    Api(ctx).let { a -> a.nightUpdate = AutoUpdate.record("tap", a.nightPending, System.currentTimeMillis()) }
                    return
                }
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Toast.makeText(ctx, "App aggiornata", Toast.LENGTH_SHORT).show()
            else -> {
                if (intent.getBooleanExtra(Updater.EXTRA_AUTO, false)) {
                    Api(ctx).let { a -> a.nightUpdate = AutoUpdate.record("failed", a.nightPending, System.currentTimeMillis()) }
                    return
                }
                val msg = when (st) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "Aggiornamento annullato"
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "Aggiornamento non installato: firma diversa. Disinstalla l'app e installala da <sito>/app (poi ricollega lo scanner)."
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "Spazio insufficiente per l'aggiornamento"
                    else -> "Aggiornamento non riuscito: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "errore")
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
}

/**
 * 2026-12-26: it never installed by itself because the app did not declare UPDATE_PACKAGES_WITHOUT_USER_ACTION —
 * without it Android ignores USER_ACTION_NOT_REQUIRED and always asks. With it, an app updating itself needs no
 * tap (being the "installer of record" is not needed for a self-update).
 * Night update (2026-12-12, user: «the scanners used to update by themselves at night»): about every hour Android
 * runs [AutoUpdateJob]; when it is night, the screen is off (nobody is using the scanner) and there is a newer
 * version, it downloads it, checks it and installs it without questions. The list is saved at every change, so
 * nothing is lost. If Android would ask (first update after a manual install, Android < 12, permission missing)
 * it does nothing: the «Aggiorna» banner stays for the morning, and after that one tap the next ones are automatic.
 */
object AutoUpdate {
    const val JOB_ID = 7301
    private const val HOUR = 3600_000L

    /** 21:00–06:00: the stores are closed. */
    fun quietHour(hour: Int) = hour >= 21 || hour < 6

    /** Can this update be installed now with nobody there? A forced update does not wait for the night. */
    fun canRunNow(night: Boolean, forced: Boolean, screenOn: Boolean, paired: Boolean, mayInstall: Boolean) =
        (night || forced) && !screenOn && paired && mayInstall

    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, AutoUpdateJob::class.java))
            .setPeriodic(HOUR, 20 * 60_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build()
        runCatching { js.schedule(job) }
    }

    /** "<result>;<version>;<unix seconds>": what one try did, kept on the scanner and sent to the platform. */
    fun record(result: String, version: Long, atMillis: Long) = "$result;$version;${atMillis / 1000}"

    /**
     * One try (on a background thread). Every try at night (or for a forced update, or right after an install)
     * leaves its result and tells the platform (2026-12-30, user: «check that the automatic update works»), so the
     * office sees per scanner: installed / installing / screen on / offline / up to date / failed…
     */
    fun run(ctx: Context) {
        val api = Api(ctx)
        if (!api.paired) return
        val now = System.currentTimeMillis()
        val mine = Updater.installed(ctx)
        val night = quietHour(java.time.LocalTime.now().hour)
        fun done(result: String, version: Long, report: Boolean = night) {
            api.nightUpdate = record(result, version, now)
            if (report) runCatching { api.reportNight() }
        }
        // the last try handed an APK to the installer: did it get installed?
        val pending = api.nightPending
        if (pending > 0) {
            api.nightPending = 0
            if (mine >= pending) return done("installed", pending, report = true)
            // not installed: InstallReceiver already wrote why (failed / tap); else it never answered
            if (!api.nightUpdate.startsWith("failed;") && !api.nightUpdate.startsWith("tap;")) done("failed", pending, report = true)
        }
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return
        if (Build.VERSION.SDK_INT < 31) return done("old", 0)
        if (!Updater.canInstall(ctx)) return done("perm", 0)
        val u = Updater.latest(api.baseUrl) ?: return done("offline", 0)
        if (!AppUpdate.isNewer(u, mine)) return done("uptodate", u.versionCode)
        api.forcedMin = u.minCode
        val forced = AppUpdate.mustUpdate(u, mine)
        if (!night && !forced) return                  // by day: wait for the night (nothing to report)
        if (pm.isInteractive) return done("screen", u.versionCode, report = true)
        val f = runCatching { Updater.download(ctx, api.baseUrl, u) {} }.getOrNull()
            ?: return done("download", u.versionCode, report = true)
        if (pm.isInteractive) return done("screen", u.versionCode, report = true)   // somebody picked it up meanwhile
        api.nightPending = u.versionCode
        done("installing", u.versionCode, report = true)
        Updater.install(ctx, f, auto = true)
    }
}

class AutoUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            runCatching { AutoUpdate.run(applicationContext) }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
