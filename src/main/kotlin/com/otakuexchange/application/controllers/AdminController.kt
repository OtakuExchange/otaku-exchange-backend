package com.otakuexchange.application.controllers

import com.otakuexchange.domain.repositories.IMarketRepository
import com.otakuexchange.domain.repositories.IUserRepository
import com.otakuexchange.domain.user.AuthProvider
import com.otakuexchange.domain.user.User
import io.github.cdimascio.dotenv.dotenv
import io.ktor.server.auth.jwt.*
import io.ktor.server.auth.*
import io.ktor.server.routing.*
import kotlin.uuid.Uuid

class AdminController(
    private val marketRepository: IMarketRepository,
    private val userRepository: IUserRepository
) : IRouteController {

    private val devUserId: String? = runCatching {
        System.getenv("DEV_USER_ID") ?: dotenv()["DEV_USER_ID"]
    }.getOrNull()

    private suspend fun resolveAdmin(call: io.ktor.server.application.ApplicationCall): User? {
        val user = if (devUserId != null && call.principal<UserIdPrincipal>()?.name == "dev") {
            userRepository.findById(Uuid.parse(devUserId))
        } else {
            val clerkId = call.principal<JWTPrincipal>()?.payload?.subject ?: return null
            userRepository.findByProviderUserId(clerkId, AuthProvider.CLERK)
        }
        return if (user?.isAdmin == true) user else null
    }

    override fun registerRoutes(route: Route) { }

    override fun registerProtectedRoutes(route: Route) { }
}