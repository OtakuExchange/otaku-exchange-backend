package com.otakuexchange.domain.services

import com.otakuexchange.domain.event.Event
import com.otakuexchange.domain.event.EventStatus
import com.otakuexchange.domain.pandascore.ILogoColorReader
import com.otakuexchange.domain.pandascore.IPandaScoreClient
import com.otakuexchange.domain.pandascore.TeamColors
import com.otakuexchange.domain.pandascore.PandaScoreConfig
import com.otakuexchange.domain.pandascore.PsMatch
import com.otakuexchange.domain.pandascore.PsMatchStatus
import com.otakuexchange.domain.repositories.IEventSettlementRepository
import com.otakuexchange.domain.repositories.IPandaScoreEventRepository
import com.otakuexchange.domain.repositories.ImportTeam
import com.otakuexchange.domain.repositories.TrackedMatchEvent
import org.slf4j.LoggerFactory
import kotlin.time.Clock
import kotlin.time.Instant

/** What one settle pass did, mostly for logs and tests. */
data class SettleReport(
    val resolved: Int = 0,
    val voided: Int = 0,
    val rescheduled: Int = 0,
    val waiting: Int = 0,
    val needsAttention: Int = 0
)

/**
 * Imports upcoming PandaScore matches as two-pool events and settles them when
 * PandaScore reports a result. Payouts go through [ParimutuelService.resolveEvent]
 * (which also settles limit orders); cancellations refund everyone.
 */
