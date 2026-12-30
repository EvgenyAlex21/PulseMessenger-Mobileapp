# Firebase Cloud Messaging setup

1. Откройте Firebase Console и создайте Firebase project.
2. Добавьте Android app с package name `com.pulse.messenger`.
3. Скачайте `google-services.json` и положите его в `app/google-services.json`.
4. Откройте Project settings → Service accounts и создайте Firebase Admin private key JSON.
5. Храните Admin JSON вне Android-проекта; передайте его только в Supabase Edge Function secrets согласно `backend/SETUP.md`.

Google Services Gradle plugin применяется условно, когда `app/google-services.json` существует. Без файла FCM выключен, а приложение остаётся доступным в демо-режиме и через Supabase. Никогда не кладите Firebase Admin JSON или Supabase service-role key в Android app.


FCM требует устройство с Google Play services (или Android Emulator с Google APIs). После добавления файла проверьте, что Android package name в Firebase совпадает в точности с `com.pulse.messenger`.


## Входящие звонки

Для входящих вызовов создайте второй Supabase Database Webhook: `public.call_sessions` → `INSERT`, используя тот же URL функции `send-push` и заголовок `x-pulse-webhook-secret`. Функция отправит data-only FCM только пользователю `callee_id` и только для новых строк со статусом `ringing`. На устройстве требуется разрешение на уведомления. Полноэкранное отображение зависит от разрешения Android `USE_FULL_SCREEN_INTENT` и ограничений версии Android; действия в уведомлении открывают Pulse и продолжают принятие/отклонение после проверки runtime permissions.
