package com.otakuexchange.infra.tables

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestamp

/** Time-limited leases so only one backend instance runs a given background job. */
object JobLeaseTable : Table("job_leases") {
    val name      = text("name")
    val owner     = text("owner")
    val expiresAt = timestamp("expires_at")

    override val primaryKey = PrimaryKey(name)
}
