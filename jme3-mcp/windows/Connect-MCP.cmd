@echo off
setlocal DisableDelayedExpansion
set "sdk=%~dp0jmonkeyplatform\bin\jmonkeyplatform64.exe"
set "java=%~dp0jmonkeyplatform\jdk\bin\java.exe"
set "jar=%~dp0launcher\jme-mcp.jar"
if not exist "%sdk%" goto incomplete
if not exist "%java%" goto incomplete
if not exist "%jar%" goto incomplete
if /i "%~1"=="codex" goto codex
if /i "%~1"=="claude" goto claude
echo Usage: Connect-MCP.cmd codex ^| claude
exit /b 2

:codex
where codex >nul 2>nul || goto missing
codex mcp add jme-windows --env "JME_SDK_EXECUTABLE=%sdk%" -- "%java%" -jar "%jar%"
exit /b %errorlevel%

:claude
where claude >nul 2>nul || goto missing
claude mcp add jme-windows --transport stdio --scope user -e "JME_SDK_EXECUTABLE=%sdk%" -- "%java%" -jar "%jar%"
exit /b %errorlevel%

:missing
echo Install the selected client CLI and make it available on PATH, then run this command again.
exit /b 1

:incomplete
echo Extract the complete Windows x64 ZIP before running this command.
exit /b 1