class PandaScoreSyncService(
    private val config: PandaScoreConfig,
    private val client: IPandaScoreClient,
    private val repository: IPandaScoreEventRepository,
    private val settlementRepository: IEventSettlementRepository,
    private val parimutuelService: ParimutuelService,
    private val scheduler: EventSchedulerService,
    private val logoColorReader: ILogoColorReader,
    private val clock: Clock = Clock.System
) {
    private val logger = LoggerFactory.getLogger(PandaScoreSyncService::class.java)

    companion object {
        private val TOPIC_NAMES = mapOf(
            "lol"  to "League of Legends",
            "csgo" to "Counter-Strike",
            "cs-go" to "Counter-Strike",
            "rl"   to "Rocket League",
            "dota2" to "Dota 2",
            "dota-2" to "Dota 2",
            "valorant" to "Valorant"
        )
    }

    // ---------------------------------------------------------------- import

    /** Create events for upcoming matches we don't have yet. Returns how many were created. */
    suspend fun importUpcoming(): Int {
        var created = 0
        for (game in config.videogames) {
            created += runCatching { importGame(game) }
                .onFailure { logger.error("PandaScore import failed for $game", it) }
                .getOrDefault(0)
        }
        runCatching { fillMissingTeamColors() }
            .onFailure { logger.error("Filling team colors failed", it) }
        return created
    }

    /**
     * Give every PandaScore team without a color one taken from its logo, or a
     * stable palette color if the logo is black-and-white or unreadable. Also
     * backfills teams imported before colors existed. Returns how many were set.
     */
    suspend fun fillMissingTeamColors(): Int {
        var set = 0
        for (team in repository.teamsMissingColor()) {
            val fromLogo = team.logoUrl?.let { logoColorReader.dominantColor(it) }
            val color = fromLogo ?: TeamColors.fallbackFor(team.pandaScoreId)
            if (repository.setColorIfMissing(team.entityId, color)) {
                set++
                logger.info("Team ${team.entityId} (PandaScore ${team.pandaScoreId}) color $color${if (fromLogo == null) " (palette)" else ""}")
            }
        }
        return set
    }

    private suspend fun importGame(game: String): Int {
        // Every configured game gets its topic, even before it has any matches.
        val topicId = repository.findOrCreateTopic(TOPIC_NAMES[game] ?: game)

        val primary = candidates(game, config.tiers)
        if (primary.isNotEmpty() || config.fallbackTiers.isEmpty()) {
            return createEvents(primary, topicId)
        }

        // No big (primary-tier) matches coming up for this game: fill the topic
        // from lower tiers, soonest first, up to fallbackMaxOpen open events.
        val room = config.fallbackMaxOpen - repository.countActiveEvents(topicId)
        if (room <= 0) return 0
        val fallback = candidates(game, config.fallbackTiers)
        if (fallback.isEmpty()) return 0
        val existing = repository.existingMatchIds(fallback.map { it.id })
        val picked = fallback.filter { it.id !in existing }.sortedBy { it.scheduledAt }.take(room)
        if (picked.isNotEmpty()) {
            logger.info("No ${config.tiers} tier $game matches upcoming; importing ${picked.size} from tiers ${config.fallbackTiers}")
        }
        return createEvents(picked, topicId)
    }

    /** Upcoming, not-yet-started matches of [tiers] with both teams known, inside the lookahead window. */
    private suspend fun candidates(game: String, tiers: List<String>): List<PsMatch> {
        val now = clock.now()
        val horizon = now + config.lookahead
        return client.upcomingMatches(game, tiers).filter { m ->
            val start = m.scheduledAt?.let(Instant::parse)
            m.status == PsMatchStatus.NOT_STARTED &&
                m.teams != null &&
                start != null && start > now && start <= horizon &&
                m.tournament?.tier?.lowercase() in tiers
        }
    }

    private suspend fun createEvents(matches: List<PsMatch>, topicId: kotlin.uuid.Uuid): Int {
        if (matches.isEmpty()) return 0
        val existing = repository.existingMatchIds(matches.map { it.id })
        val fresh = matches.filter { it.id !in existing }

        var created = 0
        for (match in fresh) {
            val event = buildEvent(match, topicId)
            val teams = match.teams!!.map { ImportTeam(it.id, it.name, it.acronym, it.imageUrl) }
            val saved = repository.createMatchEvent(event, teams) ?: continue
            scheduler.schedule(saved.id, saved.name, saved.closeTime)
            created++
            logger.info("Imported PandaScore match ${match.id}: ${saved.name} (closes ${saved.closeTime})")
        }
        return created
    }

    private fun buildEvent(match: PsMatch, topicId: kotlin.uuid.Uuid): Event {
        val (a, b) = match.teams!!
        val bestOf = match.numberOfGames?.let { "best of $it" }
        val context = listOfNotNull(
            match.league?.name,
            match.serie?.fullName,
            match.tournament?.name
        ).joinToString(" · ")
        return Event(
            topicId        = topicId,
            format         = "binary",
            name           = "${a.name} vs ${b.name}",
            description    = listOfNotNull(context.ifBlank { null }, match.name, bestOf).joinToString(" — "),
            closeTime      = Instant.parse(match.scheduledAt!!),
            status         = EventStatus.open,
            resolutionRule = "Resolves to the team PandaScore records as the official winner of this " +
                "${bestOf ?: "match"}. If the match is cancelled, ends in a draw, or has no official " +
                "winner, the market is voided and everyone is refunded.",
            logoPath       = match.league?.imageUrl,
            pandaScoreId   = match.id
        )
    }

    // ---------------------------------------------------------------- settle

    /** Check every unsettled imported event against PandaScore and act on it. */
    suspend fun settle(): SettleReport {
        val tracked = repository.unsettledEvents()
        if (tracked.isEmpty()) return SettleReport()

        val matches = client.matchesByIds(tracked.map { it.pandaScoreId }).associateBy { it.id }
        var report = SettleReport()
        for (event in tracked) {
            val match = matches[event.pandaScoreId]
            if (match == null) {
                logger.warn("PandaScore match ${event.pandaScoreId} (event ${event.eventId}) not returned; leaving it")
                report = report.copy(needsAttention = report.needsAttention + 1)
                continue
            }
            report = runCatching { settleOne(event, match, report) }
                .onFailure { logger.error("Settling event ${event.eventId} (match ${match.id}) failed", it) }
                .getOrDefault(report.copy(needsAttention = report.needsAttention + 1))
        }
        return report
    }

    private suspend fun settleOne(event: TrackedMatchEvent, match: PsMatch, report: SettleReport): SettleReport {
        val now = clock.now()
        return when (match.status) {
            PsMatchStatus.FINISHED -> {
                val winnerId = match.winnerId
                if (match.draw || winnerId == null) {
                    void(event, "finished without a winner (draw=${match.draw})")
                    return report.copy(voided = report.voided + 1)
                }
                val finishedAt = (match.endAt ?: match.modifiedAt)?.let(Instant::parse) ?: now
                if (now < finishedAt + config.settleDelay) {
                    return report.copy(waiting = report.waiting + 1)
                }
                val poolId = repository.poolForTeam(event.eventId, winnerId)
                if (poolId == null) {
                    logger.error("Event ${event.eventId}: winner $winnerId matches no pool — needs manual resolution")
                    return report.copy(needsAttention = report.needsAttention + 1)
                }
                if (!settlementRepository.claimForResolution(event.eventId)) return report
                scheduler.cancel(event.eventId)
                try {
                    parimutuelService.resolveEvent(event.eventId, poolId)
                } catch (e: Exception) {
                    logger.error(
                        "Event ${event.eventId} is marked resolved but payout FAILED — pay out manually (winning pool $poolId)", e
                    )
                    throw e
                }
                logger.info("Resolved event ${event.eventId} from PandaScore match ${match.id}: winner $winnerId${if (match.forfeit) " (forfeit)" else ""}")
                report.copy(resolved = report.resolved + 1)
            }

            PsMatchStatus.CANCELED -> {
                void(event, "match cancelled")
                report.copy(voided = report.voided + 1)
            }

            PsMatchStatus.NOT_STARTED, PsMatchStatus.POSTPONED -> {
                // Follow schedule changes while betting is still open.
                val start = match.scheduledAt?.let(Instant::parse)
                if (event.status == EventStatus.open && start != null && start > now && start != event.closeTime) {
                    repository.updateCloseTime(event.eventId, start)
                    scheduler.schedule(event.eventId, "match ${match.id}", start)
                    logger.info("Event ${event.eventId}: match ${match.id} rescheduled ${event.closeTime} -> $start")
                    report.copy(rescheduled = report.rescheduled + 1)
                } else report
            }

            else -> report  // running: nothing to do yet
        }
    }

    private suspend fun void(event: TrackedMatchEvent, reason: String) {
        scheduler.cancel(event.eventId)
        val result = settlementRepository.voidEvent(event.eventId) ?: return
        logger.info(
            "Voided event ${event.eventId} (${reason}): refunded ${result.stakeRefunds.size} users " +
                "${result.stakeRefunds.values.sum()}c in stakes"
        )
    }
}
