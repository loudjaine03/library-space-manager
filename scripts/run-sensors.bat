@echo off
REM Lance les capteurs de comptage simules (salle de lecture et bibliotheque).
REM A lancer APRES le serveur, sur la meme machine (il lit data\server\sensors.key).
cd /d "%~dp0\.."
java -jar backend\target\espacelib.jar sensor --server http://127.0.0.1:8090 --key-file data\server\sensors.key %*
