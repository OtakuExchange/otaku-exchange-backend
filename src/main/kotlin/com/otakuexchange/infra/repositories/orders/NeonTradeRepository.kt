package com.otakuexchange.infra.repositories.orders

import com.otakuexchange.domain.orders.Trade
import com.otakuexchange.domain.repositories.orders.ITradeRepository
import com.otakuexchange.infra.tables.orders.TradeTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import kotlin.uuid.Uuid

class NeonTradeRepository : ITradeRepository {

    override suspend fun getByEventId(eventId: Uuid): List<Trade> = transaction {
        TradeTable.selectAll()
            .where { TradeTable.eventId eq eventId }
            .orderBy(TradeTable.createdAt, SortOrder.DESC)
            .map { it.toTrade() }
    }

    override suspend fun getByUserId(userId: Uuid): List<Trade> = transaction {
        TradeTable.selectAll()
            .where { (TradeTable.makerUserId eq userId) or (TradeTable.takerUserId eq userId) }
            .orderBy(TradeTable.createdAt, SortOrder.DESC)
            .map { it.toTrade() }
    }

    override suspend fun getLastTradedPrices(poolIds: List<Uuid>): Map<Uuid, Int> = transaction {
        if (poolIds.isEmpty()) return@transaction emptyMap()
        val wanted = poolIds.toSet()
        val result = mutableMapOf<Uuid, Int>()
        // Newest first: the first time we see a pool is its most recent trade. Each trade
        // touches two pools — the maker bought makerPool at makerPrice, the taker bought
        // takerPool at takerPrice — so read the relevant side for each.
        TradeTable.selectAll()
            .where { (TradeTable.makerPoolId inList poolIds) or (TradeTable.takerPoolId inList poolIds) }
            .orderBy(TradeTable.createdAt, SortOrder.DESC)
            .forEach { row ->
                if (result.size == wanted.size) return@forEach
                val makerPool = row[TradeTable.makerPoolId]
                val takerPool = row[TradeTable.takerPoolId]
                if (makerPool in wanted && makerPool !in result) result[makerPool] = row[TradeTable.makerPrice]
                if (takerPool in wanted && takerPool !in result) result[takerPool] = row[TradeTable.takerPrice]
            }
        result
    }

    private fun ResultRow.toTrade() = Trade(
        id           = this[TradeTable.id],
        eventId      = this[TradeTable.eventId],
        makerOrderId = this[TradeTable.makerOrderId],
        takerOrderId = this[TradeTable.takerOrderId],
        makerUserId  = this[TradeTable.makerUserId],
        takerUserId  = this[TradeTable.takerUserId],
        makerPoolId  = this[TradeTable.makerPoolId],
        takerPoolId  = this[TradeTable.takerPoolId],
        makerPrice   = this[TradeTable.makerPrice],
        takerPrice   = this[TradeTable.takerPrice],
        quantity     = this[TradeTable.quantity],
        createdAt    = this[TradeTable.createdAt]
    )
}
