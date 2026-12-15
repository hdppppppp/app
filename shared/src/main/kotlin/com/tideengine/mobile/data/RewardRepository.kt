package com.tideengine.mobile.data

import com.tideengine.mobile.api.ApiClient
import com.tideengine.mobile.api.dto.Paged
import com.tideengine.mobile.api.dto.RewardGrantDto
import com.tideengine.mobile.api.dto.RewardGrantStatus

/** 站内奖励与邮件通知查询；奖励只能由服务端按账号发放，客户端仅负责查看与领取。 */
class RewardRepository(private val api: ApiClient) {
    suspend fun listMine(
        page: Int = 1,
        pageSize: Int = 20,
        status: RewardGrantStatus? = null,
    ): Paged<RewardGrantDto> = api.get(
        "/api/rewards/mine",
        buildMap {
            put("page", page.toString())
            put("pageSize", pageSize.toString())
            status?.let { put("status", it.apiValue()) }
        },
    )

    suspend fun detailMine(id: String): RewardGrantDto =
        api.get("/api/rewards/mine/$id")

    suspend fun claim(id: String): RewardGrantDto =
        api.post("/api/rewards/mine/$id/claim")
}

private fun RewardGrantStatus.apiValue(): String = when (this) {
    RewardGrantStatus.Pending -> "pending"
    RewardGrantStatus.Issued -> "issued"
    RewardGrantStatus.Claimed -> "claimed"
    RewardGrantStatus.Expired -> "expired"
    RewardGrantStatus.Cancelled -> "cancelled"
    RewardGrantStatus.Failed -> "failed"
}
