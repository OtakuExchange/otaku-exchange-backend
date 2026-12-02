package com.otakuexchange.domain.services

import com.otakuexchange.domain.event.Event
import com.otakuexchange.domain.event.EventStatus
import com.otakuexchange.domain.pandascore.ILogoColorReader
import com.otakuexchange.domain.pandascore.IPandaScoreClient
import com.otakuexchange.domain.pandascore.TeamColors
import com.otakuexchange.domain.repositories.TeamMissingColor
import com.otakuexchange.domain.pandascore.PandaScoreConfig
import com.otakuexchange.domain.pandascore.PsLeague
import com.otakuexchange.domain.pandascore.PsMatch
import com.otakuexchange.domain.pandascore.PsOpponent
import com.otakuexchange.domain.pandascore.PsTeam
import com.otakuexchange.domain.pandascore.PsTournament
import com.otakuexchange.domain.repositories.IEventSettlementRepository
import com.otakuexchange.domain.repositories.IPandaScoreEventRepository
import com.otakuexchange.domain.repositories.TrackedMatchEvent
import com.otakuexchange.domain.repositories.VoidResult
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid

class PandaScoreSyncServiceTest {

    private val now = Instant.parse("2026-12-01T12:00:00Z")
    private val clock = object : Clock { override fun now() = now }

    private val client     = mockk<IPandaScoreClient>()
    private val repo       = mockk<IPandaScoreEventRepository>()
    private val settlement = mockk<IEventSettlementRepository>()
    private val parimutuel = mockk<ParimutuelService>()
    private val scheduler  = mockk<EventSchedulerService>(relaxed = true)
    private val logoColors = mockk<ILogoColorReader>()

    private val config = PandaScoreConfig(apiToken = "t", videogames = listOf("csgo"), tiers = listOf("s", "a"))
    private lateinit var service: PandaScoreSyncService

    private val topicId = Uuid.parse("00000000-0000-0000-0000-0000000000aa")
    private val eventId = Uuid.parse("00000000-0000-0000-0000-000000000001")
    private val poolG2  = Uuid.parse("00000000-0000-0000-0000-000000000002")

    private val g2   = PsTeam(id = 10, name = "G2 Esports", acronym = "G2", imageUrl = "g2.png")
    private val navi = PsTeam(id = 20, name = "Natus Vincere", acronym = "NAVI", imageUrl = "navi.png")

    private fun match(
        id: Long = 1,
        status: String = "not_started",
        startsIn: kotlin.time.Duration = 2.days,
        tier: String = "s",
        teams: List<PsTeam?> = listOf(g2, navi),
        winnerId: Long? = null,
        draw: Boolean = false,
        endedAgo: kotlin.time.Duration? = null
    ) = PsMatch(
        id = id, name = "Round 1: G2 vs NAVI", status = status, numberOfGames = 3,
        draw = draw, winnerId = winnerId,
        scheduledAt = (now + startsIn).toString(),
        endAt = endedAgo?.let { (now - it).toString() },
        opponents = teams.map { PsOpponent("Team", it) },
        league = PsLeague(1, "PGL Major", "pgl.png"),
        tournament = PsTournament(5, "Stage 3", tier)
    )

    private fun tracked(status: EventStatus = EventStatus.staking_closed, closeTime: Instant = now - 3.hours) =
        TrackedMatchEvent(eventId, pandaScoreId = 1, status = status, closeTime = closeTime)

    @BeforeEach
    fun setUp() {
        clearAllMocks()
        service = PandaScoreSyncService(config, client, repo, settlement, parimutuel, scheduler, logoColors, clock)
        coEvery { repo.teamsMissingColor() } returns emptyList()
        coEvery { repo.countActiveEvents(any()) } returns 0
        coEvery { repo.findOrCreateTopic(any()) } returns topicId
        coEvery { repo.existingMatchIds(any()) } returns emptySet()
        coEvery { repo.createMatchEvent(any(), any()) } answers { firstArg<Event>() }
        coEvery { settlement.claimForResolution(any()) } returns true
        coEvery { settlement.voidEvent(any()) } returns VoidResult(eventId, emptyMap())
        coEvery { parimutuel.resolveEvent(any(), any()) } just Runs
    }

    // ── import ──────────────────────────────────────────────────────────────

