// Public HTML page for a Pulse channel. The RPC only returns public channels.
const projectUrl = Deno.env.get("SUPABASE_URL") ?? "";
const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY") ?? "";
const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

function escapeHtml(value: unknown): string {
  return String(value ?? "").replace(/[&<>"']/g, (char) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  }[char] ?? char));
}

Deno.serve(async (req) => {
  if (!projectUrl || !anonKey) return new Response("Server is not configured", { status: 503 });
  const id = new URL(req.url).searchParams.get("id") ?? "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(id)) return new Response("Invalid channel id", { status: 400 });

  const rpcHeaders: Record<string, string> = { apikey: anonKey, "Content-Type": "application/json" };
  // Legacy anon keys are JWTs; modern publishable keys are API keys and must not
  // be sent as an Authorization bearer token.
  if (anonKey.startsWith("eyJ")) rpcHeaders.Authorization = `Bearer ${anonKey}`;
  const rpc = await fetch(`${projectUrl.replace(/\/$/, "")}/rest/v1/rpc/public_channel_web_page`, {
    method: "POST",
    headers: rpcHeaders,
    body: JSON.stringify({ p_channel_id: id }),
  });
  if (!rpc.ok) return new Response(rpc.status === 404 ? "Channel not found" : "Unable to load channel", { status: rpc.status === 404 ? 404 : 502 });
  const channel = await rpc.json();
  if (!channel?.id) return new Response("Public channel not found", { status: 404 });

  const title = escapeHtml(channel.title);
  const description = escapeHtml(channel.description || "Публичный канал Pulse Messenger");
  const posts = Array.isArray(channel.posts) ? channel.posts : [];
  // The bucket is private. A service-role key is used only server-side, after the RPC
  // has positively identified a public channel, to mint short-lived links for its media.
  const mediaPaths = [...new Set(posts.flatMap((post: any) => Array.isArray(post.media_items)
    ? post.media_items.map((item: any) => String(item.path ?? "")).filter((path: string) => path.length > 0)
    : []))];
  const signedMedia = new Map<string, string>();
  if (mediaPaths.length && !serviceRoleKey) return new Response("Public media signing is not configured", { status: 503 });
  if (mediaPaths.length && serviceRoleKey) {
    const sign = await fetch(`${projectUrl.replace(/\/$/, "")}/storage/v1/object/sign/pulse-channel-media`, {
      method: "POST",
      headers: { apikey: serviceRoleKey, Authorization: `Bearer ${serviceRoleKey}`, "Content-Type": "application/json" },
      body: JSON.stringify({ expiresIn: 3600, paths: mediaPaths }),
    });
    if (sign.ok) {
      const entries = await sign.json();
      for (const entry of (Array.isArray(entries) ? entries : [])) {
        if (entry?.path && entry?.signedURL) {
          const signed = String(entry.signedURL);
          const storageBase = `${projectUrl.replace(/\/$/, "")}/storage/v1`;
          const absolute = signed.startsWith("http") ? signed
            : signed.startsWith("/storage/v1/") ? `${projectUrl.replace(/\/$/, "")}${signed}`
            : signed.startsWith("/") ? `${storageBase}${signed}`
            : `${storageBase}/${signed}`;
          signedMedia.set(String(entry.path), absolute);
        }
      }
    }
  }
  const cards = posts.map((post: any) => {
    const media = Array.isArray(post.media_items) ? post.media_items.map((item: any) => {
      const url = signedMedia.get(String(item.path ?? ""));
      if (!url) return "";
      if (String(item.mime_type ?? "").startsWith("image/")) return `<img class="media" loading="lazy" src="${escapeHtml(url)}" alt="Медиа публикации">`;
      if (String(item.mime_type ?? "").startsWith("video/")) return `<video class="media" controls preload="metadata" src="${escapeHtml(url)}"></video>`;
      return "";
    }).join("") : "";
    return `<article><div class="date">${escapeHtml(String(post.created_at ?? "").replace("T", " ").slice(0, 16))} · ${Number(post.views ?? 0)} просмотров</div><p>${escapeHtml(post.body).replace(/\n/g, "<br>")}</p>${media}</article>`;
  }).join("\n") || `<p class="empty">Пока нет публикаций.</p>`;

  const html = `<!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="description" content="${description}"><meta property="og:type" content="website"><meta property="og:title" content="${title} — Pulse Messenger"><meta property="og:description" content="${description}"><title>${title} — Pulse Messenger</title><style>
    :root{color-scheme:light}*{box-sizing:border-box}body{margin:0;background:#f4f6fb;color:#172033;font:16px/1.55 system-ui,-apple-system,Segoe UI,sans-serif}.wrap{max-width:760px;margin:0 auto;padding:32px 16px}.hero,article{background:white;border:1px solid #e6eaf2;border-radius:20px;padding:22px;margin-bottom:14px}.brand{font-size:12px;letter-spacing:.12em;text-transform:uppercase;color:#64748b;font-weight:700}.hero h1{margin:8px 0;font-size:30px;line-height:1.2}.meta,.date{color:#64748b;font-size:13px}.description{white-space:pre-wrap}.media{display:block;width:100%;max-height:520px;object-fit:contain;background:#f1f5f9;border-radius:14px;margin-top:12px}.empty{color:#64748b}a{color:#315ee8}</style></head><body><main class="wrap"><header class="hero"><div class="brand">Pulse Messenger · Канал</div><h1>${title}</h1><p class="description">${description}</p><div class="meta">${escapeHtml(channel.owner_name)} · ${Number(channel.followers_count ?? 0)} подписчиков</div></header>${cards}<footer class="meta">Публичная страница канала Pulse Messenger</footer></main></body></html>`;
  return new Response(html, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "public, max-age=60", "X-Content-Type-Options": "nosniff" } });
});
