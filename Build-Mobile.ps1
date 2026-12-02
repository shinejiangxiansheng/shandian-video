param(
    [string]$SdkPath = 'D:\Android\Sdk',
    [string]$GradlePath = (Join-Path (Split-Path $PSScriptRoot -Parent) 'gradle-8.14.3\bin\gradle.bat'),
    [switch]$Install
)
$ErrorActionPreference = 'Stop'
$projectPath = Join-Path $PSScriptRoot 'kotlin-tv'
$adbPath = Join-Path $SdkPath 'platform-tools\adb.exe'
if (!(Test-Path -LiteralPath (Join-Path $SdkPath 'platforms\android-36\android.jar'))) {
    throw 'Install Android SDK Platform 36 in Android Studio > SDK Manager first.'
}
if (!(Test-Path -LiteralPath (Join-Path $SdkPath 'build-tools\36.0.0'))) {
    throw 'Install Android SDK Build-Tools 36.0.0 in Android Studio > SDK Manager first.'
}
$env:ANDROID_HOME = $SdkPath
$sdkProperty = 'sdk.dir=' + $SdkPath.Replace('\', '/')
[IO.File]::WriteAllText((Join-Path $projectPath 'local.properties'), $sdkProperty + [Environment]::NewLine)
$logDirectory = Join-Path $PSScriptRoot 'outputs'
New-Item -ItemType Directory -Path $logDirectory -Force | Out-Null
$logPath = Join-Path $logDirectory 'mobile-build.log'
Start-Transcript -Path $logPath -Force | Out-Null
Push-Location $projectPath
try {
    $gradleCommand = if (Test-Path -LiteralPath $GradlePath) { $GradlePath } else { Join-Path $projectPath 'gradlew.bat' }
    Write-Output "Using Gradle: $gradleCommand"
    $gradleCache = Join-Path (Split-Path $PSScriptRoot -Parent) 'gradle-cache'
    New-Item -ItemType Directory -Path $gradleCache -Force | Out-Null
    Write-Output "Shared Gradle cache: $gradleCache"
    $gradleArguments = @('--gradle-user-home', $gradleCache, '-PuseChinaMirrors=true', '--console=plain', '--stacktrace', ':core:test', ':mobile:lintDebug', ':mobile:assembleDebug')
    $userGradleProperties = Join-Path $env:USERPROFILE '.gradle\gradle.properties'
    $knownInvalidHost = [string][char]0x4E2D + [char]0x79D1 + [char]0x9662
    if (Test-Path -LiteralPath $userGradleProperties) {
        $invalidProxy = Get-Content -LiteralPath $userGradleProperties | Where-Object {
            if ($_ -match '^\s*systemProp\.(?:http|https)\.proxyHost\s*=\s*(.+?)\s*$') {
                [regex]::Unescape($matches[1]) -eq $knownInvalidHost
            }
        }
        if ($invalidProxy) {
            Write-Output 'Ignoring the known invalid proxy host for this build only. Global settings are unchanged.'
            $gradleArguments = @('-Dhttp.proxyHost=', '-Dhttps.proxyHost=') + $gradleArguments
        }
    }
    & $gradleCommand @gradleArguments
    if ($LASTEXITCODE -ne 0) { throw 'Build or checks failed. See the Gradle output above.' }
    $apkPath = Join-Path $projectPath 'mobile\build\outputs\apk\debug\mobile-debug.apk'
    if (!(Test-Path -LiteralPath $apkPath)) { throw 'APK not found after build.' }
    Write-Output "APK: $apkPath"
    if ($Install) {
        $devices = @(& $adbPath devices | Where-Object { $_ -match '^\S+\s+device$' })
        if ($devices.Count -ne 1) { throw 'Connect and authorize exactly one Android device before installing.' }
        $serial = ($devices[0] -split '\s+')[0]
        & $adbPath -s $serial install -r $apkPath
        if ($LASTEXITCODE -ne 0) { throw 'ADB installation failed.' }
        & $adbPath -s $serial shell am start -n com.hongguotv.mobile/com.hongguotv.nativeapp.MobileActivity
        if ($LASTEXITCODE -ne 0) { throw 'The APK installed, but starting the app failed.' }
    }
} finally {
    Pop-Location
    Stop-Transcript | Out-Null
    Write-Output "Build log: $logPath"
}
