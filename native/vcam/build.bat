@echo off
rem Builds the GestureFX virtual camera (MSVC Build Tools 2019 + Windows SDK).  Output: native\vcam\bin
setlocal
call "C:\Program Files (x86)\Microsoft Visual Studio\2019\BuildTools\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1
cd /d "%~dp0"
if not exist bin mkdir bin
cl /nologo /std:c++17 /O2 /EHsc /MT /LD src\gfxvcam.cpp /Fe:bin\gfxvcam.dll /Fo:bin\ /link /EXPORT:DllGetClassObject,PRIVATE /EXPORT:DllCanUnloadNow,PRIVATE mfplat.lib mf.lib mfuuid.lib ole32.lib winmm.lib propsys.lib || exit /b 1
cl /nologo /std:c++17 /O2 /EHsc /MT src\gfxvcam_host.cpp /Fe:bin\gfxvcam_host.exe /Fo:bin\ /link mfplat.lib mf.lib mfuuid.lib ole32.lib advapi32.lib strmiids.lib oleaut32.lib || exit /b 1
cl /nologo /std:c++17 /O2 /EHsc /MT src\vcam_probe.cpp /Fe:bin\vcam_probe.exe /Fo:bin\ /link mfplat.lib mf.lib mfuuid.lib mfreadwrite.lib ole32.lib || exit /b 1
echo BUILD OK
