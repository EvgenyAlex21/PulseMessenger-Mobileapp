- Для серверных расширенных фильтров общего поиска выполните `backend/migrations/20261226_global_search_advanced_filters.sql` в Supabase SQL Editor после миграции `20261226_global_search_attachments.sql`.
- Миграция `20261226_global_search_pagination.sql` заменяет прежнюю сигнатуру RPC-функции на новую с параметрами сортировки и смещения; исходная миграция 4.18.0 остаётся без изменений.
- Для постраничной загрузки и сортировки общего поиска выполните новую миграцию `backend/migrations/20261226_global_search_pagination.sql` после `20261226_global_search_advanced_filters.sql`.
- **1.0.0:** история последних поисковых запросов, очистка истории и сохранённые поиски с полным набором фильтров; повторный запуск одним нажатием.
- **4.19.0:** общий поиск загружает результаты страницами по 50 записей; добавлена сортировка по релевантности или дате, а совпадения нескольких файлов одного сообщения объединяются.
- **4.18.0:** общий поиск получил фильтры по периоду, автору (имя/username), типу сообщения и диапазону размера вложения; фильтрация выполняется на сервере Supabase.
- **4.17.0:** общий поиск находит вложения по имени файла и MIME-типу; добавлен фильтр «Вложения», а результат открывает чат и исходное сообщение.

- **4.16.0:** переход из общего поиска по сообщению теперь открывает нужный чат и конкретное сообщение; при необходимости сообщение предварительно загружается из Supabase.

- **4.15.0:** добавлен поиск по всей доступной серверной истории текущего облачного чата; найденные сообщения подгружаются в ленту и доступны для перехода.

- **4.14.0:** переход по цитате теперь подгружает исходное сообщение из Supabase, если оно находится за пределами текущей страницы истории, затем прокручивает чат к нему и подсвечивает его.

# Pulse Messenger — Android 3.6.0

## Что нового в 3.6.0

- Настройки прав групп доступны владельцу: разрешение обычным участникам отправлять сообщения, право администраторов менять название и закреплять сообщения.
- Серверные ограничения через Supabase RPC и RLS; клиентские переключатели не являются единственным уровнем защиты.
- Миграция `backend/migrations/20261226_group_permissions.sql` применяется после `20261226_group_management.sql`.


Android-мессенджер на Kotlin и Jetpack Compose. Проект содержит локальный демо-режим и Supabase backend для многопользовательской переписки: авторизацию, личные/групповые чаты, сообщения, приватные вложения и realtime-обновления.

## Что добавлено в 1.6.0

- 1:1 аудио- и видеозвонки на WebRTC с peer-to-peer передачей медиа.
- Вызов из личного облачного чата, входящий экран, принятие, отклонение и завершение звонка.
- Управление микрофоном и камерой во время звонка.
- Сигналинг через `call_sessions` и `call_ice_candidates` в Supabase: SDP offer/answer и ICE-кандидаты.
- RLS-политики разрешают звонки только между пользователями существующего личного чата; ограничены участники и допустимые переходы статусов.
- STUN по умолчанию и настраиваемый TURN для сетей, где прямое соединение невозможно.

## Что добавлено в 1.5.0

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
- WebRTC 1:1 аудио-/видеозвонки с входящим экраном, принятием/отклонением, микрофоном и камерой.

### Backend
- Профили пользователей с username, био и аватаром, чаты, участники, сообщения, вложения, реакции, квитанции и push-токены.
- `pinned_messages` для закреплений.
- `user_presence` для online/last-seen и privacy flags.
- `call_sessions` и `call_ice_candidates` для защищённого по RLS сигналинга звонков; Edge Function `turn-credentials` для краткоживущих TURN credentials.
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
4. Затем для любой существующей базы до 1.5.0 выполните `backend/migrations/20261225_profile_customization.sql`.
5. Выполните `backend/migrations/20261225_webrtc_calls.sql` для звонков.
6. Скопируйте `secrets.properties.example` в `secrets.properties` в корне проекта.
7. Укажите `SUPABASE_URL` и `SUPABASE_PUBLISHABLE_KEY`.
8. При наличии TURN-сервера настройте Edge Function по `backend/SETUP.md` и внесите публичный `WEBRTC_TURN_URL`.
9. Выполните Gradle Sync и запустите приложение.
10. Для проверки создайте два аккаунта и откройте один личный чат на двух устройствах.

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

## Звонки и сетевые настройки 1.6.0

