<#
.SYNOPSIS
    Installs (or updates) Hew7 TV on an Android TV, Google TV, Fire TV or phone over the home network.

.DESCRIPTION
    Uses Google's ADB (Android Platform Tools). Turn on network/wireless debugging on the device first
    (see README, "Install with ADB"). Nothing is downloaded: the APK is one you already have.

.EXAMPLE
    .\install-with-adb.ps1 -Device 192.168.1.50
    A TV with "Network debugging" on (port 5555 is assumed).

.EXAMPLE
    .\install-with-adb.ps1 -Device 192.168.1.60:41235 -PairAddress 192.168.1.60:37099 -PairCode 123456
    An Android 11+ phone or Google TV with "Wireless debugging": pairs once, then installs.
#>
[CmdletBinding()]
param(
    # The device's address, as its debugging screen shows it: IP, or IP:port.
    [Parameter(Mandatory)] [string] $Device,
    # The Hew7 TV APK; by default the newest Hew7-TV-*.apk beside this script or in the current folder.
    [string] $Apk,
    # Wireless debugging only, first time: the "Pair device with pairing code" address and 6-digit code.
    [string] $PairAddress,
    [string] $PairCode,
    # Where adb.exe is, if it isn't on PATH or in the Android SDK.
    [string] $Adb
)
$ErrorActionPreference = 'Stop'

# Addresses and codes go to adb as separate arguments, but are checked first so nothing odd reaches it.
$address = '^(\d{1,3}\.){3}\d{1,3}(:\d{1,5})?$'
if ($Device -notmatch $address) { throw "Device must be an IP address, optionally with :port (for example 192.168.1.50:5555)." }
if ($Device -notmatch ':') { $Device = "${Device}:5555" }
if ($PairAddress -and $PairAddress -notmatch '^(\d{1,3}\.){3}\d{1,3}:\d{1,5}$') { throw "PairAddress must be IP:port, as the pairing screen shows it." }
if ($PairCode -and $PairCode -notmatch '^\d{6}$') { throw "PairCode must be the 6-digit code from the pairing screen." }
if ([bool]$PairAddress -ne [bool]$PairCode) { throw "Give both -PairAddress and -PairCode, or neither." }

if (-not $Adb) {
    $Adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
    if (-not $Adb) { $Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
}
if (-not (Test-Path -LiteralPath $Adb -PathType Leaf)) {
    throw "adb not found. Get Google's Android SDK Platform-Tools (developer.android.com/tools/releases/platform-tools), unzip it, and pass -Adb <folder>\adb.exe."
}

if (-not $Apk) {
    $Apk = Get-ChildItem -LiteralPath $PSScriptRoot, (Get-Location).Path -Filter 'Hew7-TV-*.apk' -File -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
    if (-not $Apk) { throw "No Hew7-TV-*.apk found here. Download it from the Releases page, or pass -Apk <file>." }
}
if (-not (Test-Path -LiteralPath $Apk -PathType Leaf) -or [IO.Path]::GetExtension($Apk) -ne '.apk') { throw "Not an APK file: $Apk" }

if ($PairAddress) {
    & $Adb pair $PairAddress $PairCode
    if ($LASTEXITCODE -ne 0) { throw "Pairing failed. Check the code and address on the device's pairing screen (they change each time)." }
}

$connected = & $Adb connect $Device
Write-Host $connected
if ($connected -notmatch 'connected to') {
    throw "Couldn't connect. Check debugging is on, the address and port are right, and accept the 'Allow debugging?' prompt on the device (tick 'Always allow')."
}

Write-Host "Installing $(Split-Path $Apk -Leaf) on $Device ..."
& $Adb -s $Device install -r $Apk
if ($LASTEXITCODE -ne 0) { throw "Install failed (see the message above). If it says 'unauthorized', accept the prompt on the device and run again." }
Write-Host "Done. Hew7 TV is in the device's app list."
