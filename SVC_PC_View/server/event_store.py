import json
import threading
from collections import defaultdict

from query import parse_query


class EventStore:
    """Thread-safe event storage with indexing for fast queries."""

    def __init__(self):
        self.lock = threading.Lock()
        self.events = []
        self.by_pid = defaultdict(list)
        self.by_tid = defaultdict(list)
        self.by_nr = defaultdict(list)
        self.by_name = defaultdict(list)
        self.by_comm = defaultdict(list)
        self.stats = {
            "total": 0,
            "by_syscall": defaultdict(int),
            "by_pid": defaultdict(int),
            "antidebug_count": 0,
            "start_time": None,
            "last_time": None,
        }

    def add(self, event):
        with self.lock:
            idx = len(self.events)
            self.events.append(event)

            pid = event.get("pid", 0)
            tid = event.get("tid", pid)
            nr = event.get("nr", -1)
            comm = event.get("comm", "")
            name = event.get("name", f"syscall_{nr}")

            self.by_pid[pid].append(idx)
            self.by_tid[tid].append(idx)
            self.by_nr[nr].append(idx)
            if name:
                self.by_name[name].append(idx)
            if comm:
                self.by_comm[comm].append(idx)

            self.stats["total"] = idx + 1
            self.stats["by_syscall"][name] += 1
            self.stats["by_pid"][pid] += 1
            if event.get("antidebug"):
                self.stats["antidebug_count"] += 1

            ts = event.get("timestamp_ns", 0)
            if self.stats["start_time"] is None:
                self.stats["start_time"] = ts
            self.stats["last_time"] = ts

            return idx

    def get_event(self, idx):
        with self.lock:
            if 0 <= idx < len(self.events):
                return self.events[idx]
            return None

    def search(self, query=None, pid=None, comm=None, nr=None,
               name=None,
               tid=None,
               antidebug_only=False, has_retval=False,
               offset=0, limit=100):
        with self.lock:
            if tid is not None:
                candidates = self.by_tid.get(tid, [])
            elif pid is not None:
                candidates = self.by_pid.get(pid, [])
            elif nr is not None:
                candidates = self.by_nr.get(nr, [])
            elif name is not None:
                candidates = self.by_name.get(name, [])
            elif comm is not None:
                candidates = self.by_comm.get(comm, [])
            else:
                candidates = range(len(self.events))

            predicate, _ = parse_query(query or "")
            results = []
            tid_count = defaultdict(int)
            for idx in candidates:
                ev = self.events[idx]

                if antidebug_only and not ev.get("antidebug"):
                    continue
                if has_retval and not ev.get("has_retval"):
                    continue
                if not predicate(ev):
                    continue

                t = ev.get("tid", ev.get("pid", 0))
                tid_count[t] += 1
                results.append(idx)

            total = len(results)
            page = results[offset:offset + limit]
            return {
                "total": total,
                "offset": offset,
                "limit": limit,
                "events": [self.events[i] for i in page],
                "indices": page,
                "tid_stats": [
                    {"tid": t, "count": c}
                    for t, c in sorted(tid_count.items(), key=lambda x: -x[1])[:64]
                ],
            }

    def get_pid_summary(self):
        with self.lock:
            summaries = []
            for pid, indices in self.by_pid.items():
                if not indices:
                    continue
                first = self.events[indices[0]]
                last = self.events[indices[-1]]
                syscalls = defaultdict(int)
                antidebug = 0
                for i in indices:
                    ev = self.events[i]
                    syscalls[ev.get("name", f"nr_{ev.get('nr')}")] += 1
                    if ev.get("antidebug"):
                        antidebug += 1

                summaries.append({
                    "pid": pid,
                    "comm": first.get("comm", ""),
                    "uid": first.get("uid", 0),
                    "tid_count": len(set(self.events[i].get("tid", pid) for i in indices)),
                    "event_count": len(indices),
                    "antidebug_count": antidebug,
                    "first_ts": first.get("timestamp_ns", 0),
                    "last_ts": last.get("timestamp_ns", 0),
                    "top_syscalls": dict(sorted(syscalls.items(), key=lambda x: -x[1])[:10]),
                })
            return sorted(summaries, key=lambda x: -x["event_count"])

    def get_pid_events(self, pid, offset=0, limit=200):
        with self.lock:
            indices = self.by_pid.get(pid, [])
            total = len(indices)
            page = indices[offset:offset + limit]
            return {
                "pid": pid,
                "total": total,
                "offset": offset,
                "limit": limit,
                "events": [self.events[i] for i in page],
            }

    def get_pid_timeline(self, pid):
        with self.lock:
            indices = self.by_pid.get(pid, [])
            timeline = []
            for i in indices:
                ev = self.events[i]
                timeline.append({
                    "ts": ev.get("timestamp_ns", 0),
                    "name": ev.get("name", ""),
                    "nr": ev.get("nr", 0),
                    "duration": ev.get("duration_ns", 0),
                    "retval": ev.get("retval", None),
                    "antidebug": ev.get("antidebug", False),
                    "tid": ev.get("tid", 0),
                    "idx": i,
                })
            return timeline

    def get_global_stats(self):
        with self.lock:
            return {
                "total_events": self.stats["total"],
                "unique_pids": len(self.by_pid),
                "unique_syscalls": len(self.by_nr),
                "antidebug_count": self.stats["antidebug_count"],
                "top_syscalls": dict(sorted(
                    self.stats["by_syscall"].items(),
                    key=lambda x: -x[1]
                )[:20]),
                "top_pids": dict(sorted(
                    self.stats["by_pid"].items(),
                    key=lambda x: -x[1]
                )[:20]),
                "start_time": self.stats["start_time"],
                "last_time": self.stats["last_time"],
            }

    def export_jsonl(self, pid=None):
        with self.lock:
            if pid is not None:
                indices = self.by_pid.get(pid, [])
                evts = [self.events[i] for i in indices]
            else:
                evts = self.events
            return "\n".join(json.dumps(e, ensure_ascii=False) for e in evts)

    def export_csv(self, pid=None):
        with self.lock:
            if pid is not None:
                indices = self.by_pid.get(pid, [])
                evts = [self.events[i] for i in indices]
            else:
                evts = self.events

            if not evts:
                return "no events"

            keys = []
            seen = set()
            for e in evts[:100]:
                for k in e.keys():
                    if k not in seen:
                        keys.append(k)
                        seen.add(k)

            lines = [",".join(keys)]
            for e in evts:
                row = []
                for k in keys:
                    v = e.get(k, "")
                    s = str(v).replace('"', '""')
                    if "," in s or '"' in s or "\n" in s:
                        s = f'"{s}"'
                    row.append(s)
                lines.append(",".join(row))
            return "\n".join(lines)

    def clear(self):
        with self.lock:
            self.events = []
            self.by_pid = defaultdict(list)
            self.by_tid = defaultdict(list)
            self.by_nr = defaultdict(list)
            self.by_name = defaultdict(list)
            self.by_comm = defaultdict(list)
            self.stats = {
                "total": 0,
                "by_syscall": defaultdict(int),
                "by_pid": defaultdict(int),
                "antidebug_count": 0,
                "start_time": None,
                "last_time": None,
            }

    def strings_summary(self, query=None, min_len=5, max_items=2000, max_scan=20000):
        def extract_runs(s):
            out = []
            run = []
            for ch in s:
                o = ord(ch)
                if 0x20 <= o < 0x7f:
                    run.append(ch)
                else:
                    if len(run) >= min_len:
                        t = "".join(run).strip()
                        if len(t) >= min_len:
                            out.append(t)
                    run = []
            if len(run) >= min_len:
                t = "".join(run).strip()
                if len(t) >= min_len:
                    out.append(t)
            return out

        q = (query or "").lower().strip()
        counts = defaultdict(int)
        sample = {}

        with self.lock:
            n = len(self.events)
            if max_scan is None or max_scan <= 0 or max_scan > n:
                start = 0
            else:
                start = n - max_scan

            for idx in range(start, n):
                ev = self.events[idx]
                texts = []
                for k in ("args", "desc", "fp_chain", "vma_info", "path"):
                    v = ev.get(k)
                    if isinstance(v, str) and v:
                        texts.append(v)

                for t in texts:
                    if q and q not in t.lower():
                        continue
                    runs = extract_runs(t)
                    for s in runs:
                        if q and q not in s.lower():
                            continue
                        counts[s] += 1
                        if s not in sample:
                            sample[s] = idx

        items = [{"s": s, "count": c, "idx": sample.get(s)} for s, c in counts.items()]
        items.sort(key=lambda x: (-x["count"], x["s"]))
        if max_items and max_items > 0:
            items = items[:max_items]
        return {"ok": True, "total_unique": len(counts), "items": items}


store = EventStore()
