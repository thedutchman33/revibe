// Run with: node --test supabase/functions/android-version-check/policy_test.ts
// Node 24 strips the TypeScript types, so no toolchain or deployment is needed.

import assert from "node:assert/strict";
import test from "node:test";
import {
  buildCheckResponse,
  type PolicyRow,
  parseCheckInput,
  queryObject,
} from "./policy.ts";

const policy: PolicyRow = {
  platform: "android",
  enabled: true,
  minimum_supported_version_code: 10703,
  minimum_supported_version_name: "1.7.3",
  latest_version_code: 10704,
  latest_version_name: "1.7.4",
  download_url: "https://github.com/thedutchman33/revibe/releases/download/v1.7.4/Revibe-1.7.4.apk",
  sha256: "c".repeat(64),
  release_notes: "Critical fixes.",
};

function input(versionCode: number, versionName = "1.7.2") {
  const parsed = parseCheckInput({ platform: "android", versionName, versionCode });
  assert.ok(parsed.value);
  return parsed.value;
}

test("accepts a guest version check without any token", () => {
  const parsed = parseCheckInput({ platform: "android", versionName: "1.7.2", versionCode: 10702 });
  assert.deepEqual(parsed.errors, []);
  assert.deepEqual(parsed.value, { platform: "android", versionName: "1.7.2", versionCode: 10702 });
});

test("accepts version names with a suffix and numeric strings from a query", () => {
  for (const versionName of ["1.7.2", "v1.7.2", "1.7.3-beta.1", "2.0.0+build.5"]) {
    assert.equal(parseCheckInput({ platform: "android", versionName, versionCode: 1 }).errors.length, 0);
  }
  const fromQuery = parseCheckInput({ platform: "android", versionName: "1.7.1", versionCode: "10701" });
  assert.equal(fromQuery.value?.versionCode, 10701);
});

test("rejects missing and malformed fields without throwing", () => {
  for (const body of [
    null,
    "android",
    [],
    {},
    { platform: "ios", versionName: "1.7.2", versionCode: 10702 },
    { platform: "android", versionName: "", versionCode: 10702 },
    { platform: "android", versionName: "latest", versionCode: 10702 },
    { platform: "android", versionName: "1.7.2", versionCode: 0 },
    { platform: "android", versionName: "1.7.2", versionCode: -1 },
    { platform: "android", versionName: "1.7.2", versionCode: 10702.5 },
    { platform: "android", versionName: "1.7.2", versionCode: 2_000_000_001 },
  ]) {
    const parsed = parseCheckInput(body);
    assert.equal(parsed.value, null);
    assert.ok(parsed.errors.length > 0);
  }
});

test("reports an update required below the minimum and allowed at it", () => {
  const blocked = buildCheckResponse(policy, input(10702));
  assert.equal(blocked.updateRequired, true);
  assert.equal(blocked.minimumSupportedVersion, "1.7.3");
  assert.equal(blocked.minimumSupportedVersionCode, 10703);
  assert.equal(blocked.latestVersion, "1.7.4");
  assert.equal(blocked.policyEnabled, true);
  assert.equal(blocked.sha256, policy.sha256);

  const allowed = buildCheckResponse(policy, input(10703, "1.7.3"));
  assert.equal(allowed.updateRequired, false);
});

test("a disabled policy is advisory and never forces", () => {
  const response = buildCheckResponse({ ...policy, enabled: false }, input(10702));
  assert.equal(response.updateRequired, false);
  assert.equal(response.policyEnabled, false);
  assert.equal(response.minimumSupportedVersionCode, 10703);
});

test("a missing policy row returns the stable shape", () => {
  const response = buildCheckResponse(null, input(10702), new Date("2026-12-08T00:00:00Z"));
  assert.deepEqual(response, {
    updateRequired: false,
    policyEnabled: false,
    minimumSupportedVersion: null,
    minimumSupportedVersionCode: null,
    latestVersion: null,
    latestVersionCode: null,
    downloadUrl: null,
    releaseNotes: null,
    sha256: null,
    checkedAt: "2026-12-08T00:00:00.000Z",
  });
});

test("a GET query maps to the same fields as the JSON body", () => {
  const url = new URL("https://example.test/android-version-check?platform=android&versionName=1.7.2&versionCode=10702");
  assert.deepEqual(queryObject(url), {
    platform: "android",
    versionName: "1.7.2",
    versionCode: "10702",
  });
});
