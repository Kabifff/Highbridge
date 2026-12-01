; SPDX-License-Identifier: GPL-3.0-or-later
; Highbridge Portable installer (.paf.exe) in PortableApps.com Format.
; The PortableApps.com Platform runs it with /DESTINATION=<its PortableApps folder>\ ; run by hand it asks where to put it.
; Built by the release workflow:  makensis /DVERSION=1.2.3.0 /DDISPLAY=1.2.3 /DSTAGE=<folder holding HighbridgePortable> HighbridgePortable.nsi
Unicode true
SetCompressor /SOLID lzma
RequestExecutionLevel user
!include "FileFunc.nsh"
!include "LogicLib.nsh"

Name "Highbridge Portable"
Caption "Highbridge Portable ${DISPLAY}"
OutFile "HighbridgePortable.paf.exe"
Icon "AppInfo\appicon.ico"
InstallDir "$DESKTOP\HighbridgePortable"
BrandingText "Highbridge Portable ${DISPLAY}"
VIProductVersion "${VERSION}"
VIAddVersionKey "ProductName" "Highbridge Portable"
VIAddVersionKey "FileDescription" "Highbridge Portable installer"
VIAddVersionKey "CompanyName" "Kabifff & Highbridge contributors"
VIAddVersionKey "LegalCopyright" "GPL-3.0-or-later"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${DISPLAY}"

DirText "Highbridge Portable goes into its own folder (HighbridgePortable). Pick where, for example your USB drive or its PortableApps folder. Updating keeps your Data folder."
Page directory
Page instfiles

Function .onInit
  ${GetParameters} $R0
  ClearErrors
  ${GetOptions} $R0 "/DESTINATION=" $R1
  ${IfNot} ${Errors}
    StrCpy $R2 $R1 1 -1
    ${If} $R2 != "\"
      StrCpy $R1 "$R1\"
    ${EndIf}
    StrCpy $INSTDIR "$R1HighbridgePortable"
  ${EndIf}
FunctionEnd

Section "Highbridge Portable"
  ; Always install into a folder named HighbridgePortable.
  StrCpy $R3 $INSTDIR 18 -18
  ${If} $R3 != "HighbridgePortable"
    StrCpy $INSTDIR "$INSTDIR\HighbridgePortable"
  ${EndIf}
  ; Remove the old program files so nothing stale is left; Data (settings, messages) is never touched.
  RMDir /r "$INSTDIR\App\Highbridge"
  SetOutPath "$INSTDIR"
  File /r "${STAGE}\HighbridgePortable\*.*"
SectionEnd
