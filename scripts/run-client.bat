@echo off
REM Lance un client.  Usage : scripts\run-client.bat <ws-port> <ui-port> [options]
REM Exemple :          scripts\run-client.bat 7001 8001
REM Autre ordinateur : scripts\run-client.bat 7001 8001 --server http://192.168.1.10:8090
cd /d "%~dp0\.."
set WS=%1
set UI=%2
if "%WS%"=="" set WS=7001
if "%UI%"=="" set UI=8001
shift & shift
java -jar backend\target\espacelib.jar client --ws-port %WS% --ui-port %UI% --ui-dir frontend\dist %1 %2 %3 %4 %5 %6 %7 %8
