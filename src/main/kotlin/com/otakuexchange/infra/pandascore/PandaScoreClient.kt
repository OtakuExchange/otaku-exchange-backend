package com.otakuexchange.infra.pandascore

import com.otakuexchange.domain.pandascore.IPandaScoreClient
import com.otakuexchange.domain.pandascore.PandaScoreConfig
import com.otakuexchange.domain.pandascore.PsMatch
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

class PandaScoreClient(private val config: PandaScoreConfig) : IPandaScoreClient {
    private val logger = LoggerFactory.getLogger(PandaScoreClient::class.java)

    private val http = HttpClient(CIO) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        install(HttpTimeout) { requestTimeoutMillis = 20_000 }
    }

    @Serializable
    private data class TournamentRef(val id: Long)

    override suspend fun upcomingMatches(videogame: String, tiers: List<String>): List<PsMatch> {
        // Filter by tier on PandaScore's side: find the tournaments first, then
        // only their matches. Far cheaper than paging through every low-tier match.
        val tournamentIds = listOf("running", "upcoming").flatMap { state ->
            get("/$videogame/tournaments/$state", "filter[tier]" to tiers.joinToString(","))
                .body<List<TournamentRef>>()
        }.map { it.id }.distinct()
        if (tournamentIds.isEmpty()) return emptyList()

        return tournamentIds.chunked(50).flatMap { chunk ->
            pages { page ->
                get(
                    "/$videogame/matches/upcoming",
                    "filter[tournament_id]" to chunk.joinToString(","),
                    "sort" to "scheduled_at",
                    "page" to page.toString()
                )
            }
        }
    }

    override suspend fun matchesByIds(ids: List<Long>): List<PsMatch> =
        ids.distinct().chunked(100).flatMap { chunk ->
            get("/matches", "filter[id]" to chunk.joinToString(",")).body<List<PsMatch>>()
        }

    /** Follow PandaScore pagination (100 per page), capped to protect the rate limit. */
    private suspend fun pages(maxPages: Int = 5, fetch: suspend (Int) -> HttpResponse): List<PsMatch> {
        val all = mutableListOf<PsMatch>()
        for (page in 1..maxPages) {
            val resp = fetch(page)
            val batch = resp.body<List<PsMatch>>()
            all += batch
            val total = resp.headers["X-Total"]?.toIntOrNull() ?: break
            if (all.size >= total || batch.isEmpty()) break
        }
        return all
    }

    private suspend fun get(path: String, vararg params: Pair<String, String>): HttpResponse {
        val resp = http.get(config.baseUrl + path) {
            bearerAuth(config.apiToken ?: error("PandaScore API token not configured"))
            parameter("per_page", 100)
            params.forEach { (k, v) -> parameter(k, v) }
        }
        if (!resp.status.isSuccess()) {
            error("PandaScore $path failed: ${resp.status} ${resp.bodyAsText().take(200)}")
        }
        resp.headers["X-Rate-Limit-Remaining"]?.toIntOrNull()?.let {
            if (it < 100) logger.warn("PandaScore rate limit low: $it requests left this hour")
        }
        return resp
    }
}
