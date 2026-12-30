# Backend setup: Supabase + Firebase Push

## 1. Supabase project

1. Создайте Supabase project.
2. Перед изменением рабочей базы сделайте резервную копию.
3. Откройте SQL Editor и выполните актуальный `backend/supabase_schema.sql` целиком. Для уже работающей базы версии 1.3.0 достаточно выполнить `backend/migrations/20261225_messaging_features.sql`.
4. Убедитесь, что включён Email provider в Authentication → Providers. Для production настройте SMTP, CAPTCHA и лимиты регистрации.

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

- Table: `public.messages`
- Event: `INSERT`
- Type: Supabase Edge Function / HTTP POST
- Function URL: `https://YOUR_PROJECT_REF.supabase.co/functions/v1/send-push`
- Custom header: `x-pulse-webhook-secret: YOUR_RANDOM_SECRET` (тот же secret, что установлен в Edge Function)

Edge Function получает событие вставки сообщения, определяет участников чата кроме отправителя, получает их FCM-токены и отправляет data-only push через Firebase Cloud Messaging HTTP v1 API. Невалидные/отозванные токены удаляются. Секрет webhook и сервисный JSON хранятся только в Supabase secrets.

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
