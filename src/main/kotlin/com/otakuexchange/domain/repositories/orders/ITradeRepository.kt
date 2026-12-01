package com.otakuexchange.domain.repositories.orders

import com.otakuexchange.domain.orders.Trade
import kotlin.uuid.Uuid

interface ITradeRepository {
    /** Trades for an event, newest first. */
    suspend fun getByEventId(eventId: Uuid): List<Trade>

    /** Trades a user participated in (as maker or taker), newest first. */
    suspend fun getByUserId(userId: Uuid): List<Trade>

    /**
     * Last traded price (cents per share) for each of [poolIds], i.e. the price paid
     * for that pool's shares in the most recent trade it took part in. Pools that have
     * never traded are absent from the map.
     */
    suspend fun getLastTradedPrices(poolIds: List<Uuid>): Map<Uuid, Int>
}
