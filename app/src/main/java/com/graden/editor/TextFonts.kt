package com.graden.editor

import android.content.res.AssetManager
import android.graphics.Typeface

/**
 * The fonts texts can use, built into the app (assets/fonts, all under the SIL Open Font License or Apache 2.0 —
 * licences in assets/fonts/licenses). Most are variable fonts, so any weight comes from the one file. Letters a font
 * hasn't got (Devanagari in a Latin font, say) are drawn from the phone's own fonts.
 */
object TextFonts {
    /** [file]: regular (or variable) file; [bold]: a separate bold file for static fonts; [variable]: has a weight axis. */
    class Font(val id: String, val name: String, val group: String, val file: String, val bold: String? = null, val variable: Boolean = false, val path: String? = null)

    private val BUILT_IN = listOf(
        Font("inter", "Inter", "Sans", "Inter.ttf", variable = true),
        Font("poppins", "Poppins", "Sans", "Poppins-Regular.ttf", "Poppins-Bold.ttf"),
        Font("montserrat", "Montserrat", "Sans", "Montserrat.ttf", variable = true),
        Font("rubik", "Rubik", "Sans", "Rubik.ttf", variable = true),
        Font("spacegrotesk", "Space Grotesk", "Sans", "SpaceGrotesk.ttf", variable = true),
        Font("bricolage", "Bricolage", "Sans", "BricolageGrotesque.ttf", variable = true),
        Font("syne", "Syne", "Sans", "Syne.ttf", variable = true),
        Font("oswald", "Oswald", "Display", "Oswald.ttf", variable = true),
        Font("bebas", "Bebas Neue", "Display", "BebasNeue-Regular.ttf"),
        Font("anton", "Anton", "Display", "Anton-Regular.ttf"),
        Font("archivoblack", "Archivo Black", "Display", "ArchivoBlack-Regular.ttf"),
        Font("bangers", "Bangers", "Display", "Bangers-Regular.ttf"),
        Font("righteous", "Righteous", "Display", "Righteous-Regular.ttf"),
        Font("playfair", "Playfair Display", "Serif", "PlayfairDisplay.ttf", variable = true),
        Font("lora", "Lora", "Serif", "Lora.ttf", variable = true),
        Font("dmserif", "DM Serif", "Serif", "DMSerifDisplay-Regular.ttf"),
        Font("dancing", "Dancing Script", "Script", "DancingScript.ttf", variable = true),
        Font("pacifico", "Pacifico", "Script", "Pacifico-Regular.ttf"),
        Font("lobster", "Lobster", "Script", "Lobster-Regular.ttf"),
        Font("caveat", "Caveat", "Hand", "Caveat.ttf", variable = true),
        Font("marker", "Permanent Marker", "Hand", "PermanentMarker-Regular.ttf"),
        Font("notodeva", "Noto Sans हिन्दी", "हिन्दी", "NotoSansDevanagari.ttf", variable = true),
        Font("baloo", "Baloo 2", "हिन्दी", "Baloo2.ttf", variable = true),
        Font("teko", "Teko", "हिन्दी", "Teko.ttf", variable = true),
        Font("kalam", "Kalam", "हिन्दी", "Kalam-Regular.ttf", "Kalam-Bold.ttf"),
        Font("notobeng", "Noto Sans বাংলা", "বাংলা", "NotoSansBengali.ttf", variable = true),
        Font("hindsiliguri", "Hind Siliguri", "বাংলা", "HindSiliguri-Regular.ttf", "HindSiliguri-Bold.ttf"),
        Font("galada", "Galada", "বাংলা", "Galada-Regular.ttf"),
    )
    /** Where fonts the user added are kept (set once at start); each is a .ttf or .otf file there. */
    @Volatile var userDir: java.io.File? = null
    @Volatile private var user: List<Font> = emptyList()
    @Volatile private var loaded = false

    /** Reads the user's fonts again (after one is added or removed). */
    fun reload() {
        loaded = true
        user = userDir?.listFiles { f -> f.extension.lowercase() in setOf("ttf", "otf") }?.sortedBy { it.name.lowercase() }
            ?.map { Font("user:${it.name}", it.nameWithoutExtension.replace('_', ' ').replace('-', ' '), "Mine", it.name, path = it.path) } ?: emptyList()
    }

    val ALL: List<Font> get() { if (!loaded && userDir != null) reload(); return user + BUILT_IN }
    val GROUPS: List<String> get() = listOf("Mine") + BUILT_IN.map { it.group }.distinct()
    fun of(id: String) = ALL.firstOrNull { it.id == id } ?: BUILT_IN.first()

    /** Copies a font file the user picked into the app and returns its id (null: not a font this phone can read). */
    fun add(context: android.content.Context, uri: android.net.Uri): String? = runCatching {
        val dir = userDir ?: return null
        dir.mkdirs()
        var name = android.provider.OpenableColumns.DISPLAY_NAME.let { col ->
            context.contentResolver.query(uri, arrayOf(col), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } ?: "Font.ttf"
        if (name.substringAfterLast('.', "").lowercase() !in setOf("ttf", "otf")) name += ".ttf"
        name = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        val f = java.io.File(dir, name)
        context.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        // A file that isn't a font is not kept.
        if (runCatching { Typeface.createFromFile(f) }.getOrNull() == null || Typeface.createFromFile(f) == Typeface.DEFAULT) { f.delete(); return null }
        reload()
        "user:$name"
    }.getOrNull()

    /** Set once at start (the app's assets). Without it texts use the phone's sans-serif. */
    @Volatile var assets: AssetManager? = null

    private val cache = HashMap<String, Typeface>()

    /** [id] at [weight] (100..900). */
    fun typeface(id: String, weight: Int): Typeface {
        val f = of(id)
        val w = weight.coerceIn(100, 900)
        val key = if (f.variable) "$id@$w" else "$id@${if (w >= 600 && f.bold != null) 'b' else 'r'}"
        synchronized(cache) { cache[key]?.let { return it } }
        val am = assets
        val t = runCatching {
            when {
                f.path != null -> Typeface.createFromFile(f.path)
                am == null -> Typeface.create("sans-serif", Typeface.NORMAL)
                f.variable -> Typeface.Builder(am, "fonts/${f.file}").setFontVariationSettings("'wght' $w").build()
                w >= 600 && f.bold != null -> Typeface.createFromAsset(am, "fonts/${f.bold}")
                else -> Typeface.createFromAsset(am, "fonts/${f.file}")
            }
        }.getOrNull() ?: Typeface.DEFAULT
        synchronized(cache) { cache[key] = t }
        return t
    }

    /** Fonts without their own bold are made bolder by drawing over: whether [id] at [weight] needs that. */
    fun fakeBold(id: String, weight: Int): Boolean { val f = of(id); return !f.variable && f.bold == null && weight >= 700 }
}
