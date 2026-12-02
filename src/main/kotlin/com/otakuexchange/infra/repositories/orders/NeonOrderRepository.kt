package com.otakuexchange.infra.repositories.orders

import com.otakuexchange.domain.orders.Order
import com.otakuexchange.domain.orders.OrderStatus
import com.otakuexchange.domain.orders.PlaceOrderResult
import com.otakuexchange.domain.orders.Trade
import com.otakuexchange.domain.repositories.orders.IOrderRepository
import com.otakuexchange.domain.event.EventStatus
import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.UserTable
import com.otakuexchange.infra.tables.orders.OrderTable
import com.otakuexchange.infra.tables.orders.PositionTable
import com.otakuexchange.infra.tables.orders.TradeTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.minus
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.plus
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Order book + matching engine for binary (two-pool) events.
 *
 * Every order is a *buy* of one pool; the chosen pool is the direction. A new
 * order matches resting orders on the **opposite** pool whose prices cross
 * (incoming.price + resting.price >= 100). Each matched share mints a complete
 * set: 100¢ of collateral sourced from the two buyers, who each receive one
 * share of their chosen pool.
 *
 * Escrow uses [UserTable.lockedBalance]: cost is locked on placement, consumed
 * on fill (with price-improvement surplus released back), and released on cancel.
 * When a user comes to hold shares in both pools of an event, the overlap
 * auto-merges back into cash (100¢ per set) — this is how positions are exited.
 *
 * The whole place/match/settle flow runs in a single REPEATABLE READ transaction
 * so balances, orders, positions and trades stay mutually consistent.
 */
class NeonOrderRepository : IOrderRepository {

    private val openStatuses = listOf(OrderStatus.open.name, OrderStatus.partially_filled.name)

    override suspend fun place(order: Order): PlaceOrderResult = transaction {
        matchOrder(order, fillOnly = false)
    }

    override suspend fun placeFillOnly(order: Order): PlaceOrderResult = transaction {
        matchOrder(order, fillOnly = true)
    }

