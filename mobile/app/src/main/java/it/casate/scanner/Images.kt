package it.casate.scanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Product photos from the company's image server (the same as the purchasing program:
 * https://img.casaete.top/prodotti/<ean>/01.webp, template sent with the catalog). Downloaded in the
 * background, kept on the device (so they show offline afterwards), decoded at the size shown.
 * A photo the server does not have is not asked again for a day.
 * When the main photo is missing (404) the backup photo is used (https://img.casaete.top/scheda/<ean>/01.webp,
 * may be blurry; template sent with the catalog, "" = off). While a backup photo is shown the main address is
 * asked again once a day, so the main photo replaces it as soon as it is uploaded.
 */
class Images(ctx: Context) {
    var template = DEFAULT
    var backup: String = DEFAULT_BACKUP
    private val dir = File(ctx.cacheDir, "img").apply { mkdirs() }
    private val mem = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val loading = HashSet<String>()
    private val waiting = HashMap<String, MutableList<() -> Unit>>()

    /** Ways the server may name the folder: as in the catalog, then with leading zeros to 13 digits. */
    fun candidates(ean: String): List<String> {
        val e = ean.filter { it.isDigit() }.trimStart('0')
        if (e.length < 6) return emptyList()
        return listOf(e, e.padStart(13, '0')).distinct()
    }

    private fun file(e: String) = File(dir, "$e.img")
    private fun miss(e: String) = File(dir, "$e.none")
    private fun backupFile(e: String) = File(dir, "$e.b.img")
    /** When the main address was last asked for a product showing its backup photo. */
    private fun checked(e: String) = File(dir, "$e.bchk")
    private fun fresh(f: File) = f.exists() && System.currentTimeMillis() - f.lastModified() < DAY

    /** Downloads the first candidate found into `dst`: "ok", "missing" (all 404) or "error". */
    private fun download(tmpl: String, e: String, dst: File): String {
        var notFound = true
        for (c in candidates(e)) {
            val conn = (URL(tmpl.replace("{ean}", c)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 15000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CasaTeScanner")
                setRequestProperty("Accept", "image/webp,image/*")
            }
            try {
                val code = conn.responseCode
                if (code == 200) {
                    val tmp = File(dir, "$e.tmp")
                    conn.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                    dst.delete()
                    tmp.renameTo(dst)
                    return "ok"
                }
                if (code != 404) notFound = false
            } finally {
                conn.disconnect()
            }
        }
        return if (notFound) "missing" else "error"
    }

    /** The photo file to show (main first, else backup), downloading it if needed; null = none. */
    private fun fetch(e: String): File? {
        val f = file(e)
        if (f.exists()) return f
        val useBackup = backup.contains("{ean}")
        val b = backupFile(e)
        if (useBackup && b.exists() && fresh(checked(e))) return b
        val m = miss(e)
        if (fresh(m)) return null
        val res = runCatching { download(template, e, f) }.getOrDefault("error")
        if (res == "ok") {
            b.delete(); checked(e).delete(); m.delete()
            return f
        }
        if (!useBackup) {
            if (res == "missing") runCatching { m.writeText("") }
            return null
        }
        if (b.exists()) {
            if (res == "missing") runCatching { checked(e).writeText("") }   // main still missing: ask again tomorrow
            return b
        }
        if (res != "missing") return null                                     // server refused / offline: try again later
        return when (runCatching { download(backup, e, b) }.getOrDefault("error")) {
            "ok" -> { runCatching { checked(e).writeText("") }; b }
            "missing" -> { runCatching { m.writeText("") }; null }
            else -> null
        }
    }

    /** Shows the photo in `view` (sized `px` pixels); `done(true)` when there is one. */
    fun into(view: ImageView, ean: String, px: Int, done: (Boolean) -> Unit) {
        val e = candidates(ean).firstOrNull() ?: return done(false)
        val key = "$e@$px"
        view.tag = key
        mem.get(key)?.let { view.setImageBitmap(it); return done(true) }
        val show = {
            if (view.tag == key) {
                val b = mem.get(key)
                if (b != null) { view.setImageBitmap(b); done(true) } else done(false)
            }
        }
        synchronized(loading) {
            waiting.getOrPut(key) { ArrayList() }.add(show)
            if (!loading.add(key)) return
        }
        pool.execute {
            val bmp = runCatching { load(e, px) }.getOrNull()
            if (bmp != null) mem.put(key, bmp)
            main.post {
                val list = synchronized(loading) { loading.remove(key); waiting.remove(key).orEmpty() }
                for (f in list) f()
            }
        }
    }

    private fun load(e: String, px: Int): Bitmap? {
        val f = fetch(e) ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    companion object {
        const val DEFAULT = "https://img.casaete.top/prodotti/{ean}/01.webp"
        const val DEFAULT_BACKUP = "https://img.casaete.top/scheda/{ean}/01.webp"
        private const val DAY = 24 * 3600_000L
    }
}
