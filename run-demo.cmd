@echo off
setlocal
cd /d "%~dp0"
if exist ".tools\jdk25\jdk-25.0.2\bin\javac.exe" set "JAVA_HOME=%CD%\.tools\jdk25\jdk-25.0.2"
if not defined JAVA_HOME if exist ".tools\jdk21.0.13_1\bin\javac.exe" set "JAVA_HOME=%CD%\.tools\jdk21.0.13_1"
if exist ".tools\apache-maven-3.9.11\bin\mvn.cmd" set "PATH=%CD%\.tools\apache-maven-3.9.11\bin;%PATH%"
if exist ".tools\repo" set "MAVEN_OPTS=%MAVEN_OPTS% -Dmaven.repo.local=.tools/repo"
set "SPRING_PROFILES_ACTIVE=dev"
set "SERVER_ADDRESS=127.0.0.1"
set "SPRING_DATASOURCE_URL=jdbc:h2:mem:demo;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
set "SPRING_DATASOURCE_USERNAME=postgres"
set "SPRING_DATASOURCE_PASSWORD=demo"
set "PDF_FONT=C:/Windows/Fonts/arial.ttf"
set "JWT_SECRET="
for /f %%i in ('powershell.exe -NoProfile -Command "[guid]::NewGuid().ToString()"') do set "JWT_SECRET=%%i"
if not defined JWT_SECRET exit /b 1
echo Local demo - all changes disappear on shutdown.
call mvn.cmd -Dspring-boot.run.useTestClasspath=true spring-boot:run
