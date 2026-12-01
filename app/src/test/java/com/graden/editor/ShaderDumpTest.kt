package com.graden.editor

import org.junit.Test
import java.io.File

/** Writes the grade shaders out, for checking them with a GLSL compiler off the phone (set GRADEN_SHADER_DUMP). */
class ShaderDumpTest {
    @Test fun dump() {
        val dir = System.getenv("GRADEN_SHADER_DUMP") ?: return
        File(dir).mkdirs()
        File(dir, "grade.frag").writeText(GradeShader.FRAGMENT)
        File(dir, "image.frag").writeText(GradeShader.IMAGE_FRAGMENT)
        File(dir, "export.frag").writeText(com.graden.editor.export.Compositor.gradeFragment())
    }
}
