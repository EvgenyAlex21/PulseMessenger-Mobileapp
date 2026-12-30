# Массовое применение миграций Pulse Messenger

## Что находится в проекте

Канонический набор для Supabase CLI — `backend/supabase/migrations/`: в текущем архиве там 83 SQL-файла (1 базовая схема и 82 последующие миграции). Папка `backend/migrations/` содержит исходные файлы и не должна передаваться напрямую в `supabase db push`. Файл `*.sql.tmp` не является миграцией.

## Рекомендуемый запуск в Windows PowerShell

1. Сделайте резервную копию базы, особенно если это production.
2. Скопируйте эти файлы из патча в соответствующие места внутри `backend`, заменив старый `apply-pulse-migrations-via-psql.ps1`:
   - `apply-pulse-migrations.ps1` — новый безопасный запуск;
   - `apply-pulse-migrations-via-psql.ps1` — отключённый старый ручной runner;
   - `APPLY_MIGRATIONS_RU.md` — эта инструкция.
3. Откройте PowerShell и перейдите в `backend`:

```powershell
cd "D:\ПУТЬ\К\PulseMessenger\backend"
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
```

4. Убедитесь, что CLI авторизован и проект привязан. Для этого проекта Project Ref:

```powershell
supabase login
supabase link --project-ref taplvyxbotwbuyzlycsj
```

Если проект уже привязан и `supabase migration list --remote` работает, повторно выполнять `supabase link` не требуется.

5. Запустите пакетный runner:

```powershell
.\apply-pulse-migrations.ps1
```

Runner проверит наличие ровно 83 миграций, уникальность версий и локальную привязку к ожидаемому проекту `PulseMessenger` (`taplvyxbotwbuyzlycsj`). Затем покажет удалённую историю и результат dry-run. Для продолжения потребуется ввести `APPLY`; после этого Supabase CLI покажет целевой проект и запросит собственное подтверждение.

## Что именно будет применено

`supabase db push --remote` применяет миграции из `backend/supabase/migrations`, которых ещё нет в удалённой таблице истории `supabase_migrations.schema_migrations`. Уже отмеченные применёнными версии повторно не выполняются. Поэтому наличие 83 локальных файлов не означает, что каждый запуск должен выполнять все 83.

По выводу dry-run, присланному ранее, CLI перечислял только:

```text
20261227000001_20261225_messaging_features.sql
20261227000002_20261225_profile_customization.sql
```

Перед запуском проверьте актуальный dry-run: удалённая база могла измениться после того вывода. Если CLI снова показывает только эти два файла, пакетный запуск должен применить только их. Если он показывает 83 файла, сначала убедитесь, что это действительно пустой проект, а не существующая production-база с данными.

## Что не нужно делать

- Не запускать 83 файла вручную через `psql`.
- Не выполнять `backend/supabase_schema.sql` отдельно: базовая схема уже включена в первую миграцию.
- Не запускать старую папку `backend/migrations` отдельно.
- Не использовать `--include-all` без отдельной диагностики расхождения истории.
- Не выполнять `supabase migration repair`, не удалять записи из `supabase_migrations.schema_migrations` и не отмечать миграции применёнными вручную.
- Не использовать `sb_publishable_...` или `sb_secret_...` вместо пароля PostgreSQL. `sb_secret_...` не нужен для миграций и не должен попадать в Android APK.
- Не настраивать Prisma, Next.js или `@supabase/server` ради SQL-миграций Android-проекта.

Если push завершился ошибкой, сохраните полный вывод и выполните `supabase migration list --remote`. Не повторяйте SQL-файл вручную: CLI учитывает версии, которые уже успели примениться.

## Подключение из Supabase Dashboard

На скриншоте выбран Session pooler, порт 5432 — это подходящий вариант shared pooler для IPv4. При работе через `supabase link`/`supabase db push --remote` не требуется вставлять URI подключения в исходники или `.env` приложения. Когда CLI запросит Database Password, это пароль PostgreSQL проекта, а не Publishable key и не Secret key.


## Исправление для Windows PowerShell 5.1

В PowerShell 5.1 вывод `stderr` внешней программы при перенаправлении `2>&1` может
превращаться в `NativeCommandError`. При `$ErrorActionPreference = 'Stop'` обычная
служебная строка Supabase (`Target: project ...`) из-за этого прерывает сбор dry-run,
хотя сама команда не обязательно завершилась ошибкой. Обновлённый runner временно
переключает `$ErrorActionPreference` на `Continue` только на время захвата вывода
`supabase db push --dry-run --remote`, затем восстанавливает прежнее значение и
проверяет настоящий `$LASTEXITCODE`.

После установки исправленного runner сначала выполните только:

```powershell
.\apply-pulse-migrations.ps1
```

Скрипт снова покажет удалённую историю и dry-run. В текущем присланном выводе удалённая
колонка содержит только версию `20261227000000`, а для остальных 82 локальных версий
она пустая. Это говорит о 82 отсутствующих версиях в отображаемом списке; точный список,
который CLI собирается применить, будет показан командой dry-run. Само исправление
PowerShell не выполняет SQL и не меняет базу.
