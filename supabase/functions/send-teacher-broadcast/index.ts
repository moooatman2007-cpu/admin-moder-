import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, idempotency-key",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const MAX_ATTEMPTS = 5;
const CLAIM_BATCH_SIZE = 250;
const MAX_CLAIM_BATCHES = 4;
const RECIPIENT_CONCURRENCY = 12;

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}
interface PushRow {
  id: string;
  recipient_user_id: string;
  broadcast_id: string;
  title: string;
  body: string;
  data: Record<string, unknown> | null;
  attempt_count: number;
}

function response(status: number, payload: Record<string, unknown>): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function base64UrlEncode(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const clean = pem.replace(/\\n/g, "\n")
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes.buffer;
}

async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, "0")).join("");
}

async function getFirebaseAccessToken(sa: ServiceAccount): Promise<string> {
  if (!sa.project_id || !sa.client_email || !sa.private_key) {
    throw new Error("Firebase service account is incomplete");
  }
  const now = Math.floor(Date.now() / 1000);
  const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64UrlEncode(JSON.stringify({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    exp: now + 3600,
    iat: now,
  }));
  const input = `${header}.${claim}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(input),
  );
  const assertion = `${input}.${base64UrlEncode(new Uint8Array(signature))}`;
  const tokenResponse = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!tokenResponse.ok) {
    throw new Error(`Firebase OAuth token exchange failed (${tokenResponse.status})`);
  }
  const tokenPayload = await tokenResponse.json();
  if (typeof tokenPayload.access_token !== "string" || !tokenPayload.access_token) {
    throw new Error("Firebase OAuth response did not contain an access token");
  }
  return tokenPayload.access_token;
}

function fcmData(row: PushRow): Record<string, string> {
  const result: Record<string, string> = {};
  for (const [key, value] of Object.entries(row.data ?? {})) {
    if (value === null || value === undefined) continue;
    result[key] = typeof value === "string" ? value : JSON.stringify(value);
  }
  result.type = "admin_broadcast";
  result.broadcast_id = row.broadcast_id;
  result.title = row.title;
  result.body = row.body;
  return result;
}

async function updateClaimedRow(admin: any, row: PushRow, claimToken: string, values: Record<string, unknown>) {
  const { error } = await admin.from("push_notifications")
    .update(values).eq("id", row.id).eq("lease_token", claimToken);
  if (error) throw new Error(`Unable to update notification state: ${error.message}`);
}

async function sendDevice(
  admin: any,
  row: PushRow,
  token: string,
  hash: string,
  accessToken: string,
  endpoint: string,
): Promise<"accepted" | "failed" | "invalid_token" | "already_accepted"> {
  const { data: existing, error: existingError } = await admin
    .from("push_notification_deliveries")
    .select("status,attempt_count")
    .eq("push_notification_id", row.id)
    .eq("device_token_hash", hash)
    .maybeSingle();
  if (existingError) throw new Error(`Unable to read delivery ledger: ${existingError.message}`);
  if (existing?.status === "accepted") return "already_accepted";

  if (!existing) {
    const { error } = await admin.from("push_notification_deliveries").insert({
      push_notification_id: row.id,
      recipient_user_id: row.recipient_user_id,
      device_token_hash: hash,
      status: "pending",
    });
    if (error && error.code !== "23505") throw new Error(`Unable to insert delivery ledger: ${error.message}`);
  }

  const { error: startError } = await admin.from("push_notification_deliveries")
    .update({
      status: "sending",
      attempt_count: Number(existing?.attempt_count ?? 0) + 1,
      attempted_at: new Date().toISOString(),
      updated_at: new Date().toISOString(),
      error_code: null,
      error_message: null,
    })
    .eq("push_notification_id", row.id)
    .eq("device_token_hash", hash)
    .neq("status", "accepted");
  if (startError) throw new Error(`Unable to start delivery attempt: ${startError.message}`);

  const fcmResponse = await fetch(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${accessToken}` },
    body: JSON.stringify({
      message: {
        token,
        data: fcmData(row),
        android: {
          priority: "HIGH",
          ttl: "86400s",
          notification: {
            title: row.title,
            body: row.body,
            channel_id: "midar_admin_broadcasts_v1",
            visibility: "PRIVATE",
          },
        },
      },
    }),
  });

  const raw = await fcmResponse.text();
  let result: Record<string, unknown> = {};
  try { result = raw ? JSON.parse(raw) : {}; } catch { result = {}; }

  if (fcmResponse.ok) {
    const providerId = typeof result.name === "string" ? result.name : null;
    const { error } = await admin.from("push_notification_deliveries")
      .update({
        status: "accepted",
        provider_message_id: providerId,
        accepted_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
        error_code: null,
        error_message: null,
      })
      .eq("push_notification_id", row.id)
      .eq("device_token_hash", hash);
    if (error) throw new Error(`FCM accepted the message but ledger update failed: ${error.message}`);
    return "accepted";
  }

  const fcmError = result.error && typeof result.error === "object"
    ? result.error as Record<string, unknown> : {};
  const errorCode = String(fcmError.status ?? fcmResponse.status);
  const errorMessage = String(fcmError.message ?? `FCM HTTP ${fcmResponse.status}`).slice(0, 1000);
  const invalidToken = errorCode === "UNREGISTERED";

  const { error: ledgerError } = await admin.from("push_notification_deliveries")
    .update({
      status: invalidToken ? "invalid_token" : "failed",
      error_code: errorCode,
      error_message: errorMessage,
      updated_at: new Date().toISOString(),
    })
    .eq("push_notification_id", row.id)
    .eq("device_token_hash", hash);
  if (ledgerError) throw new Error(`Unable to persist FCM failure: ${ledgerError.message}`);

  if (invalidToken) {
    const { error } = await admin.from("push_notification_tokens")
      .update({ is_active: false, updated_at: new Date().toISOString() })
      .eq("device_token", token);
    if (error) console.error("Unable to deactivate an unregistered token:", error.message);
  }
  return invalidToken ? "invalid_token" : "failed";
}

