; Revibe per-user Windows installer.
; Build the app image first:
;   ./gradlew :desktopApp:createDistributable
; Then compile with:
;   ISCC.exe /DAppVersion=1.0.0 Revibe.iss

#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif

; Overridable so a clean verification install can use its own AppId and
; directory without touching an existing Revibe installation.
#ifndef AppId
  #define AppId "{{96ABEE54-A741-4118-B1CD-23080DB60D33}"
#endif

#ifndef DefaultDirName
  #define DefaultDirName "{localappdata}\Programs\Revibe"
#endif

#ifndef SourceDir
  #define SourceDir "..\build\compose\binaries\main\app\Revibe"
#endif

#ifndef OutputDir
  #define OutputDir "..\build\installer"
#endif

#ifndef OutputBaseFilename
  #define OutputBaseFilename "Revibe-" + AppVersion + "-Setup"
#endif

[Setup]
AppId={#AppId}
AppName=ReVibe
AppVersion={#AppVersion}
AppVerName=ReVibe {#AppVersion}
AppPublisher=Revibe
AppPublisherURL=https://github.com/thedutchman33/revibe
AppSupportURL=https://github.com/thedutchman33/revibe/issues
AppUpdatesURL=https://github.com/thedutchman33/revibe/releases
DefaultDirName={#DefaultDirName}
DefaultGroupName=ReVibe
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#OutputDir}
OutputBaseFilename={#OutputBaseFilename}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
SetupIconFile=..\icons\revibe.ico
UninstallDisplayName=ReVibe
UninstallDisplayIcon={app}\Revibe.exe
CloseApplications=yes
RestartApplications=no
SetupLogging=yes
VersionInfoVersion={#AppVersion}
VersionInfoDescription=ReVibe installer
VersionInfoProductName=ReVibe
VersionInfoProductVersion={#AppVersion}
VersionInfoCompany=Revibe

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
; The running app sets the same AppUserModelID so Windows keeps the Revibe
; taskbar icon and pinning instead of grouping it under a generic JVM icon.
Name: "{autoprograms}\ReVibe"; Filename: "{app}\Revibe.exe"; WorkingDir: "{app}"; AppUserModelID: "Revibe.Desktop"
Name: "{autodesktop}\ReVibe"; Filename: "{app}\Revibe.exe"; WorkingDir: "{app}"; Tasks: desktopicon; AppUserModelID: "Revibe.Desktop"

[Run]
Filename: "{app}\Revibe.exe"; Description: "{cm:LaunchProgram,ReVibe}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
; JNativeHook and other libraries can extract files beside the app at runtime.
Type: filesandordirs; Name: "{app}"
