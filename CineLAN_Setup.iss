; Fixed AppId guarantees seamless IN-PLACE UPGRADE without uninstalling the previous version!
[Setup]
AppId={{8C4E9F2A-7B31-4D56-9A2F-C1E8B7A6D410}
AppName=CineLAN Server
AppVersion=1.2.1
DefaultDirName={localappdata}\CineLAN\app
UsePreviousAppDir=yes
CloseApplications=yes
DefaultGroupName=CineLAN Server
OutputBaseFilename=CineLAN_Setup
Compression=lzma2
SolidCompression=yes
PrivilegesRequired=lowest

[Files]
Source: "server\dist\CineLAN_Server\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\CineLAN Server"; Filename: "{app}\CineLAN_Server.exe"
Name: "{autodesktop}\CineLAN Server"; Filename: "{app}\CineLAN_Server.exe"

[Run]
Filename: "{app}\CineLAN_Server.exe"; Description: "Launch CineLAN Server v1.2.0"; Flags: nowait postinstall skipifsilent
