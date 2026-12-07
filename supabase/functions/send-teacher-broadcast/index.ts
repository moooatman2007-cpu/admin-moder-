import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

interface BroadcastRequest {
  broadcast_id?: string;
  target_scope: string;
  target_filter?: Record<string, string>;
  title: string;
  body: string;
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
    throw new Error(`FCM OAuth token exchange failed: ${tokenResp.status}`);
  }
  const tokenJson = await tokenResp.json();
  return tokenJson.access_token as string;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method not allowed" }), { status: 405 });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const saRaw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON") ?? "";

  if (!supabaseUrl || !serviceRoleKey || !saRaw) {
    return new Response(JSON.stringify({ error: "Missing server configuration" }), { status: 500 });
  }

  const authHeader = req.headers.get("authorization") ?? "";
  if (!authHeader.startsWith("Bearer ")) {
    return new Response(JSON.stringify({ error: "Missing bearer token" }), { status: 401 });
  }

  // Verify caller JWT & admin permission using caller's JWT context
  const userClient = createClient(supabaseUrl, anonKey || serviceRoleKey, {
    global: { headers: { Authorization: authHeader } },
  });
  const { data: userData, error: userErr } = await userClient.auth.getUser();
  if (userErr || !userData?.user) {
    return new Response(JSON.stringify({ error: "Invalid admin session" }), { status: 401 });
  }

  const { data: canSend, error: permErr } = await userClient.rpc("has_admin_permission", {
    p_permission: "notifications_send",
  });
  if (permErr || canSend !== true) {
    return new Response(JSON.stringify({ error: "Forbidden: missing notifications_send permission" }), { status: 403 });
  }

  const payload = (await req.json()) as BroadcastRequest;
  const title = (payload.title ?? "").trim();
  const body = (payload.body ?? "").trim();
  if (!title || !body) {
    return new Response(JSON.stringify({ error: "Title and body are required" }), { status: 400 });
  }

  const adminClient = createClient(supabaseUrl, serviceRoleKey);
  const { data: rpcResult, error: rpcErr } = await userClient.rpc("send_teacher_broadcast_notification", {
    p_target_scope: payload.target_scope ?? "all",
    p_target_filter: payload.target_filter ?? {},
    p_title: title,
    p_body: body,
  });

  if (rpcErr) {
    return new Response(JSON.stringify({ error: rpcErr.message }), { status: 400 });
  }

  const broadcastId = String((rpcResult as Record<string, unknown>)?.broadcast_id ?? "");
  const expectedRecipients = Number((rpcResult as Record<string, unknown>)?.expected_recipients ?? 0);

  // Dispatch FCM messages for pending push_notifications created for this broadcast
  let sentCount = 0;
  if (broadcastId) {
    const { data: pendingRows } = await adminClient
      .from("push_notifications")
      .select("id, recipient_user_id, dedupe_key")
      .eq("event_type", "admin_teacher_broadcast")
      .eq("status", "pending")
      .like("dedupe_key", `broadcast_${broadcastId}_%`);

    const userIds = (pendingRows ?? []).map((r: { recipient_user_id: string }) => r.recipient_user_id);
    if (userIds.length > 0) {
      const { data: tokenRows } = await adminClient
        .from("push_notification_tokens")
        .select("user_id, device_token")
        .eq("is_active", true)
        .in("user_id", userIds);

      const serviceAccount = JSON.parse(saRaw) as ServiceAccount;
      const accessToken = await getFirebaseAccessToken(serviceAccount);
      const fcmEndpoint = `https://fcm.googleapis.com/v1/projects/${serviceAccount.project_id}/messages:send`;

      for (const tok of tokenRows ?? []) {
        const res = await fetch(fcmEndpoint, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            Authorization: `Bearer ${accessToken}`,
          },
          body: JSON.stringify({
            message: {
              token: tok.device_token,
              data: { type: "admin_broadcast", broadcast_id: broadcastId, title, body },
              android: { priority: "HIGH", notification: { title, body } },
            },
          }),
        });
        if (res.ok) {
          sentCount++;
        }
      }

      await adminClient
        .from("push_notifications")
        .update({ status: "sent", sent_at: new Date().toISOString() })
        .like("dedupe_key", `broadcast_${broadcastId}_%`);
    }

    await adminClient
      .from("teacher_broadcast_notifications")
      .update({ sent_count: sentCount, status: "sent" })
      .eq("id", broadcastId);
  }

  return new Response(
    JSON.stringify({
      success: true,
      broadcast_id: broadcastId,
      expected_recipients: expectedRecipients,
      sent_count: sentCount,
    }),
    { status: 200, headers: { "Content-Type": "application/json" } },
  );
});
