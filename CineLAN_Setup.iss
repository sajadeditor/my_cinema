#define MyAppName "My Movie"
#define MyAppVersion "2.0.0"
#define MyAppPublisher "My Movie"
#define MyAppExeName "MyMovie_Server.exe"

[Setup]
; Fixed AppId so future upgrades install in-place without uninstalling
AppId={{8C4E9F2A-7B31-4D56-9A2F-C1E8B7A6D410}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={localappdata}\MyMovie\app
DefaultGroupName={#MyAppName}
OutputBaseFilename=MyMovie_Setup
SetupIconFile=assets\my_movie.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
PrivilegesRequired=lowest

[Files]
Source: "server\dist\MyMovie_Server\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; IconFilename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; IconFilename: "{app}\{#MyAppExeName}"

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "Launch {#MyAppName}"; Flags: nowait postinstall skipifsilent
