package com.example.ui

import com.example.data.AuditLog
import com.example.data.DashboardTimeFilter
import com.example.data.ExtendedDashboardStats
import com.example.data.GeneratedReportTable
import com.example.data.IndependentSubscriptionRequest
import com.example.data.PlanRevenueSummary
import com.example.data.RecentPlatformActivity
import com.example.data.ReportCategory
import com.example.data.ReportTimeRange
import com.example.data.Student
import com.example.data.StudentHealthDiagnostic
import com.example.data.StudentsOverview
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.TeacherStudentDistribution
import com.example.data.TeacherSubscription
import com.example.data.formatArabicDateShort
import com.example.data.formatCurrencyEgp
import com.example.data.parseInstantFlexible
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

object AdminAnalyticsHelper {
    fun filterInstantByRange(
        instant: Instant?,
        cutoff: Instant?
    ): Boolean {
        if (cutoff == null) return true
        if (instant == null) return false
        return !instant.isBefore(cutoff)
    }

    fun cutoffForDashboardFilter(filter: DashboardTimeFilter, now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault()): Instant? {
        val todayStart = now.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
        return when (filter) {
            DashboardTimeFilter.TODAY -> todayStart
            DashboardTimeFilter.WEEK -> todayStart.minus(7, ChronoUnit.DAYS)
            DashboardTimeFilter.MONTH -> now.atZone(zoneId).toLocalDate().withDayOfMonth(1).atStartOfDay(zoneId).toInstant()
            DashboardTimeFilter.YEAR -> now.atZone(zoneId).toLocalDate().withDayOfYear(1).atStartOfDay(zoneId).toInstant()
            DashboardTimeFilter.ALL -> null
        }
    }

    fun cutoffForReportRange(range: ReportTimeRange, now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault()): Instant? {
        val todayStart = now.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
        return when (range) {
            ReportTimeRange.TODAY -> todayStart
            ReportTimeRange.WEEK -> todayStart.minus(7, ChronoUnit.DAYS)
            ReportTimeRange.MONTH -> now.atZone(zoneId).toLocalDate().withDayOfMonth(1).atStartOfDay(zoneId).toInstant()
            ReportTimeRange.YEAR -> now.atZone(zoneId).toLocalDate().withDayOfYear(1).atStartOfDay(zoneId).toInstant()
            ReportTimeRange.ALL -> null
        }
    }

