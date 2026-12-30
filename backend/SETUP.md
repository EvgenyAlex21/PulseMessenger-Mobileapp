# Backend setup: Supabase + Firebase Push

## Social Feed v2 (3.3, Android 4.42.0)

Перед выполнением сделайте резервную копию БД и bucket `pulse-social-media`, затем обновите **все** Android-клиенты до 4.42.0. Новая миграция отключает старые RPC `list_social_feed`, `create_social_post`, `create_social_post_with_media` и переводит старый bucket `pulse-social-media` в private; клиенты 4.41.0 и старше после этого не совместимы с социальной лентой. Старые media objects не копируются и остаются в bucket, но доступ к ним выполняется только через signed URL после server-side проверки аудитории.

В SQL Editor выполните `migrations/20261226230000_social_feed_v2.sql` после предшествующих migrations (social feed/media/comments, friend graph/user blocks и каналов 4.41.0). Миграция создаёт private bucket `pulse-social-media-v2`, Storage RLS, `social_post_media`, audience/exclusions, hashtags, impressions, shares, reports, moderator registry и audit log; она обновляет глобальные `search_pulse`/`search_pulse_advanced`, чтобы закрытые посты не попадали в поиск.

Новые Android клиенты должны иметь `SUPABASE_URL` и публичный `SUPABASE_PUBLISHABLE_KEY`. Не помещайте service-role/secret key в APK. Для ручной модерации добавьте только доверенные UUID:

```sql
insert into public.social_moderators(moderator_id)
values ('<AUTH_USER_UUID>')
on conflict (moderator_id) do nothing;
```

После миграции проверьте, что оба storage bucket private, и выполните все негативные проверки приватности из `../ACCEPTANCE_4.42.0.md`. Новых Edge Functions, Database Webhooks и Cron для Social Feed 3.3 не требуется.

Подписанные ссылки медиа имеют TTL 15 минут и являются bearer URLs: выданную ссылку нельзя индивидуально отозвать; она может работать до истечения TTL даже после изменения блокировки/аудитории. Это ограничение нужно учитывать при проверке privacy. Анонимные web views и видео watch-time не собираются.

## 1. Supabase project

1. Создайте Supabase project.
2. Перед изменением рабочей базы сделайте резервную копию.
3. Откройте SQL Editor и выполните актуальный `backend/supabase_schema.sql` целиком. Для уже работающей базы версии 1.3.0 достаточно выполнить `backend/migrations/20261225_messaging_features.sql`.
4. Убедитесь, что включён Email provider в Authentication → Providers. Для production настройте SMTP, CAPTCHA и лимиты регистрации.

Для обновления существующей базы до звонков выполните `backend/migrations/20261225_webrtc_calls.sql`. SQL содержит `call_sessions` и `call_ice_candidates` с participant-only RLS, блокировкой изменения участников/типа звонка и проверкой переходов статуса.

SQL содержит `message_receipts`, `push_tokens`, `pinned_messages` и `user_presence`; триггер квитанций; RPC `mark_chat_delivered`, `mark_chat_read`, `mark_all_chats_delivered`; RLS-политики. Realtime используется для `messages`, `message_receipts`, `message_reactions` и `pinned_messages`. Typing-индикатор передаётся через Realtime Broadcast и не записывается в БД.

### Миграции 4.36.0 — расширенные метрики LiveKit

После `20261226210000_group_call_quality_sampling.sql` примените `migrations/20261226220000_group_call_quality_extended_metrics.sql`. Миграция добавляет nullable `bitrate_kbps` и `video_fps` с ограничениями диапазонов. Она не включает failover и не меняет сетевую маршрутизацию звонков.

## 2. Ключи Android-клиента

В Supabase Dashboard откройте Connect и скопируйте Project URL и Publishable key (или legacy anon key). В корне Android-проекта скопируйте `secrets.properties.example` в `secrets.properties`:

```properties
SUPABASE_URL=https://YOUR_PROJECT_REF.supabase.co
SUPABASE_PUBLISHABLE_KEY=sb_publishable_...
```

Не используйте здесь service-role/secret key. Он обходит RLS и не должен попадать в APK.

## 3. Проверка чатов и статусов

1. Запустите приложение на двух Android-устройствах/эмуляторах и зарегистрируйте два аккаунта.
2. На первом устройстве создайте личный чат с пользователем второго устройства.
3. Отправьте сообщение. Пока второй пользователь не открыл Pulse, отображается одинарная отметка «Отправлено».
4. Когда второе устройство получает список чатов/загружает сообщение, сервер отмечает его доставленным.
5. Когда пользователь открывает чат, квитанция становится прочитанной. Первый клиент получает обновление `message_receipts` через Realtime.

Статусы в группах означают: доставлено/прочитано всеми остальными участниками. UI сейчас показывает суммарное состояние, а не список участников, которые прочитали сообщение.

## 4. Firebase Cloud Messaging

Подробности Firebase Android app — в `firebase/SETUP.md`.

1. В Firebase Console создайте Firebase project.
2. Добавьте Android app с package name `com.pulse.messenger`.
3. Скачайте `google-services.json` в `app/google-services.json`.
4. Создайте Firebase Admin service-account JSON через Project settings → Service accounts.
5. Не копируйте Firebase Admin JSON в Android-проект и не добавляйте его в Git.

