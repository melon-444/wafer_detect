@echo off
setlocal
pushd "%~dp0" || exit /b 1
call gradlew.bat runtimeImage %*
set "status=%errorlevel%"
if "%status%"=="0" echo Ready: "%CD%\build\lib\WaferLab.bat"
popd
exit /b %status%
