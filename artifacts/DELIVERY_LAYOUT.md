# 私用 fork 交付布局

## 当前可用入口
- Android APK: `android/app/build/outputs/apk/debug/app-debug.apk`
- 导出文件目录: `artifacts/exports/`
- 离线符号化脚本: `tools/symbolize/symbolize_export.py`
- 过程记录: `conclusion.md`, `subtasks/subtask.md`

## 导出说明
App 内导出会写到设备：
- `/sdcard/Android/data/com.svcmonitor.app/files/SVCMonitor/`

拉回本地：
- `adb pull /sdcard/Android/data/com.svcmonitor.app/files/SVCMonitor .`

当前仓库内整理后的落点：
- `artifacts/exports/*.json`
- `artifacts/exports/*.csv`

## 离线符号化方案 B
脚本：
- `tools/symbolize/symbolize_export.py`

用法：
- `python tools/symbolize/symbolize_export.py <export.json> <symbols_dir>`

示例：
- `python tools/symbolize/symbolize_export.py artifacts/exports/svc_events_xxx.json D:/Reverse/SVCMonitors-main/symbols`

输出：
- 同目录生成 `*.symbolized.json`

## 说明
- 这是私用 fork 布局，不追求上游兼容。
- 代码结构未做大规模清理；这里只整理产物、脚本和可交付入口。
