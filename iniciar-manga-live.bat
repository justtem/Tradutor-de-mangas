@echo off
setlocal
cd /d "%~dp0desktop-app"

where node >nul 2>nul
if errorlevel 1 (
  echo [Manga Live] Node.js nao encontrado no PATH.
  pause
  exit /b 1
)

if not exist "node_modules" (
  echo [Manga Live] Instalando dependencias na primeira execucao...
  call npm.cmd install
  if errorlevel 1 (
    echo [Manga Live] Falha ao instalar dependencias.
    pause
    exit /b 1
  )
)

if not exist "server\dist\server\src\index.js" (
  echo [Manga Live] Compilando aplicativo na primeira execucao...
  call npm.cmd run build
  if errorlevel 1 (
    echo [Manga Live] Falha no build.
    pause
    exit /b 1
  )
) else if not exist "web\dist\index.html" (
  echo [Manga Live] Compilando interface na primeira execucao...
  call npm.cmd run build:web
  if errorlevel 1 (
    echo [Manga Live] Falha no build da interface.
    pause
    exit /b 1
  )
)

node scripts\launch-windows.mjs
endlocal
