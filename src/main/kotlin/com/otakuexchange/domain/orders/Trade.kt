package com.otakuexchange.domain.orders

import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * A single fill between two opposing orders. The maker is the resting order;
 * the taker is the incoming order that crossed the book. The maker pays
 * [makerPrice] cents per share and the taker pays [takerPrice] = 100 - makerPrice,
 * so the two contributions mint one complete set per share.
 */
@Serializable
data class Trade(
    val id: Uuid = Uuid.random(),
    val eventId: Uuid,
    val makerOrderId: Uuid,
    val takerOrderId: Uuid,
    val makerUserId: Uuid,
    val takerUserId: Uuid,
    val makerPoolId: Uuid,
    val takerPoolId: Uuid,
    val makerPrice: Int,
    val takerPrice: Int,
    val quantity: Long,
    val createdAt: Instant = Clock.System.now()
)
