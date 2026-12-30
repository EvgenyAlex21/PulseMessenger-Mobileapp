# Backend setup: Supabase + Firebase Push

## 1. Supabase project

1. Создайте Supabase project.
2. Перед изменением рабочей базы сделайте резервную копию.
3. Откройте SQL Editor и выполните актуальный `backend/supabase_schema.sql` целиком. Для уже работающей базы версии 1.3.0 достаточно выполнить `backend/migrations/20261225_messaging_features.sql`.
4. Убедитесь, что включён Email provider в Authentication → Providers. Для production настройте SMTP, CAPTCHA и лимиты регистрации.

Для обновления существующей базы до звонков выполните `backend/migrations/20261225_webrtc_calls.sql`. SQL содержит `call_sessions` и `call_ice_candidates` с participant-only RLS, блокировкой изменения участников/типа звонка и проверкой переходов статуса.

SQL содержит `message_receipts`, `push_tokens`, `pinned_messages` и `user_presence`; триггер квитанций; RPC `mark_chat_delivered`, `mark_chat_read`, `mark_all_chats_delivered`; RLS-политики. Realtime используется для `messages`, `message_receipts`, `message_reactions` и `pinned_messages`. Typing-индикатор передаётся через Realtime Broadcast и не записывается в БД.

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
- Пока приложение должно быть запущено для показа входящего звонка. FCM data push с полноэкранным CallStyle уведомлением и CallKit/Android Telecom интеграция остаются отдельным production-этапом.

### TURN credentials function

For production, do not place a permanent TURN username/password in the APK. The app asks the authenticated Edge Function for short-lived coturn REST credentials.

1. Configure your coturn server with a long random static-auth-secret (REST API mode).
2. In the Supabase project, set the server-side secrets:

```bash
supabase secrets set TURN_URL="turn:turn.example.com:3478?transport=udp"
supabase secrets set TURN_SHARED_SECRET="YOUR_COTURN_STATIC_AUTH_SECRET"
supabase secrets set TURN_TTL_SECONDS="3600"
```

3. Deploy the authenticated function:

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
2. Включить Google и Apple OAuth, указать credentials у Supabase и добавить `pulse://auth/callback` в Redirect URLs.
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

## 10. Экспорт данных, архив настроек и удаление аккаунта (1.0.0)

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
