@echo off
setlocal DisableDelayedExpansion
chcp 65001 >nul
title Учёт личных трат
pushd "%~dp0"
if errorlevel 1 goto folder_error
if not exist "dist\expense-tracker-windows-x64.jar" goto missing_jar
set "APP_JAVA=java.exe"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "APP_JAVA=%JAVA_HOME%\bin\java.exe"
"%APP_JAVA%" -version >nul 2>&1
if errorlevel 1 goto missing_java
"%APP_JAVA%" -jar "dist\expense-tracker-windows-x64.jar"
set "APP_RESULT=%ERRORLEVEL%"
if "%APP_RESULT%"=="0" goto done
echo.
echo Программа завершилась с кодом %APP_RESULT%. Текст ошибки приведён выше.
echo Используется следующая версия Java:
"%APP_JAVA%" -version
echo Для приложения нужна 64-разрядная Java 17 или новее.
pause
goto done
:missing_java
echo Не удалось запустить Java. Установите 64-разрядную Java 17 или новее.
echo Если Java уже установлена, проверьте настройки JAVA_HOME и PATH.
goto stop
:missing_jar
echo Не найден файл dist\expense-tracker-windows-x64.jar.
echo Полностью распакуйте архив и откройте START.bat из распакованной папки.
:stop
set "APP_RESULT=1"
pause
:done
popd
exit /b %APP_RESULT%
:folder_error
echo Не удалось открыть папку проекта. Распакуйте архив в доступную папку.
pause
exit /b 1
