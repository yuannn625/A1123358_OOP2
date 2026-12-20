@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul

if not exist "out\server\TaskServer.class" (
  call "%~dp0compile.bat"
  if errorlevel 1 exit /b 1
)

java -cp out server.TaskServer %*
exit /b %errorlevel%