После добавления `google-services.json` Gradle автоматически применит Google Services plugin, а `FCM_CONFIGURED` включит регистрацию FCM-токена. При первом запуске авторизованного пользователя Android запросит разрешение на уведомления (Android 13+).

## 5. Развёртывание Edge Function

Установите Supabase CLI и войдите в аккаунт. Команды выполнять из папки `backend`:

```bash
supabase login
supabase link --project-ref YOUR_PROJECT_REF
```

Сгенерируйте отдельный случайный секрет webhook, например:

```bash
openssl rand -hex 32
```

Установите secrets функции. `FIREBASE_SERVICE_ACCOUNT` — это полный JSON service account одной строкой. Можно преобразовать локальный JSON командой `jq -c . firebase-admin-service-account.json`:

```bash
supabase secrets set PULSE_WEBHOOK_SECRET="YOUR_RANDOM_SECRET"
supabase secrets set FIREBASE_SERVICE_ACCOUNT="$(jq -c . ./firebase-admin-service-account.json)"
```

Вторая команда предполагает, что `firebase-admin-service-account.json` лежит рядом с текущей папкой `backend`. `SUPABASE_URL` и `SUPABASE_SERVICE_ROLE_KEY` предоставляются Supabase Edge Runtime автоматически. Не вставляйте service-role key в Android app.

Разверните функцию с отключённой стандартной JWT-проверкой: вместо неё функция проверяет собственный заголовок `x-pulse-webhook-secret`.

```bash
supabase functions deploy send-push --no-verify-jwt
```

## 6. Database Webhook

В Supabase Dashboard откройте Database → Webhooks и создайте webhook:

Создайте **шесть Database Webhook** на один и тот же Edge Function endpoint:

**Webhook сообщений**
- Table: `public.messages`
- Event: `INSERT`

**Webhook входящих звонков**
- Table: `public.call_sessions`
- Event: `INSERT`

**Webhook комментариев к публикациям**
- Table: `public.social_post_comments`
- Event: `INSERT`

**Webhook лайков публикаций**
- Table: `public.social_post_likes`
- Event: `INSERT`

**Webhook заявок в друзья**
- Table: `public.friend_requests`
- Event: `INSERT`

**Webhook публикаций в каналах**
- Table: `public.pulse_channel_messages`
- Event: `INSERT`

Для всех шести:
- Type: Supabase Edge Function / HTTP POST
- Function URL: `https://YOUR_PROJECT_REF.supabase.co/functions/v1/send-push`
- Custom header: `x-pulse-webhook-secret: YOUR_RANDOM_SECRET` (тот же secret, что установлен в Edge Function)

Edge Function различает события по имени таблицы. Для сообщения push получают остальные участники чата; для вызова — только `callee_id` при `status = ringing`; для комментария и лайка — автор публикации (кроме случая, когда автор взаимодействует со своей записью); для заявки в друзья — получатель; для публикации в канале — остальные участники канала. Все получатели и токены определяются на сервере. Для звонка Android создаёт отдельное уведомление категории CALL с действиями «Ответить» и «Отклонить». Для остальных событий используется общий канал «Сообщения». Невалидные/отозванные токены удаляются. Секрет webhook и сервисный JSON хранятся только в Supabase secrets.

### Категории и синхронизация настроек (4.23.0)

После `20261226_notification_preferences.sql` и `20261226_group_mentions.sql` примените `migrations/20261226_notification_preferences_v2.sql`. Миграция добавляет категории `new_message`, `message_mention` и `incoming_call`, расширяет допустимые типы и сохраняет ранее выбранные значения. Категории комментариев, лайков, заявок и публикаций каналов остаются совместимыми.

Настройки загружаются из Supabase RPC `list_notification_preferences` и сохраняются через `set_notification_preference`; поэтому они синхронизируются между устройствами одного аккаунта. Edge Function `send-push` проверяет `app_notification_preferences` на сервере для каждого получателя: выключенные категории не отправляются в FCM. Для группового текстового сообщения участники, которых автор упомянул как `@username`, проверяются по категории `message_mention`; для остальных участников используется `new_message`. После изменения Edge Function её нужно повторно развернуть:

```bash
supabase functions deploy send-push --no-verify-jwt
```

Существующие шесть Database Webhooks остаются без изменений. Если FCM не настроен, категории push не начнут доставляться до настройки Firebase и webhook; центр уведомлений продолжает работать независимо.

### Параметры доставки и расписание «Не беспокоить» (4.24.0–4.25.0)

Для индивидуального звука, вибрации и важности категорий сначала примените `migrations/20261226_notification_delivery_preferences.sql` после миграции `notification_preferences_v2.sql`. Для расписания «Не беспокоить» затем примените `migrations/20261226_notification_quiet_hours.sql`. Порядок важен. Обе миграции рассчитаны на уже существующую таблицу `app_notification_preferences` и не требуют изменения Database Webhooks.

В приложении пользователь задаёт интервал, дни недели, часовой пояс устройства и исключения для входящих звонков/уведомлений с высокой важностью. Часовой пояс сохраняется в аккаунте, поэтому расписание на всех устройствах аккаунта работает в одном часовом поясе; при смене часового пояса нужно повторно сохранить расписание. Серверная функция вычисляет тихие часы и не отправляет соответствующий FCM push. События при этом остаются в центре уведомлений. Android использует локальную копию расписания как дополнительную проверку, если на устройство всё же дошёл push.

