import hashlib
import json
import os
import re
import subprocess
from collections import defaultdict

from flask import jsonify, request, send_file

import app_socket
import bridge_client
from broadcaster import broadcaster
from config import SYMBOL_DIR
from core import app, socketio
from event_store import store
from normalize import normalize_event
from symbols import resolve_symbol_from_file


@app.route("/")
def index():
    return send_file(os.path.join(app.static_folder, "index.html"))


@app.route("/api/stats")
def api_stats():
    return jsonify(store.get_global_stats())


@app.route("/api/ingest", methods=["POST"])
def api_ingest():
    data = request.get_json(silent=True)
    if data is None:
        return jsonify({"ok": False, "error": "invalid_json"}), 400

    items = data if isinstance(data, list) else [data]
    added = 0
    last_idx = None
    for raw in items:
        ev = normalize_event(raw)
        if ev is None:
            continue
        idx = store.add(ev)
        last_idx = idx
        added += 1
        broadcaster.push(idx, ev)

    return jsonify({"ok": True, "added": added, "last_idx": last_idx})


@app.route("/api/clear", methods=["POST"])
def api_clear():
    store.clear()
    app_socket.reset_seq()
    socketio.emit("stats_update", store.get_global_stats())
    return jsonify({"ok": True})


@app.route("/api/app/stop", methods=["POST"])
def api_app_stop():
    ok = app_socket.send("CMD STOP")
    return jsonify({"ok": ok})


@app.route("/api/app/clear", methods=["POST"])
def api_app_clear():
    ok = app_socket.send("CMD CLEAR_EVENTS")
    app_socket.reset_seq()
    return jsonify({"ok": ok})


@app.route("/api/app/clear_history", methods=["POST"])
def api_app_clear_history():
    ok = app_socket.send("CMD CLEAR_HISTORY")
    return jsonify({"ok": ok})


_MAPS_LINE_RE = re.compile(r"^[0-9a-fA-F]+-[0-9a-fA-F]+\s+[rwxsp-]{4}\s")


def _looks_like_maps(text):
    """True if at least one non-blank line matches /proc/<pid>/maps format.
    Guards against shells that print 'Permission denied' to stdout (or that
    swallow stderr) — the old 'out.strip() != ""' check accepted those as
    valid maps content, leaving the web cache empty so every backtrace
    address resolved to 'unmapped'."""
    if not text:
        return False
    for line in text.splitlines():
        s = line.strip()
        if not s:
            continue
        return bool(_MAPS_LINE_RE.match(s))
    return False


@app.route("/api/maps")
def api_maps():
    pid = request.args.get("pid", None, type=int)
    if pid is None or pid <= 0:
        return jsonify({"ok": False, "error": "pid_required"}), 400

    def run(cmd):
        try:
            p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=8)
            out = (p.stdout or b"").decode("utf-8", errors="ignore")
            err = (p.stderr or b"").decode("utf-8", errors="ignore")
            return p.returncode, out, err
        except Exception as e:
            return -1, "", str(e)

    rc, out, err = run(["adb", "shell", "cat", f"/proc/{pid}/maps"])
    if _looks_like_maps(out):
        return jsonify({"ok": True, "pid": pid, "maps": out})

    rc2, out2, err2 = run(["adb", "shell", "su", "-c", f"cat /proc/{pid}/maps"])
    if _looks_like_maps(out2):
        return jsonify({"ok": True, "pid": pid, "maps": out2})

    detail = (err2 or err or out2 or out or "read maps failed").strip()
    return jsonify({"ok": False, "pid": pid, "error": detail[:512]}), 500


@app.route("/api/search")
def api_search():
    q = request.args.get("q", None)
    pid = request.args.get("pid", None, type=int)
    tid = request.args.get("tid", None, type=int)
    comm = request.args.get("comm", None)
    nr_raw = request.args.get("nr", None)
    nr = None
    name = None
    if nr_raw is not None:
        try:
            nr = int(nr_raw)
        except Exception:
            name = str(nr_raw)
    antidebug = request.args.get("antidebug", "0") == "1"
    has_retval = request.args.get("has_retval", "0") == "1"
    offset = request.args.get("offset", 0, type=int)
    limit = request.args.get("limit", 100, type=int)

    result = store.search(
        query=q, pid=pid, tid=tid, comm=comm, nr=nr, name=name,
        antidebug_only=antidebug, has_retval=has_retval,
        offset=offset, limit=limit,
    )
    return jsonify(result)


