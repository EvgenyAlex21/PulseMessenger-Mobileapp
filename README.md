# Pulse Messenger — Android 1.0.0

**Актуальная версия исходников:** `1.0.0` (`versionCode 92`). Kotlin + Jetpack Compose, Supabase backend, Media3, Stripe integrations, experimental OpenMLS core. This release adds gated MLS release/recovery evidence, self-service ads campaign UI/API, double-entry wallet foundations (disabled), an offline recommender trainer, Mini App version/review APIs and operations/support endpoints. **It does not activate production E2E, wallet movement or a production ML recommender.**

## 1.0.0 — MLS release gates, recovery envelopes, advertising, wallet foundations, ML pipeline, Mini Apps and operations

- **MLS / identity:** added immutable release attestation v2 requiring native/RFC 9420/JNI/Android/storage/rekey/media/push/forward-secrecy/audit evidence; activation remains fail-closed. Added encrypted recovery-envelope helper and AAL2-bound server metadata, but no OpenMLS state exporter/importer or production native bridge.
- **Advertising:** added campaign/creative/review/report APIs, Stripe prepaid top-up and server-side impression idempotency. Business Suite now has a basic self-service Ads tab (campaigns, text creatives, submit for review, state changes and reports). Live billing, image/video creative ingestion, policy staffing and independent invalid-traffic acceptance remain external.
- **Wallet:** added a double-entry immutable ledger, deferred balance constraint, AAL2 database guard, transfer/escrow/dispute contracts and service-role runtime gate. All wallet feature flags are false by default; no live wallet launch or withdrawals.
- **Recommendations:** added model registry/experiments, privacy-reviewed feature allowlist, rate-limited feedback and `tools/train_recommendation_model.py` for offline group-heldout training/evaluation. No real Pulse production model is shipped; anti-gaming approval and model promotion remain false.
- **Mini Apps:** added hash-bound manifest versions, developer/report APIs and hardened Android WebView settings. This is not a dedicated OS UID/process sandbox and does not provide universal Mini App payments or a fully staffed marketplace.
- **Operations:** added support/incident/SLO/on-call/abuse contracts, signed monitor ingestion, idempotent retry and alert webhook dispatch plus ops-admin API. No monitoring vendor, pager or staffed 24/7 rotation is configured by source code alone.

**Migration:** `backend/migrations/20261228290000_mls_recovery_ads_wallet_ml_miniapps_ops.sql`. **New/updated Edge Functions:** see `DEPLOY_1.0.0.md`.

**Validation:** see `RELEASE_VALIDATION_1.0.0.md`. Android Gradle/Kotlin, Rust/Cargo, PostgreSQL staging, Deno runtime, Stripe live test and physical device acceptance are not claimed.

Documents: `SCOPE_IMPLEMENTATION_1.0.0.md`, `E2E_PRODUCTION_BLOCKERS_1.0.0.md`, `ML_SMOKE_TEST_1.0.0.md`, `ACCEPTANCE_1.0.0.md`, `RELEASE_VALIDATION_1.0.0.md`, `REMAINING_ROADMAP_1.0.0.md`, `DEPLOY_1.0.0.md`.

---


# Pulse Messenger — Android 4.59.0

**Актуальная версия исходников:** `4.59.0` (`versionCode 90`). Kotlin + Jetpack Compose, Supabase backend, Media3 playback service, experimental OpenMLS Rust core (not a production message cipher).

## 4.59.0 — Live location, stickers, Clips, Music and cloud scheduled messages

- **Live location:** explicit opt-in route recording, GPS + Network provider attempts, encrypted Android Keystore recovery state, `START_STICKY`, configurable session length up to 24 hours, up to 6,000 route points (15-second sampling), full route retention until 24 hours after session end. A 24-hour session may still be interrupted by Android force-stop, permission revocation, Doze or OEM background policy.
- **Stickers/GIF:** retained user packs/catalog/favorites/recent/sticker reactions and Tenor search. Video stickers can be trimmed on a timeline to 1–8 seconds and exported as square H.264/AAC MP4 (maximum 5 MiB). This is not a frame/keyframe editor for animated GIF/WebP. Tenor still requires provider key/quota and deployed Edge Function.
- **Clips:** added watch-session idempotency, completion/skip signals, a bounded heuristic ranking using engagement, watch ratio, skips, following and recency, own-creator analytics, caption edits, and 100-row composite-cursor author pagination. It is not a trained ML recommendation system or an advertising platform.
- **Music:** playback is owned by Media3 `MediaSessionService` with system controls and background lifecycle. User-owned/permitted audio can be downloaded to app-private offline cache (100 MiB per track, 2 GiB total). Offline cache is private app storage, not DRM. There is no licensed commercial catalog, royalty accounting, verified artist system, licensed lyrics provider or production recommendation engine.
- **Scheduled messages:** cloud queue is now the default and is shared via server state; create/list/edit/cancel are available. Plaintext body is server-stored while pending, with explicit disclosure, and cloud mode is blocked for MLS/E2E chats. MLS activation invalidates pending plaintext schedules and wipes the duplicate body. Local encrypted WorkManager queue remains as an optional single-device fallback. Cloud delivery requires deployed `message-maintenance` and trusted cron with `PULSE_MAINTENANCE_SECRET`; recurring schedules are not supported.

**Migrations:** `20261228250000_live_route_clips_music_schedule.sql`, `20261228260000_media_creator_and_schedule_maturity.sql`. **Updated Edge Function:** `message-maintenance`.

**Validation:** `tools/validate_release_4_59.py` — static checks only. Full Gradle/Kotlin build was attempted using `./gradlew --offline :app:compileDebugKotlin` but the wrapper failed to resolve `services.gradle.org`; no Android device, Supabase staging, PostgreSQL, or Deno runtime acceptance is claimed. See `ACCEPTANCE_4.59.0.md` and `RELEASE_VALIDATION_4.59.0.md`.

Documents: `SCOPE_IMPLEMENTATION_4.59.0.md`, `ACCEPTANCE_4.59.0.md`, `RELEASE_VALIDATION_4.59.0.md`, `REMAINING_ROADMAP_4.59.0.md`, `DEPLOY_4.59.0.md`.

---

# Pulse Messenger — Android 4.58.0

**Актуальная версия исходников:** `4.58.0` (`versionCode 89`). Kotlin + Jetpack Compose, Supabase backend, Stripe Checkout/Connect, experimental OpenMLS Rust core (not a production message cipher).

## 4.58.0 — linked-device encrypted state sync, expanded Bot API, Mini App catalog and Communities hierarchy

- **Связанные устройства:** добавлен полный цикл encrypted envelope для поддерживаемых состояний Android-клиента. Для обмена используется отдельная пара P-256 ECDH на каждую установку; закрытый ключ создаётся в Android Keystore (API 31+) или хранится в AES-GCM-обёртке под Keystore на Android 7–11. Ключ синхронизации подписывается ECDSA device-proof key, fingerprint и подписи проверяются Edge Function и клиентами. Стороны используют ECDH → HKDF-SHA256 → AES-256-GCM с AAD, привязывающим аккаунт, отправителя, получателя, вид данных и ревизию. Добавлены серверные inbox/outbox, ACK по ID неизменяемого конверта, polling/повторная обработка, синхронизация настроек уведомлений/quiet hours и локальных черновиков с конфликтобезопасным слиянием. Отзыв linked-device закрывает доступ через регулярную проверку активной сессии и закрытие Realtime-сокета.
- **Bot API:** добавлены inline query/answer, callback query/answer, inline keyboard в сообщениях, одноразовые callback answers, webhook enqueue для всех updates, team roles (manager/developer/analyst), owner-only управление составом команды и аналитика. Командные роли фактически ограничивают RPC: manager/developer могут менять конфигурацию и разрешения бота при наличии прав администратора соответствующего чата/канала; analyst имеет доступ только к аналитике; владелец управляет токеном и командой.
- **Mini Apps:** расширена карточка/регистрация приложения метаданными издателя, privacy policy, terms и icon URL; добавлен поиск публичного каталога. Перед запуском показываются издатель, scopes и политика; сохраняется явное согласие. WebView ограничивает origin, file/content access, third-party cookies, mixed content, popups и небезопасные SSL-сценарии; токен запуска не передаётся в URL path/query и удаляется из fragment после bootstrap.
- **Communities:** добавлена древовидная структура с одним родителем и ограничением глубины 8, предотвращением циклов и сериализацией изменений дерева. Эффективные роли наследуются от родителей (owner/admin → admin, member → member), прямая роль дочернего сообщества имеет приоритет. Переподключение дерева пересчитывает grants в группах/каналах; выход снимает только grants, не покрываемые другой ветвью или прямым членством. Добавлены управление прямыми участниками/ролями и аудит событий сообществ, участников, групп и каналов.
- **Staging acceptance:** добавлен `tools/run_two_device_staging_acceptance.py` для установки APK на два авторизованных Android-устройства, запуска приложения, сбора скриншотов/logcat и операторской проверки 14 сценариев разделов 3.8–3.11 и предыдущих 3.4/3.5/3.7. Runner был запущен в текущей среде, но завершился `NOT RUN`: `adb` не установлен и физические устройства недоступны. Это не считается успешной приёмкой.

**Критические границы:** linked-device bootstrap по QR по-прежнему требует, чтобы целевое устройство сначала вошло в тот же аккаунт; обмениваются только настройки уведомлений/quiet hours и локальные черновики, не весь кэш, медиа, история офлайн-очереди, Passkeys/Auth secrets или MLS identity/epoch keys. MLS E2E и multi-device rekey не реализованы. Bot API остаётся собственным ограниченным API, а не совместимым клоном Telegram Bot API; нет общеплатформенного каталога/платежей и полной экосистемы разработчика. Mini Apps не запускаются в отдельном OS-процессе, политика изоляции ограничена WebView; нет полноценного marketplace review/settlement. Communities ограничены глубиной 8 и одним родителем; нет сложной организации с множественным наследованием ролей, глобальных compliance policy и масштабной аналитики.

**Статус проверки:** статические проверки исходников и Python syntax check — см. `RELEASE_VALIDATION_4.58.0.md`. Полная Gradle-сборка, JUnit/instrumentation, применение миграции к staging Supabase, Deno runtime tests и физическая двухустройственная приёмка НЕ выполнены в этой среде. Не объявлять релиз production-ready до выполнения `STAGING_TWO_DEVICE_ACCEPTANCE_4.58.0.md`.

Документы: `SCOPE_IMPLEMENTATION_4.58.0.md`, `ACCEPTANCE_4.58.0.md`, `RELEASE_VALIDATION_4.58.0.md`, `REMAINING_ROADMAP_4.58.0.md`, `STAGING_TWO_DEVICE_ACCEPTANCE_4.58.0.md`. Новая миграция: `20261228240000_linked_devices_bots_miniapps_communities_v2.sql`. Обновлённые Edge Functions: `linked-device`, `bot-api`.

---

# Pulse Messenger — Android 4.57.0

**Актуальная версия исходников:** `4.57.0` (`versionCode 88`). Kotlin + Jetpack Compose, Supabase backend, Stripe Checkout/Connect, experimental OpenMLS Rust core (not a production message cipher).

## 4.57.0 — backup integrity, call liveness and View-once lease recovery

- **Backup/restore:** `.pulsebackup` remains a password-encrypted streaming AES-GCM container. The inner archive is bounded to 16 MiB of JSON metadata, 10,000 media objects, 32 MiB per object and 2 GiB total media. New archives store SHA-256 per media object; the client verifies ZIP inventory, duplicate names, path traversal, declared size and hash before staging, and the server verifies the staged object hash again before copying into the imported archive. Restore jobs are atomically claimed; partial archive rows are cleaned on retry, pre-restore staging uploads can be aborted, and abandoned failed/started staging folders are cleaned by the maintenance function after 48 hours. Call history is preserved as inert entries in a read-only archive without SDP/ICE/LiveKit tokens. Original user identity and active MLS key material are not transferred.
- **Calls:** authenticated 1:1 and LiveKit group participants heartbeat every 20 seconds. Server maintenance marks unanswered `ringing` calls `missed` 75 seconds after creation (even if the caller still heartbeats), ends `accepted` calls after 75 seconds without heartbeat, removes stale group-call participants after 90 seconds, and ends empty rooms. A per-chat database lock serializes call creation against MLS activation. 1:1 and group calls are denied for MLS-active chats until a separately verified E2E media design exists; an authoritative heartbeat denial ends the local call UI.
- **View-once / TTL:** viewing uses a 90-second lease and random fencing token. Failed downloads can release the exact lease; abandoned claims become retryable after expiry. New clients stream the media through the authenticated `view-once-media` Edge Function from private Storage, with a preflight expected-size check and a 30 MiB streaming bound, rather than receiving a reusable signed Storage URL. The client verifies the complete Content-Length and commits the receipt only after Coil confirms an image load, Media3 renders a video frame, or audio playback begins. Plaintext temp data is deleted on dismissal/background and the viewer sets Android `FLAG_SECURE`. Server cleanup still follows expiry/all-recipient completion.
- **Operational boundaries:** the `message-maintenance` Edge Function must be scheduled with `PULSE_MAINTENANCE_SECRET`; the new migration must be applied; the `view-once-media` Edge Function must be deployed with JWT verification. TURN and LiveKit secrets must be configured separately.

