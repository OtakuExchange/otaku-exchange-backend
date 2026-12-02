package com.otakuexchange.infra.repositories

import com.otakuexchange.domain.BalanceTransactionType
import com.otakuexchange.domain.event.EventStatus
import com.otakuexchange.domain.repositories.IEventSettlementRepository
import com.otakuexchange.domain.repositories.VoidResult
import com.otakuexchange.infra.repositories.orders.NeonOrderRepository
import com.otakuexchange.infra.tables.BalanceTransactionTable
import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.JobLeaseTable
import com.otakuexchange.infra.tables.UserTable
import com.otakuexchange.infra.tables.parimutuel.FirstStakeBonusTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import com.otakuexchange.infra.tables.parimutuel.StakeTable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.notInList
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.plus
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.uuid.Uuid

class NeonEventSettlementRepository(
    // Stateless; used only for its in-transaction order-book void.
    private val orderRepository: NeonOrderRepository = NeonOrderRepository()
) : IEventSettlementRepository {

    private val finalStatuses = listOf(EventStatus.resolved.name, EventStatus.closed.name)

    override suspend fun voidEvent(eventId: Uuid): VoidResult? = transaction {
        // Claim first: only the caller that flips the status refunds anything.
        val claimed = EventTable.update({ (EventTable.id eq eventId) and (EventTable.status notInList finalStatuses) }) {
            it[status] = EventStatus.closed.name
        }
        if (claimed == 0) return@transaction null

        val poolIds = MarketPoolTable.selectAll()
            .where { MarketPoolTable.eventId eq eventId }
            .map { it[MarketPoolTable.id] }

        // Total staked per user across the event's pools (includes any bonus).
        val stakedByUser = if (poolIds.isEmpty()) emptyMap() else StakeTable.selectAll()
            .where { StakeTable.marketPoolId inList poolIds }
            .groupBy({ it[StakeTable.userId] }, { it[StakeTable.amount] })
            .mapValues { (_, amounts) -> amounts.sum() }

        val bonusByUser = FirstStakeBonusTable.selectAll()
            .where { FirstStakeBonusTable.eventId eq eventId }
            .associate { it[FirstStakeBonusTable.userId] to it[FirstStakeBonusTable.bonus] }

        val now = Clock.System.now()
        val refunds = stakedByUser
            .mapValues { (userId, staked) -> (staked - (bonusByUser[userId] ?: 0L)).coerceAtLeast(0L) }
            .filterValues { it > 0L }

        refunds.forEach { (userId, amount) ->
            UserTable.update({ UserTable.id eq userId }) {
                it[balance] = UserTable.balance + amount
            }
            val balanceAfter = UserTable.selectAll().where { UserTable.id eq userId }.single()[UserTable.balance]
            BalanceTransactionTable.insert {
                it[id]          = Uuid.random()
                it[BalanceTransactionTable.userId] = userId
                it[BalanceTransactionTable.amount] = amount
                it[balance]     = balanceAfter
                it[type]        = BalanceTransactionType.REFUND.name
                it[referenceId] = eventId
                it[createdAt]   = now
            }
        }

        orderRepository.voidEventInCurrentTransaction(eventId)

        VoidResult(eventId, refunds)
    }

    override suspend fun claimForResolution(eventId: Uuid): Boolean = transaction {
        EventTable.update({ (EventTable.id eq eventId) and (EventTable.status notInList finalStatuses) }) {
            it[status] = EventStatus.resolved.name
        } > 0
    }

    override suspend fun tryAcquireLease(name: String, owner: String, ttl: Duration): Boolean = transaction {
        val now = Clock.System.now()
        val until = now + ttl
        val inserted = JobLeaseTable.insertIgnore {
            it[JobLeaseTable.name]      = name
            it[JobLeaseTable.owner]     = owner
            it[JobLeaseTable.expiresAt] = until
        }.insertedCount > 0
        if (inserted) return@transaction true

        // Renew our own lease, or take over one that has expired.
        JobLeaseTable.update({
            (JobLeaseTable.name eq name) and
                ((JobLeaseTable.owner eq owner) or (JobLeaseTable.expiresAt less now))
        }) {
            it[JobLeaseTable.owner]     = owner
            it[JobLeaseTable.expiresAt] = until
        } > 0
    }
}
