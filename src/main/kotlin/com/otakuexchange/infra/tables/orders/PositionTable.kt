package com.otakuexchange.infra.tables.orders

import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.UserTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestamp

object PositionTable : Table("positions") {
    val id           = uuid("id")
    val userId       = uuid("user_id").references(UserTable.id, onDelete = ReferenceOption.CASCADE).index()
    val eventId      = uuid("event_id").references(EventTable.id, onDelete = ReferenceOption.CASCADE).index()
    val marketPoolId = uuid("market_pool_id").references(MarketPoolTable.id, onDelete = ReferenceOption.CASCADE).index()
    val quantity     = long("quantity").default(0)
    val avgPrice     = integer("avg_price").default(0)
    val createdAt    = timestamp("created_at")
    val updatedAt    = timestamp("updated_at")

    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(userId, marketPoolId)
    }
}
