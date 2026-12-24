@echo off
setlocal
if exist "%~dp0gradle\wrapper\gradle-wrapper.jar" (
  java -classpath "%~dp0gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
) else (
  echo [ERROR] gradle-wrapper.jar missing. Install JDK 17, then run: gradle wrapper
  echo        Or open this project with Android Studio.
  exit /b 1
)