**Not delivered:** complete account identity transfer, active MLS chats/keys restore, production E2E audio/video, multi-region LiveKit failover or in-room migration, independent network soak/device/NAT testing, guaranteed deletion from external cameras/rooted devices, or proof of exactly-once visual consumption across every process-crash timing window. The imported archive remains read-only. Source checks are not live production acceptance.

Documents: `SCOPE_IMPLEMENTATION_4.57.0.md`, `ACCEPTANCE_4.57.0.md`, `RELEASE_VALIDATION_4.57.0.md`, `REMAINING_ROADMAP_4.57.0.md`. New migration: `20261228230000_backup_calls_viewonce_reliability.sql`. Updated Edge Functions: `account-management`, `message-maintenance`, `start-group-call`, `livekit-token`; new Edge Function: `view-once-media`.

---

# Pulse Messenger — Android 4.56.0

**Актуальная версия исходников:** `4.56.0` (`versionCode 87`). Kotlin + Jetpack Compose, Supabase backend, Stripe Checkout/Connect, experimental OpenMLS Rust core (not yet a production message cipher).

## 4.56.0 — Auth hardening, E2E-safe client boundaries and offline queue safety

- Auth: phone OTP explicitly separates sign-in (`create_user=false`) from registration (`create_user=true`); email/OAuth/recovery callbacks are restricted to the two app callback URIs. Supabase session parsing checks JWT subject and expiry against the user returned by Auth. The encrypted session store uses a versioned AES-GCM envelope with AAD and migrates legacy ciphertext.
- OAuth: PKCE verifier is one-time, encrypted with Android Keystore and expires after five minutes. MFA verifies Supabase `aal2` before protected actions; server-side functions/migrations and provider secrets still require deployment and live acceptance.
- E2E safety: the current Android binary is explicitly not an MLS-capable E2E client. If the server marks a conversation `active`, ordinary text/media sends, message mutations, history reads, topic reads, view-once access and live-location operations are blocked. Inbox previews are served by a server RPC that excludes active E2E conversations; global-search wrappers suppress message/attachment snippets from those chats. Previously cached chat bodies and corresponding media cache entries are purged before background hydration.
- Offline: encrypted outbox content is account/purpose bound using AES-GCM AAD; attachment envelopes are versioned and account/message bound. Existing v1 queue records remain readable and are migrated when rewritten. History sync uses `(created_at, message_id)` keyset cursors to avoid skipping messages that share a timestamp. Cache stays bounded and device-local.
- E2E-blocked outbox entries never auto-resume as plaintext after an E2E state change. This prevents a downgrade from silently sending queued plaintext. They require explicit resolution; there is no automatic conversion to MLS ciphertext.

**Critical boundary:** this release does not complete production MLS E2E. No Android JNI/UniFFI bridge, durable audited OpenMLS `StorageProvider`, complete KeyPackage/Welcome/Proposal/Commit lifecycle, mandatory encrypted send/receive/media pipeline, multi-device key agreement, identity verification UI, per-epoch crypto-erasure proof or independent cryptographic audit has been delivered. The server-side activation attestation gate remains fail-closed. TLS and local AES-GCM do not make a chat E2E-encrypted.

**External configuration:** SMTP, SMS provider, Google/Apple OAuth credentials, WebAuthn RP/origin/asset links, Supabase migrations and Edge Functions, Firebase configuration and live service acceptance remain deployment tasks. This ZIP contains no production secrets. Offline sync is an Android-local bounded cache/outbox, not a fully replicated cross-platform database; WorkManager scheduling is best-effort under Android background restrictions.

Documents: `SCOPE_IMPLEMENTATION_4.56.0.md`, `ACCEPTANCE_4.56.0.md`, `RELEASE_VALIDATION_4.56.0.md`, `REMAINING_ROADMAP_4.56.0.md`, `E2E_READINESS_4.56.0.md`, `AUTH_ANDROID_SETUP.md`. New migration: `20261228220000_auth_e2e_inbox_preview_and_safe_offline.sql`.

---

# Pulse Messenger — Android 4.55.0

**Актуальная версия исходников:** `4.55.0` (`versionCode 86`). Kotlin + Jetpack Compose, Supabase backend, Stripe Checkout/Connect, experimental OpenMLS Rust crate.

## 4.55.0 — media hardening, forum controls, moderation traceability and search indexing

- Media upload now resolves generic/missing MIME types from filename extensions, reads unknown-size URI streams with a hard bound and enforces a 30 MiB client upload ceiling for a file or album. The preparation pipeline remains dependent on Android/Media3 decoders and does not promise universal codec/container compatibility.
- Group topic preferences now include all/mentions/muted notifications, per-user pinning and unread counts. Topics support rename/description edits for owners/admins, read markers and loading older messages; the push function applies topic preferences.
- Group reports now store a moderator review note, display it on subsequent review and append the decision/comment to the group admin-action log.
- Global search now combines PostgreSQL `simple` full-text GIN indexes with the existing trigram/substring search. Private OCR/transcription search is indexed while retaining current-user and chat-membership checks.

**Important boundaries:** this release does not add production E2E, full cryptographic key sync, iOS/Desktop/Web clients or an absolute delivery guarantee. It does not implement every media codec, enterprise-scale organization moderation, the complete Telegram forum feature set or a global cloud index with complete coverage of millions of messages. Search returns only accessible and indexed data; OCR results exist only where extracted text was saved. The client 30 MiB check must be aligned with Supabase Storage and deployment limits.

Documents: `SCOPE_IMPLEMENTATION_4.55.0.md`, `ACCEPTANCE_4.55.0.md`, `RELEASE_VALIDATION_4.55.0.md`, `REMAINING_ROADMAP_4.55.0.md`. New migrations: `20261228210000_global_search_full_text_indexes.sql`, `20261228211000_group_forum_preferences_and_read_state.sql`, `20261228212000_group_report_review_notes.sql`.

# Pulse Messenger — Android 4.54.0

**Актуальная версия исходников:** `4.54.0` (`versionCode 85`). Kotlin + Jetpack Compose, Supabase backend, Stripe Checkout/Connect, experimental OpenMLS Rust crate.

## 4.54.0 — business workspace, commerce, analytics and history import

- Business profile, 7-day schedule, product catalogue, team roles, quick/auto replies, labels, operator assignments and visible assignment queue, approved templates, scoped Business API with durable `Idempotency-Key` sends, and signed CRM webhook delivery.
- Server-priced business purchases/subscriptions, creator tips/tiers, Stripe Connect Express onboarding and paid channel subscriptions with server-enforced channel membership.
- Permission-checked business/channel/community/creator analytics with daily series, acquisition attribution, cohort retention and CSV export.
- Import of Telegram Desktop JSON, WhatsApp text and VK JSON archives into isolated read-only backup chats; reply/reaction/media mapping is preserved where present in the export.
- New paid-channel subscription migration prevents normal join and invite RPCs from bypassing the paywall.

**Important boundaries:** this is source implementation, not a production-accepted release. Apply timestamped Supabase migrations and configure Stripe/CRM secrets before using these features. No custodial wallet or arbitrary balance transfer is included. History imports remain read-only and do not recreate source accounts as Pulse identities. Full Android Gradle build, PostgreSQL deployment, Deno integration and live Stripe acceptance were not run in the authoring environment.

Documents: `BUSINESS_COMMERCE_ANALYTICS_HISTORY_4.54.0.md`, `ACCEPTANCE_4.54.0.md`, `RELEASE_VALIDATION_4.54.0.md`, `REMAINING_ROADMAP_4.54.0.md`. The final Business API idempotency migration is `20261228200000_business_api_idempotency_and_assignment_queue.sql`.

# Pulse Messenger — Android 4.53.0

**Актуальная версия исходников:** `4.53.0` (`versionCode 84`). Kotlin + Jetpack Compose, Supabase backend, experimental OpenMLS Rust crate.

Pulse Messenger объединяет личные и групповые чаты, сообщения и медиа, поиск, каналы вещания, социальную ленту, истории, контакты, звонки, уведомления, сообщества и платформенные инструменты.

## 4.53.0 — stickers/GIF, creator clips, music, scheduled messages and app lock

- Расширен стикерный сценарий: редактор и предпросмотр, центрирование статических изображений в 512×512 WebP, emoji, редактирование/удаление паков и стикеров, GIF search через Tenor, sticker reactions. Установленные паки/избранное/недавние хранятся на сервере и синхронизируются по аккаунту.
- Добавлена серверно-фильтруемая страница автора коротких видео (`list_social_author_clips_v2`): показываются только публикации, доступные текущему зрителю. Вертикальная лента, редактор клипов до 90 секунд, счётчики просмотров и модерация уже были в 4.52.
- Добавлена пользовательская музыкальная библиотека: собственные загрузки, добровольная публикация в каталоге, поиск по названию/исполнителю/альбому, избранное, плейлисты и Media3 queue с перемоткой, предыдущим/следующим треком, shuffle и repeat.
- Добавлено расписание отправки на текущем устройстве: зашифрованная Android Keystore очередь, WorkManager, выбор времени, редактирование/отмена и статусы. В WorkManager передаётся только UUID; отправка повторно проверяет аккаунт. E2E-чат не отправляется через plaintext fallback. Очередь не синхронизируется на другое устройство.
- Добавлена блокировка Pulse по PIN и системной биометрии/device credential, progressive retry delay, lock при уходе в фон, скрытые чаты и маскировка уведомлений. Скрытие и notification privacy — пользовательские настройки чата с offline sync.

**Границы:** музыкальный каталог состоит из пользовательских аудиофайлов, доступных владельцу или добровольно опубликованных; лицензированный коммерческий каталог, DRM и background MediaSession playback не включены. Запланированные сообщения хранятся локально. Скрытые чаты используют общий app PIN, а не отдельный PIN для каждого чата. `FLAG_SECURE` не защищает от съёмки экрана внешним устройством. Новая миграция creator clips и предыдущие migrations должны быть применены в правильном порядке. Android Gradle compile не выполнился: `services.gradle.org` DNS недоступен; Supabase staging и physical-device acceptance не проводились.

Документы: `MEDIA_LIBRARY_4.53.0.md`, `ACCEPTANCE_4.53.0.md`, `RELEASE_VALIDATION_4.53.0.md`, `REMAINING_ROADMAP_4.53.0.md`.

## 4.52.0 — linked devices, bots, Mini Apps, communities, live location, view-once

- Добавлена QR-привязка уже авторизованной установки с серверным одноразовым секретом, подписанным подтверждением старого устройства и reject/revoke маршрутами. Новый device heartbeat раз в пять минут; отзыв linked device удаляет Supabase Auth session. Новый session/AAL2 gate блокирует последующие PostgREST/Storage запросы от отозванной сессии.
- История чатов и вложения продолжают синхронизироваться через облачные таблицы и Storage. ECDSA installation key используется только для подписи/управления, не для шифрования. Полный local-draft/settings/media-index перенос и device-to-device secret/MLS key agreement пока не завершены.
- Добавлена платформа ботов с one-time hashed token, групповыми/канальными правами, `/start`, `/help`, command menu, Bot API, polling, webhook retries, групповой/канальной membership update queue и точным webhook host allowlist.
- Добавлены Mini Apps с HTTPS origin, ограниченными scopes, consent dialog, коротким revocable launch grant, отдельным API rate limit, strict Origin validation и origin-restricted WebView. Payments не включены.
- Добавлены Community containers для групп и каналов, публичный поиск/вступление, private invite, объявляющие каналы и unlink без удаления членства, полученного из другого источника.
- Добавлен live-location foreground service с notification, ограниченным сроком, групповой картой и очисткой просроченных точек.
- Усилена View-once интеграция: multi-recipient cleanup, ephemeral viewer без Coil cache, FLAG_SECURE и завершение lease при закрытии/уходе приложения в фон.