После обеих миграций разверните обновлённую Edge Function:

```bash
supabase functions deploy send-push --no-verify-jwt
```

## 7. Realtime, реакции, закрепления и presence

В Dashboard → Database → Publications убедитесь, что таблицы `public.messages`, `public.message_receipts`, `public.message_reactions` и `public.pinned_messages` находятся в `supabase_realtime`. SQL пытается добавить их автоматически. Если в SQL Editor появилась notice, добавьте таблицы вручную.

Индикатор набора текста использует Supabase Realtime Broadcast в канале открытого чата. Таблица `user_presence` хранит heartbeat и privacy flags. Клиент обновляет online heartbeat примерно каждые 45 секунд; клиенты считают online-запись действующей не более 90 секунд. Пользователь может скрыть свой статус online и/или последнее посещение в разделе профиля.

## 8. Ограничения и безопасность

- Приватные файлы хранятся в `pulse-media`, до 30 MiB каждый; ссылки действуют 30 минут.
- RLS ограничивает чтение сообщений и квитанций участниками чата.
- Пользователь может управлять только собственными FCM-токенами и настройками presence.
- Записи online/last-seen доступны только самому пользователю и другим участникам общих чатов.
- Реакции доступны участникам чата; пользователь может удалять только собственные реакции.
- Закрепления ограничены членами чата; владелец/администратор или закрепивший пользователь может снять закрепление.
- Firebase Admin credentials и Supabase service-role key существуют только на сервере.
- Перед публичным релизом нужны проверка политик в тестовом проекте, аудит SQL, rate limiting, защита от спама, мониторинг Edge Function и политика хранения токенов.


## 9. WebRTC voice/video calls

- Выполните `backend/migrations/20261225_webrtc_calls.sql`.
- Звонки доступны только из личного чата, существующего между двумя аккаунтами.
- Android-клиент использует STUN `stun:stun.l.google.com:19302` по умолчанию. Для надёжной работы через мобильные сети, корпоративные NAT и строгие маршрутизаторы поднимите TURN (например, coturn).
- В `secrets.properties` задайте только публичный `WEBRTC_TURN_URL`; временные credentials выдаёт функция `turn-credentials` на серверной стороне.
- Signaling SDP/ICE передаётся по защищённому Supabase REST с RLS. Клиенты опрашивают сигналинг во время звонка, а медиапоток передаётся WebRTC P2P.
- В версии 4.44.0 добавлен high-priority FCM data push для входящего звонка и AndroidX `NotificationCompat.CallStyle` с Answer/Decline actions. Если процесс приложения завершён обычным способом, FCM может запустить messaging service и показать call notification при настроенном Firebase; после нажатия действие открывает Activity, восстанавливает сессию и находит конкретный `call_id`.
- Это не гарантия доставки после **Force stop** из системных настроек: Android блокирует работу приложения до ручного запуска. Показ на экране блокировки зависит от `POST_NOTIFICATIONS`, важности notification channel, системного разрешения Full-screen intent на Android 14+ и OEM политики. UI профиля открывает системный экран Full-screen intent.
- `PulseCallForegroundService` продолжает принятый звонок в поддерживаемом фоне с актуальными foreground-service types. Это не заменяет Android Telecom `ConnectionService` / `MANAGE_OWN_CALLS`; нативная интеграция системного журнала/взаимодействия с dialer не заявляется.

### TURN credentials function

For production, do not place a permanent TURN username/password in the APK. The app asks the authenticated Edge Function for short-lived coturn REST credentials.

1. Configure your coturn server with a long random static-auth-secret (REST API mode).
2. Configure all coturn nodes with the same REST shared secret, then set the server-side URI list. Use comma-separated `TURN_URLS`; the legacy single `TURN_URL` remains supported:

```bash
supabase secrets set TURN_URLS="turn:turn-a.example.com:3478?transport=udp,turn:turn-a.example.com:3478?transport=tcp,turns:turn-b.example.com:5349?transport=tcp"
supabase secrets set TURN_SHARED_SECRET="YOUR_SHARED_COTURN_STATIC_AUTH_SECRET"
supabase secrets set TURN_TTL_SECONDS="3600"
```

3. Deploy the authenticated function. The Android client fetches short-lived credentials whenever it initializes a call and installs every returned UDP/TCP/TLS URI as an ICE server. If TURN is unavailable, the client currently falls back to STUN/P2P; LiveKit failover is not yet implemented:

```bash
supabase functions deploy turn-credentials
```

4. Set only the public TURN endpoint in Android `secrets.properties`:

```properties
WEBRTC_TURN_URL=turn:turn.example.com:3478?transport=udp
```

The Edge Function validates the Supabase access token and returns temporary username/credential values. The shared secret remains in Supabase secrets. Configure matching endpoint and shared secret on coturn. Consider both UDP and TCP/TLS TURN listeners, rate limits, monitoring and credential rotation for production.

## 9. Фоновые звонки и демонстрация экрана (1.7.0)

