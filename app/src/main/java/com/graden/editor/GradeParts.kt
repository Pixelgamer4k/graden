package com.graden.editor

/**
 * The parts a grade can be copied in: the Color page's layers, each with the palettes and cards inside it. A part knows
 * how to carry itself from one grade to another, so copying some of a grade leaves everything else on the clip as it is.
 */
object GradeParts {
    /** Layer names as on the Color page, in the order they act. */
    const val RAW = "MCRAW"
    const val NOISE = "Noise"
    const val LENS = "Lens"
    const val DEFLICKER = "Deflicker"
    const val CST = "Colour space"
    const val CORRECTION = "Correction"
    const val SECONDARIES = "Secondaries"
    const val LUTS = "LUTs"
    const val FILM = "Film look"
    const val OUTPUT = "Output"
    val STAGES = listOf(RAW, NOISE, LENS, DEFLICKER, CST, CORRECTION, SECONDARIES, LUTS, FILM, OUTPUT)

    /** [put] gives [Grade] `to` this part of `from`. */
    class Part(val id: String, val stage: String, val label: String, val put: (from: Grade, to: Grade) -> Grade) {
        /** True if [g] does something here, rather than standing at its defaults. */
        fun used(g: Grade) = put(g, Grade()) != Grade()
    }

    private val fixed: List<Part> = buildList {
        add(Part("raw", RAW, "Development") { f, t -> t.copy(raw = f.raw) })

        add(Part("nr.t", NOISE, "Temporal NR") { f, t -> t.copy(noise = t.noise.copy(on = f.noise.on, tFrames = f.noise.tFrames, tMoEst = f.noise.tMoEst, tRange = f.noise.tRange,
            tLuma = f.noise.tLuma, tChroma = f.noise.tChroma, tLink = f.noise.tLink, tMotion = f.noise.tMotion, tBlend = f.noise.tBlend)) })
        add(Part("nr.s", NOISE, "Spatial NR") { f, t -> t.copy(noise = t.noise.copy(on = f.noise.on, sMode = f.noise.sMode, sRadius = f.noise.sRadius, sLuma = f.noise.sLuma,
            sChroma = f.noise.sChroma, sLink = f.noise.sLink, sBlend = f.noise.sBlend)) })
        add(Part("nr.m", NOISE, "Motion blur") { f, t -> t.copy(noise = t.noise.copy(on = f.noise.on, mbMoEst = f.noise.mbMoEst, mbRange = f.noise.mbRange, mbAmount = f.noise.mbAmount)) })

        add(Part("ln.ca", LENS, "Fringing") { f, t -> t.copy(lens = t.lens.copy(on = f.lens.on, ca = f.lens.ca)) })
        add(Part("ln.d", LENS, "Distortion") { f, t -> t.copy(lens = t.lens.copy(on = f.lens.on, distortion = f.lens.distortion)) })
        add(Part("ln.v", LENS, "Vignette") { f, t -> t.copy(lens = t.lens.copy(on = f.lens.on, vignette = f.lens.vignette)) })

        add(Part("df", DEFLICKER, "Deflicker") { f, t -> t.copy(deflicker = f.deflicker) })

        add(Part("cs.i", CST, "Input") { f, t -> t.copy(cst = t.cst.copy(on = f.cst.on, inGamut = f.cst.inGamut, inGamma = f.cst.inGamma, inNits = f.cst.inNits, levels = f.cst.levels)) })
        add(Part("cs.o", CST, "Output") { f, t -> t.copy(cst = t.cst.copy(on = f.cst.on, outGamut = f.cst.outGamut, outGamma = f.cst.outGamma, outNits = f.cst.outNits)) })
        add(Part("cs.m", CST, "Tone & gamut mapping") { f, t -> t.copy(cst = t.cst.copy(on = f.cst.on, tone = f.cst.tone, gamutMap = f.cst.gamutMap)) })

        add(Part("co.lift", CORRECTION, "Lift") { f, t -> t.copy(correctionOn = f.correctionOn, lift = f.lift) })
        add(Part("co.gamma", CORRECTION, "Gamma") { f, t -> t.copy(correctionOn = f.correctionOn, gamma = f.gamma) })
        add(Part("co.gain", CORRECTION, "Gain") { f, t -> t.copy(correctionOn = f.correctionOn, gain = f.gain) })
        add(Part("co.offset", CORRECTION, "Offset") { f, t -> t.copy(correctionOn = f.correctionOn, offset = f.offset) })
        add(Part("co.bal", CORRECTION, "White balance") { f, t -> t.copy(correctionOn = f.correctionOn, temp = f.temp, tint = f.tint) })
        add(Part("co.tone", CORRECTION, "Tone") { f, t -> t.copy(correctionOn = f.correctionOn, contrast = f.contrast, pivot = f.pivot, shadows = f.shadows, highlights = f.highlights) })
        add(Part("co.col", CORRECTION, "Saturation & hue") { f, t -> t.copy(correctionOn = f.correctionOn, saturation = f.saturation, hue = f.hue, colorBoost = f.colorBoost, lumMix = f.lumMix) })
        add(Part("co.hdr", CORRECTION, "HDR zones") { f, t -> t.copy(correctionOn = f.correctionOn, zones = f.zones) })
        add(Part("co.log", CORRECTION, "Log wheels") { f, t -> t.copy(correctionOn = f.correctionOn, logWheels = f.logWheels) })
        add(Part("co.cur", CORRECTION, "Curves") { f, t -> t.copy(correctionOn = f.correctionOn, curves = t.curves.copy(y = f.curves.y, r = f.curves.r, g = f.curves.g, b = f.curves.b)) })
        add(Part("co.hue", CORRECTION, "Hue curves") { f, t -> t.copy(correctionOn = f.correctionOn, curves = t.curves.copy(hueHue = f.curves.hueHue, hueSat = f.curves.hueSat,
            hueLum = f.curves.hueLum, lumSat = f.curves.lumSat, satSat = f.curves.satSat)) })
        add(Part("co.mix", CORRECTION, "RGB mixer") { f, t -> t.copy(correctionOn = f.correctionOn, mixer = f.mixer) })
        add(Part("co.warp", CORRECTION, "Colour warper") { f, t -> t.copy(correctionOn = f.correctionOn, warper = f.warper) })
        add(Part("co.sl", CORRECTION, "Colour slice") { f, t -> t.copy(correctionOn = f.correctionOn, slice = f.slice) })
        add(Part("co.det", CORRECTION, "Detail") { f, t -> t.copy(correctionOn = f.correctionOn, detail = f.detail, midDetail = f.midDetail) })
        add(Part("co.str", CORRECTION, "Strength") { f, t -> t.copy(correctionOn = f.correctionOn, correctionMix = f.correctionMix) })

        add(Part("fl.look", FILM, "Look") { f, t -> t.copy(film = t.film.copy(on = f.film.on, preset = f.film.preset, exposure = f.film.exposure, subSat = f.film.subSat, richness = f.film.richness,
            bleach = f.film.bleach, splitAmount = f.film.splitAmount, splitHue = f.film.splitHue, splitPivot = f.film.splitPivot, fade = f.film.fade, rolloff = f.film.rolloff)) })
        add(Part("fl.hal", FILM, "Halation") { f, t -> t.copy(film = t.film.copy(on = f.film.on, halation = f.film.halation, halSpread = f.film.halSpread, halThreshold = f.film.halThreshold,
            halHue = f.film.halHue, halSat = f.film.halSat)) })
        add(Part("fl.blo", FILM, "Bloom") { f, t -> t.copy(film = t.film.copy(on = f.film.on, bloom = f.film.bloom, bloomSpread = f.film.bloomSpread, bloomThreshold = f.film.bloomThreshold,
            bloomWarmth = f.film.bloomWarmth)) })
        add(Part("fl.gr", FILM, "Grain") { f, t -> t.copy(film = t.film.copy(on = f.film.on, grain = f.film.grain, stock = f.film.stock, grainSize = f.film.grainSize, grainSoft = f.film.grainSoft,
            grainColor = f.film.grainColor, grainShadows = f.film.grainShadows, grainMids = f.film.grainMids, grainHighs = f.film.grainHighs, grainAnimated = f.film.grainAnimated)) })
        add(Part("fl.vig", FILM, "Vignette") { f, t -> t.copy(film = t.film.copy(on = f.film.on, vignette = f.film.vignette, vigSize = f.film.vigSize, vigRound = f.film.vigRound, vigSoft = f.film.vigSoft)) })
        add(Part("fl.wv", FILM, "Weave & flicker") { f, t -> t.copy(film = t.film.copy(on = f.film.on, weave = f.film.weave, weaveSpeed = f.film.weaveSpeed, flicker = f.film.flicker,
            flickerSpeed = f.film.flickerSpeed)) })
        add(Part("fl.mix", FILM, "Look mix") { f, t -> t.copy(film = t.film.copy(on = f.film.on, lookMix = f.film.lookMix)) })

        add(Part("out", OUTPUT, "Limiter") { f, t -> t.copy(limiter = f.limiter) })
    }

