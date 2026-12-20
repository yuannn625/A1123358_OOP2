# Demo 操作與測試清單

## Demo 前準備

1. 在專案根目錄執行 `compile.bat`，確認顯示編譯成功。
2. 備份 `data/tasks.dat`；若要乾淨展示，請由組員手動將既有資料移到備份位置，不要在啟動腳本內自動刪除。
3. 執行 `run-server.bat`，確認 Port 5000 啟動。
4. 執行三次 `run-client.bat`，分別輸入三個不同中英文姓名。

不使用批次檔時，可在專案根目錄執行：

```bat
javac --release 17 -Xlint:all -encoding UTF-8 -d out shared\Task.java shared\Command.java shared\Message.java client\TaskEventListener.java client\NetworkClient.java server\TaskStorage.java server\TaskService.java server\CommandExecutionResult.java server\CommandHandler.java server\CommandDispatcher.java server\TaskServer.java ui\LoginFrame.java ui\MainFrame.java ui\TaskDialog.java
java -cp out server.TaskServer
java -cp out ui.LoginFrame
```

重新執行自動測試時，先把四個測試來源一併編譯，再執行三個入口：

```bat
javac --release 17 -Xlint:all -encoding UTF-8 -cp out -d out tests\MockTaskServer.java tests\NetworkClientTest.java tests\FullSystemIntegrationTest.java tests\GuiSmokeTest.java
java -ea -cp out tests.NetworkClientTest
java -ea -cp out tests.FullSystemIntegrationTest
java -ea -cp out tests.GuiSmokeTest
```

`FullSystemIntegrationTest` 使用作業系統暫存資料夾，不會讀寫正式 `data/tasks.dat`。

## 建議展示順序

- [ ] 三個 Client 完成登入並顯示同一份 Server 清單。
- [ ] 嘗試第四個 Client 使用相同姓名（英文可換大小寫），展示重複登入拒絕。
- [ ] Client A 新增任務，填自由文字負責人，展示 B、C 自動同步。
- [ ] Client B 編輯內容並切換為「進行中」，展示三方同步與版本增加。
- [ ] 使用「我的任務」、關鍵字與狀態篩選，說明 JTable 使用 view/model 索引轉換。
- [ ] 將任務改為「已完成」，展示各狀態數量與完成率更新。
- [ ] 先在 B、C 同時開啟同一任務編輯窗；B 先儲存，C 再儲存，展示 VERSION_CONFLICT，C 不會自動覆蓋。
- [ ] Client C 刪除任務，展示 A、B 自動移除。
- [ ] 關閉 Server，展示 Client 標示斷線、保留可能過期清單並停用異動。
- [ ] 重新啟動 Server，按「重新連線」，展示完整清單及 Task.version 仍保留。
- [ ] 程式碼講解 Command Pattern：`CommandHandler`、`CommandDispatcher` Concrete Commands、`TaskService`。
- [ ] 程式碼講解 Observer Pattern：`NetworkClient`、`TaskEventListener`、`LoginFrame` / `MainFrame`。

## 版本衝突操作細節

1. B、C 都選同一筆 version N 任務並打開編輯視窗。
2. B 儲存成功，Server 正式版本變成 N+1。
3. C 的視窗仍保留開啟時的 version N，按儲存。
4. Server 回 VERSION_CONFLICT；GUI 顯示提示並重新整理，不會自動重送。

## 三台 Windows 電腦 LAN 測試

1. 三台電腦連上同一個可信任區域網路，版本相同且都先以 `compile.bat` 編譯。
2. Server 電腦在 CMD 執行 `ipconfig`，找到目前網卡的 IPv4（不要使用 127.0.0.1）。
3. Server 執行 `run-server.bat`，確認 Port 5000。
4. Client 登入畫面輸入 Server IPv4、5000 與不同姓名。
5. 若失敗，依序確認：Server 程式仍在執行、IP 是否抄對、三台是否同網段、路由器是否隔離裝置、Port 是否被占用，以及 Windows 防火牆是否允許該 Java 程式或私人網路的 5000/TCP。
6. 本專案與腳本不會擅自修改防火牆。若需規則，應由電腦所有者確認網路類型與校方政策後手動設定。
7. 完成後依新增、修改、刪除、衝突與斷線流程逐項測試。

同一台電腦開三個 Client 可驗證並行 TCP 與同步，但不等同三台實體電腦的 LAN、防火牆及路由測試。

## 人工 GUI 驗收

- [ ] 登入欄位可輸入中文及英文；空白姓名、空白主機及非法 Port 被阻擋。
- [ ] 初始同步前不提前進入主畫面。
- [ ] 新增表單狀態固定 TODO；負責人為自由文字；日期格式錯誤有提示。
- [ ] 排序、搜尋、我的任務與狀態篩選後，編輯及刪除仍指向正確 Task ID。
- [ ] Server ERROR 不顯示假成功；逾時解除等待狀態並顯示 requestId 相關錯誤。
- [ ] 登出返回登入畫面；關閉視窗後 Server 釋放姓名。
- [ ] 多次斷線、重新連線後沒有重複事件或重複視窗。
