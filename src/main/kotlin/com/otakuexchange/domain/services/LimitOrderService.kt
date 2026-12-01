package com.otakuexchange.domain.services

import com.otakuexchange.domain.event.EventStatus
import com.otakuexchange.domain.orders.Order
import com.otakuexchange.domain.orders.PlaceOrderResult
import com.otakuexchange.domain.repositories.IEventRepository
import com.otakuexchange.domain.repositories.IUserRepository
import com.otakuexchange.domain.repositories.orders.IOrderRepository
import com.otakuexchange.domain.repositories.parimutuel.IMarketPoolRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid

/**
 * Validates and orchestrates limit-order placement for binary events. The
 * atomic matching/escrow work lives in [IOrderRepository.place]; this layer
 * only enforces the business rules around it.
 */
class LimitOrderService(
    private val orderRepository: IOrderRepository,
    private val marketPoolRepository: IMarketPoolRepository,
    private val eventRepository: IEventRepository,
    private val userRepository: IUserRepository
) {
    companion object {
        const val MIN_PRICE = 1   // cents
        const val MAX_PRICE = 99  // cents
    }

    suspend fun placeOrder(userId: Uuid, marketPoolId: Uuid, price: Int, quantity: Long): PlaceOrderResult {
        require(price in MIN_PRICE..MAX_PRICE) { "Price must be between $MIN_PRICE and $MAX_PRICE cents" }
        require(quantity > 0L) { "Quantity must be greater than 0" }

        val pool = withContext(Dispatchers.IO) { marketPoolRepository.getById(marketPoolId) }
            ?: error("Market pool $marketPoolId not found")

        val event = withContext(Dispatchers.IO) { eventRepository.getById(pool.eventId, null) }
            ?: error("Event ${pool.eventId} not found")
        check(event.status in listOf(EventStatus.open, EventStatus.hidden)) { "Event is not open for trading" }

        val pools = withContext(Dispatchers.IO) { marketPoolRepository.getByEventId(pool.eventId) }
        require(pools.size == 2) { "Limit orders are only supported for binary (two-pool) events" }

        val user = withContext(Dispatchers.IO) { userRepository.findById(userId) }
            ?: error("User $userId not found")
        check(user.availableBalance >= price.toLong() * quantity) { "Insufficient balance" }

        return withContext(Dispatchers.IO) {
            orderRepository.place(
                Order(
                    userId       = userId,
                    eventId      = pool.eventId,
                    marketPoolId = marketPoolId,
                    price        = price,
                    quantity     = quantity
                )
            )
        }
    }

    /**
     * Place an immediate-or-cancel order: fill against resting orders right now and
     * drop (refund) any unfilled remainder instead of leaving it resting. Same
     * validation as [placeOrder]; only the matching behaviour differs.
     */
    suspend fun placeFillOnlyOrder(userId: Uuid, marketPoolId: Uuid, price: Int, quantity: Long): PlaceOrderResult {
        require(price in MIN_PRICE..MAX_PRICE) { "Price must be between $MIN_PRICE and $MAX_PRICE cents" }
        require(quantity > 0L) { "Quantity must be greater than 0" }

        val pool = withContext(Dispatchers.IO) { marketPoolRepository.getById(marketPoolId) }
            ?: error("Market pool $marketPoolId not found")

        val event = withContext(Dispatchers.IO) { eventRepository.getById(pool.eventId, null) }
            ?: error("Event ${pool.eventId} not found")
        check(event.status in listOf(EventStatus.open, EventStatus.hidden)) { "Event is not open for trading" }

        val pools = withContext(Dispatchers.IO) { marketPoolRepository.getByEventId(pool.eventId) }
        require(pools.size == 2) { "Limit orders are only supported for binary (two-pool) events" }

        val user = withContext(Dispatchers.IO) { userRepository.findById(userId) }
            ?: error("User $userId not found")
        check(user.availableBalance >= price.toLong() * quantity) { "Insufficient balance" }

        return withContext(Dispatchers.IO) {
            orderRepository.placeFillOnly(
                Order(
                    userId       = userId,
                    eventId      = pool.eventId,
                    marketPoolId = marketPoolId,
                    price        = price,
                    quantity     = quantity
                )
            )
        }
    }

    suspend fun cancelOrder(orderId: Uuid, userId: Uuid): Order? =
        withContext(Dispatchers.IO) { orderRepository.cancel(orderId, userId) }

    suspend fun settleEvent(eventId: Uuid, winningPoolId: Uuid) {
        val pools = withContext(Dispatchers.IO) { marketPoolRepository.getByEventId(eventId) }
        require(pools.size == 2) { "Settlement only applies to binary (two-pool) events" }
        require(pools.any { it.id == winningPoolId }) { "Pool $winningPoolId does not belong to event $eventId" }
        withContext(Dispatchers.IO) { orderRepository.settleEvent(eventId, winningPoolId) }
    }
}
