@echo off
rem 本机快速启动（Windows）。首次使用前先构建：mvn -DskipTests package
setlocal
cd /d "%~dp0"

if not exist "target\pmb.jar" (
  echo [错误] 未找到 target\pmb.jar，请先执行：mvn -DskipTests package
  pause
  exit /b 1
)

if "%PMB_PORT%"=="" set PMB_PORT=8080
if "%PMB_DATA_DIR%"=="" set PMB_DATA_DIR=%~dp0data
if "%PMB_DEMO%"=="" set PMB_DEMO=true

echo 启动中... 浏览器访问 http://127.0.0.1:%PMB_PORT%
echo 默认账号 admin / admin123（首次登录会要求改密码）
echo 关闭本窗口即停止服务。
java -Xmx320m -Dfile.encoding=UTF-8 -jar "target\pmb.jar"

pause