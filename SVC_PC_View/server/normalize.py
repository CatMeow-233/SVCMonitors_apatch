import time


def normalize_event(ev):
    if not isinstance(ev, dict):
        return None

    out = dict(ev)
    now_ns = time.time_ns()

    if "tgid" in out and "pid" in out:
        if "tid" not in out:
            out["tid"] = out.get("pid", 0)
        out["pid"] = out.get("tgid", out.get("pid", 0))

    if "timestamp_ns" not in out:
        out["timestamp_ns"] = now_ns

    if "ret" in out and "retval" not in out:
        out["retval"] = out.get("ret")

    if "name" in out and isinstance(out.get("name"), str):
        nm = out.get("name") or ""
        if nm.startswith("sys_"):
            out["name"] = nm[4:]

    if "tid" not in out:
        out["tid"] = out.get("pid", 0)

    if "args" not in out:
        if "desc" in out:
            out["args"] = out.get("desc", "")

    if "has_retval" not in out:
        out["has_retval"] = "retval" in out and out.get("retval") is not None

    bt = out.get("bt")
    if bt is not None:
        if isinstance(bt, list):
            # Filter trailing zero entries (kernel pads bt[MAX_BT] with zeros)
            trimmed = []
            for x in reversed(bt):
                if trimmed or (isinstance(x, (int, float)) and int(x) != 0):
                    trimmed.append(x)
            trimmed.reverse()
            out["backtrace"] = trimmed
            out["bt_depth"] = out.get("bt_depth", len(trimmed))
        else:
            out["bt_depth"] = out.get("bt_depth", 0)

    if "bt_hex" not in out:
        bt_list = out.get("backtrace", [])
        if bt_list:
            out["bt_hex"] = " ".join(
                ("0x%x" % int(x)) if isinstance(x, (int, float)) else str(x)
                for x in bt_list
            )

    if "antidebug" not in out:
        s = (out.get("args") or "") + "\n" + (out.get("desc") or "")
        s = s.lower()
        name = (out.get("name") or "").lower()
        nr = out.get("nr", -1)
        out["antidebug"] = (
            nr in (117, 129, 134)
            or "ptrace" in name
            or "/proc/self/maps" in s
            or "/proc/self/mem" in s
            or "frida" in s
            or "xposed" in s
        )

    if "duration_ns" not in out:
        out["duration_ns"] = 0

    fp_chain = out.get("fp_chain")
    if fp_chain and isinstance(fp_chain, str):
        out["fp_chain"] = fp_chain
        args = out.get("args") or ""
        if fp_chain not in args:
            out["args"] = (args + "\n" + fp_chain).strip()

    return out
