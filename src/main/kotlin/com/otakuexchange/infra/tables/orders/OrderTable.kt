package com.otakuexchange.infra.tables.orders

import com.otakuexchange.infra.tables.EventTable
import com.otakuexchange.infra.tables.UserTable
import com.otakuexchange.infra.tables.parimutuel.MarketPoolTable
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestamp

object OrderTable : Table("orders") {
    val id             = uuid("id")
    val userId         = uuid("user_id").references(UserTable.id, onDelete = ReferenceOption.CASCADE).index()
    val eventId        = uuid("event_id").references(EventTable.id, onDelete = ReferenceOption.CASCADE).index()
    val marketPoolId   = uuid("market_pool_id").references(MarketPoolTable.id, onDelete = ReferenceOption.CASCADE).index()
    val price          = integer("price")            // cents per share (1..99)
    val quantity       = long("quantity")            // shares requested
    val filledQuantity = long("filled_quantity").default(0)
    val status         = text("status")              // open | partially_filled | filled | cancelled
    val createdAt      = timestamp("created_at")
    val updatedAt      = timestamp("updated_at")

    override val primaryKey = PrimaryKey(id)
}