async function processRecipient(admin: any, row: PushRow, claimToken: string, accessToken: string, endpoint: string) {
  const { data: tokenRows, error: tokenError } = await admin.from("push_notification_tokens")
    .select("device_token").eq("user_id", row.recipient_user_id).eq("is_active", true);

  if (tokenError) {
    const terminal = row.attempt_count >= MAX_ATTEMPTS;
    await updateClaimedRow(admin, row, claimToken, {
      status: terminal ? "failed" : "pending",
      next_attempt_at: new Date(Date.now() + 30_000).toISOString(),
      last_error: tokenError.message.slice(0, 1000),
      error_message: tokenError.message.slice(0, 1000),
      lease_token: null,
      lease_expires_at: null,
    });
    return;
  }

  const tokens: string[] = (tokenRows ?? []).map((item: { device_token: string }) => item.device_token);
  if (tokens.length === 0) {
    await updateClaimedRow(admin, row, claimToken, {
      status: "no_token",
      last_error: "NO_ACTIVE_DEVICE_TOKEN",
      error_message: "No active FCM device token is registered for this recipient.",
      lease_token: null,
      lease_expires_at: null,
    });
    return;
  }

  const hashed = await Promise.all(tokens.map(async (token) => ({ token, hash: await sha256Hex(token) })));
  const { error: ledgerInitError } = await admin.from("push_notification_deliveries").upsert(
    hashed.map((item) => ({
      push_notification_id: row.id,
      recipient_user_id: row.recipient_user_id,
      device_token_hash: item.hash,
      status: "pending",
    })),
    { onConflict: "push_notification_id,device_token_hash", ignoreDuplicates: true },
  );
  if (ledgerInitError) throw new Error(`Unable to initialize device ledger: ${ledgerInitError.message}`);

  const states = await Promise.all(hashed.map((item) =>
    sendDevice(admin, row, item.token, item.hash, accessToken, endpoint)
  ));
  const accepted = states.filter((state) => state === "accepted" || state === "already_accepted").length;
  const allAccepted = accepted === hashed.length;
  const attemptsExhausted = row.attempt_count >= MAX_ATTEMPTS;
  const terminalStatus = allAccepted ? "sent" : (attemptsExhausted ? (accepted > 0 ? "sent_partial" : "failed") : "pending");
  const errorText = allAccepted ? null : `${hashed.length - accepted} device(s) not accepted by FCM`;
  const retryDelay = Math.min(300_000, 15_000 * (2 ** Math.max(0, row.attempt_count - 1)));

  await updateClaimedRow(admin, row, claimToken, {
    status: terminalStatus,
    sent_at: allAccepted ? new Date().toISOString() : null,
    delivered_at: allAccepted ? new Date().toISOString() : null,
    last_error: errorText,
    error_message: errorText,
    next_attempt_at: new Date(Date.now() + retryDelay).toISOString(),
    lease_token: null,
    lease_expires_at: null,
  });
}