- После принятия/начала звонка Android запускает `PulseCallForegroundService` с foreground-service type `microphone` и, для видеозвонка, `camera`. Это позволяет продолжать звонок при сворачивании приложения, пока ОС разрешает соответствующие разрешения.
- В демонстрации экрана сначала показывается системное окно MediaProjection. Только после согласия пользователя foreground service добавляет тип `mediaProjection`; системный индикатор захвата экрана остаётся видимым.
- Разрешения `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CAMERA`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` объявлены в AndroidManifest. Не пытайтесь запускать захват экрана без системного согласия.
- Уведомления о входящих звонках доставляются через webhook `call_sessions INSERT`. При нажатии «Ответить» приложение проверяет/запрашивает разрешения на микрофон и камеру и только затем принимает звонок. «Отклонить» отправляет переход статуса `rejected` в Supabase.
- Полноэкранный запуск входящего вызова зависит от политики Android и разрешения `USE_FULL_SCREEN_INTENT`; если ОС не разрешает full-screen intent, остаётся уведомление с действиями.
- Групповые WebRTC-конференции и SFU-маршрутизация не входят в 1.7.0. Текущая WebRTC-сессия остаётся 1:1.

## Центр уведомлений 3.2.0

Выполните SQL-файл `migrations/20261226_notification_center.sql` после миграций социальной сети и каналов. Он создаёт таблицу `app_notifications`, RLS и RPC-функции. Триггеры автоматически создают записи центра уведомлений для комментариев, лайков, заявок в друзья и публикаций каналов. Для push-уведомлений по-прежнему требуется настроенный FCM и развёрнутая Edge Function `send-push`; центр уведомлений внутри приложения работает независимо от push-доставки.

## Настройки уведомлений 3.3.0

После установки центра уведомлений выполните `migrations/20261226_notification_preferences.sql`. По умолчанию все категории включены. Изменения пользователя применяются к новым записям центра уведомлений. Настройки FCM push не затрагиваются этой миграцией.

## Единый поиск 3.4.0

Выполните `migrations/20261226_global_search.sql` после создания базовых таблиц чатов, сообщений, профилей, социальной ленты и каналов. RPC `search_pulse` проверяет членство в чатах и доступность закрытых каналов; поиск по профилям и публикациям доступен авторизованным пользователям.

## Управление групповыми чатами 3.5.0

Выполните `migrations/20261226_group_management.sql` после создания `chats`, `chat_members` и `profiles`. Миграция добавляет защищённые RPC для просмотра состава группы, добавления участников, управления ролями, переименования и выхода. Все операции проверяют членство и полномочия на сервере.

### Миграция 3.6.0 — права групп

После миграции `20261226_group_management.sql` выполните `migrations/20261226_group_permissions.sql` в Supabase SQL Editor. Она создаёт настройки прав групп и обновляет политики RLS для отправки сообщений и закрепления. По умолчанию существующие группы сохраняют привычное поведение. Настраивать переключатели может только владелец группы.


## Group moderation (3.7.0)
After applying `20261226_group_management.sql` and `20261226_group_permissions.sql`, apply `20261226_group_moderation.sql`. This migration adds temporary member restrictions and a moderation audit log. It is designed to be re-runnable.


## Group message moderation (3.8.0)
Apply `20261226_group_message_moderation.sql` after migrations for group management, group permissions and temporary restrictions. It adds server-checked moderator deletion, group pin authorization and audit triggers.


## Group mentions (3.9.0)
Apply `20261226_group_mentions.sql` after `20261226_notification_center.sql` and `20261226_notification_preferences.sql`. The migration creates a trigger on new text messages in group chats and adds the `message_mention` notification preference category. Mention matching uses profile usernames and only notifies members of the same group.


## Group activities (4.0.0)
Apply `20261226_group_activities.sql` after the base schema and group migrations. It creates private poll/event tables with RLS enabled and membership-checked RPC functions. Android does not need direct table grants.


### Group activities update 4.1.0
After applying `20261226_group_activities.sql`, apply `20261226_group_activities_v2.sql`. It adds event attendance and cancellation RPCs and replaces the event-list RPC with an attendance summary. The mobile screen refreshes these summaries every 15 seconds while open.


### Anonymous polls 4.2.0
Apply `20261226_group_activities_v3.sql` after the previous group activity migrations. It adds the `is_anonymous` flag and updates the poll list/create RPC signatures. Apply migrations in version order.


### Event editing 4.3.0
Apply `20261226_group_activities_v4.sql` after the 4.2.0 migration to enable the `update_group_event` RPC.


### Poll deletion 4.4.0
Apply `20261226_group_activities_v5.sql` after the previous group-activities migrations. It adds `delete_group_poll`, which authorizes the poll creator or a group owner/admin and deletes votes, options, and the poll in one database transaction.
\n### Миграция 4.5.0 — редактирование опросов\nВыполните `migrations/20261226_group_activities_v6.sql` после предыдущих миграций групповых активностей. Функция разрешает автору или администратору/владельцу группы изменить опрос только до первого голоса и до закрытия опроса.\n

## 4.24.0 — Параметры звука и вибрации push-уведомлений

Примените `migrations/20261226_notification_delivery_preferences.sql` после `migrations/20261226_notification_preferences_v2.sql`. Миграция добавляет поля `sound_enabled`, `vibration_enabled`, `importance` и RPC `set_notification_delivery_preference`; `list_notification_preferences` теперь возвращает эти поля вместе с флагом `enabled`. Важность: `1` — низкая, `2` — обычная, `3` — высокая.

После миграции повторно разверните Edge Function:

```bash
supabase functions deploy send-push --no-verify-jwt
```

`send-push` добавляет параметры конкретного получателя в data-only FCM payload. Android-клиент создаёт отдельный канал для каждой категории и комбинации звука/вибрации/важности. Настройки каналов Android пользователь может дополнительно переопределить в системных настройках устройства.


## 10. SMS OTP, Google/Apple OAuth и Passkeys (4.27.0)

Полная инструкция по настройке провайдеров, WebAuthn RP ID, Android origin и Digital Asset Links находится в `../PASSKEYS_ANDROID_SETUP.md`.

Краткий порядок:

1. В Authentication → Providers включить Phone и настроить реального SMS-провайдера; задать серверные rate limits/anti-bot protection.
2. Включить Google и Apple OAuth, указать credentials у Supabase и добавить `com.pulse.messenger://auth/callback` и legacy `pulse://auth/callback` в Redirect URLs.
3. Для passkeys открыть Authentication → Passkeys, включить экспериментальную возможность, задать постоянные RP Display Name/ID и разрешённые origins.
4. Для Android использовать origin `android:apk-key-hash:<base64url SHA-256 signing certificate>`. Не путать его со стандартным `sha256_cert_fingerprints` в `assetlinks.json` — это два разных представления сертификата.
5. Разместить `backend/passkeys/assetlinks.json.example` после заполнения fingerprint по адресу `https://<RP-ID>/.well-known/assetlinks.json`.
6. Проверить создание и вход с passkey на подписанном APK; экспериментальный статус Supabase означает, что без этого этапа функция не считается production-подтверждённой.

