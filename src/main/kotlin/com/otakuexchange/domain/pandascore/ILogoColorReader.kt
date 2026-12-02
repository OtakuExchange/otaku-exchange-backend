package com.otakuexchange.domain.pandascore

interface ILogoColorReader {
    /** Dominant color of the logo at [url] as #RRGGBB, or null if it has none or can't be read. */
    suspend fun dominantColor(url: String): String?
}