async function countStatus(admin: any, broadcastId: string, statuses: string[]): Promise<number> {
  const { count, error } = await admin.from("push_notifications")
    .select("id", { count: "exact", head: true })
    .eq("broadcast_id", broadcastId)
    .in("status", statuses);
  if (error) throw new Error(`Unable to count broadcast status: ${error.message}`);
  return count ?? 0;
}

async function summarizeBroadcast(admin: any, broadcastId: string, expected: number) {
  const [sent, failed, noToken, queued] = await Promise.all([
    countStatus(admin, broadcastId, ["sent", "sent_partial"]),
    countStatus(admin, broadcastId, ["failed"]),
    countStatus(admin, broadcastId, ["no_token"]),
    countStatus(admin, broadcastId, ["pending", "sending"]),
  ]);
  const status = queued > 0 ? "queued" : (sent === expected ? "completed" : "completed_with_errors");
  const { error } = await admin.from("teacher_broadcast_notifications").update({
    sent_count: sent,
    failed_count: failed,
    no_token_count: noToken,
    queued_count: queued,
    status,
    finished_at: queued === 0 ? new Date().toISOString() : null,
  }).eq("id", broadcastId);
  if (error) throw new Error(`Unable to update broadcast summary: ${error.message}`);
  return {
    success: true,
    status,
    broadcast_id: broadcastId,
    expected_recipients: expected,
    sent_count: sent,
    failed_count: failed,
    no_token_count: noToken,
    queued_count: queued,
  };
}

