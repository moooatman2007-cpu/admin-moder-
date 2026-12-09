// @ts-check
import test from "node:test";
import assert from "node:assert/strict";
import { handleTeacherDeletion } from "./index.ts";

// Set environment variables for Edge Function runtime simulation
process.env.SUPABASE_URL = "https://mock-project.supabase.co";
process.env.SUPABASE_ANON_KEY = "mock-anon-key";
process.env.SUPABASE_SERVICE_ROLE_KEY = "mock-service-role-key";

/**
 * Flexible Mock Supabase Client builder for testing handleTeacherDeletion directly.
 */
function buildMockClients(customConfig = {}) {
  const adminId = customConfig.adminId || "admin-uuid-001";
  const callerUser = customConfig.callerUser !== undefined
    ? customConfig.callerUser
    : { id: adminId, email: "admin@madar.com" };

  const mockCaller = {
    auth: {
      getUser: async () => ({
        data: { user: callerUser },
        error: customConfig.callerAuthError || null,
      }),
    },
  };

  const logsStore = customConfig.existingLogs || [];
  let acquiredLockToken = null;
  let releasedLockToken = null;

  const mockAdmin = {
    _logsStore: logsStore,
    _getAcquiredLockToken: () => acquiredLockToken,
    _getReleasedLockToken: () => releasedLockToken,
    auth: {
      admin: {
        getUserById: async (id) => {
          if (customConfig.authGetUserError) {
            return { data: null, error: customConfig.authGetUserError };
          }
          return {
            data: {
              user: {
                id,
                email: customConfig.authEmail !== undefined ? customConfig.authEmail : "teacher@test.com",
                user_metadata: customConfig.authUserMetadata || { role: "teacher" },
                app_metadata: customConfig.authAppMetadata || {},
              },
            },
            error: null,
          };
        },
        deleteUser: async (id) => {
          if (customConfig.authDeleteError) {
            return { error: customConfig.authDeleteError };
          }
          return { error: null };
        },
      },
    },
    rpc: async (fnName, params) => {
      if (fnName === "acquire_teacher_deletion_lock") {
        if (customConfig.lockRpcError) {
          return { data: null, error: customConfig.lockRpcError };
        }
        if (customConfig.lockAlreadyAcquired) {
          return { data: false, error: null };
        }
        acquiredLockToken = params?.p_lock_token;
        return { data: true, error: null };
      }
      if (fnName === "release_teacher_deletion_lock") {
        releasedLockToken = params?.p_lock_token;
        if (customConfig.releaseLockError) {
          throw customConfig.releaseLockError;
        }
        return { data: true, error: null };
      }
      if (fnName === "check_teacher_foreign_dependencies") {
        if (customConfig.fkAuditError) {
          return { data: null, error: customConfig.fkAuditError };
        }
        if (customConfig.fkDependenciesFound) {
          return { data: { found_dependencies: customConfig.fkDependenciesFound }, error: null };
        }
        return { data: { found_dependencies: [] }, error: null };
      }
      return { data: null, error: null };
    },
    from: (table) => {
      let state = {
        table,
        filters: {},
        selectedCols: "*",
        limitVal: 100,
        updates: null,
        inserts: null,
      };

      const chain = {
        select: (cols, opts) => {
          state.selectedCols = cols;
          state.selectOpts = opts;
          return chain;
        },
        eq: (col, val) => {
          state.filters[col] = val;
          return chain;
        },
        or: (expr) => {
          state.orExpr = expr;
          return chain;
        },
        like: (col, val) => {
          state.likeFilter = { col, val };
          return chain;
        },
        order: () => chain,
        limit: (l) => {
          state.limitVal = l;
          return chain;
        },
        insert: (record) => {
          state.inserts = record;
          const inserted = { id: record.id || `audit-${Date.now()}-${Math.random()}`, ...record };
          logsStore.push(inserted);
          return {
            select: () => ({
              single: async () => {
                if (customConfig.initAuditError && table === "admin_audit_logs") {
                  return { data: null, error: customConfig.initAuditError };
                }
                return { data: inserted, error: null };
              },
            }),
            single: async () => {
              if (customConfig.initAuditError && table === "admin_audit_logs") {
                return { data: null, error: customConfig.initAuditError };
              }
              return { data: inserted, error: null };
            },
          };
        },
        update: (record) => {
          state.updates = record;
          return {
            eq: (col, val) => {
              state.filters[col] = val;
              if (table === "admin_audit_logs" && customConfig.auditUpdateError) {
                return Promise.resolve({ error: customConfig.auditUpdateError });
              }
              if (table === "admin_audit_logs" && customConfig.nullifyAuditError && col === "target_teacher_id") {
                return Promise.resolve({ error: customConfig.nullifyAuditError });
              }
              const found = logsStore.find((l) => l[col] === val);
              if (found) {
                Object.assign(found, record);
              }
              return Promise.resolve({ error: null });
            },
          };
        },
        delete: () => {
          return {
            eq: (col, val) => {
              state.filters[col] = val;
              return {
                select: (cols) => {
                  if (table === "teachers" && customConfig.dbDeleteError) {
                    return Promise.resolve({ data: null, error: customConfig.dbDeleteError });
                  }
                  if (table === "teachers" && customConfig.dbDeleteZeroRows) {
                    return Promise.resolve({ data: [], error: null });
                  }
                  return Promise.resolve({ data: [{ id: val }], error: null });
                },
              };
            },
          };
        },
        single: async () => {
          return { data: { id: "log-id-default" }, error: null };
        },
        maybeSingle: async () => {
          if (table === "admin_users") {
            if (customConfig.adminQueryError) {
              return { data: null, error: customConfig.adminQueryError };
            }
            // Only caller adminId is an admin unless candidate is explicitly flagged
            if (state.filters.user_id === adminId) {
              if (customConfig.isCallerAdmin === false) {
                return { data: null, error: null };
              }
              return {
                data: {
                  id: "admin-rec-1",
                  user_id: adminId,
                  is_active: true,
                  role: customConfig.adminRole ?? "super_admin",
                  permissions: customConfig.adminPermissions ?? [],
                },
                error: null,
              };
            }
            if (customConfig.extraAdminUserIds && customConfig.extraAdminUserIds.includes(state.filters.user_id)) {
              return { data: { id: "admin-rec-extra", user_id: state.filters.user_id, is_active: true }, error: null };
            }
            return { data: null, error: null };
          }
          if (table === "teachers") {
            if (customConfig.teacherQueryError) {
              return { data: null, error: customConfig.teacherQueryError };
            }
            if (state.selectedCols && state.selectedCols.includes("user_id") && customConfig.teacherUserIdMissing42703) {
              return { data: null, error: { code: "42703", message: 'column "user_id" does not exist' } };
            }
            if (customConfig.teacherRecord === null) {
              return { data: null, error: null };
            }
            return {
              data: customConfig.teacherRecord || {
                id: state.filters.id || "teacher-123",
                full_name: "مدرس تجريبي معتمد",
                email: "teacher@test.com",
                account_status: "pending",
                subscription_status: null,
                subscription_start_date: null,
                user_id: "teacher-auth-uuid",
              },
              error: null,
            };
          }
          return { data: null, error: null };
        },
      };

      // Custom handler for related tables head count check
      if (customConfig.relatedTablesCount) {
        if (customConfig.relatedTablesCount[table]) {
          const cfg = customConfig.relatedTablesCount[table];
          chain.select = (cols, opts) => ({
            eq: () => Promise.resolve(cfg),
          });
        }
      }

      return chain;
    },
  };

  return { mockCaller, mockAdmin };
}

