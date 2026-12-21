@echo off
REM Lance le serveur de reservation.  Exemple : scripts\run-server.bat
REM Sur un reseau : scripts\run-server.bat --host 192.168.1.10
cd /d "%~dp0\.."
java -jar backend\target\espacelib.jar server --host 127.0.0.1 %*
