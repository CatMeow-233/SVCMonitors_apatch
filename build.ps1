param(
    [string]$KP_DIR = "",
    [string]$ANDROID_SDK = "",
    [string]$JAVA_HOME = "",
    [string]$GradleVersion = "8.1.1",
    [string]$NdkVersion = "27.0.12077973",
    [string]$BuildToolsVersion = "34.0.0",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$ToolsDir = Join-Path $Root ".build_tools"

function Info($msg) { Write-Host "[INFO] $msg" -ForegroundColor Yellow }
function Ok($msg) { Write-Host "[OK] $msg" -ForegroundColor Green }
function Fail($msg) { throw $msg }
function ToPropPath($path) { return ($path -replace '\\', '/') }
function AddPath($path) { if ($path -and (Test-Path $path) -and ($env:Path -notlike "*$path*")) { $env:Path = "$path;$env:Path" } }
function FirstExisting($items) { foreach ($item in $items) { if ($item -and (Test-Path $item)) { return $item } }; return "" }
function RunNative($exe, $argList) {
    & $exe @argList
    if ($LASTEXITCODE -ne 0) { Fail "Command failed ($LASTEXITCODE): $exe $($argList -join ' ')" }
}

function JavaVersionLine($java) {
    $old = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try { return (& $java -version 2>&1 | Select-Object -First 1 | Out-String).Trim() }
    finally { $ErrorActionPreference = $old }
}

function DownloadFile($url, $out) {
    if (Test-Path $out) { return }
    Info "Download $url"
    try { Invoke-WebRequest -Uri $url -OutFile $out -UseBasicParsing }
    catch {
        if (Get-Command curl.exe -ErrorAction SilentlyContinue) { & curl.exe -L --retry 3 -o $out $url }
        else { throw }
    }
}

function FindJdk17() {
    $candidates = @()
    if ($script:JAVA_HOME) { $candidates += $script:JAVA_HOME }
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    $roots = @("C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium", "D:\")
    foreach ($rootPath in $roots) {
        if (Test-Path $rootPath) {
            $candidates += Get-ChildItem -Directory $rootPath -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match '(^jdk-?17|17\.)' } |
                Select-Object -ExpandProperty FullName
        }
    }
    foreach ($candidate in $candidates | Select-Object -Unique) {
        $java = Join-Path $candidate "bin\java.exe"
        if (Test-Path $java) {
            $versionText = JavaVersionLine $java
            if ($versionText -match '"17\.') { return $candidate }
        }
    }
    return ""
}

function EnsureJdk17() {
    $jdk = FindJdk17
    if ($jdk) { return $jdk }
    $jdkDir = Join-Path $ToolsDir "jdk-17"
    $java = Join-Path $jdkDir "bin\java.exe"
    if (-not (Test-Path $java)) {
        $zip = Join-Path $ToolsDir "temurin17.zip"
        $url = "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse"
        DownloadFile $url $zip
        $extract = Join-Path $ToolsDir "jdk17_extract"
        if (Test-Path $extract) { Remove-Item -Recurse -Force $extract }
        New-Item -ItemType Directory -Force -Path $extract | Out-Null
        Expand-Archive -Force -Path $zip -DestinationPath $extract
        $home = Get-ChildItem -Recurse -File $extract -Filter java.exe |
            Where-Object { $_.FullName -like '*\bin\java.exe' } |
            Select-Object -First 1
        if (-not $home) { Fail "Failed to extract JDK 17" }
        $src = Split-Path -Parent (Split-Path -Parent $home.FullName)
        if (Test-Path $jdkDir) { Remove-Item -Recurse -Force $jdkDir }
        Move-Item -Path $src -Destination $jdkDir
        Remove-Item -Recurse -Force $extract
    }
    return $jdkDir
}

function FindAndroidSdk() {
    $candidates = @()
    if ($script:ANDROID_SDK) { $candidates += $script:ANDROID_SDK }
    if ($env:ANDROID_HOME) { $candidates += $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $candidates += $env:ANDROID_SDK_ROOT }
    if ($env:LOCALAPPDATA) { $candidates += Join-Path $env:LOCALAPPDATA "Android\Sdk" }
    $candidates += @("F:\Android\SDK", "C:\Android\Sdk", "D:\Android\Sdk", (Join-Path $ToolsDir "android-sdk"))
    foreach ($candidate in $candidates | Select-Object -Unique) {
        if ($candidate -and (Test-Path $candidate)) {
            if ((Test-Path (Join-Path $candidate "cmdline-tools")) -or (Test-Path (Join-Path $candidate "ndk")) -or (Test-Path (Join-Path $candidate "platforms"))) {
                return $candidate
            }
        }
    }
    foreach ($candidate in $candidates | Select-Object -Unique) {
        if ($candidate -and (Test-Path $candidate)) { return $candidate }
    }
    return Join-Path $ToolsDir "android-sdk"
}

function FindSdkManager($sdk) {
    return FirstExisting @(
        (Join-Path $sdk "cmdline-tools\latest\bin\sdkmanager.bat"),
        (Join-Path $sdk "tools\bin\sdkmanager.bat")
    )
}

function EnsureCmdlineTools($sdk) {
    $sdkManager = FindSdkManager $sdk
    if ($sdkManager) { return $sdkManager }
    New-Item -ItemType Directory -Force -Path $sdk | Out-Null
    $zip = Join-Path $ToolsDir "commandlinetools-win.zip"
    $url = "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"
    DownloadFile $url $zip
    $tmp = Join-Path $ToolsDir "cmdline-tools-extract"
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    New-Item -ItemType Directory -Force -Path $tmp | Out-Null
    Expand-Archive -Force -Path $zip -DestinationPath $tmp
    $source = Join-Path $tmp "cmdline-tools"
    if (-not (Test-Path $source)) { Fail "Invalid Android cmdline-tools zip" }
    $latest = Join-Path $sdk "cmdline-tools\latest"
    if (Test-Path $latest) { Remove-Item -Recurse -Force $latest }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $latest) | Out-Null
    Move-Item -Path $source -Destination $latest
    Remove-Item -Recurse -Force $tmp
    return FindSdkManager $sdk
}

