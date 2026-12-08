// Revibe Android push delivery.
//
// Deploy with: supabase functions deploy send-push
//
// Required function secrets (never shipped in the Android app):
//   FCM_SERVICE_ACCOUNT   the Firebase service-account JSON, as one line
// or the equivalent split values:
//   FCM_PROJECT_ID, FCM_CLIENT_EMAIL, FCM_PRIVATE_KEY
//
// The caller's Supabase access token is verified, the administrator role is
// checked against public.profiles, and only then is FCM called. Every attempt is
// written to public.push_deliveries so Admin Mode can show real delivery status.

import { createClient } from "npm:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

function base64url(bytes: Uint8Array | string): string {
  const data = typeof bytes === "string" ? new TextEncoder().encode(bytes) : bytes;
  let binary = "";
  data.forEach((byte) => (binary += String.fromCharCode(byte)));
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

function pemToBytes(pem: string): Uint8Array {
  const clean = pem
    .replace(/\\n/g, "\n")
    .replace(/-----[^-]+-----/g, "")
    .replace(/\s/g, "");
  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);
  for (let index = 0; index < binary.length; index += 1) {
    bytes[index] = binary.charCodeAt(index);
  }
  return bytes;
}

type ServiceAccount = {
  project_id: string;
  client_email: string;
  private_key: string;
};

// Projects on Supabase's new API key system inject the secret keys as a JSON
// map, and PostgREST accepts them only through the apikey header. The legacy
// service-role JWT is dead on those projects, so prefer the new keys.
function serviceKey(): string {
  const multi = Deno.env.get("SUPABASE_SECRET_KEYS");
  if (multi) {
    try {
      const parsed = JSON.parse(multi) as Record<string, string>;
      const first = Object.values(parsed).find((value) => typeof value === "string" && value.length > 0);
      if (first) return first;
    } catch (_error) {
      // Fall through to the legacy variable below.
    }
  }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
}

