import json
import os
import time

from flask import request
from flask_socketio import emit

import app_socket
import bridge_client
from config import SYMBOL_DIR
from core import app, socketio
from event_store import store
from routes import api_maps, api_symbol_list, api_thread_analyze
from symbols import resolve_symbol_from_file


@socketio.on("rpc")
def rpc_call(msg):
    rid = msg.get("id")
    method = msg.get("method")
    params = msg.get("params") or {}
    try:
        if method == "search":
            res = store.search(
                query=params.get("q"),
                pid=params.get("pid"),
                tid=params.get("tid"),
                comm=params.get("comm"),
                nr=params.get("nr"),
                name=params.get("name"),
                antidebug_only=bool(params.get("antidebug")),
                has_retval=bool(params.get("has_retval")),
                offset=int(params.get("offset", 0) or 0),
                limit=int(params.get("limit", 100) or 100),
            )
            emit("rpc_result", {"id": rid, "ok": True, "data": res})
            return

        if method == "clear":
            store.clear()
            app_socket.reset_seq()
            socketio.emit("stats_update", store.get_global_stats())
            emit("rpc_result", {"id": rid, "ok": True, "data": {"ok": True}})
            return

        if method == "get_pids":
            emit("rpc_result", {"id": rid, "ok": True, "data": store.get_pid_summary()})
            return

        if method == "pid_events":
            pid = int(params.get("pid") or 0)
            offset = int(params.get("offset", 0) or 0)
            limit = int(params.get("limit", 200) or 200)
            emit("rpc_result", {"id": rid, "ok": True, "data": store.get_pid_events(pid, offset, limit)})
            return

        if method == "pid_timeline":
            pid = int(params.get("pid") or 0)
            emit("rpc_result", {"id": rid, "ok": True, "data": store.get_pid_timeline(pid)})
            return

        if method == "thread_analyze":
            pid = int(params.get("pid") or 0)
            with app.test_request_context(f"/api/thread_analyze?pid={pid}"):
                resp = api_thread_analyze()
            if isinstance(resp, tuple):
                resp = resp[0]
            emit("rpc_result", {"id": rid, "ok": True, "data": resp.get_json()})
            return

        if method == "maps":
            pid = int(params.get("pid") or 0)
            with app.test_request_context(f"/api/maps?pid={pid}"):
                resp = api_maps()
            if isinstance(resp, tuple):
                resp = resp[0]
            emit("rpc_result", {"id": rid, "ok": True, "data": resp.get_json()})
            return

        if method == "strings_summary":
            res = store.strings_summary(
                query=params.get("q"),
                min_len=int(params.get("min_len", 5) or 5),
                max_items=int(params.get("max_items", 2000) or 2000),
                max_scan=int(params.get("max_scan", 20000) or 20000),
            )
            emit("rpc_result", {"id": rid, "ok": True, "data": res})
            return

        if method == "symbol_list":
            with app.test_request_context("/api/symbol/list"):
                resp = api_symbol_list()
            if isinstance(resp, tuple):
                resp = resp[0]
            emit("rpc_result", {"id": rid, "ok": True, "data": resp.get_json()})
            return

        if method == "symbol_resolve":
            mod = (params.get("module") or "").strip()
            off = (params.get("offset_hex") or "").strip().lower()
            if not mod or not off.startswith("0x"):
                emit("rpc_result", {"id": rid, "ok": True, "data": {"ok": False}})
                return
            map_path = os.path.join(SYMBOL_DIR, f"{mod}.json")
            if os.path.exists(map_path):
                try:
                    with open(map_path) as fmap:
                        mapping = json.load(fmap)
                    for entry in mapping.get("entries", []):
                        fp = os.path.join(SYMBOL_DIR, entry["file"])
                        if os.path.exists(fp):
                            r = resolve_symbol_from_file(fp, off)
                            if r:
                                emit("rpc_result", {"id": rid, "ok": True, "data": {"ok": True, "result": r}})
                                return
                except: pass
            path = os.path.join(SYMBOL_DIR, os.path.basename(mod))
            if not os.path.exists(path):
                emit("rpc_result", {"id": rid, "ok": True, "data": {"ok": False}})
                return
            r = resolve_symbol_from_file(path, off)
            emit("rpc_result", {"id": rid, "ok": True, "data": {"ok": True, "result": r}})
            return

        if method == "app_cmd":
            cmd = (params.get("cmd") or "").strip().upper()
            ok = False
            if cmd == "STOP":
                ok = app_socket.send("CMD STOP")
            elif cmd == "CLEAR_EVENTS":
                ok = app_socket.send("CMD CLEAR_EVENTS")
            elif cmd == "CLEAR_HISTORY":
                ok = app_socket.send("CMD CLEAR_HISTORY")
            emit("rpc_result", {"id": rid, "ok": True, "data": {"ok": ok}})
            return

        emit("rpc_result", {"id": rid, "ok": False, "error": "unknown_method"})
    except Exception as e:
        emit("rpc_result", {"id": rid, "ok": False, "error": str(e)})


@socketio.on("connect")
def handle_connect():
    print(f"[WS] Client connected: {request.sid}")
    b = bridge_client.get()
    emit("bridge_status", {"connected": b.connected if b else False})
    emit("stats_update", store.get_global_stats())


@socketio.on("request_stats")
def handle_request_stats():
    emit("stats_update", store.get_global_stats())


@socketio.on("request_pid_timeline")
def handle_pid_timeline(data):
    pid = data.get("pid", 0)
    emit("pid_timeline", {
        "pid": pid,
        "timeline": store.get_pid_timeline(pid),
    })


def stats_broadcaster():
    """Push stats every 2 seconds when they change."""
    last_sig = None
    while True:
        time.sleep(2)
        try:
            s = store.get_global_stats()
            sig = (
                s.get("total_events"),
                s.get("unique_pids"),
                s.get("unique_syscalls"),
                s.get("antidebug_count"),
                s.get("last_time"),
            )
            if sig != last_sig:
                last_sig = sig
                socketio.emit("stats_update", s)
        except Exception:
            pass