// Helpers
function createValidRequest(body = { teacher_id: "teacher-123" }, headers = {}) {
  return new Request("https://localhost/admin-delete-teacher", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer valid-token-123",
      ...headers,
    },
    body: JSON.stringify(body),
  });
}

// ---------------------------------------------------------------------------
// TEST 1: OPTIONS preflight
// ---------------------------------------------------------------------------
test("1. Real Function: OPTIONS preflight returns HTTP 200 with CORS headers", async () => {
  const req = new Request("https://localhost/admin-delete-teacher", { method: "OPTIONS" });
  const res = await handleTeacherDeletion(req);
  assert.equal(res.status, 200);
  assert.equal(res.headers.get("Access-Control-Allow-Origin"), "*");
  assert.equal(await res.text(), "ok");
});

// ---------------------------------------------------------------------------
// TEST 2: Disallows non-POST HTTP methods
// ---------------------------------------------------------------------------
test("2. Real Function: Disallows non-POST HTTP methods (GET, PUT, DELETE)", async () => {
  for (const method of ["GET", "PUT", "DELETE"]) {
    const req = new Request("https://localhost/admin-delete-teacher", { method });
    const res = await handleTeacherDeletion(req);
    assert.equal(res.status, 405);
    const body = await res.json();
    assert.equal(body.success, false);
    assert.match(body.error, /طريقة الطلب غير مدعومة/);
  }
});

