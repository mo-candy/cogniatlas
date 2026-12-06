@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo ==================================================
echo   CogniAtlas v2.0 · 元学习 Agent 全栈引擎
echo   Spring Boot 3 + React/TS + DeepSeek Gateway
echo ==================================================

if exist ".env" (
  for /f "usebackq tokens=1,* delims==" %%A in (".env") do (
    if not "%%A"=="" if not "%%A:~0,1%"=="#" set "%%A=%%B"
  )
)

echo [1/2] 启动 Java Spring Boot 3 后端（内置已构建前端，端口 8180）...
start "" cmd /c "timeout /t 4 >nul && start http://127.0.0.1:8180/"
mvn -f backend\pom.xml spring-boot:run
