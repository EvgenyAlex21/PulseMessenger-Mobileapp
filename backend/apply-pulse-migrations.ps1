# Pulse Messenger: safe batch migration runner for Windows PowerShell 5.1+
# Uses Supabase CLI and the project's IPv4 Session Pooler URL.
# Does not execute raw SQL, edit migration history, or print credentials.

$ErrorActionPreference = 'Stop'

$ExpectedProjectRef = 'taplvyxbotwbuyzlycsj'
$ExpectedProjectName = 'PulseMessenger'
$ExpectedMigrationCount = 83
$BackendRoot = $PSScriptRoot
$SupabaseDir = Join-Path $BackendRoot 'supabase'
$MigrationsDir = Join-Path $SupabaseDir 'migrations'
$LinkFile = Join-Path $SupabaseDir '.temp\linked-project.json'

function Get-SessionPoolerUrl {
    param([string]$ExistingUrl)

    $connectionUrl = $ExistingUrl
    if ([string]::IsNullOrWhiteSpace($connectionUrl)) {
        Write-Host 'PULSE_DB_URL is not set. Paste the Session pooler URI from Supabase; input will be hidden.' -ForegroundColor Yellow
        $secureInput = Read-Host 'Session pooler URI' -AsSecureString
        if ($null -eq $secureInput -or $secureInput.Length -eq 0) {
            throw 'No Session pooler URI was entered. Nothing was changed.'
        }
        $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureInput)
        try {
            $connectionUrl = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
        }
        finally {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
        }
    }

    try {
        $uri = [System.Uri]$connectionUrl
    }
    catch {
        throw 'PULSE_DB_URL is not a valid PostgreSQL URI. Copy the full URI from Supabase > Connect > Session pooler > URI. Nothing was changed.'
    }

    if (-not $uri.IsAbsoluteUri -or $uri.Scheme -notin @('postgres', 'postgresql')) {
        throw 'The connection value must be a postgresql:// or postgres:// URI. Nothing was changed.'
    }
    if ($uri.Host -notlike '*.pooler.supabase.com' -or $uri.Port -ne 5432) {
        throw 'Wrong connection method. Use Supabase Session pooler for IPv4: host ending in .pooler.supabase.com and port 5432. Do not use Direct or Transaction pooler here.'
    }
    if ($uri.AbsolutePath.Trim('/') -ne 'postgres') {
        throw 'The Session pooler URI must target database postgres. Nothing was changed.'
    }

    $userInfo = $uri.UserInfo
    if ([string]::IsNullOrWhiteSpace($userInfo) -or $userInfo.IndexOf(':') -lt 1) {
        throw 'The URI does not contain both a PostgreSQL username and password. Copy the complete Session pooler URI.'
    }
    $encodedUser = $userInfo.Substring(0, $userInfo.IndexOf(':'))
    $dbUser = [System.Uri]::UnescapeDataString($encodedUser)
    $expectedDbUser = 'postgres.' + $ExpectedProjectRef
    if ($dbUser -ne $expectedDbUser) {
        throw "The Session pooler username does not match project $ExpectedProjectRef. Expected postgres.<project-ref>. Nothing was changed."
    }

    return $connectionUrl
}

if (-not (Get-Command 'supabase' -ErrorAction SilentlyContinue)) {
    throw 'Supabase CLI is not installed or is not in PATH. Install it, reopen PowerShell, then run supabase --version.'
}
if (-not (Test-Path -LiteralPath (Join-Path $SupabaseDir 'config.toml') -PathType Leaf)) {
    throw "Supabase config not found: $SupabaseDir"
}
if (-not (Test-Path -LiteralPath $MigrationsDir -PathType Container)) {
    throw "Migration folder not found: $MigrationsDir"
}
if (-not (Test-Path -LiteralPath $LinkFile -PathType Leaf)) {
    throw "This backend folder is not linked locally. Run: supabase login; then supabase link --project-ref $ExpectedProjectRef; then rerun this script."
}

try {
    $linkedProject = Get-Content -LiteralPath $LinkFile -Raw | ConvertFrom-Json
}
catch {
    throw "Could not read Supabase link metadata at $LinkFile. Run supabase link --project-ref $ExpectedProjectRef and retry."
}
if ([string]$linkedProject.ref -ne $ExpectedProjectRef) {
    throw "Wrong Supabase project is linked. Expected ref '$ExpectedProjectRef' ($ExpectedProjectName), found '$($linkedProject.ref)'. Nothing was changed."
}

$files = @(Get-ChildItem -LiteralPath $MigrationsDir -File -Filter '*.sql' | Sort-Object Name)
if ($files.Count -ne $ExpectedMigrationCount) {
    throw "Expected $ExpectedMigrationCount SQL migrations in $MigrationsDir, found $($files.Count). Nothing was changed. Do not include *.sql.tmp files."
}