// ---------------------------------------------------------------------------
// TEST 3: Missing Authorization Header
// ---------------------------------------------------------------------------
test("3. Real Function: Missing Authorization header returns HTTP 401", async () => {
  const req = new Request("https://localhost/admin-delete-teacher", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ teacher_id: "teacher-123" }),
  });
  const res = await handleTeacherDeletion(req);
  assert.equal(res.status, 401);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /غير مصرح: يرجى تسجيل الدخول/);
});

// ---------------------------------------------------------------------------
// TEST 4: Invalid/Expired Caller Session
// ---------------------------------------------------------------------------
test("4. Real Function: Caller session invalid returns HTTP 401", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    callerAuthError: { message: "JWT expired" },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 401);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /جلسة المستخدم غير صالحة/);
});

// ---------------------------------------------------------------------------
// TEST 5: Caller Not Active Admin in admin_users
// ---------------------------------------------------------------------------
test("5. Real Function: Caller not active admin in admin_users returns HTTP 403", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({ isCallerAdmin: false });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 403);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /غير مصرح: هذا الحساب لا يملك صلاحيات المشرف النشط/);
});

// ---------------------------------------------------------------------------
// TEST 5b: Active admin without teachers_delete permission is forbidden
// ---------------------------------------------------------------------------
test("5b. Real Function: Active non-super admin without teachers_delete permission returns HTTP 403", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    adminRole: "operations_admin",
    adminPermissions: ["teachers_read", "dashboard_view"],
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 403);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /teachers_delete/);
  assert.equal(mockAdmin._getAcquiredLockToken(), null, "A forbidden caller must not acquire the deletion lock");
});

// ---------------------------------------------------------------------------
// TEST 5c: Explicit teachers_delete permission grants deletion entry
// ---------------------------------------------------------------------------
test("5c. Real Function: Explicit teachers_delete permission passes the authorization gate", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    adminRole: "operations_admin",
    adminPermissions: ["teachers_delete"],
    teacherRecord: null,
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  // The function proceeds beyond the permission gate and reports the missing teacher.
  assert.equal(res.status, 404);
});