    fun buildExtendedDashboardStats(
        teachers: List<Teacher>,
        plans: List<SubscriptionPlan>,
        subscriptions: List<TeacherSubscription>,
        independentRequests: List<IndependentSubscriptionRequest>,
        auditLogs: List<AuditLog>,
        serverExtendedJson: JsonObject? = null,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ExtendedDashboardStats {
        val todayStart = now.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
        val monthStart = now.atZone(zoneId).toLocalDate().withDayOfMonth(1).atStartOfDay(zoneId).toInstant()
        val prevMonthStart = now.atZone(zoneId).toLocalDate().minusMonths(1).withDayOfMonth(1).atStartOfDay(zoneId).toInstant()

        val computedNewToday = teachers.count {
            val dt = parseInstantFlexible(it.created_at)
            dt != null && !dt.isBefore(todayStart)
        }
        val computedNewMonth = teachers.count {
            val dt = parseInstantFlexible(it.created_at)
            dt != null && !dt.isBefore(monthStart)
        }
        val computedIncomplete = teachers.count { !it.isRegistrationComplete }

        val freeSubs = teachers.count { t ->
            val plan = plans.find { it.id == (t.plan_id ?: t.subscription_plan_id) }
            val subSt = t.subscription_status?.trim()?.lowercase()
            subSt == "free" || (plan != null && plan.price <= 0.0)
        }
        val cancelledSubs = teachers.count {
            val subSt = it.subscription_status?.trim()?.lowercase()
            subSt == "cancelled" || subSt == "canceled" || subSt == "ملغي"
        }

        val approvedReqs = independentRequests.filter { it.normalizedStatus == "approved" && it.amount > 0.0 }
        val computedRevenueToday = approvedReqs.filter {
            val dt = parseInstantFlexible(it.createdAt)
            dt != null && !dt.isBefore(todayStart)
        }.sumOf { it.amount }

        val computedPrevMonthRev = approvedReqs.filter {
            val dt = parseInstantFlexible(it.createdAt)
            dt != null && !dt.isBefore(prevMonthStart) && dt.isBefore(monthStart)
        }.sumOf { it.amount }

        val byPlanFromServer = (serverExtendedJson?.get("revenue_by_plan") as? JsonArray)?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val pName = obj["plan_name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val matchingSubs = teachers.count { t ->
                val pId = t.plan_id ?: t.subscription_plan_id
                plans.find { it.id == pId }?.name?.equals(pName, ignoreCase = true) == true
            }
            PlanRevenueSummary(
                planName = pName,
                subscriberCount = matchingSubs,
                approvedPaymentsCount = obj["approved_count"]?.jsonPrimitive?.intOrNull ?: 0,
                totalRevenue = obj["total_revenue"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            )
        }.orEmpty()

        val computedByPlan = if (byPlanFromServer.isNotEmpty()) {
            byPlanFromServer
        } else {
            plans.map { plan ->
                val subsCount = teachers.count { (it.plan_id ?: it.subscription_plan_id) == plan.id }
                val planReqs = approvedReqs.filter {
                    it.planId == plan.id || it.planName?.equals(plan.name, ignoreCase = true) == true
                }
                PlanRevenueSummary(
                    planName = plan.name,
                    subscriberCount = subsCount,
                    approvedPaymentsCount = planReqs.size,
                    totalRevenue = planReqs.sumOf { it.amount }
                )
            }.sortedByDescending { it.totalRevenue }
        }

        val recentRegs = teachers
            .sortedByDescending { it.created_at ?: "" }
            .take(4)
            .map {
                RecentPlatformActivity(
                    id = it.id,
                    title = it.full_name,
                    subtitle = it.center_name ?: it.subject ?: "تسجيل مدرس مستقل",
                    timestamp = formatArabicDateShort(it.created_at),
                    category = "teacher"
                )
            }

        val recentPay = independentRequests
            .sortedByDescending { it.createdAt ?: "" }
            .take(4)
            .map {
                RecentPlatformActivity(
                    id = it.id,
                    title = "${it.teacherName ?: "مدرس"} • ${formatCurrencyEgp(it.amount)}",
                    subtitle = "${it.planName ?: "باقة"} (${it.normalizedStatus})",
                    timestamp = formatArabicDateShort(it.createdAt),
                    category = "payment"
                )
            }

        val recentOps = auditLogs.take(4).map {
            RecentPlatformActivity(
                id = it.id ?: it.action,
                title = it.actionLabelArabic,
                subtitle = it.summaryText,
                timestamp = formatArabicDateShort(it.created_at),
                category = "audit"
            )
        }

        val timestampNow = SimpleDateFormat("HH:mm • yyyy-MM-dd", Locale.US).format(Date(now.toEpochMilli()))
        return ExtendedDashboardStats(
            newTeachersToday = serverExtendedJson?.get("new_teachers_today")?.jsonPrimitive?.intOrNull ?: computedNewToday,
            newTeachersThisMonth = serverExtendedJson?.get("new_teachers_month")?.jsonPrimitive?.intOrNull ?: computedNewMonth,
            incompleteRegistrationsCount = serverExtendedJson?.get("incomplete_registrations")?.jsonPrimitive?.intOrNull ?: computedIncomplete,
            freeSubscriptionsCount = freeSubs,
            cancelledSubscriptionsCount = cancelledSubs,
            revenueToday = serverExtendedJson?.get("revenue_today")?.jsonPrimitive?.doubleOrNull ?: computedRevenueToday,
            previousPeriodRevenue = serverExtendedJson?.get("previous_month_revenue")?.jsonPrimitive?.doubleOrNull ?: computedPrevMonthRev,
            revenueByPlan = computedByPlan,
            recentRegistrations = recentRegs,
            recentPayments = recentPay,
            recentAdminOperations = recentOps,
            lastUpdatedLabel = timestampNow
        )
    }

    fun buildStudentsOverview(
        allStudents: List<Student>,
        teachers: List<Teacher>,
        plans: List<SubscriptionPlan>
    ): StudentsOverview {
        val activeStudents = allStudents.filter { it.deleted_at == null }
        val deletedStudents = allStudents.filter { it.deleted_at != null }
        val teacherMap = teachers.associateBy { it.id }

        val activeByTeacher = activeStudents.groupBy { it.teacher_id }
        val deletedByTeacher = deletedStudents.groupBy { it.teacher_id }

        val orphanedCount = activeStudents.count { it.teacher_id !in teacherMap }
        val distributions = teachers.map { teacher ->
            val planId = teacher.plan_id ?: teacher.subscription_plan_id
            val plan = plans.find { it.id == planId }
            val activeCount = activeByTeacher[teacher.id]?.size ?: 0
            val deletedCount = deletedByTeacher[teacher.id]?.size ?: 0
            TeacherStudentDistribution(
                teacherId = teacher.id,
                teacherName = teacher.full_name,
                centerName = teacher.center_name,
                activeStudentsCount = activeCount,
                deletedStudentsCount = deletedCount,
                planName = plan?.name,
                maxAllowedStudents = plan?.maxStudents
            )
        }.sortedByDescending { it.activeStudentsCount }

        val overLimitTeachers = distributions.filter { it.isOverPlanLimit }
        val diagnostics = mutableListOf<StudentHealthDiagnostic>()
        if (orphanedCount > 0) {
            diagnostics.add(
                StudentHealthDiagnostic(
                    id = "orphaned_students",
                    title = "طلاب غير مرتبطين بمدرس نشط",
                    details = "يوجد $orphanedCount سجل طالب مرتبط بـ teacher_id غير موجود في جدول المدرسين.",
                    severity = "warning"
                )
            )
        }
        overLimitTeachers.forEach { dist ->
            diagnostics.add(
                StudentHealthDiagnostic(
                    id = "over_limit_${dist.teacherId}",
                    title = "تجاوز الحد الأقصى للباقة: ${dist.teacherName}",
                    details = "لديه ${dist.activeStudentsCount} طالب بينما حد الباقة (${dist.planName ?: "الحالية"}) هو ${dist.maxAllowedStudents}.",
                    severity = "error"
                )
            )
        }

        return StudentsOverview(
            totalActiveStudents = activeStudents.size,
            totalSoftDeletedStudents = deletedStudents.size,
            teachersWithOverLimitCount = overLimitTeachers.size,
            orphanedStudentsCount = orphanedCount,
            distributions = distributions,
            diagnostics = diagnostics
        )
    }

    fun generateReport(
        category: ReportCategory,
        range: ReportTimeRange,
        teachers: List<Teacher>,
        students: List<Student>,
        plans: List<SubscriptionPlan>,
        independentRequests: List<IndependentSubscriptionRequest>,
        now: Instant = Instant.now()
    ): GeneratedReportTable {
        val cutoff = cutoffForReportRange(range, now)
        val filteredReqs = independentRequests.filter { filterInstantByRange(parseInstantFlexible(it.createdAt), cutoff) }
        val filteredTeachers = teachers.filter { filterInstantByRange(parseInstantFlexible(it.created_at), cutoff) }
        val filteredStudents = students.filter { it.deleted_at == null && filterInstantByRange(parseInstantFlexible(it.created_at), cutoff) }

        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date.from(now))

        return when (category) {
            ReportCategory.REVENUE -> {
                val approved = filteredReqs.filter { it.normalizedStatus == "approved" && it.amount > 0 }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "الباقة", "الفترة", "المبلغ", "التاريخ"),
                    rows = approved.map {
                        listOf(
                            it.teacherName ?: "مدرس",
                            it.planName ?: "غير محدد",
                            it.billingPeriod ?: "شهري",
                            formatCurrencyEgp(it.amount),
                            formatArabicDateShort(it.createdAt)
                        )
                    },
                    summaryMetrics = listOf(
                        "إجمالي الإيرادات المعتمدة" to formatCurrencyEgp(approved.sumOf { it.amount }),
                        "عدد العمليات المعتمدة" to approved.size.toString()
                    ),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.MONTHLY_SUBSCRIPTIONS -> {
                val monthly = filteredReqs.filter {
                    it.normalizedStatus == "approved" && it.amount > 0 &&
                        (it.billingPeriod?.lowercase() in setOf("monthly", "month", "شهري", null))
                }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "الباقة", "المبلغ", "التاريخ"),
                    rows = monthly.map {
                        listOf(it.teacherName ?: "مدرس", it.planName ?: "-", formatCurrencyEgp(it.amount), formatArabicDateShort(it.createdAt))
                    },
                    summaryMetrics = listOf(
                        "اشتراكات شهرية معتمدة" to monthly.size.toString(),
                        "الإيراد الشهري" to formatCurrencyEgp(monthly.sumOf { it.amount })
                    ),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.ANNUAL_SUBSCRIPTIONS -> {
                val annual = filteredReqs.filter {
                    it.normalizedStatus == "approved" && it.amount > 0 &&
                        (it.billingPeriod?.lowercase() !in setOf("monthly", "month", "شهري", null))
                }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "الباقة", "المبلغ", "التاريخ"),
                    rows = annual.map {
                        listOf(it.teacherName ?: "مدرس", it.planName ?: "-", formatCurrencyEgp(it.amount), formatArabicDateShort(it.createdAt))
                    },
                    summaryMetrics = listOf(
                        "اشتراكات سنوية معتمدة" to annual.size.toString(),
                        "الإيراد السنوي" to formatCurrencyEgp(annual.sumOf { it.amount })
                    ),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.TRIAL_CONVERSIONS -> {
                val trialTeachers = filteredTeachers.filter { it.subscription_status?.equals("trial", ignoreCase = true) == true }
                val paidIds = filteredReqs.filter { it.normalizedStatus == "approved" && it.amount > 0 }.map { it.teacherId }.toSet()
                val converted = teachers.filter { it.id in paidIds }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "حالة الحساب", "حالة الاشتراك", "تحوّل لمدفوع؟"),
                    rows = (trialTeachers + converted).distinctBy { it.id }.map {
                        listOf(it.full_name, it.account_status ?: "-", it.subscription_status ?: "-", if (it.id in paidIds) "نعم" else "تجريبي/غير محول")
                    },
                    summaryMetrics = listOf(
                        "حسابات تجريبية" to trialTeachers.size.toString(),
                        "حسابات محوّلة لمدفوع" to converted.size.toString()
                    ),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.EXPIRING_AND_EXPIRED -> {
                val soon = now.plus(7, ChronoUnit.DAYS)
                val matched = teachers.filter {
                    val end = parseInstantFlexible(it.subscription_end_date, endOfDay = true) ?: return@filter false
                    end.isBefore(now) || !end.isAfter(soon)
                }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "الهاتف", "الحالة", "تاريخ الانتهاء"),
                    rows = matched.map {
                        listOf(it.full_name, it.phone_number ?: "-", it.subscription_status ?: "-", formatArabicDateShort(it.subscription_end_date))
                    },
                    summaryMetrics = listOf("اشتراكات منتهية أو قريبة" to matched.size.toString()),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.APPROVED_PAYMENTS, ReportCategory.REJECTED_PAYMENTS -> {
                val targetStatus = if (category == ReportCategory.APPROVED_PAYMENTS) "approved" else "rejected"
                val rows = filteredReqs.filter { it.normalizedStatus == targetStatus }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "الباقة", "المبلغ", "الوسيلة", "التاريخ"),
                    rows = rows.map {
                        listOf(it.teacherName ?: "مدرس", it.planName ?: "-", formatCurrencyEgp(it.amount), it.paymentMethod ?: "-", formatArabicDateShort(it.createdAt))
                    },
                    summaryMetrics = listOf(
                        "عدد الطلبات" to rows.size.toString(),
                        "الإجمالي" to formatCurrencyEgp(rows.sumOf { it.amount })
                    ),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.ACTIVE_VS_SUSPENDED -> {
                val activeCount = filteredTeachers.count { it.account_status?.lowercase() in setOf("active", "approved", "نشط", "مفعل") }
                val suspendedCount = filteredTeachers.count { it.account_status?.lowercase() in setOf("suspended", "موقوف") }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "السنتر", "حالة الحساب", "حالة الاشتراك"),
                    rows = filteredTeachers.map {
                        listOf(it.full_name, it.center_name ?: "-", it.account_status ?: "pending", it.subscription_status ?: "-")
                    },
                    summaryMetrics = listOf(
                        "النشطون" to activeCount.toString(),
                        "الموقوفون" to suspendedCount.toString()
                    ),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.TEACHER_GROWTH -> {
                val grouped = filteredTeachers.groupBy { formatArabicDateShort(it.created_at).take(7) }.toSortedMap()
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("الشهر", "عدد المسجلين الجدد", "المكتملون"),
                    rows = grouped.map { (month, list) ->
                        listOf(month, list.size.toString(), list.count { it.isRegistrationComplete }.toString())
                    },
                    summaryMetrics = listOf("إجمالي المسجلين" to filteredTeachers.size.toString()),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.STUDENT_GROWTH -> {
                val teacherNames = teachers.associateBy({ it.id }, { it.full_name })
                val byTeacher = filteredStudents.groupBy { it.teacher_id }.entries.sortedByDescending { it.value.size }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("المدرس", "الطلاب المضافون", "عينة المراحل"),
                    rows = byTeacher.map { (tid, list) ->
                        listOf(
                            teacherNames[tid] ?: tid.take(8),
                            list.size.toString(),
                            list.mapNotNull { it.grade }.distinct().take(2).joinToString("، ").ifBlank { "-" }
                        )
                    },
                    summaryMetrics = listOf("إجمالي الطلاب بالفترة" to filteredStudents.size.toString()),
                    generatedAtLabel = timestamp
                )
            }
            ReportCategory.MOST_SUBSCRIBED_PLANS -> {
                val rows = plans.map { plan ->
                    val subs = teachers.count { (it.plan_id ?: it.subscription_plan_id) == plan.id }
                    val rev = filteredReqs.filter {
                        it.normalizedStatus == "approved" && (it.planId == plan.id || it.planName == plan.name)
                    }.sumOf { it.amount }
                    listOf(plan.name, subs.toString(), formatCurrencyEgp(plan.price), formatCurrencyEgp(rev))
                }.sortedByDescending { it[1].toIntOrNull() ?: 0 }
                GeneratedReportTable(
                    category = category,
                    range = range,
                    headers = listOf("الباقة", "عدد المشتركين", "السعر", "الإيراد"),
                    rows = rows,
                    summaryMetrics = listOf("عدد الباقات" to plans.size.toString()),
                    generatedAtLabel = timestamp
                )
            }
        }
    }
}