Для Android используются AndroidX Credential Manager 1.6.0 и Supabase Auth two-step passkey endpoints. Приватный ключ создаётся и остаётся в credential provider; приложение отправляет только WebAuthn registration/assertion response для серверной проверки. Никогда не помещайте private key passkey в базу или SharedPreferences.


## 8. Pulse 4.28.0: media indexing, phone discovery and call reconnect

Apply these SQL files in Supabase SQL Editor after the foundational schema and the corresponding feature tables exist:

1. `migrations/20261226_media_privacy_discovery.sql` — run after `profiles`, `messages`, `message_attachments`, `friend_requests`, and social graph setup. It adds user blocks/reports, first-message privacy, phone-discovery RPC and a private OCR/transcription index.
2. `migrations/20261226_search_attachment_text.sql` — run after the previous file and after the global-search pagination/filter migrations. It replaces `search_pulse_advanced` with the `p_chat_query` parameter and adds private OCR/transcription matches.
3. `migrations/20261226_call_reconnect.sql` — run after the migration that creates `call_sessions`. It adds participant-only signaling rows used for ICE restart in 1:1 calls.

Deploy the authenticated audio transcription function and configure its provider key only in Supabase:

```bash
supabase secrets set OPENAI_API_KEY="YOUR_OPENAI_API_KEY"
supabase secrets set OPENAI_TRANSCRIPTION_MODEL="gpt-transcribe"
supabase functions deploy transcribe-attachment
```

`verify_jwt=true` is set in `backend/supabase/config.toml`. The function uses the caller JWT for membership and Storage checks; the service-role key and OpenAI key are used only inside Edge Runtime. Current limits are 25 MiB per audio file and 50 transcription requests per user per UTC day. Confirm the provider's current file-size and model limits before production use.

Phone discovery is opt-in. The Android client asks for `READ_CONTACTS` only when the user explicitly starts contact matching; it sends at most 100 normalized numbers per RPC call. A profile is discoverable only when it has a confirmed phone number and the owner has enabled phone discovery. Do not configure this as background or continuous address-book upload.

For call reconnect, ensure the 1:1 call service has valid STUN/TURN. The client can initiate ICE restart after network handover, but the database signaling table does not replace a TURN relay. Group call host/moderator operations are provided by `manage-group-call` (see section 8 below); never put the LiveKit API secret in the Android client.


## 8. Group-call moderation (4.28.0)

Apply `migrations/20261226_group_call_moderation.sql` after `migrations/20261226_group_calls_sfu.sql`. The migration adds the per-room removal flag used to prevent a removed participant from obtaining a new join token.

Deploy the server-side conference management function:

```bash
supabase functions deploy manage-group-call
supabase functions deploy livekit-token
```

The existing LiveKit secrets `LIVEKIT_URL`, `LIVEKIT_API_KEY`, and `LIVEKIT_API_SECRET` must be configured in Supabase. `manage-group-call` signs a short-lived room-scoped `roomAdmin` token on the server and calls LiveKit RoomService for participant listing, remote microphone mute and participant removal. It checks group membership and the caller's host/moderator/admin role before each action. The Android APK never receives the LiveKit API secret.

The host can grant/revoke moderator status. A moderator can mute/remove ordinary participants but cannot act on another moderator or the host. Chat owners/admins retain room moderation rights; only the host or group owner can appoint moderators. Leaving as host transfers the host role to the earliest still-connected participant; an empty conference is marked ended. A removed participant is banned from re-obtaining a new token for that conference; a new conference has a separate room state.

LiveKit still must be reachable over the configured URL and must allow RoomService calls. The remote mute operation affects microphone tracks only; it does not forcibly disable a remote camera or stop screen sharing. Verify these actions on a staging LiveKit deployment before public release.


