@echo off
setlocal
cd /d "%~dp0"
if exist "tools\jdk\bin\java.exe" set "PATH=%CD%\tools\jdk\bin;%PATH%"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "PATH=%JAVA_HOME%\bin;%PATH%"
where java >nul 2>&1
if errorlevel 1 (
 echo Java 17 or newer is required. Use your existing Java or extract a portable JDK to tools\jdk.
 pause
 exit /b 1
)
if not exist bin\engine.exe call BUILD.bat
if errorlevel 1 (
 pause
 exit /b 1
)
echo Starting UniMatch. Open http://127.0.0.1:18765 in your browser after the server is ready.
echo Keep this command window open. Press Ctrl+C to stop.
start "" "http://127.0.0.1:18765"
java -jar UniMatch.jar
pause
