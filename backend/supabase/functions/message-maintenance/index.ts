// Scheduled-message delivery and retention cleanup.
// This endpoint is intended for a trusted cron invocation only. It never decrypts
// an MLS envelope and it refuses to deliver if the chat epoch or sender device changed.
import { createClient } from "npm:@supabase/supabase-js@2";

const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const maintenanceSecret = Deno.env.get("PULSE_MAINTENANCE_SECRET") ?? "";
const admin = supabaseUrl && serviceRoleKey
  ? createClient(supabaseUrl, serviceRoleKey, { auth: { persistSession: false, autoRefreshToken: false } })
  : null;

function constantTimeEqual(left: string, right: string): boolean {
  const a = new TextEncoder().encode(left);
  const b = new TextEncoder().encode(right);
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

function json(body: Record<string, unknown>, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

async function setScheduleStatus(id: string, status: string, error: string | null = null) {
  if (!admin) throw new Error("maintenance_not_configured");
  const { error: updateError } = await admin.from("scheduled_messages").update({
    status,
    last_error: error?.slice(0, 240) ?? null,
    updated_at: new Date().toISOString(),
  }).eq("id", id);
  if (updateError) throw updateError;
}

async function deliverScheduled(row: Record<string, any>): Promise<"sent" | "failed" | "retry"> {
  if (!admin) return "retry";
  try {
    if (!row.id || !row.chat_id || !row.user_id || !row.client_message_id || !row.sender_device ||
      row.crypto_epoch == null || !Number.isInteger(Number(row.crypto_epoch)) || Number(row.crypto_epoch) < 0 ||
      row.crypto_protocol !== "MLS" || typeof row.encrypted_payload !== "string" ||
      row.encrypted_payload.length < 1 || row.encrypted_payload.length > 262144) {
      await setScheduleStatus(row.id, "failed", "invalid_or_incomplete_mls_schedule");
      return "failed";
    }

    const [{ data: membership, error: membershipError }, { data: conversation, error: conversationError },
      { data: device, error: deviceError }] = await Promise.all([
      admin.from("chat_members").select("user_id").eq("chat_id", row.chat_id).eq("user_id", row.user_id).maybeSingle(),
      admin.from("pulse_e2e_conversations").select("state,epoch").eq("chat_id", row.chat_id).maybeSingle(),
      admin.from("pulse_devices").select("id").eq("id", row.sender_device).eq("user_id", row.user_id).eq("status", "active").maybeSingle(),
    ]);
    if (membershipError || conversationError || deviceError) throw new Error("schedule_preflight_query_failed");
    if (!membership) {
      await setScheduleStatus(row.id, "cancelled", "sender_no_longer_member");
      return "failed";
    }
    if (!device) {
      await setScheduleStatus(row.id, "failed", "sender_device_revoked_or_missing");
      return "failed";
    }
    if (!conversation || conversation.state !== "active" || Number(conversation.epoch) !== Number(row.crypto_epoch)) {
      await setScheduleStatus(row.id, "failed", "mls_epoch_changed_reschedule_required");
      return "failed";
    }

    const message = {
      chat_id: row.chat_id,
      sender_id: row.user_id,
      body: null,
      ciphertext: row.encrypted_payload,
      crypto_protocol: "MLS",
      crypto_epoch: row.crypto_epoch,
      message_type: "text",
      client_message_id: row.client_message_id,
      scheduled_for: row.scheduled_for,
    };
    const { data: inserted, error: insertError } = await admin.from("messages")
      .upsert(message, { onConflict: "chat_id,sender_id,client_message_id", ignoreDuplicates: true })
      .select("id,ciphertext,crypto_epoch").maybeSingle();
    if (insertError) throw insertError;
    if (!inserted) {
      const { data: existing, error: existingError } = await admin.from("messages")
        .select("id,ciphertext,crypto_epoch")
        .eq("chat_id", row.chat_id).eq("sender_id", row.user_id)
        .eq("client_message_id", row.client_message_id).maybeSingle();
      if (existingError) throw existingError;
      if (!existing || existing.ciphertext !== row.encrypted_payload || Number(existing.crypto_epoch) !== Number(row.crypto_epoch)) {
        await setScheduleStatus(row.id, "failed", "idempotency_conflict");
        return "failed";
      }
    }
    await setScheduleStatus(row.id, "sent");
    return "sent";
  } catch (error) {
    const attempts = Number(row.attempts ?? 0);
    const message = error instanceof Error ? error.message : "scheduled_delivery_failed";
    if (attempts >= 10) {
      await setScheduleStatus(row.id, "failed", message);
      return "failed";
    }
    await setScheduleStatus(row.id, "pending", message);
    return "retry";
  }
}

async function cleanExpiredMedia(limit = 50) {
  if (!admin) return { deleted: 0, retried: 0, failed: 0 };
  const { data: rows, error } = await admin.rpc("claim_expired_media_cleanup", { p_limit: limit });
  if (error) throw error;
  let deleted = 0;
  let retried = 0;
  let failed = 0;
  for (const row of rows ?? []) {
    // Current cleanup trigger enqueues only pulse-media; keep an allowlist here too.
    if (row.bucket_id !== "pulse-media" || typeof row.storage_path !== "string" || !row.storage_path ||
      row.storage_path.startsWith("/") || row.storage_path.split("/").some((part: string) => !part || part === "." || part === "..")) {
      // Invalid paths cannot ever be repaired by retrying. Remove the poison
      // queue row without touching Storage; do not loop it forever.
      await admin.from("expired_media_cleanup").delete().eq("id", row.id);
      failed++;
      continue;
    }
    const { error: removeError } = await admin.storage.from(row.bucket_id).remove([row.storage_path]);
    if (!removeError || /not found|object not found/i.test(removeError.message)) {
      const { error: deleteError } = await admin.from("expired_media_cleanup").delete().eq("id", row.id);
      if (deleteError) {
        await admin.from("expired_media_cleanup").update({ last_error: deleteError.message.slice(0, 240), claimed_at: null }).eq("id", row.id);
        retried++;
      } else deleted++;
    } else if (Number(row.attempts ?? 0) >= 100) {
      await admin.from("expired_media_cleanup").update({ last_error: removeError.message.slice(0, 240) }).eq("id", row.id);
      failed++;
    } else {
      await admin.from("expired_media_cleanup").update({ last_error: removeError.message.slice(0, 240), claimed_at: null }).eq("id", row.id);
      retried++;
    }
  }
  return { deleted, retried, failed };
}

Deno.serve(async (request: Request) => {
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  if (!supabaseUrl || !serviceRoleKey || !maintenanceSecret || !admin) return json({ error: "maintenance_not_configured" }, 503);
  if (!constantTimeEqual(request.headers.get("x-pulse-maintenance-secret") ?? "", maintenanceSecret)) return json({ error: "unauthorized" }, 401);

  try {
    const { data: expiredCount, error: purgeError } = await admin.rpc("purge_expired_messages", { p_limit: 1000 });
    if (purgeError) throw purgeError;

    const { data: dueRows, error: claimError } = await admin.rpc("claim_due_scheduled_messages", { p_limit: 50 });
    if (claimError) throw claimError;
    let sent = 0;
    let failed = 0;
    let retried = 0;
    for (const row of dueRows ?? []) {
      const outcome = await deliverScheduled(row);
      if (outcome === "sent") sent++;
      else if (outcome === "failed") failed++;
      else retried++;
    }
    const media = await cleanExpiredMedia(50);
    return json({ expired_messages_deleted: Number(expiredCount ?? 0), scheduled_claimed: (dueRows ?? []).length, scheduled_sent: sent, scheduled_failed: failed, scheduled_retried: retried, expired_media: media });
  } catch (error) {
    const message = error instanceof Error ? error.message : "maintenance_failed";
    return json({ error: "maintenance_failed", message: message.slice(0, 240) }, 500);
  }
});