    /**
     * Insert [order], escrow its cost, and match it against resting opposite-pool
     * orders. When [fillOnly] is true (immediate-or-cancel) the unfilled remainder
     * is refunded and the order is closed (`filled`/`cancelled`) rather than left
     * resting on the book. Runs inside the caller's transaction.
     */
    private fun matchOrder(order: Order, fillOnly: Boolean): PlaceOrderResult {
        val now = Clock.System.now()
        val cost = order.price.toLong() * order.quantity

        if (!lockFunds(order.userId, cost)) error("Insufficient balance")

        OrderTable.insert {
            it[id]             = order.id
            it[userId]         = order.userId
            it[eventId]        = order.eventId
            it[marketPoolId]   = order.marketPoolId
            it[price]          = order.price
            it[quantity]       = order.quantity
            it[filledQuantity] = 0L
            it[status]         = OrderStatus.open.name
            it[createdAt]      = order.createdAt
            it[updatedAt]      = order.updatedAt
        }

        var remaining = order.quantity
        val trades = mutableListOf<Trade>()
        var mergeCredited = 0L

        // Resting orders on the opposite pool that cross our price. Best execution
        // for the taker = highest maker price first (taker pays 100 - makerPrice),
        // ties broken by oldest first (time priority). The taker's own resting orders
        // are skipped: self-trades would create fake volume and move the last price.
        val resting = OrderTable.selectAll()
            .where {
                (OrderTable.eventId eq order.eventId) and
                    (OrderTable.userId neq order.userId) and
                    (OrderTable.marketPoolId neq order.marketPoolId) and
                    (OrderTable.status inList openStatuses) and
                    (OrderTable.price greaterEq (100 - order.price))
            }
            .orderBy(OrderTable.price to SortOrder.DESC, OrderTable.createdAt to SortOrder.ASC)
            .map { it.toOrder() }

        for (maker in resting) {
            if (remaining <= 0L) break
            val makerRemaining = maker.remainingQuantity
            if (makerRemaining <= 0L) continue

            val fillQty    = minOf(remaining, makerRemaining)
            val makerPrice = maker.price
            val takerPrice = 100 - makerPrice           // <= order.price by the crossing condition

            // Settle escrow for this fill.
            consumeFunds(maker.userId, makerPrice.toLong() * fillQty)
            consumeFunds(order.userId, takerPrice.toLong() * fillQty)
            // Taker locked order.price/share but only pays takerPrice — release the surplus.
            releaseFunds(order.userId, (order.price - takerPrice).toLong() * fillQty)

            // Advance the resting (maker) order.
            val makerFilled = maker.filledQuantity + fillQty
            OrderTable.update({ OrderTable.id eq maker.id }) {
                it[filledQuantity] = makerFilled
                it[status] = (if (makerFilled >= maker.quantity) OrderStatus.filled else OrderStatus.partially_filled).name
                it[updatedAt] = now
            }

            // Credit shares to both sides and merge any complete sets into cash.
            // mergeCredited is reported to the taker, so only count the taker's redemption.
            addSharesAndMerge(maker.userId, order.eventId, maker.marketPoolId, fillQty, makerPrice, now)
            mergeCredited += addSharesAndMerge(order.userId, order.eventId, order.marketPoolId, fillQty, takerPrice, now)

            val trade = Trade(
                eventId      = order.eventId,
                makerOrderId = maker.id,
                takerOrderId = order.id,
                makerUserId  = maker.userId,
                takerUserId  = order.userId,
                makerPoolId  = maker.marketPoolId,
                takerPoolId  = order.marketPoolId,
                makerPrice   = makerPrice,
                takerPrice   = takerPrice,
                quantity     = fillQty,
                createdAt    = now
            )
            insertTrade(trade)
            trades += trade

            remaining -= fillQty
        }

        val filledQty = order.quantity - remaining
        val finalStatus = if (fillOnly) {
            // Immediate-or-cancel: never rest. Refund whatever didn't fill and close
            // the order so it can't appear on the book or be matched later.
            if (remaining > 0L) releaseFunds(order.userId, order.price.toLong() * remaining)
            if (remaining <= 0L) OrderStatus.filled else OrderStatus.cancelled
        } else {
            when {
                remaining <= 0L -> OrderStatus.filled
                filledQty > 0L  -> OrderStatus.partially_filled
                else            -> OrderStatus.open
            }
        }
        OrderTable.update({ OrderTable.id eq order.id }) {
            it[filledQuantity] = filledQty
            it[status] = finalStatus.name
            it[updatedAt] = now
        }

        return PlaceOrderResult(
            order = order.copy(filledQuantity = filledQty, status = finalStatus, updatedAt = now),
            trades = trades,
            mergeCredited = mergeCredited
        )
    }

    override suspend fun cancel(orderId: Uuid, userId: Uuid): Order? = transaction {
        val existing = OrderTable.selectAll()
            .where { OrderTable.id eq orderId }
            .singleOrNull()
            ?.toOrder()
            ?: return@transaction null

        require(existing.userId == userId) { "Order does not belong to user" }
        if (existing.status == OrderStatus.filled || existing.status == OrderStatus.cancelled) {
            return@transaction existing
        }

        releaseFunds(userId, existing.price.toLong() * existing.remainingQuantity)
        val now = Clock.System.now()
        OrderTable.update({ OrderTable.id eq orderId }) {
            it[status] = OrderStatus.cancelled.name
            it[updatedAt] = now
        }
        existing.copy(status = OrderStatus.cancelled, updatedAt = now)
    }

    override suspend fun getById(id: Uuid): Order? = transaction {
        OrderTable.selectAll().where { OrderTable.id eq id }.singleOrNull()?.toOrder()
    }

    override suspend fun getByUserId(userId: Uuid): List<Order> = transaction {
        OrderTable.selectAll()
            .where { OrderTable.userId eq userId }
            .orderBy(OrderTable.createdAt, SortOrder.DESC)
            .map { it.toOrder() }
    }

    override suspend fun getOpenByEventId(eventId: Uuid): List<Order> = transaction {
        OrderTable.selectAll()
            .where { (OrderTable.eventId eq eventId) and (OrderTable.status inList openStatuses) }
            .orderBy(OrderTable.price to SortOrder.DESC, OrderTable.createdAt to SortOrder.ASC)
            .map { it.toOrder() }
    }

