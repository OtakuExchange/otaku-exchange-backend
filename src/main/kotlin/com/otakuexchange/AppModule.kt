package com.otakuexchange.di

import org.koin.dsl.module
import com.otakuexchange.domain.repositories.ITopicRepository
import com.otakuexchange.domain.repositories.IEventRepository
import com.otakuexchange.domain.repositories.IMarketRepository
import com.otakuexchange.domain.repositories.IUserRepository
import com.otakuexchange.domain.repositories.ICommentRepository
import com.otakuexchange.domain.repositories.IBookmarkRepository
import com.otakuexchange.domain.repositories.IEntityRepository
import com.otakuexchange.domain.repositories.ISubtopicRepository
import com.otakuexchange.domain.repositories.IRankRepository
import com.otakuexchange.infra.repositories.NeonSubtopicRepository
import com.otakuexchange.infra.repositories.NeonTopicRepository
import com.otakuexchange.infra.repositories.NeonBookmarkRepository
import com.otakuexchange.infra.repositories.NeonEntityRepository
import com.otakuexchange.infra.repositories.NeonEventRepository
import com.otakuexchange.infra.repositories.NeonMarketRepository
import com.otakuexchange.infra.repositories.NeonUserRepository
import com.otakuexchange.infra.repositories.NeonCommentRepository
import com.otakuexchange.infra.repositories.NeonRankRepository
import com.otakuexchange.application.controllers.IRouteController
import com.otakuexchange.application.controllers.TopicController
import com.otakuexchange.application.controllers.EventController
import com.otakuexchange.application.controllers.AuthController
import com.otakuexchange.application.controllers.SubtopicController
import com.otakuexchange.application.controllers.RankController
import com.otakuexchange.application.controllers.AdminController
import com.otakuexchange.application.controllers.EntityController

import com.otakuexchange.infra.repositories.parimutuel.NeonMarketPoolRepository
import com.otakuexchange.infra.repositories.parimutuel.NeonStakeRepository
import com.otakuexchange.domain.repositories.parimutuel.IMarketPoolRepository
import com.otakuexchange.domain.repositories.parimutuel.IStakeRepository
import com.otakuexchange.application.controllers.ParimutuelController
import com.otakuexchange.domain.services.ParimutuelService
import com.otakuexchange.domain.services.EventSchedulerService

import com.otakuexchange.domain.repositories.IDailyStreakRepository
import com.otakuexchange.infra.repositories.NeonDailyStreakRepository
import com.otakuexchange.application.controllers.DailyStreakController
import com.otakuexchange.domain.repositories.parimutuel.IFirstStakeBonusRepository
import com.otakuexchange.infra.repositories.parimutuel.NeonFirstStakeBonusRepository

import com.otakuexchange.domain.repositories.IBalanceTransactionRepository
import com.otakuexchange.infra.repositories.NeonBalanceTransactionRepository

import com.otakuexchange.domain.repositories.orders.IOrderRepository
import com.otakuexchange.domain.repositories.orders.IPositionRepository
import com.otakuexchange.domain.repositories.orders.ITradeRepository
import com.otakuexchange.infra.repositories.orders.NeonOrderRepository
import com.otakuexchange.infra.repositories.orders.NeonPositionRepository
import com.otakuexchange.infra.repositories.orders.NeonTradeRepository
import com.otakuexchange.domain.services.LimitOrderService
import com.otakuexchange.application.controllers.LimitOrderController

import com.otakuexchange.domain.pandascore.IPandaScoreClient
import com.otakuexchange.domain.pandascore.PandaScoreConfig
import com.otakuexchange.domain.repositories.IEventSettlementRepository
import com.otakuexchange.domain.repositories.IPandaScoreEventRepository
import com.otakuexchange.domain.services.PandaScoreJobs
import com.otakuexchange.domain.services.PandaScoreSyncService
import com.otakuexchange.domain.pandascore.ILogoColorReader
import com.otakuexchange.infra.pandascore.LogoColorReader
import com.otakuexchange.infra.pandascore.PandaScoreClient
import com.otakuexchange.infra.repositories.NeonEventSettlementRepository
import com.otakuexchange.infra.repositories.NeonPandaScoreEventRepository

import org.koin.core.qualifier.named

val appModule = module {
    // Repositories
    single<ITopicRepository> { NeonTopicRepository() }
    single<IEventRepository> { NeonEventRepository() }
    single<IMarketRepository> { NeonMarketRepository() }
    single<IUserRepository> { NeonUserRepository() }
    single<ICommentRepository> { NeonCommentRepository() }
    single<IBookmarkRepository> { NeonBookmarkRepository() }
    single<IEntityRepository> { NeonEntityRepository() }
    single<ISubtopicRepository> { NeonSubtopicRepository() }
    single<IRankRepository> { NeonRankRepository() }
    single<IDailyStreakRepository> { NeonDailyStreakRepository() }
    single<IBalanceTransactionRepository> { NeonBalanceTransactionRepository() }

    // Parimutuel repositories
    single<IMarketPoolRepository>  { NeonMarketPoolRepository() }
    single<IStakeRepository>       { NeonStakeRepository() }
    single<IFirstStakeBonusRepository> { NeonFirstStakeBonusRepository() }

    // Limit-order (binary CLOB) repositories
    single<IOrderRepository>    { NeonOrderRepository() }
    single<IPositionRepository> { NeonPositionRepository() }
    single<ITradeRepository>    { NeonTradeRepository() }

    // Settlement + PandaScore auto-import/settle
    single<IEventSettlementRepository>  { NeonEventSettlementRepository() }
    single<IPandaScoreEventRepository>  { NeonPandaScoreEventRepository() }
    single { PandaScoreConfig.fromEnv() }
    single<IPandaScoreClient> { PandaScoreClient(get()) }
    single<ILogoColorReader>  { LogoColorReader() }

    // Services
    single { EventSchedulerService(get()) }
    single {
        PandaScoreSyncService(
            config               = get(),
            client               = get(),
            repository           = get(),
            settlementRepository = get(),
            parimutuelService    = get(),
            scheduler            = get(),
            logoColorReader      = get()
        )
    }
    single { PandaScoreJobs(get(), get(), get()) }
    single {
        ParimutuelService(
            stakeRepository       = get(),
            marketPoolRepository  = get(),
            eventRepository       = get(),
            userRepository        = get(),
            firstStakeBonusRepository = get(),
            balanceTransactionRepository = get(),
            orderRepository       = get()
        )
    }
    single {
        LimitOrderService(
            orderRepository      = get(),
            marketPoolRepository = get(),
            eventRepository      = get(),
            userRepository       = get()
        )
    }

    // Controllers
    single<IRouteController>(named("topicController")) { TopicController(get(), get()) }
    single<IRouteController>(named("eventController")) { EventController(get(), get(), get(), get(), get()) }
    single<IRouteController>(named("subtopicController")) { SubtopicController(get(), get()) }
    single<IRouteController>(named("authController")) { AuthController(get()) }
    single<IRouteController>(named("rankController")) { RankController(get()) }
    single<IRouteController>(named("adminController")) { AdminController(get(), get()) }
    single<IRouteController>(named("stakeController")) { ParimutuelController(get(), get(), get(), get(), get()) }
    single<IRouteController>(named("dailyStreakController")) { DailyStreakController(get(), get(), get()) }
    single<IRouteController>(named("entityController")) { EntityController(get(), get()) }
    single<IRouteController>(named("limitOrderController")) { LimitOrderController(get(), get(), get(), get(), get()) }
}