import { requireAal2WhenEnrolled } from "../supabase/functions/_shared/mfa.ts";

function token(aal: "aal1" | "aal2") {
  const payload = btoa(JSON.stringify({ sub: "00000000-0000-4000-8000-000000000001", aal }))
    .replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
  return `Bearer e30.${payload}.signature`;
}

function factors(rows: Array<{ status: string; factor_type?: string; id?: string }>) {
  const normalized = rows.map((row, index) => ({
    id: row.id ?? `factor-${index + 1}`,
    factor_type: row.factor_type ?? "totp",
    status: row.status,
  }));
  return async () => new Response(JSON.stringify({ all: normalized, totp: normalized, phone: [] }), { status: 200 });
}

Deno.test("AAL1 without enrolled MFA is allowed", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), factors([]));
  if (!decision.allowed) throw new Error("AAL1 without MFA must remain allowed");
});

Deno.test("AAL1 with a verified factor is denied", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), factors([{ status: "verified" }]));
  if (decision.allowed || decision.status !== 403 || decision.error !== "mfa_aal2_required") throw new Error("Verified MFA must require AAL2");
});

Deno.test("AAL2 is allowed", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal2"), factors([{ status: "verified" }]));
  if (!decision.allowed) throw new Error("AAL2 must pass");
});

Deno.test("malformed factor list fails closed", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), async () => new Response(JSON.stringify({ unexpected: [] }), { status: 200 }));
  if (decision.allowed || decision.status !== 503) throw new Error("Malformed factor list must fail closed");
});

Deno.test("Auth service error fails closed", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), async () => new Response("unavailable", { status: 503 }));
  if (decision.allowed || decision.status !== 503) throw new Error("Auth error must fail closed");
});

Deno.test("missing AAL claim defaults to aal1 and still requires the second factor", async () => {
  const payload = btoa(JSON.stringify({ sub: "00000000-0000-4000-8000-000000000001" })).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", `Bearer e30.${payload}.signature`, factors([{ status: "verified" }]));
  if (decision.allowed || decision.status !== 403) throw new Error("Missing AAL must be treated as aal1");
});

Deno.test("malformed factor row fails closed", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), async () => new Response(JSON.stringify({ all: [null] }), { status: 200 }));
  if (decision.allowed || decision.status !== 503) throw new Error("Malformed factor rows must fail closed");
});

Deno.test("invalid bearer token is rejected before factor lookup", async () => {
  let called = false;
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", "Bearer not-a-jwt", async () => {
    called = true;
    return new Response(JSON.stringify({ all: [] }), { status: 200 });
  });
  if (decision.allowed || decision.status !== 401 || called) throw new Error("Invalid token must not reach factor API");
});

Deno.test("malformed all collection cannot be hidden by empty typed collections", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), async () => new Response(JSON.stringify({ all: null, totp: [], phone: [] }), { status: 200 }));
  if (decision.allowed || decision.status !== 503) throw new Error("Malformed authoritative all collection must fail closed");
});

Deno.test("unknown factor type fails closed", async () => {
  const decision = await requireAal2WhenEnrolled("https://example.supabase.co", "anon", token("aal1"), factors([{ status: "verified", factor_type: "unknown" }]));
  if (decision.allowed || decision.status !== 503) throw new Error("Unknown verified factor type must fail closed");
});
