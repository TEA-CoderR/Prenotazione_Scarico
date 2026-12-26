package it.casate.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Reads the delivery note on the scanner (2026-12-20, user: «BOLLA 必须扫描一遍，要能识别出清晰的文字，不合格就必须重拍»).
 * Google ML Kit text recognition, the model inside the app (works without the Internet and without Google Play).
 * The rules (enough lines, the DDT number, the supplier) are in Dock.read; here only the recognition and the look of
 * the photo (brightness, glare, sharpness) that explain a photo that cannot be read. Call off the main thread.
 */
object Ocr {
    private val client by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    data class Result(val lines: List<OcrLine>, val width: Int, val height: Int, val look: PhotoLook)

    /** The lines read on a JPEG; a note photographed sideways is tried turned too (the better reading wins). */
    fun read(jpeg: ByteArray): Result {
        val b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return Result(emptyList(), 0, 0, PhotoLook(0.0, 0.0, 0.0))
        val look = look(b)
        var best = lines(b, 0)
        if (best.count { Dock.isWordLine(it.text) } < Dock.MIN_LINES) {
            for (deg in listOf(90, 270)) {
                val t = runCatching { lines(b, deg) }.getOrDefault(emptyList())
                if (t.count { Dock.isWordLine(it.text) } > best.count { Dock.isWordLine(it.text) }) best = t
            }
        }
        return Result(best, b.width, b.height, look)
    }

    private fun lines(b: Bitmap, deg: Int): List<OcrLine> {
        val t = Tasks.await(client.process(InputImage.fromBitmap(b, deg)), 30, TimeUnit.SECONDS)
        return t.textBlocks.flatMap { it.lines }.map { l ->
            val r = l.boundingBox
            OcrLine(l.text, r?.left ?: 0, r?.top ?: 0, r?.right ?: 0, r?.bottom ?: 0)
        }.sortedWith(compareBy({ it.top / 20 }, { it.left }))
    }

    /** Brightness, glare and sharpness on a small grey copy (about 480 px wide). */
    fun look(src: Bitmap): PhotoLook {
        val w = 480.coerceAtMost(src.width)
        val h = (src.height.toLong() * w / src.width).toInt().coerceAtLeast(1)
        val s = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        val g = IntArray(px.size) { val c = px[it]; (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 }
        val mean = g.average()
        val glare = g.count { it >= 250 }.toDouble() / g.size
        var sum = 0.0; var sq = 0.0; var n = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val lap = (g[i - 1] + g[i + 1] + g[i - w] + g[i + w] - 4 * g[i]).toDouble()
            sum += lap; sq += lap * lap; n++
        }
        val m = if (n > 0) sum / n else 0.0
        return PhotoLook(mean, glare, if (n > 0) sq / n - m * m else 0.0)
    }

    /**
     * TEST app only (screenshots on the emulator, no camera): a delivery note drawn like a photo, sharp or blurred,
     * read by the real recognition above.
     */
    fun testNote(sharp: Boolean): ByteArray {
        val w = 1200; val h = 1600
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(96, 100, 108))
        c.save(); c.rotate(-1.5f, w / 2f, h / 2f)
        c.drawRect(90f, 80f, w - 90f, h - 80f, Paint().apply { color = Color.rgb(246, 243, 236) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 30, 30); typeface = Typeface.MONOSPACE; textSize = 34f }
        val bold = Paint(p).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textSize = 46f }
        var y = 180f
        fun line(s: String, paint: Paint = p, gap: Float = 54f) { c.drawText(s, 140f, y, paint); y += gap }
        line("COLZANI S.P.A.", bold, 60f)
        line("Via Industria 12 - 20030 Seveso (MB)")
        line("P.IVA 01234567890", gap = 80f)
        line("DOCUMENTO DI TRASPORTO", bold, 60f)
        line("N. 4471 del 19/12/2026", gap = 80f)
        line("Destinatario: CASA TE BMS San Filippo")
        line("Causale: VENDITA  Colli 44  Bancali 2", gap = 80f)
        line("ART.   DESCRIZIONE              Q.TA")
        line("18234  STENDINO ALLUMINIO 18M     12")
        line("18240  ASSE DA STIRO PRO           8")
        line("18311  CESTO BIANCHERIA           10")
        line("18322  SCOPA CON PALETTA          14", gap = 100f)
        line("Firma vettore ____________________")
        c.restore()
        val out = if (sharp) b else Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(b, w / 14, h / 14, true), w, h, true)
        val o = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 82, o)
        return o.toByteArray()
    }
}