    override suspend fun settleEvent(eventId: Uuid, winningPoolId: Uuid) {
        transaction {
            val now = Clock.System.now()

            // Cancel & refund any resting orders.
            OrderTable.selectAll()
                .where { (OrderTable.eventId eq eventId) and (OrderTable.status inList openStatuses) }
                .map { it.toOrder() }
                .forEach { o ->
                    releaseFunds(o.userId, o.price.toLong() * o.remainingQuantity)
                    OrderTable.update({ OrderTable.id eq o.id }) {
                        it[status] = OrderStatus.cancelled.name
                        it[updatedAt] = now
                    }
                }

            // Pay winners 100¢ per share.
            PositionTable.selectAll()
                .where {
                    (PositionTable.eventId eq eventId) and
                        (PositionTable.marketPoolId eq winningPoolId) and
                        (PositionTable.quantity greater 0L)
                }
                .map { it[PositionTable.userId] to it[PositionTable.quantity] }
                .forEach { (uid, qty) -> creditFunds(uid, qty * 100L) }

            // Winners paid, losers expire worthless — clear all positions for the event.
            PositionTable.update({ PositionTable.eventId eq eventId }) {
                it[quantity] = 0L
                it[updatedAt] = now
            }

            // Close the market in the same transaction so no order can be placed
            // (and matched) after settlement: placement only accepts open/hidden events.
            MarketPoolTable.update({ MarketPoolTable.id eq winningPoolId }) {
                it[isWinner] = true
                it[updatedAt] = now
            }
            EventTable.update({ EventTable.id eq eventId }) {
                it[status] = EventStatus.resolved.name
            }
        }
    }

    override suspend fun voidEvent(eventId: Uuid) {
        transaction { voidEventInCurrentTransaction(eventId) }
    }

    /**
     * Void the order market for [eventId] inside the caller's transaction:
     * cancel resting orders (releasing escrow) and refund every remaining share
     * at the price its holder paid (quantity * avgPrice). Shares already merged
     * into cash were paid out at the time and are not touched. Does not change
     * the event's status; the caller owns that.
     */
    fun voidEventInCurrentTransaction(eventId: Uuid) {
        val now = Clock.System.now()

        OrderTable.selectAll()
            .where { (OrderTable.eventId eq eventId) and (OrderTable.status inList openStatuses) }
            .map { it.toOrder() }
            .forEach { o ->
                releaseFunds(o.userId, o.price.toLong() * o.remainingQuantity)
                OrderTable.update({ OrderTable.id eq o.id }) {
                    it[status] = OrderStatus.cancelled.name
                    it[updatedAt] = now
                }
            }

        PositionTable.selectAll()
            .where { (PositionTable.eventId eq eventId) and (PositionTable.quantity greater 0L) }
            .map { Triple(it[PositionTable.userId], it[PositionTable.quantity], it[PositionTable.avgPrice]) }
            .forEach { (uid, qty, avg) -> creditFunds(uid, qty * avg.toLong()) }

        PositionTable.update({ PositionTable.eventId eq eventId }) {
            it[quantity] = 0L
            it[updatedAt] = now
        }
    }

    // --- escrow helpers (run inside the caller's transaction) ---

    /** Reserve [amount] of the user's available balance. Returns false if insufficient. */
    private fun lockFunds(userId: Uuid, amount: Long): Boolean {
        if (amount <= 0L) return true
        val row = UserTable.selectAll().where { UserTable.id eq userId }.singleOrNull() ?: return false
        val available = row[UserTable.balance] - row[UserTable.lockedBalance]
        if (available < amount) return false
        UserTable.update({ UserTable.id eq userId }) {
            it[lockedBalance] = UserTable.lockedBalance + amount
        }
        return true
    }

    /** Release a reservation back to available balance (cancel / price-improvement / refund). */
    private fun releaseFunds(userId: Uuid, amount: Long) {
        if (amount <= 0L) return
        UserTable.update({ UserTable.id eq userId }) {
            it[lockedBalance] = UserTable.lockedBalance - amount
        }
    }

    /** Spend reserved funds: money leaves the account (drops both balance and locked). */
    private fun consumeFunds(userId: Uuid, amount: Long) {
        if (amount <= 0L) return
        UserTable.update({ UserTable.id eq userId }) {
            it[balance] = UserTable.balance - amount
            it[lockedBalance] = UserTable.lockedBalance - amount
        }
    }

