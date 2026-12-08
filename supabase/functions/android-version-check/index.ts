// Revibe version policy endpoint.
//
// Deploy with:
//   supabase functions deploy android-version-check --no-verify-jwt
//
// This function is deliberately public: guests that have never signed in must
// receive the same policy as signed-in users, so it never reads an
// Authorization header and never requires an account. It reads
// public.app_update_policy with the service-role key, which stays on the
// server.
//
// Request (POST JSON, or GET with the same fields as query parameters):
//   { "platform": "android", "versionName": "1.7.2", "versionCode": 10702 }
//
// Response:
//   { "updateRequired": true, "policyEnabled": true,
//     "minimumSupportedVersion": "1.7.3", "minimumSupportedVersionCode": 10703,
//     "latestVersion": "1.7.4", "latestVersionCode": 10704,
//     "downloadUrl": "…", "releaseNotes": "…", "sha256": "…", "checkedAt": "…" }

import { createClient } from "npm:@supabase/supabase-js@2";
import {
  buildCheckResponse,
  type CheckInput,
  parseCheckInput,
  type PolicyRow,
  queryObject,
} from "./policy.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
};

// The documented response is small; an oversized body is malformed by
// definition and is rejected before JSON.parse.
const MAX_BODY_BYTES = 4_096;
const RATE_LIMIT = 60;
const RATE_WINDOW_MS = 60_000;
const MAX_TRACKED_CLIENTS = 2_000;

function json(body: unknown, status = 200, extraHeaders: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json",
      // The answer depends on the reported versionCode, so a shared cache must
      // not reuse one client's response for another.
      "Cache-Control": "no-store",
      ...extraHeaders,
    },
  });
}

// Projects on Supabase's new API key system inject secret keys as a JSON map.
// The legacy service-role JWT is dead on those projects, so prefer the new keys.
function serviceKey(): string {
  const multi = Deno.env.get("SUPABASE_SECRET_KEYS");
  if (multi) {
    try {
      const parsed = JSON.parse(multi) as Record<string, string>;
      const first = Object.values(parsed).find((value) =>
        typeof value === "string" && value.length > 0
      );
      if (first) return first;
    } catch (_error) {
      // Fall through to the legacy variable below.
    }
  }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
}

// Best-effort fixed window per client. Edge instances are short lived, so this
// protects against runaway retry loops rather than acting as a billing-grade
// quota; the function is cheap and read-only regardless.
const windows = new Map<string, { count: number; resetAt: number }>();

async function clientKey(request: Request): Promise<string> {
  const forwarded = request.headers.get("x-forwarded-for") ?? "";
  const address = forwarded.split(",")[0]?.trim() ||
    request.headers.get("x-real-ip")?.trim() ||
    "unknown";
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(address));
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

function rateLimited(key: string, now: number): boolean {
  if (windows.size > MAX_TRACKED_CLIENTS) {
    for (const [tracked, window] of windows) {
      if (window.resetAt <= now) windows.delete(tracked);
    }
  }
  const window = windows.get(key);
  if (!window || window.resetAt <= now) {
    windows.set(key, { count: 1, resetAt: now + RATE_WINDOW_MS });
    return false;
  }
  window.count += 1;
  return window.count > RATE_LIMIT;
}

async function readInput(request: Request): Promise<
  { input: CheckInput; error?: never } | { input?: never; error: Response }
> {
  if (request.method === "GET") {
    const parsed = parseCheckInput(queryObject(new URL(request.url)));
    if (!parsed.value) {
      return {
        error: json({ error: "invalid_request", fields: parsed.errors }, 400),
      };
    }
    return { input: parsed.value };
  }

  const text = await request.text();
  if (new TextEncoder().encode(text).length > MAX_BODY_BYTES) {
    return {
      error: json({ error: "invalid_request", message: "Request body is too large." }, 413),
    };
  }
  let body: unknown;
  try {
    body = JSON.parse(text);
  } catch (_error) {
    return {
      error: json({ error: "invalid_request", message: "Body must be valid JSON." }, 400),
    };
  }
  const parsed = parseCheckInput(body);
  if (!parsed.value) {
    return {
      error: json({ error: "invalid_request", fields: parsed.errors }, 400),
    };
  }
  return { input: parsed.value };
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: corsHeaders });
  }
  if (request.method !== "GET" && request.method !== "POST") {
    return json({ error: "method_not_allowed" }, 405);
  }

  const startedAt = Date.now();
  const rateKey = await clientKey(request);
  if (rateLimited(rateKey, startedAt)) {
    // No client identity is logged; the key is a per-instance hash.
    return json(
      { error: "rate_limited", message: "Too many version checks. Try again shortly." },
      429,
      { "Retry-After": "60" },
    );
  }

  const parsed = await readInput(request);
  if (parsed.error) return parsed.error;

  try {
    const url = Deno.env.get("SUPABASE_URL");
    const serviceRoleKey = serviceKey();
    if (!url || !serviceRoleKey) {
      console.error("android-version-check is missing Supabase credentials.");
      return json({ error: "unavailable" }, 503);
    }

    // Supabase's newer secret keys are not JWTs. PostgREST accepts them only
    // through apikey, and sending one as Bearer makes the request fail.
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
    const admin = createClient(url, serviceRoleKey, {
      auth: { persistSession: false, autoRefreshToken: false },
      global: { fetch: adminFetch },
    });

    const { data, error } = await admin
      .from("app_update_policy")
      .select(
        "platform,enabled,minimum_supported_version_code," +
          "minimum_supported_version_name,latest_version_code,latest_version_name," +
          "download_url,sha256,release_notes",
      )
      .eq("platform", parsed.input.platform)
      .maybeSingle();
    if (error) {
      console.error("android-version-check policy lookup failed", error.message);
      return json({ error: "unavailable" }, 503);
    }

    return json(buildCheckResponse((data as PolicyRow | null) ?? null, parsed.input));
  } catch (error) {
    console.error("android-version-check failed", error instanceof Error ? error.message : error);
    return json({ error: "unavailable" }, 503);
  }
});
