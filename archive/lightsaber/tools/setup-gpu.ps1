# Optional: runs the object detector (lightsaber) on the GPU through ONNX Runtime + DirectML instead of the CPU.
# Downloads into gpu/ (git-ignored):
#   - ONNX Runtime DirectML natives, taken from the jar on Maven Central (SHA-256 checked against Maven Central)
#   - Microsoft's DirectML.dll from the Microsoft.AI.DirectML NuGet package (Authenticode signature checked)
#   - yolox_fp32.onnx, the float32 YOLOX-S model from opencv_zoo (the int8 model does not run on DirectML)
# Without these files the app simply keeps using the CPU. Needs Java 25 (the app's own requirement).
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$gpu = Join-Path $root 'gpu'
$native = Join-Path $gpu 'native'
New-Item -ItemType Directory -Force $native | Out-Null
$tmp = Join-Path ([IO.Path]::GetTempPath()) ('gesturefx-gpu-' + [guid]::NewGuid())
New-Item -ItemType Directory $tmp | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem
try {
    $ortVer = '1.26.0'
    $base = "https://repo1.maven.org/maven2/io/github/eduramiba/onnxruntime-directml/$ortVer/onnxruntime-directml-$ortVer.jar"
    Write-Host 'ONNX Runtime DirectML jar (7 MB) ...'
    Invoke-WebRequest $base -OutFile "$tmp\ort.jar"
    $want = (Invoke-WebRequest "$base.sha256").Content.Trim().Split(' ')[0]
    if ((Get-FileHash "$tmp\ort.jar" -Algorithm SHA256).Hash -ne $want.ToUpper()) { throw 'ORT jar checksum mismatch' }
    $zip = [IO.Compression.ZipFile]::OpenRead("$tmp\ort.jar")
    foreach ($e in $zip.Entries) {
        if ($e.FullName -like 'ai/onnxruntime/native/win-x64/*.dll') {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($e, (Join-Path $native $e.Name), $true)
        }
    }
    $zip.Dispose()

    Write-Host 'DirectML.dll from Microsoft.AI.DirectML 1.15.4 (NuGet package, about 200 MB) ...'
    Invoke-WebRequest 'https://api.nuget.org/v3-flatcontainer/microsoft.ai.directml/1.15.4/microsoft.ai.directml.1.15.4.nupkg' -OutFile "$tmp\dml.nupkg"
    $zip = [IO.Compression.ZipFile]::OpenRead("$tmp\dml.nupkg")
    $e = $zip.Entries | Where-Object { $_.FullName -eq 'bin/x64-win/DirectML.dll' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($e, "$tmp\DirectML.dll", $true)
    $zip.Dispose()
    $sig = Get-AuthenticodeSignature "$tmp\DirectML.dll"
    if ($sig.Status -ne 'Valid' -or $sig.SignerCertificate.Subject -notlike '*Microsoft*') { throw 'DirectML.dll signature is not valid' }
    Copy-Item "$tmp\DirectML.dll" (Join-Path $native 'DirectML.dll') -Force

    $model = Join-Path $gpu 'yolox_fp32.onnx'
    if (-not (Test-Path $model)) {
        Write-Host 'YOLOX-S float32 model (36 MB) ...'
        Invoke-WebRequest 'https://github.com/opencv/opencv_zoo/raw/main/models/object_detection_yolox/object_detection_yolox_2022nov.onnx' -OutFile $model
    }
    Write-Host "Done. Start the app with Java 25; look for '[gpu] object detector on DirectML adapter' in the console."
    Write-Host 'Force an adapter with -Dgesturefx.gpuDevice=N, switch it off with -Dgesturefx.gpu=false.'
} finally {
    Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