**Критический статус:** source workflows and server migrations are included, but they are not production-complete until Supabase staging and physical Android acceptance pass. Full local/device cryptographic sync, full Telegram Bot API, formal Mini App process sandbox/payments and nested communities remain on the roadmap. Android Gradle compile could not start because `services.gradle.org` DNS resolution failed in the authoring environment. Do not market View-once as impossible to copy or linked-device signing keys as E2E keys. Details: `PLATFORM_FEATURES_4.52.0.md`, `BOT_API_4.52.0.md`, `ACCEPTANCE_4.52.0.md`, `RELEASE_VALIDATION_4.52.0.md`, `REMAINING_ROADMAP_4.52.0.md`.

## 4.51.0 — TOTP MFA, AAL2 enforcement и security boundaries

- Добавлена TOTP enrolment UI с локальным QR, challenge/verify и получением новой Supabase-сессии с подписанным `aal=aal2`.
- Вход с восстановленной или новой сессией теперь проходит общий MFA gate до отображения `MessengerApp`; при ошибке списка факторов доступ закрывается.
- Поддерживаются существующие verified TOTP и phone MFA factors; можно добавить несколько TOTP factors и завершить pending enrollment.
- Добавлена SQL-миграция с conditional AAL2 helper, restrictive policies для всех текущих public ordinary/partitioned tables, DML trigger guards для ordinary tables/leaf partitions, Storage policy и PostgREST pre-request hook для SECURITY DEFINER RPC. Существующий hook не перезаписывается. Для новых public tables в будущих миграциях нужно отдельно устанавливать такую же AAL2 policy/trigger.
- Добавлен отдельный серверный MFA guard для семи пользовательских Edge Functions, работающих с `service_role`; вызов выполняется после верификации Bearer JWT через `auth.getUser()`. Deno regression tests включены.
- E2E activation остаётся fail-closed. В этой версии нет производственного OpenMLS StorageProvider, JNI/UniFFI bridge, native Android libraries, MLS send/receive integration, media encryption или per-epoch crypto-erasure.

**Критический статус:** клиентский MFA-поток, SQL policy и исходники AAL2 guard реализованы; статические проверки 59/59, Kotlin MFA policy 4/4 и локальный Edge guard smoke 10/10 пройдены, но миграция и Edge Functions не развернуты и не приняты в Supabase staging; live TOTP/AAL2 acceptance ещё не выполнены. Если у проекта уже есть `pgrst.db_pre_request`, его нужно объединить с `public.pulse_mfa_pre_request()` по инструкции. Production WebAuthn не проверен на вашем RP domain/release certificate/device. Версию 4.51.0 нельзя называть E2E-мессенджером. Детали: `MFA_TOTP_AAL2_4.51.0.md`, `backend/tests/mfa_totp_aal2_acceptance.md`, `SECURITY_E2E_4.51.0.md`, `MLS_STORAGE_4.51.0.md`, `ACCEPTANCE_4.51.0.md`, `RELEASE_VALIDATION_4.51.0.md`.

## 4.50.0 — Passkeys, session security и MLS vault hardening (исторический релиз)

- Passkey gateway проверяет challenge/key IDs, обязательные поля registration/authentication options и credential response перед verify-запросами; входные JSON ограничены по размеру.
- Friendly name проверяется строго: 1–120 символов без управляющих символов; значение больше лимита не обрезается молча.
- Удаление Passkey подтверждается отдельным диалогом; при удалении последнего ключа пользователь предупреждается о необходимости рабочего fallback-входа. Показывается последнее использование, если его возвращает Supabase.
- В интерфейсе явно указано, что Passkey не означает автоматическую MFA.
- `Transaction` receiver MLS vault привязан к owner thread и времени жизни callback-блока; receiver отключается в `finally` до `endTransaction()`.
- Добавлены unit/instrumentation test sources на input policy Passkey и lifetime/thread-affinity MLS transaction receiver.

**Критические границы:** Supabase Passkeys остаются experimental. Production WebAuthn зависит от домена/RP ID, release signing certificate, Android origin, `assetlinks.json`, настроек Supabase и реальной проверки Credential Manager — они не предоставлены/не проверены здесь. В 4.50.0 TOTP и server-side `aal2` enforcement ещё не были реализованы; добавлены исходниками в 4.51.0, но live acceptance ещё pending. На MLS стороне OpenMLS `StorageProvider`, JNI/UniFFI и forward-secrecy deletion также не завершены; E2E остаётся fail-closed. Подробности: `PASSKEYS_ANDROID_SETUP.md`, `PASSKEYS_SECURITY_4.50.0.md`, `MLS_STORAGE_4.50.0.md`, `SECURITY_E2E_4.50.0.md`, `ACCEPTANCE_4.50.0.md`, `RELEASE_VALIDATION_4.50.0.md`.

## 4.49.0 — account-scoped MLS vault и storage hardening

- Новые записи MLS vault используют отдельный AES-256-GCM ключ Android Keystore для каждого аккаунта; сырой account ID не входит в alias.
- AAD привязывает ciphertext к account/group/type/row и версии формата. Record key хранится только внутри зашифрованного payload.
- Добавлены HMAC-индексы account/type и аутентифицированное `listRecords()` с ограничением 10 000 записей.
- Добавлен `destroyAccountScopedState()`: сначала удаляет account AES alias, затем очищает новые v2-записи аккаунта транзакционно. Потеря ключа при оставшихся строках завершается fail-closed.
- SQLite migration v1→v2 сохраняет старые ciphertext и прежний путь расшифрования; legacy v1 записи не объявляются удалёнными account wipe операцией.
- Добавлены instrumentation test sources на enumeration scoping и изоляцию при account key deletion.

**Критическая граница:** vault пока не реализует `openmls_traits::storage::StorageProvider`, не вызывается OpenMLS и не имеет JNI/UniFFI. Удаление account key не заменяет удаление каждого старого epoch/ratchet secret для forward secrecy. Android SDK instrumentation, Rust тесты и реальные устройства в этой среде не проверены; E2E остаётся fail-closed. Подробности: `MLS_STORAGE_4.49.0.md`, `SECURITY_E2E_4.49.0.md`, `ACCEPTANCE_4.49.0.md`.

## 4.48.0 — MLS Remove Commit regression tests

- Native OpenMLS test suite расширена проверками удаления участника, неактивности удалённого члена, отказа от старой эпохи и продолжения обмена оставшимся участником.
- Это протокольные тесты на in-memory provider, а не Android E2E runtime; JNI/UniFFI, durable StorageProvider и message/media integration отсутствуют.

## 4.47.0 — подтверждение устройств и E2E security gate (3.12)

- Для каждой установки и аккаунта создаётся отдельный ECDSA P-256 proof-of-possession ключ в Android Keystore; приватная часть не экспортируется. Идентификатор установки — случайный UUID в `noBackupFilesDir`, не аппаратный ID.
- Enrollment выполняется через `device-enrollment`: сервер выдаёт короткоживущий challenge, проверяет ECDSA подпись, связывает доказательство с аккаунтом/устройством/публичным ключом и атомарно помечает challenge использованным. Выдача ограничена пятью challenge на установку за пять минут через SQL advisory lock; повторный replay отклоняется.
- В профиле появился список доверенных установок с fingerprint и отзывом других записей. Этот отзыв не завершает Supabase Auth-сеанс; для выхода с устройства используется отдельный раздел «Активные сеансы».
- Новая SQL миграция закрывает прямую клиентскую запись в dormant MLS directory/KeyPackage/event таблицы и требует service-only release attestation для перевода E2E-чата в `active`; одобренные attestations неизменяемы.
- Документы: `SECURITY_E2E_4.47.0.md`, `ACCEPTANCE_4.47.0.md`, `RELEASE_VALIDATION_4.47.0.md`, `backend/tests/device_proof_acceptance_4_47.md`.

**Критическая граница:** 4.47.0 не является E2E-мессенджером. ECDSA-ключ подтверждает только владение установкой при регистрации, но не шифрует сообщения и не является MLS credential. В проекте по-прежнему нет Android JNI/UniFFI OpenMLS bridge, production StorageProvider, MLS send/receive и шифрования media. E2E остаётся fail-closed до реализации этих блоков, runtime acceptance и независимого аудита. Миграция и Edge Function не развёрнуты в Supabase из этой среды.

## 4.46.0 — глобальный поиск (3.11)

- Поиск охватывает сообщения, вложения, чаты, социальные публикации, каналы, сообщения каналов и профили; добавлены фильтр области `in:` и исправлен контракт `p_chat_query` между Android RPC и PostgreSQL.
- Сохранены фильтры по датам, автору, типу сообщения и размеру файла, сортировка, пагинация и recent/saved searches.
- Миграция `20261227160000_global_search_chat_scope_and_indexes.sql` добавляет поддержку chat scope и trigram индексы.

**Граница готовности:** миграция требует staging-проверки; Android Gradle compile не подтверждён в предыдущей среде из-за недоступности Gradle distribution.

## 4.45.0 — Offline, backup/restore и disappearing messages (3.8–3.10)

- Локальная история и inbox сохраняются в AES-GCM кэше с Android Keystore; WorkManager дозагружает bounded pages, а медиа при включённой автозагрузке хранится как AES-GCM ciphertext.
- Outbox расширен идемпотентными операциями и revision conflict handling для сообщений, настроек чата, участников/ролей/прав группы, отзыва приглашений и retention policy.
- Облачные черновики используют отдельную фразу-пароль пользователя (PBKDF2 310k + AES-256-GCM) и CAS revision; Keystore-ключи разных устройств не смешиваются.
- `.pulsebackup` экспортирует поддерживаемую историю и бинарные медиа; restore проверяет manifest, перемещает медиа, remap-ит ID и создаёт read-only архивы. Это не перенос live group identity или MLS keys.
- View-once получил одноразовый серверный claim/90-секундный lease, исключён из auto-download/backup; TTL настраивается по категориям и очищается maintenance worker.
- Подробности и rollout: `OFFLINE_BACKUP_VIEWONCE_4.45.0.md`; staging checklist: `ACCEPTANCE_4.45.0.md`.

**Границы:** локальный кэш ограничен 500 чатами и 10 000 последними сообщениями на чат; облачные черновики синхронизируются вручную с общей фразой-паролем. Portable restore создаёт read-only архивы, не восстанавливает live группы/каналы, active MLS chats или ключи Android Keystore. View-once/TTL не исключают заранее сохранённые копии. Для очистки обязателен deployed `message-maintenance` и Cron. Gradle/JUnit, Supabase staging и two-device acceptance не подтверждены.

## Документы проекта

- `STORIES_STICKERS_4.43.0.md` — Stories / Status и стикерплатформа 3.4–3.5.
- `ACCEPTANCE_4.43.0.md` — Android и Supabase staging acceptance.
- `RELEASE_VALIDATION_4.43.0.md` и `STATIC_VALIDATION_4.43.0.json` — результаты доступных проверок релиза.

- `SOCIAL_FEED_4.42.0.md` — реализация и границы социальной ленты 3.3, privacy, медиа, модерации и метрик.
- `RELEASE_VALIDATION_4.42.0.md` и `STATIC_VALIDATION_4.42.0.json` — результат доступных проверок релиза.
- `ACCEPTANCE_4.42.0.md` — staging-приёмка социальной ленты на трёх аккаунтах и модераторе.
- `REMAINING_ROADMAP_4.42.0.md` — ограничения и следующие задачи.
- `CHANNEL_BROADCAST_4.41.0.md` — функциональность каналов 3.2, серверная настройка и границы.
- `RELEASE_VALIDATION_4.41.0.md` и `STATIC_VALIDATION_4.41.0.json` — результат проверок релиза.
- `ACCEPTANCE_4.41.0.md` — ручная приёмка каналов на staging и двух Android-аккаунтах.
- `backend/tests/channel_broadcast_acceptance.md` — SQL/RPC/Storage/Edge Function сценарии.
- `AUTH_ANDROID_SETUP.md` — настройка email/SMS/OAuth/passkeys и управления Auth sessions.
- `FEATURE_AUDIT_4.40.0.md` — базовый функциональный аудит предыдущего релиза.
- `FULL_PROJECT_STATUS.md` — общий статус проекта.
- `REMAINING_ROADMAP_4.41.0.md` — ограничения предыдущего релиза каналов.
- `CHANGELOG.md` — история изменений.
- `SECURITY_E2E_PASSKEYS_PLAN.md` — исходная архитектура MLS и критерии настоящего E2E.
- `SECURITY_E2E_4.50.0.md` — граница транзакции vault и E2E activation gate.
- `MLS_STORAGE_4.50.0.md` — lifetime/thread-affinity защита `Transaction` receiver.
- `PASSKEYS_SECURITY_4.50.0.md` — Passkey flow/input hardening, MFA boundary and production blockers.
- `ACCEPTANCE_4.50.0.md`, `RELEASE_VALIDATION_4.50.0.md`, `REMAINING_ROADMAP_4.50.0.md` — проверки и блокеры 4.50.0.
- `SECURITY_E2E_4.49.0.md` — account-scoped MLS vault и ограничения crypto-erasure.
- `MLS_STORAGE_4.49.0.md` — формат vault v2, migration и следующий storage adapter.
- `ACCEPTANCE_4.49.0.md`, `REMAINING_ROADMAP_4.49.0.md` — проверки и оставшиеся блокеры.
- `SECURITY_E2E_4.47.0.md` — устройство, доказательство владения ключом и MLS release gate.
- `ACCEPTANCE_4.47.0.md` — приёмка 4.47.0 и оставшиеся блокеры.
- `native/mls-core/ANDROID_STORAGE_VAULT.md` — свойства/ограничения защищённого Android record vault.

