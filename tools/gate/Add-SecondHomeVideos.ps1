# SPDX-FileCopyrightText: 2026 Nixie contributors
# SPDX-License-Identifier: GPL-3.0-or-later
<#
.SYNOPSIS
  TV 1.1.1 (the review: Back did nothing in the folder gallery): makes sure the gate's second server has a small
  "Home videos" library for FolderGalleryGate: a folder "Summer" with two pictures, and five pictures at the top.

.DESCRIPTION
  Plain colour pictures made here (System.Drawing), once, under <Root>\media\Home videos. The library is added through
  the API with the admin from <Root>\credentials.json (read, never printed) when the server has no home videos library
  yet. Run by Start-SecondJellyfin.ps1 at every start, and by Run-Gate.ps1 when the second server was already up.
  Prints one line.
#>
param(
    [string]$Root = 'F:\Dev\nixie-gate-jellyfin2',
    [int]$Port = 8506
)
$ErrorActionPreference = 'Stop'
$base = "http://127.0.0.1:$Port"
$credFile = Join-Path $Root 'credentials.json'

function Invoke-Jf([string]$Method, [string]$Path, $Body = $null, [string]$Token = $null) {
    $h = 'MediaBrowser Client="Nixie gate", Device="gate-setup", DeviceId="nixie-gate-setup", Version="1"'
    if ($Token) { $h += ", Token=`"$Token`"" }
    $req = @{ Method = $Method; Uri = "$base$Path"; Headers = @{ Authorization = $h }; TimeoutSec = 30 }
    if ($null -ne $Body) { $req.Body = ($Body | ConvertTo-Json -Depth 10); $req.ContentType = 'application/json' }
    for ($try = 1; ; $try++) {
        try { return Invoke-RestMethod @req }
        catch {
            $code = try { [int]$_.Exception.Response.StatusCode } catch { 0 }
            if ($code -ne 503 -or $try -ge 90) { throw }
            Start-Sleep -Seconds 2
        }
    }
}

if (-not (Test-Path $credFile)) { throw "no $credFile yet: start the second server once (Start-SecondJellyfin.ps1)" }
$homeVideos = Join-Path $Root 'media\Home videos'
if (-not (Test-Path (Join-Path $homeVideos 'Summer\Kite.jpg'))) {
    Add-Type -AssemblyName System.Drawing
    New-Item -ItemType Directory -Force (Join-Path $homeVideos 'Summer') | Out-Null
    $pictures = @(
        @{ Path = 'Beach.jpg'; Rgb = 0x2E86AB }, @{ Path = 'Pier.jpg'; Rgb = 0xA23B72 }, @{ Path = 'Dunes.jpg'; Rgb = 0xF18F01 },
        @{ Path = 'Harbour.jpg'; Rgb = 0xC73E1D }, @{ Path = 'Lighthouse.jpg'; Rgb = 0x3B1F2B },
        @{ Path = 'Summer\Picnic.jpg'; Rgb = 0x6A994E }, @{ Path = 'Summer\Kite.jpg'; Rgb = 0x386641 })
    foreach ($picture in $pictures) {
        $bitmap = New-Object System.Drawing.Bitmap 640, 360
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        $rgb = $picture.Rgb
        $graphics.Clear([System.Drawing.Color]::FromArgb(255, ($rgb -shr 16) -band 255, ($rgb -shr 8) -band 255, $rgb -band 255))
        $graphics.Dispose()
        $bitmap.Save((Join-Path $homeVideos $picture.Path), [System.Drawing.Imaging.ImageFormat]::Jpeg)
        $bitmap.Dispose()
    }
}

$credentials = Get-Content $credFile -Raw | ConvertFrom-Json
$auth = Invoke-Jf POST '/Users/AuthenticateByName' @{ Username = $credentials.admin.username; Pw = $credentials.admin.password }
$credentials = $null
$token = $auth.AccessToken
try {
    $libraries = @(Invoke-Jf GET '/Library/VirtualFolders' $null $token)
    if ($libraries | Where-Object { $_.CollectionType -eq 'homevideos' }) {
        'home videos library: there'
    } else {
        $libraryOptions = @{ LibraryOptions = @{ EnableInternetProviders = $false; EnableRealtimeMonitor = $false; MetadataSavers = @();
                PathInfos = @(@{ Path = $homeVideos }) } }
        Invoke-Jf POST '/Library/VirtualFolders?name=Home%20videos&collectionType=homevideos&refreshLibrary=true' $libraryOptions $token | Out-Null
        'home videos library: added (scanning)'
    }
} finally {
    Invoke-Jf POST '/Sessions/Logout' $null $token | Out-Null
    $token = $null
}
