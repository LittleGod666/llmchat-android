@echo off
set "P=%~1"
if "%P:~0,8%"=="Username" (echo x-access-token) else (echo %GIT_ASKPASS_TOKEN%)
