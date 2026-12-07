import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

interface WebhookPayload {
  type?: "INSERT" | "UPDATE" | "DELETE" | string;
  table?: string;
  record?: Record<string, unknown>;
  old_record?: Record<string, unknown> | null;
  event_type?: string;
}

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}

function base64UrlEncode(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const clean = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes.buffer;
}

async function getFirebaseAccessToken(sa: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64UrlEncode(
    JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
      exp: now + 3600,
      iat: now,
    }),
  );
  const signingInput = `${header}.${claim}`;

  const cryptoKey = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    cryptoKey,
    new TextEncoder().encode(signingInput),
  );
  const jwt = `${signingInput}.${base64UrlEncode(new Uint8Array(signature))}`;

  const tokenResp = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }),
  });

  if (!tokenResp.ok) {
    throw new Error(`OAuth token exchange failed: ${tokenResp.status}`);
  }
  const tokenJson = await tokenResp.json();
  return tokenJson.access_token as string;
}

function buildNotificationSpec(payload: WebhookPayload): {
  eventKey: string;
  eventType: string;
  entityId: string;
  title: string;
  body: string;
  channelId: string;
  soundName: string;
  data: Record<string, string>;
} | null {
  const table = (payload.table ?? "").trim().toLowerCase();
  const record = payload.record ?? {};
  const oldRecord = payload.old_record ?? null;

  if (table === "teacher_subscription_requests") {
    if (payload.type && payload.type !== "INSERT") return null;
    const status = String(record["status"] ?? "pending").trim().toLowerCase();
    if (status !== "pending") return null;

    const requestId = String(record["id"] ?? "").trim();
    if (!requestId) return null;

    const amount = Number(record["amount"] ?? 0);
    const amountLabel = amount <= 0 ? "باقة مجانية" : `${amount} ج.م`;

    return {
      eventKey: `payment_req_${requestId}`,
      eventType: "new_payment_request",
      entityId: requestId,
      title: amount <= 0 ? "طلب اشتراك مجاني جديد" : "طلب دفع واشتراك جديد",
      body: `وصل طلب اشتراك جديد (${amountLabel}) بانتظار المراجعة.`,
      channelId: "midar_payment_requests_v1",
      soundName: "new_payment_request_alert",
      data: {
        type: "new_payment_request",
        target_route: "payments",
        request_id: requestId,
        event_id: `payment_req_${requestId}`,
        title: amount <= 0 ? "طلب اشتراك مجاني جديد" : "طلب دفع واشتراك جديد",
        body: `وصل طلب اشتراك جديد (${amountLabel}) بانتظار المراجعة.`,
      },
    };
  }

  if (table === "teachers") {
    const teacherId = String(record["id"] ?? "").trim();
    const fullName = String(record["full_name"] ?? "").trim();
    const accountStatus = String(record["account_status"] ?? "pending").trim().toLowerCase();
    if (!teacherId || !fullName) return null;
    if (["rejected", "suspended", "مرفوض", "موقوف"].includes(accountStatus)) return null;

    const prevName = oldRecord ? String(oldRecord["full_name"] ?? "").trim() : "";
    if (payload.type === "UPDATE" && prevName !== "") {
      return null;
    }

    return {
      eventKey: `teacher_reg_${teacherId}`,
      eventType: "new_teacher",
      entityId: teacherId,
      title: "طلب تأكيد مدرس جديد",
      body: `قام المدرس ${fullName} بتسجيل حسابه وبانتظار المراجعة.`,
      channelId: "midar_new_teachers_v1",
      soundName: "new_teacher_alert",
      data: {
        type: "new_teacher",
        target_route: "teachers",
        teacher_id: teacherId,
        event_id: `teacher_reg_${teacherId}`,
        title: "طلب تأكيد مدرس جديد",
        body: `قام المدرس ${fullName} بتسجيل حسابه وبانتظار المراجعة.`,
      },
    };
  }

  return null;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method not allowed" }), { status: 405 });
  }

  const webhookSecret = Deno.env.get("ADMIN_PUSH_WEBHOOK_SECRET") ?? "";
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const saRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON") ?? "";

  const incomingSecret = req.headers.get("x-webhook-secret") ?? "";
  const authHeader = req.headers.get("authorization") ?? "";
  const isAuthorized =
    (webhookSecret !== "" && incomingSecret === webhookSecret) ||
    (serviceRoleKey !== "" && authHeader === `Bearer ${serviceRoleKey}`);

  if (!isAuthorized) {
    return new Response(JSON.stringify({ error: "Unauthorized" }), { status: 401 });
  }

  if (!supabaseUrl || !serviceRoleKey || !saRaw) {
    return new Response(JSON.stringify({ error: "Missing required secrets" }), { status: 500 });
  }

  const payload = (await req.json()) as WebhookPayload;
  const spec = buildNotificationSpec(payload);
  if (!spec) {
    return new Response(JSON.stringify({ skipped: true }), { status: 200 });
  }

  const supabase = createClient(supabaseUrl, serviceRoleKey);

  // Deduplicate on server so retries never double-notify
  const { error: dedupErr } = await supabase
    .from("admin_notification_deliveries")
    .insert({
      event_key: spec.eventKey,
      event_type: spec.eventType,
      entity_id: spec.entityId,
    });

  if (dedupErr) {
    if (dedupErr.code === "23505") {
      return new Response(JSON.stringify({ deduplicated: true }), { status: 200 });
    }
    return new Response(JSON.stringify({ error: dedupErr.message }), { status: 500 });
  }

  // Query active admin device tokens belonging to active admins
  const { data: adminRows } = await supabase
    .from("admin_users")
    .select("user_id")
    .eq("is_active", true);
  const activeAdminIds = (adminRows ?? []).map((r: { user_id: string }) => r.user_id);

  if (activeAdminIds.length === 0) {
    return new Response(JSON.stringify({ sent: 0 }), { status: 200 });
  }

  const { data: tokenRows, error: tokenErr } = await supabase
    .from("admin_device_tokens")
    .select("fcm_token")
    .eq("is_active", true)
    .in("admin_user_id", activeAdminIds);

  if (tokenErr) {
    return new Response(JSON.stringify({ error: tokenErr.message }), { status: 500 });
  }

  const tokens = (tokenRows ?? []).map((t: { fcm_token: string }) => t.fcm_token);
  if (tokens.length === 0) {
    return new Response(JSON.stringify({ sent: 0 }), { status: 200 });
  }

  const serviceAccount = JSON.parse(saRaw) as ServiceAccount;
  const accessToken = await getFirebaseAccessToken(serviceAccount);
  const fcmEndpoint = `https://fcm.googleapis.com/v1/projects/${serviceAccount.project_id}/messages:send`;

  let sentCount = 0;
  const invalidTokens: string[] = [];

  for (const token of tokens) {
    const fcmBody = {
      message: {
        token,
        data: spec.data,
        android: {
          priority: "HIGH",
          ttl: "86400s",
          notification: {
            title: spec.title,
            body: spec.body,
            channel_id: spec.channelId,
            sound: spec.soundName,
            notification_priority: "PRIORITY_HIGH",
            visibility: "PRIVATE",
          },
        },
      },
    };

    const res = await fetch(fcmEndpoint, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${accessToken}`,
      },
      body: JSON.stringify(fcmBody),
    });

    if (res.ok) {
      sentCount++;
    } else {
      const errText = await res.text();
      if (errText.includes("UNREGISTERED") || errText.includes("INVALID_ARGUMENT")) {
        invalidTokens.push(token);
      }
    }
  }

  if (invalidTokens.length > 0) {
    await supabase
      .from("admin_device_tokens")
      .update({ is_active: false, updated_at: new Date().toISOString() })
      .in("fcm_token", invalidTokens);
  }

  await supabase
    .from("admin_notification_deliveries")
    .update({ delivered_tokens_count: sentCount })
    .eq("event_key", spec.eventKey);

  return new Response(JSON.stringify({ sent: sentCount, deactivated: invalidTokens.length }), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
});
