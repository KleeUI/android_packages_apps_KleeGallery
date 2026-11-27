# Copyright (C) 2026 The KleeUI Project
# SPDX-License-Identifier: Apache-2.0

param([string]$SdkPath, [string]$JavaPath)

$ErrorActionPreference = 'Stop'
$platformPath = 'platforms/android-36/android.jar'
if (-not $SdkPath) {
    $sdkCandidates = @($env:ANDROID_SDK_ROOT, $env:ANDROID_HOME)
    if ($env:LOCALAPPDATA) { $sdkCandidates += Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
    $SdkPath = $sdkCandidates | Where-Object {
        $_ -and (Test-Path (Join-Path $_ $platformPath)) -and (Test-Path (Join-Path $_ 'build-tools'))
    } | Select-Object -First 1
}
if (-not $SdkPath) { throw 'Install Android SDK Platform 36 and Build Tools or pass their SDK root with -SdkPath.' }
$SdkPath = (Resolve-Path -LiteralPath $SdkPath).Path

$platform = Join-Path $SdkPath $platformPath
$buildTools = Get-ChildItem (Join-Path $SdkPath 'build-tools') -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' -and (Test-Path (Join-Path $_.FullName 'd8.bat')) } |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (-not $buildTools -or -not (Test-Path $platform)) { throw 'Android SDK Platform 36 and Build Tools are required.' }
$toolDir = $buildTools.FullName

if ($JavaPath) { $env:JAVA_HOME = (Resolve-Path -LiteralPath $JavaPath).Path }
$jdkBin = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' }
$javac = if ($jdkBin) { Join-Path $jdkBin 'javac.exe' } else { 'javac' }
$jar = if ($jdkBin) { Join-Path $jdkBin 'jar.exe' } else { 'jar' }
$keytool = if ($jdkBin) { Join-Path $jdkBin 'keytool.exe' } else { 'keytool' }

function Invoke-BuildTool([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build command failed ($LASTEXITCODE) for $Executable" }
}

Push-Location $PSScriptRoot
try {
    $src = 'app/src/main'
    $build = 'build'
    $stage = Join-Path $build ([guid]::NewGuid().ToString('n'))
    $generated = Join-Path $stage 'generated'
    $classes = Join-Path $stage 'classes'
    $dex = Join-Path $stage 'dex'
    New-Item -ItemType Directory -Path $generated, $classes, $dex -Force | Out-Null

    $aapt2 = Join-Path $toolDir 'aapt2.exe'
    $resources = Join-Path $stage 'resources.zip'
    $package = Join-Path $stage 'unsigned.apk'
    Invoke-BuildTool $aapt2 @('compile', '--dir', (Join-Path $src 'res'), '-o', $resources)
    Invoke-BuildTool $aapt2 @('link', '-o', $package, '-I', $platform, '--java', $generated,
        '--manifest', (Join-Path $src 'AndroidManifest.xml'), $resources)

    $sources = @(Get-ChildItem -Path (Join-Path $src 'java'), $generated -Recurse -Filter '*.java' -File |
        ForEach-Object FullName)
    Invoke-BuildTool $javac (@('--release', '11', '-encoding', 'UTF-8', '-classpath', $platform, '-d', $classes) + $sources)
    $classJar = Join-Path $stage 'app.jar'
    Invoke-BuildTool $jar @('cf', $classJar, '-C', $classes, '.')
    Invoke-BuildTool (Join-Path $toolDir 'd8.bat') @('--min-api', '30', '--lib', $platform, '--output', $dex, $classJar)
    Invoke-BuildTool $jar @('uf', $package, '-C', $dex, '.')

    $aligned = Join-Path $stage 'aligned.apk'
    $signed = Join-Path $stage 'klee-gallery.apk'
    $keystore = Join-Path $build 'debug.keystore'
    if (-not (Test-Path $keystore)) {
        Invoke-BuildTool $keytool @('-genkeypair', '-keystore', $keystore, '-storepass', 'android', '-keypass', 'android',
            '-alias', 'androiddebugkey', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-dname', 'CN=Klee Gallery Debug')
    }
    Invoke-BuildTool (Join-Path $toolDir 'zipalign.exe') @('-f', '4', $package, $aligned)
    $apksigner = Join-Path $toolDir 'apksigner.bat'
    Invoke-BuildTool $apksigner @('sign', '--ks', $keystore, '--ks-pass', 'pass:android', '--key-pass', 'pass:android',
        '--ks-key-alias', 'androiddebugkey', '--out', $signed, $aligned)
    Invoke-BuildTool $apksigner @('verify', $signed)

    $target = Join-Path $build 'klee-gallery.apk'
    Copy-Item -LiteralPath $signed -Destination $target -Force
    Get-Item -LiteralPath $target | Select-Object FullName, Length
} finally {
    Pop-Location
}