// ---------------------------------------------------------------------------
// TEST 6: Input Payload Validation (Invalid JSON, Missing teacher_id, Malformed format)
// ---------------------------------------------------------------------------
test("6. Real Function: Input payload validation (invalid JSON, missing ID, invalid format)", async () => {
  const { mockCaller, mockAdmin } = buildMockClients();

  // Invalid JSON
  const invalidJsonReq = new Request("https://localhost/admin-delete-teacher", {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: "Bearer tok" },
    body: "invalid-json-body{",
  });
  const res1 = await handleTeacherDeletion(invalidJsonReq, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res1.status, 400);
  assert.match((await res1.json()).error, /صيغة البيانات غير صحيحة/);

  // Missing teacher_id
  const missingIdReq = createValidRequest({});
  const res2 = await handleTeacherDeletion(missingIdReq, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res2.status, 400);
  assert.match((await res2.json()).error, /معرّف المدرس \(teacher_id\) مطلوب/);

  // Malicious/Invalid Format ID
  const maliciousReq = createValidRequest({ teacher_id: "teacher; DROP TABLE teachers;--" });
  const res3 = await handleTeacherDeletion(maliciousReq, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res3.status, 400);
  assert.match((await res3.json()).error, /صيغة معرّف المدرس \(teacher_id\) غير صالحة/);
});

// ---------------------------------------------------------------------------
// TEST 7: Lock RPC Failure: Missing RPC Function in Database (Pre-migration)
// ---------------------------------------------------------------------------
test("7. Real Function: Lock RPC missing (42883) returns HTTP 503", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    lockRpcError: { code: "42883", message: "function acquire_teacher_deletion_lock does not exist" },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 503);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /آلية القفل الذري الخادمي غير مفعلة في قاعدة البيانات/);
});

// ---------------------------------------------------------------------------
// TEST 8: Lock RPC Failure: Concurrent Deletion Race Conflict
// ---------------------------------------------------------------------------
test("8. Real Function: Concurrent deletion lock conflict returns HTTP 409", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({ lockAlreadyAcquired: true });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 409);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /هناك عملية حذف جارية بالفعل على هذا المدرس/);
});

// ---------------------------------------------------------------------------
// TEST 9: Teacher Record Query Failure (Database Error)
// ---------------------------------------------------------------------------
test("9a. Real Function: Teacher query database error returns HTTP 500 with details", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherQueryError: { code: "08006", message: "connection failure" },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /تعذر قراءة سجل المدرس من قاعدة البيانات/);
});

test("9b. Real Function: Teacher query permission/RLS error (42501) returns HTTP 403", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherQueryError: { code: "42501", message: "permission denied for table teachers" },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 403);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /تعذر الوصول إلى سجل المدرس بسبب قيود الصلاحيات في النظام/);
});

test("9c. Real Function: Teacher query invalid syntax for UUID (22P02) returns HTTP 400", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherQueryError: { code: "22P02", message: 'invalid input syntax for type uuid: "not-a-valid-uuid"' },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 400);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /صيغة معرّف المدرس غير صالحة/);
});

// ---------------------------------------------------------------------------
// TEST 10: Teacher Query Dynamic Fallback when user_id column does not exist (42703)
// ---------------------------------------------------------------------------
test("10. Real Function: Teacher query safely falls back to select(*) when a column is absent (42703)", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherUserIdMissing42703: true,
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  // Proceeds past step 5 without failing with 42703
  assert.notEqual(res.status, 500);
  assert.notEqual(res.status, 403);
});

// ---------------------------------------------------------------------------
// TEST 11: Teacher Record Not Found (HTTP 404)
// ---------------------------------------------------------------------------
test("11. Real Function: Teacher not found returns HTTP 404", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({ teacherRecord: null });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 404);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /المدرس غير موجود في سجلات النظام/);
});

