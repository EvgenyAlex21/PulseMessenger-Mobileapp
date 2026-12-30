# 4.33.0 — Next-generation messaging acceptance

## Migration and RLS
1. Сделать backup staging DB и применить `20261226_next_generation_messaging.sql` после базовой схемы чатов/сообщений/звонков.
2. Проверить создание всех таблиц, индексов, trigger и RPC `upsert_chat_draft`.
3. Пользователь A не читает чужие черновики/backup; пользователь B не может писать в чужой чат.
4. `pulse_e2e_conversations` создаётся только в `pending`; обычный authenticated клиент не может самостоятельно выставить `active`.
5. В тестовом чате вручную установить `state='active'` через service role. INSERT/UPDATE сообщения с `body` или без `ciphertext`/MLS metadata должен завершаться ошибкой. Валидный MLS envelope должен проходить DB guard.
6. Проверить, что приватные ключи отсутствуют в таблицах и Storage.
7. Попробовать загрузить объект в `pulse-media` для E2E-active чата со старой и новой версией клиента; Storage RLS должен отклонить upload.
8. Попробовать прочитать старый объект `pulse-media` из E2E-active чата; legacy media read policy должна запретить выдачу.

## Offline read receipts and drafts
1. Открыть чат в airplane mode: локальная отметка прочтения должна остаться в зашифрованной outbox.
2. Восстановить сеть и убедиться, что `read_chat` доставляется, очередь очищается, повтор не меняет состояние назад.
3. Повторно поставить read intent для того же чата: в очереди остаётся последняя операция.
4. Проверить `upsert_chat_draft`: higher revision -> `applied`, lower -> `stale`, same revision/same hash -> `unchanged`, same revision/different hash -> `conflict`.
5. Два устройства с равной revision и разным payload не должны молча перетирать черновик; клиент должен показать конфликт/объединить его.

## Retention and scheduled messages
1. `after_send` задаёт `expires_at` для новых сообщений, но не меняет старую историю.
2. `after_read` запускает TTL при первом переходе receipt `read_at: null -> timestamp`.
3. Service-role job вызывает `purge_expired_messages`; authenticated/anon не могут вызывать функцию очистки.
4. Перед каскадным удалением attachment rows триггер создаёт строки в `expired_media_cleanup`; отдельный доверенный Storage worker удаляет объекты и подтверждает очередь.
5. Scheduled row принимает только будущее время до 1 года; пользователь может отменить только собственную pending-запись.
6. Service-role `claim_due_scheduled_messages` атомарно claim-ит строки с `SKIP LOCKED`; параллельные workers не должны получить одну строку.
7. Scheduled delivery Edge Function/worker ещё требуется развернуть отдельно; до этого планирование не считать production-функцией.

## Backup and media
1. Загрузить encrypted manifest и media chunks с проверкой SHA-256, chunk count и размера.
2. Прервать загрузку и возобновить с последнего подтверждённого chunk.
3. Восстановить в тестовый новый аккаунт через явное сопоставление ID; убедиться, что бинарные объекты остаются ciphertext до расшифровки на клиенте.
4. Проверить повреждённый chunk, неверный пароль/recovery key и отсутствие места.
5. Текущий релиз содержит схему хранения; Android transfer/restore UI и orchestration ещё должны быть реализованы.

## Calls
1. TURN выдаёт несколько URI (UDP/TCP/TLS); Android создаёт ICE server для каждого URI.
2. Проверить restrictive Wi-Fi, cellular, network handover, истечение TURN credential и повторное получение временных credentials.
3. Сравнить P2P/TURN; убедиться, что телеметрия не содержит SDP, ICE candidate, IP-адреса или медиаконтент.
4. LiveKit fallback, QoS sampling из WebRTC stats и автоматическая оценка качества требуют отдельного client/server integration; наличие таблицы само по себе их не подтверждает.

## Stickers and location
1. Проверить доступ к публичным sticker packs и запрет чтения приватных pack другим аккаунтам.
2. Проверить mime type, размеры изображения и storage bucket policies.
3. Проверить координаты на границах диапазона, точность и доступ только участникам чата.
4. Location sharing должна быть явным действием пользователя; постоянная геолокация не включается автоматически.

## Build and release
- Run `./gradlew testDebugUnitTest` and `./gradlew assembleDebug` with working Gradle distribution access.
- Test two physical Android devices, fresh install and upgrade from 4.32.0.
- Deploy Supabase migration and required scheduled jobs only in staging first.
