#Requires -Version 7.4
[CmdletBinding()]
param(
  [Parameter(Mandatory)] [string] $WatchSerial,
  [Parameter(Mandatory)] [string] $ScreenshotApk,
  [string] $WslDistribution = 'Ubuntu-22.04',
  [string] $WindowsAdbInWsl = '/mnt/c/Users/meeta/AppData/Local/Android/Sdk/platform-tools/adb.exe',
  [string] $Output = (Join-Path (Split-Path -Parent $PSScriptRoot) 'tmp/wear-compliance/screenshots'),
  [switch] $OnboardingOnly
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$adbArgs = @('-d', $WslDistribution, '--', $WindowsAdbInWsl, '-s', $WatchSerial)
$package = 'com.actionanand.vaultnest.app.wearscreenshots'
$component = "$package/com.actionanand.vaultnest.wear.MainActivity"
$qa = Join-Path $Output 'qa'
$play = Join-Path $Output 'play-store'
New-Item -ItemType Directory -Force -Path $qa,$play | Out-Null
$manifest = [Collections.Generic.List[object]]::new()
$manifestPath = Join-Path $Output 'wear-screenshot-manifest.json'
if ($OnboardingOnly -and (Test-Path -LiteralPath $manifestPath)) {
  foreach ($existing in (Get-Content -Raw -LiteralPath $manifestPath | ConvertFrom-Json)) {
    if ($existing.filename -notlike '*/01-standalone-setup.png') { $manifest.Add($existing) }
  }
}
$uiaFile = "/data/local/tmp/vault-nest-screenshot-$PID.xml"

function Invoke-Adb([string[]] $Arguments) {
  $output = & wsl.exe @adbArgs @Arguments
  if ($LASTEXITCODE -ne 0) { throw "Windows adb.exe failed for $WatchSerial." }
  return ($output -join "`n")
}

function Read-VaultUi {
  Invoke-Adb @('shell', 'uiautomator', 'dump', $uiaFile) | Out-Null
  [xml] $tree = Invoke-Adb @('shell', 'cat', $uiaFile)
  $tree.SelectNodes("//node[@package='$package']")
}

function Scroll([string] $Direction) {
  $start = if ($Direction -eq 'up') { '185' } else { '335' }
  $end = if ($Direction -eq 'up') { '335' } else { '185' }
  Invoke-Adb @('shell', 'input', 'swipe', '227', $start, '227', $end, '550') | Out-Null
}

function Find-Control([string] $Label, [switch] $Clickable, [string] $Direction = 'down') {
  for ($attempt = 0; $attempt -lt 9; $attempt++) {
    foreach ($node in (Read-VaultUi | Where-Object { $_.text -ceq $Label -or $_.'content-desc' -ceq $Label })) {
      $target = $node
      while ($Clickable -and $target -is [Xml.XmlElement] -and $target.clickable -ne 'true') {
        $target = $target.ParentNode
      }
      if (!$target.bounds -or ($Clickable -and $target.enabled -eq 'false')) { continue }
      $points = [regex]::Matches($target.bounds, '\d+') | ForEach-Object { [int]$_.Value }
      if ($points.Count -eq 4 -and $points[1] -ge 19 -and $points[3] -le 447 -and $points[3] - $points[1] -ge 20) {
        return @([int](($points[0] + $points[2]) / 2), [int](($points[1] + $points[3]) / 2))
      }
    }
    Scroll $Direction
  }
  throw "Watch screen did not expose '$Label'."
}

function Tap-Control([string] $Label, [string] $Direction = 'down') {
  $point = Find-Control $Label -Clickable -Direction $Direction
  Invoke-Adb @('shell', 'input', 'tap', "$($point[0])", "$($point[1])") | Out-Null
}

function Start-Scene([string] $Scenario) {
  Invoke-Adb @('shell', 'am', 'force-stop', $package) | Out-Null
  Invoke-Adb @('shell', 'am', 'start', '-W', '-n', $component, '--es', 'vaultnest.screenshot.scenario', $Scenario) | Out-Null
}

function Unlock-Fixture {
  foreach ($key in @('2', '4', '6', '8')) { Tap-Control $key }
  Tap-Control 'Confirm PIN'
}

function Test-VisiblePreview {
  foreach ($node in (Read-VaultUi | Where-Object { $_.text -match '^\S{20}$' })) {
    $bounds = [regex]::Matches($node.bounds, '\d+') | ForEach-Object { [int]$_.Value }
    if ($bounds.Count -eq 4 -and $bounds[3] -gt $bounds[1]) { return $true }
  }
  return $false
}

function Capture([string] $Name, [string] $Description, [switch] $ForPlay, [switch] $Generator) {
  if ($Generator -and (Test-VisiblePreview)) {
    throw 'The password preview is visible. Scroll it offscreen before capturing.'
  }
  $file = Join-Path $qa "$Name.png"
  & wsl.exe @adbArgs exec-out screencap -p > $file
  if ($LASTEXITCODE -ne 0) { throw "Could not capture $file." }
  $bytes = [IO.File]::ReadAllBytes((Resolve-Path $file).Path)
  if ($bytes.Length -lt 24 -or [Convert]::ToHexString($bytes, 0, 8) -ne '89504E470D0A1A0A') {
    throw "Invalid PNG at $file."
  }
  $width = ([int]$bytes[18] -shl 8) + $bytes[19]
  $height = ([int]$bytes[22] -shl 8) + $bytes[23]
  if ($width -ne 454 -or $height -ne 454) { throw "Unexpected native screenshot dimensions at $file." }
  $details = @{
    screen = $Description
    device = "$avd (API $api)"
    dimensions = "${width}x${height}"
    build = 'screenshotQa (isolated synthetic fixture)'
    limitation = 'Data Layer disabled in this build. Mixed/synced examples use local fixtures.'
  }
  $manifest.Add([pscustomobject]($details + @{ filename = "qa/$Name.png"; purpose = 'QA'; playStoreCandidate = $false }))
  if ($ForPlay) {
    $source = [Drawing.Bitmap]::new((Resolve-Path -LiteralPath $file).Path)
    try {
      $rgb = $source.Clone(
        [Drawing.Rectangle]::new(0, 0, $source.Width, $source.Height),
        [Drawing.Imaging.PixelFormat]::Format24bppRgb
      )
      try {
        $rgb.Save((Join-Path $play "$Name.png"), [Drawing.Imaging.ImageFormat]::Png)
      } finally {
        $rgb.Dispose()
      }
    } finally {
      $source.Dispose()
    }
    $manifest.Add([pscustomobject]($details + @{ filename = "play-store/$Name.png"; purpose = 'Play Store'; playStoreCandidate = $true }))
  }
  $manifest | Sort-Object purpose,filename | ConvertTo-Json -Depth 3 | Set-Content $manifestPath
  Write-Output "$Name.png"
}

$avd = (Invoke-Adb @('shell', 'getprop', 'ro.boot.qemu.avd_name')).Trim()
$api = (Invoke-Adb @('shell', 'getprop', 'ro.build.version.sdk')).Trim()
if ($avd -ne 'Wear_OS_Large_Round') { throw "Expected Wear_OS_Large_Round, found '$avd'." }
if ((Invoke-Adb @('shell', 'wm', 'density')) -match 'Override density') {
  throw 'Restore the default watch density before capturing the store set.'
}
$build = 'C:/Users/meeta/AppData/Local/Android/Sdk/build-tools/36.0.0/aapt2.exe'
$apk = (Resolve-Path -LiteralPath $ScreenshotApk).Path
$badging = & $build dump badging $apk | Select-Object -First 1
if ($LASTEXITCODE -ne 0 -or $badging -notmatch [regex]::Escape("package: name='$package'")) {
  throw 'Supply the dedicated screenshot fixture APK.'
}
Invoke-Adb @('install', '-r', $apk.Replace('\', '/')) | Out-Null
try {
  Start-Scene 'onboarding'
  Find-Control 'Set up on this watch' -Clickable | Out-Null
  Capture '01-standalone-setup' 'First launch and local setup' -ForPlay
  if ($OnboardingOnly) { return }
  Tap-Control 'Set up on this watch'
  Find-Control 'Set Watch PIN' | Out-Null
  Capture '02-pin-setup' 'Watch PIN creation before any digits have been entered' -ForPlay

  Start-Scene 'empty'
  Find-Control 'Enter Watch PIN' | Out-Null
  Capture '03-pin-unlock' 'PIN-protected vault at unlock, before any digits have been entered'
  Unlock-Fixture
  Find-Control 'No passwords yet. Generate one securely on this watch.' | Out-Null
  Capture '04-empty-vault' 'Empty standalone watch vault'
  Tap-Control 'Generate password' -Direction 'up'
  Find-Control 'Tap a label to save' | Out-Null
  for ($step = 0; $step -lt 4 -and (Test-VisiblePreview); $step++) { Scroll 'down' }
  Capture '05-password-generator-labels' 'One-tap preset labels with the password preview closed' -ForPlay -Generator
  Tap-Control 'Save as Email'
  Find-Control 'Watch-only storage' | Out-Null
  Scroll 'down'
  Capture '05b-first-save-storage-notice' 'One-time disclosure of watch-only storage and data loss'
  Tap-Control 'Save this password'
  Find-Control 'Password saved on this watch.' | Out-Null
  Capture '06-local-save-confirmation' 'A watch-only password saved through the generator'

  Start-Scene 'local'
  Unlock-Fixture
  Find-Control 'Email' -Clickable | Out-Null
  Capture '07-local-vault' 'Multiple watch-only entries in the PIN-protected vault' -ForPlay
  Tap-Control 'Email'
  Find-Control 'Password' | Out-Null
  Capture '08-masked-credential' 'Local credential details with the password concealed' -ForPlay

  foreach ($scene in @(
    @('synced', 'Trail Club', '09-synced-entries', 'Phone-origin credential list'),
    @('mixed', 'Trail Club', '10-mixed-origins', 'Watch-only and phone-origin entries'),
    @('updated', 'Trail Club Travel Account', '11-updated-credential', 'Updated phone-origin credential title')
  )) {
    Start-Scene $scene[0]
    Unlock-Fixture
    Find-Control $scene[1] -Clickable | Out-Null
    Capture $scene[2] $scene[3] -ForPlay:($scene[0] -ne 'updated')
  }

  Start-Scene 'limits'
  Unlock-Fixture
  Find-Control '15 / 15 synced' | Out-Null
  Capture '12-independent-entry-limits' 'Five watch-only and fifteen phone-origin credentials' -ForPlay
} finally {
  Invoke-Adb @('shell', 'rm', '-f', $uiaFile) | Out-Null
}