    @Test
    fun importCreatesBinaryEventClosingAtMatchStart() = runTest {
        coEvery { client.upcomingMatches("csgo", listOf("s", "a")) } returns listOf(match())
        val saved = slot<Event>()
        coEvery { repo.createMatchEvent(capture(saved), any()) } answers { firstArg() }

        assertEquals(1, service.importUpcoming())

        coVerify { repo.findOrCreateTopic("Counter-Strike") }
        with(saved.captured) {
            assertEquals("G2 Esports vs Natus Vincere", name)
            assertEquals("binary", format)
            assertEquals(EventStatus.open, status)
            assertEquals(now + 2.days, closeTime)
            assertEquals(1L, pandaScoreId)
            assertEquals(topicId, this.topicId)
        }
        coVerify { repo.createMatchEvent(any(), match { teams -> teams.map { it.pandaScoreId } == listOf(10L, 20L) }) }
        verify { scheduler.schedule(saved.captured.id, any(), now + 2.days) }
    }

    @Test
    fun importSkipsTbdTeamsWrongTierTooFarAheadAndExisting() = runTest {
        coEvery { client.upcomingMatches(any(), any()) } returns listOf(
            match(id = 1, teams = listOf(g2, null)),   // TBD opponent
            match(id = 2, tier = "c"),                  // wrong tier
            match(id = 3, startsIn = 30.days),          // beyond 14-day lookahead
            match(id = 4, startsIn = (-1).hours),       // already started
            match(id = 5),                              // already imported
            match(id = 6)                               // new
        )
        coEvery { repo.existingMatchIds(any()) } returns setOf(5L)

        assertEquals(1, service.importUpcoming())
        coVerify(exactly = 1) { repo.createMatchEvent(match { it.pandaScoreId == 6L }, any()) }
    }

    @Test
    fun importCountsNothingWhenAnotherInstanceWonTheRace() = runTest {
        coEvery { client.upcomingMatches(any(), any()) } returns listOf(match())
        coEvery { repo.createMatchEvent(any(), any()) } returns null
        assertEquals(0, service.importUpcoming())
        verify(exactly = 0) { scheduler.schedule(any<Uuid>(), any(), any()) }
    }

    // ── lower-tier fallback ─────────────────────────────────────────────────

    @Test
    fun topicIsCreatedEvenWithNoMatches() = runTest {
        coEvery { client.upcomingMatches(any(), any()) } returns emptyList()
        assertEquals(0, service.importUpcoming())
        coVerify { repo.findOrCreateTopic("Counter-Strike") }
    }

    @Test
    fun lowerTiersFillTopicWhenNoBigMatches() = runTest {
        coEvery { client.upcomingMatches("csgo", listOf("s", "a")) } returns emptyList()
        coEvery { client.upcomingMatches("csgo", listOf("b", "c")) } returns listOf(
            match(id = 31, tier = "c", startsIn = 3.days),
            match(id = 32, tier = "c", startsIn = 1.days),
            match(id = 33, tier = "b", startsIn = 2.days),
            match(id = 34, tier = "d", startsIn = 1.days)    // not a fallback tier
        )
        coEvery { repo.countActiveEvents(topicId) } returns 8   // room for 2 more (max 10)

        assertEquals(2, service.importUpcoming())
        // Soonest first: 32 (1 day) and 33 (2 days); 31 is over the cap.
        coVerify { repo.createMatchEvent(match { it.pandaScoreId == 32L }, any()) }
        coVerify { repo.createMatchEvent(match { it.pandaScoreId == 33L }, any()) }
        coVerify(exactly = 0) { repo.createMatchEvent(match { it.pandaScoreId == 31L || it.pandaScoreId == 34L }, any()) }
    }

    @Test
    fun noFallbackWhileBigMatchesAreComing() = runTest {
        coEvery { client.upcomingMatches("csgo", listOf("s", "a")) } returns listOf(match())
        service.importUpcoming()
        coVerify(exactly = 0) { client.upcomingMatches("csgo", listOf("b", "c")) }
    }

    @Test
    fun noFallbackWhenTopicAlreadyFull() = runTest {
        coEvery { client.upcomingMatches("csgo", listOf("s", "a")) } returns emptyList()
        coEvery { repo.countActiveEvents(topicId) } returns 10
        assertEquals(0, service.importUpcoming())
        coVerify(exactly = 0) { client.upcomingMatches("csgo", listOf("b", "c")) }
    }

    // ── settle ──────────────────────────────────────────────────────────────