## 4.44.0 — звонки и push (3.6–3.7)

- Входящий FCM звонок использует AndroidX `NotificationCompat.CallStyle`, high-priority data push, Answer/Decline intents и Full-screen intent с проверкой Android 14+ permission.
- Общий переключатель уведомлений в профиле синхронизируется с Supabase и фильтрует server-side FCM recipients; payload carries a server revision, stale queued preference snapshots не переопределяют более новое решение, а очередь push после sign-out подавляется. Настройки категорий/тихих часов остаются самостоятельными. Переключатель автозагрузки медиа теперь реально управляет локальным кэшированием открываемых вложений.
- TURN Edge Function валидирует `turn:`/`turns:` URI, выдаёт short-lived coturn REST credentials; WebRTC сохраняет все транспортные URI, обновляет credentials перед relay fallback и выполняет ограниченный ICE restart в TURN-only режиме.
- `livekit-token` проверяет секреты/URL конфигурации, авторизацию, членство в группе и блокировку участника до выдачи короткоживущего токена.
- Новая миграция: `backend/migrations/20261227110000_call_push_hardening.sql`.
- Документация: `CALLS_PUSH_4.44.0.md`, `ACCEPTANCE_4.44.0.md`, `RELEASE_VALIDATION_4.44.0.md`.

**Границы:** FCM выключен до добавления собственного `app/google-services.json`; TURN/LiveKit требует развернутой инфраструктуры и секретов. Нет P2P→LiveKit handoff, межрегионального SFU failover, Android Telecom `ConnectionService` или доставки после системного Force stop. Wi-Fi/LTE/5G/corporate-NAT полевые тесты не выполнялись; Gradle/JUnit сборка зависит от доступного дистрибутива Gradle и локального Android toolchain.


## 4.42.0 — социальная лента (3.3)

- Видео: обычное видео MP4/H.264/AAC до 15 минут; вертикальные клипы — один MP4 до 90 секунд с экспортом кадра 9:16 и полноэкранным свайп-pager с autoplay активной страницы.
- Редактор: обрезка видео, поворот/кроп/яркость/контраст фото, уменьшение размера и компрессия.
- Хэштеги: server-side индекс, тренды и фильтр; «Для вас» использует прозрачную эвристику свежести и вовлечения, не ML.
- Репост/цитата, Android Sharesheet, настройки аудитории `public/friends/only_me`, исключения отдельных друзей и симметричные block checks.
- Жалобы, ручная очередь модерации, скрытие/удаление/восстановление постов и audit log.
- Аналитика автора: views, reach, likes, comments, reposts/shares, ежедневный график и топ публикаций.
- Новый SQL: `backend/migrations/20261226230000_social_feed_v2.sql`. Legacy social feed RPC отключены, глобальный поиск фильтрует социальные посты через audience policy.

**Критический rollout:** обновить все Android клиенты до 4.42.0 до миграции. Она переводит старый `pulse-social-media` bucket в private и отключает legacy RPC 4.41.0; старые клиенты социальной лентой пользоваться не смогут. Перед применением сделать резервную копию Storage. Внести доверенные UUID в `social_moderators`.

**Граница готовности:** миграция не применена к Supabase staging/production; Storage RLS и все privacy сценарии требуют acceptance. Gradle/JUnit сборка не подтвердилась из-за `UnknownHostException: services.gradle.org`. Preloading/watch-time клипов, ML recommendations, полноценный монтаж и анонимная web analytics остаются задачами следующих этапов.

## 4.41.0 — каналы вещания (3.2)

- Публикации: текст, до 10 изображений в альбоме или отдельное видео (MP4/WebM/QuickTime).
- Вовлечение: реакции, комментарии под публикациями и опросы с изменяемым голосом до закрытия.
- Планирование: выбор даты/времени, список отложенных текстовых постов и отмена. Автоматический выпуск зависит от настроенного server-side scheduler.
- Аналитика: число подписчиков, постов, просмотров, пересылок, ежедневные просмотры/подписчики и топ-посты.
- Команда: owner/admin/editor/member. Редактор публикует контент, но не управляет участниками.
- Публичные каналы получают отдельную HTML-страницу с метаданными для внешнего открытия и превью.

**Развёртывание обязательно:** применить `backend/migrations/20261226164000_channel_broadcast_v2.sql`, развернуть Edge Functions `public-channel` и `publish-scheduled-channel-posts`, настроить безопасный Cron. До этого новые RPC/Storage/веб-сценарии не будут доступны на сервере. См. `CHANNEL_BROADCAST_4.41.0.md`.

**Граница готовности:** это реализация на уровне исходников, а не подтверждённый production-релиз. Полная Android-сборка в этой среде заблокирована недоступностью `services.gradle.org`; миграция, Storage и Edge Function acceptance требуют staging-проекта.


## 4.40.0 — Auth 3.1: восстановление, OAuth PKCE и управление сеансами

- Email/password signup с проверкой полей, confirmation resend и password recovery; после смены пароля требуется повторный вход.
- SMS OTP с E.164/OTP validation и cooldown; требует включённого Phone Auth и внешнего SMS provider.
- Google/Apple OAuth с S256 PKCE, encrypted one-time verifier, 5-minute lifetime и deep-link callback.
- Сессия зашифрована AES-256-GCM под Android Keystore. Единый refresh coordinator охватывает Activity, FCM и WorkManager; transient outage не очищает токены.
- Профиль показывает устройства и позволяет завершать отдельные/все другие Auth sessions; для этого требуется применить `backend/migrations/20261226_auth_session_management.sql`.

**Граница готовности:** исходники и сценарии готовы к staging acceptance, но провайдерные настройки, миграция и live acceptance не выполнены. Android Gradle/instrumentation build в данной среде не подтверждён; access JWT может действовать до `exp` после удаления refresh session.

## 4.39.0 — защищённый Android record vault для MLS foundation

- Добавлен `MlsEncryptedRecordVault` в `app/src/main/java/com/pulse/messenger/security/`: запись/чтение opaque byte records в app-private `noBackupFilesDir`.
- Значение шифруется AES-256-GCM ключом Android Keystore; nonce генерируется самим Keystore. AAD связывает ciphertext с HMAC-индексами записи и группы, а group/record identifiers не лежат в SQLite открытым текстом.
- Индексы строятся через отдельный неэкспортируемый HMAC-SHA-256 ключ. При пропаже Keystore alias при существующей базе хранилище завершается с ошибкой, а не генерирует новый ключ и не делает вид, что состояние восстановимо.
- Есть транзакционный batch API и instrumentation tests для persistence, rollback, group isolation/deletion и AEAD tampering.

**Критическая граница:** класс пока не реализует OpenMLS `StorageProvider`, не связан с Rust crate и не включён в message send/receive. SQLite row deletion не равна необратимому уничтожению MLS key material; пока не выполнена per-key crypto-erasure и crash-safe provider transaction boundary, это только Android Keystore-encrypted persistence substrate. Не активировать E2E чаты.

## 4.38.0 — нативная основа OpenMLS

- В проект добавлен экспериментальный Rust core на OpenMLS 0.10.0 с точными прямыми версиями зависимостей и Rust toolchain 1.94.0.
- Добавлен компонентный MLS integration test: два участника создают группу, второй присоединяется через Welcome, затем получает и расшифровывает подписанное MLS application message.
- Добавлен минимальный диагностический C ABI: версия native ABI, ID ciphersuite и probe инициализации RustCrypto provider (без API передачи сообщений/ключей и без JNI).
- Добавлен GitHub Actions workflow для проверки на host и cross-compile четырёх Android ABI: arm64-v8a, armeabi-v7a, x86_64 и x86.
- Инструкции: `native/mls-core/README.md`; сборочные исходники Rust лежат отдельно от Android/Kotlin messaging path.

**Граница готовности:** native crate пока не подключён к APK и SupabaseGateway. Cargo отсутствует в текущей среде, поэтому host integration test и Android ABI workflow не запускались, а Cargo.lock и `.so` артефакты не сформированы. Это не готовый Android bridge и не production E2E. Provider в тесте использует in-memory storage и Basic Credentials; нужна безопасная постоянная реализация хранения, device authentication, Kotlin FFI и аудит. E2E state нельзя переводить в `active`.

## 4.37.0 — адаптивное восстановление звонка

- При трёх последовательных плохих сетевых измерениях (POOR/CRITICAL) инициируется ограниченный ICE restart.
- Хорошее/неопределённое измерение сбрасывает счётчик деградации; действует cooldown 60 секунд и максимум две quality-triggered попытки на звонок.
- Это не cross-SFU failover и не гарантия использования TURN: результат зависит от ICE и доступной инфраструктуры.
- Тесты policy добавлены в `CallQualityRecoveryPolicyTest.kt`.

## 4.36.0 — точность телеметрии групповых звонков

- Исправлено устаревшее состояние LiveKit в периодическом callback: сбор статистики перезапускается при смене connection state, поэтому метрики больше не продолжают подписываться на начальное состояние `connecting`.
- В UI группового звонка дополнительно отображаются приблизительный входящий bitrate (по дельте `bytesReceived`) и FPS входящего видео, если WebRTC stats provider их сообщает.
- В телеметрию добавлены `bitrate_kbps` и `video_fps`; сервер ограничивает допустимые диапазоны и хранит только агрегированные метрики без IP, SDP, track IDs и содержимого медиа.
- Добавлены unit-тесты расчёта bitrate: нормальный интервал, сброс счётчика, отрицательные значения, некорректный интервал и нулевая дельта.
- Новая миграция: `backend/migrations/20261226220000_group_call_quality_extended_metrics.sql`.

**Граница готовности:** это улучшение наблюдаемости, не LiveKit failover. Cross-region/cross-SFU switch, P2P↔SFU handoff, production TURN-проверка и реальное устройство всё ещё требуют отдельной инфраструктуры и тестов. E2E/OpenMLS, full new-account restore и cross-device encrypted draft sync остаются release blockers.

## 4.35.0 — потоковый backup и качество групповых звонков

- `PULSEBACKUP2` шифрует архив потоком AES-256-GCM по фрагментам и включает бинарные объекты Storage. Формат обнаруживает неверный пароль, изменение/обрезание архива и лишние данные. Legacy `PULSEBACKUP1` остаётся доступен для импорта.
- ZIP-манифест содержит медиа из `pulse-media`, `pulse-social-media`, `pulse-stories`, `pulse-avatars` и `pulse-stickers`. Лимит каждого файла — 250 МиБ, суммарный лимит — 2 ГиБ, максимум 10 000 объектов.
- LiveKit-групповые звонки показывают сетевое качество по subscriber RTC stats и отправляют агрегированные метрики с ограничением частоты и сроком хранения. Включены adaptive stream/dynacast.
- Появилась отдельная SQL-миграция `20261226210000_group_call_quality_sampling.sql`.
- Maintenance миграция `20261226203000_release_435_maintenance_hardening.sql` восстанавливает зависшие claims расписания и ограничивает повторные операции.
- Экспорт метаданных Edge Function допускает до 16 МиБ; бинарные файлы скачиваются отдельно.

**Не считать готовым:** OpenMLS Android bridge и настоящее E2E, full restore всей истории и медиа в новый аккаунт, облачная синхронизация черновиков, UI отложенных MLS-сообщений, пользовательские графические sticker packs, LiveKit failover на резервный SFU и production-валидация. Текущая резервная копия включает и проверяет медиа, однако приложение пока восстанавливает только allowlist настроек в тот же аккаунт; медиа и связанные записи не переиндексируются в новом аккаунте.

