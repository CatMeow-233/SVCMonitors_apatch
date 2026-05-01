import shutil
import subprocess


def resolve_symbol_from_file(path, offset_hex):
    tool = shutil.which("llvm-addr2line") or shutil.which("addr2line")
    if not tool:
        return None
    try:
        p = subprocess.run(
            [tool, "-f", "-C", "-e", path, offset_hex],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=6,
        )
        out = (p.stdout or b"").decode("utf-8", errors="ignore").splitlines()
        if len(out) < 2:
            return None
        fn = (out[0] or "").strip()
        fl = (out[1] or "").strip()
        if not fn and not fl:
            return None
        return {"function": fn, "fileline": fl}
    except Exception:
        return None
