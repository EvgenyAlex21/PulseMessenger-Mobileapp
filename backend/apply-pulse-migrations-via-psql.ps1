# DEPRECATED: this manual psql migration runner is intentionally disabled.
# Use apply-pulse-migrations.ps1 instead. It delegates ordering and history
# tracking to the Supabase CLI and applies only pending migration versions.

$ErrorActionPreference = 'Stop'
Write-Host 'This manual psql runner is disabled.' -ForegroundColor Yellow
Write-Host 'From the backend folder, run:' -ForegroundColor Cyan
Write-Host '  Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force'
Write-Host '  .\apply-pulse-migrations.ps1'
throw 'Stopped intentionally. Do not apply migration SQL files manually or edit supabase_migrations.schema_migrations by hand.'
