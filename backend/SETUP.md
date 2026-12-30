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
\n### Миграция 1.0.0 — редактирование опросов\nВыполните `migrations/20261226_group_activities_v6.sql` после предыдущих миграций групповых активностей. Функция разрешает автору или администратору/владельцу группы изменить опрос только до первого голоса и до закрытия опроса.\n