// ---------------------------------------------------------------------------
// TEST 12: Account Status Policy Enforcement (Active/Forbidden Subscriptions)
// ---------------------------------------------------------------------------
test("12. Real Function: Rejects non-pending/non-rejected account status and active subscription with HTTP 400", async () => {
  // Case A: Active account
  const { mockCaller: c1, mockAdmin: a1 } = buildMockClients({
    teacherRecord: { id: "t-1", full_name: "مدرس نشط", account_status: "active", subscription_status: null },
  });
  const res1 = await handleTeacherDeletion(createValidRequest({ teacher_id: "t-1" }), { supabaseCaller: c1, supabaseAdmin: a1 });
  assert.equal(res1.status, 400);
  assert.match((await res1.json()).error, /غير مؤهلة للحذف المباشر/);

  // Case B: Pending account but with active subscription
  const { mockCaller: c2, mockAdmin: a2 } = buildMockClients({
    teacherRecord: { id: "t-2", full_name: "مدرس مدفوع", account_status: "pending", subscription_status: "paid" },
  });
  const res2 = await handleTeacherDeletion(createValidRequest({ teacher_id: "t-2" }), { supabaseCaller: c2, supabaseAdmin: a2 });
  assert.equal(res2.status, 400);
  assert.match((await res2.json()).error, /لوجود فترة اشتراك مسجلة له في النظام/);

  // Case C: Rejected account with active subscription is rejected
  const { mockCaller: c3, mockAdmin: a3 } = buildMockClients({
    teacherRecord: { id: "t-3", full_name: "مدرس مرفوض مدفوع", account_status: "rejected", subscription_status: "active" },
  });
  const res3 = await handleTeacherDeletion(createValidRequest({ teacher_id: "t-3" }), { supabaseCaller: c3, supabaseAdmin: a3 });
  assert.equal(res3.status, 400);
  assert.match((await res3.json()).error, /لوجود فترة اشتراك مسجلة له في النظام/);
});

// ---------------------------------------------------------------------------
// TEST 12b: Allows Deleting Rejected Teacher Account
// ---------------------------------------------------------------------------
test("12b. Real Function: Allows deleting rejected teacher account without active subscription", async () => {
  // Case A: English status "rejected"
  const { mockCaller: c1, mockAdmin: a1 } = buildMockClients({
    authEmail: "rejected_teacher@test.com",
    teacherRecord: {
      id: "t-rej-1",
      full_name: "مدرس مرفوض تجريبي",
      email: "rejected_teacher@test.com",
      account_status: "rejected",
      subscription_status: null,
      user_id: "auth-rej-uuid-1",
    },
  });
  const res1 = await handleTeacherDeletion(createValidRequest({ teacher_id: "t-rej-1" }), { supabaseCaller: c1, supabaseAdmin: a1 });
  assert.equal(res1.status, 200);
  const body1 = await res1.json();
  assert.equal(body1.success, true);
  assert.equal(body1.deleted_teacher_id, "t-rej-1");

  // Case B: Arabic status "مرفوض"
  const { mockCaller: c2, mockAdmin: a2 } = buildMockClients({
    authEmail: "rejected_ar@test.com",
    teacherRecord: {
      id: "t-rej-2",
      full_name: "مدرس مرفوض عربي",
      email: "rejected_ar@test.com",
      account_status: "مرفوض",
      subscription_status: null,
      user_id: "auth-rej-uuid-2",
    },
  });
  const res2 = await handleTeacherDeletion(createValidRequest({ teacher_id: "t-rej-2" }), { supabaseCaller: c2, supabaseAdmin: a2 });
  assert.equal(res2.status, 200);
  const body2 = await res2.json();
  assert.equal(body2.success, true);
  assert.equal(body2.deleted_teacher_id, "t-rej-2");
});

// ---------------------------------------------------------------------------
// TEST 13: PostgreSQL Catalog Foreign Dependencies Found
// ---------------------------------------------------------------------------
test("13. Real Function: Dynamic FK audit detects existing dependencies and rejects with HTTP 400", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    fkDependenciesFound: [{ table: "student_grades", count: 12 }],
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 400);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /لا يمكن حذف هذا المدرس لوجود بيانات مرتبطة به تم اكتشافها في مخطط قاعدة البيانات: student_grades \(12\)/);
});

// ---------------------------------------------------------------------------
// TEST 14: Core Educational Table Missing Relation (students) returns HTTP 500
// ---------------------------------------------------------------------------
test("14. Real Function: Missing core students table relation halts with HTTP 500", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    relatedTablesCount: {
      students: { data: null, error: { code: "42P01", message: 'relation "students" does not exist' } },
    },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /تعذر إكمال فحص الأمان لغياب جدول تعليمي أساسي من المخطط: "الطلاب" \(students\)/);
});

