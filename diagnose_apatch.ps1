param(
    [string]$SuperKey = "CHANGE_ME",
    [string]$Module = "svc_monitor"
)

$ErrorActionPreference = "Continue"
$kpatches = @(
    "/data/adb/ap/bin/kpatch",
    "/data/adb/ap/bin/apd",
    "/data/adb/ap/bin/supercmd",
    "/data/local/tmp/kpatch",
    "/data/adb/kpatch",
    "/data/adb/kp/kpatch",
    "/data/adb/ksu/bin/kpatch",
    "/data/adb/ksud",
    "kpatch"
)
$commands = @("kpm", "module")

Write-Host "== APatch/KPM command probe =="
adb shell su -c "id; ls -l /data/adb/ap/bin 2>/dev/null; ls -l /data/adb/kpatch /data/adb/ksud 2>/dev/null"

foreach ($bin in $kpatches) {
    foreach ($cmd in $commands) {
        Write-Host "`n--- $bin $cmd ctl0 $Module status"
        adb shell su -c "$bin '$SuperKey' $cmd ctl0 $Module status"
    }
}