1. Добавьте `app/src/main/AndroidManifest.xml` permissions для RECORD_AUDIO и CAMERA (уже включены в проект); Android спросит разрешения при первом звонке.
2. Для теста на двух устройствах создайте личный чат между двумя облачными аккаунтами. Нажмите телефон/видеокамеру в заголовке чата.
3. Для STUN используется `stun:stun.l.google.com:19302`. STUN не обеспечивает связь во всех NAT/мобильных сетях.
4. Для надёжной работы в production настройте собственный TURN-сервер (например, coturn) и разверните Edge Function `turn-credentials` по инструкции `backend/SETUP.md`. В `secrets.properties` указывается только публичный `WEBRTC_TURN_URL`; секрет coturn хранится в Supabase secrets, а клиент получает временные учётные данные.
5. SDP/ICE сигналинг опрашивается через Supabase REST каждые ~900 мс только во время активного звонка. Сам аудио-/видеопоток идёт напрямую между устройствами после установки ICE-соединения.
6. Экран входящего вызова пока появляется, когда приложение запущено и пользователь авторизован. Фоновое пробуждение/показ входящего вызова через FCM Call Push ещё не реализовано.

## Ограничения 1.5.0

- Профиль редактируется только после входа в облачный аккаунт; локальный демо-профиль остаётся демонстрационным.
- Аватары находятся в публичном bucket, поэтому не загружайте туда конфиденциальные изображения.
- В 1.6.0 WebRTC peer-to-peer звонки добавлены, но требуют обязательного тестирования на реальных устройствах и сетях; TURN следует настроить перед production.

## Ограничения 1.4.0

- Пересылка сейчас работает для текста; медиа-вложения не дублируются в целевом чате.
- Typing работает только в активной открытой беседе и является временным Realtime Broadcast событием.
- Online/last-seen обновляется периодическим heartbeat; после принудительного завершения приложения online-состояние истекает по таймауту.
- Статусы приватности хранятся на сервере, но синхронизация настроек между устройствами требует войти в тот же аккаунт.
- Нет E2E-шифрования с безопасным управлением ключами, антиспам-системы и админ-панели каналов.
- Это развиваемая основа мессенджера, а не готовая замена Telegram/VK/WhatsApp.

## Технологии