// ---------------------------------------------------------------------------
// TEST 15: Auxiliary Table Missing Relation (groups) is Safely Skipped
// ---------------------------------------------------------------------------
test("15. Real Function: Auxiliary table missing relation (42P01) or column (42703) is gracefully skipped", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    relatedTablesCount: {
      students: { count: 0, error: null },
      groups: { data: null, error: { code: "42P01", message: 'relation "groups" does not exist' } },
      attendance: { data: null, error: { code: "42703", message: 'column "teacher_id" does not exist' } },
    },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  // Does NOT halt with 500 on auxiliary table missing!
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.success, true);
});

// ---------------------------------------------------------------------------
// TEST 16: Auth Identity Cross-Verification: Unverified Auth User is Blocked
// ---------------------------------------------------------------------------
test("16. Real Function: Mismatched Auth email/role blocks deletion with HTTP 400", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherRecord: {
      id: "teacher-123",
      full_name: "مدرس غير مطابق",
      email: "teacher_real@test.com",
      account_status: "pending",
      user_id: "candidate-auth-id",
    },
    authEmail: "different_person@test.com",
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 400);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /تعذر التحقق من ارتباط حساب المدرس بمعرّف مستخدم موثوق في نظام المصادقة/);
});

// ---------------------------------------------------------------------------
// TEST 17: Admin User ID Protection: Candidate Auth ID Belongs to an Admin
// ---------------------------------------------------------------------------
test("17. Real Function: Candidate ID belonging to an Admin user is strictly blocked (HTTP 403)", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherRecord: {
      id: "teacher-123",
      full_name: "مدرس مزعوم",
      email: "admin@madar.com",
      account_status: "pending",
      user_id: "admin-uuid-001",
    },
  });
  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 403);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /يخص حساب مسؤول في النظام \(Admin User\)! تم حظر الحذف فوراً/);
});

// ---------------------------------------------------------------------------
// TEST 18: Step 10: Audit Log Initiation Failure halts before any deletion
// ---------------------------------------------------------------------------
test("18. Real Function: Audit log initiation failure stops before deleting Auth user (HTTP 500)", async () => {
  let authDeleteCalled = false;
  const { mockCaller, mockAdmin } = buildMockClients({
    initAuditError: { message: "disk quota exceeded on audit table" },
  });
  mockAdmin.auth.admin.deleteUser = async () => {
    authDeleteCalled = true;
    return { error: null };
  };

  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /فشل تسجيل بدء عملية الحذف في سجلات التدقيق الإدارية/);
  assert.equal(authDeleteCalled, false, "Auth user MUST NOT be deleted if audit initiation fails!");
});

// ---------------------------------------------------------------------------
// TEST 19: Step 11: Auth User Deletion Failure (HTTP 500)
// ---------------------------------------------------------------------------
test("19. Real Function: Auth deletion failure records FAILED in audit and returns HTTP 500", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    authDeleteError: { message: "User not found in auth.users" },
  });

  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /فشل حذف حساب المستخدم من نظام المصادقة \(Auth\)/);

  // Verify audit log status was updated to FAILED
  const updatedLog = mockAdmin._logsStore[0];
  assert.equal(updatedLog.details.result_status, "FAILED");
});

