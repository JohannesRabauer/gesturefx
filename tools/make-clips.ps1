# Renders the website's looping effect clips and encodes them into docs/clips.
#   mvn compile                      (Java 25)
#   .\tools\make-clips.ps1           (needs java 25 and ffmpeg on PATH; -Java picks another java.exe)
# Each clip becomes <name>.webm (VP9) and <name>.mp4 (H.264), 960x540, 30 fps, no audio. The PNG frames stay in
# target/clips and are not committed.
param(
    [string]$Java = "java",
    [string]$Frames = "target/clips",
    [string]$Out = "docs/clips",
    [int]$MaxKB = 340,           # size limit per effect clip
    [int]$FeaturedMaxKB = 1300,  # size limit for the montage
    [int]$PosterFrame = 115      # montage frame used for featured.jpg
)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

& $Java -cp target/classes dev.gesturefx.FxBench clips $Frames
if ($LASTEXITCODE -ne 0) { throw "FxBench clips failed" }
New-Item -ItemType Directory -Force $Out | Out-Null

foreach ($dir in Get-ChildItem -Directory $Frames) {
    $name = $dir.Name
    $count = (Get-ChildItem $dir.FullName -Filter *.png).Count
    $limit = if ($name -eq "featured") { $FeaturedMaxKB } else { $MaxKB }
    $kbps = [int]($limit * 8 * 30 / $count)   # the bitrate at which the clip is exactly $limit KB
    $in = @("-v", "error", "-y", "-framerate", "30", "-i", (Join-Path $dir.FullName "%04d.png"), "-an", "-pix_fmt", "yuv420p")
    $log = Join-Path $dir.FullName "pass"

    # VP9, two passes: quality 36, but never more than the size limit
    $vp9 = @("-c:v", "libvpx-vp9", "-crf", "36", "-b:v", "${kbps}k", "-row-mt", "1", "-cpu-used", "1", "-passlogfile", $log)
    & ffmpeg @in @vp9 -pass 1 -f null -
    & ffmpeg @in @vp9 -pass 2 (Join-Path $Out "$name.webm")

    # H.264: quality 27; if that is over the limit, two passes at the limit
    $mp4 = Join-Path $Out "$name.mp4"
    $x264 = @("-c:v", "libx264", "-preset", "veryslow", "-movflags", "+faststart")
    & ffmpeg @in @x264 -crf 27 $mp4
    if ((Get-Item $mp4).Length -gt $limit * 1024) {
        & ffmpeg @in @x264 -b:v "${kbps}k" -pass 1 -passlogfile $log -f null -
        & ffmpeg @in @x264 -b:v "${kbps}k" -pass 2 -passlogfile $log $mp4
    }
    "{0,-12} {1,4} frames  webm {2,5:N0} KB  mp4 {3,5:N0} KB" -f $name, $count, ((Get-Item (Join-Path $Out "$name.webm")).Length / 1KB), ((Get-Item $mp4).Length / 1KB)
}

# poster still for the montage
& ffmpeg -v error -y -i (Join-Path $Frames ("featured/{0:D4}.png" -f $PosterFrame)) -q:v 3 (Join-Path $Out "featured.jpg")
"total {0:N0} KB in $Out" -f ((Get-ChildItem $Out | Measure-Object Length -Sum).Sum / 1KB)
