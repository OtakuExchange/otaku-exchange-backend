package com.otakuexchange.domain.pandascore

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TeamColorsTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    private fun px(r: Int, g: Int, b: Int) = argb(255, r, g, b)
    private fun repeat(n: Int, pixel: Int) = IntArray(n) { pixel }
    private fun parse(hex: String) = Triple(hex.substring(1, 3).toInt(16), hex.substring(3, 5).toInt(16), hex.substring(5, 7).toInt(16))

    @Test
    fun picksTheBrandColorAndIgnoresBlackWhiteAndGrey() {
        val pixels = repeat(400, px(255, 255, 255)) +   // white background
            repeat(300, px(10, 10, 10)) +               // black outline
            repeat(200, px(128, 128, 128)) +            // grey shading
            repeat(100, px(230, 30, 40))                // red brand color
        assertEquals("#E61E28", TeamColors.dominantColor(pixels))
    }

    @Test
    fun ignoresTransparentPixels() {
        val pixels = repeat(1000, argb(0, 0, 0, 255)) + repeat(50, px(40, 200, 110))
        assertEquals("#28C86E", TeamColors.dominantColor(pixels))
    }

    @Test
    fun blackAndWhiteLogoHasNoColor() {
        val pixels = repeat(500, px(255, 255, 255)) + repeat(500, px(0, 0, 0)) + repeat(100, px(120, 120, 125))
        assertNull(TeamColors.dominantColor(pixels))
    }

    @Test
    fun vividAccentBeatsSlightlyLargerDullArea() {
        val dull  = px(140, 110, 90)   // brownish, low saturation
        val vivid = px(0, 90, 255)     // strong blue
        val pixels = repeat(110, dull) + repeat(100, vivid)
        assertEquals("#005AFF", TeamColors.dominantColor(pixels))
    }

    @Test
    fun gradientShadesCountTogether() {
        // Two neighbouring shades of green split across buckets still beat one orange block.
        val pixels = repeat(60, px(20, 150, 60)) + repeat(60, px(20, 170, 60)) + repeat(90, px(250, 140, 20))
        val (r, g, _) = parse(assertNotNull(TeamColors.dominantColor(pixels)))
        assertTrue(g > r, "expected green to win")
    }

    @Test
    fun veryDarkColorsAreLightenedForTheDarkTheme() {
        val (r, _, _) = parse(assertNotNull(TeamColors.dominantColor(repeat(100, px(106, 1, 1)))))
        assertTrue(r > 150, "dark red should be lifted, got r=$r")
    }

    @Test
    fun fallbackIsStablePerTeam() {
        assertEquals(TeamColors.fallbackFor(3216), TeamColors.fallbackFor(3216))
        assertTrue(TeamColors.fallbackFor(-7) in TeamColors.FALLBACK_PALETTE)
    }
}