### 4.29.0 — персональная организация чатов

Для облачной синхронизации закрепления, избранного, архива и папок примените `migrations/20261226_chat_user_settings.sql` после базовых миграций, создающих `chats` и `chat_members`. Таблица хранит только персональные настройки пользователя и не меняет общие данные чата. RLS разрешает операции только владельцу настроек, который состоит в соответствующем чате. Для новой базы тот же объект включён в `supabase_schema.sql`.

## 10. Экспорт данных, архив настроек и удаление аккаунта (4.30.0)

Перед подключением раздела **Профиль → Данные и аккаунт**:

1. Сделайте резервную копию базы данных Supabase.
2. После всех миграций Pulse (включая каналы, социальные функции, group moderation и `chat_user_settings`) выполните `migrations/20261226_account_lifecycle.sql` в SQL Editor. Миграция делает одно-колоночные FK на `auth.users` с `NO ACTION/RESTRICT` nullable и переводит их на `ON DELETE SET NULL`; каскадные ссылки продолжают удаляться штатно.
3. Убедитесь, что в Edge Runtime доступны стандартные `SUPABASE_URL`, `SUPABASE_ANON_KEY` и `SUPABASE_SERVICE_ROLE_KEY`. Service-role key не должен попадать в Android, клиентские ресурсы или Git.
4. Проверьте в `supabase/config.toml`, что для `account-management` стоит `verify_jwt = true`, затем разверните функцию:

```bash
supabase functions deploy account-management
```

Функция повторно проверяет пользователя через `auth.getUser()` и берёт user id только из проверенной JWT-сессии. Service-role используется исключительно внутри Edge Function для выборок по этому user id и связанных с ним записей.

### Поведение экспорта и восстановления

JSON-файл содержит профиль/Auth-контакты текущего пользователя, его доступные чаты и историю сообщений, персональные настройки, социальные записи, доступные каналы/групповые активности и медиа-манифест. Бинарные медиафайлы не включены. `.pulsebackup` — зашифрованная версия того же экспорта: AES-256-GCM и PBKDF2 с идентификатором KDF в заголовке. Восстановление импортирует только разрешённые персональные настройки в тот же существующий `user_id`, чтобы не дублировать общие сообщения и файлы. Оно не восстанавливает удалённый аккаунт или удалённую облачную переписку.

### Поведение удаления аккаунта

Пользователь вводит `УДАЛИТЬ`; сервер дополнительно требует `last_sign_in_at` не старше 30 минут. При необходимости пользователь должен повторно войти. Владение общими чатами/каналами передаётся другому участнику, чаты без оставшихся участников удаляются, сообщения в общих чатах сохраняются с `sender_id = NULL`, а их вложения остаются в Storage. Личные аватары, истории и медиа публикаций удаляются. Ошибки Storage/Auth должны проверяться в Edge Function logs: операции с Storage и PostgreSQL не образуют одну атомарную транзакцию.

Перед production-включением выполните `tests/account_lifecycle_acceptance.md` на отдельном staging-проекте. В частности, проверьте реальную схему FK после миграции, RLS, передачу владельца, сохранность media общих чатов и отказ удаления при устаревшей сессии.

## 10. Next-generation messaging foundation (4.33.0)

Before applying this migration, create a staging database backup and ensure the base schema has the chat membership helper `public.is_chat_member(uuid)`, `messages`, `message_receipts`, `call_sessions` and the private `pulse-media` bucket/policies.

Apply `backend/migrations/20261226_next_generation_messaging.sql` in Supabase SQL Editor. It adds device/MLS transport tables, encrypted draft CAS, scheduled-message rows, disappearing-message TTL triggers, sticker/location tables, encrypted backup manifests/media index, call quality samples, isolated `pulse-backups` and `pulse-stickers` buckets, and Storage denial for new uploads to E2E-active chats.

Important deployment notes:

- **Do not set `pulse_e2e_conversations.state='active'` manually.** Android does not yet include the OpenMLS JNI/UniFFI bridge. The DB and Storage guards intentionally reject plaintext message/media writes once a chat is active. Until the native crypto client, device verification, media encryption, push redaction and audit are complete, keep conversations out of `active`.
- `pulse_mls_events` accepts opaque protocol events; RLS checks chat membership and active device ownership, but it does not validate MLS signatures or epoch correctness. Those checks belong to the OpenMLS client and must be audited.
- Draft payloads must be encrypted by the client before `saveEncryptedChatDraft` / `upsert_chat_draft`. The SQL function uses revision compare-and-set; `conflict` must be surfaced/merged by the client. The composer autosave UI and automatic cross-device draft worker are not yet wired.
- `scheduled_messages` stores encrypted payloads, but a trusted scheduled dispatcher/cron that revalidates permissions and inserts messages is still required. Do not promise scheduled delivery until it is deployed and tested.
- `purge_expired_messages` is service-role only. Configure a trusted `pg_cron` or Edge Function job to invoke it regularly; authenticated users cannot call it. Retention UI and policy permission controls remain to be added.
- Backup tables and Storage bucket are only the storage contract. Client-side media encryption, chunk upload/resume, full export manifest, new-account ID remapping and restore UI remain unimplemented.
- `call_quality_samples` is a telemetry schema only. Client `getStats` sampling, reporting and automatic LiveKit fallback remain unimplemented. Android now uses every TURN URI returned by `turn-credentials`.
- Sticker and location tables/buckets are schema contracts. Sticker pack management UI and explicit one-time/live location UI remain unimplemented. Coordinates are blocked in E2E-active chats and must be sent only inside encrypted MLS payloads.

