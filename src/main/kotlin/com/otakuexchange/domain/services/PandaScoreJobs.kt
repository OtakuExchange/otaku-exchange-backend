package com.otakuexchange.domain.services

import com.otakuexchange.domain.pandascore.PandaScoreConfig
import com.otakuexchange.domain.repositories.IEventSettlementRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

/**
 * Runs the PandaScore import and settle passes on a timer. Each job takes a
 * database lease first, so with several backend instances only one runs it.
 */
class PandaScoreJobs(
    private val config: PandaScoreConfig,
    private val sync: PandaScoreSyncService,
    private val settlementRepository: IEventSettlementRepository
) {
    private val logger = LoggerFactory.getLogger(PandaScoreJobs::class.java)
    private val instanceId = Uuid.random().toString()

    companion object {
        /** Longer than any single import/settle pass takes. */
        private val LEASE_TTL = 5.minutes
    }

    fun start(scope: CoroutineScope) {
        if (!config.enabled) {
            logger.info("PandaScore jobs disabled: PANDA_SCORE_API_TOKEN not set")
            return
        }
        logger.info(
            "PandaScore jobs starting: games=${config.videogames} tiers=${config.tiers} " +
                "import every ${config.importInterval}, settle every ${config.settleInterval}"
        )
        loop(scope, "pandascore-import", config.importInterval) {
            val created = sync.importUpcoming()
            if (created > 0) logger.info("PandaScore import: created $created events")
        }
        loop(scope, "pandascore-settle", config.settleInterval) {
            val r = sync.settle()
            if (r.resolved + r.voided + r.rescheduled + r.needsAttention > 0) logger.info("PandaScore settle: $r")
        }
    }

    private fun loop(scope: CoroutineScope, name: String, interval: Duration, body: suspend () -> Unit) {
        scope.launch {
            while (isActive) {
                try {
                    // The lease only has to cover one run (stops two instances running the
                    // job at the same time). Kept short so a restarted or replacement
                    // instance can take over within minutes, not a whole interval.
                    if (settlementRepository.tryAcquireLease(name, instanceId, LEASE_TTL)) body()
                } catch (e: Exception) {
                    logger.error("PandaScore job $name failed", e)
                }
                delay(interval)
            }
        }
    }
}
