# Pulse Messenger — Android 1.0.0

Android-мессенджер на Kotlin и Jetpack Compose. Проект содержит локальный демо-режим и Supabase backend для многопользовательской переписки: авторизацию, личные/групповые чаты, сообщения, приватные вложения и realtime-обновления.

## Что добавлено в 1.0.0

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

### Backend
- Профили пользователей с username, био и аватаром, чаты, участники, сообщения, вложения, реакции, квитанции и push-токены.
- `pinned_messages` для закреплений.
- `user_presence` для online/last-seen и privacy flags.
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
4. Затем для любой существующей базы до 1.0.0 выполните `backend/migrations/20261225_profile_customization.sql`.
5. Скопируйте `secrets.properties.example` в `secrets.properties` в корне проекта.
6. Укажите `SUPABASE_URL` и `SUPABASE_PUBLISHABLE_KEY`.
7. Выполните Gradle Sync и запустите приложение.
8. Для проверки создайте два аккаунта и откройте один чат на двух устройствах.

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

## Ограничения 1.0.0

- Профиль редактируется только после входа в облачный аккаунт; локальный демо-профиль остаётся демонстрационным.
- Аватары находятся в публичном bucket, поэтому не загружайте туда конфиденциальные изображения.
- Реальные аудио-/видеозвонки через WebRTC пока не реализованы: экран звонков предыдущих версий — журнал/демо UI. Для следующего этапа нужны WebRTC peer connection, сигналинг, STUN/TURN и тестирование на реальных сетях.

## Ограничения 1.4.0

- Пересылка сейчас работает для текста; медиа-вложения не дублируются в целевом чате.
- Typing работает только в активной открытой беседе и является временным Realtime Broadcast событием.
- Online/last-seen обновляется периодическим heartbeat; после принудительного завершения приложения online-состояние истекает по таймауту.
- Статусы приватности хранятся на сервере, но синхронизация настроек между устройствами требует войти в тот же аккаунт.
- Нет настоящих VoIP-звонков через WebRTC, E2E-шифрования с безопасным управлением ключами, антиспам-системы и админ-панели каналов.
- Это развиваемая основа мессенджера, а не готовая замена Telegram/VK/WhatsApp.

## Технологии

- Kotlin 2.0.21, JDK 17
- Android Gradle Plugin 8.7.3, Gradle 8.9
- Jetpack Compose + Material 3
- OkHttp 4.12.0, Kotlin Coroutines 1.9.0
- Supabase Auth, PostgREST, Realtime, Storage
- Firebase Cloud Messaging (опционально)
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
├── backend/
│   ├── supabase_schema.sql
│   ├── migrations/20261225_profile_customization.sql
│   ├── migrations/20261225_messaging_features.sql
│   ├── SETUP.md
│   └── supabase/functions/send-push/index.ts
├── app/src/test/java/com/pulse/messenger/data/ProfileRulesTest.kt
├── firebase/SETUP.md
├── secrets.properties.example
└── gradle/
```
