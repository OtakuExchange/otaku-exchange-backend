package com.otakuexchange.infra.repositories

import com.otakuexchange.domain.event.Event
import com.otakuexchange.domain.event.EventStatus
import com.otakuexchange.domain.repositories.IPandaScoreEventRepository
import com.otakuexchange.domain.repositories.ImportTeam
import com.otakuexchange.domain.repositories.TeamMissingColor
import com.otakuexchange.domain.repositories.TrackedMatchEvent
import com.otakuexchange.infra.tables.EntityTable
import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.TopicTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.notInList
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

class NeonPandaScoreEventRepository : IPandaScoreEventRepository {

    private val finalStatuses = listOf(EventStatus.resolved.name, EventStatus.closed.name)

    override suspend fun existingMatchIds(matchIds: List<Long>): Set<Long> = transaction {
        if (matchIds.isEmpty()) return@transaction emptySet()
        EventTable.selectAll()
            .where { EventTable.pandaScoreId inList matchIds }
            .mapNotNull { it[EventTable.pandaScoreId] }
            .toSet()
    }

    override suspend fun findOrCreateTopic(name: String): Uuid = transaction {
        TopicTable.selectAll().where { TopicTable.topic eq name }.firstOrNull()?.get(TopicTable.id)
            ?: Uuid.random().also { newId ->
                TopicTable.insert {
                    it[id]          = newId
                    it[topic]       = name
                    it[description] = "$name matches, imported automatically from PandaScore."
                    it[hidden]      = false
                }
            }
    }

    override suspend fun createMatchEvent(event: Event, teams: List<ImportTeam>): Event? = transaction {
        // Unique index on panda_score_id: if another instance won the race, skip.
        val inserted = EventTable.insertIgnore {
            it[id]             = event.id
            it[topicId]        = event.topicId
            it[format]         = event.format
            it[name]           = event.name
            it[description]    = event.description
            it[closeTime]      = event.closeTime
            it[status]         = event.status.name
            it[resolutionRule] = event.resolutionRule
            it[logoPath]       = event.logoPath
            it[pandaScoreId]   = event.pandaScoreId
            it[createdAt]      = event.createdAt
            it[multiplier]     = event.multiplier
            it[alias]          = event.alias
        }.insertedCount > 0
        if (!inserted) return@transaction null

        val now = Clock.System.now()
        teams.forEach { team ->
            val entityId = findOrCreateEntity(team, now)
            MarketPoolTable.insert {
                it[id]        = Uuid.random()
                it[eventId]   = event.id
                it[MarketPoolTable.entityId] = entityId
                it[label]     = team.name
                it[isWinner]  = false
                it[amount]    = 0L
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
        event
    }

    /** Match by PandaScore id, then by name (names are unique); link or create. */
    private fun findOrCreateEntity(team: ImportTeam, now: Instant): Uuid {
        EntityTable.selectAll().where { EntityTable.pandaScoreId eq team.pandaScoreId }.firstOrNull()
            ?.let { return it[EntityTable.id] }

        EntityTable.selectAll().where { EntityTable.name eq team.name }.firstOrNull()?.let { row ->
            val id = row[EntityTable.id]
            if (row[EntityTable.pandaScoreId] == null) {
                EntityTable.update({ EntityTable.id eq id }) { it[pandaScoreId] = team.pandaScoreId }
            }
            return id
        }

        val id = Uuid.random()
        EntityTable.insert {
            it[EntityTable.id]   = id
            it[name]             = team.name
            it[abbreviatedName]  = team.acronym
            it[logoPath]         = team.logoUrl ?: ""
            it[color]            = null
            it[pandaScoreId]     = team.pandaScoreId
            it[createdAt]        = now
        }
        return id
    }

    override suspend fun countActiveEvents(topicId: Uuid): Int = transaction {
        EventTable.selectAll()
            .where { (EventTable.topicId eq topicId) and (EventTable.status notInList finalStatuses) }
            .count().toInt()
    }

    override suspend fun unsettledEvents(): List<TrackedMatchEvent> = transaction {
        EventTable.selectAll()
            .where { EventTable.pandaScoreId.isNotNull() and (EventTable.status notInList finalStatuses) }
            .map {
                TrackedMatchEvent(
                    eventId      = it[EventTable.id],
                    pandaScoreId = it[EventTable.pandaScoreId]!!,
                    status       = EventStatus.valueOf(it[EventTable.status]),
                    closeTime    = it[EventTable.closeTime]
                )
            }
    }

    override suspend fun poolForTeam(eventId: Uuid, teamPandaScoreId: Long): Uuid? = transaction {
        (MarketPoolTable innerJoin EntityTable).selectAll()
            .where { (MarketPoolTable.eventId eq eventId) and (EntityTable.pandaScoreId eq teamPandaScoreId) }
            .firstOrNull()
            ?.get(MarketPoolTable.id)
    }

    override suspend fun updateCloseTime(eventId: Uuid, closeTime: Instant) {
        transaction {
            EventTable.update({ EventTable.id eq eventId }) { it[EventTable.closeTime] = closeTime }
        }
    }

    override suspend fun teamsMissingColor(): List<TeamMissingColor> = transaction {
        EntityTable.selectAll()
            .where { EntityTable.pandaScoreId.isNotNull() and EntityTable.color.isNull() }
            .map {
                TeamMissingColor(
                    entityId     = it[EntityTable.id],
                    pandaScoreId = it[EntityTable.pandaScoreId]!!,
                    logoUrl      = it[EntityTable.logoPath].ifBlank { null }
                )
            }
    }

    override suspend fun setColorIfMissing(entityId: Uuid, color: String): Boolean = transaction {
        EntityTable.update({ (EntityTable.id eq entityId) and EntityTable.color.isNull() }) {
            it[EntityTable.color] = color
        } > 0
    }
}
