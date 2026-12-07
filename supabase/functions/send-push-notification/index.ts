import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

interface WebhookPayload {
  type?: "INSERT" | "UPDATE" | "DELETE" | string;
  table?: string;
  record?: Record<string, unknown>;
  old_record?: Record<string, unknown> | null;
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

interface NotificationDispatch {
  recipientUserId: string;
  eventType: string;
  title: string;
  body: string;
  data: Record<string, string>;
  dedupeKey: string;
  channelId: string;
  soundName: string;
}

function resolveDispatches(payload: WebhookPayload): NotificationDispatch[] {
  const table = (payload.table ?? "").trim().toLowerCase();
  const record = payload.record ?? {};
  const oldRecord = payload.old_record ?? null;
  const type = (payload.type ?? "INSERT").trim().toUpperCase();

  const results: NotificationDispatch[] = [];

  // 1. teacher_subscription_requests INSERT or teachers INSERT -> notify all active admins
  if ((table === "teacher_subscription_requests" && type === "INSERT") || (table === "teachers" && type === "INSERT")) {
    if (table === "teacher_subscription_requests") {
      const status = String(record["status"] ?? "pending").trim().toLowerCase();
      if (status !== "pending") return results;
      const requestId = String(record["id"] ?? "").trim();
      if (!requestId) return results;

      const teacherName = String(record["teacher_name"] ?? record["full_name"] ?? "مدرس مستقل").trim();
      const planName = String(record["plan_name"] ?? "باقة اشتراك").trim();
      const amount = Number(record["amount"] ?? 0);
      const amountText = amount <= 0 ? "باقة مجانية" : `${amount} ج.م`;

      results.push({
        recipientUserId: "BROADCAST_ADMINS",
        eventType: "teacher_subscription_request",
        title: "طلب اشتراك جديد",
        body: `${teacherName} • ${planName} • ${amountText}`,
        data: {
          type: "new_payment_request",
          target_route: "payments",
          request_id: requestId,
        },
        dedupeKey: `pay_req_${requestId}`,
        channelId: "midar_payment_requests_v1",
        soundName: "new_payment_request_alert",
      });
    } else if (table === "teachers") {
      const teacherId = String(record["id"] ?? record["user_id"] ?? "").trim();
      if (!teacherId) return results;
      const teacherName = String(record["full_name"] ?? record["name"] ?? "مدرس جديد").trim();

      results.push({
        recipientUserId: "BROADCAST_ADMINS",
        eventType: "new_teacher_registered",
        title: "تسجيل مشترك أو عميل جديد",
        body: `انضم ${teacherName} إلى المنصة وبانتظار المراجعة.`,
        data: {
          type: "new_teacher",
          target_route: "teachers",
          teacher_id: teacherId,
        },
        dedupeKey: `teacher_reg_${teacherId}`,
        channelId: "midar_new_teachers_v1",
        soundName: "new_teacher_alert",
      });
    }
  }

  // 2. teachers account_status: pending -> active (approved) -> notify teacher
  if (table === "teachers" && type === "UPDATE") {
    const teacherId = String(record["id"] ?? record["user_id"] ?? "").trim();
    const newStatus = String(record["account_status"] ?? "").trim().toLowerCase();
    const oldStatus = oldRecord ? String(oldRecord["account_status"] ?? "").trim().toLowerCase() : "";

    if (teacherId && oldStatus !== "active" && oldStatus !== "approved" && (newStatus === "active" || newStatus === "approved")) {
      results.push({
        recipientUserId: teacherId,
        eventType: "teacher_account_approved",
        title: "تم اعتماد حسابك",
        body: "أصبح حسابك الآن جاهزاً للاستخدام بالكامل في منصة مدار.",
        data: {
          type: "teacher_approved",
          target_route: "dashboard",
          teacher_id: teacherId,
        },
        dedupeKey: `teacher_approved_${teacherId}_${Date.now()}`,
        channelId: "midar_payment_requests_v1",
        soundName: "new_payment_request_alert",
      });
    }
  }

  return results;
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
  const dispatches = resolveDispatches(payload);
  if (dispatches.length === 0) {
    return new Response(JSON.stringify({ skipped: true }), { status: 200 });
  }

  const supabase = createClient(supabaseUrl, serviceRoleKey);
  let totalSent = 0;

  for (const item of dispatches) {
    // 1. Check deduplication in push_notifications table
    const { error: insertNotifErr } = await supabase
      .from("push_notifications")
      .insert({
        recipient_user_id: item.recipientUserId === "BROADCAST_ADMINS" ? "00000000-0000-0000-0000-000000000000" : item.recipientUserId,
        event_type: item.eventType,
        title: item.title,
        body: item.body,
        data: item.data,
        dedupe_key: item.dedupeKey,
        status: "pending",
      });

    if (insertNotifErr) {
      if (insertNotifErr.code === "23505") {
        continue; // already processed (deduplicated)
      }
      continue;
    }

    // 2. Resolve recipient tokens
    let targetTokens: string[] = [];
    if (item.recipientUserId === "BROADCAST_ADMINS") {
      const { data: adminRows } = await supabase
        .from("admin_users")
        .select("user_id")
        .eq("is_active", true);
      const activeAdminIds = (adminRows ?? []).map((r: { user_id: string }) => r.user_id);
      if (activeAdminIds.length > 0) {
        const { data: tokRows } = await supabase
          .from("push_notification_tokens")
          .select("device_token")
          .eq("is_active", true)
          .in("user_id", activeAdminIds);
        targetTokens = (tokRows ?? []).map((t: { device_token: string }) => t.device_token);
      }
    } else {
      const { data: tokRows } = await supabase
        .from("push_notification_tokens")
        .select("device_token")
        .eq("is_active", true)
        .eq("user_id", item.recipientUserId);
      targetTokens = (tokRows ?? []).map((t: { device_token: string }) => t.device_token);
    }

    if (targetTokens.length === 0) {
      await supabase
        .from("push_notifications")
        .update({ status: "sent", sent_at: new Date().toISOString() })
        .eq("dedupe_key", item.dedupeKey);
      continue;
    }

    const serviceAccount = JSON.parse(saRaw) as ServiceAccount;
    const accessToken = await getFirebaseAccessToken(serviceAccount);
    const fcmEndpoint = `https://fcm.googleapis.com/v1/projects/${serviceAccount.project_id}/messages:send`;

    let sentForThisItem = 0;
    const invalidTokens: string[] = [];

    for (const token of targetTokens) {
      const fcmBody = {
        message: {
          token,
          data: {
            ...item.data,
            event_id: item.dedupeKey,
            title: item.title,
            body: item.body,
          },
          android: {
            priority: "HIGH",
            ttl: "86400s",
            notification: {
              title: item.title,
              body: item.body,
              channel_id: item.channelId,
              sound: item.soundName,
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
        sentForThisItem++;
        totalSent++;
      } else {
        const errText = await res.text();
        if (errText.includes("UNREGISTERED") || errText.includes("INVALID_ARGUMENT")) {
          invalidTokens.push(token);
        }
      }
    }

    if (invalidTokens.length > 0) {
      await supabase
        .from("push_notification_tokens")
        .update({ is_active: false, updated_at: new Date().toISOString() })
        .in("device_token", invalidTokens);
    }

    await supabase
      .from("push_notifications")
      .update({
        status: "sent",
        sent_at: new Date().toISOString(),
      })
      .eq("dedupe_key", item.dedupeKey);
  }

  return new Response(JSON.stringify({ success: true, total_sent: totalSent }), {
    status: 200,
    headers: { "Content-Type": "application/json" },
  });
});
