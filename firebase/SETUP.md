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


## Android 4.44.0 — incoming call presentation

The Android app uses a high-priority data-only FCM payload for `incoming_call` and builds an AndroidX `NotificationCompat.CallStyle` notification with Answer and Decline intents. Add the Firebase app for the exact package `com.pulse.messenger` and place its `google-services.json` at `app/google-services.json`; without this file the Gradle plugin and FCM runtime are disabled by design. Upload the Firebase Admin service account only to Supabase Function secrets, never to the Android project.

On Android 13+, grant notification permission. On Android 14+, users and system policy can restrict full-screen notifications; the Pulse Profile screen opens Android's `ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT` settings. When full-screen permission is unavailable, an incoming-call notification with CallStyle actions may still appear according to channel importance and device policy.

A normal process death is not the same as a user Force stop. After Force stop from system settings, Android suppresses delivery until the user launches the app again; no FCM configuration can bypass this platform behavior. Production acceptance must verify background/lock-screen behavior on each supported OEM. Telecom/ConnectionService integration is not included in 4.44.0.
