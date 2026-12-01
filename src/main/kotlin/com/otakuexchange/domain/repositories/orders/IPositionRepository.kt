package com.otakuexchange.domain.repositories.orders

import com.otakuexchange.domain.orders.Position
import kotlin.uuid.Uuid

interface IPositionRepository {
    /** All non-zero positions held by a user. */
    suspend fun getByUserId(userId: Uuid): List<Position>

    /** Positions a user holds in a single event. */
    suspend fun getByUserAndEvent(userId: Uuid, eventId: Uuid): List<Position>
}
