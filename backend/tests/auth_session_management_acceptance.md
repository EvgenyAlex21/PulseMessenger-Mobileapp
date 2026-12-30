# Auth session/device management — staging acceptance

Migration: `backend/migrations/20261226_auth_session_management.sql`.

> Выполнять только в Supabase staging и на тестовых пользователях. Не запрашивать, не сохранять и не публиковать access/refresh tokens.

## Preparation

1. Сделайте schema backup.
2. Примените migration от имени владельца Supabase проекта.
3. Проверьте, что четыре RPC доступны только роли `authenticated`, а прямые table permissions для `anon`/`authenticated` отсутствуют.
4. Соберите 4.40.0 с test `secrets.properties`; войдите тестовым аккаунтом на два устройства (A и B).
5. На каждом устройстве откройте профиль и дождитесь регистрации session metadata.

## Expected behavior

- `pulse_register_auth_session_device`: сохраняет только device label/platform/version для session_id из JWT, принадлежащего `auth.uid()`; не принимает чужую session_id от клиента.
- `pulse_list_auth_sessions`: выводит только `auth.sessions` данного пользователя; текущий JWT размечается `is_current=true`; metadata другого пользователя недоступна.
- `pulse_revoke_auth_session`: отклоняет null/current id, не удаляет session другого пользователя, возвращает `false` для несуществующей/непринадлежащей строки, `true` при удалении одной своей другой сессии.
- `pulse_revoke_other_auth_sessions`: удаляет все другие session rows текущего пользователя, сохраняет текущую session и возвращает число удалённых строк.
- после revoke refresh token удалённого клиента должен перестать обновлять сессию; ранее выданный access JWT может оставаться действительным до `exp`.

## SQL review checks

```sql
select routine_name, grantee, privilege_type
from information_schema.routine_privileges
where routine_schema = 'public'
  and routine_name in (
    'pulse_register_auth_session_device',
    'pulse_list_auth_sessions',
    'pulse_revoke_auth_session',
    'pulse_revoke_other_auth_sessions'
  )
order by routine_name, grantee;

select grantee, privilege_type
from information_schema.role_table_grants
where table_schema = 'public'
  and table_name = 'pulse_auth_session_devices'
order by grantee, privilege_type;
```

Verify no `anon`/`PUBLIC` execute grants and no direct table grants to client roles. Function owner privileges must be reviewed in the actual project; this SQL migration assumes execution by a trusted project owner.

## Manual attack/negative cases

- JWT for user A tries to register a random/other user's session id — must fail.
- JWT for user A lists sessions — must never contain sessions for user B.
- JWT for user A calls revoke with user B session id — returns false/no deletion.
- JWT tries to revoke its own session — must fail.
- Anonymous request calls any RPC — must fail.
- Revoke all other sessions — current session remains present and usable.
- Call revoke all from stale/revoked current session — must fail at Auth/JWT validation.

## Status template

- [ ] Migration applied to staging
- [ ] Function ACL verified
- [ ] Two-device list verified
- [ ] Single-session revoke verified
- [ ] Revoke-all verified
- [ ] Other-user isolation verified
- [ ] Refresh failure verified on revoked client
- [ ] Access-JWT expiration caveat accepted by product/security owner
