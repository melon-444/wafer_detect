@echo off
setlocal
pushd "%~dp0"
call gradlew.bat run
if errorlevel 1 pause
popd
endlocal
