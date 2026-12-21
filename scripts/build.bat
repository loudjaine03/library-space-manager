@echo off
REM Construit l'interface web et le programme Java (lance aussi les tests).
cd /d "%~dp0\.."
echo == Construction de l'interface web ==
pushd frontend
call npm install || exit /b 1
call npm run build || exit /b 1
popd
echo == Construction du programme Java (avec les tests) ==
pushd backend
call mvn package || exit /b 1
popd
echo Termine : backend\target\espacelib.jar et frontend\dist\
