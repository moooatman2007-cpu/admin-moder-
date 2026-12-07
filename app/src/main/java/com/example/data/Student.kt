package com.example.data

import kotlinx.serialization.Serializable

@Serializable
data class Student(
    val id: String,
    val teacher_id: String,
    val full_name: String? = null,
    val deleted_at: String? = null,
    val group_name: String? = null,
    val center_name: String? = null,
    val grade: String? = null,
    val parent_phone: String? = null,
    val created_at: String? = null
)
