package com.otakuexchange.infra.repositories.orders

import com.otakuexchange.domain.orders.Position
import com.otakuexchange.domain.repositories.orders.IPositionRepository
import com.otakuexchange.infra.tables.orders.PositionTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import kotlin.uuid.Uuid

class NeonPositionRepository : IPositionRepository {

    override suspend fun getByUserId(userId: Uuid): List<Position> = transaction {
        PositionTable.selectAll()
            .where { (PositionTable.userId eq userId) and (PositionTable.quantity greater 0L) }
            .map { it.toPosition() }
    }

    override suspend fun getByUserAndEvent(userId: Uuid, eventId: Uuid): List<Position> = transaction {
        PositionTable.selectAll()
            .where {
                (PositionTable.userId eq userId) and
                    (PositionTable.eventId eq eventId) and
                    (PositionTable.quantity greater 0L)
            }
            .map { it.toPosition() }
    }

    private fun ResultRow.toPosition() = Position(
        id           = this[PositionTable.id],
        userId       = this[PositionTable.userId],
        eventId      = this[PositionTable.eventId],
        marketPoolId = this[PositionTable.marketPoolId],
        quantity     = this[PositionTable.quantity],
        avgPrice     = this[PositionTable.avgPrice],
        createdAt    = this[PositionTable.createdAt],
        updatedAt    = this[PositionTable.updatedAt]
    )
}
