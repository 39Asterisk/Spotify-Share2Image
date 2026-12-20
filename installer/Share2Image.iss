; 安装到当前用户的应用目录，图形界面和命令行共用同一套 Java 运行库。
[Setup]
AppId={{98C075AE-B15F-4772-9B16-1C848CC7B762}
AppName=Share2Image
AppVersion=1.0.0-Release
VersionInfoVersion=1.0.0.0
VersionInfoProductVersion=1.0.0.0
VersionInfoTextVersion={#SetupSetting("AppVersion")}
VersionInfoProductTextVersion={#SetupSetting("AppVersion")}
DefaultDirName={localappdata}\Programs\Share2Image
UsePreviousAppDir=no
DisableDirPage=yes
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
ChangesEnvironment=yes
WizardStyle=modern
Compression=lzma2/fast
SolidCompression=yes
OutputDir=..\dist
OutputBaseFilename=Share2Image-Setup
SetupIconFile=..\windows\packaging\Share2Image.ico
UninstallDisplayIcon={app}\Share2Image.exe
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "chinesesimp"; MessagesFile: "..\.tools\installer\ChineseSimplified.isl"

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式"; Flags: unchecked
Name: "addpath"; Description: "将 ssti 命令添加到当前用户的 PATH（新开终端生效）"

[InstallDelete]
; 从依赖系统框架的旧版升级时，仅移除已经废弃的私有引导库。
Type: files; Name: "{app}\app\Microsoft.WindowsAppRuntime.Bootstrap.dll"

[Files]
; 打包脚本从构建清单生成逐个文件的来源与安装路径，避免夹带试用时留下的图片等文件。
#include ImageFiles
Source: "..\LICENSE"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\licenses\*"; DestDir: "{app}\licenses"; Flags: ignoreversion recursesubdirs

[Icons]
Name: "{userprograms}\Share2Image"; Filename: "{app}\Share2Image.exe"
Name: "{userdesktop}\Share2Image"; Filename: "{app}\Share2Image.exe"; Tasks: desktopicon

[Code]
const
  OwnerKey = 'Software\Share2Image\Installer';
  Marker = 'AddedPath';
  EnvironmentKey = 'Environment';

// 比较前去掉可选的引号、末尾反斜杠及外部空格，写回时仍保留其他条目的原始文字。
function ComparablePath(Value: String): String;
begin
  Result := RemoveBackslashUnlessRoot(RemoveQuotes(Trim(Value)));
end;

// 查找完整的一项，不能把 Share2Image-old 之类的相似目录当成应用目录。
// 找到时生成只删除这一项的副本，调用者可以用它卸载，也可以只用返回值判断是否重复。
function FindEntry(Value, Folder: String; var Without: String): Boolean;
var
  First, Last, Index: Integer;
  Segment: String;
begin
  Result := False;
  Without := Value;
  First := 1;
  for Index := 1 to Length(Value) + 1 do
  begin
    if (Index > Length(Value)) or (Value[Index] = ';') then
    begin
      Segment := Copy(Value, First, Index - First);
      if (Segment <> '') and (CompareText(ComparablePath(Segment), ComparablePath(Folder)) = 0) then
      begin
        // 有后项时去掉后方分号，末项则去掉前方分号，保留相邻目录之间的分隔。
        Last := Index;
        if Index > Length(Value) then
        begin
          Last := Index - 1;
          if First > 1 then First := First - 1;
        end;
        Delete(Without, First, Last - First + 1);
        Result := True;
        Exit;
      end;
      First := Index + 1;
    end;
  end;
end;

// PATH 不存在时可以新建。若原值存在但读取失败，必须停止，避免覆盖用户已有的环境变量。
function ReadUserPath(var Value: String): Boolean;
begin
  Value := '';
  Result := (not RegValueExists(HKCU, EnvironmentKey, 'Path')) or
    RegQueryStringValue(HKCU, EnvironmentKey, 'Path', Value);
end;

// 只在用户选择此任务时追加目录，先记下归属。更新安装时发现同一目录就直接返回。
function AddCommand(Folder: String): Boolean;
var
  Value, Unused: String;
begin
  Result := False;
  if (Pos(';', Folder) > 0) or (not ReadUserPath(Value)) then Exit;
  if FindEntry(Value, Folder, Unused) then
  begin
    Result := True;
    Exit;
  end;
  if (Value <> '') and (Copy(Value, Length(Value), 1) <> ';') then Value := Value + ';';
  if not RegWriteStringValue(HKCU, OwnerKey, Marker, Folder) then Exit;
  Result := RegWriteExpandStringValue(HKCU, EnvironmentKey, 'Path', Value + Folder);
  if not Result then RegDeleteValue(HKCU, OwnerKey, Marker);
end;

// 只有安装器曾经添加过本目录时才清理。若用户之后添加了其他目录，这些目录原样保留。
procedure RemoveCommand(Folder: String);
var
  Added, Value, Updated: String;
begin
  if not RegQueryStringValue(HKCU, OwnerKey, Marker, Added) then Exit;
  if CompareText(Added, Folder) <> 0 then Exit;
  if not ReadUserPath(Value) then Exit;
  if FindEntry(Value, Folder, Updated) then
  begin
    if not RegWriteExpandStringValue(HKCU, EnvironmentKey, 'Path', Updated) then
    begin
      Log('无法清理用户 PATH 中的 Share2Image 目录。');
      Exit;
    end;
  end;
  RegDeleteValue(HKCU, OwnerKey, Marker);
  RegDeleteKeyIfEmpty(HKCU, OwnerKey);
end;

// 文件全部复制完成后再注册命令。写入失败只提示用户，图形程序和绝对路径调用仍可使用。
procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep <> ssPostInstall then Exit;
  if WizardIsTaskSelected('addpath') then
  begin
    if not AddCommand(ExpandConstant('{app}')) then
      SuppressibleMsgBox('无法更新当前用户的 PATH。仍可直接运行 ' +
        ExpandConstant('{app}\ssti.exe') + '。', mbInformation, MB_OK, IDOK);
  end
  else RemoveCommand(ExpandConstant('{app}'));
end;

// 在卸载完成时移除命令，用户以前导出的 PNG 和个人设置都不删除。
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then RemoveCommand(ExpandConstant('{app}'));
end;