Run `backend/tests/next_generation_messaging_acceptance.md` against staging before any rollout. SQL migration deployment, Edge Function/cron deployment, Android build and real-device acceptance are separate gates.

## 11. Pulse 4.35.0 — binary backup archive, LiveKit QoS and maintenance worker

### Database migrations

Make a fresh staging backup first. Apply the following files only after their prerequisite tables exist:

1. `migrations/20261226_next_generation_messaging.sql` — only if the next-generation foundation from 4.33.0 has not already been applied. Requires the core messaging schema, `public.is_chat_member(uuid)`, `messages`, `message_attachments`, and the existing chat/storage objects.
2. `migrations/20261226193000_call_quality_sampling_hardening.sql` — after `call_quality_samples` from the next-generation migration and `call_sessions`.
3. `migrations/20261226203000_release_435_maintenance_hardening.sql` — after `scheduled_messages` and `expired_media_cleanup` from the next-generation migration.
4. `migrations/20261226210000_group_call_quality_sampling.sql` — after `20261226_group_calls_sfu.sql` and the next-generation migration. It creates a separate RLS-protected LiveKit room telemetry table; samples are rate-limited to one per 10 seconds per user/room and trimmed to 30 days / 1,500 rows.

Do not execute the next-generation migration twice as a substitute for version tracking. Use the project's Supabase migration history and confirm each migration was applied once.

### Scheduled dispatch and retention cleanup

`message-maintenance` handles due encrypted scheduled-message envelopes, calls the service-role expiry purge, and processes queued media cleanup. It does not decrypt MLS payloads. It validates chat membership, active sender device and current MLS epoch immediately before delivery. A stale/changed epoch is failed instead of sending ciphertext that the recipient may not be able to decrypt.

The function is intentionally protected by a separate secret header (JWT verification is disabled only because this endpoint is called by a trusted scheduler):

```bash
openssl rand -hex 32
supabase secrets set PULSE_MAINTENANCE_SECRET="PASTE_THE_GENERATED_SECRET"
supabase functions deploy message-maintenance --no-verify-jwt
```

Call `https://YOUR_PROJECT_REF.supabase.co/functions/v1/message-maintenance` from a trusted scheduler once per minute with `POST` and header `x-pulse-maintenance-secret: <same secret>`. Keep the secret only in the scheduler secret store / Supabase secrets. Never place it in the Android app, SQL, a public cron URL, or source control. Monitor non-2xx responses and the JSON counters. The supplied function does not create its own cron schedule; configure a Supabase Cron/pg_cron + secure HTTP invocation or an external secret-capable scheduler.

**Important:** scheduled messages are currently accepted only as already encrypted MLS envelopes and the Android app has no MLS engine or scheduling UI yet. The worker and server validation can be staged independently, but the end-user feature must remain unavailable until the reviewed native MLS client can generate, verify, and decrypt these envelopes.

### Backup v2

The app creates `PULSEBACKUP2`, a password-protected streaming AES-256-GCM container (256 KiB chunks, PBKDF2-HMAC-SHA256 with 310,000 iterations, 12-character minimum password). The plaintext inside the authenticated container is a ZIP containing the account JSON snapshot, a media index, and binary objects copied from `pulse-media`, `pulse-social-media`, `pulse-stories`, `pulse-avatars`, and `pulse-stickers`. Limits are 10,000 media objects, 250 MiB/object and 2 GiB total. Missing objects or unsafe/unsupported paths abort the archive rather than silently dropping content. Legacy `PULSEBACKUP1` remains importable.

This update **does not complete cloud disaster recovery**. During v2 import, the app authenticates/decrypts the archive and verifies every media entry and index, then invokes the existing safe settings restore. It does not reinsert all messages/chats/social objects, re-upload and re-link binary media, remap IDs, recover MLS identity keys, or restore to a different `user_id`. A new account restore must not be described as supported. Treat the archive as a verified portable data/media container until the full remapping and server-side import pipeline has been reviewed and implemented.

The JSON metadata endpoint is capped at 16 MiB. Media bytes are fetched separately via the authenticated user's Storage access; they are not embedded into the JSON Edge Function response.

### Group-call quality

Apply `20261226210000_group_call_quality_sampling.sql`. The Android LiveKit room polls subscriber RTC stats every 15 seconds and stores aggregate RTT, jitter, loss and connection state. No audio/video, SDP, IP address, track identifiers or device fingerprint are sent. Validate table RLS, rate limiting, retention and actual stats on a staging LiveKit room. `adaptiveStream` and `dynacast` optimise subscribed video layers but do not perform backup SFU selection or a cross-region LiveKit failover. 1:1 WebRTC still needs a working TURN service; supplying multiple TURN URIs is transport fallback, not proof of relay availability.

### 4.35.0 release gates

Run `backend/tests/release_435_acceptance.md`. A successful migration/Edge Function deployment is not equivalent to Android compilation, two-device sync, MLS audit, TURN traversal, or LiveKit failover. All of those remain separate acceptance gates. Do not mark the app E2E-enabled or production-ready based only on the current schema/worker foundations.


