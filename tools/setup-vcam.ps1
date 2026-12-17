<#
 One-time setup of the GestureFX virtual camera (Windows 11, no OBS / Python / driver needed).

   .\tools\setup-vcam.ps1             build (if needed) and register the camera source machine-wide
   .\tools\setup-vcam.ps1 -Remove     remove the registration again

 Registration writes ONE registry key, HKLM\Software\Classes\CLSID\{5C1E5D5A-8B71-4F0B-9B3E-6A0B6E2A9C11}, that points
 at native\vcam\bin\gfxvcam.dll. It needs admin rights (a UAC prompt appears) because the Windows Frame Server runs as
 LocalService and cannot see per-user COM registrations. Keep the repository where it is, or run this again after
 moving it. The compiled files ship in native\vcam\prebuilt; only without them a build with the MSVC Build Tools
 + Windows SDK is needed (native\vcam\build.bat).
#>
param([switch]$Remove)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$bin = Join-Path $root 'native\vcam\bin'
$host_ = Join-Path $bin 'gfxvcam_host.exe'
if (-not $Remove -and -not (Test-Path (Join-Path $bin 'gfxvcam.dll'))) {
    $pre = Join-Path $root 'native\vcam\prebuilt'
    if (Test-Path (Join-Path $pre 'gfxvcam.dll')) {
        # the repository ships the compiled files: no compiler needed
        New-Item -ItemType Directory -Force $bin | Out-Null
        Copy-Item (Join-Path $pre '*') $bin -Force
    } else {
        & (Join-Path $root 'native\vcam\build.bat')
        if ($LASTEXITCODE -ne 0) { throw 'build failed (needs the Microsoft C++ Build Tools, see native\vcam\README.md)' }
    }
}
$verb = if ($Remove) { 'unregister' } else { 'register' }
$p = Start-Process $host_ -ArgumentList $verb, 'machine' -Verb RunAs -Wait -PassThru
if ($p.ExitCode -ne 0) { throw "gfxvcam_host $verb failed ($($p.ExitCode))" }
if ($Remove) { 'Removed. The "GestureFX Camera" will no longer be created.' }
else { 'Registered. Start GestureFX and press V: "GestureFX Camera" appears in your camera apps.' }
# ProgramData folder the app and the camera source share
New-Item -ItemType Directory -Force (Join-Path $env:ProgramData 'GestureFX') | Out-Null
