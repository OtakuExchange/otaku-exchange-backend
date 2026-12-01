package com.otakuexchange.application.controllers

import com.otakuexchange.domain.orders.OrderStatus
import com.otakuexchange.domain.orders.Position
import com.otakuexchange.domain.repositories.IUserRepository
import com.otakuexchange.domain.repositories.orders.IOrderRepository
import com.otakuexchange.domain.repositories.orders.IPositionRepository
import com.otakuexchange.domain.repositories.orders.ITradeRepository
import com.otakuexchange.domain.services.LimitOrderService
import com.otakuexchange.domain.user.AuthProvider
import com.otakuexchange.domain.user.User
import io.github.cdimascio.dotenv.dotenv
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class PlaceOrderRequest(
    val marketPoolId: Uuid,
    val price: Int,
    val quantity: Long,
    /**
     * Immediate-or-cancel: fill against resting orders right now and drop (refund)
     * any unfilled remainder instead of leaving it resting on the book. Defaults to
     * false, i.e. a normal limit order that rests for the unfilled portion.
     */
    val onlyFill: Boolean = false
)

@Serializable
data class SettleEventRequest(val winningPoolId: Uuid)

@Serializable
data class OrderBookLevel(val price: Int, val quantity: Long)

@Serializable
data class PoolOrderBook(val marketPoolId: Uuid, val levels: List<OrderBookLevel>)

@Serializable
data class PositionWithMarket(
    val position: Position,
    /** Last traded price (cents/share) on this pool, or null if it has never traded. */
    val lastTradedPrice: Int?,
    /** quantity * lastTradedPrice, in cents — current market value, or null if no trade yet. */
    val marketValue: Long?
)

