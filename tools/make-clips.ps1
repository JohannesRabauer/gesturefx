# Renders the website's looping clips and encodes them into docs/clips.
#   mvn compile                      (Java 25)
#   .\tools\make-clips.ps1           (needs java 25 and ffmpeg on PATH; -Java picks another java.exe)
# Two sets: the effects on a plain backdrop (FxBench clips) and the same effects over the webcam photos in
# assets/photos (FxBench people). Each clip becomes <name>.webm (VP9) and <name>.mp4 (H.264), 960x540, 30 fps, no audio.
# The PNG frames stay in target/ and are not committed.
param(
    [string]$Java = "java",
    [string]$Frames = "target/clips",
    [string]$PeopleFrames = "target/people",
    [string]$Photos = "assets/photos",
    [string]$Out = "docs/clips",
    [string]$Img = "docs/img",
    [int]$MaxKB = 340,           # size limit per effect clip
    [int]$FeaturedMaxKB = 1300,  # size limit for the effect montage
    [int]$PosterFrame = 115,     # montage frame used for featured.jpg
    [int]$PeopleMaxKB = 400,     # size limit per people clip
    [int]$PeopleMontageMaxKB = 1600,
    [int]$PeoplePosterFrame = 135, # montage frame used for people.jpg
    [switch]$PeopleOnly          # leave the effect clips as they are
)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")
New-Item -ItemType Directory -Force $Out | Out-Null

# Encodes every frame directory under $root; the directory called $montage gets the limit $montageKB.
function Encode($root, $limitKB, $montage, $montageKB) {
    foreach ($dir in Get-ChildItem -Directory $root) {
        $name = $dir.Name
        $count = (Get-ChildItem $dir.FullName -Filter *.png).Count
        $limit = if ($name -eq $montage) { $montageKB } else { $limitKB }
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
        "{0,-17} {1,4} frames  webm {2,5:N0} KB  mp4 {3,5:N0} KB" -f $name, $count, ((Get-Item (Join-Path $Out "$name.webm")).Length / 1KB), ((Get-Item $mp4).Length / 1KB)
    }
}

# One frame of a clip as a JPG still.
function Still($root, $clip, $frame, $file, $q = 3) {
    & ffmpeg -v error -y -i (Join-Path $root ("$clip/{0:D4}.png" -f $frame)) -q:v $q $file
}

if (-not $PeopleOnly) {
    & $Java -cp target/classes dev.gesturefx.FxBench clips $Frames
    if ($LASTEXITCODE -ne 0) { throw "FxBench clips failed" }
    Encode $Frames $MaxKB "featured" $FeaturedMaxKB
    Still $Frames "featured" $PosterFrame (Join-Path $Out "featured.jpg")
}

& $Java -cp target/classes dev.gesturefx.FxBench people $Photos $PeopleFrames
if ($LASTEXITCODE -ne 0) { throw "FxBench people failed" }
Encode $PeopleFrames $PeopleMaxKB "people" $PeopleMontageMaxKB
Still $PeopleFrames "people" $PeoplePosterFrame (Join-Path $Out "people.jpg") 5
# the still under each people clip: a frame with the effect in full swing (photos need a lower JPG quality to stay near 100 KB)
$posters = @{ "people-hearts" = 45; "people-rainbow" = 87; "people-fists" = 45; "people-thumbs" = 42; "people-lightning" = 24 }
foreach ($p in $posters.GetEnumerator()) { Still $PeopleFrames $p.Key $p.Value (Join-Path $Img "$($p.Key).jpg") 5 }

"total {0:N0} KB in $Out" -f ((Get-ChildItem $Out | Measure-Object Length -Sum).Sum / 1KB)
