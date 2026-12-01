package com.otakuexchange.domain.orders

import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

enum class OrderStatus { open, partially_filled, filled, cancelled }

/**
 * A limit order in a binary (two-pool) event.
 *
 * There is no buy/sell side: the [marketPoolId] *is* the direction. An order means
 * "buy up to [quantity] shares of this pool at no more than [price] cents each".
 * Each share pays out 100¢ if its pool wins the event, 0 otherwise.
 *
 * Two orders match when they sit on opposite pools and their prices sum to >= 100¢,
 * minting a complete set ($1.00 collateral split between the two buyers).
 */
@Serializable
data class Order(
    val id: Uuid = Uuid.random(),
    val userId: Uuid,
    val eventId: Uuid,
    val marketPoolId: Uuid,
    val price: Int,                       // limit price in cents per share (1..99)
    val quantity: Long,                   // shares requested
    val filledQuantity: Long = 0L,
    val status: OrderStatus = OrderStatus.open,
    val createdAt: Instant = Clock.System.now(),
    val updatedAt: Instant = Clock.System.now()
) {
    val remainingQuantity: Long get() = quantity - filledQuantity
}

@Serializable
data class PlaceOrderResult(
    val order: Order,
    val trades: List<Trade>,
    /** Cash returned to the user from complete sets that auto-merged during this fill. */
    val mergeCredited: Long = 0L
)
