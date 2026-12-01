package com.otakuexchange.infra.tables.orders

import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.UserTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestamp

object TradeTable : Table("trades") {
    val id           = uuid("id")
    val eventId      = uuid("event_id").references(EventTable.id, onDelete = ReferenceOption.CASCADE).index()
    val makerOrderId = uuid("maker_order_id").references(OrderTable.id, onDelete = ReferenceOption.CASCADE)
    val takerOrderId = uuid("taker_order_id").references(OrderTable.id, onDelete = ReferenceOption.CASCADE)
    val makerUserId  = uuid("maker_user_id").references(UserTable.id, onDelete = ReferenceOption.CASCADE).index()
    val takerUserId  = uuid("taker_user_id").references(UserTable.id, onDelete = ReferenceOption.CASCADE).index()
    val makerPoolId  = uuid("maker_pool_id").references(MarketPoolTable.id, onDelete = ReferenceOption.CASCADE)
    val takerPoolId  = uuid("taker_pool_id").references(MarketPoolTable.id, onDelete = ReferenceOption.CASCADE)
    val makerPrice   = integer("maker_price")
    val takerPrice   = integer("taker_price")
    val quantity     = long("quantity")
    val createdAt    = timestamp("created_at")

    override val primaryKey = PrimaryKey(id)
}
