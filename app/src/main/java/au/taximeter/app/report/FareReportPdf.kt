package au.taximeter.app.report

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import au.taximeter.fare.report.FareReport
import au.taximeter.fare.report.ReportBlock
import au.taximeter.fare.route.Leg
import au.taximeter.fare.route.TripRoute
import java.io.File
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Draws a [FareReport] as an A4 PDF (KAN-37), with a sketch of the route and the receipt photo. */
object FareReportPdf {
    private const val PAGE_W = 595 // A4 in points
    private const val PAGE_H = 842
    private const val MARGIN = 48f
    private const val CONTENT_W = PAGE_W - 2 * MARGIN
    private const val SKETCH_H = 260f

    private const val PURPLE = 0xFF6A1B9A.toInt()
    private const val ORANGE = 0xFFEF6C00.toInt()
    private const val GREY = 0xFF757575.toInt()
    private const val LIGHT_GREY = 0xFFBDBDBD.toInt()
    private const val RED = 0xFFC62828.toInt()
    private const val GREEN = 0xFF2E7D32.toInt()

    private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f; typeface = Typeface.DEFAULT_BOLD; color = PURPLE }
    private val heading = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; color = PURPLE }
    private val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f; color = Color.BLACK }
    private val bold = TextPaint(body).apply { typeface = Typeface.DEFAULT_BOLD }
    private val alert = TextPaint(bold).apply { color = RED; textSize = 12f }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f; color = GREY }

    /** Writes [report] to [out]. [photo] is the receipt photo file, if any. */
    fun write(report: FareReport, route: TripRoute?, photo: File?, out: File) {
        val doc = PdfDocument()
        val writer = PageWriter(doc)
        try {
            for (block in report.blocks) {
                when (block) {
                    is ReportBlock.Title -> writer.text(block.text, title, spaceBefore = 0f, spaceAfter = 6f)
                    is ReportBlock.Heading -> writer.text(block.text, heading, spaceBefore = 14f, spaceAfter = 4f, keepWithNext = 40f)
                    is ReportBlock.Paragraph -> writer.text(block.text, if (block.emphasis) alert else body, spaceBefore = 2f, spaceAfter = 4f)
                    is ReportBlock.Bullet -> writer.text("•  " + block.text, body, indent = 8f, spaceAfter = 2f)
                    is ReportBlock.Row -> writer.row(block.label, block.value, if (block.bold) bold else body)
                    ReportBlock.RouteSketch -> if (route != null) writer.sketch(route)
                    ReportBlock.ReceiptPhoto -> if (photo != null && photo.exists()) writer.photo(photo)
                }
            }
            writer.finish()
            out.parentFile?.mkdirs()
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private class PageWriter(private val doc: PdfDocument) {
        private var number = 0
        private var page: PdfDocument.Page? = null
        private var y = MARGIN
        private val bottom = PAGE_H - MARGIN - 16f

        private val canvas: Canvas get() = (page ?: newPage()).canvas

        private fun newPage(): PdfDocument.Page {
            page?.let { finishPage(it) }
            number++
            val p = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, number).create())
            page = p
            y = MARGIN
            return p
        }

        private fun finishPage(p: PdfDocument.Page) {
            p.canvas.drawText("Taxi fare report · page $number", MARGIN, PAGE_H - MARGIN + 8f, small)
            doc.finishPage(p)
        }

        fun finish() {
            page?.let { finishPage(it) }
            page = null
        }

        private fun ensure(height: Float) {
            if (page == null || y + height > bottom) newPage()
        }

        private fun layout(text: String, paint: TextPaint, width: Float): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(1.5f, 1f)
                .build()

        fun text(text: String, paint: TextPaint, spaceBefore: Float = 0f, spaceAfter: Float = 0f, indent: Float = 0f, keepWithNext: Float = 0f) {
            val l = layout(text, paint, CONTENT_W - indent)
            ensure(spaceBefore + l.height + keepWithNext)
            y += spaceBefore
            canvas.save()
            canvas.translate(MARGIN + indent, y)
            l.draw(canvas)
            canvas.restore()
            y += l.height + spaceAfter
        }

        fun row(label: String, value: String, paint: TextPaint) {
            val labelW = CONTENT_W * 0.42f
            val l = layout(label, paint, labelW - 8f)
            val v = layout(value, paint, CONTENT_W - labelW)
            val h = max(l.height, v.height).toFloat()
            ensure(h + 3f)
            canvas.save()
            canvas.translate(MARGIN, y)
            l.draw(canvas)
            canvas.translate(labelW, 0f)
            v.draw(canvas)
            canvas.restore()
            y += h + 3f
        }

        /** The route drawn to fit a box: purple by distance, orange as waiting, pins where waiting began. */
        fun sketch(route: TripRoute) {
            ensure(SKETCH_H + 24f)
            val box = RectF(MARGIN, y, MARGIN + CONTENT_W, y + SKETCH_H)
            val c = canvas
            c.drawRect(box, Paint().apply { color = 0xFFF5F5F5.toInt() })
            val pts = route.points
            val minLat = pts.minOf { it.lat }
            val maxLat = pts.maxOf { it.lat }
            val minLon = pts.minOf { it.lon }
            val maxLon = pts.maxOf { it.lon }
            val kx = cos(Math.toRadians((minLat + maxLat) / 2)) // shrink longitude to keep the shape
            val spanX = max((maxLon - minLon) * kx, 1e-6)
            val spanY = max(maxLat - minLat, 1e-6)
            val pad = 20f
            val scale = min((box.width() - 2 * pad) / spanX, (box.height() - 2 * pad) / spanY).toFloat()
            val offX = box.left + (box.width() - (spanX * scale).toFloat()) / 2
            val offY = box.top + (box.height() - (spanY * scale).toFloat()) / 2
            fun x(lon: Double) = offX + ((lon - minLon) * kx * scale).toFloat()
            fun yOf(lat: Double) = offY + ((maxLat - lat) * scale).toFloat()

            route.stretches().forEach { s ->
                val path = Path()
                s.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.lon), yOf(p.lat)) else path.lineTo(x(p.lon), yOf(p.lat)) }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    color = when (s.leg) {
                        Leg.DISTANCE -> PURPLE
                        Leg.WAITING -> ORANGE
                        Leg.GAP -> GREY
                        Leg.START -> LIGHT_GREY
                    }
                    if (s.leg == Leg.GAP || s.leg == Leg.START) pathEffect = DashPathEffect(floatArrayOf(6f, 4f), 0f)
                }
                c.drawPath(path, paint)
            }
            val dot = Paint(Paint.ANTI_ALIAS_FLAG)
            route.waitingPeriods().forEach { p ->
                dot.color = ORANGE
                c.drawCircle(x(p.at.lon), yOf(p.at.lat), 5f, dot)
            }
            route.start?.let { dot.color = GREEN; c.drawCircle(x(it.lon), yOf(it.lat), 6f, dot) }
            route.end?.let { dot.color = RED; c.drawCircle(x(it.lon), yOf(it.lat), 6f, dot) }
            y += SKETCH_H + 4f
            text(
                "Green: pick-up. Red: drop-off. Purple: distance rate. Orange line and dots: waiting time charged. " +
                    "Dashed grey: GPS lost (tunnel) or meter paused. North is up.",
                small,
                spaceAfter = 4f,
            )
        }

        /** The receipt photo on its own page, as large as fits. */
        fun photo(file: File) {
            val bitmap = loadPhoto(file, 1600) ?: return
            newPage()
            text("Photo of the driver's receipt", heading, spaceAfter = 8f)
            val maxW = CONTENT_W
            val maxH = bottom - y
            val s = min(maxW / bitmap.width, maxH / bitmap.height)
            val w = bitmap.width * s
            val h = bitmap.height * s
            canvas.drawBitmap(bitmap, null, RectF(MARGIN, y, MARGIN + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            y += h
            bitmap.recycle()
        }
    }

    /** Loads [file] at about [maxSize] pixels, turned upright. */
    private fun loadPhoto(file: File, maxSize: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSize) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@runCatching null
        val degrees = when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }.getOrNull()
}
