# Pulse Messenger Android 1.0.0 — полная инструкция по настройке и первому запуску

**Версия исходников:** `1.0.0` (`versionCode 92`)  
**Платформа инструкции:** Windows 10/11, Android Studio, удалённый Supabase project.  
**Исходная структура:** архив `PulseMessenger-Mobileapp-v1.0.0(1).zip`.

Это инструкция для ситуации, когда проект ещё ни разу не запускался и Supabase не настраивался. Рекомендуемый маршрут: сначала поднять отдельный тестовый Supabase project, применить к нему все SQL-файлы, настроить Email Auth, затем собрать Android-приложение и проверить обмен сообщениями на двух аккаунтах.

> **Важно о статусе релиза.** Это подготовка окружения и запуск исходников, а не подтверждение production-готовности. В `RELEASE_VALIDATION_1.0.0.md` прямо указано, что полноценная сборка Gradle/Kotlin, применение SQL к PostgreSQL, runtime-проверка Edge Functions и тестирование на физических устройствах не проводились. В частности, production MLS E2E не активирован, wallet-функции выключены, а production ML-модель не поставляется. Не начинайте с production-базы и не включайте платёжные/E2E-функции только потому, что они присутствуют в интерфейсе.

---

## 0. Что будет настроено в результате

После выполнения обязательных шагов у вас должны быть:

- отдельный Supabase project для разработки;
- созданные таблицы, RPC, триггеры, RLS-политики, Storage buckets и миграционная история;
- работающий базовый вход по Email и паролю;
- Android-проект с настроенным `secrets.properties`;
- собранный Debug APK или установленное приложение;
- возможность проверить регистрацию и переписку между двумя тестовыми аккаунтами.

Необязательные сервисы (Firebase Push, TURN, LiveKit, Tenor GIF, OpenAI transcription, Stripe, Ads, Wallet, Ops и планировщики) на первом этапе не нужны. Они описаны ниже отдельно.

## 1. Подготовьте папку проекта

1. Скачайте архив `PulseMessenger-Mobileapp-v1.0.0.zip`.
2. Создайте удобную папку, например `D:\Projects\PulseMessenger-Mobileapp`.
3. Распакуйте архив полностью в неё.
4. Найдите корневую папку Android-проекта. В ней должны находиться:

```text
PulseMessenger-Mobileapp/
├── app/
├── backend/
│   ├── migrations/
│   ├── supabase/
│   │   ├── config.toml
│   │   └── functions/
│   ├── supabase_schema.sql
│   └── SETUP.md
├── gradle/
├── gradlew
├── gradlew.bat
├── settings.gradle.kts
├── build.gradle.kts
├── secrets.properties.example
└── README.md
```

Папка, содержащая `settings.gradle.kts`, — это **корень проекта**. Не открывайте в Android Studio только `app` или `backend`.

5. Не удаляйте и не переименовывайте папки `backend/migrations` и `backend/supabase`.
6. Откройте PowerShell и перейдите в корень проекта:

```powershell
cd "D:\Projects\PulseMessenger-Mobileapp"
```

Путь замените на тот, куда вы распаковали архив.

## 2. Установите Android Studio, JDK и Android SDK

### 2.1. Android Studio

