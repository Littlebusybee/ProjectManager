; ProjectManager - Windows installer script (Inno Setup 6.5+)
; Build:  ISCC.exe ProjectManager.iss   (or run build.ps1)
; Output: ..\..\..\dist\ProjectManager-Setup-<version><OutputSuffix>.exe
; This file is the shared body. A tiny variant file next to it may override MyAppURL and OutputSuffix
; to produce a build for another hosting mirror:
;   ProjectManager.iss         - default build, project links point at the GitHub repository
;   ProjectManager-<name>.iss  - same installer, other links, output name ends with -<name>
; Everything else (AppId, paths, service name, wizard) is identical, so any build upgrades any other.

#ifndef MyAppURL
  #define MyAppURL "https://github.com/Littlebusybee/ProjectManager"
#endif
#ifndef OutputSuffix
  #define OutputSuffix ""
#endif

#define MyAppName "ProjectManager"
; build.ps1 passes /DMyAppVersion=<pom version>; the fallback only matters for a bare ISCC call
#ifndef MyAppVersion
  #define MyAppVersion "1.2.6"
#endif
#define MyAppPublisher "Littlebusybee"
#define MyAppId "{{8F3B1C2E-4A55-4C1D-9A7E-2B6C1D9F0A31}"

[Setup]
#pragma message "Project links: " + MyAppURL + "   output suffix: '" + OutputSuffix + "'"
AppId={#MyAppId}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}
AppUpdatesURL={#MyAppURL}
VersionInfoVersion={#MyAppVersion}.0
VersionInfoDescription=ProjectManager Setup
DefaultDirName={autopf}\ProjectManager
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=admin
OutputDir=..\..\..\dist
OutputBaseFilename=ProjectManager-Setup-{#MyAppVersion}{#OutputSuffix}
SetupIconFile=app.ico
UninstallDisplayIcon={app}\app.ico
UninstallDisplayName={#MyAppName} {#MyAppVersion}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
CloseApplications=no

[Languages]
Name: "chinesesimplified"; MessagesFile: "compiler:Languages\ChineseSimplified.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
RegisteringService=Registering the background service and starting it (about 30 seconds)...
chinesesimplified.RegisteringService=正在注册后台服务并启动（约 30 秒）...

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: checkedonce

[Files]
Source: "stage\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "app.ico"; DestDir: "{app}"; Flags: ignoreversion
Source: "setup-service.ps1"; DestDir: "{app}"; Flags: ignoreversion
Source: "uninstall-service.ps1"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\{#MyAppName}"; Filename: "http://127.0.0.1:{code:GetPort}"; IconFilename: "{app}\app.ico"
Name: "{group}\{cm:UninstallProgram,{#MyAppName}}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "http://127.0.0.1:{code:GetPort}"; IconFilename: "{app}\app.ico"; Tasks: desktopicon

[Run]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "{code:GetSetupArgs}"; StatusMsg: "{cm:RegisteringService}"; Flags: runhidden waituntilterminated
Filename: "http://127.0.0.1:{code:GetPort}"; Description: "{cm:LaunchProgram,{#StringChange(MyAppName, '&', '&&')}}"; Flags: postinstall shellexec nowait

[UninstallRun]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\uninstall-service.ps1"" -TaskName ProjectManager"; Flags: runhidden waituntilterminated; RunOnceId: "StopProjectManager"

[Code]
var
  PortPage: TInputQueryWizardPage;
  PwdPage: TInputQueryWizardPage;
  PortStr: String;
  SkipPwd: Boolean;

{ One script serves both audiences: Chinese systems get Chinese wizard text, everything else gets English. }
function Txt(const En, Zh: String): String;
begin
  if ActiveLanguage = 'chinesesimplified' then
    Result := Zh
  else
    Result := En;
end;

function ExistingData: Boolean;
begin
  Result := FileExists(ExpandConstant('{commonappdata}\ProjectManager\data\prjmngbom.db'));
end;

{ Passwords are limited to printable ASCII so the value survives every encoding step unchanged. }
function IsAsciiPassword(const S: String): Boolean;
var
  i: Integer;
  c: Integer;
begin
  Result := True;
  for i := 1 to Length(S) do
  begin
    c := Ord(S[i]);
    if (c < 33) or (c > 126) then
    begin
      Result := False;
      Exit;
    end;
  end;
end;

procedure InitializeWizard;
begin
  PortPage := CreateInputQueryPage(wpSelectDir,
    Txt('Service port', '服务端口'), Txt('Choose the port the service listens on', '选择服务监听的端口'),
    Txt('The program runs as a Windows background service and is used through a browser. Default is 8080; if that port is taken, pick another such as 8090.',
        '程序作为 Windows 后台服务常驻运行，通过浏览器访问。默认 8080；如果该端口已被占用，请改成 8090 等其他端口。'));
  PortPage.Add(Txt('Port:', '端口:'), False);
  PortPage.Values[0] := '8080';

  PwdPage := CreateInputQueryPage(PortPage.ID,
    Txt('Administrator password', '管理员密码'), Txt('Set the administrator sign-in password', '设置管理员登录密码'),
    Txt('The account admin will be created with this password, at least 8 characters. Use it to sign in right after installation.',
        '将创建管理员账号 admin，密码至少 8 位。安装完成后立即使用该密码登录。'));
  PwdPage.Add(Txt('Password:', '密码:'), True);
  PwdPage.Add(Txt('Confirm password:', '确认密码:'), True);
  PwdPage.Edits[0].Password := True;
  PwdPage.Edits[1].Password := True;
end;

function NextButtonClick(CurPageID: Integer): Boolean;
var
  p: Integer;
begin
  Result := True;
  if CurPageID = PortPage.ID then
  begin
    p := StrToIntDef(Trim(PortPage.Values[0]), 0);
    if (p < 1024) or (p > 65535) then
    begin
      MsgBox(Txt('The port must be an integer between 1024 and 65535.', '端口必须是 1024 到 65535 之间的整数。'), mbError, MB_OK);
      Result := False;
      Exit;
    end;
    PortStr := IntToStr(p);
    SkipPwd := ExistingData;
    if SkipPwd then
      PwdPage.SubCaptionLabel.Caption :=
        Txt('Existing data found (' + ExpandConstant('{commonappdata}\ProjectManager') +
            '); the current password is kept, an upgrade never resets it.',
            '检测到已有数据（' + ExpandConstant('{commonappdata}\ProjectManager') +
            '），将保留现有密码，升级安装不会重置。');
  end
  else if (CurPageID = PwdPage.ID) and (not SkipPwd) then
  begin
    if (Length(PwdPage.Values[0]) < 8) or (Length(PwdPage.Values[0]) > 64) then
    begin
      MsgBox(Txt('The password must be 8 to 64 characters long.', '密码长度需在 8 到 64 位之间。'), mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if not IsAsciiPassword(PwdPage.Values[0]) then
    begin
      MsgBox(Txt('The password may only contain English letters, digits and ASCII punctuation (no Chinese characters or spaces).',
                 '密码只能使用英文字母、数字和英文标点（不支持中文或空格）。'), mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if PwdPage.Values[0] <> PwdPage.Values[1] then
    begin
      MsgBox(Txt('The two passwords do not match.', '两次输入的密码不一致。'), mbError, MB_OK);
      Result := False;
      Exit;
    end;
  end;
end;

function GetPort(Param: String): String;
begin
  if PortStr = '' then
    Result := '8080'
  else
    Result := PortStr;
end;

function GetSetupArgs(Param: String): String;
var
  pwdFile: String;
begin
  if (not SkipPwd) and (PwdPage <> nil) then
  begin
    pwdFile := ExpandConstant('{tmp}\pmb-pwd.txt');
    SaveStringToFile(pwdFile, PwdPage.Values[0], False);
  end
  else
    pwdFile := '';

  Result :=
    '-NoProfile -ExecutionPolicy Bypass -File "' + ExpandConstant('{app}\setup-service.ps1') + '"' +
    ' -AppDir "' + ExpandConstant('{app}') + '"' +
    ' -DataDir "' + ExpandConstant('{commonappdata}\ProjectManager') + '"' +
    ' -Port ' + GetPort('') +
    ' -PassFile "' + pwdFile + '"';
end;

procedure CurPageChanged(CurPageID: Integer);
var
  msg: String;
begin
  if CurPageID = wpFinished then
  begin
    msg := Txt('ProjectManager is installed and registered as a Windows service that starts at boot.',
               'ProjectManager 已安装完成，并已注册为开机自启的 Windows 服务。') + #13#10#13#10 +
           Txt('Address: ', '访问地址：') + 'http://127.0.0.1:' + GetPort('') + #13#10 +
           Txt('Account: ', '管理员账号：') + 'admin' + #13#10 +
           Txt('Password: ', '登录密码：');
    if SkipPwd then
      msg := msg + Txt('the existing one (old data detected)', '沿用原有密码（已检测到旧数据）')
    else
      msg := msg + Txt('the one you set during setup', '你在安装时设置的密码');
    msg := msg + #13#10#13#10 + Txt('Data and logs: ', '数据与日志：') +
           ExpandConstant('{commonappdata}\ProjectManager');
    WizardForm.FinishedLabel.Caption := msg;
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
  begin
    if MsgBox(Txt('Also delete the program data (database and logs)?', '是否同时删除程序数据（数据库与日志）？') + #13#10 +
              ExpandConstant('{commonappdata}\ProjectManager'), mbConfirmation, MB_YESNO) = IDYES then
      DelTree(ExpandConstant('{commonappdata}\ProjectManager'), True, True, True);
  end;
end;
