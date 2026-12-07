package com.example.data

import kotlinx.serialization.Serializable

@Serializable
data class AdminUser(
    val id: String,
    val user_id: String,
    val email: String,
    val full_name: String? = null,
    val is_active: Boolean,
    val role: String? = null,
    val created_at: String? = null,
    val permissions: List<String>? = null,
    val last_login_at: String? = null
)