- Kotlin 2.0.21, JDK 17
- Android Gradle Plugin 8.7.3, Gradle 8.9
- Jetpack Compose + Material 3
- OkHttp 4.13.0, Kotlin Coroutines 1.9.0
- Supabase Auth, PostgREST, Realtime, Storage
- Firebase Cloud Messaging (опционально)
- WebRTC Android SDK `io.github.webrtc-sdk:android:150.7871.10`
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
├── app/src/main/java/com/pulse/messenger/calls/ (WebRTC peer client, call controller)
├── backend/
│   ├── supabase_schema.sql
│   ├── migrations/20261225_profile_customization.sql
│   ├── migrations/20261225_webrtc_calls.sql
│   ├── migrations/20261225_messaging_features.sql
│   ├── SETUP.md
│   └── supabase/functions/
│       ├── send-push/index.ts
│       └── turn-credentials/index.ts
├── app/src/test/java/com/pulse/messenger/data/ProfileRulesTest.kt
├── firebase/SETUP.md
├── secrets.properties.example
└── gradle/
```


## Pulse Messenger 1.7.0

### Новое
- Демонстрация экрана в активном видеозвонке через Android MediaProjection и замену outgoing WebRTC video track.
- Foreground service для микрофона/камеры/MediaProjection во время звонка в фоне.
- Входящие звонки через data-only Firebase Cloud Messaging.
- Call notification с действиями «Ответить» и «Отклонить», обработкой разрешений на микрофон/камеру и ограниченным временем показа.
- Расширен `send-push`: он обрабатывает INSERT для `messages` и `call_sessions`.

### Обновление Supabase
Повторного SQL не требуется для этих функций. В Supabase Dashboard → Database → Webhooks добавьте отдельный webhook для `public.call_sessions`, событие `INSERT`, endpoint Edge Function `send-push` и тот же заголовок `x-pulse-webhook-secret`, что используется webhook сообщений. Повторно разверните функцию:

```bash
supabase functions deploy send-push --no-verify-jwt
```

В Firebase оставьте `google-services.json` в `app/`. Убедитесь, что в Supabase Secrets настроены `FIREBASE_SERVICE_ACCOUNT` и `PULSE_WEBHOOK_SECRET`. Для фоновых звонков приложение использует foreground service; для демонстрации экрана Android каждый раз показывает системный диалог MediaProjection.

### Ограничения 1.7.0
- Текущая WebRTC-сессия по-прежнему 1:1. Групповая конференция с несколькими удалёнными участниками и SFU не включена.
- Экран можно демонстрировать в видеозвонке, но нет отдельной панели миниатюр/удалённых участников.
- Доставка full-screen call intent зависит от версии Android, разрешений и политики ОС. Если полноэкранный режим недоступен, уведомление всё равно содержит действия звонка.
- APK не приложен; локальная сборка требует Android SDK и Gradle dependencies.


## Pulse Messenger 1.8.0 — инфраструктура групповых звонков (SFU)

В этой версии добавлена серверная основа для групповых конференций на LiveKit SFU:

- `backend/migrations/20261226_group_calls_sfu.sql` создаёт комнаты групповых звонков и участников, включает RLS и запрещает клиентскую запись напрямую.
- `backend/supabase/functions/start-group-call/` создаёт комнату только для авторизованного участника соответствующего чата.
- `backend/supabase/functions/livekit-token/` проверяет авторизацию и членство в чате, затем выдаёт короткоживущий LiveKit JWT (10 минут). Постоянный API secret остаётся в Supabase Secrets.
- `GroupCallModels.kt` содержит модели состояния конференции и участников.

### Настройка LiveKit SFU

1. Разверните собственный LiveKit Server или используйте LiveKit Cloud.
2. В Supabase → Edge Functions → Secrets добавьте `LIVEKIT_URL`, `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET`. Не добавляйте `LIVEKIT_API_SECRET` в Android `secrets.properties` и не помещайте его в APK.
3. Выполните `backend/migrations/20261226_group_calls_sfu.sql`.
4. Разверните функции:

```bash
supabase functions deploy start-group-call
supabase functions deploy livekit-token
```

5. Клиент сначала вызывает `start-group-call` с `chat_id`, затем `livekit-token` с возвращённым `room.id`. Полученные `server_url` и `token` предназначены для LiveKit SDK.

### Честный статус 1.8.0

Это серверная инфраструктура и контракты для перехода от 1:1 P2P к SFU. Android UI/LiveKit SDK ещё не подключены: групповые аудио-/видеозвонки не следует считать готовыми в этой версии. Следующий шаг — интегрировать LiveKit Android SDK в экран звонка, реализовать публикацию/подписку на треки, сетку участников, управление ролями и синхронизацию завершения комнаты.


## Pulse Messenger 1.9.0 — групповые конференции LiveKit

В Android-клиент добавлена зависимость `io.livekit:livekit-android:2.32.0` и `LiveKitGroupCallClient`. В облачном групповом чате появилась кнопка группового звонка: клиент создаёт комнату через `start-group-call`, получает краткоживущий JWT через `livekit-token`, подключается к SFU и публикует микрофон. В панели доступны включение/выключение микрофона и камеры.

Перед запуском:
1. Разверните миграцию `backend/migrations/20261226_group_calls_sfu.sql`.
2. Разверните Edge Functions `start-group-call` и `livekit-token`.
3. Установите Secrets `LIVEKIT_URL`, `LIVEKIT_API_KEY`, `LIVEKIT_API_SECRET` в Supabase.
4. Убедитесь, что URL LiveKit начинается с `wss://` и доступен устройствам.
5. Синхронизируйте Gradle — добавлен Maven Central и JitPack.

Важно: в 1.9.0 подключён реальный SFU-аудиоканал и управление публикацией микрофона/камеры. Отображение удалённых видеотреков в сетке участников, демонстрация экрана именно в групповой комнате, список участников в UI и обработчик выхода участника ещё требуют следующего этапа. Существующие индивидуальные WebRTC-звонки сохранены.

## Pulse Messenger 2.0.0 — групповой видеозвонок

Групповой звонок переведён на Compose Components LiveKit (`livekit-android-compose-components:2.4.2`). `RoomScope` управляет соединением, `rememberParticipants` отображает актуальное количество участников, `rememberTracks` получает подписанные camera/screen-share треки, а `VideoTrackView` выводит их в адаптивную сетку. Добавлены управление микрофоном, запрос разрешения и публикация камеры, а также системный MediaProjection consent flow для демонстрации экрана в LiveKit.

### Настройка и ограничения 2.0.0

