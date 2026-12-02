package com.otakuexchange.domain.repositories.orders

import com.otakuexchange.domain.orders.Order
import com.otakuexchange.domain.orders.PlaceOrderResult
import kotlin.uuid.Uuid

interface IOrderRepository {
    /**
     * Atomically inserts the order, escrows its cost, matches it against resting
     * orders on the opposite pool (complementary matching), updates positions,
     * records trades, and auto-merges any complete sets. All in one transaction.
     */
    suspend fun place(order: Order): PlaceOrderResult

    /**
     * Immediate-or-cancel variant of [place]: matches against resting orders right
     * now, then closes the order. Any unfilled remainder is refunded rather than
     * left resting on the book, so the order never appears in the order book.
     */
    suspend fun placeFillOnly(order: Order): PlaceOrderResult

    /** Cancel an open/partially-filled order and release its remaining escrow. */
    suspend fun cancel(orderId: Uuid, userId: Uuid): Order?

    suspend fun getById(id: Uuid): Order?

    /** All orders a user has placed, newest first. */
    suspend fun getByUserId(userId: Uuid): List<Order>

    /** Open and partially-filled orders for an event (used to build the order book). */
    suspend fun getOpenByEventId(eventId: Uuid): List<Order>

    /**
     * Settle a resolved binary event: pay 100¢ per share to holders of the
     * winning pool, expire losing shares, and cancel/refund any open orders.
     * Also marks the winning pool and sets the event to `resolved`, so no further
     * orders can be placed. Safe to call more than once (positions are zeroed).
     */
    suspend fun settleEvent(eventId: Uuid, winningPoolId: Uuid)

    /**
     * Void a cancelled event's order market: cancel/refund resting orders and
     * refund remaining shares at their average cost. Leaves event status alone.
     */
    suspend fun voidEvent(eventId: Uuid)
}
