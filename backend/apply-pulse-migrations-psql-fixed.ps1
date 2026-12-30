[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$ExpectedProjectRef = 'smlnmxvzjeoxpqddktem'
$ExpectedMigrationCount = 83
$MigrationDir = Join-Path $PSScriptRoot 'supabase\migrations'
$PsqlCandidates = @(
    'C:\Program Files\pgAdmin 4\runtime\psql.exe',
    'C:\Program Files\PostgreSQL\19\bin\psql.exe',
    'C:\Program Files\PostgreSQL\18\bin\psql.exe',
    'C:\Program Files\PostgreSQL\17\bin\psql.exe'
)

function Invoke-PsqlCapture {
    param(
        [Parameter(Mandatory = $true)][string[]]$PsqlArgs,
        [Parameter(Mandatory = $true)][string]$ConnectionInfo
    )
    $output = & $script:PsqlPath @PsqlArgs $ConnectionInfo 2>&1
    $code = $LASTEXITCODE
    if ($code -ne 0) {
        $joined = ($output | Out-String).Trim()
        throw "psql завершился с кодом $code.`n$joined"
    }
    return ($output | Out-String).Trim()
}

function Escape-PgPassField {
    param([string]$Value)
    return $Value.Replace('\', '\\').Replace(':', '\:')
}

function Write-Utf8NoBom {
    param([string]$Path, [string]$Content)
    $encoding = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Content, $encoding)
}

$pgpassPath = $null
$tempDir = $null
$oldPgpassFile = $env:PGPASSFILE
$securePassword = $null
$plainPassword = $null

try {
    Write-Host ''
    Write-Host 'Pulse Messenger - safe migration runner (psql)' -ForegroundColor Cyan
    Write-Host "Expected Supabase project: $ExpectedProjectRef"
    Write-Host "Migration folder: $MigrationDir"

    if (!(Test-Path $MigrationDir -PathType Container)) {
        throw "Не найдена папка миграций: $MigrationDir. Запускай скрипт из backend или положи его в backend."
    }

    $PsqlPath = $PsqlCandidates | Where-Object { Test-Path $_ -PathType Leaf } | Select-Object -First 1
    if (!$PsqlPath) {
        $cmd = Get-Command psql.exe -ErrorAction SilentlyContinue
        if ($cmd) { $PsqlPath = $cmd.Source }
    }
    if (!$PsqlPath) { throw 'psql.exe не найден. Проверь установку pgAdmin 4 / PostgreSQL.' }
    $script:PsqlPath = $PsqlPath
    Write-Host "psql: $PsqlPath"

    if ([string]::IsNullOrWhiteSpace($env:PULSE_DB_URL)) {
        throw 'Переменная PULSE_DB_URL не задана. Задай Session Pooler URI в PULSE_DB_URL в этом окне PowerShell.'
    }

    try { $dbUri = [System.Uri]$env:PULSE_DB_URL }
    catch { throw 'PULSE_DB_URL не распознан как PostgreSQL URI.' }

    $userinfo = [System.Uri]::UnescapeDataString($dbUri.UserInfo)
    $userParts = $userinfo.Split(':', 2)
    $dbUser = $userParts[0]
    $dbName = $dbUri.AbsolutePath.Trim('/')
    if ([string]::IsNullOrWhiteSpace($dbName)) { $dbName = 'postgres' }

    if ($dbUri.Host -notlike '*.pooler.supabase.com') {
        throw "Ожидается Supabase Session Pooler, а получен host '$($dbUri.Host)'."
    }
    if ($dbUri.Port -ne 5432) {
        throw "Ожидается Session Pooler port 5432, а получен $($dbUri.Port)."
    }
    if ($dbUser -ne "postgres.$ExpectedProjectRef") {
        throw "Неверный пользователь/проект. Ожидался postgres.$ExpectedProjectRef, получен '$dbUser'. Ничего не применено."
    }
    if ($dbName -ne 'postgres') {
        throw "Ожидалась база postgres, получена '$dbName'. Ничего не применено."
    }

    $securePassword = Read-Host 'PostgreSQL Database Password (ввод скрыт)' -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
    try { $plainPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
    if ([string]::IsNullOrEmpty($plainPassword)) { throw 'Пароль не может быть пустым.' }

    # Temporary password file. The password is not placed in the psql command line or log.
    $pgpassPath = Join-Path $env:TEMP ('.pulse_pgpass_' + [guid]::NewGuid().ToString('N'))
    $pgpassLine = @(
        (Escape-PgPassField $dbUri.Host),
        (Escape-PgPassField ([string]$dbUri.Port)),
        (Escape-PgPassField $dbName),
        (Escape-PgPassField $dbUser),
        (Escape-PgPassField $plainPassword)
    ) -join ':'
    Write-Utf8NoBom -Path $pgpassPath -Content ($pgpassLine + "`n")

    # Restrict the temporary password file to the current Windows user.
    try {
        $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
        $acl = New-Object System.Security.AccessControl.FileSecurity
        $acl.SetAccessRuleProtection($true, $false)
        $acl.SetOwner([System.Security.Principal.NTAccount]::new($identity))
        $rule = [System.Security.AccessControl.FileSystemAccessRule]::new(
            $identity,
            [System.Security.AccessControl.FileSystemRights]::FullControl,
            [System.Security.AccessControl.AccessControlType]::Allow
        )
        [void]$acl.AddAccessRule($rule)
        Set-Acl -LiteralPath $pgpassPath -AclObject $acl
    }
    catch {
        throw "Не удалось ограничить права временного файла пароля: $($_.Exception.Message)"
    }
    $env:PGPASSFILE = $pgpassPath

    $connectionInfo = "host=$($dbUri.Host) port=$($dbUri.Port) dbname=$dbName user=$dbUser sslmode=require connect_timeout=15"

    $identityOutput = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-c', "SELECT current_database() || '|' || current_user || '|' || current_setting('server_version');") -ConnectionInfo $connectionInfo
    Write-Host "Database check: $identityOutput"
    if ($identityOutput -notmatch '^postgres\|postgres\|') {
        throw 'Подключение установлено, но неожиданная база или роль. Миграции не запускались.'
    }

    $journalCheckSql = @"
SELECT CASE
  WHEN to_regclass('supabase_migrations.schema_migrations') IS NULL THEN 'MISSING'
  WHEN (SELECT count(*) FROM information_schema.columns
        WHERE table_schema='supabase_migrations'
          AND table_name='schema_migrations'
          AND column_name IN ('version','name','statements')) <> 3 THEN 'BAD_COLUMNS'
  ELSE 'OK'
END;
"@
    $journalCheck = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-c', $journalCheckSql) -ConnectionInfo $connectionInfo
    if ($journalCheck -ne 'OK') {
        throw "Таблица истории миграций не готова: $journalCheck. Ничего не применено."
    }
    $journalConstraintSql = @"
SELECT CASE
  WHEN EXISTS (
    SELECT 1 FROM pg_index i
    JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY(i.indkey)
    WHERE i.indrelid = 'supabase_migrations.schema_migrations'::regclass
      AND i.indisprimary AND a.attname = 'version'
  )
  AND EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema='supabase_migrations'
      AND table_name='schema_migrations'
      AND column_name='version' AND is_nullable='NO'
  ) THEN 'OK' ELSE 'BAD_CONSTRAINTS' END;
"@
    $journalConstraintCheck = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-c', $journalConstraintSql) -ConnectionInfo $connectionInfo
    if ($journalConstraintCheck -ne 'OK') {
        throw "Migration journal key/NOT NULL constraints are not correct: $journalConstraintCheck. Nothing was applied."
    }

    $localFiles = @(Get-ChildItem -LiteralPath $MigrationDir -Filter '*.sql' -File | Sort-Object Name)
    if ($localFiles.Count -ne $ExpectedMigrationCount) {
        throw "Ожидалось $ExpectedMigrationCount SQL-файла, найдено $($localFiles.Count). Проверь папку supabase\migrations."
    }

    $migrationMap = @{}
    $migrationInfo = @()
    foreach ($file in $localFiles) {
        $baseNameMatch = [regex]::Match($file.BaseName, '^(\d{14})_(.+)$')
        if (!$baseNameMatch.Success) {
            throw "Некорректное имя миграции: $($file.Name)"
        }
        $version = $baseNameMatch.Groups[1].Value
        $name = $baseNameMatch.Groups[2].Value
        if ($migrationMap.ContainsKey($version)) { throw "Повторяющаяся версия миграции: $version" }
        $migrationMap[$version] = $file.FullName
        $content = [System.IO.File]::ReadAllText($file.FullName)

        $beginMatches = [regex]::Matches($content, '(?im)^\s*BEGIN\s*;')
        $commitMatches = [regex]::Matches($content, '(?im)^\s*COMMIT\s*;')
        $hasOwnTransaction = ($beginMatches.Count -gt 0 -or $commitMatches.Count -gt 0)
        if ($hasOwnTransaction) {
            if ($beginMatches.Count -ne 1 -or $commitMatches.Count -ne 1) {
                throw "Неоднозначное управление транзакцией в $($file.Name). Остановлено до применения."
            }
            $commitMatch = $commitMatches[0]
            if ($content.Substring($commitMatch.Index + $commitMatch.Length).Trim().Length -gt 0) {
                throw "После COMMIT есть SQL в $($file.Name). Нужна отдельная проверка перед применением."
            }
        }

        $nonTransactionalPatterns = @(
            '(?i)\bCREATE\s+(?:UNIQUE\s+)?INDEX\s+CONCURRENTLY\b',
            '(?i)\bDROP\s+INDEX\s+CONCURRENTLY\b',
            '(?i)\bREINDEX\s+CONCURRENTLY\b',
            '(?i)^\s*VACUUM\b',
            '(?i)^\s*CLUSTER\b',
            '(?i)\bALTER\s+SYSTEM\b',
            '(?i)\bCREATE\s+DATABASE\b',
            '(?i)\bDROP\s+DATABASE\b',
            '(?i)\bCREATE\s+TABLESPACE\b',
            '(?i)\bDROP\s+TABLESPACE\b',
            '(?i)\bREFRESH\s+MATERIALIZED\s+VIEW\s+CONCURRENTLY\b'
        )
        foreach ($pattern in $nonTransactionalPatterns) {
            if ([regex]::IsMatch($content, $pattern)) {
                throw "Обнаружена команда, которую нельзя автоматически оборачивать в транзакцию: $($file.Name), pattern=$pattern"
            }
        }
        if ([regex]::IsMatch($content, '(?m)^\s*\\[a-zA-Z]')) {
            throw "Найдена psql meta-команда в $($file.Name); требуется отдельная обработка."
        }

        $migrationInfo += [pscustomobject]@{
            Version = $version
            Name = $name
            File = $file
            Content = $content
            OwnTransaction = $hasOwnTransaction
        }
    }

    if ($migrationInfo.Count -ne $ExpectedMigrationCount) {
        throw "Migration inventory mismatch: expected $ExpectedMigrationCount, found $($migrationInfo.Count)."
    }
    $firstVersionNumber = [long]$migrationInfo[0].Version
    for ($i = 0; $i -lt $migrationInfo.Count; $i++) {
        $expectedVersion = [string]($firstVersionNumber + $i)
        if ($migrationInfo[$i].Version -ne $expectedVersion) {
            throw "Migration versions are not contiguous at index $i. Expected $expectedVersion, found $($migrationInfo[$i].Version)."
        }
    }

    $remoteOutput = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-c', 'SELECT version FROM supabase_migrations.schema_migrations ORDER BY version;') -ConnectionInfo $connectionInfo
    $remoteVersions = @()
    if (![string]::IsNullOrWhiteSpace($remoteOutput)) {
        $remoteVersions = @($remoteOutput -split "`r?`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    }

    $localVersions = @($migrationInfo | ForEach-Object { $_.Version })
    $unknownRemote = @($remoteVersions | Where-Object { $_ -notin $localVersions })
    if ($unknownRemote.Count -gt 0) {
        throw "В удалённой истории есть версии, которых нет локально: $($unknownRemote -join ', '). Ничего не применено."
    }

    # Do not silently adopt a partially-created base schema when the journal is empty.
    if ($remoteVersions.Count -eq 0) {
        $partialStateSql = @"
SELECT concat_ws(',',
  CASE WHEN to_regclass('public.profiles') IS NOT NULL THEN 'profiles' END,
  CASE WHEN to_regclass('public.chats') IS NOT NULL THEN 'chats' END,
  CASE WHEN to_regclass('public.messages') IS NOT NULL THEN 'messages' END,
  CASE WHEN to_regclass('public.chat_members') IS NOT NULL THEN 'chat_members' END
);
"@
        $partialState = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-c', $partialStateSql) -ConnectionInfo $connectionInfo
        if (![string]::IsNullOrWhiteSpace($partialState)) {
            throw "История пуста, но часть базовых таблиц уже существует ($partialState). Остановлено для ручной сверки; повторно миграции не запускай."
        }
    }

    $pending = @($migrationInfo | Where-Object { $_.Version -notin $remoteVersions })
    $ownTransactionCount = @($migrationInfo | Where-Object { $_.OwnTransaction }).Count
    Write-Host ''
    Write-Host "Local migrations: $($migrationInfo.Count)"
    Write-Host "Already applied: $($remoteVersions.Count)"
    Write-Host "Pending: $($pending.Count)"
    Write-Host "Migrations with explicit BEGIN/COMMIT: $ownTransactionCount"
    if ($migrationInfo.Count -gt 0) {
        Write-Host "Range: $($migrationInfo[0].Version) .. $($migrationInfo[-1].Version)"
    }

    if ($pending.Count -eq 0) {
        Write-Host 'All local migrations are already recorded remotely.' -ForegroundColor Green
        exit 0
    }

    Write-Host ''
    Write-Host 'Pending migrations:' -ForegroundColor Yellow
    foreach ($m in $pending) { Write-Host "  $($m.Version)  $($m.File.Name)" }
    Write-Host ''
    Write-Host 'The runner will execute each migration in order using psql.'
    Write-Host 'Migrations without their own BEGIN/COMMIT are wrapped in a transaction.'
    Write-Host 'Migrations with their own BEGIN/COMMIT receive the journal insert before their final COMMIT.'
    Write-Host 'The original migration files will not be modified.'
    $confirmation = Read-Host "Type APPLY $ExpectedProjectRef to start"
    if ($confirmation -cne "APPLY $ExpectedProjectRef") {
        Write-Host 'Cancelled. No migrations were applied.' -ForegroundColor Yellow
        exit 0
    }

    $tempDir = Join-Path $env:TEMP ('pulse-migration-run-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $tempDir | Out-Null
    $masterPath = Join-Path $tempDir 'apply_pending.sql'
    $master = New-Object System.Collections.Generic.List[string]
    $master.Add('\set ON_ERROR_STOP on')
    $master.Add('\echo Pulse Messenger migration batch started')

    foreach ($m in $pending) {
        $tempMigrationPath = Join-Path $tempDir ($m.Version + '_' + $m.Name + '.sql')
        $journalInsert = "INSERT INTO supabase_migrations.schema_migrations(version, name, statements) VALUES ('$($m.Version)', '$($m.Name)', ARRAY[]::text[]);"

        if ($m.OwnTransaction) {
            $commitRegex = [regex]'(?im)^\s*COMMIT\s*;'
            $commitMatchesList = $commitRegex.Matches($m.Content)
            if ($commitMatchesList.Count -ne 1) { throw "Не удалось безопасно встроить запись журнала для $($m.File.Name)." }
            $cm = $commitMatchesList[0]
            $transformed = $m.Content.Insert($cm.Index, ($journalInsert + "`r`n`r`n"))
            Write-Utf8NoBom -Path $tempMigrationPath -Content $transformed
            $master.Add("\echo Applying $($m.Version) $($m.File.Name)")
            $master.Add("\i '$($tempMigrationPath.Replace('\','/'))'")
        }
        else {
            Write-Utf8NoBom -Path $tempMigrationPath -Content $m.Content
            $master.Add("\echo Applying $($m.Version) $($m.File.Name)")
            $master.Add('BEGIN;')
            $master.Add("\i '$($tempMigrationPath.Replace('\','/'))'")
            $master.Add($journalInsert)
            $master.Add('COMMIT;')
        }
    }

    $master.Add("\echo Migration batch SQL completed")
    $master.Add("SELECT count(*) AS applied_migrations FROM supabase_migrations.schema_migrations;")
    Write-Utf8NoBom -Path $masterPath -Content ($master -join "`r`n")

    $logPath = Join-Path $PSScriptRoot ('pulse-migrations-psql-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.log')
    Write-Host ''
    Write-Host "Applying $($pending.Count) migrations. Output log: $logPath" -ForegroundColor Cyan

    & $PsqlPath '-X' '-v' 'ON_ERROR_STOP=1' '-f' $masterPath '-L' $logPath $connectionInfo
    $psqlExit = $LASTEXITCODE
    if ($psqlExit -ne 0) {
        Write-Host "psql failed with exit code $psqlExit. Completed migration versions remain recorded; the current failed migration is not marked applied." -ForegroundColor Red
        Write-Host 'Do not edit schema_migrations manually. Re-run this script after diagnosing the first failed migration; it will skip versions already recorded.' -ForegroundColor Yellow
        throw "Migration runner stopped. Review log: $logPath"
    }

    $finalCount = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-c', 'SELECT count(*) FROM supabase_migrations.schema_migrations;') -ConnectionInfo $connectionInfo
    $finalMinMax = Invoke-PsqlCapture -PsqlArgs @('-X', '-v', 'ON_ERROR_STOP=1', '-A', '-t', '-F', '|', '-c', 'SELECT min(version), max(version) FROM supabase_migrations.schema_migrations;') -ConnectionInfo $connectionInfo
    Write-Host ''
    Write-Host "Recorded migrations: $finalCount" -ForegroundColor Green
    Write-Host "Version range: $finalMinMax"
    if ([int]$finalCount -ne $ExpectedMigrationCount) {
        throw "Ожидалось $ExpectedMigrationCount записей, получено $finalCount. Проверь журнал и лог $logPath."
    }
    Write-Host 'SUCCESS: all 83 migration versions are recorded.' -ForegroundColor Green
    Write-Host "Log: $logPath"
}
finally {
    if ($tempDir -and (Test-Path $tempDir)) {
        Remove-Item -LiteralPath $tempDir -Recurse -Force -ErrorAction SilentlyContinue
    }
    if ($pgpassPath -and (Test-Path $pgpassPath)) {
        Remove-Item -LiteralPath $pgpassPath -Force -ErrorAction SilentlyContinue
    }
    if ($null -ne $oldPgpassFile) { $env:PGPASSFILE = $oldPgpassFile }
    else { Remove-Item Env:PGPASSFILE -ErrorAction SilentlyContinue }
    $plainPassword = $null
    $securePassword = $null
}
