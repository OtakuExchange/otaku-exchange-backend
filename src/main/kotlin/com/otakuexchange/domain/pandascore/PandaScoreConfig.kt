package com.otakuexchange.domain.pandascore

import io.github.cdimascio.dotenv.dotenv
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * Settings for the PandaScore import/settle jobs. Every value can be set from
 * the environment or `.env`; the jobs are off when no API token is configured.
 */
data class PandaScoreConfig(
    val apiToken: String?,
    val baseUrl: String = "https://api.pandascore.co",
    /** PandaScore videogame URL slugs, e.g. "lol", "csgo" (Counter-Strike), "rl", "dota2", "valorant". */
    val videogames: List<String> = listOf("lol", "csgo", "rl", "dota2", "valorant"),
    /** Tournament tiers to import (PandaScore uses s, a, b, c, d). */
    val tiers: List<String> = listOf("s", "a"),
    /**
     * Lower tiers used for a game only while it has no upcoming matches in [tiers],
     * so a topic isn't left empty during an off-season.
     */
    val fallbackTiers: List<String> = listOf("b", "c"),
    /** Most fallback-tier events a game's topic may have open at once. */
    val fallbackMaxOpen: Int = 10,
    /** Only list matches starting within this window. */
    val lookahead: Duration = 14.days,
    val importInterval: Duration = 30.minutes,
    val settleInterval: Duration = 2.minutes,
    /** Wait this long after a match finishes before paying out, in case PandaScore corrects it. */
    val settleDelay: Duration = 10.minutes
) {
    val enabled: Boolean get() = !apiToken.isNullOrBlank()

    companion object {
        fun fromEnv(): PandaScoreConfig {
            val env = runCatching { dotenv { ignoreIfMissing = true } }.getOrNull()
            fun read(key: String): String? = (System.getenv(key) ?: env?.get(key))?.takeIf { it.isNotBlank() }
            fun list(key: String, default: List<String>) =
                read(key)?.split(",")?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() } ?: default
            fun minutes(key: String, default: Duration) = read(key)?.toLongOrNull()?.minutes ?: default

            val defaults = PandaScoreConfig(apiToken = null)
            return PandaScoreConfig(
                apiToken       = read("PANDA_SCORE_API_TOKEN"),
                baseUrl        = read("PANDA_SCORE_URL")?.trimEnd('/') ?: defaults.baseUrl,
                videogames     = list("PANDA_SCORE_VIDEOGAMES", defaults.videogames),
                tiers          = list("PANDA_SCORE_TIERS", defaults.tiers),
                fallbackTiers  = read("PANDA_SCORE_FALLBACK_TIERS")
                    ?.split(",")?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }
                    ?: defaults.fallbackTiers,
                fallbackMaxOpen = read("PANDA_SCORE_FALLBACK_MAX_OPEN")?.toIntOrNull() ?: defaults.fallbackMaxOpen,
                lookahead      = read("PANDA_SCORE_LOOKAHEAD_DAYS")?.toLongOrNull()?.days ?: defaults.lookahead,
                importInterval = minutes("PANDA_SCORE_IMPORT_MINUTES", defaults.importInterval),
                settleInterval = minutes("PANDA_SCORE_SETTLE_MINUTES", defaults.settleInterval),
                settleDelay    = minutes("PANDA_SCORE_SETTLE_DELAY_MINUTES", defaults.settleDelay)
            )
        }
    }
}