    /** Add cash to balance (set-merge redemption / settlement payout). */
    private fun creditFunds(userId: Uuid, amount: Long) {
        if (amount <= 0L) return
        UserTable.update({ UserTable.id eq userId }) {
            it[balance] = UserTable.balance + amount
        }
    }

    /**
     * Add [addQty] shares of [poolId] to the user's position (updating the weighted
     * average price), then redeem any complete sets against the opposite pool of a
     * binary event. Returns cash credited from redeemed sets.
     */
    private fun addSharesAndMerge(
        userId: Uuid,
        eventId: Uuid,
        poolId: Uuid,
        addQty: Long,
        pricePaid: Int,
        now: Instant
    ): Long {
        val existing = PositionTable.selectAll()
            .where { (PositionTable.userId eq userId) and (PositionTable.marketPoolId eq poolId) }
            .singleOrNull()

        if (existing == null) {
            PositionTable.insert {
                it[id]           = Uuid.random()
                it[PositionTable.userId]       = userId
                it[PositionTable.eventId]      = eventId
                it[PositionTable.marketPoolId] = poolId
                it[quantity]     = addQty
                it[avgPrice]     = pricePaid
                it[createdAt]    = now
                it[updatedAt]    = now
            }
        } else {
            val oldQty = existing[PositionTable.quantity]
            val oldAvg = existing[PositionTable.avgPrice]
            val newQty = oldQty + addQty
            val newAvg = if (newQty > 0L) ((oldQty * oldAvg + addQty * pricePaid) / newQty).toInt() else 0
            PositionTable.update({ (PositionTable.userId eq userId) and (PositionTable.marketPoolId eq poolId) }) {
                it[quantity] = newQty
                it[avgPrice] = newAvg
                it[updatedAt] = now
            }
        }

        // Complete-set redemption only applies to binary (exactly two pool) events.
        val poolIds = MarketPoolTable.selectAll()
            .where { MarketPoolTable.eventId eq eventId }
            .map { it[MarketPoolTable.id] }
        if (poolIds.size != 2) return 0L
        val oppositePoolId = poolIds.first { it != poolId }

        val thisQty = quantityOf(userId, poolId)
        val oppQty = quantityOf(userId, oppositePoolId)
        val sets = minOf(thisQty, oppQty)
        if (sets <= 0L) return 0L

        PositionTable.update({ (PositionTable.userId eq userId) and (PositionTable.marketPoolId eq poolId) }) {
            it[quantity] = thisQty - sets
            it[updatedAt] = now
        }
        PositionTable.update({ (PositionTable.userId eq userId) and (PositionTable.marketPoolId eq oppositePoolId) }) {
            it[quantity] = oppQty - sets
            it[updatedAt] = now
        }
        val credited = sets * 100L
        creditFunds(userId, credited)
        return credited
    }

    private fun quantityOf(userId: Uuid, poolId: Uuid): Long =
        PositionTable.selectAll()
            .where { (PositionTable.userId eq userId) and (PositionTable.marketPoolId eq poolId) }
            .singleOrNull()
            ?.get(PositionTable.quantity)
            ?: 0L

    private fun insertTrade(t: Trade) {
        TradeTable.insert {
            it[id]           = t.id
            it[eventId]      = t.eventId
            it[makerOrderId] = t.makerOrderId
            it[takerOrderId] = t.takerOrderId
            it[makerUserId]  = t.makerUserId
            it[takerUserId]  = t.takerUserId
            it[makerPoolId]  = t.makerPoolId
            it[takerPoolId]  = t.takerPoolId
            it[makerPrice]   = t.makerPrice
            it[takerPrice]   = t.takerPrice
            it[quantity]     = t.quantity
            it[createdAt]    = t.createdAt
        }
    }

    private fun ResultRow.toOrder() = Order(
        id             = this[OrderTable.id],
        userId         = this[OrderTable.userId],
        eventId        = this[OrderTable.eventId],
        marketPoolId   = this[OrderTable.marketPoolId],
        price          = this[OrderTable.price],
        quantity       = this[OrderTable.quantity],
        filledQuantity = this[OrderTable.filledQuantity],
        status         = OrderStatus.valueOf(this[OrderTable.status]),
        createdAt      = this[OrderTable.createdAt],
        updatedAt      = this[OrderTable.updatedAt]
    )
}
