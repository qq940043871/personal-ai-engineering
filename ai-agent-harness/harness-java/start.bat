@echo off
chcp 65001 >nul
setlocal
cd /d %~dp0

REM ============================================================
REM  harness-java 一键启动：前端(Vue3+Element Plus) + 后端(Spring Boot:8000)
REM  用法：双击本文件，或在终端执行 start.bat
REM  开发模式（热更新，端口 5173）：cd web-ui ^&^& npm run dev
REM ============================================================

REM ── 1. 前端产物检查 / 构建 ─────────────────────────────────
if not exist "src\main\resources\static\index.html" (
    echo [1/3] 构建前端（Vue 3 + Element Plus，首次或产物缺失时）...
    pushd web-ui
    call npm install --no-audit --no-fund
    if errorlevel 1 (
        echo npm install 失败，请检查 Node.js 环境
        popd & pause & exit /b 1
    )
    call npm run build:all
    if errorlevel 1 (
        echo 前端构建失败
        popd & pause & exit /b 1
    )
    popd
) else (
    echo [1/3] 前端产物已存在，跳过构建
    echo        前端源码有改动时，删除 src\main\resources\static 后重新运行本脚本
)

REM ── 2. API Key 检查 ───────────────────────────────────────
if "%AGNES_API_KEY%"=="" (
    set "AGNES_API_KEY=sk-dummy"
    echo [注意] 未检测到环境变量 AGNES_API_KEY，用占位 key 启动。
    echo        界面/工具/会话页可看，对话请求会 401。
    echo        设置真实 key：  set AGNES_API_KEY=sk-xxxxx  后重新运行
) else (
    echo [2/3] 已检测到 AGNES_API_KEY
)

REM ── 3. 启动后端 + 打开浏览器 ─────────────────────────────
echo [3/3] 启动 Spring Boot（端口 8000），就绪后自动打开浏览器...
start "harness-java" cmd /k "mvn -B spring-boot:run"

timeout /t 25 /nobreak >nul
start http://localhost:8000/

echo.
echo 控制台地址: http://localhost:8000/
echo 停止服务:   关闭标题为 harness-java 的窗口，或执行 taskkill /F /IM java.exe
endlocal
