import { serve } from "https://deno.land/std@0.177.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.39.8";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

// Recognized valid unstarted or rejected registration statuses eligible for permanent deletion
const VALID_DELETABLE_STATUSES = [
  "pending",
  "new",
  "معلق",
  "قيد_المراجعة",
  "تحت_المراجعة",
  "submitted",
  "rejected",
  "مرفوض"
];
const VALID_PENDING_STATUSES = VALID_DELETABLE_STATUSES;

export function canDeleteTeacherAccountStatus(
  accountStatus: unknown,
  hasVerifiedDeletionRequest: boolean
): boolean {
  const normalized = typeof accountStatus === "string" ? accountStatus.trim().toLowerCase() : "";
  return VALID_DELETABLE_STATUSES.includes(normalized) ||
    (normalized === "suspended" && hasVerifiedDeletionRequest);
}

// Disallowed subscription statuses indicating the teacher has used or is using the system
const FORBIDDEN_SUBSCRIPTION_STATUSES = [
  "active",
  "paid",
  "trial",
  "نشط",
  "مدفوع"
];

interface RelatedTableSpec {
  name: string;
  label: string;
  column: string;
  isRequiredCore: boolean; // Core tables MUST exist in schema; cannot be skipped
}

// Exhaustive defense-in-depth list of educational, notification, messaging, and operational tables
const RELATED_TABLES: RelatedTableSpec[] = [
  // Core educational tables (students is the ONLY confirmed educational table in the client schema)
  { name: "students", label: "الطلاب", column: "teacher_id", isRequiredCore: true },

  // Auxiliary educational tables (gracefully skipped if table or column is absent in the database)
  { name: "groups", label: "المجموعات الدراسية", column: "teacher_id", isRequiredCore: false },
  { name: "attendance", label: "سجلات الحضور والغياب", column: "teacher_id", isRequiredCore: false },
  { name: "exams", label: "الامتحانات", column: "teacher_id", isRequiredCore: false },
  { name: "grades", label: "الدرجات", column: "teacher_id", isRequiredCore: false },
  { name: "homework", label: "الواجبات المنزلية", column: "teacher_id", isRequiredCore: false },
  { name: "lesson_payments", label: "مدفوعات الدروس", column: "teacher_id", isRequiredCore: false },
  { name: "monthly_reports", label: "التقارير الشهرية", column: "teacher_id", isRequiredCore: false },
  { name: "recitations", label: "سجلات التسميع", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_subscriptions", label: "سجلات الاشتراكات", column: "teacher_id", isRequiredCore: false },
  { name: "lessons", label: "الحصص والدروس", column: "teacher_id", isRequiredCore: false },
  { name: "classes", label: "الفصول الدراسية", column: "teacher_id", isRequiredCore: false },
  { name: "subscriptions", label: "الاشتراكات", column: "teacher_id", isRequiredCore: false },
  { name: "payments", label: "المدفوعات", column: "teacher_id", isRequiredCore: false },

  // Extension & operational tables (messaging, alerts, notifications, schedules)
  { name: "group_days", label: "مواعيد المجموعات الدراسية", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_notification_settings", label: "إعدادات إشعارات المدرس", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_whatsapp_contacts", label: "جهات اتصال واتساب المدرس", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_whatsapp_sessions", label: "جلسات واتساب المدرس", column: "teacher_id", isRequiredCore: false },
  { name: "homework_notification_events", label: "أحداث إشعارات الواجبات", column: "teacher_id", isRequiredCore: false },
  { name: "notification_delivery_attempts", label: "محاولات تسليم الإشعارات", column: "teacher_id", isRequiredCore: false },
  { name: "notification_delivery_logicals", label: "سجلات إرسال الإشعارات", column: "teacher_id", isRequiredCore: false },
  { name: "system_monitoring_alerts", label: "تنبيهات مراقبة النظام", column: "teacher_id", isRequiredCore: false },
  { name: "notifications", label: "الإشعارات العامة", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_notifications", label: "إشعارات المدرسين", column: "teacher_id", isRequiredCore: false },
  { name: "student_attendance", label: "سجلات حضور الطلاب التفصيلية", column: "teacher_id", isRequiredCore: false },
  { name: "student_grades", label: "سجلات درجات الطلاب التفصيلية", column: "teacher_id", isRequiredCore: false },
  { name: "student_payments", label: "مدفوعات الطلاب", column: "teacher_id", isRequiredCore: false },
  { name: "student_homework", label: "تسليمات واجبات الطلاب", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_schedules", label: "جداول مواعيد المدرس", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_files", label: "ملفات ومستندات المدرس", column: "teacher_id", isRequiredCore: false },
  { name: "teacher_notes", label: "ملاحظات المدرس", column: "teacher_id", isRequiredCore: false },
  { name: "messages", label: "الرسائل والمحادثات", column: "teacher_id", isRequiredCore: false }
];

const getEnv = (key: string): string | undefined => {
  if (typeof Deno !== "undefined" && (Deno as any)?.env?.get) {
    return (Deno as any).env.get(key);
  }
  if (typeof process !== "undefined" && process?.env) {
    return process.env[key];
  }
  return undefined;
};

export async function handleTeacherDeletion(
  req: Request,
  injectedClients?: {
    supabaseCaller?: any;
    supabaseAdmin?: any;
  }
): Promise<Response> {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  if (req.method !== "POST") {
    return new Response(
      JSON.stringify({ success: false, error: "طريقة الطلب غير مدعومة. يجب استخدام POST." }),
      { status: 405, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  }

  const operationId = crypto.randomUUID();
  let acquiredLock = false;
  let targetTeacherIdForLock: string | null = null;
  let supabaseAdmin: any = null;

  try {
    const supabaseUrl = getEnv("SUPABASE_URL");
    const supabaseAnonKey = getEnv("SUPABASE_ANON_KEY");
    const supabaseServiceKey = getEnv("SUPABASE_SERVICE_ROLE_KEY");

    if (!supabaseUrl || !supabaseAnonKey || !supabaseServiceKey) {
      return new Response(
        JSON.stringify({ success: false, error: "إعدادات خادم Supabase غير مكتملة (متغيرات البيئة مفقودة)." }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 1. Verify caller authentication via Bearer token
    const authHeader = req.headers.get("Authorization");
    if (!authHeader || !authHeader.startsWith("Bearer ")) {
      return new Response(
        JSON.stringify({ success: false, error: "غير مصرح: يرجى تسجيل الدخول أولاً." }),
        { status: 401, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const token = authHeader.replace("Bearer ", "").trim();
    const supabaseCaller = injectedClients?.supabaseCaller || createClient(supabaseUrl, supabaseAnonKey, {
      auth: { persistSession: false },
      global: { headers: { Authorization: `Bearer ${token}` } },
    });

    const { data: { user: callerUser }, error: userAuthError } = await supabaseCaller.auth.getUser();
    if (userAuthError || !callerUser) {
      return new Response(
        JSON.stringify({ success: false, error: "جلسة المستخدم غير صالحة أو منتهية الصلاحية." }),
        { status: 401, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 2. Server-side verification that caller is an active Admin in admin_users
    supabaseAdmin = injectedClients?.supabaseAdmin || createClient(supabaseUrl, supabaseServiceKey, {
      auth: { persistSession: false },
    });

    const { data: adminRecord, error: adminQueryErr } = await supabaseAdmin
      .from("admin_users")
      .select("id, user_id, is_active")
      .eq("user_id", callerUser.id)
      .eq("is_active", true)
      .maybeSingle();

    if (adminQueryErr) {
      console.error("Admin verification query failed:", {
        code: adminQueryErr.code,
        message: adminQueryErr.message,
        details: adminQueryErr.details,
        hint: adminQueryErr.hint
      });
      return new Response(
        JSON.stringify({
          success: false,
          error: "فشل التحقق من صلاحيات المشرف بسبب خطأ في الخادم. يرجى المحاولة لاحقاً."
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (!adminRecord) {
      return new Response(
        JSON.stringify({ success: false, error: "غير مصرح: هذا الحساب لا يملك صلاحيات المشرف النشط." }),
        { status: 403, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 3. Parse and validate input payload
    let body: any;
    try {
      body = await req.json();
    } catch {
      return new Response(
        JSON.stringify({ success: false, error: "صيغة البيانات غير صحيحة (JSON غير صالح)." }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const rawTeacherId = body?.teacher_id;
    if (typeof rawTeacherId !== "string" || !rawTeacherId.trim()) {
      return new Response(
        JSON.stringify({ success: false, error: "معرّف المدرس (teacher_id) مطلوب ويجب أن يكون نصاً صالحاً." }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const teacherId = rawTeacherId.trim();

    // Strict identifier validation: alphanumeric with dashes/underscores, 3-128 chars (matches standard UUID and slug IDs)
    const isValidIdentifier = /^[0-9a-zA-Z_-]{3,128}$/.test(teacherId);
    if (!isValidIdentifier) {
      return new Response(
        JSON.stringify({
          success: false,
          error: "صيغة معرّف المدرس (teacher_id) غير صالحة. يجب أن يتكون من أحرف وأرقام وشرطات فقط بدون مسافات أو رموز خاصة."
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }
    targetTeacherIdForLock = teacherId;

    // 4. ATOMIC CONCURRENCY LOCK WITH TOKEN-BOUND LEASE
    const { data: lockResult, error: lockRpcErr } = await supabaseAdmin.rpc(
      "acquire_teacher_deletion_lock",
      {
        p_teacher_id: teacherId,
        p_admin_id: callerUser.id,
        p_lock_token: operationId
      }
    );

    if (lockRpcErr) {
      console.error("Acquire lock RPC failed:", {
        code: lockRpcErr.code,
        message: lockRpcErr.message,
        details: lockRpcErr.details,
        hint: lockRpcErr.hint
      });

      const isMissingRpc = lockRpcErr.code === "42883" ||
                           lockRpcErr.code === "PGRST202" ||
                           (typeof lockRpcErr.message === "string" &&
                            lockRpcErr.message.includes("acquire_teacher_deletion_lock"));

      if (isMissingRpc) {
        return new Response(
          JSON.stringify({
            success: false,
            error: "آلية القفل الذري الخادمي غير مفعلة في قاعدة البيانات (دالة acquire_teacher_deletion_lock غير موجودة). يرجى مراجعة وتطبيق ملف migration القفل أولاً لضمان سلامة العمليات المتزامنة."
          }),
          { status: 503, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      return new Response(
        JSON.stringify({
          success: false,
          error: "تعذر تفعيل قفل الأمان لعملية الحذف لوجود خطأ في الخادم. يرجى إعادة المحاولة."
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (lockResult !== true) {
      return new Response(
        JSON.stringify({
          success: false,
          error: "هناك عملية حذف جارية بالفعل على هذا المدرس في الخادم. يرجى الانتظار حتى تكتمل."
        }),
        { status: 409, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    acquiredLock = true;

    // 5. Retrieve teacher record from public.teachers
    // Proactively query specific columns including user_id, with resilient select("*") fallback if any column is absent (42703)
    let teacher: any = null;
    let teacherQueryError: any = null;

    const initialTeacherQuery = await supabaseAdmin
      .from("teachers")
      .select("id, full_name, email, account_status, subscription_status, subscription_start_date, user_id")
      .eq("id", teacherId)
      .maybeSingle();

    if (initialTeacherQuery.error) {
      const isColMissing = initialTeacherQuery.error.code === "42703" ||
                           (typeof initialTeacherQuery.error.message === "string" &&
                            (initialTeacherQuery.error.message.includes("column") ||
                             initialTeacherQuery.error.message.includes("does not exist")));
      if (isColMissing) {
        // Fallback: query with select("*") so PostgREST dynamically retrieves all existing table columns safely
        const fallbackTeacherQuery = await supabaseAdmin
          .from("teachers")
          .select("*")
          .eq("id", teacherId)
          .maybeSingle();

        if (fallbackTeacherQuery.error) {
          teacherQueryError = fallbackTeacherQuery.error;
        } else if (fallbackTeacherQuery.data) {
          const row = fallbackTeacherQuery.data;
          teacher = {
            id: row.id,
            full_name: row.full_name || row.name || "",
            email: row.email || null,
            account_status: row.account_status || row.status || null,
            subscription_status: row.subscription_status || null,
            subscription_start_date: row.subscription_start_date || null,
            user_id: row.user_id || null
          };
        } else {
          teacher = null;
        }
      } else {
        teacherQueryError = initialTeacherQuery.error;
      }
    } else {
      teacher = initialTeacherQuery.data;
    }

    if (teacherQueryError) {
      const errCode = teacherQueryError.code || "";
      const isPermissionError = errCode === "42501" || errCode === "PGRST301" ||
                                (typeof teacherQueryError.message === "string" &&
                                 (teacherQueryError.message.includes("permission") ||
                                  teacherQueryError.message.includes("row-level security")));
      const isInvalidIdError = errCode === "22P02";
      const httpStatus = isPermissionError ? 403 : (isInvalidIdError ? 400 : 500);

      console.error("Teacher record query failed:", {
        stage: "TEACHER_RECORD_QUERY",
        operation_id: operationId,
        http_status: httpStatus,
        error: {
          code: teacherQueryError.code,
          message: teacherQueryError.message,
          details: teacherQueryError.details,
          hint: teacherQueryError.hint
        },
        teacherIdPrefix: teacherId.substring(0, Math.min(8, teacherId.length)) + "..."
      });

      if (isPermissionError) {
        return new Response(
          JSON.stringify({
            success: false,
            error: "تعذر الوصول إلى سجل المدرس بسبب قيود الصلاحيات في النظام."
          }),
          { status: 403, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      if (isInvalidIdError) {
        return new Response(
          JSON.stringify({
            success: false,
            error: "صيغة معرّف المدرس غير صالحة."
          }),
          { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      return new Response(
        JSON.stringify({
          success: false,
          error: "تعذر قراءة سجل المدرس من قاعدة البيانات. يرجى إعادة المحاولة لاحقاً."
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const isUuidTeacherId = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(teacherId);

    // 6. Query audit logs specifically for this teacher to inspect past operations and retry state
    let auditLogQuery = supabaseAdmin
      .from("admin_audit_logs")
      .select("id, action, details, created_at");

    if (isUuidTeacherId) {
      auditLogQuery = auditLogQuery.or(`target_teacher_id.eq.${teacherId},details->>teacher_id.eq.${teacherId}`);
    } else {
      auditLogQuery = auditLogQuery.eq("details->>teacher_id", teacherId);
    }

    const { data: recentLogs, error: logFetchErr } = await auditLogQuery
      .order("created_at", { ascending: false })
      .limit(20);

    if (logFetchErr) {
      return new Response(
        JSON.stringify({
          success: false,
          error: "تعذر التحقق من سجل العمليات السابقة وقفل الأمان: " + logFetchErr.message
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    let verifiedPastOperation: {
      operationId: string;
      authUserId: string;
      authDeleted: boolean;
      stage: string;
      resultStatus: string;
    } | null = null;
    let alreadyCompleted = false;

    if (recentLogs && recentLogs.length > 0) {
      for (const log of recentLogs) {
        if (!log.details) continue;
        try {
          const details = typeof log.details === "string" ? JSON.parse(log.details) : log.details;
          if (details && details.teacher_id === teacherId) {
            if (log.action === "DELETE_TEACHER" && details.result_status === "SUCCESS") {
              alreadyCompleted = true;
              break;
            }

            // Check if a structured past partial failure exists with verified auth_user_id
            if (
              !verifiedPastOperation &&
              log.action === "DELETE_TEACHER_INITIATED" &&
              details.result_status === "PARTIAL_FAILURE" &&
              details.stage === "DB_DELETION_FAILED" &&
              details.auth_deleted === true &&
              details.auth_user_id &&
              details.operation_id
            ) {
              verifiedPastOperation = {
                operationId: details.operation_id,
                authUserId: details.auth_user_id,
                authDeleted: true,
                stage: details.stage,
                resultStatus: details.result_status
              };
            }
          }
        } catch {
          // Non-JSON audit entry or parsing error, safely ignore
        }
      }
    }

    // If teacher record is already gone from DB
    if (!teacher) {
      if (alreadyCompleted) {
        return new Response(
          JSON.stringify({
            success: true,
            message: "تم حذف حساب المدرس وبياناته مسبقاً بنجاح.",
            already_deleted: true
          }),
          { status: 200, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      return new Response(
        JSON.stringify({ success: false, error: "المدرس غير موجود في سجلات النظام." }),
        { status: 404, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 7. A suspended account is eligible only when the owner verified a self-service
    // deletion request by email OTP. All subscription/FK checks below remain mandatory.
    const accountStatus = (teacher.account_status || "").trim().toLowerCase();
    const subscriptionStatus = (teacher.subscription_status || "").trim().toLowerCase();
    let verifiedDeletionRequestId: string | null = null;

    if (accountStatus === "suspended") {
      const { data: deletionRequest, error: deletionRequestError } = await supabaseAdmin
        .from("teacher_account_deletion_requests")
        .select("id")
        .eq("teacher_id", teacherId)
        .eq("request_source", "privacy_web")
        .or("status.eq.requested,status.eq.reviewing")
        .limit(1)
        .maybeSingle();

      if (deletionRequestError) {
        console.error("Verified teacher deletion request lookup failed:", deletionRequestError.message);
        return new Response(
          JSON.stringify({
            success: false,
            error: "تعذر التحقق من طلب حذف الحساب الموثّق. تم إيقاف الحذف لحماية الحساب."
          }),
          { status: 503, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      verifiedDeletionRequestId = typeof deletionRequest?.id === "string" ? deletionRequest.id : null;
    }

    if (!canDeleteTeacherAccountStatus(accountStatus, Boolean(verifiedDeletionRequestId))) {
      const displayStatus = teacher.account_status || "غير محددة";
      return new Response(
        JSON.stringify({
          success: false,
          error: `لا يمكن حذف هذا الحساب لأن حالته ("${displayStatus}") غير مؤهلة للحذف المباشر. الحساب المعلّق لا يُقبل إلا بطلب حذف موثّق ومفتوح من صاحبه.`
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (
      FORBIDDEN_SUBSCRIPTION_STATUSES.includes(subscriptionStatus) ||
      (teacher.subscription_start_date && teacher.subscription_start_date.trim() !== "")
    ) {
      return new Response(
        JSON.stringify({
          success: false,
          error: "لا يمكن حذف هذا المدرس لوجود فترة اشتراك مسجلة له في النظام. يمكنك إيقاف الحساب بدلاً من الحذف."
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 8. DYNAMIC FOREIGN KEY AUDIT VIA POSTGRESQL CATALOG RPC
    // Inspects PostgreSQL's actual pg_constraint catalog for ANY referencing table
    const { data: fkAuditResult, error: fkAuditErr } = await supabaseAdmin.rpc(
      "check_teacher_foreign_dependencies",
      { p_teacher_id: teacherId }
    );

    if (fkAuditErr) {
      // If RPC is missing (pre-migration), we fall back to our defense-in-depth static table check,
      // but if it returned an actual catalog execution error, we must halt!
      const isMissingRpc = fkAuditErr.code === "42883" || fkAuditErr.code === "PGRST202";
      if (!isMissingRpc) {
        return new Response(
          JSON.stringify({
            success: false,
            error: "تعذر إكمال فحص التبعيات الخارجية للمدرس في قاعدة البيانات. تم إيقاف الحذف لحماية سلامة البيانات."
          }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
    } else if (fkAuditResult) {
      if (fkAuditResult.error) {
        return new Response(
          JSON.stringify({
            success: false,
            error: `فشل فحص التبعيات الخارجية في قاعدة البيانات: ${fkAuditResult.error}. تم إيقاف الحذف فوراً.`
          }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      if (Array.isArray(fkAuditResult.found_dependencies) && fkAuditResult.found_dependencies.length > 0) {
        const depDescriptions = fkAuditResult.found_dependencies.map(
          (d: any) => `${d.table} (${d.count})`
        );
        return new Response(
          JSON.stringify({
            success: false,
            error: `لا يمكن حذف هذا المدرس لوجود بيانات مرتبطة به تم اكتشافها في مخطط قاعدة البيانات: ${depDescriptions.join("، ")}. تم حظر الحذف لحماية سلامة البيانات.`
          }),
          { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
    }

    // 8b. Comprehensive Pre-checks: Check ALL operational/educational tables for foreign key records (Defense-in-Depth)
    const foundEntities: string[] = [];

    for (const spec of RELATED_TABLES) {
      const { count, error } = await supabaseAdmin
        .from(spec.name)
        .select("id", { count: "exact", head: true })
        .eq(spec.column, teacherId);

      if (!error) {
        if (typeof count === "number" && count > 0) {
          foundEntities.push(`${spec.label} (${count})`);
        }
        continue; // Checked successfully, proceed to NEXT table in RELATED_TABLES
      }

      // Check if table relation or referencing column physically does not exist in PostgreSQL / PostgREST
      const isRelationMissing =
        (error.code === "42P01" || error.code === "PGRST205") &&
        (typeof error.message === "string" &&
         (error.message.toLowerCase().includes("relation") ||
          error.message.toLowerCase().includes("table") ||
          error.message.toLowerCase().includes("could not find")));

      const isColumnMissing =
        error.code === "42703" ||
        (typeof error.message === "string" && error.message.toLowerCase().includes("column"));

      if (isRelationMissing || isColumnMissing) {
        if (spec.isRequiredCore) {
          return new Response(
            JSON.stringify({
              success: false,
              error: `تعذر إكمال فحص الأمان لغياب جدول تعليمي أساسي من المخطط: "${spec.label}" (${spec.name}). تم إيقاف عملية الحذف لحماية سلامة البيانات.`
            }),
            { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
          );
        } else {
          continue; // Gracefully skip non-core table if table or column does not exist
        }
      }

      console.error(`Error checking related table records for ${spec.name}:`, error);
      return new Response(
        JSON.stringify({
          success: false,
          error: `تعذر التأكد من خلو سجلات "${spec.label}" (${spec.name}) في قاعدة البيانات. تم إيقاف عملية الحذف لحماية سلامة البيانات.`
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (foundEntities.length > 0) {
      return new Response(
        JSON.stringify({
          success: false,
          error: `لا يمكن حذف هذا المدرس لوجود سجلات مرتبطة به: ${foundEntities.join("، ")}. لحماية سلامة البيانات والطلاب، يمكنك تعليق الحساب بدلاً من الحذف النهائي.`
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 9. Resolve & Strictly Cross-Verify Auth User Identity (NO EMAIL SEARCH, NO GUESSING, NO ASSUMPTION OF teacher.id = auth)
    let authUserId: string | null = null;
    let authCheckError: string | null = null;

    if (verifiedPastOperation && verifiedPastOperation.authUserId) {
      const pastAuthMatchesUserCol = Boolean(
        teacher.user_id && teacher.user_id === verifiedPastOperation.authUserId
      );

      const pastAuthMatchesIdWithEmail = Boolean(
        teacher.id && teacher.id === verifiedPastOperation.authUserId &&
        teacher.email && typeof teacher.email === "string"
      );

      if (pastAuthMatchesUserCol || pastAuthMatchesIdWithEmail) {
        authUserId = verifiedPastOperation.authUserId;
      } else {
        authCheckError = "معرّف Auth في سجل الفشل الجزئي السابق لا يطابق علاقة المخطط الموثقة بسجل المدرس في قاعدة البيانات.";
        verifiedPastOperation = null; // Invalidate untrusted past operation to prevent bypass
      }
    }

    // 9a. Check candidate ID from teacher.user_id (explicit FK column in teachers table)
    if (!authUserId && !authCheckError && teacher.user_id && typeof teacher.user_id === "string" && teacher.user_id.trim().length > 10) {
      const candidateId = teacher.user_id.trim();

      const { data: adminCheck, error: adminCheckError } = await supabaseAdmin
        .from("admin_users")
        .select("id")
        .eq("user_id", candidateId)
        .maybeSingle();

      if (adminCheckError) {
        console.error("Admin check query failed:", adminCheckError);
        return new Response(
          JSON.stringify({
            success: false,
            error: "تعذر التحقق من سجلات المشرفين لحماية حسابات الإدارة لوجود خطأ في الخادم. تم إيقاف الحذف فوراً."
          }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      if (adminCheck) {
        return new Response(
          JSON.stringify({
            success: false,
            error: "معرّف المستخدم المقترن بسجل المدرس يخص حساب مسؤول في النظام (Admin User)! تم حظر الحذف فوراً لحماية حسابات الإدارة."
          }),
          { status: 403, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      const { data, error } = await supabaseAdmin.auth.admin.getUserById(candidateId);
      if (!error && data?.user?.id === candidateId) {
        if (teacher.email && data.user.email) {
          if (teacher.email.trim().toLowerCase() === data.user.email.trim().toLowerCase()) {
            authUserId = data.user.id;
          } else {
            authCheckError = `عدم تطابق بين البريد الإلكتروني للمدرس (${teacher.email}) وبريد مستخدم Auth (${data.user.email})`;
          }
        } else {
          const userMetaTeacherId = data.user.user_metadata?.teacher_id;
          const userRole = data.user.user_metadata?.role || data.user.app_metadata?.role;
          if (userMetaTeacherId === teacher.id || userRole === "teacher" || userRole === "مدرس") {
            authUserId = data.user.id;
          } else {
            authCheckError = "غياب البريد الإلكتروني وعدم وجود بيانات وصفية موثوقة (role/teacher_id) تؤكد ارتباط مستخدم Auth بهذا المدرس.";
          }
        }
      } else if (error) {
        authCheckError = `فحص user_id (${candidateId}): ${error.message}`;
      }
    }

    // 9b. Check candidate ID from teacher.id ONLY IF verified through schema metadata AND email match (NO BLIND ASSUMPTION)
    if (!authUserId && !authCheckError && teacher.id && typeof teacher.id === "string" && teacher.id.trim().length > 10) {
      const candidateId = teacher.id.trim();

      const { data: adminCheck, error: adminCheckError } = await supabaseAdmin
        .from("admin_users")
        .select("id")
        .eq("user_id", candidateId)
        .maybeSingle();

      if (adminCheckError) {
        console.error("Admin check query on teacher.id failed:", adminCheckError);
        return new Response(
          JSON.stringify({
            success: false,
            error: "تعذر التحقق من سجلات المشرفين لحماية حسابات الإدارة لوجود خطأ في الخادم. تم إيقاف الحذف فوراً."
          }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      if (adminCheck) {
        return new Response(
          JSON.stringify({
            success: false,
            error: "معرّف المدرس يطابق حساب مسؤول في النظام (Admin User)! تم حظر الحذف فوراً لحماية حسابات الإدارة."
          }),
          { status: 403, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      const { data, error } = await supabaseAdmin.auth.admin.getUserById(candidateId);
      if (!error && data?.user?.id === candidateId) {
        const userMetaTeacherId = data.user.user_metadata?.teacher_id;
        const userRole = data.user.user_metadata?.role || data.user.app_metadata?.role;
        const emailMatches = Boolean(
          teacher.email && data.user.email &&
          teacher.email.trim().toLowerCase() === data.user.email.trim().toLowerCase()
        );

        if (userMetaTeacherId === teacher.id || (emailMatches && (userRole === "teacher" || userRole === "مدرس"))) {
          authUserId = data.user.id;
        } else {
          authCheckError = "لا يوجد إثبات موثق في بيانات مستخدم Auth يربطه بسجل المدرس المطلوب (غياب تطابق البريد مع الدور، أو غياب معرف المدرس في البيانات الوصفية).";
        }
      } else if (error) {
        authCheckError = `فحص teacher.id (${candidateId}): ${error.message}`;
      }
    }

    const wasAuthAlreadyDeleted = verifiedPastOperation?.authDeleted === true;

    if (!authUserId && !wasAuthAlreadyDeleted) {
      return new Response(
        JSON.stringify({
          success: false,
          error: "تعذر التحقق من ارتباط حساب المدرس بمعرّف مستخدم موثوق في نظام المصادقة (Auth). تم إيقاف الحذف لحماية سلامة الحسابات وتجنب الحذف الخاطئ." + (authCheckError ? ` [${authCheckError}]` : "")
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 10. Record IN_PROGRESS audit log with unique operation_id
    const { data: lockAuditEntry, error: initAuditErr } = await supabaseAdmin
      .from("admin_audit_logs")
      .insert({
        admin_id: callerUser.id,
        target_teacher_id: isUuidTeacherId ? teacherId : null,
        action: "DELETE_TEACHER_INITIATED",
        details: {
          operation_id: operationId,
          teacher_id: teacherId,
          teacher_name: teacher.full_name,
          auth_user_id: authUserId,
          stage: "INITIATED",
          result_status: "IN_PROGRESS",
          auth_deleted: wasAuthAlreadyDeleted,
          is_retry: Boolean(verifiedPastOperation),
          previous_operation_id: verifiedPastOperation?.operationId || null
        }
      })
      .select("id")
      .single();

    if (initAuditErr || !lockAuditEntry) {
      return new Response(
        JSON.stringify({
          success: false,
          error: "فشل تسجيل بدء عملية الحذف في سجلات التدقيق الإدارية: " + (initAuditErr?.message || "تعذر إنشاء سجل التدقيق") + ". تم إيقاف العملية لعدم اكتمال التوثيق الرقابي."
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 11. DELETION STEP 1: Delete Auth User (or verify deletion on retry)
    let authDeletionSuccessful = wasAuthAlreadyDeleted;

    if (authUserId && !wasAuthAlreadyDeleted) {
      const { error: authDelErr } = await supabaseAdmin.auth.admin.deleteUser(authUserId);

      if (authDelErr) {
        const { error: updateAuditErr } = await supabaseAdmin.from("admin_audit_logs").update({
          details: {
            operation_id: operationId,
            teacher_id: teacherId,
            auth_user_id: authUserId,
            stage: "AUTH_DELETION_FAILED",
            result_status: "FAILED",
            error: authDelErr.message
          }
        }).eq("id", lockAuditEntry.id);

        if (updateAuditErr) {
          console.error("Failed to update audit log to FAILED:", updateAuditErr);
        }

        return new Response(
          JSON.stringify({
            success: false,
            error: "فشل حذف حساب المستخدم من نظام المصادقة (Auth). لم يتم حذف أي سجل من قاعدة البيانات."
          }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      } else {
        authDeletionSuccessful = true;
      }
    } else if (wasAuthAlreadyDeleted && authUserId) {
      const { data: checkUser, error: checkErr } = await supabaseAdmin.auth.admin.getUserById(authUserId);
      if (!checkErr && checkUser?.user) {
        const { error: reDeleteErr } = await supabaseAdmin.auth.admin.deleteUser(authUserId);
        if (reDeleteErr) {
          console.error("Failed to re-delete Auth user during retry:", reDeleteErr);
          return new Response(
            JSON.stringify({
              success: false,
              error: "تعذر إكمال حذف حساب Auth أثناء إعادة المحاولة. لم يتم تعديل قاعدة البيانات."
            }),
            { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
          );
        }
      }
      authDeletionSuccessful = true;
    }

    // 12. Safely preserve existing admin audit logs FK references before deleting teacher
    if (isUuidTeacherId) {
      const { error: nullifyErr } = await supabaseAdmin
        .from("admin_audit_logs")
        .update({ target_teacher_id: null })
        .eq("target_teacher_id", teacherId);

      if (nullifyErr) {
        console.error("Failed to nullify target_teacher_id in admin_audit_logs:", nullifyErr);

        if (authDeletionSuccessful) {
          // Record PARTIAL_FAILURE because Auth user was already permanently deleted
          const { error: partialLogErr } = await supabaseAdmin.from("admin_audit_logs").update({
            details: {
              operation_id: operationId,
              teacher_id: teacherId,
              auth_user_id: authUserId,
              stage: "AUDIT_NULLIFY_FAILED",
              result_status: "PARTIAL_FAILURE",
              error: nullifyErr.message,
              auth_deleted: true,
              retry_needed: true
            }
          }).eq("id", lockAuditEntry.id);

          if (partialLogErr) {
            console.error("Failed to record partial failure on audit log nullify failure:", partialLogErr);
          }

          return new Response(
            JSON.stringify({
              success: false,
              partial_success: true,
              operation_id: operationId,
              error: `تم حذف حساب المصادقة من Auth بنجاح، ولكن تعذر فك ارتباط سجلات التدقيق السابقة بالمدرس تمهيداً لحذف سجله. تم توثيق العملية برقم مرجعي (${operationId}) لحمايتها، ويمكن إعادة المحاولة بعد مراجعة قيود قاعدة البيانات.`
            }),
            { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
          );
        }

        return new Response(
          JSON.stringify({
            success: false,
            operation_id: operationId,
            error: "تعذر فك ارتباط سجلات التدقيق السابقة بالمدرس تمهيداً للحذف. تم إيقاف الحذف للحفاظ على سجلات التدقيق."
          }),
          { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
    }

    // 13. DELETION STEP 2: Delete teacher record from public.teachers AND VERIFY ROW COUNT
    const { data: deletedRows, error: dbDeleteErr } = await supabaseAdmin
      .from("teachers")
      .delete()
      .eq("id", teacherId)
      .select("id");

    const actuallyDeleted = Boolean(deletedRows && deletedRows.length > 0);

    if (dbDeleteErr || !actuallyDeleted) {
      const failureReason = dbDeleteErr
        ? dbDeleteErr.message
        : "لم يتم حذف أي سجل (قد يكون السجل محذوفاً بالفعل أو محجوباً بواسطة قيود أمان).";

      const { error: partialAuditErr } = await supabaseAdmin.from("admin_audit_logs").update({
        details: {
          operation_id: operationId,
          teacher_id: teacherId,
          auth_user_id: authUserId,
          stage: "DB_DELETION_FAILED",
          result_status: "PARTIAL_FAILURE",
          error: failureReason,
          auth_deleted: authDeletionSuccessful,
          retry_needed: true
        }
      }).eq("id", lockAuditEntry.id);

      if (partialAuditErr) {
        console.error("Failed to update audit log to PARTIAL_FAILURE:", partialAuditErr);
        // Attempt fallback insert to ensure partial failure is definitely persisted
        await supabaseAdmin.from("admin_audit_logs").insert({
          admin_id: callerUser.id,
          target_teacher_id: null,
          action: "DELETE_TEACHER_INITIATED",
          details: {
            operation_id: operationId,
            teacher_id: teacherId,
            auth_user_id: authUserId,
            stage: "DB_DELETION_FAILED_FALLBACK",
            result_status: "PARTIAL_FAILURE",
            error: failureReason,
            auth_deleted: authDeletionSuccessful,
            retry_needed: true
          }
        });
      }

      return new Response(
        JSON.stringify({
          success: false,
          partial_success: true,
          operation_id: operationId,
          error: `تم حذف حساب المصادقة من Auth بنجاح، ولكن فشل حذف سجل المدرس من جدول teachers: ${failureReason}. تم توثيق العملية برقم مرجعي (${operationId}) ويمكن إعادة المحاولة بعد مراجعة قيود قاعدة البيانات.`
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // 14. Finalize audit log on full completion AND VERIFY AUDIT UPDATE SUCCESS
    const { error: finalAuditErr } = await supabaseAdmin.from("admin_audit_logs").update({
      action: "DELETE_TEACHER",
      details: {
        operation_id: operationId,
        teacher_id: teacherId,
        auth_user_id: authUserId,
        teacher_name: teacher.full_name,
        stage: "COMPLETED",
        result_status: "SUCCESS",
        completed_at: new Date().toISOString()
      }
    }).eq("id", lockAuditEntry.id);

    if (finalAuditErr) {
      console.error("Failed to update audit log to SUCCESS, attempting fallback insert:", finalAuditErr);
      // Attempt fallback insert to prevent lost completion record
      await supabaseAdmin.from("admin_audit_logs").insert({
        admin_id: callerUser.id,
        target_teacher_id: null,
        action: "DELETE_TEACHER",
        details: {
          operation_id: operationId,
          teacher_id: teacherId,
          auth_user_id: authUserId,
          teacher_name: teacher.full_name,
          stage: "COMPLETED_FALLBACK",
          result_status: "SUCCESS",
          original_audit_id: lockAuditEntry.id,
          audit_update_error: finalAuditErr.message,
          completed_at: new Date().toISOString()
        }
      });

      return new Response(
        JSON.stringify({
          success: false,
          partial_success: true,
          operation_id: operationId,
          error: `تم حذف حساب المدرس وسجله بنجاح، ولكن تعذر تحديث سجل التدقيق الأساسي. تم إنشاء قيد تدقيق بديل برقم العملية (${operationId}).`
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    let deletionRequestCompleted = true;
    if (verifiedDeletionRequestId) {
      const completionNote = `حُذف حساب Auth وسجل المدرس بعد تحقق طلب الحذف بالبريد الإلكتروني، واجتياز فحص الاشتراك والتبعيات دون العثور على سجلات مترابطة؛ مرجع عملية الإدارة: ${operationId}.`;
      const { data: requestCompletion, error: requestCompletionError } = await supabaseCaller.rpc(
        "admin_process_teacher_deletion_request",
        {
          p_request_id: verifiedDeletionRequestId,
          p_action: "complete",
          p_retention_summary: completionNote
        }
      );
      if (requestCompletionError || requestCompletion?.success === false) {
        deletionRequestCompleted = false;
        console.error("Teacher account was deleted but the deletion request audit close-out failed:", requestCompletionError?.message ?? "RPC returned unsuccessful result");
      }
    }

    return new Response(
      JSON.stringify({
        success: true,
        message: "تم حذف حساب المدرس بعد اجتياز فحص الاشتراك والتبعيات.",
        deleted_teacher_id: teacherId,
        auth_deleted: true,
        operation_id: operationId,
        deletion_request_completed: deletionRequestCompleted
      }),
      { status: 200, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );

  } catch (error: any) {
    console.error("Unhandled exception in admin-delete-teacher:", error);
    return new Response(
      JSON.stringify({
        success: false,
        error: "حدث خطأ غير متوقع أثناء معالجة عملية الحذف: " + (error?.message || String(error))
      }),
      { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  } finally {
    // Release atomic lock strictly using targetTeacherIdForLock AND operationId
    if (acquiredLock && targetTeacherIdForLock && supabaseAdmin) {
      try {
        await supabaseAdmin.rpc("release_teacher_deletion_lock", {
          p_teacher_id: targetTeacherIdForLock,
          p_lock_token: operationId
        });
      } catch (releaseErr) {
        console.error("Error releasing atomic lock:", releaseErr);
      }
    }
  }
}

// Serve with Deno standard server. Keep test-only injected clients out of
// the Handler signature because Deno's second argument is ConnInfo.
if (typeof serve === "function") {
  serve((req: Request) => handleTeacherDeletion(req));
}
