[CmdletBinding()]
param(
  [Parameter(Mandatory)] [string] $Adb,
  [Parameter(Mandatory)] [string] $WatchSerial,
  [string] $PhoneSerial,
  [string] $ApplicationId = 'com.actionanand.vaultnest.app',
  [Parameter(Mandatory)] [string[]] $WatchLabels,
  [string[]] $PhoneLabels = @(),
  [string[]] $ForbiddenWatchLabels = @()
)

$ErrorActionPreference = 'Stop'

function Invoke-Adb([string] $Serial, [string[]] $Arguments) {
  $output = & $Adb -s $Serial @Arguments
  if ($LASTEXITCODE -ne 0) { throw "ADB failed for $Serial." }
  return ($output -join "`n")
}

function Verify-Device([string] $Serial, [bool] $ExpectWatch) {
  $avd = Invoke-Adb $Serial @('shell', 'getprop', 'ro.boot.qemu.avd_name')
  if (!$avd) { throw "$Serial is missing an AVD identity." }
  $api = Invoke-Adb $Serial @('shell', 'getprop', 'ro.build.version.sdk')
  $features = Invoke-Adb $Serial @('shell', 'pm', 'list', 'features')
  $isWatch = $features -match '(?m)^feature:android\.hardware\.type\.watch$'
  if ($isWatch -ne $ExpectWatch) { throw "Unexpected device form factor for $Serial ($avd)." }
  $package = Invoke-Adb $Serial @('shell', 'dumpsys', 'package', $ApplicationId)
  $version = [regex]::Match($package, '(?m)^\s+versionCode=(\d+)')
  if (!$version.Success) { throw "$ApplicationId is missing on $Serial." }
  Write-Output "$avd ($Serial), API $api, version code $($version.Groups[1].Value)"
}

function Assert-VisibleLabels([string] $Serial, [string[]] $Required, [string[]] $Forbidden = @()) {
  $temp = "/data/local/tmp/vault-nest-ui-$PID.xml"
  try {
    Invoke-Adb $Serial @('shell', 'uiautomator', 'dump', $temp) | Out-Null
    [xml] $tree = Invoke-Adb $Serial @('shell', 'cat', $temp)
    $visible = $tree.SelectNodes("//node[@package='$ApplicationId']") |
      Where-Object { $_.bounds -match '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$' -and
        [int] $Matches[1] -lt [int] $Matches[3] -and [int] $Matches[2] -lt [int] $Matches[4] }
    $labels = @($visible | ForEach-Object { $_.text; $_.'content-desc' })
    foreach ($label in $Required) {
      if ($label -cnotin $labels) { throw "UI label missing on ${Serial}: $label" }
      Write-Output "Visible on ${Serial}: $label"
    }
    foreach ($label in $Forbidden) {
      if ($label -cin $labels) { throw "Unexpected UI label on ${Serial}: $label" }
      Write-Output "Absent from the visible screen on ${Serial}: $label"
    }
  } finally {
    Invoke-Adb $Serial @('shell', 'rm', '-f', $temp) | Out-Null
  }
}

if ($ApplicationId -notmatch '^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$') {
  throw 'Invalid application ID.'
}
if ($PhoneLabels.Count -and !$PhoneSerial) { throw 'Supply a phone serial to assert phone labels.' }
Verify-Device $WatchSerial $true
Assert-VisibleLabels $WatchSerial $WatchLabels $ForbiddenWatchLabels
if ($PhoneSerial) {
  Verify-Device $PhoneSerial $false
  if ($PhoneLabels.Count) { Assert-VisibleLabels $PhoneSerial $PhoneLabels }
}
