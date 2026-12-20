@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul

if not exist "out" mkdir "out"

javac --release 17 -Xlint:all -encoding UTF-8 -d out ^
  shared\Task.java shared\Command.java shared\Message.java ^
  client\TaskEventListener.java client\NetworkClient.java ^
  server\TaskStorage.java server\TaskService.java ^
  server\CommandExecutionResult.java server\CommandHandler.java ^
  server\CommandDispatcher.java server\TaskServer.java ^
  ui\LoginFrame.java ui\MainFrame.java ui\TaskDialog.java

if errorlevel 1 (
  echo.
  echo 編譯失敗，請查看上方錯誤訊息。
  exit /b 1
)

echo 編譯成功：Java 17 目標檔已輸出至 out\
exit /b 0
