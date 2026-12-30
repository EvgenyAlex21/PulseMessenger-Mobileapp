#!/usr/bin/env python3
"""Staging-only concurrency smoke tests for Pulse group moderation RPCs.

Required environment:
  SUPABASE_URL, SUPABASE_ANON_KEY, PULSE_TEST_CHAT_ID
  PULSE_TEST_OWNER_TOKEN, PULSE_TEST_ADMIN_TOKEN
  PULSE_TEST_TARGET_USER_ID (ordinary group member)
  PULSE_TEST_JOINER_A_TOKEN, PULSE_TEST_JOINER_B_TOKEN (not group members)
Optional:
  PULSE_TEST_JOINER_C_TOKEN (not a group member; duplicate join request test)

Tokens are supplied by the operator. The script never prints bearer tokens.
Do not run against production: it creates an invite and temporarily restricts a member.
"""

from __future__ import annotations

import concurrent.futures
import json
import os
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any


@dataclass
class RpcResult:
    status: int
    body: Any

    @property
    def ok(self) -> bool:
        return 200 <= self.status < 300


def required(name: str) -> str:
    value = os.getenv(name, "").strip()
    if not value:
        raise SystemExit(f"Missing environment variable: {name}")
    return value


BASE_URL = required("SUPABASE_URL").rstrip("/")
ANON_KEY = required("SUPABASE_ANON_KEY")
CHAT_ID = required("PULSE_TEST_CHAT_ID")
OWNER = required("PULSE_TEST_OWNER_TOKEN")
ADMIN = required("PULSE_TEST_ADMIN_TOKEN")
TARGET = required("PULSE_TEST_TARGET_USER_ID")
JOINER_A = required("PULSE_TEST_JOINER_A_TOKEN")
JOINER_B = required("PULSE_TEST_JOINER_B_TOKEN")
JOINER_C = os.getenv("PULSE_TEST_JOINER_C_TOKEN", "").strip()


def rpc(token: str, function: str, payload: dict[str, Any]) -> RpcResult:
    url = f"{BASE_URL}/rest/v1/rpc/{function}"
    data = json.dumps(payload).encode("utf-8")
    request = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={
            "apikey": ANON_KEY,
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read().decode("utf-8", errors="replace")
            try:
                body = json.loads(raw) if raw else None
            except json.JSONDecodeError:
                body = raw
            return RpcResult(response.status, body)
    except urllib.error.HTTPError as error:
        raw = error.read().decode("utf-8", errors="replace")
        try:
            body = json.loads(raw) if raw else None
        except json.JSONDecodeError:
            body = raw
        return RpcResult(error.code, body)
    except Exception as error:  # noqa: BLE001 - test harness must surface transport failures.
        return RpcResult(0, str(error))


def assert_all_ok(name: str, results: list[RpcResult]) -> None:
    for result in results:
        if not result.ok:
            raise AssertionError(f"{name}: expected HTTP 2xx, got {result.status}: {result.body}")
    print(f"PASS {name}: {len(results)} concurrent calls returned 2xx")


def run() -> None:
    # Two distinct moderator operations on the same ordinary member. The chat-row
    # lock must serialize role and restriction mutations without partial state.
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        futures = [
            pool.submit(rpc, OWNER, "set_group_member_role", {
                "p_chat_id": CHAT_ID, "p_user_id": TARGET, "p_role": "member"
            }),
            pool.submit(rpc, ADMIN, "set_group_member_restriction", {
                "p_chat_id": CHAT_ID, "p_user_id": TARGET, "p_duration_minutes": 15
            }),
        ]
        role_race = [future.result() for future in futures]
    assert_all_ok("owner role update vs admin restriction", role_race)

    # An invite with max_uses=1 must admit at most one of two concurrent users.
    created = rpc(OWNER, "create_group_invite_link", {
        "p_chat_id": CHAT_ID, "p_expires_in_hours": 1, "p_max_uses": 1
    })
    if not created.ok:
        raise AssertionError(f"create_group_invite_link failed: {created.status}: {created.body}")
    invite_code = created.body if isinstance(created.body, str) else str(created.body)
    if not isinstance(invite_code, str) or len(invite_code.strip('"')) != 48:
        raise AssertionError(f"Unexpected invite code response: {created.body}")
    invite_code = invite_code.strip('"')
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        futures = [
            pool.submit(rpc, JOINER_A, "accept_group_invite", {"p_code": invite_code}),
            pool.submit(rpc, JOINER_B, "accept_group_invite", {"p_code": invite_code}),
        ]
        invite_race = [future.result() for future in futures]
    successes = sum(result.ok for result in invite_race)
    if successes != 1:
        raise AssertionError(
            "single-use invite must accept exactly one concurrent joiner; "
            f"observed {successes} successes: {[r.status for r in invite_race]}"
        )
    print("PASS max_uses=1 invite: exactly one of two concurrent joiners succeeded")

    # The 51-ID rejection happens before the moderation loop, so it must not make
    # any partial changes. Random-looking fixed UUIDs need not exist in auth.users.
    over_limit = [f"00000000-0000-4000-8000-{index:012d}" for index in range(1, 52)]
    rejected = rpc(OWNER, "bulk_moderate_group_members", {
        "p_chat_id": CHAT_ID,
        "p_user_ids": over_limit,
        "p_action": "restrict",
        "p_duration_minutes": 10,
    })
    if rejected.ok:
        raise AssertionError("bulk_moderate_group_members accepted 51 targets; expected a validation error")
    print(f"PASS bulk limit: 51 targets rejected with HTTP {rejected.status}")

    # Optional: concurrent duplicate requests by one non-member should resolve to
    # one pending request id due group-row locking + partial unique index.
    if JOINER_C:
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            futures = [pool.submit(rpc, JOINER_C, "request_group_join", {"p_chat_id": CHAT_ID}) for _ in range(4)]
            duplicate_requests = [future.result() for future in futures]
        if not all(item.ok for item in duplicate_requests):
            raise AssertionError(f"duplicate join requests returned non-2xx: {[item.status for item in duplicate_requests]}")
        ids = {str(item.body).strip('"') for item in duplicate_requests}
        if len(ids) != 1:
            raise AssertionError(f"duplicate join requests produced multiple IDs: {ids}")
        print("PASS duplicate join requests: 4 concurrent calls returned one pending request id")

    # Clean up the temporary member restriction used by the first race.
    cleanup = rpc(OWNER, "set_group_member_restriction", {
        "p_chat_id": CHAT_ID, "p_user_id": TARGET, "p_duration_minutes": None
    })
    if not cleanup.ok:
        print(f"WARN temporary restriction cleanup failed: HTTP {cleanup.status}: {cleanup.body}")
    else:
        print("PASS cleanup: temporary test restriction removed")


if __name__ == "__main__":
    try:
        run()
    except AssertionError as error:
        print(f"FAIL: {error}", file=sys.stderr)
        raise SystemExit(1)
