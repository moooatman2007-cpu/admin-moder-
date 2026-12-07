package com.example.data

import kotlinx.serialization.Serializable

@Serializable
data class Teacher(
    val id: String,
    val full_name: String,
    val phone_number: String? = null,
    val email: String? = null,
    val subject: String? = null,
    val center_name: String? = null,
    val educational_stage: String? = null,
    val account_status: String? = null,
    val subscription_status: String? = null,
    val subscription_start_date: String? = null,
    val subscription_end_date: String? = null,
    val created_at: String? = null,
    val teacher_code: String? = null,
    val code: String? = null,
    val user_id: String? = null,
    val plan_id: String? = null,
    val subscription_plan_id: String? = null,
    val rejection_reason: String? = null,
    val suspension_reason: String? = null,
    val email_verified: Boolean? = null,
    val last_active_at: String? = null,
    val device_platform: String? = null
) {
    val displayCode: String?
        get() = teacher_code?.takeIf { it.isNotBlank() } ?: code?.takeIf { it.isNotBlank() }

    val isRegistrationComplete: Boolean
        get() = full_name.isNotBlank() && !phone_number.isNullOrBlank()
}