// Shells and dashboard fields often store the JSON escaped ({\"type\":...}) or
// double-encoded, which JSON.parse rejects at the first backslash. Accept both
// the plain file contents and those variants.
function parseServiceAccount(raw: string): ServiceAccount {
  let text = raw.trim();
  if (text.startsWith("'") && text.endsWith("'")) text = text.slice(1, -1).trim();
  if (text.startsWith('"') && text.endsWith('"')) {
    try {
      const inner: unknown = JSON.parse(text);
      if (typeof inner === "string") text = inner.trim();
    } catch (_error) {
      // Not a JSON string; fall through to the object parse below.
    }
  }
  if (text.includes('\\"')) text = text.replace(/\\"/g, '"');
  let parsed: ServiceAccount;
  try {
    parsed = JSON.parse(text) as ServiceAccount;
  } catch (_error) {
    throw new Error(
      "FCM_SERVICE_ACCOUNT is not valid JSON. Set it to the service-account file contents on one line.",
    );
  }
  if (!parsed.project_id || !parsed.client_email || !parsed.private_key) {
    throw new Error("FCM_SERVICE_ACCOUNT is missing project_id, client_email, or private_key.");
  }
  return parsed;
}

function serviceAccount(): ServiceAccount {
  const raw = Deno.env.get("FCM_SERVICE_ACCOUNT");
  if (raw) return parseServiceAccount(raw);
  const projectId = Deno.env.get("FCM_PROJECT_ID");
  const clientEmail = Deno.env.get("FCM_CLIENT_EMAIL");
  const privateKey = Deno.env.get("FCM_PRIVATE_KEY");
  if (!projectId || !clientEmail || !privateKey) {
    throw new Error("FCM credentials are not configured on this function.");
  }
  return { project_id: projectId, client_email: clientEmail, private_key: privateKey };
}

// FCM returns 404 both for a genuinely stale token (UNREGISTERED) and for a
// token that belongs to a different Firebase project. Only UNREGISTERED means
// the token is dead; a project/config mismatch must not disable the row or the
// admin's eligible-account list empties out after one failed send.
function fcmErrorCode(text: string): string {
  try {
    const parsed = JSON.parse(text) as {
      error?: { status?: string; details?: Array<{ errorCode?: string }> };
    };
    return parsed.error?.details?.find((detail) => detail?.errorCode)?.errorCode ??
      parsed.error?.status ?? "";
  } catch (_error) {
    return text.includes("UNREGISTERED") ? "UNREGISTERED" : "";
  }
}

async function accessToken(account: ServiceAccount): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64url(
    JSON.stringify({
      iss: account.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
      iat: now,
      exp: now + 3600,
    }),
  );
  const unsigned = `${header}.${claims}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToBytes(account.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(unsigned),
  );
  const assertion = `${unsigned}.${base64url(new Uint8Array(signature))}`;
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!response.ok) throw new Error(`Google token exchange failed (${response.status}).`);
  const payload = (await response.json()) as { access_token?: string };
  if (!payload.access_token) throw new Error("Google returned no access token.");
  return payload.access_token;
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json({ error: "POST required" }, 405);

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const serviceRoleKey = serviceKey();
    if (!supabaseUrl || !anonKey || !serviceRoleKey) {
      return json({ error: "Server configuration is incomplete." }, 500);
    }

    const token = (request.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
    if (!token) return json({ error: "Sign in as an administrator." }, 401);

    const caller = createClient(supabaseUrl, anonKey, {
      global: { headers: { Authorization: `Bearer ${token}` } },
    });
    const { data: userData, error: userError } = await caller.auth.getUser();
    if (userError || !userData.user) return json({ error: "Invalid session." }, 401);

    // A non-JWT secret key must not be copied into the Authorization header.
    const adminFetch: typeof fetch = (input, init) => {
      if (init?.headers && !serviceRoleKey.includes(".")) {
        const headers = new Headers(init.headers);
        if (headers.get("Authorization") === `Bearer ${serviceRoleKey}`) {
          headers.delete("Authorization");
        }
        init = { ...init, headers };
      }
      return fetch(input, init);
    };
    const admin = createClient(supabaseUrl, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
      global: { fetch: adminFetch },
    });
    const { data: profile, error: profileError } = await admin
      .from("profiles")
      .select("role")
      .eq("id", userData.user.id)
      .single();
    if (profileError) {
      // A missing or mismatched service-role key fails here, not at the role
      // check. Log the detail server-side; never return database internals.
      console.error("Administrator lookup failed", profileError);
      return json({ error: "Administrator lookup failed." }, 500);
    }
    if (profile?.role !== "admin") {
      return json({ error: "Administrator permission required." }, 403);
    }

    const body = (await request.json()) as { notification_id?: string };
    if (!body.notification_id) return json({ error: "notification_id is required." }, 400);

    const { data: notification, error: notificationError } = await admin
      .from("push_notifications")
      .select("*")
      .eq("id", body.notification_id)
      .single();
    if (notificationError || !notification) {
      return json({ error: "Notification not found." }, 404);
    }
    if (notification.status === "sent" || notification.status === "sending") {
      return json({ error: "This notification was already sent." }, 409);
    }

    const { data: devices, error: devicesError } = await admin
      .from("android_device_tokens")
      .select("id,user_id,device_id,token")
      .eq("enabled", true)
      .eq("platform", "android");
    if (devicesError) throw new Error(devicesError.message);

    // "Selected" can target signed-in accounts and individual guest devices.
    // Guest rows have no user_id, so filter both target lists in process; the
    // enabled token set is small and this keeps the PostgREST query simple.
    const targetUsers = new Set<string>(notification.target_user_ids ?? []);
    const targetDevices = new Set<string>(notification.target_device_ids ?? []);
    const recipients = notification.audience === "selected"
      ? (devices ?? []).filter((device) =>
        (device.user_id != null && targetUsers.has(device.user_id)) ||
        (device.user_id == null && targetDevices.has(device.device_id))
      )
      : (devices ?? []);
    if (recipients.length === 0) {
      await admin
        .from("push_notifications")
        .update({
          status: "failed",
          recipient_count: 0,
          success_count: 0,
          failure_count: 0,
          last_error: "No registered Android devices.",
          sent_at: new Date().toISOString(),
        })
        .eq("id", notification.id);
      return json({ sent: 0, failed: 0, message: "No registered Android devices." });
    }

    // Resolve the Firebase credentials before touching the record so a missing
    // secret leaves the notification ready to retry instead of stuck sending.
    const account = serviceAccount();
    console.log(
      "Delivering notification",
      notification.id,
      "through Firebase project",
      account.project_id,
    );
    const bearer = await accessToken(account);

    await admin
      .from("push_notifications")
      .update({ status: "sending" })
      .eq("id", notification.id);

    const endpoint = `https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`;
    const route = notification.route ?? "";

    let success = 0;
    let failure = 0;
    let firstError: string | null = null;
    const deliveries: Record<string, unknown>[] = [];

    for (const device of recipients) {
      const message = {
        message: {
          token: device.token,
          // Data-only so the Android service can build the notification with
          // the full-colour app icon as its large icon.
          data: {
            title: notification.title,
            body: notification.body,
            revibe_route: route,
            notification_id: notification.id,
          },
          android: { priority: "high" },
        },
      };

      let status = "failed";
      let errorText: string | null = null;
      try {
        const response = await fetch(endpoint, {
          method: "POST",
          headers: {
            Authorization: `Bearer ${bearer}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify(message),
        });
        if (response.ok) {
          status = "sent";
          success += 1;
        } else {
          const text = await response.text();
          const unregistered = fcmErrorCode(text) === "UNREGISTERED";
          status = unregistered ? "unregistered" : "failed";
          errorText = text.slice(0, 500);
          firstError ??= errorText;
          if (unregistered) {
            await admin
              .from("android_device_tokens")
              .update({ enabled: false, last_seen_at: new Date().toISOString() })
              .eq("id", device.id);
          }
          failure += 1;
        }
      } catch (error) {
        failure += 1;
        errorText = String(error).slice(0, 500);
        firstError ??= errorText;
      }

      deliveries.push({
        notification_id: notification.id,
        user_id: device.user_id,
        device_token_id: device.id,
        status,
        error: errorText,
        delivered_at: status === "sent" ? new Date().toISOString() : null,
      });
    }

    if (deliveries.length > 0) {
      await admin.from("push_deliveries").insert(deliveries);
    }

    const finalStatus = success === 0 ? "failed" : failure === 0 ? "sent" : "partial";
    await admin
      .from("push_notifications")
      .update({
        status: finalStatus,
        recipient_count: recipients.length,
        success_count: success,
        failure_count: failure,
        last_error: firstError,
        sent_at: new Date().toISOString(),
      })
      .eq("id", notification.id);

    return json({
      sent: success,
      failed: failure,
      recipients: recipients.length,
      error: firstError,
    });
  } catch (error) {
    console.error("send-push failed", error);
    const detail = error instanceof Error ? error.message : "";
    const safe = detail.startsWith("FCM_") ||
        detail.startsWith("Google token exchange failed") ||
        detail.startsWith("Google returned no access token")
      ? detail
      : "Push delivery failed.";
    return json({ error: safe }, 500);
  }
});
