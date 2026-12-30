#!/usr/bin/env python3
"""Two-device manual staging acceptance runner for Pulse Messenger 4.58.0.

This runner installs/launches the APK, captures evidence and records operator
observations. It does NOT assert server-side correctness automatically; the
operator must verify the corresponding Supabase/LiveKit state in the dashboard.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
from typing import Any

PACKAGE = "com.pulse.messenger"
STEPS = [
    ("linked_device_pairing", "3.8 Связанные устройства: QR pairing",
     "Устройство A уже вошло в тестовый аккаунт. На B войдите в тот же аккаунт, создайте новый device proof и завершите QR pairing. На A явно подтвердите B. Проверьте появление устройства, fingerprint и время последнего heartbeat."),
    ("linked_device_sync", "3.8 Связанные устройства: синхронизация",
     "На A создайте/измените локальный черновик и настройку уведомлений. Дождитесь encrypted inbox на B, убедитесь в расшифровке. На B измените другой черновик и синхронизируйте обратно. Проверьте, что конфликтующий черновик не перезаписывается молча."),
    ("linked_device_revoke", "3.8 Связанные устройства: отзыв",
     "На A отзовите B. Не закрывая приложение на B, дождитесь heartbeat-проверки. Убедитесь, что B выходит из сессии, realtime/subscription сокеты закрываются и revoked device не может получить новые sync envelopes."),
    ("bot_inline_callbacks", "3.9 Bot API: inline и callback-кнопки",
     "В staging зарегистрируйте бота, включите inline mode, выполните inline query и отправьте сообщение с reply_markup. Нажмите callback-кнопку в клиенте; проверьте одноразовый callback answer, истечение callback и запрет для пользователя без доступа к чату."),
    ("bot_team_analytics_webhook", "3.9 Bot API: команда, аналитика и webhook",
     "Добавьте developer/analyst участника команды бота, проверьте ограничение ролей. Вызовите analytics за период и проверьте counts. Отправьте несколько update types, убедитесь в idempotent webhook queue, retry и отсутствии дублей."),
    ("miniapp_catalog_consent", "3.10 Mini Apps: каталог и consent",
     "Зарегистрируйте Mini App с HTTPS origin, контактами разработчика, privacy policy и terms. Найдите её в каталоге, откройте consent, откажитесь и убедитесь, что grant не создан; согласитесь и проверьте отображение издателя/ссылок/scopes."),
    ("miniapp_origin_security", "3.10 Mini Apps: origin и WebView",
     "Проверьте работу разрешённого HTTPS origin и API. Попробуйте http, другой HTTPS origin, javascript/file/content URI, mixed content и неверный TLS-сертификат — навигация/запросы должны блокироваться. Убедитесь, что launch token удаляется из fragment."),
    ("community_hierarchy_roles", "3.11 Communities: дерево и роли",
     "Создайте root и дочернее community, назначьте parent, проверьте наследование доступа на глубине дерева. Попробуйте цикл и превышение max depth — сервер обязан отклонить. Проверьте приоритет прямой роли над унаследованной."),
    ("community_members_audit", "3.11 Communities: участники и аудит",
     "Проверьте приглашение/вступление в дерево, список участников, изменение ролей, удаление участника и аудит. Убедитесь, что нельзя удалить owner, что admin не удаляет admin, а снятие членства не отбирает доступ, полученный через другую ветвь."),
    ("backup_restore", "3.4 Backup/Restore: перенос A → B",
     "На A создайте .pulsebackup с чатами и медиа, проверьте пароль и integrity manifest. Передайте файл на B и выполните restore. Сравните количества чатов/сообщений/медиа и SHA-256 исходных и восстановленных объектов; проверьте повторный запуск restore и повреждённый архив."),
    ("calls_1to1_audio_video", "3.5 Звонки: 1:1 audio/video",
     "Вызовите B с A, проверьте разрешения микрофона/камеры, двусторонний звук и видео, завершение с обеих сторон. Переключите Wi-Fi/mobile network, сверните приложение, проверьте reconnect и heartbeat/серверное завершение зависшей сессии."),
    ("calls_group_livekit", "3.5 Звонки: групповая LiveKit-комната",
     "Откройте групповую комнату, подключите оба устройства, проверьте токены, публикацию/подписку аудио-видео, отключение участника, пустую комнату и cleanup. Отдельно проверьте, что MLS-чат не выдаёт незашифрованный звонок."),
    ("view_once_lifecycle", "3.7 View-once: изображение/видео/аудио",
     "Отправьте view-once изображение, видео и аудио. Проверьте claim, доступ только получателю, подтверждение после фактического просмотра/первого кадра/начала воспроизведения, закрытие до просмотра и истечение lease."),
    ("view_once_recovery_limits", "3.7 View-once: сбой и ограничения",
     "Отключите сеть после claim, завершите процесс во время загрузки, повторно откройте экран и проверьте documented recovery policy. Проверьте отказ для слишком большого файла, просроченного signed access и повторного claim; подтвердите Storage cleanup."),
]


def run(cmd: list[str], *, timeout: int = 60, check: bool = True) -> subprocess.CompletedProcess[bytes]:
    proc = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
    if check and proc.returncode != 0:
        raise RuntimeError(f"Command failed ({proc.returncode}): {' '.join(cmd)}\n{proc.stderr.decode(errors='replace')}")
    return proc


def write_json(path: Path, payload: dict[str, Any]) -> None:
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, default=Path("app/build/outputs/apk/debug/app-debug.apk"))
    parser.add_argument("--out", type=Path, default=Path("acceptance_evidence/4.58.0"))
    parser.add_argument("--serial-a", help="ADB serial for primary device A")
    parser.add_argument("--serial-b", help="ADB serial for linked/test device B")
    parser.add_argument("--skip-install", action="store_true", help="Do not reinstall APK")
    args = parser.parse_args()

    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    report: dict[str, Any] = {
        "release": "4.58.0",
        "started_at": dt.datetime.now(dt.timezone.utc).isoformat(),
        "status": "NOT RUN",
        "package": PACKAGE,
        "apk": str(args.apk.resolve()),
        "devices": [],
        "steps": [],
        "limitations": [
            "This runner records manual observations; it cannot independently prove server-side state.",
            "Supabase, Storage, Edge Functions, TURN and LiveKit dashboards must be checked by the operator.",
            "A PASS is an operator attestation, not an automated cryptographic or penetration-test result.",
        ],
    }
    adb = shutil.which("adb")
    if not adb:
        report["blocker"] = "adb executable not found on PATH; no physical-device staging test was run."
        write_json(out / "acceptance-report.json", report)
        print(report["blocker"], file=sys.stderr)
        print(f"Report: {out / 'acceptance-report.json'}")
        return 2

    apk = args.apk.resolve()
    if not args.skip_install and not apk.is_file():
        report["blocker"] = f"APK not found: {apk}. Build/install the debug or staging APK first."
        write_json(out / "acceptance-report.json", report)
        print(report["blocker"], file=sys.stderr)
        return 2

    devices = run([adb, "devices", "-l"]).stdout.decode(errors="replace").splitlines()[1:]
    online = [line.split()[0] for line in devices if len(line.split()) >= 2 and line.split()[1] == "device"]
    unauthorized = [line.split()[0] for line in devices if len(line.split()) >= 2 and line.split()[1] == "unauthorized"]
    serial_a, serial_b = args.serial_a, args.serial_b
    if not serial_a or not serial_b:
        if len(online) >= 2:
            serial_a, serial_b = serial_a or online[0], serial_b or next((x for x in online if x != serial_a), online[1])
    if not serial_a or not serial_b or serial_a == serial_b or serial_a not in online or serial_b not in online:
        report["blocker"] = "Two distinct authorized physical Android devices are required."
        report["adb_online_devices"] = online
        report["adb_unauthorized_devices"] = unauthorized
        write_json(out / "acceptance-report.json", report)
        print(report["blocker"], file=sys.stderr)
        print(f"Online: {online}; unauthorized: {unauthorized}")
        print(f"Report: {out / 'acceptance-report.json'}")
        return 2

    serials = [("A", serial_a), ("B", serial_b)]
    for label, serial in serials:
        info = run([adb, "-s", serial, "shell", "getprop", "ro.build.version.release"]).stdout.decode(errors="replace").strip()
        report["devices"].append({"label": label, "serial": serial, "android_release": info})
        if not args.skip_install:
            run([adb, "-s", serial, "install", "-r", str(apk)], timeout=180)
        run([adb, "-s", serial, "shell", "monkey", "-p", PACKAGE, "1"], timeout=30)
        time.sleep(2)
        screenshot = run([adb, "-s", serial, "exec-out", "screencap", "-p"], timeout=30).stdout
        (out / f"device-{label}-initial.png").write_bytes(screenshot)
        (out / f"device-{label}-initial.sha256").write_text(hashlib.sha256(screenshot).hexdigest() + "  initial.png\n", encoding="utf-8")

    print("\nBoth devices are online and app launch was requested.")
    print("Ensure A and B are connected to the SAME staging Supabase project, but use the intended test accounts.")
    print("For each step record p=PASS, f=FAIL, b=BLOCKED, s=SKIP. Do not select PASS unless manually verified.\n")
    for index, (key, title, instruction) in enumerate(STEPS, start=1):
        print(f"[{index}/{len(STEPS)}] {title}\n{instruction}")
        while True:
            value = input("Result [p/f/b/s], or q to stop: ").strip().lower()
            if value in {"p", "f", "b", "s", "q"}:
                break
        if value == "q":
            report["steps"].append({"id": key, "title": title, "result": "NOT RUN", "notes": "Stopped by operator"})
            break
        result = {"p": "PASS", "f": "FAIL", "b": "BLOCKED", "s": "SKIP"}[value]
        notes = input("Observed result / Supabase evidence reference (optional): ").strip()
        evidence: list[str] = []
        for label, serial in serials:
            try:
                shot = run([adb, "-s", serial, "exec-out", "screencap", "-p"], timeout=30).stdout
                shot_path = out / f"{index:02d}-{key}-device-{label}.png"
                shot_path.write_bytes(shot)
                evidence.append(shot_path.name)
                log = run([adb, "-s", serial, "logcat", "-d", "-t", "5000"], timeout=30, check=False).stdout
                (out / f"{index:02d}-{key}-device-{label}-logcat.txt").write_bytes(log)
            except Exception as exc:  # evidence collection should not erase operator result
                evidence.append(f"capture_error:{label}:{exc}")
        report["steps"].append({"id": key, "title": title, "result": result, "notes": notes, "evidence": evidence})
        write_json(out / "acceptance-report.json", report)

    results = [step["result"] for step in report["steps"]]
    report["finished_at"] = dt.datetime.now(dt.timezone.utc).isoformat()
    if len(report["steps"]) < len(STEPS):
        report["status"] = "PARTIAL - OPERATOR STOPPED"
    elif all(result == "PASS" for result in results):
        report["status"] = "MANUAL ACCEPTANCE RECORDED - ALL STEPS PASS"
    elif any(result == "FAIL" for result in results):
        report["status"] = "MANUAL ACCEPTANCE FAILED"
    else:
        report["status"] = "MANUAL ACCEPTANCE INCOMPLETE"
    report["summary"] = {result: results.count(result) for result in {"PASS", "FAIL", "BLOCKED", "SKIP", "NOT RUN"}}
    write_json(out / "acceptance-report.json", report)
    print(f"\nStatus: {report['status']}\nEvidence: {out}")
    return 0 if report["status"] == "MANUAL ACCEPTANCE RECORDED - ALL STEPS PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
