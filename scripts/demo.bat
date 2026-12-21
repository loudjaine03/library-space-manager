@echo off
REM Demonstration sur un seul ordinateur : 1 serveur + capteurs + 2 clients.
REM Au premier lancement, la fenetre du serveur demande le mot de passe maitre
REM et le mot de passe du compte admin.
cd /d "%~dp0\.."
start "EspaceLib - SERVEUR" cmd /k scripts\run-server.bat
echo Saisissez les mots de passe dans la fenetre du serveur, puis appuyez sur une touche ici...
pause
start "EspaceLib - capteurs" cmd /k scripts\run-sensors.bat
timeout /t 2 >nul
start "EspaceLib - client 1" cmd /k scripts\run-client.bat 7001 8001
start "EspaceLib - client 2" cmd /k scripts\run-client.bat 7002 8002
echo Ouvrez http://127.0.0.1:8001 et http://127.0.0.1:8002
