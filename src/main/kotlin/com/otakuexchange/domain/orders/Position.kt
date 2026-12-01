package com.otakuexchange.domain.orders

import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * A user's net holding of shares in a single pool. [avgPrice] is the
 * volume-weighted average cents paid per share, used for P&L display.
 * Holding shares in both pools of a binary event is not possible: overlapping
 * shares auto-merge into cash (100¢ per complete set) as soon as they're acquired.
 */
@Serializable
data class Position(
    val id: Uuid = Uuid.random(),
    val userId: Uuid,
    val eventId: Uuid,
    val marketPoolId: Uuid,
    val quantity: Long,
    val avgPrice: Int,
    val createdAt: Instant = Clock.System.now(),
    val updatedAt: Instant = Clock.System.now()
)
