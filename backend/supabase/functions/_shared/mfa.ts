/**
 * Server-side MFA check for Edge Functions which use service_role after
 * authenticating a user. Callers MUST first verify the same Bearer token with
 * `auth.getUser()`. This helper then asks the Auth API for the server-owned
 * factor list and reads `aal` from that verified token. It deliberately does
 * not use `getSession()` because Edge Functions normally have no persisted
 * client session in the user-scoped Supabase JS instance.
 */
export type MfaGateDecision =
  | { allowed: true }
  | { allowed: false; status: 401 | 403 | 503; error: "unauthorized" | "mfa_aal2_required" | "mfa_assurance_unavailable" };

function jwtAal(authorization: string): string | null {
  const match = authorization.match(/^Bearer\s+([^\s]+)$/i);
  if (!match) return null;
  const parts = match[1].split(".");
  if (parts.length !== 3 || parts[1].length > 16384) return null;
  try {
    const normalized = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const padded = normalized + "=".repeat((4 - normalized.length % 4) % 4);
    const claims = JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(padded), (char) => char.charCodeAt(0))));
    const aal = claims?.aal ?? "aal1";
    return aal === "aal1" || aal === "aal2" ? aal : null;
  } catch {
    return null;
  }
}

export async function requireAal2WhenEnrolled(
  supabaseUrl: string,
  anonKey: string,
  authorization: string,
  fetcher: typeof fetch = fetch,
): Promise<MfaGateDecision> {
  const aal = jwtAal(authorization);
  if (!aal) return { allowed: false, status: 401, error: "unauthorized" };
  if (!supabaseUrl || !anonKey || !/^Bearer\s+\S+$/i.test(authorization)) {
    return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
  }

  try {
    const response = await fetcher(`${supabaseUrl.replace(/\/$/, "")}/auth/v1/factors`, {
      method: "GET",
      headers: { apikey: anonKey, Authorization: authorization, Accept: "application/json" },
    });
    if (!response.ok) {
      return { allowed: false, status: response.status === 401 ? 401 : 503, error: response.status === 401 ? "unauthorized" : "mfa_assurance_unavailable" };
    }
    const payload: unknown = await response.json();
    if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
      return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
    }
    const factorPayload = payload as Record<string, unknown>;
    let rows: unknown[] | null = null;
    if (Object.prototype.hasOwnProperty.call(factorPayload, "all")) {
      if (!Array.isArray(factorPayload.all)) {
        return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
      }
      rows = factorPayload.all;
    } else if (Object.prototype.hasOwnProperty.call(factorPayload, "totp") ||
      Object.prototype.hasOwnProperty.call(factorPayload, "phone")) {
      if ((Object.prototype.hasOwnProperty.call(factorPayload, "totp") && !Array.isArray(factorPayload.totp)) ||
        (Object.prototype.hasOwnProperty.call(factorPayload, "phone") && !Array.isArray(factorPayload.phone))) {
        return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
      }
      rows = [
        ...(Array.isArray(factorPayload.totp) ? factorPayload.totp : []),
        ...(Array.isArray(factorPayload.phone) ? factorPayload.phone : []),
      ];
    }
    if (!rows) return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };

    let hasVerifiedFactor = false;
    for (const factor of rows) {
      if (!factor || typeof factor !== "object" || Array.isArray(factor)) {
        return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
      }
      const item = factor as Record<string, unknown>;
      const status = item.status;
      const factorType = item.factor_type ?? item.type;
      const factorId = item.id;
      if ((status !== "verified" && status !== "unverified") ||
        (factorType !== "totp" && factorType !== "phone") ||
        typeof factorId !== "string" || factorId.trim().length < 1 || factorId.length > 256) {
        return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
      }
      if (status === "verified") hasVerifiedFactor = true;
    }

    if (hasVerifiedFactor && aal !== "aal2") {
      return { allowed: false, status: 403, error: "mfa_aal2_required" };
    }
    return { allowed: true };
  } catch {
    // Fail closed on network/Auth errors. These functions use a service-role
    // client after this point and therefore cannot rely on downstream RLS.
    return { allowed: false, status: 503, error: "mfa_assurance_unavailable" };
  }
}