class LimitOrderController(
    private val limitOrderService: LimitOrderService,
    private val orderRepository: IOrderRepository,
    private val positionRepository: IPositionRepository,
    private val tradeRepository: ITradeRepository,
    private val userRepository: IUserRepository
) : IRouteController {

    private val devUserId: String? = runCatching {
        System.getenv("DEV_USER_ID") ?: dotenv()["DEV_USER_ID"]
    }.getOrNull()

    private suspend fun resolveUser(call: ApplicationCall): User? {
        if (devUserId != null && call.principal<UserIdPrincipal>()?.name == "dev") {
            return userRepository.findById(Uuid.parse(devUserId))
        }
        val clerkId = call.principal<JWTPrincipal>()?.payload?.subject ?: return null
        return userRepository.findByProviderUserId(clerkId, AuthProvider.CLERK)
    }

    override fun registerRoutes(route: Route) {

        // GET /events/{eventId}/orderbook — open resting orders per pool, aggregated by price.
        //
        // Optional query param `excludeMine=true`: hides the requesting user's own resting
        // orders (you can't fill your own orders). Requires a valid token to know who you
        // are; with no token, or `excludeMine` absent/false, the whole book is returned.
        route.get("/events/{eventId}/orderbook") {
            val eventId = parseUuid(call, "eventId") ?: return@get
            val excludeMine = call.request.queryParameters["excludeMine"]?.toBooleanStrictOrNull() ?: false
            val excludeUserId = if (excludeMine) resolveUser(call)?.id else null
            val open = orderRepository.getOpenByEventId(eventId)
                .filter { excludeUserId == null || it.userId != excludeUserId }
            val book = open
                .groupBy { it.marketPoolId }
                .map { (poolId, orders) ->
                    val levels = orders
                        .groupBy { it.price }
                        .map { (price, group) -> OrderBookLevel(price, group.sumOf { it.remainingQuantity }) }
                        .sortedByDescending { it.price }
                    PoolOrderBook(poolId, levels)
                }
            call.respond(book)
        }

        // GET /events/{eventId}/trades — trade history for an event.
        route.get("/events/{eventId}/trades") {
            val eventId = parseUuid(call, "eventId") ?: return@get
            call.respond(tradeRepository.getByEventId(eventId))
        }
    }

    override fun registerProtectedRoutes(route: Route) {

        // POST /orders — place a limit order on one pool of a binary event. Pass
        // `onlyFill: true` for immediate-or-cancel (fill now, refund any remainder
        // instead of resting it on the book).
        route.post("/orders") {
            val user = resolveUser(call)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, "User not found")
            val body = call.receive<PlaceOrderRequest>()

            val result = runCatching {
                if (body.onlyFill) {
                    limitOrderService.placeFillOnlyOrder(user.id, body.marketPoolId, body.price, body.quantity)
                } else {
                    limitOrderService.placeOrder(user.id, body.marketPoolId, body.price, body.quantity)
                }
            }.getOrElse { e ->
                val msg = e.message ?: "Failed to place order"
                val status = if (msg == "Insufficient balance") HttpStatusCode.PaymentRequired
                             else HttpStatusCode.BadRequest
                return@post call.respond(status, msg)
            }
            call.respond(HttpStatusCode.Created, result)
        }

        // DELETE /orders/{orderId} — cancel a resting order, releasing escrow.
        route.delete("/orders/{orderId}") {
            val user = resolveUser(call)
                ?: return@delete call.respond(HttpStatusCode.Unauthorized, "User not found")
            val orderId = parseUuid(call, "orderId") ?: return@delete

            val cancelled = runCatching {
                limitOrderService.cancelOrder(orderId, user.id)
            }.getOrElse { e ->
                return@delete call.respond(HttpStatusCode.BadRequest, e.message ?: "Failed to cancel order")
            } ?: return@delete call.respond(HttpStatusCode.NotFound, "Order not found")

            call.respond(HttpStatusCode.OK, cancelled)
        }

        // GET /orders/me — the caller's orders. Pass `openOnly=true` to return only
        // orders still resting on the book (open / partially filled); defaults to all.
        route.get("/orders/me") {
            val user = resolveUser(call)
                ?: return@get call.respond(HttpStatusCode.Unauthorized, "User not found")
            val openOnly = call.request.queryParameters["openOnly"]?.toBooleanStrictOrNull() ?: false
            val orders = orderRepository.getByUserId(user.id)
                .filter { !openOnly || it.status == OrderStatus.open || it.status == OrderStatus.partially_filled }
            call.respond(orders)
        }

        // GET /positions/me — the caller's open share positions, each enriched with the
        // pool's last traded price and current market value (position vs. market).
        route.get("/positions/me") {
            val user = resolveUser(call)
                ?: return@get call.respond(HttpStatusCode.Unauthorized, "User not found")
            val positions = positionRepository.getByUserId(user.id)
            val lastPrices = tradeRepository.getLastTradedPrices(positions.map { it.marketPoolId })
            val enriched = positions.map { p ->
                val last = lastPrices[p.marketPoolId]
                PositionWithMarket(
                    position = p,
                    lastTradedPrice = last,
                    marketValue = last?.let { it.toLong() * p.quantity }
                )
            }
            call.respond(enriched)
        }

        // GET /trades/me — the caller's fills.
        route.get("/trades/me") {
            val user = resolveUser(call)
                ?: return@get call.respond(HttpStatusCode.Unauthorized, "User not found")
            call.respond(tradeRepository.getByUserId(user.id))
        }

        // POST /events/{eventId}/settle-orders — admin: settle a resolved binary order market.
        route.post("/events/{eventId}/settle-orders") {
            val user = resolveUser(call)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, "User not found")
            if (!user.isAdmin) return@post call.respond(HttpStatusCode.Forbidden, "Admin only")

            val eventId = parseUuid(call, "eventId") ?: return@post
            val body = call.receive<SettleEventRequest>()

            runCatching {
                limitOrderService.settleEvent(eventId, body.winningPoolId)
            }.getOrElse { e ->
                return@post call.respond(HttpStatusCode.BadRequest, e.message ?: "Settlement failed")
            }
            call.respond(HttpStatusCode.OK, mapOf("settled" to true))
        }
    }

    private suspend fun parseUuid(call: ApplicationCall, param: String): Uuid? = try {
        Uuid.parse(call.parameters[param] ?: "")
    } catch (e: Exception) {
        call.respond(HttpStatusCode.BadRequest, "Invalid $param")
        null
    }
}
