package com.otakuexchange.domain.pandascore

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * The subset of PandaScore's API we use. Unknown fields are ignored when
 * decoding, so PandaScore adding fields never breaks us.
 * Docs: https://developers.pandascore.co/docs/matches-lifecycle
 */

@Serializable
data class PsTeam(
    val id: Long,
    val name: String,
    val acronym: String? = null,
    @SerialName("image_url") val imageUrl: String? = null
)

@Serializable
data class PsOpponent(val type: String? = null, val opponent: PsTeam? = null)

@Serializable
data class PsLeague(
    val id: Long,
    val name: String,
    @SerialName("image_url") val imageUrl: String? = null
)

@Serializable
data class PsSerie(val id: Long, @SerialName("full_name") val fullName: String? = null)

@Serializable
data class PsTournament(val id: Long, val name: String, val tier: String? = null)

@Serializable
data class PsVideogame(val id: Long, val name: String, val slug: String)

@Serializable
data class PsMatch(
    val id: Long,
    val name: String,
    /** not_started | running | finished | canceled | postponed */
    val status: String,
    @SerialName("number_of_games") val numberOfGames: Int? = null,
    val draw: Boolean = false,
    val forfeit: Boolean = false,
    @SerialName("winner_id") val winnerId: Long? = null,
    @SerialName("scheduled_at") val scheduledAt: String? = null,
    @SerialName("begin_at") val beginAt: String? = null,
    @SerialName("end_at") val endAt: String? = null,
    @SerialName("modified_at") val modifiedAt: String? = null,
    val opponents: List<PsOpponent> = emptyList(),
    val league: PsLeague? = null,
    val serie: PsSerie? = null,
    val tournament: PsTournament? = null,
    val videogame: PsVideogame? = null
) {
    /** Both opponents known (playoff slots stay TBD until earlier rounds finish). */
    val teams: List<PsTeam>? get() =
        opponents.mapNotNull { it.opponent }.takeIf { it.size == 2 && opponents.size == 2 }
}

object PsMatchStatus {
    const val NOT_STARTED = "not_started"
    const val RUNNING     = "running"
    const val FINISHED    = "finished"
    const val CANCELED    = "canceled"
    const val POSTPONED   = "postponed"
}