## Что добавлено в 4.34.0 и 4.33.0

### 4.34.0 — локальные черновики и конфликты
- Composer автоматически сохраняет и восстанавливает черновики по аккаунту и чату.
- На диске текст черновика хранится только в AES-GCM ciphertext под ключом Android Keystore; AAD защищает от перестановки ciphertext между чатами/аккаунтами.
- Конфликт одинаковой revision с разным содержимым сохраняет обе версии и требует ручного решения, вместо ложного статуса «слияние».
- Облачная синхронизация черновиков между устройствами ещё не включена.


- Добавлены backend-контракты для MLS/E2E, encrypted drafts, scheduled messages, disappearing messages, sticker packs, locations, chunked encrypted backups и call quality telemetry.
- Offline outbox теперь повторяет read/delivered receipts; добавлены revision/CAS API для encrypted drafts.
- Disappearing messages получают TTL по правилам after-send/after-read; для удаления есть service-role RPC.
- WebRTC учитывает все TURN URI из credentials для транспортного fallback.
- Подробности и ограничения — в `FULL_PROJECT_STATUS.md`, `SECURITY_E2E_PASSKEYS_PLAN.md` и `backend/tests/next_generation_messaging_acceptance.md`.

**Граница готовности:** 4.34.0 остаётся инкрементальным release поверх foundation 4.33.0, не полная реализация всех функций. E2E engine, media encryption, автоматическая синхронизация drafts, scheduled dispatcher, binary backup/restore orchestration, sticker/location UI и LiveKit failover ещё не готовы. Миграция не применена автоматически. Полная Gradle-сборка не подтверждена из-за недоступности `services.gradle.org`.

## Что важно в 4.30.0

- Экспорт личных данных в JSON из раздела **Профиль → Данные и аккаунт**.
- Создание зашифрованного архива экспорта `.pulsebackup` с паролем (AES-256-GCM + PBKDF2-HMAC-SHA256; на старых Android-провайдерах — PBKDF2-HMAC-SHA1 с идентификатором KDF в заголовке файла).
- Восстановление персональных настроек чатов, профиля/приватности, поисков, уведомлений, тихих часов и блокировок в тот же аккаунт.
- Удаление аккаунта с серверной проверкой повторной авторизации, очисткой принадлежащих аккаунту файлов и передачей владения общими чатами.
- Сообщения в общих чатах могут сохраниться после удаления автора, но становятся анонимными (`sender_id = NULL`).

## Настройка функций 4.30.0

1. Сделайте резервную копию существующей базы данных.
2. Примените `backend/migrations/20261226_account_lifecycle.sql` в Supabase SQL Editor после всех миграций, создающих таблицы Pulse (включая группы, каналы и соцсеть). Миграция переводит некаскадные ссылки на пользователя в `ON DELETE SET NULL`; это нужно для безопасного удаления аккаунта без потери сообщений других участников.
3. Разверните Edge Function: `supabase functions deploy account-management`.
4. Убедитесь, что стандартные secrets Supabase Edge Functions доступны: `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `SUPABASE_SERVICE_ROLE_KEY`. `service_role` должен оставаться только на сервере и никогда не добавляться в Android.
5. В Supabase → Edge Functions проверьте, что у `account-management` включена JWT-проверка. В `backend/supabase/config.toml` для неё установлено `verify_jwt = true`.
6. Для проверки используйте `backend/tests/account_lifecycle_acceptance.md`. Сначала staging-проект и тестовые аккаунты; не проверяйте удаление на рабочем аккаунте.

### Экспорт и восстановление

Экспорт JSON включает профиль, доступные чаты, сообщения, связанные записи/реакции, избранное/архив/папки, сохранённые поиски, уведомления, блокировки, социальные данные, каналы, групповые активности и историю звонков без SDP/ICE. В `PULSEBACKUP2` манифест используется для потокового добавления бинарных объектов Storage в ZIP; это отдельный этап после JSON-ответа Edge Function. Метаданные одного ответа Edge Function ограничены 16 МиБ. Экспорт может содержать личную переписку: сохраняйте его в защищённом месте.

`PULSEBACKUP2` создаётся с пользовательским паролем не короче 12 символов, PBKDF2-HMAC-SHA256 и AES-256-GCM по фрагментам. Потерянный пароль восстановить нельзя. Архив теперь содержит бинарные медиафайлы и проверяет их целостность при чтении, но cloud restore пока переносит только безопасный allowlist настроек в аккаунт с тем же `user_id`. Это не полное восстановление сообщений/чатов и не перенос медиа-связей в новый аккаунт.

### Удаление аккаунта

Удаление доступно только после ввода слова `УДАЛИТЬ`. Edge Function дополнительно требует, чтобы `last_sign_in_at` был не старше 30 минут; иначе пользователь должен повторно войти. Перед удалением рекомендуется скачать JSON-экспорт и создать зашифрованную копию. В общих чатах сообщения и вложения остаются без привязки к автору; владение чатом/каналом передаётся другому участнику. Публикации, истории, блокировки и собственные медиа пользователя удаляются согласно каскадным связям и storage-очистке. Операции Storage, Postgres и Auth не образуют одну атомарную транзакцию; перед production включите staging-проверки и мониторинг логов Edge Function.

## Что важно в 4.29.0

- В список чатов добавлены персональные разделы «Избранное» и «Архив».
- Для каждого чата доступны закрепление вверху, помещение в архив, добавление в избранное и назначение пользовательской папки.
- Папки создаются по названию прямо из меню чата; фильтры папок формируются автоматически.
- Настройки хранятся отдельно от общей сущности чата в `chat_user_settings` и синхронизируются между устройствами одного аккаунта.
- Миграция защищена RLS: пользователь может управлять только настройками чатов, участником которых он является.

## Ограничения 4.29.0

- Для облачной синхронизации необходимо применить `backend/migrations/20261226_chat_user_settings.sql`. До миграции список чатов продолжает открываться, но серверные настройки не сохраняются.
- E2E-шифрование, полноценный экспорт/удаление аккаунта и E2E backup/restore по-прежнему не реализованы.
- Сборка Android и проверка миграции на реальном Supabase в этой среде не подтверждены: Gradle distribution недоступен из-за DNS/сетевой ошибки.

## Настройка функций 4.29.0

1. Сделайте резервную копию базы.
2. Примените `backend/migrations/20261226_chat_user_settings.sql` через Supabase SQL Editor.
3. Соберите APK и проверьте на двух аккаунтах: папка/архив/избранное/закрепление должны быть персональными и синхронизироваться после повторного входа на другом устройстве.
4. Убедитесь, что пользователь не может создать настройки для чата, участником которого он не является (RLS должен отклонить запрос).

## Что важно в 4.28.0

- Автоматическая подготовка фото: EXIF-поворот, декодирование с уменьшением памяти, ограничение длинной стороны до 2048 px и JPEG quality 82. Оригинальный файл пользователя не изменяется.
- Автоматическая подготовка видео через Media3 Transformer: H.264/AAC MP4 и масштабирование до 720p перед постановкой в outbox.
- TUS-resumable uploads для файлов крупнее 6 MiB: URL сессии и подтверждённый offset сохраняются в зашифрованной очереди, следующий запуск WorkManager возобновляет загрузку по серверному `Upload-Offset`.
- Альбомы из 2–10 фото/видео отправляются как одна запись `messages` типа `album` с несколькими `message_attachments`; у крупных элементов альбома отдельные TUS-сессии и offsets.
- Добавлен сканер документов на базе Google ML Kit Document Scanner: многостраничный PDF, коррекция границ/перспективы в системном UI сканера, импорт из галереи.
- OCR доступен для выбранных изображений и PDF до 30 страниц; распознанный текст можно сохранить в личный поисковый индекс аккаунта.
- Транскрибация аудиовложений выполняется защищённой Edge Function `transcribe-attachment`; OpenAI API key хранится только в Supabase secrets. Лимит сервера — 25 MiB на файл и 50 запросов на пользователя в сутки.
- В поиске добавлен синтаксис `from:`, `after:`, `before:`, `type:` и `in:`; распознанный текст из OCR/транскрибаций ищется только в персональном индексе пользователя.
- Добавлено управление локальным медиакэшем устройства: квота 50 MiB–2 GiB, очистка и изоляция файлов по аккаунту.
- Добавлен поиск контактов по номеру телефона по явному действию пользователя (пакет до 100 номеров; до 5 поисков в сутки). Для обнаружения аккаунт должен отдельно разрешить поиск по телефону.
- Добавлены QR-ссылка профиля, пользовательские настройки «кто может написать первым», блокировка/разблокировка и отправка жалоб.
- Для личных WebRTC-звонков добавлен ICE restart после смены сети, отложенная обработка ICE-кандидатов до установки remote SDP и переключение устройства вывода звука, в том числе Bluetooth на поддерживаемых версиях Android.

## Ограничения 4.28.0

- **Не заявляется полное E2E-шифрование.** Локальная очередь AES-GCM зашифрована ключом Android Keystore, но после отправки содержимое сообщения и вложения доступны серверу в рамках действующей модели Supabase.
- On-device ML Kit Text Recognition, подключённый в этой сборке, использует Latin-модель; для русского/кириллического OCR потребуется отдельная модель/серверная OCR-служба. Сканер документов создаёт PDF, но полноценный редактор фото, маркеры, стикеры и OCR по видео не реализованы.
- Транскрибация требует `OPENAI_API_KEY` в Supabase secrets, сетевого соединения и оплаты API по действующему тарифу OpenAI; модель задаётся `OPENAI_TRANSCRIPTION_MODEL` (по умолчанию `gpt-transcribe`). Поиск по аудио означает поиск по созданной транскрипции, а не аудиофонетический поиск.
- Оператор `in:` фильтрует сообщения по названию чата; `from:` ищет автора по имени/username. Не реализованы произвольные логические выражения, AND/OR, скобки и полноформатный язык запросов.
- Поиск людей, каналов и публикаций уже есть в общей выдаче без расширенных операторов; публичный каталог и ранжирование по рекомендациям/популярности не создавались.
- Поиск по распознанному тексту работает только после явного запуска OCR/транскрибации владельцем аккаунта. Тексты индексируются отдельно для каждого пользователя и не изменяют оригинальное сообщение.
- Синхронизация адресной книги выполняется вручную по запросу, не в фоне: до 100 номеров отправляются в Supabase RPC для сопоставления; непрерывной фоновой синхронизации, автоматического SMS-приглашения незарегистрированных контактов и общего экспорта адресной книги нет.
- QR-код содержит deep link `pulse://user/<username>`; он открывает сценарий перехода/поиска пользователя, а не гарантирует показ профиля без авторизации или при отсутствии установленного приложения.
- Для P2P-звонков 1:1 добавлены ICE restart, маршрутизация Bluetooth и фоновые сервисы, но поведение ещё не подтверждено на физических устройствах при реальных переключениях Wi-Fi/мобильной сети. Для стабильного NAT traversal необходим TURN. Групповые звонки требуют настройки LiveKit. Панель ведущего/модератора показывает подключённых участников, отключает удалённые микрофоны, удаляет участников из текущей конференции и назначает/снимает модераторов; принудительное выключение удалённой камеры и демонстрации экрана не входит в эту версию.
- Полная Android-сборка и production-проверка Supabase/LiveKit в этой среде не выполнены: Gradle distribution недоступен из-за DNS/сетевой ошибки. Перед релизом нужны миграции, Edge Function, реальные аккаунты и device acceptance-тесты.

## Настройка функций 4.28.0

1. Сделайте резервную копию базы и примените `backend/migrations/20261226_media_privacy_discovery.sql` после миграций профилей, чатов, сообщений, вложений и социального графа.
2. После неё примените `backend/migrations/20261226_search_attachment_text.sql` (заменяет RPC `search_pulse_advanced`; содержит персональный OCR/transcription search и аргумент `p_chat_query`).
3. После создания `call_sessions` примените `backend/migrations/20261226_call_reconnect.sql` для защищённого обмена ICE-restart событиями.
4. После `20261226_group_calls_sfu.sql` примените `backend/migrations/20261226_group_call_moderation.sql`.
5. Для групповых звонков задайте `LIVEKIT_URL`, `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET` в Supabase secrets и разверните `start-group-call`, `livekit-token` и `manage-group-call`. Секрет LiveKit используется только сервером.
6. Разверните Edge Function `transcribe-attachment` из `backend/supabase/functions/transcribe-attachment` и установите серверный секрет:

   ```bash
   supabase secrets set OPENAI_API_KEY="YOUR_OPENAI_API_KEY"
   supabase secrets set OPENAI_TRANSCRIPTION_MODEL="gpt-transcribe"
   supabase functions deploy transcribe-attachment
   ```