Скачайте и установите [Android Studio](https://developer.android.com/studio). При первом запуске пройдите Setup Wizard и согласитесь установить рекомендуемые Android SDK-компоненты.

### 2.2. JDK 17

Проект использует Android Gradle Plugin `8.9.1`, Gradle Wrapper `8.11.1`, Kotlin `2.4.21` и компилирует Java/Kotlin с target `17`. Для предсказуемой сборки выберите JDK 17. Kotlin компилируется в JVM-процессе Gradle с heap до 6 ГБ; для этой конфигурации рекомендуется не менее 16 ГБ оперативной памяти.

1. Установите JDK 17, например [Eclipse Temurin 17](https://adoptium.net/temurin/releases/?version=17).
2. В Android Studio откройте **File → Settings → Build, Execution, Deployment → Build Tools → Gradle**.
3. В поле **Gradle JDK** выберите установленный JDK 17.
4. Нажмите **Apply**.

Не обновляйте версии Gradle и Android Gradle Plugin только из-за предложения Android Studio. Сначала попробуйте собрать проект на версиях, уже зафиксированных в исходниках.

### 2.3. Android SDK 36

1. Откройте **Tools → SDK Manager**.
2. На вкладке **SDK Platforms** выберите **Android 16 / API 36** и установите Android SDK Platform 36.
3. На вкладке **SDK Tools** убедитесь, что установлены:
   - Android SDK Build-Tools 35.x;
   - Android SDK Platform-Tools;
   - Android Emulator (если будете использовать эмулятор).
4. Нажмите **Apply** и дождитесь установки.

В проекте `compileSdk = 36`, `targetSdk = 35`, `minSdk = 24`. Это означает, что для запуска нужен Android 7.0/API 24 или новее; для разработки удобнее использовать эмулятор API 35 либо современный физический телефон.

## 3. Создайте Supabase project

Для первого запуска используйте отдельный проект разработки. Не подключайте к нему существующую рабочую базу и не применяйте эти миграции к проекту, где уже есть важные данные.

1. Откройте [Supabase](https://supabase.com/dashboard) и войдите в аккаунт.
2. Создайте Organization, если Supabase попросит.
3. Нажмите **New project**.
4. Заполните:
   - **Name:** например `pulse-messenger-dev`;
   - **Database Password:** придумайте длинный уникальный пароль и сохраните его в менеджере паролей;
   - **Region:** выберите регион, подходящий для ваших тестов и пользователей;
   - **Pricing Plan:** для начала можно выбрать доступный тестовый план.
5. Дождитесь окончания создания проекта.
6. Откройте **Project Settings → General** или карточку проекта и сохраните **Project Reference / Project ID**.
7. Откройте **Connect** или **Project Settings → API Keys** и найдите:
   - **Project URL** — вида `https://PROJECT_REF.supabase.co`;
   - **Publishable key** — начинается с `sb_publishable_`.

Для Android-клиента нужен именно **Publishable key**. Если в старом проекте ещё нет нового типа ключей, приложение также принимает legacy `anon` key. Никогда не используйте в APK `sb_secret_...` или legacy `service_role` key: это серверные ключи с повышенными привилегиями, которые обходят RLS.

Сохраните Project Reference, URL и Database Password. Они нужны на следующих шагах. **Не присылайте пароль базы данных или secret/service-role key в чат и не сохраняйте их в исходниках.**

Официально: [Supabase API keys](https://supabase.com/docs/guides/getting-started/api-keys).

## 4. Установите Supabase CLI на Windows

CLI нужен, чтобы авторизоваться, привязать локальную папку к облачному проекту и выполнить все миграции в правильном порядке.

### Рекомендуемый способ — Scoop

Если Scoop уже установлен, откройте PowerShell и выполните:

```powershell
scoop bucket add supabase https://github.com/supabase/scoop-bucket.git
scoop install supabase
supabase --version
```

Если команда `scoop` не найдена, сначала установите Scoop по его [официальной инструкции](https://scoop.sh/), затем повторите команды выше.

Альтернативный вариант через npm описан в [официальной инструкции Supabase CLI](https://supabase.com/docs/guides/local-development/cli/getting-started). При установке CLI через npm требуется Node.js 20 или новее; команды запускаются как `npx supabase ...`, а не `supabase ...`.

## 5. Подготовьте миграции проекта — обязательный шаг

### Почему здесь нужен отдельный скрипт

В архиве Pulse миграции находятся в `backend/migrations/`, а конфигурация Supabase и Edge Functions — в `backend/supabase/`. Кроме того, у части старых SQL-файлов повторяется короткий восьмизначный префикс даты. Supabase CLI ожидает миграции в папке `supabase/migrations/` и уникальный timestamp в начале имени каждого файла.

В архиве обнаружено **82 обычных `.sql`-файла**, а также базовая схема `backend/supabase_schema.sql`. Отдельный файл `*.sql.tmp` является черновиком и не должен применяться.

Я подготовил скрипт `prepare-pulse-migrations.ps1`. Он:

- проверяет, что все 82 исходные миграции присутствуют;
- создаёт `backend/supabase/migrations/`;
- копирует базовую схему как первую миграцию;
- копирует 82 миграции в зависимом порядке с уникальными 14-значными версиями;
- не перемещает и не изменяет оригинальные SQL-файлы;
- не выполняет SQL и не подключается к Supabase.

### 5.1. Скачайте скрипт и положите его в backend

Скачайте файл `prepare-pulse-migrations.ps1` из комплекта к этой инструкции. Поместите его прямо в `backend`, рядом с `supabase_schema.sql`:

```text
PulseMessenger-Mobileapp/
└── backend/
    ├── migrations/
    ├── supabase/
    ├── supabase_schema.sql
    ├── prepare-pulse-migrations.ps1   ← сюда
    └── SETUP.md
```

### 5.2. Запустите скрипт

В PowerShell выполните:

```powershell
cd "D:\Projects\PulseMessenger-Mobileapp\backend"
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
.\prepare-pulse-migrations.ps1
```

Команда `Set-ExecutionPolicy` действует только в текущем окне PowerShell и не меняет политику для всей Windows.

При успехе скрипт сообщит, что подготовлено **83 файла** (1 базовая схема + 82 миграции). Проверьте, что появилась папка:

```text
backend/supabase/migrations/
```

**Не запускайте скрипт повторно поверх непустой папки.** Он специально останавливается, если в `backend/supabase/migrations/` уже есть файлы, чтобы не перезаписать возможные изменения.

> Это подготовка формата миграций, а не проверка SQL на реальном PostgreSQL. Порядок составлен по зависимостям и версии исходников 1.0.0, но в отчёте релиза применение полного набора к PostgreSQL не подтверждено. Поэтому сначала используйте новый тестовый Supabase project и внимательно проверяйте результат следующего шага.

## 6. Авторизуйте CLI и подключите Supabase project

В PowerShell, находясь в папке `backend`, выполните:

```powershell
cd "D:\Projects\PulseMessenger-Mobileapp\backend"
supabase login
```

Откроется браузер. Войдите в Supabase и разрешите авторизацию CLI.

Затем привяжите локальную папку к новому проекту:

```powershell
supabase link --project-ref YOUR_PROJECT_REF
```

Замените `YOUR_PROJECT_REF` на Project Reference из Dashboard. Если CLI запросит пароль базы данных, введите пароль, заданный при создании Supabase project.

Проверить версию и доступность CLI можно командами:

```powershell
supabase --version
supabase projects list
```

**Проверьте, что привязали именно `pulse-messenger-dev`, а не другой проект.** Все следующие команды будут менять удалённую базу.

## 7. Примените SQL-миграции в Supabase

### 7.1. Сначала выполните предварительную проверку

Из папки `backend` запустите:

```powershell
supabase migration list --remote
supabase db push --dry-run --remote
```

Первая команда показывает локальную и удалённую историю миграций. Вторая должна показать список миграций, которые CLI собирается применить, но **не выполняет SQL**.

До реального применения убедитесь, что:

- команда работает из `backend`;
- привязан правильный свежий тестовый Supabase project;
- локально обнаруживаются 83 подготовленные миграции;
- в удалённой истории нет уже применённых миграций Pulse;
- CLI не сообщает о пропущенных или конфликтующих версиях.

Если список пустой, не переходите сразу к следующему шагу: проверьте, что скрипт создал `backend/supabase/migrations/`, а CLI выполняется из `backend`.

### 7.2. Выполните применение

Если предварительный список выглядит ожидаемо, выполните:

```powershell
supabase db push --remote
```

CLI покажет целевой проект и запросит подтверждение. Прочитайте название проекта и подтвердите применение только если это ваш пустой тестовый проект.

Дождитесь завершения команды. Не закрывайте PowerShell и не прерывайте процесс во время применения SQL.

### 7.3. Проверьте историю после применения

Выполните:

```powershell
supabase migration list --remote
```

Ожидаемый результат: все 83 подготовленные миграции отмечены применёнными в удалённой базе, нет ожидающих локальных миграций.

Затем откройте Supabase Dashboard:

- **Table Editor** — должны появиться таблицы Pulse, например `profiles`, `chats`, `chat_members`, `messages`, `message_attachments`, `message_reactions`, `message_receipts`, `push_tokens` и другие;
- **Storage** — должны существовать настроенные миграциями buckets, включая `pulse-media` и `pulse-avatars`;
- **Database → Publications** — проверьте публикацию `supabase_realtime` и таблицы, которые миграции добавили в Realtime.

Базовая схема создаёт стартовые таблицы, политики, триггеры, RPC и Storage buckets; последующие миграции добавляют новые функции мессенджера и защитные правила.

### Важные запреты при миграции

- **Не выполняйте вручную `backend/supabase_schema.sql` в SQL Editor**, если применяете этот путь через CLI: этот файл уже включён в набор как первая миграция.
- Не копируйте `*.sql.tmp` в `supabase/migrations` и не запускайте его.
- Не используйте исходную папку `backend/migrations` напрямую с `supabase db push`.
- Не применяйте этот набор к существующей базе с данными, пока не выполнен отдельный аудит и не подготовлен backup/план миграции.
- Если `db push` завершился ошибкой, остановитесь, сохраните полный текст ошибки и результат `supabase migration list --remote`. Не запускайте `migration repair`, не удаляйте строки из `supabase_migrations` и не начинайте вручную повторять все SQL-файлы.

`--dry-run` показывает план миграций, но не гарантирует, что весь SQL успешно выполнится в PostgreSQL. Это проверяется только фактическим применением на тестовой базе.

Официальная документация: [Database migrations](https://supabase.com/docs/guides/deployment/database-migrations), [Supabase CLI](https://supabase.com/docs/guides/local-development/cli/getting-started), [CLI reference — db push](https://supabase.com/docs/reference/cli/supabase-db-push).

## 8. Настройте Supabase Auth для регистрации и входа

### 8.1. Включите Email provider

В Supabase Dashboard:

1. Перейдите в **Authentication → Sign In / Providers** (в некоторых версиях интерфейса раздел может называться **Providers**).
2. Откройте **Email**.
3. Убедитесь, что Email provider включён.
4. Для обычного сценария регистрации оставьте подтверждение email включённым.

В клиенте реализована регистрация и вход по email и паролю. SMS OTP, Google/Apple OAuth и Passkeys требуют отдельной настройки своих провайдеров и не включаются автоматически одними миграциями.

### 8.2. Добавьте callback URLs

Откройте **Authentication → URL Configuration → Redirect URLs** и добавьте две точные строки:

```text
com.pulse.messenger://auth/callback
pulse://auth/callback
```

Основной callback клиента — `com.pulse.messenger://auth/callback`; `pulse://auth/callback` оставлен для обратной совместимости. Не заменяйте их на произвольный URL и не добавляйте широкие wildcard-маски без необходимости.

### 8.3. Настройте отправку писем

У Supabase есть встроенный тестовый email-сервис, но он не подходит для публичной регистрации: он ограничен адресами участников команды организации и небольшим лимитом отправки (на момент написания документа — 2 письма в час на проект).

Поэтому:

- для быстрой проверки используйте почту, которая может получать письма от встроенного тестового сервиса;
- если подтверждения должны приходить на обычные внешние адреса, настройте собственный SMTP в **Project Settings / Authentication → SMTP Settings** (например, через Resend, AWS SES, Postmark, SendGrid или Brevo);
- не отключайте подтверждение email в публичном проекте. В отдельной dev-среде его можно временно отключить для отладки регистрации, но включите обратно до любого внешнего тестирования.

Проверьте шаблоны подтверждения и восстановления пароля. Не добавляйте access token или refresh token в собственные URL, логи и аналитику.

Официально: [Redirect URLs](https://supabase.com/docs/guides/auth/redirect-urls), [Custom SMTP](https://supabase.com/docs/guides/auth/auth-smtp), [Auth rate limits](https://supabase.com/docs/guides/auth/rate-limits).

## 9. Укажите адрес Supabase и публичный ключ в Android-проекте

Вернитесь в корень Android-проекта — туда, где лежат `settings.gradle.kts` и `secrets.properties.example`.

В PowerShell выполните:

```powershell
cd "D:\Projects\PulseMessenger-Mobileapp"
Copy-Item .\secrets.properties.example .\secrets.properties
```

Откройте новый файл `secrets.properties` в редакторе и заполните его реальными значениями из Supabase Dashboard:

```properties
SUPABASE_URL=https://YOUR_PROJECT_REF.supabase.co
SUPABASE_PUBLISHABLE_KEY=sb_publishable_YOUR_PUBLIC_KEY

WEBRTC_STUN_URL=stun:stun.l.google.com:19302
```

Замените:

- `YOUR_PROJECT_REF` на Project Reference;
- `sb_publishable_YOUR_PUBLIC_KEY` на Publishable key из Supabase.

Если в проекте пока доступны только legacy ключи, в `SUPABASE_PUBLISHABLE_KEY` можно указать legacy `anon` key. Не помещайте туда `sb_secret_...`, `service_role`, пароль базы данных или Firebase Admin JSON.

Файл `secrets.properties` уже исключён из Git через `.gitignore`. Не удаляйте это правило и не публикуйте файл в GitHub.

`WEBRTC_STUN_URL` оставьте как в примере. Для реальной устойчивой работы звонков через сложные NAT обычно потребуется TURN; его настройка вынесена ниже.

## 10. Откройте проект и соберите Android-приложение

1. Запустите Android Studio.
2. Выберите **Open**.
3. Укажите папку проекта, в которой лежит `settings.gradle.kts`.
4. Дождитесь Gradle Sync. При запросе разрешите Android Studio скачать зависимости.
5. Если появится предложение автоматически обновить Gradle/AGP, пока откажитесь: проект настроен под Gradle `8.11.1`, AGP `8.9.1` и Kotlin `2.4.21`.
6. Убедитесь, что в Gradle settings выбран JDK 17.

В Android Studio откройте вкладку **Build** и проверьте, что Gradle Sync завершился без ошибок.

### 10.1. Сборка из PowerShell

Откройте PowerShell в корне проекта и сначала проверьте Gradle:

```powershell
.\gradlew.bat --version
```

Соберите Debug APK:

```powershell
.\gradlew.bat :app:assembleDebug
```

При желании запустите unit-тесты:

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

Первая сборка может занять больше времени: Gradle скачает wrapper distribution и зависимости. Нужен доступ к интернету и к репозиториям Maven/Google.

При успешной сборке APK будет здесь:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Это Debug APK для тестирования, не подписанный production-релиз.

### 10.2. Установка на телефон или эмулятор

**Вариант A — через Android Studio:** создайте/запустите эмулятор API 35 в Device Manager, выберите его в списке устройств и нажмите **Run**.

**Вариант B — через ADB:**

1. На телефоне включите Developer options и USB debugging.
2. Подключите телефон кабелем и подтвердите RSA-разрешение на экране устройства.
3. Выполните:

```powershell
adb devices
```

В списке устройство должно иметь статус `device`, а не `unauthorized`.

4. Установите приложение:

```powershell
.\gradlew.bat :app:installDebug
```

Если `adb` не распознаётся, откройте Android SDK Manager и найдите путь **Android SDK Location**. `adb.exe` лежит в подпапке `platform-tools`. Можно выполнить его по полному пути, например:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices
```

Если SDK установлен в другое место, измените путь.

## 11. Первый запуск и проверка переписки

После установки:

1. Запустите Pulse Messenger.
2. Создайте первый тестовый аккаунт через Email и пароль.
3. Подтвердите адрес по ссылке из письма, если подтверждение email включено.
4. Войдите в приложение.
5. Установите приложение на второе устройство или создайте второй эмулятор.
6. Зарегистрируйте **другой** тестовый аккаунт на втором устройстве.
7. Через предусмотренный в клиенте сценарий найдите второго пользователя и начните личный чат.
8. Отправьте сообщение с первого устройства.
9. Проверьте получение сообщения на втором устройстве, отправку ответа, повторное открытие приложения и обновления статуса доставки/прочтения.
10. Проверьте, что сообщения обновляются без ручного перезапуска приложения. Для этого используется Supabase Realtime.

В Supabase Dashboard можно параллельно открыть **Table Editor → messages** и посмотреть, появляются ли записи после отправки сообщений. Если записи не создаются, проверьте сначала `SUPABASE_URL`, публичный ключ, Auth-сессию и RLS-ошибки.

Важная проверка: не используйте один и тот же аккаунт на обоих устройствах для проверки переписки между разными пользователями.

## 12. Развёртывание Supabase Edge Functions

Edge Functions находятся в `backend/supabase/functions/`, а их настройки JWT — в `backend/supabase/config.toml`. Поэтому команды развёртывания выполняйте из папки `backend`.

Для развёртывания всех функций:

```powershell
cd "D:\Projects\PulseMessenger-Mobileapp\backend"
supabase functions deploy
```

CLI развернёт функции из каталога `supabase/functions` и возьмёт настройки из `supabase/config.toml`. В проекте есть функции для push-уведомлений, звонков, мини-приложений, импорта истории, GIF, расшифровки вложений, commerce, Ads, Wallet и Ops.

**Важно:** успешное развёртывание функции не означает, что интеграция полностью работает. Для части функций нужны внешние ключи и сервисы. Не добавляйте случайные значения-заглушки в Secrets. Настраивайте только те сервисы, которые действительно собираетесь тестировать.

Для просмотра логов откройте Supabase Dashboard → **Edge Functions → Logs** (название раздела может отличаться в обновлённом Dashboard).

Официально: [Deploy Edge Functions](https://supabase.com/docs/guides/functions/deploy), [Function secrets](https://supabase.com/docs/guides/functions/secrets).

## 13. Необязательные интеграции — настраивайте после базового запуска

### 13.1. Firebase Cloud Messaging (push-уведомления)

Без Firebase файл `app/google-services.json` отсутствует, и FCM в сборке остаётся выключенным. Основные сценарии авторизации и работы через Supabase можно проверять без push.

Чтобы включить push:

1. Откройте [Firebase Console](https://console.firebase.google.com/) и создайте Firebase project.
2. Добавьте Android app с точным Package name `com.pulse.messenger`.
3. Скачайте `google-services.json` и положите его в `app/google-services.json`.
4. В Firebase Project settings → Service accounts создайте Firebase Admin service-account JSON.
5. Храните Admin JSON вне Android-папки и передайте его только в Supabase Edge Function Secrets.
6. Создайте случайный webhook secret. Не используйте пароль Supabase или Firebase.
7. В `backend` установите серверные secrets:

```powershell
supabase secrets set PULSE_WEBHOOK_SECRET="YOUR_RANDOM_SECRET"
```

`FIREBASE_SERVICE_ACCOUNT` должен содержать полный JSON сервисного аккаунта. Для PowerShell безопаснее подготовить содержимое JSON локально и вставить его в поле Value в Dashboard → Edge Function Secrets, либо использовать команду, корректно экранирующую JSON. Не добавляйте JSON в Git и не помещайте его в `app/`.

8. Разверните функцию push:

```powershell
supabase functions deploy send-push --no-verify-jwt
```

9. В Supabase Dashboard откройте **Database → Webhooks** и настройте шесть HTTP POST webhooks на endpoint:

```text
https://YOUR_PROJECT_REF.supabase.co/functions/v1/send-push
```

Секретный заголовок для каждого webhook:

```text
x-pulse-webhook-secret: YOUR_RANDOM_SECRET
```

Создайте следующие события:

| Таблица | Событие |
|---|---|
| `public.messages` | `INSERT` |
| `public.call_sessions` | `INSERT` |
| `public.social_post_comments` | `INSERT` |
| `public.social_post_likes` | `INSERT` |
| `public.friend_requests` | `INSERT` |
| `public.pulse_channel_messages` | `INSERT` |

10. Пересоберите и переустановите приложение. На Android 13+ разрешите уведомления в системном запросе.

После этого отдельно проверьте push для личных сообщений и входящих звонков. Правила и подробности есть в `backend/SETUP.md` и `firebase/SETUP.md`.

### 13.2. Голосовые и видеозвонки 1:1 — TURN

В исходниках задан публичный STUN по умолчанию:

```text
stun:stun.l.google.com:19302
```

STUN может работать в простых сетях, но не гарантирует установление соединения через мобильные сети, корпоративные NAT и строгие маршрутизаторы. Для устойчивой работы нужен собственный TURN-сервис (например, coturn) с REST/shared-secret аутентификацией.

После поднятия TURN-сервера добавьте на стороне Supabase Edge Function Secrets:

```text
TURN_URLS=turn:YOUR_HOST:3478?transport=udp,turn:YOUR_HOST:3478?transport=tcp,turns:YOUR_HOST:5349?transport=tcp
TURN_SHARED_SECRET=YOUR_COTURN_SHARED_SECRET
TURN_TTL_SECONDS=3600
```

Затем разверните функцию выдачи короткоживущих credentials:

```powershell
supabase functions deploy turn-credentials
```

В APK не помещайте постоянный TURN username/password или shared secret. Клиент должен получать временные credentials от сервера.

### 13.3. Групповые звонки — LiveKit

Для групповых SFU-звонков нужен отдельный LiveKit project/server. Настройте в Supabase Edge Function Secrets:

```text
LIVEKIT_URL=wss://YOUR_LIVEKIT_HOST
LIVEKIT_API_KEY=YOUR_LIVEKIT_API_KEY
LIVEKIT_API_SECRET=YOUR_LIVEKIT_API_SECRET
```

После этого разверните функции групповых звонков:

```powershell
supabase functions deploy livekit-token
supabase functions deploy start-group-call
supabase functions deploy manage-group-call
```

Не вставляйте LiveKit API secret в Android-код.

### 13.4. GIF и расшифровка аудио/видео

| Возможность | Secret в Supabase | Функция |
|---|---|---|
| Поиск GIF через Tenor | `TENOR_API_KEY` | `gif-search` |
| Расшифровка вложений через OpenAI | `OPENAI_API_KEY`; при необходимости `OPENAI_TRANSCRIPTION_MODEL` | `transcribe-attachment` |

Учитывайте квоты, тарифы, лимиты провайдера и политику обработки пользовательских данных.

### 13.5. Stripe, Commerce, Ads и Wallet

В релизе есть API и миграции для Commerce, Stripe, рекламных кампаний и Wallet. Это не означает, что платежи готовы к включению.

Для соответствующих функций могут требоваться `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_CONNECT_WEBHOOK_SECRET`, `COMMERCE_RETURN_URL`, `ADS_RETURN_URL`, `ADS_STRIPE_WEBHOOK_SECRET`, `WALLET_RETURN_URL` и `WALLET_STRIPE_WEBHOOK_SECRET`.

**Оставьте Wallet выключенным.** В README версии 1.0.0 указано, что wallet feature flags по умолчанию `false`, а production-переводы, escrow и вывод средств не запущены. Для Ads и платежей также нужны реально настроенные Stripe webhooks, юридические/платёжные проверки, тесты повторной доставки событий и защита от мошенничества. На первом запуске эти ключи не нужны — не заполняйте их заглушками.

### 13.6. Ops и автоматические задачи

Ops endpoints требуют своих секретов (`OPS_MONITOR_HMAC_SECRET`, `PULSE_OPS_CRON_SECRET`, `PULSE_OPS_ALERT_WEBHOOK_URL`, `PULSE_OPS_ALERT_WEBHOOK_SECRET`) и внешнего доверенного scheduler/alert webhook. Не запускайте cron-функции из произвольного клиента и не открывайте их без секретной проверки.

Также отдельные фоновые сценарии используют собственные secrets, например:

- `PULSE_MAINTENANCE_SECRET` — обслуживание очередей/плановых операций;
- `CHANNEL_PUBLISH_CRON_SECRET` — плановая публикация записей каналов;
- `BOT_WEBHOOK_WORKER_SECRET` и `PULSE_BOT_WEBHOOK_HOST_ALLOWLIST` — доставка webhook для ботов;
- `BUSINESS_CRM_CRON_SECRET`, `BUSINESS_CRM_SIGNING_SECRET`, `BUSINESS_CRM_ALLOWED_HOSTS` — CRM delivery.

Настраивайте их только вместе с соответствующими доверенными планировщиками и endpoint-ами.

## 14. Безопасность и что нельзя делать

1. В Android можно хранить только публичный Supabase Publishable key. Secret/service-role ключ — только на сервере.
2. Не отправляйте в чаты, GitHub Issues и логи пароль БД, Firebase Admin JSON, Stripe secret, LiveKit secret, OpenAI API key или TURN shared secret.
3. Не делайте private Storage buckets публичными «для проверки». `pulse-media` должен оставаться private; ссылки на приватные файлы выдаются по правилам приложения.
4. Не отключайте RLS и не выдавайте `anon`/`authenticated` полный доступ к таблицам ради устранения ошибки.
5. Не включайте Wallet или MLS release gate. См. `DEPLOY_1.0.0.md` и `E2E_PRODUCTION_BLOCKERS_1.0.0.md`.
6. Перед развёртыванием в production сделайте backup базы и Storage, проверьте совместимость клиентских версий, RLS, функции, логи, SMTP, лимиты Auth и внешние webhooks.
7. Для тестирования используйте отдельные учётные записи и отдельный проект Supabase.

## 15. Частые ошибки и способы проверки

### `supabase` не распознана как команда

- Закройте и заново откройте PowerShell после установки CLI.
- Выполните `supabase --version`.
- Проверьте, что Scoop успешно установил пакет.
- Если используете npm, запускайте `npx supabase ...`.

### `supabase link` сообщает об ошибке авторизации

- Повторите `supabase login`.
- Убедитесь, что в браузере авторизован нужный аккаунт.
- Проверьте точность Project Reference.
- При запросе Database Password введите именно пароль PostgreSQL, не Publishable key.

### Скрипт миграций пишет, что отсутствуют или добавились неожиданные SQL-файлы

Проверьте, что архив распакован полностью и вы используете именно Pulse Messenger 1.0.0. Скрипт проверяет точный набор из 82 миграций. Не переименовывайте SQL-файлы вручную. Не копируйте `*.sql.tmp` в список.

### `supabase db push` сообщает о конфликте миграций

- Убедитесь, что команда выполняется из `backend`.
- Проверьте `supabase migration list --remote`.
- Убедитесь, что подключён пустой Supabase project.
- Не исправляйте историю через `migration repair` наугад. Сохраните полный текст ошибки и состояние migration list.

### Ошибка PostgreSQL во время применения миграции

`--dry-run` проверяет план, но не валидирует фактическое выполнение SQL. Остановитесь, сохраните имя упавшей миграции и полный вывод CLI. Не запускайте все SQL вручную поверх уже применённой части. Сначала выясните, какие версии попали в `supabase_migrations.schema_migrations`.

### Ошибка `Invalid API key`, `401` или приложение не подключается к Supabase

Проверьте `secrets.properties`:

- `SUPABASE_URL` — полный URL проекта `https://...supabase.co`;
- `SUPABASE_PUBLISHABLE_KEY` — ключ проекта `sb_publishable_...` или допустимый legacy `anon`;
- не вставлен ли случайно `sb_secret_...` / `service_role`;
- файл расположен в корне проекта, а не внутри `app`.

После изменения файла повторите Gradle Sync и сборку.

### Письмо подтверждения не приходит

- Посмотрите папку Spam/Junk.
- Проверьте, включён ли Email provider и правильный ли шаблон письма.
- Встроенный SMTP Supabase может не отправлять на адреса, не входящие в команду организации, и ограничен по частоте. Настройте собственный SMTP.
- Проверьте, что callback URI внесён в Redirect URLs.

### `redirect URL not allowed` или ссылка открывается не в приложении

Добавьте точно оба callback URI из раздела 8.2. Убедитесь, что установлен именно `com.pulse.messenger` и что Android открыл актуальную версию приложения.

### Gradle сообщает о неподходящей версии Java/JDK

Проверьте **Gradle JDK = 17** в Android Studio. В терминале выполните:

```powershell
java -version
.\gradlew.bat --version
```

Не путайте Java, выбранную в Windows `PATH`, с JDK, выбранной Android Studio для Gradle.

### SDK Platform 36 отсутствует

Откройте **Tools → SDK Manager**, установите Android SDK Platform 36 и Build-Tools 36.x, затем повторите Sync.

### Android Studio не видит телефон / `unauthorized`

- Разблокируйте телефон и примите запрос USB debugging/RSA.
- Переподключите USB-кабель и повторите `adb devices`.
- Убедитесь, что установлены Android SDK Platform-Tools.
- При необходимости отзовите USB debugging authorizations в настройках разработчика телефона и подтвердите подключение заново.

### Сообщения не появляются или не обновляются

Проверьте по порядку:

1. пользователь действительно вошёл в аккаунт;
2. Supabase URL и Publishable key указаны верно;
3. все миграции применены, а таблицы `messages`, `chats`, `chat_members` существуют;
4. у таблиц включены и корректно работают RLS policies;
5. ошибки запросов видны в Android Logcat и Supabase Logs;
6. таблицы, которым нужен Realtime, включены в `supabase_realtime` publication.

Не исправляйте это отключением RLS.

## 16. Контрольный список первого запуска

Отмечайте пункты по мере выполнения:

- [ ] Архив распакован полностью; найден корень с `settings.gradle.kts`.
- [ ] Установлены Android Studio, JDK 17 и Android SDK Platform 36.
- [ ] Создан отдельный Supabase project для разработки.
- [ ] Сохранены Project Reference, Project URL и Database Password.
- [ ] Установлен Supabase CLI и выполнен `supabase login`.
- [ ] Проект привязан через `supabase link --project-ref ...`.
- [ ] `prepare-pulse-migrations.ps1` успешно создал 83 миграции.
- [ ] `supabase db push --dry-run --remote` показал ожидаемые файлы.
- [ ] `supabase db push --remote` завершился без ошибок.
- [ ] `supabase migration list --remote` показывает все миграции применёнными.
- [ ] Email provider включён, callback URLs добавлены.
- [ ] Настроен доступ к письмам подтверждения (тестовый SMTP либо custom SMTP).
- [ ] Создан `secrets.properties` с URL и Publishable key.
- [ ] Gradle Sync завершился без ошибок.
- [ ] `:app:assembleDebug` создал Debug APK.
- [ ] Приложение установлено на устройство или эмулятор.
- [ ] Первый тестовый аккаунт зарегистрирован и вошёл.
- [ ] Второй тестовый аккаунт зарегистрирован на другом устройстве.
- [ ] Проверены отправка и получение сообщений.
- [ ] Проверены Realtime и статус доставки/прочтения.

## 17. Что именно ещё не подтверждено этим запуском

Даже если приложение открылось и базовая переписка работает, это не означает, что все функции Pulse Messenger 1.0.0 готовы к production. По материалам самого релиза:

- полная production MLS E2E-реализация и независимый криптографический аудит отсутствуют; релизный gate должен оставаться закрытым;
- wallet-переводы, escrow и вывод средств выключены по умолчанию и не готовы к включению;
- production-рекомендательная ML-модель не поставляется;
- Ads/Stripe требуют внешней настройки, проверки и эксплуатационных процедур;
- Mini Apps не изолированы в отдельном OS-процессе;
- наличие кода Passkeys/OAuth/SMS не заменяет проверку с реальными провайдерами и доменами;
- полный Android build, PostgreSQL migration apply, Deno runtime и реальное тестирование устройств должны быть выполнены отдельно.

Сначала добейтесь стабильного запуска на dev-проекте и двух устройствах. Только после этого имеет смысл подключать Push, звонки, платежи и прочие интеграции по одной, проверяя каждую отдельно.

---

## Официальные руководства и файлы проекта

- [Supabase CLI — установка и запуск](https://supabase.com/docs/guides/local-development/cli/getting-started)
- [Supabase — применение миграций](https://supabase.com/docs/guides/deployment/database-migrations)
- [Supabase CLI — `db push`](https://supabase.com/docs/reference/cli/supabase-db-push)
- [Supabase — API keys](https://supabase.com/docs/guides/getting-started/api-keys)
- [Supabase — Redirect URLs](https://supabase.com/docs/guides/auth/redirect-urls)
- [Supabase — Custom SMTP](https://supabase.com/docs/guides/auth/auth-smtp)
- [Supabase — Edge Functions deployment](https://supabase.com/docs/guides/functions/deploy)
- [Supabase — Edge Function secrets](https://supabase.com/docs/guides/functions/secrets)
- [Android Studio — установка](https://developer.android.com/studio/install)
- [Android 16 / API 36 SDK setup](https://developer.android.com/about/versions/16/setup-sdk)
- Внутри архива: `README.md`, `backend/SETUP.md`, `AUTH_ANDROID_SETUP.md`, `firebase/SETUP.md`, `DEPLOY_1.0.0.md`, `RELEASE_VALIDATION_1.0.0.md`.