- Требуется доступный LiveKit SFU URL и серверная Edge Function выдачи короткоживущего токена из предыдущих версий.
- Для видео и демонстрации экрана пользователь должен явно предоставить разрешения Android; захват экрана начинается только после системного подтверждения.
- Демонстрация экрана зависит от поддержки screen-share на используемом LiveKit сервере.
- Видеосетка показывает только опубликованные и подписанные треки; участник без камеры остаётся в счётчике участников, но отдельная карточка без видео пока не формируется.
- Полная Gradle-сборка и тест звонка на физических устройствах не подтверждены в этой среде: `services.gradle.org` не разрешается по DNS.


## Release 2.0.0

Android `versionName=4.4.0`, `versionCode=35`. See CHANGELOG for changes.

## Pulse Messenger 2.2.0 — Social Feed

The 2.2.0 release adds a cloud-backed text feed:

- Publish text posts (up to 2,000 characters).
- Browse the latest 100 posts with author details and timestamps.
- Like and unlike posts; like counts and your own like state are displayed.
- The feed is available in the **Лента** bottom-navigation tab after signing in.

### Supabase migration

Apply `backend/migrations/20261226_social_feed.sql` in the Supabase SQL Editor after the previous migrations. It creates `social_posts` and `social_post_likes`, enables row-level security, and exposes the `list_social_feed`, `create_social_post`, and `toggle_social_post_like` RPC functions to authenticated users.

This release supports text-only posts. Image/video publishing, comments, stories, and feed pagination are future work. The migration and live Supabase integration must be tested in the target Supabase project before production use.

## Pulse Messenger 2.1.0 — Friends

Apply `backend/migrations/20261226_social_graph.sql` in the Supabase SQL Editor after the base schema and earlier migrations. The Contacts tab becomes the Friends hub: add a person by `@username`, accept or decline incoming requests, see outgoing requests, and open a personal chat with an accepted friend. The feature uses authenticated RPCs and RLS; no service-role key belongs in the Android app.


### Pulse Messenger 2.3.0 — комментарии к публикациям

Для включения комментариев выполните в Supabase SQL Editor миграцию `backend/migrations/20261226_social_comments.sql` после миграций социальной ленты и социального графа. В ленте можно раскрыть комментарии к записи, просмотреть существующие и отправить новый комментарий (до 1000 символов).

В этой версии поддерживаются текстовые публикации и комментарии. Загрузка фото/видео и истории пока не реализованы.


## Social feed images (2.4.0)

Apply `backend/migrations/20261226_social_media.sql` after the social feed and comments migrations. It creates/configures the `pulse-social-media` Storage bucket, restricts uploads and deletes to the authenticated user's own folder, and extends the feed RPC with image metadata. The bucket is public-read so feed images can be rendered without expiring signed URLs; uploads remain authenticated. Supported formats: JPEG, PNG, WebP and GIF. Maximum upload size: 15 MB.


### Pulse 2.5.0 — Stories
1. Выполните миграции социальной сети в порядке: `20261226_social_graph.sql`, `20261226_social_feed.sql`, `20261226_social_comments.sql`, `20261226_social_media.sql`, затем `20261226_social_stories.sql`.
2. Миграция создаёт bucket `pulse-stories`, таблицы историй и просмотров, а также RPC-функции для создания, получения и отметки просмотра.
3. Истории видны автору и пользователям, которые являются его друзьями; срок показа — 24 часа.

Примечание: просроченные истории исключаются из API-выдачи автоматически. Файлы в Storage физически не удаляются этой миграцией; для очистки хранилища настройте отдельную периодическую задачу удаления объектов с истёкшими историями.

### Pulse 2.6.0 — Public channels

Apply `backend/migrations/20261226_channels.sql` after the previous social migrations. The Channels tab supports public channel discovery, channel creation, subscriptions, and text posts. Only channel owners/administrators can publish; members can read channel posts. Private channels, invite links, and additional administrator management are not included yet.


## Version 2.7.0 — Private channels

This release adds private channels and invitation codes. Apply `backend/migrations/20261226_private_channels.sql` after `backend/migrations/20261226_channels.sql`. Channel owners and administrators can generate an invitation code from the private channel screen; invited users enter that code in the Channels tab. Codes are reusable and remain valid until a new code is generated for the channel.

Private channels are listed only for their members through the authenticated `list_my_channels` RPC. Keep the Supabase RLS policies from the earlier channels migration enabled.