7. Не помещайте OpenAI key, Supabase service-role/secret key, LiveKit API secret или TURN credentials в `secrets.properties`, исходный код или APK.
8. Для сканера документов требуется Google Play services; при первом использовании компоненты сканера могут загружаться динамически. Устройства с RAM меньше 1.7 GB не поддерживаются API сканера.
9. Для 1:1 звонков настройте TURN; для групповых — LiveKit и соответствующие Edge Functions.

## Что важно в 4.27.0

- SMS OTP через Supabase Phone Auth с повторной отправкой и 60-секундной задержкой между запросами кода.
- OAuth PKCE через Google и Apple с основным callback `com.pulse.messenger://auth/callback` (legacy `pulse://auth/callback` оставлен для обратной совместимости); verifier и state хранятся зашифрованными Android Keystore.
- Вход с помощью passkeys через Android Credential Manager и экспериментальные native two-step endpoints Supabase Auth; в профиле доступны добавление, список, переименование и отзыв ключа.
- Устойчивый outbox для текста, вложений и голосовых сообщений: локальная копия вложения и метаданные очереди шифруются AES-GCM ключом Android Keystore; WorkManager ожидает сеть и повторяет отправку с backoff.
- Идемпотентная отправка через `client_message_id`; REST reconciliation и периодическое обновление чатов после возврата сети.
- Форматирование: жирный (`**текст**`), курсив (`*текст*`), зачёркивание (`~~текст~~`), спойлер (`||текст||`), inline code (`` `код` ``) и fenced code block (тройные обратные кавычки).
- Рабочее меню «Ещё» в шапке переписки: поиск, закреплённые сообщения, темы, активности, участники и управление чатом.
- Темы групп, ветки ответов, индивидуальные ограничения участников, заявки на вступление, ограниченные invite-ссылки, жалобы, массовая модерация, эвристический антифлуд и аудит действий.
- Критичные операции с ролями и участниками используют блокировку строки группы; добавлены staging acceptance сценарии и скрипт конкурентной проверки.
- Passkeys и OAuth/SMS требуют включения и настройки в Supabase; инструкция находится в `PASSKEYS_ANDROID_SETUP.md` и `backend/SETUP.md`.

## Важные ограничения 4.27.0

- **Passkeys в Supabase Auth остаются экспериментальной возможностью**. Нужны включение в Dashboard, стабильный RP ID, Android origin опубликованного signing certificate и корректная `assetlinks.json`-ассоциация. Клиент проверяет структуру WebAuthn обмена, но это не заменяет production тест на реальном домене/устройстве.
- Passkey не является автоматической MFA. В версии 4.50.0 нет законченного TOTP enrollment/challenge/recovery и полного серверного enforcement `aal2`; не заявлять двухфакторную защиту аккаунта.
- SMS OTP требует включённого Phone Auth, настроенного SMS-провайдера, квот и защиты от злоупотреблений. OAuth Google/Apple требует включённых провайдеров, credentials и allowlisted redirect URL `com.pulse.messenger://auth/callback`.
- **Сквозное E2E-шифрование сообщений и вложений не реализовано.** AES-GCM в outbox защищает только ожидающие отправки данные на устройстве; Supabase после отправки получает обычное содержимое сообщений. Не позиционировать Pulse как E2E-мессенджер.
- Offline outbox охватывает исходящие текстовые сообщения, вложения и голосовые сообщения. Редактирование, удаление, реакции, изменения участников, черновики и другие операции не включены в очередь конфликтов.
- Текущий антиспам — серверные эвристики (лимиты, slow mode, повторы, ссылки, упоминания), а не AI-классификатор и не полноценная глобальная trust-and-safety система.
- Темы и списки сообщений тем обновляются периодическим REST-запросом; отдельная Realtime-подписка на темы не реализована.
- Конкурентный тестовый скрипт и acceptance checklist поставляются в `backend/tests/`, но должны быть фактически запущены на staging Supabase с отдельными тестовыми аккаунтами.
- Android build, реальные SMS, OAuth, passkeys, FCM и звонки в данной среде не подтверждены на физических устройствах/production-сервисах. Выполните release acceptance перед публикацией.

## Применение миграций и настройка

1. Сделайте резервную копию существующей базы.
2. Убедитесь, что все миграции, поставлявшиеся до 4.25.0, применены в порядке, указанном в истории проекта.
3. Выполните `backend/migrations/20261226_pulse_foundation_hardening.sql` через Supabase SQL Editor.
4. Настройте Phone Auth и SMS provider, Google OAuth и Apple OAuth, а для passkeys следуйте `PASSKEYS_ANDROID_SETUP.md`.
5. Для OAuth добавьте `com.pulse.messenger://auth/callback` и legacy `pulse://auth/callback` в Supabase Redirect URLs. Убедитесь, что client credentials настроены на стороне провайдеров и Supabase.
6. Проверьте отправку сообщений, файлов, голосовых, темы, жалобы, восстановление соединения и конкурентную модерацию двумя и более аккаунтами.

## Конфигурация и безопасность

- В APK допускается только Supabase publishable/anon key.
- Никогда не помещайте `service_role`, Supabase secret key или Firebase Admin private key в Android-проект.
- `pulse-media` должен оставаться приватным Storage bucket; выдавайте доступ через членство и подписанные ссылки.
- Для групповых звонков отдельно настройте LiveKit; для 1:1 звонков — STUN/TURN.
- Для push настройте Firebase, токены и Edge Function согласно `backend/SETUP.md`.
- Перед публичным выпуском выполните сценарии из `backend/tests/group_moderation_concurrency.md` и `backend/tests/offline_outbox_acceptance.md`; для автоматизированной гонки используйте `backend/tests/group_moderation_concurrency.py`.
- См. `SECURITY_E2E_PASSKEYS_PLAN.md`: E2E остаётся отдельной незавершённой задачей и требует проверенного протокола, управления ключами и независимого security review.

## Что добавлено в 1.6.0

- 1:1 аудио- и видеозвонки на WebRTC с peer-to-peer передачей медиа.
- Вызов из личного облачного чата, входящий экран, принятие, отклонение и завершение звонка.
- Управление микрофоном и камерой во время звонка.
- Сигналинг через `call_sessions` и `call_ice_candidates` в Supabase: SDP offer/answer и ICE-кандидаты.
- RLS-политики разрешают звонки только между пользователями существующего личного чата; ограничены участники и допустимые переходы статусов.
- STUN по умолчанию и настраиваемый TURN для сетей, где прямое соединение невозможно.

## Что добавлено в 1.5.0

- Загрузка собственного профиля из Supabase: имя, username, описание и аватар.
- Редактирование имени (1–50 символов), публичного username (3–24 символа; латиница, цифры и `_`) и био (до 160 символов).
- Загрузка аватара в отдельный публичный Storage bucket `pulse-avatars` с ограничением 5 MiB.
- RLS-политики аватаров: чтение публичное, запись и удаление только в папке UUID владельца.
- Миграция `backend/migrations/20261225_profile_customization.sql` для обновления базы 1.4.0.

## Что добавлено в 1.4.0

- Ответы на сообщения с сохранением `reply_to` в PostgreSQL и цитатой в переписке.
- Реакции 👍 ❤️ 😂 😮 😢 🔥 с подсчётом и состоянием «моя реакция».
- Редактирование и мягкое удаление собственных текстовых сообщений.
- Закрепление/открепление сообщений с отдельной таблицей `pinned_messages` и баннером в чате.
- Текстовая пересылка сообщений в другой облачный чат.
- Временный индикатор «печатает…» через Supabase Realtime Broadcast (не сохраняется в истории).
- Статусы «в сети» и «был(а) ...» через `user_presence` и heartbeat примерно раз в 45 секунд.
- Переключатели приватности для статуса онлайн и времени последнего посещения.
- Realtime-обновление открытого чата при изменении реакций и закреплений.
- Отдельная миграция `backend/migrations/20261225_messaging_features.sql` для существующих баз.

## Состав проекта

### Android-клиент
- Редактирование собственного профиля: имя, публичный username, био и аватар.
- Нижняя навигация: чаты, контакты, звонки, профиль.
- Демо-режим с локальным сохранением переписки.
- Email/password Auth через Supabase; зашифрованное хранение токенов через Android Keystore.
- Личные чаты, группы и каналы через RPC `create_chat`.
- Отправка сообщений, ответы, реакции, редактирование, удаление, закрепление и текстовая пересылка.
- Realtime входящих сообщений, квитанций, реакций, закреплений и typing-событий.
- Прикрепление фотографий, видео, документов и запись голосовых сообщений.
- Приватный Supabase Storage bucket `pulse-media`, лимит 30 MiB на файл.
- Встроенный фото-/видеопросмотр и аудиоплеер через Media3.
- Условная интеграция Firebase Cloud Messaging; включается после добавления `app/google-services.json`.
- WebRTC 1:1 аудио-/видеозвонки с входящим экраном, принятием/отклонением, микрофоном и камерой.

### Backend
- Профили пользователей с username, био и аватаром, чаты, участники, сообщения, вложения, реакции, квитанции и push-токены.
- `pinned_messages` для закреплений.
- `user_presence` для online/last-seen и privacy flags.
- `call_sessions` и `call_ice_candidates` для защищённого по RLS сигналинга звонков; Edge Function `turn-credentials` для краткоживущих TURN credentials.
- RLS-политики на таблицах и приватном Storage.
- RPC `create_chat`, `mark_chat_delivered`, `mark_chat_read`, `mark_all_chats_delivered`.
- Supabase Edge Function `send-push` для Firebase Cloud Messaging HTTP v1.

## Быстрый запуск без backend

1. Откройте корневую папку `pulse_messenger_android` в Android Studio.
2. Дождитесь Gradle Sync и установки Android SDK Platform 35.
3. Запустите приложение на эмуляторе или телефоне.
4. Выберите **Продолжить в демо-режиме**.

В демо-режиме доступны локальные чаты и локальное сохранение. Серверные реакции, закрепления, typing, privacy и многопользовательский обмен требуют настроенного Supabase.

## Подключение Supabase

1. Создайте Supabase project и сделайте резервную копию существующей базы.
2. Для новой базы выполните `backend/supabase_schema.sql`.
3. Если база ещё на версии 1.3.0, сначала выполните `backend/migrations/20261225_messaging_features.sql`.
4. Затем для любой существующей базы до 1.5.0 выполните `backend/migrations/20261225_profile_customization.sql`.
5. Выполните `backend/migrations/20261225_webrtc_calls.sql` для звонков.
6. Скопируйте `secrets.properties.example` в `secrets.properties` в корне проекта.
7. Укажите `SUPABASE_URL` и `SUPABASE_PUBLISHABLE_KEY`.
8. При наличии TURN-сервера настройте Edge Function по `backend/SETUP.md` и внесите публичный `WEBRTC_TURN_URL`.
9. Выполните Gradle Sync и запустите приложение.
10. Для проверки создайте два аккаунта и откройте один личный чат на двух устройствах.

В Android-клиент помещается только publishable/anon key. Никогда не помещайте `service_role` / secret key в `secrets.properties`, исходники или APK.

## Подключение Firebase Push

Push отключён по умолчанию, пока в проект не добавлены Firebase credentials. Создайте Firebase project, добавьте Android app с package name `com.pulse.messenger`, поместите `google-services.json` в `app/google-services.json` и настройте Edge Function по `backend/SETUP.md`. Firebase Admin JSON и Supabase service-role key должны храниться только в Supabase secrets.

## Сборка APK

Из корня проекта:

```bash
./gradlew assembleDebug
```

В Windows:

```bat
gradlew.bat assembleDebug
```

APK ожидается в `app/build/outputs/apk/debug/app-debug.apk`.

**Ограничение проверки:** сборка в среде подготовки архива не завершилась: Gradle Wrapper не смог разрешить `services.gradle.org` (`UnknownHostException`), Android SDK здесь не настроен. Поэтому полный Android build и запуск на устройстве не подтверждены. `ProfileRules.kt` отдельно компилируется Kotlin-компилятором и проходит smoke-тесты; XML AndroidManifest и strings.xml проходят XML-разбор. Полная компиляция Android-клиента требует зависимостей Android/Compose и не подтверждена.

## Звонки и сетевые настройки 1.6.0

