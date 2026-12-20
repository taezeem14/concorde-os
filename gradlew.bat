@rem Self-bootstrapping Gradle 8.10.2 wrapper script for ConcordeOS (Windows).
@if "%DEBUG%"=="" @echo off
setlocal

set "DIRNAME=%~dp0"
if "%DIRNAME%"=="" set "DIRNAME=."
pushd "%DIRNAME%"
set "APP_HOME=%CD%"
popd
set "APP_BASE_NAME=%~n0"

set "WRAPPER_DIR=%APP_HOME%\gradle\wrapper"
set "WRAPPER_JAR=%WRAPPER_DIR%\gradle-wrapper.jar"
set "WRAPPER_URL=https://raw.githubusercontent.com/gradle/gradle/v8.10.2/gradle/wrapper/gradle-wrapper.jar"

if not exist "%WRAPPER_DIR%" mkdir "%WRAPPER_DIR%"
if exist "%WRAPPER_JAR%" goto findJava

where curl.exe >nul 2>nul
if errorlevel 1 goto tryPythonBootstrap
curl.exe -fsSL "%WRAPPER_URL%" -o "%WRAPPER_JAR%"
if exist "%WRAPPER_JAR%" goto findJava

:tryPythonBootstrap
where python >nul 2>nul
if errorlevel 1 goto tryPowershellBootstrap
python -c "import sys, urllib.request; urllib.request.urlretrieve(sys.argv[1], sys.argv[2])" "%WRAPPER_URL%" "%WRAPPER_JAR%"
if exist "%WRAPPER_JAR%" goto findJava

:tryPowershellBootstrap
powershell -NoProfile -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -UseBasicParsing -Uri '%WRAPPER_URL%' -OutFile '%WRAPPER_JAR%'"

:findJava
if not exist "%WRAPPER_JAR%" (
    echo ERROR: Failed to bootstrap gradle-wrapper.jar from %WRAPPER_URL% 1>&2
    exit /b 1
)

if defined JAVA_HOME goto findJavaFromJavaHome

set "JAVA_EXE=java.exe"
%JAVA_EXE% -version >nul 2>&1
if not errorlevel 1 goto execute

echo ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH. 1>&2
exit /b 1

:findJavaFromJavaHome
set "JAVA_HOME=%JAVA_HOME:"=%"
set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if exist "%JAVA_EXE%" goto execute

echo ERROR: JAVA_HOME is set to an invalid directory: %JAVA_HOME% 1>&2
exit /b 1

:execute
"%JAVA_EXE%" -Xmx64m -Xms64m "-Dorg.gradle.appname=%APP_BASE_NAME%" -classpath "%WRAPPER_JAR%" org.gradle.wrapper.GradleWrapperMain %*
set "GRADLE_EXIT_CODE=%ERRORLEVEL%"
endlocal & exit /b %GRADLE_EXIT_CODE%
