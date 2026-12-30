# Firebase Cloud Messaging setup

1. Откройте Firebase Console и создайте Firebase project.
2. Добавьте Android app с package name `com.pulse.messenger`.
3. Скачайте `google-services.json` и положите его в `app/google-services.json`.
4. Откройте Project settings → Service accounts и создайте Firebase Admin private key JSON.
5. Храните Admin JSON вне Android-проекта; передайте его только в Supabase Edge Function secrets согласно `backend/SETUP.md`.

Google Services Gradle plugin применяется условно, когда `app/google-services.json` существует. Без файла FCM выключен, а приложение остаётся доступным в демо-режиме и через Supabase. Никогда не кладите Firebase Admin JSON или Supabase service-role key в Android app.


FCM требует устройство с Google Play services (или Android Emulator с Google APIs). После добавления файла проверьте, что Android package name в Firebase совпадает в точности с `com.pulse.messenger`.