1. Добавьте `app/src/main/AndroidManifest.xml` permissions для RECORD_AUDIO и CAMERA (уже включены в проект); Android спросит разрешения при первом звонке.
2. Для теста на двух устройствах создайте личный чат между двумя облачными аккаунтами. Нажмите телефон/видеокамеру в заголовке чата.
3. Для STUN используется `stun:stun.l.google.com:19302`. STUN не обеспечивает связь во всех NAT/мобильных сетях.
4. Для надёжной работы в production настройте собственный TURN-сервер (например, coturn) и разверните Edge Function `turn-credentials` по инструкции `backend/SETUP.md`. В `secrets.properties` указывается только публичный `WEBRTC_TURN_URL`; секрет coturn хранится в Supabase secrets, а клиент получает временные учётные данные.
5. SDP/ICE сигналинг опрашивается через Supabase REST каждые ~900 мс только во время активного звонка. Сам аудио-/видеопоток идёт напрямую между устройствами после установки ICE-соединения.
6. Экран входящего вызова пока появляется, когда приложение запущено и пользователь авторизован. Фоновое пробуждение/показ входящего вызова через FCM Call Push ещё не реализовано.

## Ограничения 1.5.0

- Профиль редактируется только после входа в облачный аккаунт; локальный демо-профиль остаётся демонстрационным.
- Аватары находятся в публичном bucket, поэтому не загружайте туда конфиденциальные изображения.
- В 1.6.0 WebRTC peer-to-peer звонки добавлены, но требуют обязательного тестирования на реальных устройствах и сетях; TURN следует настроить перед production.

## Ограничения 1.4.0

- Пересылка сейчас работает для текста; медиа-вложения не дублируются в целевом чате.
- Typing работает только в активной открытой беседе и является временным Realtime Broadcast событием.
- Online/last-seen обновляется периодическим heartbeat; после принудительного завершения приложения online-состояние истекает по таймауту.
- Статусы приватности хранятся на сервере, но синхронизация настроек между устройствами требует войти в тот же аккаунт.
- В версии 1.4.0 отсутствовали E2E, групповые антиспам-инструменты и полноценная панель модерации; позднее часть модерации добавлена в версии 4.26.0–4.27.0, но E2E по-прежнему не реализовано.
- Это исторические ограничения версии 1.4.0; актуальные ограничения перечислены в начале README.

## Технологии

- Kotlin 2.0.21, JDK 17
- Android Gradle Plugin 8.7.3, Gradle 8.9
- Jetpack Compose + Material 3
- OkHttp 4.13.0, Kotlin Coroutines 1.9.0
- Supabase Auth, PostgREST, Realtime, Storage
- Firebase Cloud Messaging (опционально)
- WebRTC Android SDK `io.github.webrtc-sdk:android:150.7871.10`
- Coil 2.7.0, AndroidX Media3 1.11.1
- minSdk 24, targetSdk 35, compileSdk 35

## Структура

```text
pulse_messenger_android/
├── app/src/main/java/com/pulse/messenger/
│   ├── MainActivity.kt
│   ├── cloud/
│   ├── data/ (models, local store, profile rules)
│   └── push/PulseMessagingService.kt
├── app/src/main/java/com/pulse/messenger/calls/ (WebRTC peer client, call controller)
├── backend/
│   ├── supabase_schema.sql
│   ├── migrations/20261225_profile_customization.sql
│   ├── migrations/20261225_webrtc_calls.sql
│   ├── migrations/20261225_messaging_features.sql
│   ├── SETUP.md
│   └── supabase/functions/
│       ├── send-push/index.ts
│       └── turn-credentials/index.ts
├── app/src/test/java/com/pulse/messenger/data/ProfileRulesTest.kt
├── firebase/SETUP.md
├── secrets.properties.example
└── gradle/
```


## Pulse Messenger 1.7.0

### Новое
- Демонстрация экрана в активном видеозвонке через Android MediaProjection и замену outgoing WebRTC video track.
- Foreground service для микрофона/камеры/MediaProjection во время звонка в фоне.
- Входящие звонки через data-only Firebase Cloud Messaging.
- Call notification с действиями «Ответить» и «Отклонить», обработкой разрешений на микрофон/камеру и ограниченным временем показа.
- Расширен `send-push`: он обрабатывает INSERT для `messages` и `call_sessions`.

### Обновление Supabase
Повторного SQL не требуется для этих функций. В Supabase Dashboard → Database → Webhooks добавьте отдельный webhook для `public.call_sessions`, событие `INSERT`, endpoint Edge Function `send-push` и тот же заголовок `x-pulse-webhook-secret`, что используется webhook сообщений. Повторно разверните функцию:

```bash
supabase functions deploy send-push --no-verify-jwt
```

В Firebase оставьте `google-services.json` в `app/`. Убедитесь, что в Supabase Secrets настроены `FIREBASE_SERVICE_ACCOUNT` и `PULSE_WEBHOOK_SECRET`. Для фоновых звонков приложение использует foreground service; для демонстрации экрана Android каждый раз показывает системный диалог MediaProjection.

### Ограничения 1.7.0
- Текущая WebRTC-сессия по-прежнему 1:1. Групповая конференция с несколькими удалёнными участниками и SFU не включена.
- Экран можно демонстрировать в видеозвонке, но нет отдельной панели миниатюр/удалённых участников.
- Доставка full-screen call intent зависит от версии Android, разрешений и политики ОС. Если полноэкранный режим недоступен, уведомление всё равно содержит действия звонка.
- APK не приложен; локальная сборка требует Android SDK и Gradle dependencies.


## Pulse Messenger 1.8.0 — инфраструктура групповых звонков (SFU)

В этой версии добавлена серверная основа для групповых конференций на LiveKit SFU:

- `backend/migrations/20261226_group_calls_sfu.sql` создаёт комнаты групповых звонков и участников, включает RLS и запрещает клиентскую запись напрямую.
- `backend/supabase/functions/start-group-call/` создаёт комнату только для авторизованного участника соответствующего чата.
- `backend/supabase/functions/livekit-token/` проверяет авторизацию и членство в чате, затем выдаёт короткоживущий LiveKit JWT (10 минут). Постоянный API secret остаётся в Supabase Secrets.
- `GroupCallModels.kt` содержит модели состояния конференции и участников.

### Настройка LiveKit SFU

1. Разверните собственный LiveKit Server или используйте LiveKit Cloud.
2. В Supabase → Edge Functions → Secrets добавьте `LIVEKIT_URL`, `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET`. Не добавляйте `LIVEKIT_API_SECRET` в Android `secrets.properties` и не помещайте его в APK.
3. Выполните `backend/migrations/20261226_group_calls_sfu.sql`.
4. Разверните функции:

```bash
supabase functions deploy start-group-call
supabase functions deploy livekit-token
```

5. Клиент сначала вызывает `start-group-call` с `chat_id`, затем `livekit-token` с возвращённым `room.id`. Полученные `server_url` и `token` предназначены для LiveKit SDK.

### Честный статус 1.8.0

Это серверная инфраструктура и контракты для перехода от 1:1 P2P к SFU. Android UI/LiveKit SDK ещё не подключены: групповые аудио-/видеозвонки не следует считать готовыми в этой версии. Следующий шаг — интегрировать LiveKit Android SDK в экран звонка, реализовать публикацию/подписку на треки, сетку участников, управление ролями и синхронизацию завершения комнаты.


## Pulse Messenger 1.9.0 — групповые конференции LiveKit

В Android-клиент добавлена зависимость `io.livekit:livekit-android:2.32.0` и `LiveKitGroupCallClient`. В облачном групповом чате появилась кнопка группового звонка: клиент создаёт комнату через `start-group-call`, получает краткоживущий JWT через `livekit-token`, подключается к SFU и публикует микрофон. В панели доступны включение/выключение микрофона и камеры.

Перед запуском:
1. Разверните миграцию `backend/migrations/20261226_group_calls_sfu.sql`.
2. Разверните Edge Functions `start-group-call` и `livekit-token`.
3. Установите Secrets `LIVEKIT_URL`, `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET` в Supabase.
4. Убедитесь, что URL LiveKit начинается с `wss://` и доступен устройствам.
5. Синхронизируйте Gradle — добавлен Maven Central и JitPack.

Важно: в 1.9.0 подключён реальный SFU-аудиоканал и управление публикацией микрофона/камеры. Отображение удалённых видеотреков в сетке участников, демонстрация экрана именно в групповой комнате, список участников в UI и обработчик выхода участника ещё требуют следующего этапа. Существующие индивидуальные WebRTC-звонки сохранены.

## Pulse Messenger 2.0.0 — групповой видеозвонок

Групповой звонок переведён на Compose Components LiveKit (`livekit-android-compose-components:2.4.2`). `RoomScope` управляет соединением, `rememberParticipants` отображает актуальное количество участников, `rememberTracks` получает подписанные camera/screen-share треки, а `VideoTrackView` выводит их в адаптивную сетку. Добавлены управление микрофоном, запрос разрешения и публикация камеры, а также системный MediaProjection consent flow для демонстрации экрана в LiveKit.

### Настройка и ограничения 2.0.0

- Требуется доступный LiveKit SFU URL и серверная Edge Function выдачи короткоживущего токена из предыдущих версий.
- Для видео и демонстрации экрана пользователь должен явно предоставить разрешения Android; захват экрана начинается только после системного подтверждения.
- Демонстрация экрана зависит от поддержки screen-share на используемом LiveKit сервере.
- Видеосетка показывает только опубликованные и подписанные треки; участник без камеры остаётся в счётчике участников, но отдельная карточка без видео пока не формируется.
- Полная Gradle-сборка и тест звонка на физических устройствах не подтверждены в этой среде: `services.gradle.org` не разрешается по DNS.


## Release 2.0.0

Android `versionName=4.38.0`, `versionCode=69`. See CHANGELOG for changes.

## Pulse Messenger 2.2.0 — Social Feed

The 2.2.0 release adds a cloud-backed text feed:

- Publish text posts (up to 2,000 characters).
- Browse the latest 100 posts with author details and timestamps.
- Like and unlike posts; like counts and your own like state are displayed.
- The feed is available in the **Лента** bottom-navigation tab after signing in.

### Supabase migration

Apply `backend/migrations/20261226_social_feed.sql` in the Supabase SQL Editor after the previous migrations. It creates `social_posts` and `social_post_likes`, enables row-level security, and exposes the `list_social_feed`, `create_social_post`, and `toggle_social_post_like` RPC functions to authenticated users.

This release supports text-only posts. Image/video publishing, comments, stories, and feed pagination are future work. The migration and live Supabase integration must be tested in the target Supabase project before production use.

## Pulse Messenger 2.1.0 — Friends

Apply `backend/migrations/20261226_social_graph.sql` in the Supabase SQL Editor after the base schema and earlier migrations. The Contacts tab becomes the Friends hub: add a person by `@username`, accept or decline incoming requests, see outgoing requests, and open a personal chat with an accepted friend. The feature uses authenticated RPCs and RLS; no service-role key belongs in the Android app.


### Pulse Messenger 2.3.0 — комментарии к публикациям

Для включения комментариев выполните в Supabase SQL Editor миграцию `backend/migrations/20261226_social_comments.sql` после миграций социальной ленты и социального графа. В ленте можно раскрыть комментарии к записи, просмотреть существующие и отправить новый комментарий (до 1000 символов).

В этой версии поддерживаются текстовые публикации и комментарии. Загрузка фото/видео и истории пока не реализованы.


## Social feed images (2.4.0)

Apply `backend/migrations/20261226_social_media.sql` after the social feed and comments migrations. It creates/configures the `pulse-social-media` Storage bucket, restricts uploads and deletes to the authenticated user's own folder, and extends the feed RPC with image metadata. The bucket is public-read so feed images can be rendered without expiring signed URLs; uploads remain authenticated. Supported formats: JPEG, PNG, WebP and GIF. Maximum upload size: 15 MB.


### Pulse 2.5.0 — Stories
1. Выполните миграции социальной сети в порядке: `20261226_social_graph.sql`, `20261226_social_feed.sql`, `20261226_social_comments.sql`, `20261226_social_media.sql`, затем `20261226_social_stories.sql`.
2. Миграция создаёт bucket `pulse-stories`, таблицы историй и просмотров, а также RPC-функции для создания, получения и отметки просмотра.
3. Истории видны автору и пользователям, которые являются его друзьями; срок показа — 24 часа.

Примечание: просроченные истории исключаются из API-выдачи автоматически. Файлы в Storage физически не удаляются этой миграцией; для очистки хранилища настройте отдельную периодическую задачу удаления объектов с истёкшими историями.

### Pulse 2.6.0 — Public channels

Apply `backend/migrations/20261226_channels.sql` after the previous social migrations. The Channels tab supports public channel discovery, channel creation, subscriptions, and text posts. Only channel owners/administrators can publish; members can read channel posts. Private channels, invite links, and additional administrator management are not included yet.