### Version 2.8.0 — channel moderation
Apply `backend/migrations/20261226_channel_moderation.sql` after `20261226_private_channels.sql`. Channel owners/admins can pin one post, delete channel posts, and revoke the current private invite code.

## Обновление 2.9.0: управление участниками каналов

Примените `backend/migrations/20261226_channel_membership_management.sql` после миграции `20261226_channel_moderation.sql`. В экране канала администраторы видят список участников. Владелец может назначать и снимать администраторов. Владелец и администраторы могут удалять обычных участников; администратор не может менять роли или удалять других администраторов. Участники могут покинуть канал. Владелец должен сначала передать владение (функция передачи владения пока не реализована).

## Обновление 3.0.0: панель владельца канала

Примените `backend/migrations/20261226_channel_owner_controls.sql` после миграции `20261226_channel_membership_management.sql`. Владелец может менять название/описание, переключать публичность, передавать владение участнику канала по username и удалять канал. Передача владения необратимо меняет роли: прежний владелец становится участником, выбранный участник — владельцем. Для передачи новый владелец должен уже состоять в канале. Переключение в публичный режим отзывает старый код приглашения.

## 3.1.0 — Push-уведомления социальных событий

Обновлена Supabase Edge Function `backend/supabase/functions/send-push/index.ts`. Помимо сообщений и звонков, она обрабатывает INSERT-события таблиц `social_post_comments`, `social_post_likes`, `friend_requests` и `pulse_channel_messages`. Для включения этих типов уведомлений создайте дополнительные Database Webhooks согласно разделу 6 `backend/SETUP.md`, затем разверните функцию: `supabase functions deploy send-push --no-verify-jwt`. Существующие secrets `PULSE_WEBHOOK_SECRET` и `FIREBASE_SERVICE_ACCOUNT` остаются обязательными. Уведомления отображаются через существующий Android FCM-сервис; переход сразу к конкретному комментарию/публикации пока не поддержан.

## Обновление 3.2.0: центр уведомлений

Примените `backend/migrations/20261226_notification_center.sql` после миграций социальной сети и каналов. В приложении появилась вкладка «Уведомления»: можно просматривать события, отмечать их прочитанными по одному или все сразу, а также удалять отдельные уведомления. Серверные триггеры создают записи для новых комментариев и лайков к публикациям, входящих заявок в друзья и новых публикаций в каналах. Уведомления доступны только их получателю.

## Обновление 3.3.0: настройки уведомлений

Примените `backend/migrations/20261226_notification_preferences.sql` после `20261226_notification_center.sql`. В центре уведомлений нажмите значок шестерёнки, чтобы включить или отключить категории: комментарии, лайки, заявки в друзья и публикации каналов. Настройки хранятся на сервере и применяются к новым уведомлениям внутри приложения. Эта версия не меняет настройки push-доставки FCM.

## Обновление 3.4.0: единый поиск

В списке чатов нажмите значок лупы в верхней панели. Глобальный поиск находит сообщения в доступных пользователю чатах, публикации социальной ленты, открытые/доступные каналы и профили. Результаты можно отфильтровать по категориям. Для серверного поиска примените `backend/migrations/20261226_global_search.sql` после основных миграций Pulse.

## Обновление 3.5.0: управление групповыми чатами

Откройте групповой чат и нажмите значок информации в верхней панели. Экран управления показывает участников и роли, позволяет переименовать группу, добавлять пользователей по `username`, менять роли администраторов и удалять участников согласно полномочиям. Владелец при выходе передаёт владение следующему участнику; если он остался один, группа удаляется.

Для серверной части примените `backend/migrations/20261226_group_management.sql` после базовой схемы и миграций сообщений.

### Версия 3.6.0 — права групп

В настройках группы владелец может управлять отправкой сообщений обычными участниками, а также разрешать или запрещать администраторам менять название и закреплять сообщения. Для включения серверных ограничений примените `backend/migrations/20261226_group_permissions.sql` после миграции управления группами.


### Pulse Messenger 3.7.0 — group moderation
- Owners and admins can temporarily restrict a regular member from sending messages for one hour.
- The owner or an admin can remove an active restriction; admins can moderate regular members only.
- Owners and admins can inspect the latest moderation actions in the group management screen.
- Apply `backend/migrations/20261226_group_moderation.sql` after the group management and group permissions migrations.
- Restrictions are enforced server-side through `group_member_can_send`; changing the Android UI cannot bypass them.