## Calls and push hardening — Android 4.44.0 (3.6–3.7)

Apply `migrations/20261227110000_call_push_hardening.sql` after `20261226_call_reconnect.sql` and the notification category/quiet-hours migrations. It adds `relay_restart_request` to call signaling and an account-wide `user_notification_settings` record with authenticated read/write RPCs. The notification master switch is synchronized to the account; per-category preferences and quiet-hours remain separate controls.

### TURN and relay fallback

Configure coturn with REST shared-secret authentication. Keep the shared secret server-side only:

```bash
supabase secrets set TURN_URLS="turn:turn-a.example.com:3478?transport=udp,turn:turn-a.example.com:3478?transport=tcp,turns:turn-b.example.com:5349?transport=tcp"
supabase secrets set TURN_SHARED_SECRET="YOUR_RANDOM_COTURN_REST_SHARED_SECRET"
supabase secrets set TURN_TTL_SECONDS="3600"
supabase functions deploy turn-credentials
```

The Edge Function validates RFC 7065 TURN URI form, checks the authenticated Supabase user and returns coturn REST credentials with a bounded lifetime. The Android client fetches the complete UDP/TCP/TLS URI set at call setup and refreshes credentials immediately before enabling relay-only ICE. It first tries ordinary ICE (STUN/P2P plus configured TURN candidates); after bounded ICE recovery, the call initiator requests a TURN-only ICE restart. This is a **relay fallback within the same WebRTC P2P call**, not a P2P-to-LiveKit SFU handoff. TURN availability in the function response does not prove that coturn listeners, firewall, TLS certificate or public routes are reachable; validate them from real devices and networks.

### LiveKit group calls

Set `LIVEKIT_URL` to the public `wss://` address and set `LIVEKIT_API_KEY` / `LIVEKIT_API_SECRET` only in Supabase Function secrets. Deploy:

```bash
supabase functions deploy livekit-token
```

The function validates the current Supabase identity, room membership and ban status before issuing a short-lived participant token. It now fails fast with names of missing server settings and rejects malformed non-WebSocket URLs. This is configuration validation, not a health probe of the SFU, media ports, TURN relay or regional routing.

### FCM incoming-call notifications

For Firebase, add `app/google-services.json` matching package `com.pulse.messenger`; this file is intentionally not shipped. Configure the Firebase Admin service-account JSON and webhook secret in Supabase secrets, then deploy:

```bash
supabase secrets set FIREBASE_SERVICE_ACCOUNT="$(cat /secure/path/firebase-admin.json)" PULSE_WEBHOOK_SECRET="YOUR_WEBHOOK_SECRET"
supabase functions deploy send-push --no-verify-jwt
```

Configure a database webhook for `public.call_sessions` INSERT to call `send-push` with `x-pulse-webhook-secret`. The Edge Function sends high-priority, data-only FCM for new `ringing` rows after checking global/category preferences and quiet hours. Android uses `NotificationCompat.CallStyle`; on Android 14+ full-screen presentation also requires the user/system to allow the app's Full-screen intent. The Profile screen exposes the system setting when available.

### Device acceptance required

Run `ACCEPTANCE_4.44.0.md` on at least two physical Android devices: same Wi-Fi, different Wi-Fi networks, LTE/5G, restrictive/corporate NAT, screen locked, app backgrounded, process reclaimed and user Force stop. Include tests with TURN enabled/disabled, expired credentials, LiveKit token rejection and group SFU reconnect. No field test or production deployment is claimed by this source release.


## 4.47.0 — подтверждение установки и MLS activation gate

Перед обновлением сделайте резервную копию БД. После базовой миграции `20261226_next_generation_messaging.sql` примените `migrations/20261227180000_device_proof_and_e2e_activation_gate.sql` в SQL Editor. Миграция закрывает прямую authenticated запись в старый MLS directory, KeyPackage и event transport; ранее вручную отмеченные `active` E2E чаты переводятся в `pending`, поскольку Android 4.47.0 не имеет MLS decrypt client.

Разверните Edge Function с включённой JWT-проверкой:

```bash
supabase functions deploy device-enrollment
```

Функция использует штатные `SUPABASE_URL`, `SUPABASE_ANON_KEY` и `SUPABASE_SERVICE_ROLE_KEY` из Edge Runtime. Не задавайте service-role key в Android и не помещайте его в `secrets.properties`. Клиент вызывает функцию после авторизации, получает короткоживущий challenge, подписывает его Android Keystore P-256 ключом и получает server-side запись установки. Rate limit выдачи challenge (5 на установку за 5 минут) обеспечивается service-role SQL RPC с advisory transaction lock. В профиле → «Доверенные устройства» можно просмотреть fingerprint и отозвать другие установки. Отзыв proof registry не завершает Supabase Auth session; для принудительного выхода используйте отдельное управление активными сеансами.

Полная staging-приёмка: `backend/tests/device_proof_acceptance_4_47.md` и `../ACCEPTANCE_4.47.0.md`. Не создавайте `pulse_mls_release_attestations` с `approved=true`, пока все acceptance флаги не проверены и независимый аудит не пройден. 4.47.0 не включает настоящее E2E-шифрование.
