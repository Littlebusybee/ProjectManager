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

; This package is the server side only, and the wizard says so on every page that names the product.
#ifndef MyAppRole
  #define MyAppRole "Server"
#endif
#ifndef MySetupWord
  #define MySetupWord "Setup"
#endif

#define MyAppName "ProjectManager"
; build.ps1 passes /DMyAppVersion=<pom version>; the fallback only matters for a bare ISCC call
#ifndef MyAppVersion
  #define MyAppVersion "1.2.7"
#endif
#define MyAppPublisher "Littlebusybee"
#define MyAppId "{{8F3B1C2E-4A55-4C1D-9A7E-2B6C1D9F0A31}"

; One line shown next to the program in "Apps & features": this package is the server side only.
#ifndef MyAppComments
  #define MyAppComments "Server side: installs as a Windows background service, used from a browser."
#endif

[Setup]
#pragma message "Project links: " + MyAppURL + "   output suffix: '" + OutputSuffix + "'"
AppId={#MyAppId}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppRole} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
AppComments={#MyAppComments}
AppPublisherURL={#MyAppURL}
AppSupportURL={#MyAppURL}
AppUpdatesURL={#MyAppURL}
VersionInfoVersion={#MyAppVersion}.0
VersionInfoDescription={#MyAppName} {#MyAppRole} - {#MySetupWord}
DefaultDirName={autopf}\ProjectManager
DefaultGroupName={#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=admin
OutputDir=..\..\..\dist
OutputBaseFilename=ProjectManager-Setup-{#MyAppVersion}{#OutputSuffix}
SetupIconFile=app.ico
UninstallDisplayIcon={app}\app.ico
UninstallDisplayName={#MyAppName} {#MyAppRole} {#MyAppVersion}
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

[Messages]
; The window title names this package for what it is: the server side. %1 is the product name with its version.
SetupWindowTitle={#MySetupWord} - %1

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
Source: "stop-instance.ps1"; DestDir: "{app}"; Flags: ignoreversion
Source: "stop-instance.ps1"; DestDir: "{tmp}"; Flags: dontcopy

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
  HasData: Boolean;
  KeepPwd: Boolean;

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

{ Passwords may not contain spaces or control characters; letters, digits, punctuation and Chinese are all fine.
  The value is handed to the service as a UTF-8 file, so nothing is lost on the way. }
function IsAcceptablePassword(const S: String): Boolean;
var
  i: Integer;
begin
  Result := True;
  for i := 1 to Length(S) do
  begin
    if Ord(S[i]) < 33 then
    begin
      Result := False;
      Exit;
    end;
  end;
end;

{ A running instance keeps pmb.jar open; without stopping it first, every reinstall or upgrade
  fails while copying files with "DeleteFile failed; code 32" (the file is in use by another program). }
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  rc: Integer;
  script: String;
begin
  Result := '';
  NeedsRestart := False;
  ExtractTemporaryFile('stop-instance.ps1');
  script := ExpandConstant('{tmp}\stop-instance.ps1');
  if not FileExists(script) then
  begin
    Result := Txt('The setup package is incomplete: stop-instance.ps1 is missing.',
                  '安装包内容不完整：缺少 stop-instance.ps1。');
    Exit;
  end;
  if (not Exec(ExpandConstant('{sys}\WindowsPowerShell\v1.0\powershell.exe'),
               '-NoProfile -ExecutionPolicy Bypass -File "' + script + '" -AppDir "' +
               ExpandConstant('{app}') + '" -TaskName ProjectManager',
               '', SW_HIDE, ewWaitUntilTerminated, rc)) or (rc <> 0) then
    Result := Txt('ProjectManager is still running, so its files cannot be replaced. End the ProjectManager task in Task Scheduler, then run setup again.',
                  'ProjectManager 仍在运行，程序文件无法替换。请先在“任务计划程序”中结束 ProjectManager 任务，再重新运行安装程序。');
end;

procedure InitializeWizard;
begin
  WizardForm.WelcomeLabel2.Caption :=
    Txt('This is the server side. Setup installs ProjectManager as a Windows background service on this computer; ' +
        'you and the people on your network use it from a browser, and nothing has to be installed on their machines.',
        '本安装包是服务端。安装后 ProjectManager 作为 Windows 后台服务运行在这台电脑上，' +
        '你和局域网内的其他人都用浏览器访问，使用它的电脑不需要再安装任何东西。');

  PortPage := CreateInputQueryPage(wpSelectDir,
    Txt('Service port', '服务端口'), Txt('Choose the port the service listens on', '选择服务监听的端口'),
    Txt('The program runs as a Windows background service and is used through a browser. Default is 8080; if that port is taken, pick another such as 8090.',
        '程序作为 Windows 后台服务常驻运行，通过浏览器访问。默认 8080；如果该端口已被占用，请改成 8090 等其他端口。'));
  PortPage.Add(Txt('Port:', '端口:'), False);
  PortPage.Values[0] := '8080';

  HasData := ExistingData;

  PwdPage := CreateInputQueryPage(PortPage.ID,
    Txt('Administrator password', '管理员密码'),
    Txt('Set the administrator sign-in password', '设置管理员登录密码'),
    Txt('The account admin will be created with this password, at least 8 characters. Use it to sign in right after installation.',
        '将创建管理员账号 admin，密码至少 8 位。安装完成后立即使用该密码登录。'));
  if HasData then
  begin
    PwdPage.SubCaptionLabel.Caption :=
      Txt('Data from an earlier installation was found in ' + ExpandConstant('{commonappdata}\ProjectManager') +
          '. The current administrator password keeps working: leave both fields empty and nothing about signing in changes. ' +
          'Fill them in to replace it. The database and the logs are kept either way, never deleted or overwritten.',
          '检测到已有数据（' + ExpandConstant('{commonappdata}\ProjectManager') +
          '）。现有管理员密码默认继续使用：两处都留空，登录方式保持原样；要更换密码，就在下面填写新密码。' +
          '无论是否改密码，数据库与日志都保留，既不删除也不覆盖。');
    PwdPage.Add(Txt('New password (leave empty to keep the current one):', '新密码（留空则沿用原密码）：'), True);
    PwdPage.Add(Txt('Confirm new password:', '确认新密码：'), True);
  end
  else
  begin
    PwdPage.Add(Txt('Password:', '密码:'), True);
    PwdPage.Add(Txt('Confirm password:', '确认密码:'), True);
  end;
  PwdPage.Edits[0].Password := True;
  PwdPage.Edits[1].Password := True;
end;

function NextButtonClick(CurPageID: Integer): Boolean;
var
  p: Integer;
  pwd, pwd2: String;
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
  end
  else if CurPageID = PwdPage.ID then
  begin
    pwd := Trim(PwdPage.Values[0]);
    pwd2 := Trim(PwdPage.Values[1]);

    { An upgrade with both fields empty keeps the password that is already in the database. }
    if (pwd = '') and (pwd2 = '') then
    begin
      if HasData then
        KeepPwd := True
      else
      begin
        MsgBox(Txt('Please set the administrator password.', '请设置管理员密码。'), mbError, MB_OK);
        Result := False;
      end;
      Exit;
    end;

    KeepPwd := False;
    if (Length(pwd) < 8) or (Length(pwd) > 64) then
    begin
      MsgBox(Txt('The password must be 8 to 64 characters long.', '密码长度需在 8 到 64 位之间。'), mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if not IsAcceptablePassword(pwd) then
    begin
      MsgBox(Txt('The password may not contain spaces or control characters.',
                 '密码不能包含空格或控制字符。'), mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if pwd <> pwd2 then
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
  if (not KeepPwd) and (PwdPage <> nil) and (Trim(PwdPage.Values[0]) <> '') then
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
    msg := Txt('ProjectManager (server side) is installed and registered as a Windows service that starts at boot.',
               'ProjectManager 服务端已安装完成，并已注册为开机自启的 Windows 服务。') + #13#10#13#10 +
           Txt('Address: ', '访问地址：') + 'http://127.0.0.1:' + GetPort('') + #13#10 +
           Txt('Account: ', '管理员账号：') + 'admin' + #13#10 +
           Txt('Password: ', '登录密码：');
    if KeepPwd then
      msg := msg + Txt('unchanged, the one you already use', '沿用原有密码（未改动）')
    else
      msg := msg + Txt('the one you set during setup', '你在安装时设置的密码');
    msg := msg + #13#10#13#10 + Txt('Data and logs: ', '数据与日志：') +
           ExpandConstant('{commonappdata}\ProjectManager') + #13#10 +
           Txt('The database lives here and stays through installations and upgrades.',
               '数据库保存在这里，覆盖安装与版本升级都不会删除它。');
    WizardForm.FinishedLabel.Caption := msg;
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then
  begin
    if MsgBox(Txt('Also delete the program data (database and logs)? This cannot be undone; the default keeps it.',
                  '是否同时删除程序数据（数据库与日志）？删除后无法恢复，默认保留。') + #13#10 +
              ExpandConstant('{commonappdata}\ProjectManager'), mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES then
      DelTree(ExpandConstant('{commonappdata}\ProjectManager'), True, True, True);
  end;
end;
