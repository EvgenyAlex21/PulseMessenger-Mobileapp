# Pulse Messenger — Android 1.1.0

Android-мессенджер на Kotlin + Jetpack Compose. В этой версии сохранён локальный демо-режим и добавлен реальный сетевой слой на Supabase: регистрация/вход, создание личных чатов, поиск пользователей, загрузка истории, отправка сообщений и получение новых сообщений через Realtime.

## Реализовано

### Клиент Android
- Нижняя навигация: чаты, контакты, звонки, профиль.
- Личные чаты, группы и каналы в списке.
- Экран переписки, исходящие/входящие сообщения, отметки времени.
- Поиск по списку чатов и фильтры по типу.
- Демо-режим с локальным сохранением переписки.
- Экран регистрации и входа по email/паролю через Supabase Auth.
- Поиск пользователей по имени/username.
- Создание личного чата с найденным пользователем.
- Загрузка доступных чатов и истории сообщений из Supabase PostgREST.
- Отправка сообщений в Supabase и получение новых сообщений через Supabase Realtime WebSocket.
- Access/refresh token хранится в зашифрованном виде с использованием Android Keystore (AES/GCM).
- Автоматическое обновление сессии по refresh token.

### Backend
- Профили пользователей и автоматическое создание профиля после регистрации.
- Чаты, участники, сообщения, вложения и реакции.
- RLS-политики на основные таблицы.
- RPC `create_chat` для создания личных чатов/групп/каналов и безопасной выдачи участникам доступа.
- Приватный Storage bucket `pulse-media` с проверкой членства в чате.
- Подключение таблицы `messages` к публикации Supabase Realtime.

## Что ещё не реализовано

Это уже подключаемая многопользовательская основа, но пока не полный функциональный аналог Telegram/VK/WhatsApp. В частности, ещё нужны:

- группы/каналы в интерфейсе создания и инструменты администрирования;
- отправка фотографий, видео, документов и голосовых сообщений через Storage;
- редактирование/удаление сообщений, ответы, реакции, статусы доставки и прочтения;
- push-уведомления через Firebase Cloud Messaging и серверные Edge Functions;
- аудио- и видеозвонки через WebRTC/VoIP;
- список контактов устройства, блокировки пользователей, жалобы, антиспам и лимиты;
- end-to-end шифрование и безопасный обмен ключами.

Звонки, истории, часть настроек и демо-контакты пока остаются демонстрационными. Не воспринимайте их как работающие сетевые сервисы.

## Технологии

- Kotlin 2.0.21, JDK 17
- Android Gradle Plugin 8.7.3, Gradle 8.9
- Jetpack Compose + Material 3
- OkHttp 4.12.0, Kotlin Coroutines 1.9.0
- Supabase Auth, PostgREST, Realtime, Storage
- minSdk 24, targetSdk 35, compileSdk 35

## Быстрый запуск в демо-режиме

1. Откройте папку проекта `pulse_messenger_android` в Android Studio.
2. Дождитесь Gradle Sync и установки Android SDK Platform 35.
3. Запустите приложение на эмуляторе или телефоне.
4. На стартовом экране нажмите **Продолжить в демо-режиме**.

Для первой сборки понадобится интернет, чтобы Gradle загрузил плагины и библиотеки.

## Подключение Supabase

Подробные шаги находятся в `backend/SETUP.md`. Кратко:

1. Создайте Supabase project.
2. Выполните SQL-скрипт `backend/supabase_schema.sql` в SQL Editor.
3. Скопируйте `secrets.properties.example` в `secrets.properties` в корне проекта.
4. Заполните `SUPABASE_URL` и `SUPABASE_PUBLISHABLE_KEY` значениями из Supabase Dashboard → Connect.
5. Сделайте Gradle Sync, затем запустите приложение и зарегистрируйте пользователя.
6. Для проверки переписки зарегистрируйте два аккаунта на двух устройствах/эмуляторах и создайте личный чат через кнопку `+`.

Используйте только publishable key (или legacy anon key). **Никогда не добавляйте `service_role` / secret key в Android-приложение.** Файл `secrets.properties` исключён из Git.

## Сборка APK

Из корня проекта:

```bash
./gradlew assembleDebug
```

В Windows:

```bat
gradlew.bat assembleDebug
```

APK будет создан в `app/build/outputs/apk/debug/app-debug.apk`.

В рабочей среде создания архива Gradle не смог скачать дистрибутив из-за отсутствия сетевого доступа (`UnknownHostException: services.gradle.org`), Android SDK также не был доступен. Поэтому данная версия не была собрана и проверена на эмуляторе в этой среде. Сборку необходимо выполнить в Android Studio после загрузки зависимостей.

## Структура

```text
pulse_messenger_android/
├── app/src/main/java/com/pulse/messenger/
│   ├── MainActivity.kt
│   ├── cloud/
│   │   ├── AuthScreen.kt
│   │   ├── SupabaseGateway.kt
│   │   └── SupabaseSession.kt
│   └── data/
│       ├── LocalMessengerStore.kt
│       └── MessengerModels.kt
├── backend/
│   ├── SETUP.md
│   └── supabase_schema.sql
├── secrets.properties.example
├── gradle/
└── README.md
```

## Безопасность и ограничения

- Android-клиент содержит только публичный publishable/anon key; защита данных обеспечивается RLS и проверкой пользователя по JWT.
- Токены сессии шифруются ключом Android Keystore; service-role ключ в приложении не используется.
- В текущей realtime-реализации используется Postgres Changes для таблицы `messages`. Для высокой нагрузки Supabase рекомендует Broadcast с приватными каналами и отдельными RLS-политиками — это целевой вариант для production.
- Перед публикацией проверьте SQL-политики и лимиты в отдельном Supabase-проекте, включите CAPTCHA/лимиты Auth и настройте SMTP для писем подтверждения.