## Version 2.7.0 — Private channels

This release adds private channels and invitation codes. Apply `backend/migrations/20261226_private_channels.sql` after `backend/migrations/20261226_channels.sql`. Channel owners and administrators can generate an invitation code from the private channel screen; invited users enter that code in the Channels tab. Codes are reusable and remain valid until a new code is generated for the channel.

Private channels are listed only for their members through the authenticated `list_my_channels` RPC. Keep the Supabase RLS policies from the earlier channels migration enabled.


### Version 2.8.0 — channel moderation
Apply `backend/migrations/20261226_channel_moderation.sql` after `20261226_private_channels.sql`. Channel owners/admins can pin one post, delete channel posts, and revoke the current private invite code.

## Обновление 2.9.0: управление участниками каналов

Примените `backend/migrations/20261226_channel_membership_management.sql` после миграции `20261226_channel_moderation.sql`. В экране канала администраторы видят список участников. Владелец может назначать и снимать администраторов. Владелец и администраторы могут удалять обычных участников; администратор не может менять роли или удалять других администраторов. Участники могут покинуть канал. Владелец должен сначала передать владение (функция передачи владения пока не реализована).

## Обновление 3.0.0: панель владельца канала

Примените `backend/migrations/20261226_channel_owner_controls.sql` после миграции `20261226_channel_membership_management.sql`. Владелец может менять название/описание, переключать публичность, передавать владение участнику канала по username и удалять канал. Передача владения необратимо меняет роли: прежний владелец становится участником, выбранный участник — владельцем. Для передачи новый владелец должен уже состоять в канале. Переключение в публичный режим отзывает старый код приглашения.

## 3.1.0 — Push-уведомления социальных событий

Обновлена Supabase Edge Function `backend/supabase/functions/send-push/index.ts`. Помимо сообщений и звонков, она обрабатывает INSERT-события таблиц `social_post_comments`, `social_post_likes`, `friend_requests` и `pulse_channel_messages`. Для включения этих типов уведомлений создайте дополнительные Database Webhooks согласно разделу 6 `backend/SETUP.md`, затем разверните функцию: `supabase functions deploy send-push --no-verify-jwt`. Существующие secrets `PULSE_WEBHOOK_SECRET` и `FIREBASE_SERVICE_ACCOUNT` остаются обязательными. Уведомления отображаются через существующий Android FCM-сервис; переход сразу к конкретному комментарию/публикации пока не поддержан.

## Обновление 3.2.0: центр уведомлений

Примените `backend/migrations/20261226_notification_center.sql` после миграций социальной сети и каналов. В приложении появилась вкладка «Уведомления»: можно просматривать события, отмечать их прочитанными по одному или все сразу, а также удалять отдельные уведомления. Серверные триггеры создают записи для новых комментариев и лайков к публикациям, входящих заявок в друзья и новых публикаций в каналах. Уведомления доступны только их получателю.

## Обновление 3.3.0: настройки уведомлений

Примените `backend/migrations/20261226_notification_preferences.sql` после `20261226_notification_center.sql`. В центре уведомлений нажмите значок шестерёнки, чтобы включить или отключить категории: комментарии, лайки, заявки в друзья и публикации каналов. Настройки хранятся на сервере и применяются к новым уведомлениям внутри приложения. Эта версия не меняет настройки push-доставки FCM.

## Обновление 3.4.0: единый поиск

В списке чатов нажмите значок лупы в верхней панели. Глобальный поиск находит сообщения в доступных пользователю чатах, публикации социальной ленты, открытые/доступные каналы и профили. Результаты можно отфильтровать по категориям. Для серверного поиска примените `backend/migrations/20261226_global_search.sql` после основных миграций Pulse.

## Обновление 3.5.0: управление групповыми чатами

Откройте групповой чат и нажмите значок информации в верхней панели. Экран управления показывает участников и роли, позволяет переименовать группу, добавлять пользователей по `username`, менять роли администраторов и удалять участников согласно полномочиям. Владелец при выходе передаёт владение следующему участнику; если он остался один, группа удаляется.

Для серверной части примените `backend/migrations/20261226_group_management.sql` после базовой схемы и миграций сообщений.

### Версия 3.6.0 — права групп

В настройках группы владелец может управлять отправкой сообщений обычными участниками, а также разрешать или запрещать администраторам менять название и закреплять сообщения. Для включения серверных ограничений примените `backend/migrations/20261226_group_permissions.sql` после миграции управления группами.


### Pulse Messenger 3.7.0 — group moderation
- Owners and admins can temporarily restrict a regular member from sending messages for one hour.
- The owner or an admin can remove an active restriction; admins can moderate regular members only.
- Owners and admins can inspect the latest moderation actions in the group management screen.
- Apply `backend/migrations/20261226_group_moderation.sql` after the group management and group permissions migrations.
- Restrictions are enforced server-side through `group_member_can_send`; changing the Android UI cannot bypass them.


### Pulse Messenger 3.8.0 — message moderation
- Group owners and admins can remove another member's message for everyone from the message actions menu.
- Group pinning is checked server-side: owner always has access, admin pinning follows the group setting, and members can pin their own messages.
- The moderation journal now records membership changes, role changes, group renames, moderator deletions, and moderator pin/unpin actions.
- Apply `backend/migrations/20261226_group_message_moderation.sql` after the previous group-management and moderation migrations.


### Pulse Messenger 3.9.0 — mentions and pinned messages
- Mention a group participant by writing `@username` in a text message. The mentioned participant receives an in-app notification if they belong to that group.
- Mention notifications have their own notification preference (`message_mention`).
- The chat displays up to three pinned messages in the top pinned area.
- Apply `backend/migrations/20261226_group_mentions.sql` after notification center/preferences and group migrations.


### Pulse Messenger 4.0.0 — group activities
Open **Активности** in a group chat to create and vote in polls or schedule events. Polls support 2–10 options and one changeable vote per member; poll creator, admins and owner can close them. Events include a title, description and future start time in ISO 8601 format. Apply `backend/migrations/20261226_group_activities.sql` before use.


### Group activities 4.1.0
Apply `backend/migrations/20261226_group_activities_v2.sql` after the 4.0.0 group activities migration.
Group events now support attendance responses (Going / Maybe / Can't attend), response totals, and cancellation by the creator. Group activity lists refresh automatically every 15 seconds while the screen is open. This is periodic polling, not a Supabase Realtime subscription.


### Group activities 4.2.0
After applying the 4.0.0 and 4.1.0 group-activity migrations, apply `backend/migrations/20261226_group_activities_v3.sql`.
Poll creators can mark a poll as anonymous. The list RPC returns totals and whether the current user voted for each option, but does not return voter identities. The underlying vote rows remain protected by RLS and direct table access is revoked.


### Group activities 4.3.0
Apply `backend/migrations/20261226_group_activities_v4.sql` after the previous group activity migrations. Event creators can edit title, description, and start time. The RPC also permits group owners and admins; all permissions are enforced server-side.


### Group activities 4.4.0

Poll creators can now delete their polls from the group activities screen. The operation asks for confirmation and removes associated votes and options on the server. Group owners and admins are also authorized by the database RPC. Apply `backend/migrations/20261226_group_activities_v5.sql` after migrations v1–v4.
\n### Групповые активности — завершение управления опросами (4.5.0)\nАвтор может изменить вопрос, варианты и режим анонимности, пока в опросе нет голосов и он не завершён. После первого голоса сервер запрещает изменение, чтобы не нарушать целостность результатов. Для установки примените миграции групповых активностей по порядку, включая `20261226_group_activities_v6.sql`.\n
### Пересылка сообщений (4.6.0)
Пересылка поддерживает текст и вложения. При пересылке вложения приложение получает временную ссылку на исходный файл, скачивает его и загружает отдельную копию в хранилище выбранного чата. Исходное сообщение не удаляется и не изменяется. Для больших файлов действует общий лимит вложений 30 МБ.


## Версия 4.7.0

- Добавлен поиск по тексту и именам вложений внутри открытой переписки.
- Результаты можно последовательно просматривать кнопками «Ранее» и «Позже».
- При переходе к совпадению список сообщений прокручивается к нему, найденное сообщение подсвечивается.
- Поиск работает по истории, которая уже загружена в приложении; это не отдельный серверный поиск по всей архивной переписке.


## Версия 4.8.0

- История облачного чата загружается страницами по 50 сообщений: сначала последние сообщения.
- Добавлена ручная подгрузка более ранних сообщений в начале списка.
- Для пагинации используется серверный курсор `created_at`; уже загруженные сообщения не дублируются.
- В локальной модели сообщения хранится исходный `created_at`, чтобы продолжать загрузку с правильной позиции.


## Версия 4.9.0

- Добавлена плавающая кнопка перехода к последним сообщениям.
- Кнопка появляется, когда пользователь прокрутил историю вверх, и позволяет быстро вернуться вниз.
- Сохранены постраничная загрузка предыдущих сообщений и поиск внутри переписки.


## Версия 4.13.0

- Убран фиксированный разделитель «Сегодня» для всей переписки.
- История сообщений теперь визуально разделяется по календарным дням.
- Для текущего дня отображается «Сегодня», для предыдущего — «Вчера», для остальных — дата с месяцем и годом.
- Сохранена одна lazy-строка на сообщение, поэтому навигация поиска и переход к последним сообщениям продолжают использовать прежние индексы.


## 4.24.0 — Звук, вибрация и важность уведомлений

- Для каждой категории уведомлений добавлены отдельные параметры звука, вибрации и важности (низкая / обычная / высокая).
- Значения хранятся в `app_notification_preferences` и синхронизируются через Supabase RPC между устройствами одного аккаунта.
- Edge Function `send-push` прикладывает параметры получателя к data-only FCM payload, поэтому клиент применяет настройки без дополнительного запроса при получении push.
- Android-клиент создаёт отдельные Notification Channels для категории и выбранной комбинации параметров; системные переопределения Android сохраняют приоритет.
- Новая миграция: `backend/migrations/20261226_notification_delivery_preferences.sql` (после `20261226_notification_preferences_v2.sql`).
- После миграции нужно повторно развернуть Edge Function `send-push`.


## 4.25.0 — Расписание «Не беспокоить»

- В настройках уведомлений добавлено расписание тихих часов с выбором времени начала/окончания и дней недели.
- Поддерживаются интервалы через полночь (например, 22:00–07:00).
- Добавлены исключения для входящих звонков и категорий с высокой важностью.
- Расписание хранится в Supabase на уровне аккаунта и учитывает сохранённый часовой пояс IANA; локальная копия используется как резервная проверка на устройстве.
- Edge Function `send-push` отбрасывает push во время тихих часов до отправки в FCM и передаёт актуальное расписание в payload, чтобы обновлять локальную копию на других устройствах. Сами события продолжают отображаться в центре уведомлений.
- Новая миграция: `backend/migrations/20261226_notification_quiet_hours.sql` (после `20261226_notification_delivery_preferences.sql`). После миграции необходимо повторно развернуть `send-push`.


## Release 4.46.0 — Global Search (3.11)

- Исправлен контракт `in:"Название чата"`: Android уже передавал `p_chat_query`, но предыдущая SQL-функция не принимала этот параметр.
- Поиск по сообщениям и вложениям теперь ограничивается выбранным чатом на сервере; параметр учитывается в состоянии расширенных фильтров.
- Добавлены trigram GIN-индексы для поиска по тексту сообщений, названиям чатов, публикациям и сообщениям каналов.
- Сохранены проверка членства, ограничения приватных каналов, сортировка по релевантности/дате и offset pagination.
- Миграция: `backend/migrations/20261227160000_global_search_chat_scope_and_indexes.sql`.

Перед выпуском применить миграцию Supabase после предыдущих миграций поиска. Полная Android-сборка и PostgreSQL staging должны быть выполнены в вашей среде.


## Release 4.48.0 — MLS protocol regression coverage

- Native OpenMLS integration tests now cover member removal, inactive-state enforcement for the removed member, rejection of an authentic message from an old epoch and continued sending by the remaining member.
- Added `SECURITY_E2E_4.48.0.md` and `ACCEPTANCE_4.48.0.md`.
- This is test coverage in the native crate only. It does not add a production Android MLS bridge, persistent OpenMLS storage, media encryption or active E2E chats.
- E2E activation remains blocked until the complete persistent provider, JNI/UniFFI, message/media integration and independent review are delivered.

Validation report: `RELEASE_VALIDATION_4.48.0.md`; static checks: `tools/validate_release_4_48.py`.
