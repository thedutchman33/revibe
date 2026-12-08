// Pure request/response logic for the public android-version-check function.
//
// Kept free of Deno APIs so it can be unit tested with `node --test` and so the
// policy maths is reviewable on its own.

export const SUPPORTED_PLATFORMS = ["android", "windows"] as const;

export type Platform = (typeof SUPPORTED_PLATFORMS)[number];

export interface PolicyRow {
  platform: string;
  enabled: boolean;
  minimum_supported_version_code: number;
  minimum_supported_version_name: string;
  latest_version_code: number | null;
  latest_version_name: string | null;
  download_url: string | null;
  sha256: string | null;
  release_notes: string | null;
}

export interface CheckInput {
  platform: Platform;
  versionName: string;
  versionCode: number;
}

export interface CheckResponse {
  updateRequired: boolean;
  policyEnabled: boolean;
  minimumSupportedVersion: string | null;
  minimumSupportedVersionCode: number | null;
  latestVersion: string | null;
  latestVersionCode: number | null;
  downloadUrl: string | null;
  releaseNotes: string | null;
  sha256: string | null;
  checkedAt: string;
}

export interface ValidationError {
  field: string;
  message: string;
}

export interface ParseResult {
  value: CheckInput | null;
  errors: ValidationError[];
}

// Accepts a dotted numeric version with an optional prerelease/build suffix.
// Deliberately stricter than Android's own versionName, which is free text.
const VERSION_NAME = /^v?\d{1,4}(\.\d{1,3}){0,3}([-+][0-9A-Za-z][0-9A-Za-z.-]{0,19})?$/;
const MAX_VERSION_NAME_LENGTH = 40;
const MAX_VERSION_CODE = 2_000_000_000;

function readInteger(value: unknown): number | null {
  if (typeof value === "number") {
    return Number.isSafeInteger(value) ? value : null;
  }
  if (typeof value === "string" && /^\d{1,10}$/.test(value.trim())) {
    return Number(value.trim());
  }
  return null;
}

/** Validates a JSON body or query object. Never throws. */
export function parseCheckInput(raw: unknown): ParseResult {
  const errors: ValidationError[] = [];
  if (raw === null || typeof raw !== "object" || Array.isArray(raw)) {
    return {
      value: null,
      errors: [{ field: "body", message: "Expected a JSON object." }],
    };
  }
  const record = raw as Record<string, unknown>;

  const platformText = typeof record.platform === "string"
    ? record.platform.trim().toLowerCase()
    : "";
  const platform = (SUPPORTED_PLATFORMS as readonly string[]).includes(platformText)
    ? (platformText as Platform)
    : null;
  if (platform === null) {
    errors.push({
      field: "platform",
      message: `platform must be one of: ${SUPPORTED_PLATFORMS.join(", ")}.`,
    });
  }

  const versionNameText = typeof record.versionName === "string"
    ? record.versionName.trim()
    : "";
  const versionName = versionNameText.replace(/^v/i, "");
  if (
    versionName.length === 0 ||
    versionName.length > MAX_VERSION_NAME_LENGTH ||
    !VERSION_NAME.test(versionNameText)
  ) {
    errors.push({
      field: "versionName",
      message: "versionName must look like 1.7.2 (optional -suffix).",
    });
  }

  const versionCode = readInteger(record.versionCode);
  if (versionCode === null || versionCode < 1 || versionCode > MAX_VERSION_CODE) {
    errors.push({
      field: "versionCode",
      message: `versionCode must be an integer between 1 and ${MAX_VERSION_CODE}.`,
    });
  }

  if (errors.length > 0 || platform === null || versionCode === null) {
    return { value: null, errors };
  }
  return { value: { platform, versionName, versionCode }, errors: [] };
}

/** Builds the stable response shape. `row` is null when no policy exists. */
export function buildCheckResponse(
  row: PolicyRow | null,
  input: CheckInput,
  now: Date = new Date(),
): CheckResponse {
  const enabled = row?.enabled === true;
  const minimumCode = row?.minimum_supported_version_code ?? 0;
  const minimumName = row?.minimum_supported_version_name?.trim() ?? "";
  return {
    // A disabled policy is advisory only. The client also refuses to force an
    // update unless policyEnabled is true.
    updateRequired: enabled && minimumCode > 0 && input.versionCode < minimumCode,
    policyEnabled: enabled,
    minimumSupportedVersion: minimumName.length > 0 ? minimumName : null,
    minimumSupportedVersionCode: minimumCode > 0 ? minimumCode : null,
    latestVersion: row?.latest_version_name ?? null,
    latestVersionCode: row?.latest_version_code ?? null,
    downloadUrl: row?.download_url ?? null,
    releaseNotes: row?.release_notes ?? null,
    sha256: row?.sha256 ?? null,
    checkedAt: now.toISOString(),
  };
}

/** Query-string input for GET checks, so curl and dashboards stay simple. */
export function queryObject(url: URL): Record<string, unknown> {
  return {
    platform: url.searchParams.get("platform"),
    versionName: url.searchParams.get("versionName"),
    versionCode: url.searchParams.get("versionCode"),
  };
}
