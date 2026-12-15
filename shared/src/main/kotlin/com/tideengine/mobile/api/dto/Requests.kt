package com.tideengine.mobile.api.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class RegisterRequest(
    val username: String,
    val email: String,
    val displayName: String,
    val password: String,
    val emailCode: String,
    val capToken: String? = null,
)

@Serializable
data class EmailCodeRequest(
    val email: String,
    val nextCaptchaToken: String? = null,
)

@Serializable
data class EmailCodeResponse(
    val success: Boolean = false,
    val expiresIn: Int = 0,
    val cooldown: Int = 0,
)

@Serializable
data class NextCaptchaChallengeRequest(
    val action: String = "email_code",
    val email: String,
)

@Serializable
data class NextCaptchaTrackPoint(
    val x: Double,
    val y: Double,
    val t: Long,
)

@Serializable
data class NextCaptchaTrackInput(
    val input: String,
    val durationMs: Long,
    val points: List<NextCaptchaTrackPoint>,
)

@Serializable
data class NextCaptchaVerifyRequest(
    val challengeId: String,
    val x: Double,
    val y: Double = 0.0,
    val track: NextCaptchaTrackInput,
    val capToken: String? = null,
)

@Serializable
data class UpdateProfileRequest(
    val displayName: String? = null,
    val email: String? = null,
)

@Serializable
data class UpdateAvatarRequest(val image: String)

@Serializable
data class TaskUpsertRequest(
    val name: String,
    val description: String? = null,
    val scheduleType: TaskScheduleType,
    val schedule: JsonObject = JsonObject(emptyMap()),
    val handlerType: String,
    val handlerParams: JsonObject = JsonObject(emptyMap()),
    val gameAccountId: String? = null,
    val enabled: Boolean? = null,
)

@Serializable
data class UpdateTaskSwitchRequest(
    val scheduleType: TaskScheduleType? = null,
    val schedule: JsonObject? = null,
    val handlerParams: JsonObject? = null,
)

@Serializable
data class AccountActivationRequest(
    val gameAccountId: String,
    val code: String,
)

@Serializable
data class UpdateTaskRequest(
    val id: String,
    val handlerType: String? = null,
    val handlerParams: JsonObject? = null,
)