@app.route("/api/thread_analyze")
def api_thread_analyze():
    pid = request.args.get("pid", None, type=int)
    if pid is None:
        return jsonify({"ok": False, "error": "pid_required"}), 400

    with store.lock:
        indices = store.by_pid.get(pid, [])
        tid_count = defaultdict(int)
        edges = []
        for i in indices:
            ev = store.events[i]
            tid = ev.get("tid", pid)
            tid_count[tid] += 1
            nr = ev.get("nr", -1)
            name = (ev.get("name") or "").lower()
            if nr in (220, 435) or "clone" in name:
                rv = ev.get("retval", None)
                if isinstance(rv, int) and rv > 0:
                    edges.append({"parent": tid, "child": rv, "idx": i})

    threads = [{"tid": t, "count": c} for t, c in sorted(tid_count.items(), key=lambda x: -x[1])][:200]
    children = defaultdict(list)
    has_parent = set()
    parents = set()
    for e in edges:
        p = e["parent"]
        c = e["child"]
        children[p].append(c)
        has_parent.add(c)
        parents.add(p)
    for p in children:
        children[p] = sorted(list(dict.fromkeys(children[p])))
    roots = sorted([p for p in parents if p not in has_parent])
    seen = set()
    lines = []

    def dfs(n, indent):
        if n in seen:
            return
        seen.add(n)
        lines.append(f"{indent}{n}")
        for c in children.get(n, []):
            dfs(c, indent + "  ")

    if roots:
        for r in roots:
            dfs(r, "")
    else:
        ks = sorted(children.keys())
        if ks:
            dfs(ks[0], "")

    return jsonify({
        "ok": True,
        "pid": pid,
        "threads": threads,
        "edge_count": len(edges),
        "tree": "\n".join(lines),
    })


@app.route("/api/event/<int:idx>")
def api_event_detail(idx):
    ev = store.get_event(idx)
    if ev is None:
        return jsonify({"error": "not found"}), 404
    return jsonify(ev)


@app.route("/api/pids")
def api_pids():
    return jsonify(store.get_pid_summary())


@app.route("/api/pid/<int:pid>/events")
def api_pid_events(pid):
    offset = request.args.get("offset", 0, type=int)
    limit = request.args.get("limit", 200, type=int)
    return jsonify(store.get_pid_events(pid, offset, limit))


@app.route("/api/pid/<int:pid>/timeline")
def api_pid_timeline(pid):
    return jsonify(store.get_pid_timeline(pid))


@app.route("/api/export/jsonl")
def api_export_jsonl():
    pid = request.args.get("pid", None, type=int)
    data = store.export_jsonl(pid)
    fname = f"svc_events_pid{pid}.jsonl" if pid else "svc_events_all.jsonl"
    tmp = os.path.join("/tmp", fname)
    with open(tmp, "w") as f:
        f.write(data)
    return send_file(tmp, as_attachment=True, download_name=fname)


@app.route("/api/export/csv")
def api_export_csv():
    pid = request.args.get("pid", None, type=int)
    data = store.export_csv(pid)
    fname = f"svc_events_pid{pid}.csv" if pid else "svc_events_all.csv"
    tmp = os.path.join("/tmp", fname)
    with open(tmp, "w") as f:
        f.write(data)
    return send_file(tmp, as_attachment=True, download_name=fname)


@app.route("/api/symbol/upload", methods=["POST"])
def api_symbol_upload():
    if "file" not in request.files:
        return jsonify({"ok": False, "error": "no_file"}), 400
    f = request.files["file"]
    name = (f.filename or "").strip()
    if not name:
        return jsonify({"ok": False, "error": "bad_filename"}), 400
    base = os.path.basename(name)
    data = f.read()
    h = hashlib.sha256(data).hexdigest()[:8]
    save_name = f"{base}_{h}.so"
    dst = os.path.join(SYMBOL_DIR, save_name)
    with open(dst, "wb") as fw:
        fw.write(data)
    map_path = os.path.join(SYMBOL_DIR, f"{base}.json")
    mapping = {"entries": []}
    if os.path.exists(map_path):
        try:
            with open(map_path) as fmap:
                mapping = json.load(fmap)
        except: pass
    mapping["entries"] = [e for e in mapping["entries"] if e.get("orig_path") != name and e.get("hash") != h]
    mapping["entries"].append({"hash": h, "orig_path": name, "file": save_name})
    with open(map_path, "w") as fmap:
        json.dump(mapping, fmap)
    return jsonify({"ok": True, "file": base})


@app.route("/api/symbol/list")
def api_symbol_list():
    try:
        items = sorted([x for x in os.listdir(SYMBOL_DIR) if x and not x.startswith(".")])
        return jsonify({"ok": True, "files": items})
    except Exception as e:
        return jsonify({"ok": False, "error": str(e)}), 500


@app.route("/api/load", methods=["POST"])
def api_load_file():
    """Load a JSONL file for offline analysis."""
    if "file" not in request.files:
        return jsonify({"error": "no file"}), 400
    f = request.files["file"]
    tmp = os.path.join("/tmp", "upload_events.jsonl")
    f.save(tmp)
    count = bridge_client.load_jsonl_file(tmp)
    return jsonify({"loaded": count, "total": store.stats["total"]})


@app.route("/api/bridge/status")
def api_bridge_status():
    b = bridge_client.get()
    return jsonify({
        "connected": b.connected if b else False,
        "host": b.host if b else None,
        "port": b.port if b else None,
    })
