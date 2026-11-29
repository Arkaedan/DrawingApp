# Builds the app and installs + launches it on the USB-connected tablet.
# Usage (from the project folder):  .\scripts\run-on-tablet.ps1

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent

# Gradle needs a full JDK. Pick the newest installed Temurin JDK 21 or 17
# (passed on the command line so it wins over any stale global Gradle setting).
$jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -Filter 'jdk-*' |
    Where-Object { $_.Name -match '^jdk-(21|17)\.' -and (Test-Path "$($_.FullName)\bin\javac.exe") } |
    Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
if (-not $jdk) { throw 'No JDK 17 or 21 found under C:\Program Files\Eclipse Adoptium.' }
$env:JAVA_HOME = $jdk
$jdkFwd = $jdk -replace '\\', '/'

$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"

Push-Location $root
try {
    & .\gradlew.bat assembleDebug "-Dorg.gradle.java.home=$jdkFwd" --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Build failed.' }

    & $adb install -r 'app\build\outputs\apk\debug\app-debug.apk'
    if ($LASTEXITCODE -ne 0) { throw 'Install failed. Is the tablet plugged in and USB debugging allowed?' }

    & $adb shell am start -n app.drawingapp/.MainActivity | Out-Null
    Write-Host 'Installed and launched DrawingApp on the tablet.'
}
finally {
    Pop-Location
}