$versions = @()
$localNames = @{}
foreach ($file in $files) {
    if ($file.Name -notmatch '^(?<version>\d{14})_(?<slug>[A-Za-z0-9][A-Za-z0-9._-]*)\.sql$') {
        throw "Unexpected migration filename '$($file.Name)'. Nothing was changed."
    }
    $version = $Matches['version']
    if ($localNames.ContainsKey($file.Name)) {
        throw "Duplicate migration filename '$($file.Name)'. Nothing was changed."
    }
    $versions += $version
    $localNames[$file.Name] = $true
}
if (@($versions | Sort-Object -Unique).Count -ne $ExpectedMigrationCount) {
    throw 'Migration versions are not unique. Nothing was changed.'
}

$connectionUrl = Get-SessionPoolerUrl -ExistingUrl $env:PULSE_DB_URL
$remoteArgument = '--remote=' + $connectionUrl
$poolerUri = [System.Uri]$connectionUrl

Write-Host ''
Write-Host 'Pulse Messenger migration batch' -ForegroundColor Cyan
Write-Host "Project: $ExpectedProjectName"
Write-Host "Project ref: $ExpectedProjectRef"
Write-Host "Local SQL migrations: $($files.Count)"
Write-Host "Connection: Session pooler ($($poolerUri.Host):$($poolerUri.Port)); credentials hidden"
Write-Host 'Method: Supabase CLI over the IPv4 Session pooler; only unapplied migration versions can be applied.'
Write-Host ''

Push-Location $BackendRoot
try {
    Write-Host '--- Current remote migration history (Session pooler) ---' -ForegroundColor Cyan
    & supabase migration list $remoteArgument
    if ($LASTEXITCODE -ne 0) {
        throw 'Could not read migration history through Session pooler. No migrations were applied.'
    }

    Write-Host ''
    Write-Host '--- Dry run (no SQL is executed; Session pooler) ---' -ForegroundColor Cyan
    $savedErrorActionPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $dryRunLines = @(
            & supabase db push $remoteArgument --dry-run 2>&1 |
                ForEach-Object { [string]$_ }
        )
        $dryRunExitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $savedErrorActionPreference
    }

    foreach ($line in $dryRunLines) { Write-Host $line }
    if ($dryRunExitCode -ne 0) {
        throw 'Dry run over Session pooler failed. No migrations were applied. Save the complete CLI error.'
    }

    $dryRunText = $dryRunLines -join [Environment]::NewLine
    if ($dryRunText -notmatch '(?im)Would push these migrations:') {
        Write-Host ''
        Write-Host 'The CLI did not report pending migrations. No push was started.' -ForegroundColor Yellow
        Write-Host 'Review the migration history above. If the database is up to date, there is nothing to apply.'
        return
    }

    $planned = @()
    foreach ($file in $files) {
        if ($dryRunText.IndexOf($file.Name, [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
            $planned += $file.Name
        }
    }
    if ($planned.Count -eq 0) {
        throw 'Dry run announced pending migrations, but no validated local filenames appeared. Nothing was applied.'
    }

    Write-Host ''
    Write-Host "Pending migrations to apply: $($planned.Count)" -ForegroundColor Yellow
    foreach ($name in $planned) { Write-Host "  $name" }
    Write-Host ''
    Write-Host "Target must be custom Postgres at $($poolerUri.Host):$($poolerUri.Port). The username was checked against $ExpectedProjectRef." -ForegroundColor Yellow
    if ((Read-Host "Type APPLY to continue against $ExpectedProjectName ($ExpectedProjectRef) through Session pooler") -cne 'APPLY') {
        Write-Host 'Cancelled. No migrations were applied.' -ForegroundColor Yellow
        return
    }

    Write-Host ''
    Write-Host '--- Applying pending migrations through Supabase CLI over Session pooler ---' -ForegroundColor Cyan
    & supabase db push $remoteArgument
    if ($LASTEXITCODE -ne 0) {
        throw 'supabase db push failed over Session pooler. Do not run raw SQL or edit migration history. Run this script again to re-check the remote history, or save the complete error for diagnosis.'
    }

    Write-Host ''
    Write-Host '--- Remote migration history after push (Session pooler) ---' -ForegroundColor Cyan
    & supabase migration list $remoteArgument
    if ($LASTEXITCODE -ne 0) {
        throw 'Push command returned success, but verification could not read remote migration history through Session pooler. Run supabase migration list with the same --remote URL.'
    }

    Write-Host ''
    Write-Host 'CLI push completed. Verify that every intended local version is marked applied in the Remote column.' -ForegroundColor Green
}
finally {
    Pop-Location
}
