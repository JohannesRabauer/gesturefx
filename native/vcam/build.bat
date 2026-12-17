@echo off
rem Builds the GestureFX virtual camera (MSVC Build Tools 2019 or newer + Windows SDK).  Output: native\vcam\bin
setlocal
rem find any Visual Studio / Build Tools install that has the C++ tools (2019, 2022, ...)
set "VSWHERE=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe"
if not exist "%VSWHERE%" ( echo Microsoft C++ Build Tools not found. Install them with: winget install Microsoft.VisualStudio.2022.BuildTools --override "--quiet --wait --add Microsoft.VisualStudio.Workload.VCTools --includeRecommended" & exit /b 1 )
set "VSDIR="
for /f "usebackq delims=" %%i in (`"%VSWHERE%" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "VSDIR=%%i"
if not defined VSDIR ( echo No Visual Studio with the C++ tools found. & exit /b 1 )
call "%VSDIR%\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1
cd /d "%~dp0"
if not exist bin mkdir bin
cl /nologo /std:c++17 /O2 /EHsc /MT /LD src\gfxvcam.cpp /Fe:bin\gfxvcam.dll /Fo:bin\ /link /EXPORT:DllGetClassObject,PRIVATE /EXPORT:DllCanUnloadNow,PRIVATE mfplat.lib mf.lib mfuuid.lib ole32.lib winmm.lib propsys.lib || exit /b 1
cl /nologo /std:c++17 /O2 /EHsc /MT src\gfxvcam_host.cpp /Fe:bin\gfxvcam_host.exe /Fo:bin\ /link mfplat.lib mf.lib mfuuid.lib ole32.lib advapi32.lib strmiids.lib oleaut32.lib || exit /b 1
cl /nologo /std:c++17 /O2 /EHsc /MT src\vcam_probe.cpp /Fe:bin\vcam_probe.exe /Fo:bin\ /link mfplat.lib mf.lib mfuuid.lib mfreadwrite.lib ole32.lib || exit /b 1
if not exist prebuilt mkdir prebuilt
copy /y bin\gfxvcam.dll prebuilt\ >nul
copy /y bin\gfxvcam_host.exe prebuilt\ >nul
echo BUILD OK (copied to prebuilt, which is committed so users need no compiler)
