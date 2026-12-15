#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Kabifff and the Highbridge contributors
"""Optional standalone service, NOT packaged in the desktop app.
Run with separately installed, separately licensed RNS/LXMF in your own environment.
The GPL desktop program only communicates over authenticated loopback JSON lines.
"""
import argparse
import base64
import hmac
import json
import os
from pathlib import Path
import secrets
import socket
import sys
import threading

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "rns-python/src/main/python"))
import highbridge_rns as engine

def serve(conn, token, configdir):
    lock = threading.Lock()
    active = False
    def emit(event):
        payload = (json.dumps(event, ensure_ascii=True) + "\n").encode()
        if len(payload) > 1_000_000:
            return
        with lock:
            try:
                conn.sendall(payload)
            except OSError:
                pass

    class Callbacks:
        def onMessage(self, source, title, content, timeMs, snr):
            emit(dict(ev="message", source=source, title=title, text=content, time=timeMs, snr=None if snr <= -998 else snr))
        def onGroupMessage(self, index, sender, text):
            emit(dict(ev="group", index=index, sender=sender, text=text))
        def onAnnounce(self, hash, name, aspect, hops):
            emit(dict(ev="announce", id=hash, name=name, aspect=aspect, hops=hops))
        def onDelivery(self, id, ok):
            emit(dict(ev="delivery", id=id, ok=ok))
        def onLog(self, line):
            emit(dict(ev="log", line=line))
    auth = False
    with conn.makefile("rb") as stream:
        while True:
            try:
                raw = stream.readline(1_000_001)
            except OSError:
                break
            if not raw or len(raw) > 1_000_000:
                break
            req = None
            try:
                c = json.loads(raw)
                req, cmd = c["req"], c["cmd"]
                if not auth:
                    if cmd != "hello" or not isinstance(c.get("token"), str) or not hmac.compare_digest(c["token"].encode(), token.encode()):
                        emit(dict(req=req, ok=False, error="Authentication failed"))
                        return False
                    auth = True
                    engine.set_bridge(Callbacks())
                    conn.settimeout(None)
                    value = "1"
                elif cmd == "start":
                    if active:
                        raise ValueError("Already started")
                    value = engine.start(configdir, False, "", False, 1200, str(c["name"])[:64], use_existing_config=True)
                    active = True
                elif not active:
                    raise ValueError("Start the service first")
                elif cmd == "announce":
                    engine.announce(); value = ""
                elif cmd == "send":
                    value = engine.send_lxmf(c["dest"], str(c["text"])[:2000])
                elif cmd == "join":
                    value = engine.join_group(int(c["index"]), c["name"], base64.b64decode(c["key"], validate=True))
                elif cmd == "group":
                    value = engine.send_group(int(c["index"]), c["sender"], str(c["text"])[:2000])
                elif cmd == "page":
                    value = engine.fetch_page(c["id"], c["path"], min(45, max(1, int(c["timeout"]))))
                elif cmd == "status":
                    value = engine.status()
                else:
                    raise ValueError("Unknown request")
                emit(dict(req=req, ok=True, value=str(value)))
            except Exception as exc:
                emit(dict(req=req, ok=False, error=str(exc)[:1000]))
                if not auth:
                    return False
    return auth

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--config-dir", required=True, help="Existing separate RNS configuration directory")
    p.add_argument("--port", type=int, default=47471)
    args = p.parse_args()
    config = str(Path(args.config_dir).expanduser().resolve())
    if not Path(config, "config").is_file():
        p.error("Create the RNS config first; this service never overwrites it.")
    if not 1024 <= args.port <= 65535:
        p.error("Port must be 1024–65535")
    token = secrets.token_urlsafe(32)
    with socket.socket() as server:
        server.bind(("127.0.0.1", args.port))
        server.listen(1)
        print(f"Connect Highbridge to port {args.port} with token: {token}", flush=True)
        while True:
            conn, _ = server.accept()
            with conn:
                conn.settimeout(10)
                try:
                    if serve(conn, token, config):
                        break
                except (OSError, ValueError):
                    pass
    # One authenticated session per process, so identities and callbacks never leak
    # between sessions. RNS lifecycle is process-scoped.
    engine.stop()

if __name__ == "__main__":
    main()