// ---------------------------------------------------------------------------
// TEST 20: Step 12: Audit Nullification Failure After Auth Deletion
// ---------------------------------------------------------------------------
test("20. Real Function: Audit nullification failure after Auth deletion records PARTIAL_FAILURE with operation_id", async () => {
  const teacherUuid = "a1b2c3d4-e5f6-7890-abcd-ef1234567890";
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherRecord: {
      id: teacherUuid,
      full_name: "مدرس اختبار",
      email: "teacher@test.com",
      account_status: "pending",
      user_id: "auth-uuid-test",
    },
    nullifyAuditError: { message: "deadlock detected" },
  });

  const req = createValidRequest({ teacher_id: teacherUuid });
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.equal(body.partial_success, true);
  assert.ok(body.operation_id);
  assert.match(body.error, /تم حذف حساب المصادقة من Auth بنجاح، ولكن تعذر فك ارتباط سجلات التدقيق السابقة/);

  // Verify audit log updated to PARTIAL_FAILURE
  const log = mockAdmin._logsStore[0];
  assert.equal(log.details.result_status, "PARTIAL_FAILURE");
  const details = log.details;
  assert.equal(details.stage, "AUDIT_NULLIFY_FAILED");
  assert.equal(details.auth_deleted, true);
});

// ---------------------------------------------------------------------------
// TEST 21: Step 13: DB Deletion Failure in public.teachers
// ---------------------------------------------------------------------------
test("21. Real Function: DB deletion failure in public.teachers records PARTIAL_FAILURE with operation_id", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    dbDeleteError: { message: "foreign key constraint violation on custom_table" },
  });

  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.equal(body.partial_success, true);
  assert.ok(body.operation_id);
  assert.match(body.error, /تم حذف حساب المصادقة من Auth بنجاح، ولكن فشل حذف سجل المدرس من جدول teachers/);

  const log = mockAdmin._logsStore[0];
  assert.equal(log.details.result_status, "PARTIAL_FAILURE");
  const details = log.details;
  assert.equal(details.stage, "DB_DELETION_FAILED");
  assert.equal(details.auth_deleted, true);
});

// ---------------------------------------------------------------------------
// TEST 22: Step 14: Final Audit Update Failure Fallback
// ---------------------------------------------------------------------------
test("22. Real Function: Final audit update failure creates fallback audit record and returns operation_id", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    auditUpdateError: { message: "timeout updating audit row" },
  });

  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.equal(body.partial_success, true);
  assert.ok(body.operation_id);
  assert.match(body.error, /تم حذف حساب المدرس وسجله بنجاح، ولكن تعذر تحديث سجل التدقيق الأساسي/);

  // Check fallback record was created
  const fallbackLog = mockAdmin._logsStore.find((l) => {
    try {
      const d = l.details || {};
      return d.stage === "COMPLETED_FALLBACK";
    } catch {
      return false;
    }
  });
  assert.ok(fallbackLog, "Fallback audit record must be created when primary update fails");
  assert.equal(fallbackLog.details.result_status, "SUCCESS");
});

// ---------------------------------------------------------------------------
// TEST 23: Retry Path: Past Partial Failure with Verified authUserId
// ---------------------------------------------------------------------------
test("23. Real Function: Retry after partial failure safely recognizes already-deleted Auth user and completes DB deletion", async () => {
  const teacherId = "teacher-123";
  const verifiedAuthId = "teacher-auth-uuid";
  const pastOpId = "past-op-uuid-111";

  // Simulate existing past audit log with PARTIAL_FAILURE
  const existingAuditLog = {
    id: "past-audit-1",
    action: "DELETE_TEACHER_INITIATED",
    details: {
      operation_id: pastOpId,
      teacher_id: teacherId,
      auth_user_id: verifiedAuthId,
      stage: "DB_DELETION_FAILED",
      auth_deleted: true,
      result_status: "PARTIAL_FAILURE"
    },
    created_at: new Date(Date.now() - 3600000).toISOString(),
  };

  let authDeleteCalled = false;
  const { mockCaller, mockAdmin } = buildMockClients({
    existingLogs: [existingAuditLog],
    teacherRecord: {
      id: teacherId,
      full_name: "مدرس تجريبي لإعادة المحاولة",
      email: "teacher@test.com",
      account_status: "pending",
      user_id: verifiedAuthId, // Matches past auth_user_id!
    },
  });

  mockAdmin.auth.admin.deleteUser = async () => {
    authDeleteCalled = true;
    return { error: null };
  };

  const req = createValidRequest({ teacher_id: teacherId });
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.success, true);
  assert.equal(body.deleted_teacher_id, teacherId);

  // On retry where Auth was already deleted, it doesn't blindly fail if Auth user is already gone
  assert.equal(body.auth_deleted, true);
});

