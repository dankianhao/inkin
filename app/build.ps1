# Build script for the minimal handwriting IME, without Gradle.
# Usage:  pwsh -File build.ps1
# Output: build\inkin.apk
#
# Requires: JDK 17 + Android SDK (platform-34, build-tools-34.0.0)
# NOTE: all messages are ASCII on purpose - Windows PowerShell 5.1 reads
# non-BOM UTF-8 files as GBK and mangles them.

param(
    [string]$Sdk = "D:\AndroidToolchain\sdk",
    [string]$Jdk = "D:\AndroidToolchain\jdk"
)

$ErrorActionPreference = 'Continue'
$Proj = $PSScriptRoot
$Build = Join-Path $Proj 'build'

# d8 / apksigner are .bat files and need to find java
$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"

$AndroidJar = Join-Path $Sdk 'platforms\android-34\android.jar'
$BuildTools = Join-Path $Sdk 'build-tools\34.0.0'

$aapt2     = Join-Path $BuildTools 'aapt2.exe'
$d8        = Join-Path $BuildTools 'd8.bat'
$zipalign  = Join-Path $BuildTools 'zipalign.exe'
$apksigner = Join-Path $BuildTools 'apksigner.bat'
$javac     = Join-Path $Jdk 'bin\javac.exe'
$keytool   = Join-Path $Jdk 'bin\keytool.exe'

foreach ($p in @($AndroidJar, $aapt2, $d8, $zipalign, $apksigner, $javac, $keytool)) {
    if (-not (Test-Path $p)) { throw "missing: $p" }
}

if (Test-Path $Build) { Remove-Item $Build -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$Build\res", "$Build\gen", "$Build\classes", "$Build\dex" | Out-Null

function Step($name) { Write-Host "==> $name" -ForegroundColor Cyan }

# 1) compile resources
Step 'aapt2 compile'
$resFiles = @(Get-ChildItem "$Proj\res" -Recurse -File | ForEach-Object { $_.FullName })
& $aapt2 compile @resFiles -o "$Build\res" | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# 2) link resources, generate R.java and the base APK
Step 'aapt2 link'
$flats = @(Get-ChildItem "$Build\res" -Recurse -Filter *.flat | ForEach-Object { $_.FullName })
& $aapt2 link -o "$Build\base.apk" -I $AndroidJar --manifest "$Proj\AndroidManifest.xml" --java "$Build\gen" @flats | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 3) compile java
Step 'javac'
$srcs = @(Get-ChildItem "$Proj\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$rs = @(Get-ChildItem "$Build\gen" -Recurse -Filter *.java -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
$javacArgs = @('--release', '11', '-encoding', 'UTF-8', '-classpath', $AndroidJar, '-d', "$Build\classes") + $srcs + $rs
& $javac @javacArgs 2>&1 | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 4) to dex
Step 'd8'
$classes = @(Get-ChildItem "$Build\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& $d8 --release --lib $AndroidJar --min-api 26 --output "$Build\dex" @classes | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 5) put classes.dex into the APK
Step 'packaging dex'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zipPath = Join-Path $Build 'base.apk'
$zip = [System.IO.Compression.ZipFile]::Open($zipPath, 'Update')
$dexEntry = $zip.GetEntry('classes.dex')
if ($dexEntry) { $dexEntry.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $Build 'dex\classes.dex'), 'classes.dex') | Out-Null
$zip.Dispose()

# 6) align
Step 'zipalign'
& $zipalign -f -p 4 "$Build\base.apk" "$Build\aligned.apk" | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

# 7) sign
# The keystore must live OUTSIDE build\, otherwise every clean rebuild
# produces a new key and the new APK cannot be installed over the old one.
Step 'apksigner'
$ksDir = Join-Path $Proj 'keystore'
New-Item -ItemType Directory -Force -Path $ksDir | Out-Null
$ks = Join-Path $ksDir 'debug.keystore'
if (-not (Test-Path $ks)) {
    & $keytool -genkeypair -keystore $ks -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=Android Debug,O=Android,C=US" 2>&1 | Out-Host
}
& $apksigner sign --ks $ks --ks-pass pass:android --key-pass pass:android `
    --out "$Build\inkin.apk" "$Build\aligned.apk" | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }

Step 'verify'
& $apksigner verify --print-certs "$Build\inkin.apk" | Out-Host

Write-Host ''
$kb = [math]::Round((Get-Item "$Build\inkin.apk").Length / 1KB, 1)
Write-Host "DONE: $Build\inkin.apk  ($kb KB)" -ForegroundColor Green



