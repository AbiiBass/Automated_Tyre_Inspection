; Inno Setup script - builds the one-file installer.
; AppId must NEVER change between versions (lets new installers upgrade old ones).
#define MyAppName "SMRT Fleet Inspection"
#define MyAppVersion "1.1.1"
#define MyAppExe "SMRTFleetInspection.exe"

[Setup]
AppId={{F28B3BF8-198D-423F-B4C1-F379C7484C07}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher=SMRT
DefaultDirName={autopf}\SMRT Fleet Inspection
DefaultGroupName={#MyAppName}
PrivilegesRequired=lowest
OutputDir=installer_output
OutputBaseFilename=SMRT_Fleet_Inspection_Setup
SetupIconFile=app.ico
UninstallDisplayIcon={app}\{#MyAppExe}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
DisableProgramGroupPage=yes

[Tasks]
Name: "desktopicon"; Description: "Create a &desktop shortcut"; GroupDescription: "Shortcuts:"

[Files]
Source: "dist\SMRTFleetInspection\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion
; Database / storage settings, read by the app from next to the exe
Source: ".env.local"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExe}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExe}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#MyAppExe}"; Description: "Launch {#MyAppName}"; Flags: nowait postinstall skipifsilent
