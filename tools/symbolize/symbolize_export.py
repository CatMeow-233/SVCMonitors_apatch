import json
import subprocess
import sys
from pathlib import Path

NDK_ROOT = Path(r"F:\Android\SDK\ndk")
PREFERRED_VERSIONS = ["30.0.14904198", "28.2.13676358"]


def pick_ndk_root() -> Path:
    for version in PREFERRED_VERSIONS:
        candidate = NDK_ROOT / version
        if candidate.exists():
            return candidate
    versions = sorted([p for p in NDK_ROOT.iterdir() if p.is_dir()], reverse=True)
    if versions:
        return versions[0]
    raise SystemExit(f"No NDK versions found under {NDK_ROOT}")


def find_symbolizer(ndk_root: Path) -> Path:
    tool = ndk_root / "toolchains" / "llvm" / "prebuilt" / "windows-x86_64" / "bin" / "llvm-addr2line.exe"
    if not tool.exists():
        raise SystemExit(f"llvm-addr2line.exe not found: {tool}")
    return tool


def symbolize(tool: Path, so_path: Path, offset: int) -> str:
    if not so_path.exists():
        return f"MISSING_SO:{so_path}"
    try:
        result = subprocess.run(
            [str(tool), "-Cfpie", str(so_path), hex(offset)],
            capture_output=True,
            text=True,
            check=False,
        )
    except Exception as exc:
        return f"ERROR:{exc}"
    out = (result.stdout or result.stderr).strip()
    return out or "??"


def main() -> int:
    if len(sys.argv) < 3:
        print("Usage: python symbolize_export.py <export.json> <symbols_dir>")
        return 1

    export_path = Path(sys.argv[1])
    symbols_dir = Path(sys.argv[2])
    ndk_root = pick_ndk_root()
    tool = find_symbolizer(ndk_root)

    data = json.loads(export_path.read_text(encoding="utf-8"))
    for item in data:
        for prefix in ("pc", "caller", "clone_fn"):
            module = item.get(f"{prefix}_module") or ""
            offset = int(item.get(f"{prefix}_offset") or 0)
            if not module or offset == 0 or module.startswith("["):
                continue
            so_path = symbols_dir / module
            item[f"{prefix}_symbolized"] = symbolize(tool, so_path, offset)

        bt_modules = item.get("bt_modules") or []
        bt_offsets = item.get("bt_offsets") or []
        bt_symbolized = []
        for module, offset in zip(bt_modules, bt_offsets):
            if not module or str(module).startswith("[") or int(offset or 0) == 0:
                bt_symbolized.append("")
                continue
            so_path = symbols_dir / module
            bt_symbolized.append(symbolize(tool, so_path, int(offset)))
        item["bt_symbolized"] = bt_symbolized

    out_path = export_path.with_name(export_path.stem + ".symbolized.json")
    out_path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"NDK: {ndk_root}")
    print(f"llvm-addr2line: {tool}")
    print(f"Wrote: {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