### Pulse Messenger 3.8.0 — message moderation
- Group owners and admins can remove another member's message for everyone from the message actions menu.
- Group pinning is checked server-side: owner always has access, admin pinning follows the group setting, and members can pin their own messages.
- The moderation journal now records membership changes, role changes, group renames, moderator deletions, and moderator pin/unpin actions.
- Apply `backend/migrations/20261226_group_message_moderation.sql` after the previous group-management and moderation migrations.


### Pulse Messenger 3.9.0 — mentions and pinned messages
- Mention a group participant by writing `@username` in a text message. The mentioned participant receives an in-app notification if they belong to that group.
- Mention notifications have their own notification preference (`message_mention`).
- The chat displays up to three pinned messages in the top pinned area.
- Apply `backend/migrations/20261226_group_mentions.sql` after notification center/preferences and group migrations.


### Pulse Messenger 4.0.0 — group activities
Open **Активности** in a group chat to create and vote in polls or schedule events. Polls support 2–10 options and one changeable vote per member; poll creator, admins and owner can close them. Events include a title, description and future start time in ISO 8601 format. Apply `backend/migrations/20261226_group_activities.sql` before use.


### Group activities 4.1.0
Apply `backend/migrations/20261226_group_activities_v2.sql` after the 4.0.0 group activities migration.
Group events now support attendance responses (Going / Maybe / Can't attend), response totals, and cancellation by the creator. Group activity lists refresh automatically every 15 seconds while the screen is open. This is periodic polling, not a Supabase Realtime subscription.


### Group activities 4.2.0
After applying the 4.0.0 and 4.1.0 group-activity migrations, apply `backend/migrations/20261226_group_activities_v3.sql`.
Poll creators can mark a poll as anonymous. The list RPC returns totals and whether the current user voted for each option, but does not return voter identities. The underlying vote rows remain protected by RLS and direct table access is revoked.


### Group activities 4.3.0
Apply `backend/migrations/20261226_group_activities_v4.sql` after the previous group activity migrations. Event creators can edit title, description, and start time. The RPC also permits group owners and admins; all permissions are enforced server-side.


### Group activities 4.4.0

Poll creators can now delete their polls from the group activities screen. The operation asks for confirmation and removes associated votes and options on the server. Group owners and admins are also authorized by the database RPC. Apply `backend/migrations/20261226_group_activities_v5.sql` after migrations v1–v4.
\n### Групповые активности — завершение управления опросами (4.5.0)\nАвтор может изменить вопрос, варианты и режим анонимности, пока в опросе нет голосов и он не завершён. После первого голоса сервер запрещает изменение, чтобы не нарушать целостность результатов. Для установки примените миграции групповых активностей по порядку, включая `20261226_group_activities_v6.sql`.\n
### Пересылка сообщений (4.6.0)
Пересылка поддерживает текст и вложения. При пересылке вложения приложение получает временную ссылку на исходный файл, скачивает его и загружает отдельную копию в хранилище выбранного чата. Исходное сообщение не удаляется и не изменяется. Для больших файлов действует общий лимит вложений 30 МБ.


## Версия 4.7.0

- Добавлен поиск по тексту и именам вложений внутри открытой переписки.
- Результаты можно последовательно просматривать кнопками «Ранее» и «Позже».
- При переходе к совпадению список сообщений прокручивается к нему, найденное сообщение подсвечивается.
- Поиск работает по истории, которая уже загружена в приложении; это не отдельный серверный поиск по всей архивной переписке.


## Версия 4.8.0

- История облачного чата загружается страницами по 50 сообщений: сначала последние сообщения.
- Добавлена ручная подгрузка более ранних сообщений в начале списка.
- Для пагинации используется серверный курсор `created_at`; уже загруженные сообщения не дублируются.
- В локальной модели сообщения хранится исходный `created_at`, чтобы продолжать загрузку с правильной позиции.


## Версия 4.9.0

- Добавлена плавающая кнопка перехода к последним сообщениям.
- Кнопка появляется, когда пользователь прокрутил историю вверх, и позволяет быстро вернуться вниз.
- Сохранены постраничная загрузка предыдущих сообщений и поиск внутри переписки.


## Версия 4.13.0

- Убран фиксированный разделитель «Сегодня» для всей переписки.
- История сообщений теперь визуально разделяется по календарным дням.
- Для текущего дня отображается «Сегодня», для предыдущего — «Вчера», для остальных — дата с месяцем и годом.
- Сохранена одна lazy-строка на сообщение, поэтому навигация поиска и переход к последним сообщениям продолжают использовать прежние индексы.
