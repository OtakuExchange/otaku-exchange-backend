package com.otakuexchange.domain.pandascore

interface IPandaScoreClient {
    /**
     * Upcoming (and not-yet-started) matches in running or upcoming tournaments
     * of the given tiers for one videogame.
     */
    suspend fun upcomingMatches(videogame: String, tiers: List<String>): List<PsMatch>

    /** Current state of specific matches, any videogame. */
    suspend fun matchesByIds(ids: List<Long>): List<PsMatch>
}
