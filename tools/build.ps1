# Manual Android build on Windows PowerShell, same steps as build.sh:
# cmake(native) -> aapt2 -> javac -> d8 -> package -> zipalign -> apksigner.
# Usage:  pwsh -File tools\build.ps1            (defaults: 1.3.4, out = build\win)
#         pwsh -File tools\build.ps1 -Version 1.3.5 -Out build\win-135
param(
  [string]$Version = "1.3.4",
  [string]$Out = "build\win",
  [string[]]$Abis = @("arm64-v8a")
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$JavaHome = if (-not [string]::IsNullOrEmpty($env:JAVA_HOME)) { $env:JAVA_HOME } else { Join-Path $Root "toolchain\jdk" }
$Java = Join-Path $JavaHome "bin"
$Sdk  = if (-not [string]::IsNullOrEmpty($env:ANDROID_SDK_ROOT)) { $env:ANDROID_SDK_ROOT } elseif (-not [string]::IsNullOrEmpty($env:ANDROID_HOME)) { $env:ANDROID_HOME } else { Join-Path $Root "toolchain\sdk" }
$Bt   = Join-Path $Sdk "build-tools\34.0.0"
$Ndk  = Join-Path $Sdk "ndk\27.0.12077973"
$CmakeBin = Join-Path $Sdk "cmake\3.22.1\bin"
$Platform = Join-Path $Sdk "platforms\android-34\android.jar"
$App = Join-Path $Root "app"
$OutDir = Join-Path $Root $Out

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$Classes = Join-Path $OutDir "classes"
$Dex     = Join-Path $OutDir "dex"
New-Item -ItemType Directory -Force -Path $Classes, $Dex | Out-Null
Get-ChildItem -LiteralPath $Classes -Recurse -File | Remove-Item -Force
Get-ChildItem -LiteralPath $Dex -File | Remove-Item -Force

# ---- 1. native (jni/CMakeLists.txt -> libstill.so) ----
if (Test-Path (Join-Path $App "jni\CMakeLists.txt")) {
  Write-Host "[1/7] native"
  foreach ($abi in $Abis) {
    $bdir = Join-Path $OutDir "jni\$abi"
    New-Item -ItemType Directory -Force -Path $bdir | Out-Null
    $log = "$bdir.log"
    & "$CmakeBin\cmake.exe" -S (Join-Path $App "jni") -B $bdir `
      -G Ninja "-DCMAKE_MAKE_PROGRAM=$CmakeBin\ninja.exe" `
      "-DCMAKE_TOOLCHAIN_FILE=$Ndk\build\cmake\android.toolchain.cmake" `
      "-DANDROID_ABI=$abi" -DANDROID_PLATFORM=android-21 `
      -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release *> $log
    if ($LASTEXITCODE -ne 0) { Get-Content $log -Tail 15; throw "configure failed for $abi" }
    & "$CmakeBin\cmake.exe" --build $bdir *>> $log
    if ($LASTEXITCODE -ne 0) { Get-Content $log -Tail 20; throw "build failed for $abi" }
    Write-Host "  $abi built"
  }
} else {
  Write-Host "[1/7] native (skipped: no jni/CMakeLists.txt)"
}

# ---- 1b. cpython bridge (arm64 only) ----
$PyDir = Join-Path $App "py\arm64-v8a"
if (Test-Path (Join-Path $PyDir "libpython3.13.so")) {
  Write-Host "[1b/7] pybridge (cpython, arm64)"
  $Clang = Join-Path $Ndk "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android21-clang.cmd"
  $jniArm = Join-Path $OutDir "jni\arm64-v8a"
  New-Item -ItemType Directory -Force -Path $jniArm | Out-Null
  & $Clang -shared -fPIC -O2 -Wall -I (Join-Path $App "py\include") `
    -o (Join-Path $jniArm "libpybridge.so") `
    (Join-Path $App "jni\pybridge.c") `
    (Join-Path $PyDir "libpython3.13.so") -llog
  if ($LASTEXITCODE -ne 0) { throw "pybridge build failed" }
  Copy-Item -Path (Join-Path $PyDir "*.so") -Destination $jniArm -Force
  Write-Host "  $((Get-ChildItem $jniArm -Filter *.so).Count) libs staged"
}

# ---- 2/3. resources ----
Write-Host "[2/7] aapt2 compile"
$resZip = Join-Path $OutDir "resources.zip"
& "$Bt\aapt2.exe" compile --dir (Join-Path $App "res") -o $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[3/7] aapt2 link"
$unaligned = Join-Path $OutDir "unaligned.apk"
& "$Bt\aapt2.exe" link -o $unaligned -I $Platform `
  --manifest (Join-Path $App "AndroidManifest.xml") `
  -A (Join-Path $App "assets") `
  --min-sdk-version 21 --target-sdk-version 34 $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# ---- 4. javac ----
Write-Host "[4/7] javac"
$srcTxt = Join-Path $OutDir "sources.txt"
Get-ChildItem -Path (Join-Path $App "src") -Recurse -Filter *.java | ForEach-Object { $_.FullName } | Set-Content -Path $srcTxt -Encoding utf8
& "$Java\javac.exe" -encoding UTF-8 -source 11 -target 11 -nowarn -classpath $Platform -d $Classes "@$srcTxt"
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# ---- 5. d8 ----
Write-Host "[5/7] d8"
$clsTxt = Join-Path $OutDir "classes.txt"
Get-ChildItem -Path $Classes -Recurse -Filter *.class | ForEach-Object { $_.FullName } | Set-Content -Path $clsTxt -Encoding utf8
& "$Java\java.exe" -cp (Join-Path $Bt "lib\d8.jar") com.android.tools.r8.D8 `
  --release --min-api 21 --lib $Platform --output $Dex "@$clsTxt"
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# ---- 6. package ----
Write-Host "[6/7] package"
python (Join-Path $PSScriptRoot "pack_apk.py") $unaligned (Join-Path $Dex "classes.dex") $OutDir ($Abis -join " ")
if ($LASTEXITCODE -ne 0) { throw "package failed" }

# ---- 7. align + sign ----
Write-Host "[7/7] align + sign"
$aligned = Join-Path $OutDir "aligned.apk"
& "$Bt\zipalign.exe" -p -f 4 $unaligned $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$ks = Join-Path $Root "toolchain\still.keystore"
$ksPass = $env:STILL_KS_PASS
if ([string]::IsNullOrEmpty($ksPass)) {
  throw "Set environment variable STILL_KS_PASS to the keystore password before signing."
}
if (-not (Test-Path $ks)) {
  throw "Signing keystore not found at $ks. Restore the original Rotate release keystore; do not generate a replacement key."
}
$certInfo = & "$Java\keytool.exe" -list -v -keystore $ks -alias still -storepass $ksPass 2>&1 | Out-String
if ($LASTEXITCODE -ne 0) { throw "Cannot read alias 'still' from the signing keystore." }
$actualFingerprint = [regex]::Match($certInfo, 'SHA256:\s*([0-9A-Fa-f:]+)').Groups[1].Value.Replace(':', '').ToUpperInvariant()
$expectedFingerprint = "E70236331F5DCE07264654010DC0B57D99770120188285A632CA3DF0DEAA92EA"
if ($actualFingerprint -ne $expectedFingerprint) {
  if ($env:ALLOW_NON_RELEASE_SIGNING -eq "true") {
    Write-Warning "Using an ephemeral non-release signing certificate. This APK cannot upgrade the published app."
  } else {
    throw "Signing certificate fingerprint mismatch. Refusing to produce an APK that cannot upgrade the published app."
  }
}

$apk = Join-Path $OutDir "Rotate-$Version.apk"
& "$Java\java.exe" -jar (Join-Path $Bt "lib\apksigner.jar") sign `
  --ks $ks --ks-key-alias still --ks-pass pass:$ksPass --key-pass pass:$ksPass `
  --v1-signing-enabled true --v2-signing-enabled true --out $apk $aligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& "$Java\java.exe" -jar (Join-Path $Bt "lib\apksigner.jar") verify --print-certs $apk | Out-Null
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }
Write-Host "  signed ok"
Get-Item $apk | Select-Object FullName, @{n = "MB"; e = { [math]::Round($_.Length / 1MB, 2) } }