    /** One of a list (a secondary, a LUT): joins those already on the clip, taking the place of the same one if it is there. */
    private fun secondary(i: Int, label: String) = Part("se.$i", SECONDARIES, label) { f, t ->
        val s = f.secondaries.getOrNull(i) ?: return@Part t
        if (s in t.secondaries || t.secondaries.size >= Secondary.MAX) t else t.copy(secondaries = t.secondaries + s)
    }

    private fun lut(i: Int, label: String) = Part("lu.$i", LUTS, label) { f, t ->
        val l = f.luts.getOrNull(i) ?: return@Part t
        val at = t.luts.indexOfFirst { it.file == l.file }
        t.copy(lutsOn = f.lutsOn, luts = if (at >= 0) t.luts.toMutableList().also { it[at] = l } else t.luts + l)
    }

    /** Every part [g] has: the fixed ones, and each of its own secondaries and LUTs. [raw]: the clip is a RAW recording. */
    fun of(g: Grade, raw: Boolean): List<Part> {
        val all = fixed.filter { raw || it.stage != RAW } +
            g.secondaries.mapIndexed { i, s -> secondary(i, if (g.secondaries.count { it.name == s.name } > 1) "${s.name} ${i + 1}" else s.name) } +
            g.luts.mapIndexed { i, l -> lut(i, l.name) }
        return all.sortedBy { STAGES.indexOf(it.stage) }
    }

    /** [to] with the parts [ids] of [from]; null [ids]: all of it. */
    fun apply(from: Grade, to: Grade, ids: Set<String>?): Grade =
        if (ids == null) from else of(from, raw = true).filter { it.id in ids }.fold(to) { g, p -> p.put(from, g) }
}