function EnsureAndroidPackages($sdkManager) {
    AddPath (Join-Path $env:JAVA_HOME "bin")
    $packages = @()
    if (-not (Test-Path (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"))) { $packages += "platform-tools" }
    if (-not (Test-Path (Join-Path $env:ANDROID_HOME "platforms\android-34"))) { $packages += "platforms;android-34" }
    if (-not (Test-Path (Join-Path $env:ANDROID_HOME "build-tools\$BuildToolsVersion"))) { $packages += "build-tools;$BuildToolsVersion" }
    if (-not (Get-ChildItem -Directory (Join-Path $env:ANDROID_HOME "ndk") -ErrorAction SilentlyContinue | Select-Object -First 1)) { $packages += "ndk;$NdkVersion" }
    if ($packages.Count -eq 0) { Ok "Android SDK/NDK components already exist"; return }
    $licenseText = ("y`n" * 120)
    $licenseText | & $sdkManager --sdk_root=$env:ANDROID_HOME --licenses | Out-Host
    RunNative $sdkManager (@("--sdk_root=$env:ANDROID_HOME") + $packages)
}

function EnsureGradle() {
    $cmd = Get-Command gradle.bat -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $gradleDir = Join-Path $ToolsDir "gradle-$GradleVersion"
    $gradleBin = Join-Path $gradleDir "bin\gradle.bat"
    if (-not (Test-Path $gradleBin)) {
        $zip = Join-Path $ToolsDir "gradle-$GradleVersion-bin.zip"
        $url = "https://services.gradle.org/distributions/gradle-$GradleVersion-bin.zip"
        DownloadFile $url $zip
        if (Test-Path $gradleDir) { Remove-Item -Recurse -Force $gradleDir }
        Expand-Archive -Force -Path $zip -DestinationPath $ToolsDir
    }
    return $gradleBin
}

function InvokeGradleBuild($gradleBin, [switch]$Refresh, [switch]$Offline) {
    $args = @("-p", ".", ":app:assembleDebug", "--no-daemon", "-Dkotlin.daemon.enabled=false")
    if ($Refresh) { $args += "--refresh-dependencies" }
    if ($Offline) { $args += "--offline" }
    & $gradleBin @args 2>&1 | ForEach-Object { Write-Host $_ }
    return [int]$LASTEXITCODE
}

New-Item -ItemType Directory -Force -Path $ToolsDir | Out-Null

if (-not $KP_DIR) { $KP_DIR = Join-Path $Root "KernelPatch" }
if (-not (Test-Path $KP_DIR)) { Fail "KernelPatch not found: $KP_DIR" }

$JAVA_HOME = EnsureJdk17
$env:JAVA_HOME = $JAVA_HOME
AddPath (Join-Path $JAVA_HOME "bin")
Ok "JDK 17 => $JAVA_HOME"

$ANDROID_SDK = FindAndroidSdk
$env:ANDROID_HOME = $ANDROID_SDK
$env:ANDROID_SDK_ROOT = $ANDROID_SDK
$sdkManager = EnsureCmdlineTools $ANDROID_SDK
Ok "Android SDK => $ANDROID_SDK"

Info "Check Android SDK/NDK components"
EnsureAndroidPackages $sdkManager
AddPath (Join-Path $ANDROID_SDK "platform-tools")

$NdkDir = Join-Path $ANDROID_SDK "ndk\$NdkVersion"
if (-not (Test-Path $NdkDir)) {
    $latestNdk = Get-ChildItem -Directory (Join-Path $ANDROID_SDK "ndk") -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
    if ($latestNdk) { $NdkDir = $latestNdk.FullName } else { Fail "NDK not found" }
}
$Clang = FirstExisting @(
    (Join-Path $NdkDir "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android21-clang.cmd"),
    (Join-Path $NdkDir "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android21-clang.exe")
)
if (-not $Clang) { Fail "NDK clang not found under $NdkDir" }

Info "Write android/local.properties"
$LocalProps = Join-Path $Root "android\local.properties"
Set-Content -Path $LocalProps -Encoding ASCII -Value "sdk.dir=$(ToPropPath $ANDROID_SDK)"

if ($SkipBuild) { Ok "Auto configuration completed"; exit 0 }

Info "Build KPM"
$KpmDir = Join-Path $Root "kpm"
$Obj = Join-Path $KpmDir "svc_monitor.o"
$KpmOut = Join-Path $KpmDir "svc_monitor.kpm"
Remove-Item -Force -ErrorAction SilentlyContinue $Obj, $KpmOut
$KernelDir = Join-Path $KP_DIR "kernel"
$Includes = @(
    "-I$(Join-Path $KernelDir 'include')",
    "-I$(Join-Path $KernelDir 'patch\include')",
    "-I$(Join-Path $KernelDir 'linux\include')",
    "-I$(Join-Path $KernelDir 'linux\include\uapi')",
    "-I$(Join-Path $KernelDir 'linux\arch\arm64\include')",
    "-I$(Join-Path $KernelDir 'linux\tools\arch\arm64\include')",
    "-I$(Join-Path $KernelDir 'linux\arch\arm64\include\uapi')"
)
$CFlags = @("-Wall", "-O2", "-fno-pic", "-fno-stack-protector", "-nostdlib", "-nostdinc", "-ffreestanding", "-fno-builtin", "-fno-builtin-memset", "-fno-builtin-memcpy", "-fno-builtin-memmove", "-fno-builtin-memcmp", "-mgeneral-regs-only") + $Includes
RunNative $Clang ($CFlags + @("-c", (Join-Path $KpmDir "src\svc_monitor.c"), "-o", $Obj))
RunNative $Clang @("-nostdlib", "-r", $Obj, "-o", $KpmOut)
Remove-Item -Force -ErrorAction SilentlyContinue $Obj
if (-not (Test-Path $KpmOut)) { Fail "KPM build failed: $KpmOut" }
Ok "KPM => $KpmOut"

$GradleBin = EnsureGradle
Info "Build APK"
Push-Location (Join-Path $Root "android")
try {
    $gradleCode = InvokeGradleBuild $GradleBin
    if ($gradleCode -ne 0) {
        $gradleCode = InvokeGradleBuild $GradleBin -Offline
    }
    if ($gradleCode -ne 0) {
        $badCaches = @(
            (Join-Path $env:USERPROFILE ".gradle\caches\modules-2\files-2.1\com.android.tools.analytics-library"),
            (Join-Path $env:USERPROFILE ".gradle\caches\modules-2\files-2.1\com.android.tools.build\builder-model")
        )
        foreach ($badCache in $badCaches) { if (Test-Path $badCache) { Remove-Item -Recurse -Force $badCache } }
        $gradleCode = InvokeGradleBuild $GradleBin -Refresh
        if ($gradleCode -ne 0) { Fail "Gradle build failed: $gradleCode" }
    }
}
finally { Pop-Location }
$ApkOut = Join-Path $Root "android\app\build\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path $ApkOut)) { Fail "APK build failed: $ApkOut" }
Ok "APK => $ApkOut"

Write-Host ""
Ok "Build completed"
Write-Host "KPM: $KpmOut"
Write-Host "APK: $ApkOut"
Write-Host "Load: adb push `"$KpmOut`" /data/local/tmp/svc_monitor.kpm"
Write-Host "Load: adb shell su -c '/data/adb/ap/bin/kpatch CHANGE_ME kpm load /data/local/tmp/svc_monitor.kpm'"
Write-Host "Install: adb install -r `"$ApkOut`""
