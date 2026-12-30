# Pulse Messenger — Android 1.0.0

Android-мессенджер на Kotlin и Jetpack Compose. Проект содержит локальный демо-режим и многопользовательский backend на Supabase: авторизацию, личные/групповые чаты, сообщения, приватные вложения и realtime-обновления.

## Что добавлено в 1.0.0

- Серверные квитанции по каждому сообщению: отправлено, доставлено, прочитано.
- Отметки доставки и прочтения хранятся в `message_receipts`; статусы синхронизируются через Supabase Realtime.
- Push-интеграция Firebase Cloud Messaging: регистрация/удаление FCM-токенов устройства.
- Supabase Edge Function `send-push` для безопасной отправки push через Firebase Cloud Messaging HTTP v1 API.
- Уведомления открывают нужный чат по `chat_id`.
- Встроенный просмотр фотографий.
- Встроенное воспроизведение видео, аудио и голосовых сообщений через Media3.
- Документы по-прежнему открываются подходящим внешним приложением Android.
- Обновлены SQL-политики, RPC-функции, публикация Realtime и инструкции.

## Состав проекта

### Android-клиент
- Нижняя навигация: чаты, контакты, звонки, профиль.
- Демо-режим с локальным сохранением переписки.
- Email/password Auth через Supabase.
- Загрузка доступных чатов и истории через PostgREST.
- Отправка сообщений и входящие события через Supabase Realtime WebSocket.
- Личные чаты, группы и каналы через RPC `create_chat`.
- Прикрепление фотографий, видео, документов и запись голосовых сообщений.
- Приватный Supabase Storage bucket `pulse-media`, лимит 30 MiB на файл.
- Подписанные ссылки на приватные вложения сроком на 30 минут.
- Встроенные фото-/видеопросмотр и аудиоплеер.
- Зашифрованное хранение access/refresh token через Android Keystore (AES/GCM).
- Автоматическое обновление сессии.
- Условная интеграция FCM: включается только после добавления `app/google-services.json`.

### Backend
- Профили, чаты, участники, сообщения, вложения и реакции.
- RLS-политики на таблицах и приватном Storage.
- `create_chat`, `mark_chat_delivered`, `mark_chat_read` RPC.
- `message_receipts` для статусов сообщений.
- `push_tokens` с доступом только владельца токена.
- Supabase Edge Function `send-push`, которая использует Firebase Cloud Messaging HTTP v1 API и service-role ключ только на сервере.
- Realtime publication для `messages` и `message_receipts`.

## Быстрый запуск без backend

1. Откройте корневую папку проекта `pulse_messenger_android` в Android Studio.
2. Дождитесь Gradle Sync и установки Android SDK Platform 35.
3. Запустите приложение на эмуляторе или телефоне.
4. Выберите **Продолжить в демо-режиме**.

## Подключение Supabase

Подробные шаги — в `backend/SETUP.md`.

1. Создайте Supabase project.
2. Сделайте резервную копию существующей базы, затем выполните актуальный `backend/supabase_schema.sql` в SQL Editor.
3. Скопируйте `secrets.properties.example` в `secrets.properties` в корне проекта.
4. Укажите `SUPABASE_URL` и `SUPABASE_PUBLISHABLE_KEY`.
5. Выполните Gradle Sync и запустите приложение.
6. Для проверки создайте два аккаунта и откройте один чат на двух устройствах.

В Android-клиент помещается только publishable/anon key. Никогда не помещайте `service_role` / secret key в `secrets.properties`, исходники или APK.

## Подключение Firebase Push

Push отключён по умолчанию, пока в проект не добавлены Firebase credentials.

1. Создайте Firebase project и добавьте Android app с package name `com.pulse.messenger`.
2. Положите скачанный `google-services.json` в `app/google-services.json`.
3. Создайте Firebase Admin service-account JSON.
4. Разверните Edge Function и настройте Database Webhook по инструкции `backend/SETUP.md`.

Google Services Gradle plugin применяется условно, только если файл `app/google-services.json` существует. Firebase Admin JSON и Supabase service-role key должны храниться только в Supabase secrets.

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

**Ограничение проверки:** в среде подготовки архива не удалось загрузить Gradle 8.9 с `services.gradle.org` (`UnknownHostException`), и Android SDK здесь не настроен. Поэтому полный Android build и запуск на устройстве не подтверждены. Отдельно компилируется Kotlin-модуль моделей `MessengerModels.kt`; это не заменяет полную сборку приложения.

## Технологии

- Kotlin 2.0.21, JDK 17
- Android Gradle Plugin 8.7.3, Gradle 8.9
- Jetpack Compose + Material 3
- OkHttp 4.12.0, Kotlin Coroutines 1.9.0
- Supabase Auth, PostgREST, Realtime, Storage
- Firebase Cloud Messaging (Firebase BoM 35.3.0) (опциональная конфигурация)
- Coil 2.7.0
- AndroidX Media3 1.11.1
- minSdk 24, targetSdk 35, compileSdk 35

## Что ещё не реализовано

Pulse 1.0.0 — развиваемая основа, а не готовая замена Telegram/VK/WhatsApp. Пока нет WebRTC-аудио/видеозвонков, E2E-шифрования с безопасным обменом ключами, полноценного списка контактов устройства, историй, редактирования/ответов/реакций в UI, полноценной админ-панели групп и антиспам-механизмов. Статусы и push требуют применения новой SQL-схемы и настройки Firebase/Supabase на вашем backend.

## Структура

```text
pulse_messenger_android/
├── app/src/main/java/com/pulse/messenger/
│   ├── MainActivity.kt
│   ├── cloud/
│   ├── data/
│   └── push/PulseMessagingService.kt
├── backend/
│   ├── supabase_schema.sql
│   ├── SETUP.md
│   └── supabase/functions/send-push/index.ts
├── firebase/SETUP.md
├── secrets.properties.example
└── gradle/
```
