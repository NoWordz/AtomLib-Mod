@echo off
setlocal

if /i "%ABI%"=="x64" (
    set "VCVARS_ARCH=x64"
    set "PE_MACHINE=8664"
) else if /i "%ABI%"=="arm64" (
    set "VCVARS_ARCH=x64_arm64"
    set "PE_MACHINE=AA64"
) else (
    echo Unsupported Skija Windows ABI: "%ABI%" >&2
    exit /b 1
)

rem SkiaBuild's static Windows libraries require the newer MSVC linker and CRT.
if not defined VS_ROOT (
    echo VS_ROOT must point to Visual Studio 2026 with C++ tools. >&2
    exit /b 1
)
call "%VS_ROOT%\VC\Auxiliary\Build\vcvarsall.bat" %VCVARS_ARCH%
if errorlevel 1 exit /b 1
"%SKIJA_CLANG_CL%" --version || exit /b 1
echo MSVC toolset: %VCToolsVersion%, Windows SDK: %WindowsSDKVersion%, target: %VSCMD_ARG_TGT_ARCH%
set "MSVC_LINKER=%VCToolsInstallDir%bin\Hostx64\x64\link.exe"

set "SKIJA_SOURCE=%RUNNER_TEMP%\skija\platform"
set "SKIA_DIR=%RUNNER_TEMP%\skia"
set "NATIVE_DIR=%RUNNER_TEMP%\native"
if /i "%ABI%"=="arm64" (
    rem Keep a host x64 toolchain and link ARM64 objects against the ARM64 CRT and SDK.
    cmake -G Ninja -S "%SKIJA_SOURCE%" -B "%NATIVE_DIR%" ^
        -DCMAKE_BUILD_TYPE=Release "-DCMAKE_CXX_COMPILER=%SKIJA_CLANG_CL%" "-DCMAKE_LINKER=%MSVC_LINKER%" ^
        -DCMAKE_SYSTEM_NAME=Windows -DCMAKE_SYSTEM_PROCESSOR=ARM64 ^
        -DCMAKE_TRY_COMPILE_CONFIGURATION=Release -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY ^
        -DCMAKE_CXX_COMPILER_TARGET=aarch64-pc-windows-msvc ^
        -DCMAKE_EXE_LINKER_FLAGS=/MACHINE:ARM64 ^
        "-DCMAKE_SHARED_LINKER_FLAGS=/MACHINE:ARM64 /NODEFAULTLIB:oldnames.lib" ^
        "-DSKIA_DIR=%SKIA_DIR%" -DSKIA_ARCH=arm64
) else (
    cmake -G Ninja -S "%SKIJA_SOURCE%" -B "%NATIVE_DIR%" ^
        -DCMAKE_BUILD_TYPE=Release "-DCMAKE_CXX_COMPILER=%SKIJA_CLANG_CL%" "-DCMAKE_LINKER=%MSVC_LINKER%" ^
        "-DSKIA_DIR=%SKIA_DIR%" -DSKIA_ARCH=x64
)
if errorlevel 1 exit /b 1
cmake --build "%NATIVE_DIR%" --parallel 3 || exit /b 1

set "DLL=%NATIVE_DIR%\skija.dll"
dumpbin /headers "%DLL%" > "%NATIVE_DIR%\headers.txt" || exit /b 1
findstr /i /c:"%PE_MACHINE% machine" "%NATIVE_DIR%\headers.txt" || exit /b 1
dumpbin /exports "%DLL%" > "%NATIVE_DIR%\exports.txt" || exit /b 1
for %%S in (DirectContext__1nMakeGLWithResolver DirectContext__1nMakeGLWithWindowsModule DirectContext__1nMakeVulkan BackendTexture__1nMakeVulkan BackendRenderTarget__1nMakeVulkan) do (
    findstr /c:"Java_io_github_humbleui_skija_%%S" "%NATIVE_DIR%\exports.txt" || exit /b 1
)

if not exist "artifacts\windows-%ABI%" mkdir "artifacts\windows-%ABI%" || exit /b 1
copy /y "%DLL%" "artifacts\windows-%ABI%\skija.dll" > nul || exit /b 1
certutil -hashfile "artifacts\windows-%ABI%\skija.dll" SHA256
