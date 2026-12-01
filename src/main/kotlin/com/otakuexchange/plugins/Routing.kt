package com.otakuexchange.plugins

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.auth.*
import org.koin.ktor.ext.get
import com.otakuexchange.application.controllers.IRouteController
import com.otakuexchange.plugins.isDevMode
import org.koin.core.qualifier.named
import io.ktor.http.*
import io.ktor.server.response.*

fun Application.configureRouting() {
    install(ContentNegotiation) {
        json()
    }

    val authController     = get<IRouteController>(named("authController"))
    val adminController    = get<IRouteController>(named("adminController"))
    val topicController    = get<IRouteController>(named("topicController"))
    val eventController    = get<IRouteController>(named("eventController"))
    val subtopicController = get<IRouteController>(named("subtopicController"))
    val rankController     = get<IRouteController>(named("rankController"))
    val stakeController    = get<IRouteController>(named("stakeController"))
    val dailyStreakController = get<IRouteController>(named("dailyStreakController"))
    val entityController = get<IRouteController>(named("entityController"))
    val limitOrderController = get<IRouteController>(named("limitOrderController"))

    routing {
        // Handle CORS preflight for all routes
        options("{...}") {
            call.respond(HttpStatusCode.OK)
        }

        get("/health") {
            call.respondText("ok")
        }

        // Public GETs — accept JWT if present (no per-request user sync)
        authenticate("clerk_optional", optional = true) {
            authController.registerRoutes(this)
            topicController.registerRoutes(this)
            eventController.registerRoutes(this)
            subtopicController.registerRoutes(this)
            rankController.registerRoutes(this)
            stakeController.registerRoutes(this)      // public: pool list + preview
            entityController.registerRoutes(this)
            limitOrderController.registerRoutes(this) // public: order book + trade history
        }

        // Auth reads/writes — valid JWT required, but no forced user sync
        authenticate("clerk_optional") {
            authController.registerProtectedRoutes(this)
        }

        // Protected writes — Clerk JWT always; in dev (DEV_USER_ID set) we additionally
        // accept the literal "dev" bearer token via dev_bypass. Real JWTs authenticate
        // through "clerk" and resolve to their real user; the "dev" token authenticates
        // through "dev_bypass" and maps to DEV_USER_ID.
        val writeSchemes = if (isDevMode) arrayOf("clerk", "dev_bypass") else arrayOf("clerk")
        authenticate(*writeSchemes) {
            topicController.registerProtectedRoutes(this)
            eventController.registerProtectedRoutes(this)
            subtopicController.registerProtectedRoutes(this)
            adminController.registerProtectedRoutes(this)
            stakeController.registerProtectedRoutes(this)  // protected: place stake + resolve
            dailyStreakController.registerProtectedRoutes(this)
            entityController.registerProtectedRoutes(this)
            limitOrderController.registerProtectedRoutes(this)  // protected: place/cancel orders, positions, settle
        }
    }
}