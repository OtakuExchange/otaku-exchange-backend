package com.otakuexchange.domain.repositories

import kotlin.time.Duration
import kotlin.uuid.Uuid

/** Outcome of voiding an event: who got how much back (cents). */
data class VoidResult(
    val eventId: Uuid,
    /** Stake refunds per user, net of any first-stake bonus (house money is not refunded). */
    val stakeRefunds: Map<Uuid, Long>
)

/**
 * Atomic, idempotent settlement operations used by automated jobs, where a
 * double payout must be impossible even if a job runs twice.
 */
interface IEventSettlementRepository {
    /**
     * Cancel an event and refund everyone, in one transaction: stakes are
     * refunded (minus first-stake bonus), resting limit orders are cancelled and
     * remaining shares refunded at cost, and the event moves to `closed`.
     * Returns null, changing nothing, if the event is already resolved or closed.
     */
    suspend fun voidEvent(eventId: Uuid): VoidResult?

    /**
     * Atomically mark an unresolved event as `resolved`. Returns true only for
     * the single caller that made the transition, so payouts run at most once.
     */
    suspend fun claimForResolution(eventId: Uuid): Boolean

    /**
     * Take or renew the lease [name] for [owner] for [ttl]. Returns true if
     * [owner] now holds it, false if another owner holds an unexpired lease.
     */
    suspend fun tryAcquireLease(name: String, owner: String, ttl: Duration): Boolean
}
