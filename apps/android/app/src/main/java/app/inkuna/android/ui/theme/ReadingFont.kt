package app.inkuna.android.ui.theme

import android.content.Context
import android.graphics.Typeface
import androidx.annotation.StringRes
import app.inkuna.android.R

/**
 * The reader's font roster (the Font list in the Customize panel).
 *
 * Stored by the core as an opaque id. [Publisher] keeps the book's own
 * embedded faces; the `system-*` ids select the platform faces registered
 * with the engine at startup; the `noto-*` ids pin the bundled Latin
 * variable cuts in `assets/fonts/`. CJK glyphs always fall through to the
 * bundled CJK Notos, which is a product requirement, never an omission.
 */
enum class ReadingFont(val id: String, @param:StringRes val nameRes: Int) {
    /**
     * The publication's own faces: the engine honors the book's
     * `@font-face` rules and falls back to Noto Serif.
     */
    Publisher("publisher", R.string.reader_font_publisher),
    SystemSerif("system-serif", R.string.reader_font_system_serif),
    SystemSans("system-sans", R.string.reader_font_system_sans),
    NotoSerif("noto-serif", R.string.reader_font_noto_serif),
    NotoSans("noto-sans", R.string.reader_font_noto_sans),
    ;

    companion object {
        /** The fresh-install face — mirrors the core DB default. */
        val DEFAULT = Publisher

        /**
         * Known ids map to themselves; anything else folds to [NotoSerif],
         * exactly as the engine folds unknown ids, so the shell's readout
         * and the laid-out page can never disagree.
         */
        fun normalize(stored: String): ReadingFont {
            val id = stored.trim().lowercase()
            return entries.firstOrNull { it.id == id } ?: NotoSerif
        }

        fun from(id: String): ReadingFont = normalize(id)
    }
}

/**
 * The face the "Aa" specimens and the Font menu items render in. UI-only:
 * the reading surface gets its faces from the engine's registry.
 * [ReadingFont.Publisher] renders in [publisher] (the real embedded face
 * the reader samples from the live session) and stands in with the serif
 * reading face while none is known. Deliberately not part of the app-wide
 * UI faces: a bundled Latin face in that fallback chain would break CJK UI
 * text.
 */
fun ReadingFont.typeface(context: Context, publisher: Typeface? = null): Typeface = when (this) {
    ReadingFont.Publisher -> publisher ?: Typeface.SERIF
    ReadingFont.SystemSerif -> Typeface.SERIF
    ReadingFont.SystemSans -> Typeface.SANS_SERIF
    ReadingFont.NotoSerif -> BundledFaces.serif(context)
    ReadingFont.NotoSans -> BundledFaces.sans(context)
}

/** The bundled Latin cuts, decoded once per process. */
private object BundledFaces {
    @Volatile private var serifFace: Typeface? = null
    @Volatile private var sansFace: Typeface? = null

    fun serif(context: Context): Typeface =
        serifFace ?: Typeface.createFromAsset(context.assets, "fonts/NotoSerif.ttf").also { serifFace = it }

    fun sans(context: Context): Typeface =
        sansFace ?: Typeface.createFromAsset(context.assets, "fonts/NotoSans.ttf").also { sansFace = it }
}
