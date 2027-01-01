[CmdletBinding()]
param(
  [Parameter(Mandatory)] [string] $PhoneApk,
  [Parameter(Mandatory)] [string] $WearApk,
  [Parameter(Mandatory)] [string] $WearAab,
  [Parameter(Mandatory)] [string] $BundletoolJar,
  [Parameter(Mandatory)] [string] $BuildTools,
  [int] $WearVersionCode,
  [string] $WearVersionName,
  [int] $TargetSdk = 36
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$identity = Get-Content -Raw (Join-Path $repo 'wear-config.json') | ConvertFrom-Json
$wearVersion = Get-Content -Raw (Join-Path $repo 'wear-version.json') | ConvertFrom-Json
$phoneVersion = Get-Content -Raw (Join-Path $repo 'android-version.json') | ConvertFrom-Json
if (!$WearVersionCode) { $WearVersionCode = $wearVersion.versionCode }
if (!$WearVersionName) { $WearVersionName = "$($phoneVersion.versionName)-wear.$($wearVersion.wearRevision)" }

function Invoke-Checked([string] $Command, [string[]] $Arguments) {
  $result = & $Command @Arguments
  if ($LASTEXITCODE -ne 0) { throw "$Command failed with exit code $LASTEXITCODE." }
  return ($result -join "`n")
}

function Require([bool] $Condition, [string] $Description) {
  if (!$Condition) { throw $Description }
}

function Get-ApkCertificate([string] $Path) {
  $verification = Invoke-Checked $apksigner @('verify', '--print-certs', $Path)
  $signers = [regex]::Matches($verification, '(?m)^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})$')
  Require ($signers.Count -eq 1) "Expected one APK signing certificate in $Path"
  return $signers[0].Groups[1].Value
}

$PhoneApk = (Resolve-Path -LiteralPath $PhoneApk).Path
$WearApk = (Resolve-Path -LiteralPath $WearApk).Path
$WearAab = (Resolve-Path -LiteralPath $WearAab).Path
$BundletoolJar = (Resolve-Path -LiteralPath $BundletoolJar).Path
$BuildTools = (Resolve-Path -LiteralPath $BuildTools).Path
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
$jarsigner = Join-Path $env:JAVA_HOME 'bin/jarsigner.exe'
$keytool = Join-Path $env:JAVA_HOME 'bin/keytool.exe'
$apksigner = Join-Path $BuildTools 'apksigner.bat'
$aapt = Join-Path $BuildTools 'aapt2.exe'
$android = 'http://schemas.android.com/apk/res/android'

$bundleDetails = Invoke-Checked $java @('-jar', $BundletoolJar, 'validate', "--bundle=$WearAab")
foreach ($abi in @('arm64-v8a', 'x86_64')) {
  Require ($bundleDetails.Contains("lib/$abi/")) "Wear AAB is missing $abi."
}
[xml] $manifest = Invoke-Checked $java @('-jar', $BundletoolJar, 'dump', 'manifest', "--bundle=$WearAab")
$root = $manifest.DocumentElement
$watch = @($root.'uses-feature' | Where-Object { $_.GetAttribute('name', $android) -eq 'android.hardware.type.watch' })
$standalone = @($root.application.'meta-data' | Where-Object { $_.GetAttribute('name', $android) -eq 'com.google.android.wearable.standalone' })
$permissions = @($root.'uses-permission' | ForEach-Object { $_.GetAttribute('name', $android) })
Require ($root.GetAttribute('package') -eq $identity.applicationId) 'Unexpected Wear AAB application ID.'
Require ($root.GetAttribute('versionCode', $android) -eq "$WearVersionCode") 'Unexpected Wear AAB version code.'
Require ($root.GetAttribute('versionName', $android) -eq $WearVersionName) 'Unexpected Wear AAB version name.'
Require ($root.'uses-sdk'.GetAttribute('targetSdkVersion', $android) -eq "$TargetSdk") 'Unexpected Wear target SDK.'
Require ($watch.Count -eq 1 -and $watch[0].GetAttribute('required', $android) -eq 'true') 'Wear hardware must be required.'
Require ($standalone.Count -eq 1 -and $standalone[0].GetAttribute('value', $android) -eq 'true') 'Standalone metadata must be true.'
Require ($permissions.Count -eq 1 -and $permissions[0] -eq "$($identity.applicationId).DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") 'Unexpected Wear permissions.'

$wearBadging = Invoke-Checked $aapt @('dump', 'badging', $WearApk)
$phoneBadging = Invoke-Checked $aapt @('dump', 'badging', $PhoneApk)
$wearPackage = "package: name='$($identity.applicationId)' versionCode='$WearVersionCode' versionName='$WearVersionName'"
Require ($wearBadging.Contains($wearPackage)) 'Unexpected Wear APK application ID or version.'
Require ($phoneBadging.Contains("package: name='$($identity.applicationId)'")) 'Unexpected phone APK application ID.'
foreach ($badging in @($wearBadging, $phoneBadging)) {
  Require ($badging.Contains("targetSdkVersion:'$TargetSdk'")) 'Unexpected APK target SDK.'
  Require ($badging -match "(?m)^native-code: .*'x86_64'") 'APK is missing the emulator ABI.'
}

$wearSigner = Get-ApkCertificate $WearApk
Require ((Get-ApkCertificate $PhoneApk) -eq $wearSigner) 'Phone and Wear APK signing certificates differ.'
$jarVerification = Invoke-Checked $jarsigner @('-J-Duser.language=en', '-verify', $WearAab)
Require ($jarVerification -match '(?m)^jar verified\.') 'Wear AAB signature could not be verified.'
$jarCert = Invoke-Checked $keytool @('-J-Duser.language=en', '-printcert', '-jarfile', $WearAab)
$jarDigests = [regex]::Matches($jarCert, '(?m)^\s*SHA256:\s+([A-F0-9:]+)\s*$')
Require ($jarDigests.Count -eq 1 -and $jarDigests[0].Groups[1].Value.Replace(':', '') -eq $wearSigner) 'Wear AAB and APK signing certificates differ.'

Write-Output "Verified Wear $WearVersionCode ($WearVersionName), target API $TargetSdk, and matching signing certificate $wearSigner."
Get-FileHash -Algorithm SHA256 -LiteralPath @($PhoneApk, $WearApk, $WearAab)
