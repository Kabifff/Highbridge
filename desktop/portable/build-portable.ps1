# SPDX-License-Identifier: GPL-3.0-or-later
# Builds Highbridge Portable (PortableApps.com Format) from the packaged Windows app:
#   out\Highbridge-portable.zip      the HighbridgePortable folder, for copying anywhere
#   out\HighbridgePortable.paf.exe   installer the PortableApps.com Platform can install and update
# Run from the repository root after :desktop:createDistributable (or packageMsi, which makes it too).
param([string]$Version, [string]$Out = "out")
$ErrorActionPreference = "Stop"
$appImage = "desktop\build\compose\binaries\main\app\Highbridge"
if (!(Test-Path "$appImage\Highbridge.exe")) { throw "Build the Windows app first (:desktop:createDistributable)" }
$parts = @($Version.Split('.') | ForEach-Object { [int]$_ }); while ($parts.Count -lt 4) { $parts += 0 }
$pkg = ($parts[0..3] -join '.')
$stage = "build-portable"
Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue
$root = "$stage\HighbridgePortable"
New-Item -ItemType Directory -Force "$root\App\AppInfo", "$root\Other\Source", "$Out" | Out-Null

# The complete Windows app (with its own Java runtime and the Bluetooth helper).
Copy-Item $appImage "$root\App\Highbridge" -Recurse
# Platform details and icons.
Copy-Item "desktop\portable\AppInfo\*" "$root\App\AppInfo\" -Recurse
(Get-Content "$root\App\AppInfo\appinfo.ini") -replace '@PACKAGE_VERSION@', $pkg -replace '@DISPLAY_VERSION@', $Version | Set-Content "$root\App\AppInfo\appinfo.ini" -Encoding ASCII
Copy-Item "desktop\portable\help.html" "$root\help.html"

# The launcher, compiled with Windows' own C# compiler (.NET Framework 4).
$src = (Get-Content "desktop\portable\HighbridgePortable.cs" -Raw) -replace '@PACKAGE_VERSION@', $pkg
Set-Content "$root\Other\Source\HighbridgePortable.cs" $src -Encoding UTF8
$csc = "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
& $csc /nologo /target:winexe /optimize+ "/out:$root\HighbridgePortable.exe" "/win32icon:desktop\portable\AppInfo\appicon.ico" /reference:System.Windows.Forms.dll "$root\Other\Source\HighbridgePortable.cs"
if ($LASTEXITCODE -ne 0) { throw "The launcher didn't compile" }
Copy-Item "LICENSE" "$root\Other\Source\License.txt"
Copy-Item "desktop\portable\HighbridgePortable.nsi" "$root\Other\Source\"
Set-Content "$root\Other\Source\Readme.txt" "Highbridge Portable $Version. Source code: https://github.com/Kabifff/Highbridge (GPL-3.0-or-later). The launcher's source is HighbridgePortable.cs; the installer's is HighbridgePortable.nsi."

# Zip of the folder.
Compress-Archive -Path $root -DestinationPath "$Out\Highbridge-portable.zip" -CompressionLevel Optimal -Force

# The .paf.exe installer, made with NSIS.
$makensis = "${env:ProgramFiles(x86)}\NSIS\makensis.exe"
if (!(Test-Path $makensis)) { choco install nsis -y --no-progress | Out-Null }
if (!(Test-Path $makensis)) { $makensis = (Get-Command makensis -ErrorAction Stop).Source }
$stageAbs = (Resolve-Path $stage).Path
Push-Location "desktop\portable"
& $makensis /V2 "/DVERSION=$pkg" "/DDISPLAY=$Version" "/DSTAGE=$stageAbs" HighbridgePortable.nsi
$rc = $LASTEXITCODE
Pop-Location
if ($rc -ne 0) { throw "makensis failed" }
Move-Item "desktop\portable\HighbridgePortable.paf.exe" "$Out\HighbridgePortable.paf.exe" -Force
Get-ChildItem $Out
