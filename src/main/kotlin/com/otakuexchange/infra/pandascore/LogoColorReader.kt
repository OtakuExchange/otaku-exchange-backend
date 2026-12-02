package com.otakuexchange.infra.pandascore

import com.otakuexchange.domain.pandascore.ILogoColorReader
import com.otakuexchange.domain.pandascore.TeamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.net.URI
import javax.imageio.ImageIO

/** Downloads a logo (PNG/JPG/GIF) and samples it for [TeamColors.dominantColor]. */
class LogoColorReader : ILogoColorReader {
    private val logger = LoggerFactory.getLogger(LogoColorReader::class.java)

    override suspend fun dominantColor(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val conn = URI.create(url).toURL().openConnection().apply {
                connectTimeout = 5_000
                readTimeout = 10_000
            }
            // ImageIO can't read SVG or WebP; those return null and fall back to the palette.
            val image = conn.getInputStream().use { ImageIO.read(it) } ?: return@withContext null

            // Sample on a ~128x128 grid: plenty for a logo, cheap for large images.
            val step = maxOf(1, maxOf(image.width, image.height) / 128)
            val pixels = buildList {
                for (y in 0 until image.height step step) for (x in 0 until image.width step step) add(image.getRGB(x, y))
            }.toIntArray()
            TeamColors.dominantColor(pixels)
        } catch (e: Exception) {
            logger.warn("Could not read logo color from $url: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }
}
