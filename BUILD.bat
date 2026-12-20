@echo off
setlocal
cd /d "%~dp0"
if not exist bin mkdir bin
rem Prefer a portable MinGW toolchain, if supplied by the user.
if exist "tools\mingw64\bin\g++.exe" set "PATH=%CD%\tools\mingw64\bin;%PATH%"
where g++ >nul 2>&1
if not errorlevel 1 (
  g++ -std=c++17 -O2 -Wall -Wextra -static src\engine.cpp -o bin\engine.exe
  if errorlevel 1 goto failed
  goto built
)
where cl >nul 2>&1
if not errorlevel 1 (
  cl /nologo /std:c++17 /EHsc /O2 /MT /utf-8 src\engine.cpp /Fo:bin\engine.obj /Fe:bin\engine.exe
  if errorlevel 1 goto failed
  goto built
)
echo No C++ compiler found. Use an existing MinGW-w64 g++ on PATH
echo or a Visual Studio Developer Command Prompt with cl.
echo A portable MinGW-w64 can be extracted to tools\mingw64 without administrator rights.
exit /b 1
:built
echo C++ engine built. The included Java JAR does not need recompilation.
exit /b 0
:failed
echo Build failed. See compiler output above.
exit /b 1
