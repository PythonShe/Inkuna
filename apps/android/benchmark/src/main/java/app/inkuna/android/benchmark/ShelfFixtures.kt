package app.inkuna.android.benchmark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * A synthetic shelf large enough to scroll: [COUNT] small EPUB 3 books with
 * distinct content (the core dedupes by hash), a mix of Latin and CJK titles,
 * and real cover images on three in four so the grid exercises both bitmap
 * decode and the placeholder cover. Seeded per index, so every run builds
 * byte-identical books.
 */
object ShelfFixtures {
    const val COUNT = 72
    const val TITLE_PREFIX = "Shelf Book"

    private val CJK_SUFFIXES = listOf("夜の灯", "月下读书", "静かな港", "山中岁月", "白い庭")
    private val WORDS = (
        "the lamp burned low and moon took over work of lighting page while " +
            "harbor kept its quiet counsel through long winter evenings reader " +
            "turned slowly toward window where snow had begun again"
        ).split(' ')
    private const val CJK_TEXT = "夜は静かに更けて月の光が窗边的书页上缓缓移动读者翻过一页又一页"

    fun write(dir: File) {
        for (index in 1..COUNT) {
            File(dir, "shelf-%02d.epub".format(index)).writeBytes(book(index))
        }
    }

    private fun title(index: Int): String {
        val base = "%s %02d".format(TITLE_PREFIX, index)
        return if (index % 2 == 0) "$base ${CJK_SUFFIXES[index % CJK_SUFFIXES.size]}" else base
    }

    private fun book(index: Int): ByteArray {
        val random = Random(index)
        val title = title(index)
        val hasCover = index % 4 != 0
        val chapters = (1..3).map { chapter(index, it, random) }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            // OCF: `mimetype` first and stored, or readers reject the file.
            val mimetype = "application/epub+zip".toByteArray()
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mimetype.size.toLong()
                    crc = CRC32().apply { update(mimetype) }.value
                }
            )
            zip.write(mimetype)
            zip.closeEntry()
            zip.text("META-INF/container.xml", CONTAINER)
            zip.text("OEBPS/content.opf", opf(index, title, hasCover, chapters.size))
            zip.text("OEBPS/nav.xhtml", nav(chapters.size))
            chapters.forEachIndexed { i, body -> zip.text("OEBPS/ch${i + 1}.xhtml", body) }
            if (hasCover) {
                zip.putNextEntry(ZipEntry("OEBPS/cover.png"))
                zip.write(cover(index, title))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun chapter(book: Int, number: Int, random: Random): String {
        val paragraphs = (1..30).joinToString("\n") {
            val text = if (book % 2 == 0) {
                (1..6).joinToString("") { CJK_TEXT.substring(random.nextInt(8)) }
            } else {
                (1..60).joinToString(" ") { WORDS[random.nextInt(WORDS.size)] }
            }
            "<p>$text</p>"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter $number</title></head>
<body><h1>Chapter $number</h1>
$paragraphs
</body></html>"""
    }

    private fun opf(index: Int, title: String, hasCover: Boolean, chapters: Int): String {
        val items = (1..chapters).joinToString("\n") {
            """<item id="ch$it" href="ch$it.xhtml" media-type="application/xhtml+xml"/>"""
        }
        val spine = (1..chapters).joinToString("\n") { """<itemref idref="ch$it"/>""" }
        val cover = if (hasCover) {
            """<item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>"""
        } else ""
        val language = if (index % 2 == 0) "zh" else "en"
        return """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="id">urn:inkuna:bench:shelf:$index</dc:identifier>
<dc:title>$title</dc:title>
<dc:creator>Author ${('A' + index % 26)}. Bench</dc:creator>
<dc:language>$language</dc:language>
<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
$items
$cover
</manifest>
<spine>
$spine
</spine>
</package>"""
    }

    private fun nav(chapters: Int): String {
        val entries = (1..chapters).joinToString("\n") {
            """<li><a href="ch$it.xhtml">Chapter $it</a></li>"""
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>Contents</title></head>
<body><nav epub:type="toc"><ol>
$entries
</ol></nav></body></html>"""
    }

    private fun cover(index: Int, title: String): ByteArray {
        val bitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.HSVToColor(floatArrayOf((index * 47f) % 360f, 0.45f, 0.55f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
        }
        canvas.drawText(title, 24f, 120f, paint)
        canvas.drawCircle(200f, 380f, 90f + index % 5 * 10f, paint.apply { alpha = 90 })
        return ByteArrayOutputStream().also {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            bitmap.recycle()
        }.toByteArray()
    }

    private fun ZipOutputStream.text(name: String, body: String) {
        putNextEntry(ZipEntry(name))
        write(body.toByteArray())
        closeEntry()
    }

    private const val CONTAINER = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""
}