    @Test
    fun finishedMatchResolvesToWinnersPoolAfterDelay() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked())
        coEvery { client.matchesByIds(listOf(1L)) } returns
            listOf(match(status = "finished", winnerId = 10, endedAgo = 15.minutes))
        coEvery { repo.poolForTeam(eventId, 10) } returns poolG2

        val r = service.settle()

        assertEquals(1, r.resolved)
        coVerifyOrder {
            settlement.claimForResolution(eventId)
            parimutuel.resolveEvent(eventId, poolG2)
        }
    }

    @Test
    fun finishedMatchWaitsForSettleDelay() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked())
        coEvery { client.matchesByIds(any()) } returns
            listOf(match(status = "finished", winnerId = 10, endedAgo = 3.minutes))

        assertEquals(1, service.settle().waiting)
        coVerify(exactly = 0) { parimutuel.resolveEvent(any(), any()) }
        coVerify(exactly = 0) { settlement.claimForResolution(any()) }
    }

    @Test
    fun alreadyClaimedEventIsNotPaidAgain() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked())
        coEvery { client.matchesByIds(any()) } returns
            listOf(match(status = "finished", winnerId = 10, endedAgo = 1.hours))
        coEvery { repo.poolForTeam(eventId, 10) } returns poolG2
        coEvery { settlement.claimForResolution(eventId) } returns false

        assertEquals(0, service.settle().resolved)
        coVerify(exactly = 0) { parimutuel.resolveEvent(any(), any()) }
    }

    @Test
    fun cancelledMatchIsVoided() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked(status = EventStatus.open, closeTime = now + 1.days))
        coEvery { client.matchesByIds(any()) } returns listOf(match(status = "canceled"))

        assertEquals(1, service.settle().voided)
        coVerify { settlement.voidEvent(eventId) }
        verify { scheduler.cancel(eventId) }
    }

    @Test
    fun drawOrMissingWinnerIsVoided() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked())
        coEvery { client.matchesByIds(any()) } returns listOf(match(status = "finished", draw = true, endedAgo = 1.hours))

        assertEquals(1, service.settle().voided)
        coVerify(exactly = 0) { parimutuel.resolveEvent(any(), any()) }
    }

    @Test
    fun winnerWithNoMatchingPoolNeedsAttention() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked())
        coEvery { client.matchesByIds(any()) } returns listOf(match(status = "finished", winnerId = 999, endedAgo = 1.hours))
        coEvery { repo.poolForTeam(eventId, 999) } returns null

        assertEquals(1, service.settle().needsAttention)
        coVerify(exactly = 0) { settlement.claimForResolution(any()) }
    }

    @Test
    fun rescheduledOpenMatchMovesCloseTime() = runTest {
        val oldClose = now + 1.days
        coEvery { repo.unsettledEvents() } returns listOf(tracked(status = EventStatus.open, closeTime = oldClose))
        coEvery { client.matchesByIds(any()) } returns listOf(match(status = "postponed", startsIn = 3.days))
        coEvery { repo.updateCloseTime(any(), any()) } just Runs

        assertEquals(1, service.settle().rescheduled)
        coVerify { repo.updateCloseTime(eventId, now + 3.days) }
        verify { scheduler.schedule(eventId, any(), now + 3.days) }
    }

    // ── team colors ─────────────────────────────────────────────────────────

    @Test
    fun missingTeamColorsComeFromLogoOrPalette() = runTest {
        val colorful = Uuid.parse("00000000-0000-0000-0000-0000000000c1")
        val mono     = Uuid.parse("00000000-0000-0000-0000-0000000000c2")
        val noLogo   = Uuid.parse("00000000-0000-0000-0000-0000000000c3")
        coEvery { repo.teamsMissingColor() } returns listOf(
            TeamMissingColor(colorful, 10, "g2.png"),
            TeamMissingColor(mono, 21, "furia.png"),
            TeamMissingColor(noLogo, 32, null)
        )
        coEvery { logoColors.dominantColor("g2.png") } returns "#EE3D22"
        coEvery { logoColors.dominantColor("furia.png") } returns null
        coEvery { repo.setColorIfMissing(any(), any()) } returns true

        assertEquals(3, service.fillMissingTeamColors())

        coVerify { repo.setColorIfMissing(colorful, "#EE3D22") }
        coVerify { repo.setColorIfMissing(mono, TeamColors.fallbackFor(21)) }
        coVerify { repo.setColorIfMissing(noLogo, TeamColors.fallbackFor(32)) }
    }

    @Test
    fun importAlsoFillsTeamColors() = runTest {
        coEvery { client.upcomingMatches(any(), any()) } returns emptyList()
        service.importUpcoming()
        coVerify { repo.teamsMissingColor() }
    }

    @Test
    fun runningMatchIsLeftAlone() = runTest {
        coEvery { repo.unsettledEvents() } returns listOf(tracked())
        coEvery { client.matchesByIds(any()) } returns listOf(match(status = "running"))

        assertEquals(SettleReport(), service.settle())
        coVerify(exactly = 0) { settlement.voidEvent(any()) }
        coVerify(exactly = 0) { settlement.claimForResolution(any()) }
    }
}