// ---------------------------------------------------------------------------
// TEST 24: Retry Path: Mismatched past partial failure does NOT bypass and blocks deletion
// ---------------------------------------------------------------------------
test("24. Real Function: Retry with mismatched past Auth user ID is invalidated and blocks deletion", async () => {
  const teacherId = "teacher-123";
  const pastOpId = "past-op-uuid-222";

  // Audit log points to another user "attacker-or-wrong-user"
  const mismatchedAuditLog = {
    id: "past-audit-2",
    action: "DELETE_TEACHER_INITIATED",
    details: {
      operation_id: pastOpId,
      teacher_id: teacherId,
      auth_user_id: "unrelated-user-999", // MISMATCH!
      stage: "DB_DELETION_FAILED",
      auth_deleted: true,
      result_status: "PARTIAL_FAILURE"
    },
    created_at: new Date(Date.now() - 3600000).toISOString(),
  };

  const { mockCaller, mockAdmin } = buildMockClients({
    existingLogs: [mismatchedAuditLog],
    teacherRecord: {
      id: teacherId,
      full_name: "مدرس",
      email: "teacher@test.com",
      account_status: "pending",
      user_id: "real-teacher-auth-uuid",
    },
    // Ensure candidate email also does not match so neither past op nor candidate matches
    authEmail: "wrong_email@test.com",
  });

  const req = createValidRequest({ teacher_id: teacherId });
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 400);
  const body = await res.json();
  assert.equal(body.success, false);
  assert.match(body.error, /تعذر التحقق من ارتباط حساب المدرس بمعرّف مستخدم موثوق في نظام المصادقة/);
});

// ---------------------------------------------------------------------------
// TEST 25: Atomic Lock Release Guarantee in Finally Block
// ---------------------------------------------------------------------------
test("25. Real Function: Atomic lock release is always called in finally block even on error", async () => {
  const { mockCaller, mockAdmin } = buildMockClients({
    dbDeleteError: { message: "critical database crash" },
  });

  const req = createValidRequest();
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 500);

  // Verify that release lock RPC was called with the exact operation token
  assert.ok(mockAdmin._getAcquiredLockToken(), "Lock must have been acquired");
  assert.equal(
    mockAdmin._getReleasedLockToken(),
    mockAdmin._getAcquiredLockToken(),
    "Lock release must be called with the exact matching operation token"
  );
});

// ---------------------------------------------------------------------------
// TEST 26: Full End-to-End Successful Deletion
// ---------------------------------------------------------------------------
test("26. Real Function: Successful end-to-end deletion returns HTTP 200 with operation_id", async () => {
  const teacherId = "teacher-success-999";
  const { mockCaller, mockAdmin } = buildMockClients({
    teacherRecord: {
      id: teacherId,
      full_name: "مدرس معلق جاهز للحذف",
      email: "teacher@test.com",
      account_status: "pending",
      subscription_status: null,
      user_id: "teacher-auth-uuid",
    },
  });

  const req = createValidRequest({ teacher_id: teacherId });
  const res = await handleTeacherDeletion(req, { supabaseCaller: mockCaller, supabaseAdmin: mockAdmin });
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.success, true);
  assert.equal(body.deleted_teacher_id, teacherId);
  assert.equal(body.auth_deleted, true);
  assert.ok(body.operation_id);

  // Check audit log completed
  const log = mockAdmin._logsStore[0];
  assert.equal(log.action, "DELETE_TEACHER");
  assert.equal(log.details.result_status, "SUCCESS");
});
