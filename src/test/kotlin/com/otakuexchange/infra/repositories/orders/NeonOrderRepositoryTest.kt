package com.otakuexchange.repositories.orders

import com.otakuexchange.domain.orders.Order
import com.otakuexchange.domain.orders.OrderStatus
import com.otakuexchange.infra.repositories.orders.NeonOrderRepository
import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.UserTable
import com.otakuexchange.infra.tables.orders.PositionTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import com.otakuexchange.testutil.PostgresTestDb
import com.otakuexchange.testutil.Seed
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@Testcontainers(disabledWithoutDocker = true)
class NeonOrderRepositoryTest {
    private val repo = NeonOrderRepository()

    companion object {
        class KPostgres(imageName: DockerImageName) : PostgreSQLContainer<KPostgres>(imageName)

        @Container
        @JvmField
        val postgres = KPostgres(DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("otaku_exchange_test")
            .withUsername("test")
            .withPassword("test")

        private lateinit var db: Database

        private val topicId = Uuid.parse("00000000-0000-0000-0000-000000000001")
        private val eventId = Uuid.parse("00000000-0000-0000-0000-000000000002")
        private val user1Id = Uuid.parse("00000000-0000-0000-0000-000000000010")
        private val user2Id = Uuid.parse("00000000-0000-0000-0000-000000000011")
        private val user3Id = Uuid.parse("00000000-0000-0000-0000-000000000012")
        private val poolAId = Uuid.parse("00000000-0000-0000-0000-000000000100")
        private val poolBId = Uuid.parse("00000000-0000-0000-0000-000000000101")

        @BeforeAll
        @JvmStatic
        fun setupDb() {
            db = PostgresTestDb.connect(postgres)
            PostgresTestDb.createSchema(db)
        }
    }

    @BeforeEach
    fun cleanDb() {
        PostgresTestDb.truncateAll(db)
        Seed.topic(db, id = topicId)
        Seed.event(db, id = eventId, topicId = topicId)
        Seed.user(db, id = user1Id, username = "u1", email = "u1@e.com", balance = 1000)
        Seed.user(db, id = user2Id, username = "u2", email = "u2@e.com", balance = 1000)
        Seed.user(db, id = user3Id, username = "u3", email = "u3@e.com", balance = 1000)
        Seed.marketPool(db, id = poolAId, eventId = eventId, label = "A")
        Seed.marketPool(db, id = poolBId, eventId = eventId, label = "B")
    }

    private fun order(userId: Uuid, poolId: Uuid, price: Int, qty: Long) =
        Order(userId = userId, eventId = eventId, marketPoolId = poolId, price = price, quantity = qty)

    private fun balanceOf(userId: Uuid): Long = transaction(db) {
        UserTable.selectAll().where { UserTable.id eq userId }.single()[UserTable.balance]
    }

    private fun lockedOf(userId: Uuid): Long = transaction(db) {
        UserTable.selectAll().where { UserTable.id eq userId }.single()[UserTable.lockedBalance]
    }

    private fun posQty(userId: Uuid, poolId: Uuid): Long = transaction(db) {
        PositionTable.selectAll()
            .where { (PositionTable.userId eq userId) and (PositionTable.marketPoolId eq poolId) }
            .singleOrNull()?.get(PositionTable.quantity) ?: 0L
    }

    @Test
    fun restingOrderLocksFundsWithoutMatching() = runTest {
        val result = repo.place(order(user1Id, poolAId, price = 60, qty = 10))

        assertEquals(OrderStatus.open, result.order.status)
        assertEquals(0, result.trades.size)
        // 60c * 10 shares = 600 locked, balance untouched.
        assertEquals(1000, balanceOf(user1Id))
        assertEquals(600, lockedOf(user1Id))
    }

    @Test
    fun complementaryOrdersMatchAndMintAset() = runTest {
        repo.place(order(user1Id, poolAId, price = 60, qty = 10))     // rests on A
        val taker = repo.place(order(user2Id, poolBId, price = 50, qty = 10)) // crosses (60+50>=100)

        assertEquals(OrderStatus.filled, taker.order.status)
        assertEquals(1, taker.trades.size)

        // Maker (user1) pays its own price 60; taker (user2) pays 100-60=40 (better than its 50 limit).
        assertEquals(400, balanceOf(user1Id))  // 1000 - 600
        assertEquals(0, lockedOf(user1Id))
        assertEquals(600, balanceOf(user2Id))  // 1000 - 400 (50-improved-to-40)
        assertEquals(0, lockedOf(user2Id))

        assertEquals(10, posQty(user1Id, poolAId))
        assertEquals(10, posQty(user2Id, poolBId))
    }

    @Test
    fun settlementPaysWinningPoolAndExpiresLoser() = runTest {
        repo.place(order(user1Id, poolAId, price = 60, qty = 10))
        repo.place(order(user2Id, poolBId, price = 50, qty = 10))

        repo.settleEvent(eventId, winningPoolId = poolAId)

        assertEquals(1400, balanceOf(user1Id)) // 400 + 100c*10 winning shares
        assertEquals(600, balanceOf(user2Id))  // loser, unchanged
        assertEquals(0, posQty(user1Id, poolAId))
    }

    @Test
    fun holdingBothPoolsAutoMergesIntoCash() = runTest {
        // user1 ends up long A, then buys B and the complete set redeems for cash.
        repo.place(order(user3Id, poolBId, price = 50, qty = 10)) // rests on B
        repo.place(order(user1Id, poolAId, price = 60, qty = 10)) // taker buys A @ pays 50, holds A=10

        repo.place(order(user2Id, poolAId, price = 55, qty = 10)) // rests on A
        repo.place(order(user1Id, poolBId, price = 50, qty = 10)) // taker buys B @ pays 45 -> holds A+B -> merge

        // user1 paid 50/share for A and 45/share for B = 950, redeemed 10 sets for 1000 => +50.
        assertEquals(1050, balanceOf(user1Id))
        assertEquals(0, lockedOf(user1Id))
        assertEquals(0, posQty(user1Id, poolAId))
        assertEquals(0, posQty(user1Id, poolBId))
    }

    @Test
    fun cancelReleasesRemainingEscrow() = runTest {
        val placed = repo.place(order(user1Id, poolAId, price = 60, qty = 10))
        assertEquals(600, lockedOf(user1Id))

        val cancelled = repo.cancel(placed.order.id, user1Id)
        assertEquals(OrderStatus.cancelled, cancelled?.status)
        assertEquals(0, lockedOf(user1Id))
        assertEquals(1000, balanceOf(user1Id))
    }

    @Test
    fun settlementResolvesEventAndMarksWinner() = runTest {
        repo.place(order(user1Id, poolBId, price = 20, qty = 5)) // resting, should be refunded

        repo.settleEvent(eventId, winningPoolId = poolAId)

        transaction(db) {
            assertEquals("resolved", EventTable.selectAll().where { EventTable.id eq eventId }.single()[EventTable.status])
            assertTrue(MarketPoolTable.selectAll().where { MarketPoolTable.id eq poolAId }.single()[MarketPoolTable.isWinner])
            assertFalse(MarketPoolTable.selectAll().where { MarketPoolTable.id eq poolBId }.single()[MarketPoolTable.isWinner])
        }
        assertEquals(0, lockedOf(user1Id))
        assertEquals(1000, balanceOf(user1Id))
    }

    @Test
    fun mergeCreditedOnlyCountsTheTaker() = runTest {
        // user1 holds A=2, user2 holds B=2.
        repo.place(order(user1Id, poolAId, price = 50, qty = 2))
        repo.place(order(user2Id, poolBId, price = 50, qty = 2))
        // user1 rests B; user2 buys A against it -> both complete 2 sets (200c each).
        repo.place(order(user1Id, poolBId, price = 50, qty = 2))
        val taker = repo.place(order(user2Id, poolAId, price = 50, qty = 2))

        assertEquals(200, taker.mergeCredited)
        assertEquals(1000, balanceOf(user1Id)) // paid 100 + 100, redeemed 200
        assertEquals(1000, balanceOf(user2Id))
    }

    @Test
    fun ownRestingOrdersAreNotMatched() = runTest {
        repo.place(order(user1Id, poolAId, price = 70, qty = 1))
        val self = repo.place(order(user1Id, poolBId, price = 30, qty = 1))

        assertEquals(OrderStatus.open, self.order.status)
        assertEquals(0, self.trades.size)
        assertEquals(100, lockedOf(user1Id)) // both orders still resting

        // Another user's order still matches the resting A order.
        val other = repo.place(order(user2Id, poolBId, price = 30, qty = 1))
        assertEquals(1, other.trades.size)
        assertEquals(user1Id, other.trades.single().makerUserId)
    }
}