async function drainAdminBroadcastQueue(admin: any): Promise<Response> {
  const saRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON") ?? "";
  if (!saRaw) {
    return response(503, { success: false, error: "FIREBASE_SERVICE_ACCOUNT_JSON is not configured; the queue was left untouched." });
  }

  let serviceAccount: ServiceAccount;
  let accessToken: string;
  try {
    serviceAccount = JSON.parse(saRaw) as ServiceAccount;
    accessToken = await getFirebaseAccessToken(serviceAccount);
  } catch (error) {
    console.error("Scheduled FCM worker configuration error:", error instanceof Error ? error.message : String(error));
    return response(503, { success: false, error: "FCM credentials are unavailable; the queue was left untouched." });
  }

  const endpoint = `https://fcm.googleapis.com/v1/projects/${serviceAccount.project_id}/messages:send`;
  let processed = 0;
  const touchedBroadcasts = new Set<string>();

  for (let batch = 0; batch < MAX_CLAIM_BATCHES; batch++) {
    const claimToken = crypto.randomUUID();
    const { data: claimed, error: claimError } = await admin.rpc("claim_admin_push_notifications", {
      p_claim_token: claimToken,
      p_limit: CLAIM_BATCH_SIZE,
    });
    if (claimError) {
      console.error("Scheduled admin broadcast claim failed:", claimError.message);
      return response(500, { success: false, error: "Unable to claim queued broadcasts." });
    }

    const rows = (claimed ?? []) as PushRow[];
    if (rows.length === 0) break;

    for (const row of rows) {
      if (row.broadcast_id) touchedBroadcasts.add(row.broadcast_id);
    }

    for (let offset = 0; offset < rows.length; offset += RECIPIENT_CONCURRENCY) {
      const chunk = rows.slice(offset, offset + RECIPIENT_CONCURRENCY);
      await Promise.all(chunk.map(async (row) => {
        try {
          await processRecipient(admin, row, claimToken, accessToken, endpoint);
        } catch (error) {
          const message = error instanceof Error ? error.message : String(error);
          console.error("Scheduled broadcast recipient failed:", row.id, message);
          try {
            await updateClaimedRow(admin, row, claimToken, {
              status: row.attempt_count >= MAX_ATTEMPTS ? "failed" : "pending",
              next_attempt_at: new Date(Date.now() + 30_000).toISOString(),
              last_error: message.slice(0, 1000),
              error_message: message.slice(0, 1000),
              lease_token: null,
              lease_expires_at: null,
            });
          } catch (persistError) {
            console.error("Scheduled worker could not release claim:", persistError);
          }
        }
      }));
    }
    processed += rows.length;
  }

  const summaries: Record<string, unknown>[] = [];
  for (const broadcastId of touchedBroadcasts) {
    const { data, error } = await admin.from("teacher_broadcast_notifications")
      .select("expected_recipients").eq("id", broadcastId).maybeSingle();
    if (error || !data) {
      console.error("Unable to load expected recipient count for broadcast:", broadcastId, error?.message);
      continue;
    }
    try {
      summaries.push(await summarizeBroadcast(admin, broadcastId, Number(data.expected_recipients ?? 0)));
    } catch (error) {
      console.error("Unable to refresh scheduled broadcast summary:", broadcastId,
        error instanceof Error ? error.message : String(error));
    }
  }

  return response(200, {
    success: true,
    worker: "admin_broadcast_delivery",
    processed_count: processed,
    broadcasts_updated: summaries.length,
    summaries,
  });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return response(405, { success: false, error: "Method not allowed" });

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!supabaseUrl || !anonKey || !serviceRoleKey) {
    return response(500, { success: false, error: "Missing server Supabase configuration" });
  }

  const admin: any = createClient(supabaseUrl, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  // pg_cron calls this endpoint with a Vault-backed worker secret. The secret is
  // verified in Postgres and is never copied into GitHub or Edge Function logs.
  const workerSecret = req.headers.get("x-worker-secret") ?? "";
  if (workerSecret) {
    const { data: workerAllowed, error: workerAuthError } = await admin.rpc(
      "verify_admin_broadcast_worker_secret",
      { p_secret: workerSecret },
    );
    if (workerAuthError || workerAllowed !== true) {
      return response(401, { success: false, error: "Invalid worker credential" });
    }
    return await drainAdminBroadcastQueue(admin);
  }

  const authHeader = req.headers.get("authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) return response(401, { success: false, error: "Missing bearer token" });

  let payload: Record<string, unknown>;
  try { payload = await req.json(); } catch { return response(400, { success: false, error: "Invalid JSON body" }); }

  const title = String(payload.title ?? "").trim();
  const body = String(payload.body ?? "").trim();
  const scope = String(payload.target_scope ?? "all").trim().toLowerCase();
  const filter = payload.target_filter && typeof payload.target_filter === "object"
    ? payload.target_filter as Record<string, string> : {};
  const requestKey = String(payload.request_key ?? req.headers.get("idempotency-key") ?? crypto.randomUUID()).trim().slice(0, 128);
  if (!title || !body || !requestKey) return response(400, { success: false, error: "Title, body and idempotency key are required" });
  if (!["all", "teacher", "plan", "status"].includes(scope)) return response(400, { success: false, error: "Unsupported broadcast scope" });

  const userClient = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: authHeader } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: authData, error: authError } = await userClient.auth.getUser();
  if (authError || !authData?.user) return response(401, { success: false, error: "Invalid admin session" });

  const { data: permitted, error: permissionError } = await userClient.rpc("has_admin_permission", {
    p_permission: "notifications_send",
  });
  if (permissionError || permitted !== true) {
    return response(403, { success: false, error: "Forbidden: notifications_send permission required" });
  }

  const { data: queued, error: queueError } = await userClient.rpc("send_teacher_broadcast_notification", {
    p_target_scope: scope,
    p_target_filter: filter,
    p_title: title,
    p_body: body,
    p_request_key: requestKey,
  });
  if (queueError) return response(400, { success: false, error: queueError.message });

  const queueResult = queued && typeof queued === "object" ? queued as Record<string, unknown> : {};
  const broadcastId = String(queueResult.broadcast_id ?? "");
  const expected = Number(queueResult.expected_recipients ?? 0);
  if (!broadcastId) return response(500, { success: false, error: "Queue RPC did not return a broadcast ID" });
  if (expected === 0) {
    return response(200, {
      success: true, status: "completed", broadcast_id: broadcastId,
      expected_recipients: 0, sent_count: 0, failed_count: 0, no_token_count: 0, queued_count: 0,
    });
  }

  const saRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON") ?? "";
  if (!saRaw) {
    return response(202, {
      success: true, status: "queued", broadcast_id: broadcastId,
      expected_recipients: expected, sent_count: 0, failed_count: 0, no_token_count: 0,
      queued_count: Number(queueResult.queued_count ?? expected),
      warning: "FIREBASE_SERVICE_ACCOUNT_JSON is not configured. Messages remain queued and have not been marked sent.",
    });
  }

  let serviceAccount: ServiceAccount;
  let fcmAccessToken: string;
  try {
    serviceAccount = JSON.parse(saRaw) as ServiceAccount;
    fcmAccessToken = await getFirebaseAccessToken(serviceAccount);
  } catch (error) {
    console.error("Firebase configuration error:", error instanceof Error ? error.message : String(error));
    return response(202, {
      success: true, status: "queued", broadcast_id: broadcastId,
      expected_recipients: expected, sent_count: 0, failed_count: 0, no_token_count: 0,
      queued_count: Number(queueResult.queued_count ?? expected),
      warning: "Firebase configuration is invalid. Messages remain queued and have not been marked sent.",
    });
  }

  const endpoint = `https://fcm.googleapis.com/v1/projects/${serviceAccount.project_id}/messages:send`;

  for (let batch = 0; batch < MAX_CLAIM_BATCHES; batch++) {
    const claimToken = crypto.randomUUID();
    const { data: claimed, error: claimError } = await admin.rpc("claim_admin_broadcast_notifications", {
      p_broadcast_id: broadcastId,
      p_claim_token: claimToken,
      p_limit: CLAIM_BATCH_SIZE,
    });
    if (claimError) {
      console.error("Broadcast claim failed:", claimError.message);
      break;
    }
    const rows = (claimed ?? []) as PushRow[];
    if (rows.length === 0) break;

    for (let offset = 0; offset < rows.length; offset += RECIPIENT_CONCURRENCY) {
      const batchRows = rows.slice(offset, offset + RECIPIENT_CONCURRENCY);
      await Promise.all(batchRows.map(async (row) => {
        try {
          await processRecipient(admin, row, claimToken, fcmAccessToken, endpoint);
        } catch (error) {
          const message = error instanceof Error ? error.message : String(error);
          console.error("Broadcast recipient processing failed:", row.id, message);
          try {
            await updateClaimedRow(admin, row, claimToken, {
              status: row.attempt_count >= MAX_ATTEMPTS ? "failed" : "pending",
              next_attempt_at: new Date(Date.now() + 30_000).toISOString(),
              last_error: message.slice(0, 1000),
              error_message: message.slice(0, 1000),
              lease_token: null,
              lease_expires_at: null,
            });
          } catch (persistError) {
            console.error("Unable to release notification lease:", persistError);
          }
        }
      }));
    }
  }

  try {
    const summary = await summarizeBroadcast(admin, broadcastId, expected);
    return response(summary.queued_count > 0 ? 202 : 200, summary);
  } catch (error) {
    console.error("Broadcast summary failed:", error instanceof Error ? error.message : String(error));
    return response(202, {
      success: true, status: "queued", broadcast_id: broadcastId,
      expected_recipients: expected,
      warning: "Delivery processing started, but final counts could not be refreshed. Review the delivery ledger.",
    });
  }
});
