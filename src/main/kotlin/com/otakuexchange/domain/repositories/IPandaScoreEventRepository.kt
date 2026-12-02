package com.otakuexchange.domain.repositories

import com.otakuexchange.domain.event.Event
import com.otakuexchange.domain.event.EventStatus
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** A team to link to one of an imported event's two pools. */
data class ImportTeam(
    val pandaScoreId: Long,
    val name: String,
    val acronym: String?,
    val logoUrl: String?
)

/** An event linked to a PandaScore match that hasn't been settled yet. */
data class TrackedMatchEvent(
    val eventId: Uuid,
    val pandaScoreId: Long,
    val status: EventStatus,
    val closeTime: Instant
)

interface IPandaScoreEventRepository {
    /** PandaScore match ids that already have an event. */
    suspend fun existingMatchIds(matchIds: List<Long>): Set<Long>

    /** Find a topic by name, creating it (visible) if missing. */
    suspend fun findOrCreateTopic(name: String): Uuid

    /**
     * In one transaction: find-or-create both teams (by PandaScore id, then by
     * name), insert the event and one pool per team. Returns null if another
     * instance already imported this match.
     */
    suspend fun createMatchEvent(event: Event, teams: List<ImportTeam>): Event?

    /** Events in [topicId] that are not resolved or closed yet. */
    suspend fun countActiveEvents(topicId: Uuid): Int

    /** Imported events that are not resolved or closed yet. */
    suspend fun unsettledEvents(): List<TrackedMatchEvent>

    /** The pool in [eventId] whose team has PandaScore id [teamPandaScoreId]. */
    suspend fun poolForTeam(eventId: Uuid, teamPandaScoreId: Long): Uuid?

    suspend fun updateCloseTime(eventId: Uuid, closeTime: Instant)

    /** PandaScore-linked teams that have no color yet. */
    suspend fun teamsMissingColor(): List<TeamMissingColor>

    /** Set a team's color only if it still has none (never overwrites a hand-picked color). */
    suspend fun setColorIfMissing(entityId: Uuid, color: String): Boolean
}

data class TeamMissingColor(val entityId: Uuid, val pandaScoreId: Long, val logoUrl: String?)
