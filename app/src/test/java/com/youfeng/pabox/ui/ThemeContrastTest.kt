package com.youfeng.pabox.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun readColors(folder: String): Map<String, Double> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$folder/colors.xml")).getElementsByTagName("color")
        return buildMap {
            for (index in 0 until nodes.length) {
                val node = nodes.item(index)
                val name = node.attributes.getNamedItem("name").nodeValue
                if (!name.startsWith("md_theme_")) continue
                val rgb = node.textContent.removePrefix("#").toInt(16)
                fun channel(shift: Int): Double {
                    val s = ((rgb shr shift) and 255) / 255.0
                    return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
                }
                put(name.removePrefix("md_theme_"), 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0))
            }
        }
    }

    @Test fun readableContentOnBothPalettes() {
        val day = readColors("values")
        for (night in listOf(false, true)) {
            val colors = if (night) day + readColors("values-night") else day
            fun check(foreground: String, background: String, minimum: Double = 4.5) {
                val a = colors.getValue(foreground)
                val b = colors.getValue(background)
                val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
                assertTrue("night=$night $foreground on $background: $ratio", ratio >= minimum)
            }
            for (role in listOf("Primary", "Secondary", "Tertiary", "Error")) {
                val base = role.replaceFirstChar { it.lowercase() }
                check("on$role", base)
                check("on${role}Container", "${base}Container")
            }
            for (surface in listOf("surface", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest")) {
                check("onSurface", surface)
                check("onSurfaceVariant", surface)
                check("primary", surface)
                check("error", surface)
                check("outline", surface, 3.0)
            }
            check("secondary", "surfaceContainer", 3.0)
            check("tertiary", "surfaceContainer", 3.0)
            check("inverseOnSurface", "inverseSurface")
            check("onSecondaryFixed", "secondaryFixed")
            check("onTertiaryFixed", "tertiaryFixedDim")
        }
    }
}
