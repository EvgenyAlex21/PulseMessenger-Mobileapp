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
  const update: Record<string, unknown> = {
    status,
    last_error: error?.slice(0, 240) ?? null,
    updated_at: new Date().toISOString(),
  };
  if (["sent", "cancelled", "failed", "expired"].includes(status)) update.message_body = null;
  const { error: updateError } = await admin.from("scheduled_messages").update(update).eq("id", id);
  if (updateError) throw updateError;
}

async function deliverServerStoredScheduled(row: Record<string, any>): Promise<"sent" | "failed" | "retry"> {
  if (!admin) return "retry";
  try {
    if (!row.id || !row.chat_id || !row.user_id || !row.client_message_id ||
      row.crypto_protocol !== "SERVER_STORED" || typeof row.message_body !== "string" ||
      row.message_body.trim().length < 1 || row.message_body.length > 20000 || row.message_type !== "text") {
      await setScheduleStatus(row.id, "failed", "invalid_server_stored_schedule");
      return "failed";
    }
    const [{ data: membership, error: membershipError }, { data: conversation, error: conversationError }] = await Promise.all([
      admin.from("chat_members").select("user_id").eq("chat_id", row.chat_id).eq("user_id", row.user_id).maybeSingle(),
      admin.from("pulse_e2e_conversations").select("state").eq("chat_id", row.chat_id).maybeSingle(),
    ]);
    if (membershipError || conversationError) throw new Error("schedule_preflight_query_failed");
    if (!membership) {
      await setScheduleStatus(row.id, "cancelled", "sender_no_longer_member");
      return "failed";
    }
    if (conversation?.state === "active") {
      await setScheduleStatus(row.id, "failed", "chat_became_e2e_before_delivery");
      return "failed";
    }
    const message = {
      chat_id: row.chat_id, sender_id: row.user_id, body: row.message_body.trim(),
      ciphertext: null, crypto_protocol: null, crypto_epoch: null, message_type: "text",
      client_message_id: row.client_message_id, scheduled_for: row.scheduled_for,
    };
    const { data: inserted, error: insertError } = await admin.from("messages")
      .upsert(message, { onConflict: "chat_id,sender_id,client_message_id", ignoreDuplicates: true })
      .select("id,body,ciphertext,crypto_protocol").maybeSingle();
    if (insertError) throw insertError;
    if (!inserted) {
      const { data: existing, error: existingError } = await admin.from("messages")
        .select("id,body,ciphertext,crypto_protocol")
        .eq("chat_id", row.chat_id).eq("sender_id", row.user_id)
        .eq("client_message_id", row.client_message_id).maybeSingle();
      if (existingError) throw existingError;
      if (!existing || existing.body !== row.message_body.trim() || existing.ciphertext != null || existing.crypto_protocol != null) {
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

async function deliverScheduled(row: Record<string, any>): Promise<"sent" | "failed" | "retry"> {
  if (!admin) return "retry";
  if (row.crypto_protocol === "SERVER_STORED") return await deliverServerStoredScheduled(row);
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

async function cleanStaleBackupRestores(limit = 20) {
  if (!admin) return { jobs: 0, stagingObjects: 0, partialChats: 0, failed: 0 };
  const cutoff = new Date(Date.now() - 48 * 60 * 60 * 1000).toISOString();
  const { data: jobs, error: jobsError } = await admin.from("account_backup_restore_jobs")
    .select("user_id,restore_id,status")
    .in("status", ["started", "failed"]).lt("updated_at", cutoff)
    .order("updated_at", { ascending: true }).limit(limit);
  if (jobsError) throw jobsError;
  let stagingObjects = 0;
  let partialChats = 0;
  let failed = 0;

  const listTree = async (bucket: string, prefix: string, depth = 0): Promise<string[]> => {
    if (depth > 4) throw new Error("backup_restore_cleanup_depth_exceeded");
    const found: string[] = [];
    for (let offset = 0; offset < 12000; offset += 1000) {
      const { data, error } = await admin.storage.from(bucket).list(prefix, { limit: 1000, offset });
      if (error) throw error;
      const rows = data ?? [];
      for (const item of rows) {
        const name = String(item.name ?? "");
        if (!name || name.includes("/") || name.includes("\\") || name === "." || name === "..") continue;
        const path = `${prefix}/${name}`;
        if (item.id == null) found.push(...await listTree(bucket, path, depth + 1));
        else found.push(path);
      }
      if (rows.length < 1000) break;
    }
    return found;
  };

  for (const job of jobs ?? []) {
    const userId = String(job.user_id ?? "");
    const restoreId = String(job.restore_id ?? "");
    if (!/^[0-9a-f-]{36}$/i.test(userId) || !/^[0-9a-f-]{36}$/i.test(restoreId)) { failed++; continue; }
    try {
      const partial = await admin.from("chats").select("id")
        .eq("created_by", userId).eq("backup_restore_id", restoreId).eq("is_backup_archive", true);
      if (partial.error) throw partial.error;
      const chatIds = (partial.data ?? []).map((row: any) => String(row.id)).filter((id: string) => /^[0-9a-f-]{36}$/i.test(id));
      const storagePaths = new Set<string>();
      for (const chatId of chatIds) {
        for (const path of await listTree("pulse-media", chatId)) storagePaths.add(path);
      }
      if (chatIds.length) {
        const messages = await admin.from("messages").select("id").in("chat_id", chatIds).limit(100000);
        if (messages.error) throw messages.error;
        const messageIds = (messages.data ?? []).map((row: any) => String(row.id));
        for (let offset = 0; offset < messageIds.length; offset += 100) {
          const slice = messageIds.slice(offset, offset + 100);
          const attachments = await admin.from("message_attachments").select("storage_path").in("message_id", slice).limit(100000);
          if (attachments.error) throw attachments.error;
          for (const row of attachments.data ?? []) if (typeof row.storage_path === "string") storagePaths.add(row.storage_path);
        }
      }
      const paths = [...storagePaths].filter((path) => path && !path.startsWith("/") && !path.split("/").some((part) => !part || part === "." || part === ".."));
      for (let offset = 0; offset < paths.length; offset += 100) {
        const { error } = await admin.storage.from("pulse-media").remove(paths.slice(offset, offset + 100));
        if (error) throw error;
      }
      if (chatIds.length) {
        const { error } = await admin.from("chats").delete().in("id", chatIds);
        if (error) throw error;
        partialChats += chatIds.length;
      }
      const staging = await listTree("pulse-backup-staging", `${userId}/${restoreId}`);
      for (let offset = 0; offset < staging.length; offset += 100) {
        const batch = staging.slice(offset, offset + 100);
        const { error } = await admin.storage.from("pulse-backup-staging").remove(batch);
        if (error) throw error;
        stagingObjects += batch.length;
      }
      const { error: updateError } = await admin.from("account_backup_restore_jobs").update({
        status: "failed", error_code: "restore_staging_expired", updated_at: new Date().toISOString(),
      }).eq("user_id", userId).eq("restore_id", restoreId);
      if (updateError) throw updateError;
    } catch (error) {
      failed++;
      const message = error instanceof Error ? error.message : "backup_restore_cleanup_failed";
      await admin.from("account_backup_restore_jobs").update({ error_code: message.slice(0, 120), updated_at: new Date().toISOString() })
        .eq("user_id", userId).eq("restore_id", restoreId);
    }
  }
  return { jobs: (jobs ?? []).length, stagingObjects, partialChats, failed };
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
    const backupRestores = await cleanStaleBackupRestores(20);
    const [
      { data: staleCalls, error: staleCallError },
      { data: staleGroupParticipants, error: staleGroupError },
    ] = await Promise.all([
      admin.rpc("pulse_sweep_stale_call_sessions", { p_limit: 500 }),
      admin.rpc("pulse_sweep_stale_group_call_participants", { p_limit: 1000 }),
    ]);
    if (staleCallError) throw staleCallError;
    if (staleGroupError) throw staleGroupError;
    const [
      { data: expiredLocations, error: locationPurgeError },
      { data: expiredPairings, error: pairingPurgeError },
      { data: miniAppArtifacts, error: miniAppPurgeError },
      { data: botWindows, error: botWindowPurgeError },
    ] = await Promise.all([
      admin.rpc("pulse_purge_expired_live_locations"),
      admin.rpc("pulse_purge_expired_device_pairings"),
      admin.rpc("pulse_purge_mini_app_artifacts"),
      admin.rpc("pulse_purge_bot_api_windows"),
    ]);
    if (locationPurgeError) throw locationPurgeError;
    if (pairingPurgeError) throw pairingPurgeError;
    if (miniAppPurgeError) throw miniAppPurgeError;
    if (botWindowPurgeError) throw botWindowPurgeError;
    return json({ expired_messages_deleted: Number(expiredCount ?? 0), expired_backup_restore_staging: backupRestores, scheduled_claimed: (dueRows ?? []).length, scheduled_sent: sent, scheduled_failed: failed, scheduled_retried: retried, expired_media: media, stale_call_sessions_closed: Number(staleCalls ?? 0), stale_group_call_participants_closed: Number(staleGroupParticipants ?? 0), expired_live_location_sessions: Number(expiredLocations ?? 0), expired_device_pairings: Number(expiredPairings ?? 0), expired_mini_app_artifacts: Number(miniAppArtifacts ?? 0), expired_bot_api_windows: Number(botWindows ?? 0) });
  } catch (error) {
    const message = error instanceof Error ? error.message : "maintenance_failed";
    return json({ error: "maintenance_failed", message: message.slice(0, 240) }, 500);
  }
});
