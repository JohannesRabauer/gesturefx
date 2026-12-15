# GestureFX

Live webcam + gesture / face driven effects and a real-time analytics HUD.
Java 25, fully local (ONNX models via OpenCV DNN on the CPU), no cloud, no generative AI.

```
webcam -> hands (palm + 21 landmarks) | face (YuNet -> 478-pt mesh + irises -> emotion net)
       -> geometric rules + smoothing -> effects (particles, ink, lasers) + HUD
```

## Run
```
mvn exec:java                      # camera 0
mvn exec:java -Dexec.args="1"      # camera 1
```

## Gesture groups
Only the selected group is recognised, which keeps recognition clean. Look-alike hand shapes (fist / thumbs up, pointing /
finger gun) are told apart by the group, and a sloppy thumb is snapped to the look-alike the group allows.

| Key | Group | Gestures |
|---|---|---|
| `1` | **HAPPY** | pointing = hearts from the finger, I love you = hearts all around, **open palm = rainbow wave that wipes every other effect it reaches**, thumbs up (confetti), peace (stars), rock on (fireworks), OK sign (starburst) |
| `2` | **HERO** | fist = flaming fists, **finger gun = a laser from the fingertip for as long as you hold it**, **press a hand against your head or eyes = laser eyes** (aimed at your gaze), **clap / folded hands = Hulk smash** (shockwave, rubble, screen shake) |
| `3` | **DRAW** | point = write (closer to the camera = thicker line), two fingers = eraser, thumbs up = next ink colour, both open palms held 3 s = clear all |

Drawings stay on screen until you erase or clear them. Each hand can write on its own.

Press a group's key again to switch hand tracking off. Both hands gesture independently within a group.

## Other controls
| Key / button | Action |
|---|---|
| `4` / FACE | face effects and face events (paused in HERO; the dashboard keeps analysing the face) |
| `5` / OVERLAY | hand skeleton, face outlines and brackets drawn on the video |
| `6` or `G` / GUIDE | the gesture guide (what every gesture does) |
| `P` | most people tracked at once (1-3, default 3: only the people actually present cost time) |
| `D` | dense mesh dots + timing line | `H` hide HUD | `C` calibrate gaze (look at screen centre) | `M` calm mode | `Esc` quit |

## Performance and the timing readout
Hand tracking follows MediaPipe's scheme: once a hand is found, the next frame's landmark ROI is derived from its previous
landmarks and only the landmark net runs. The palm detector runs only when a hand is lost, every 5th frame while fewer than
the maximum number of hands are tracked (every 2nd frame when none is), and a tracked hand is kept while its confidence
stays above 0.5 (new hands need 0.7). Options: `-Dgesturefx.handTrack=false` (palm detector on every frame, the old path),
`-Dgesturefx.handKeep=0.5`, `-Dgesturefx.palmInterval=5`, `-Dgesturefx.handScore=0.7`.

**Landmark smoothing.** Hand landmarks (per hand slot) and the 478 face-mesh points (per person) go through a
[One Euro filter](https://cristal.univ-lille.fr/~casiez/1euro): steady at rest, little lag on fast moves. The
gesture rules, laser aim, ink, face effects and the debug overlay all see the smoothed points. Filter state
restarts when a hand/face is lost for 0.25 s or jumps away. Speeds are measured in hand sizes / face widths per second,
so it behaves the same at any distance. Flags: `-Dgesturefx.smooth=false` (off),
`-Dgesturefx.smooth.handMinCutoff=1.0` / `faceMinCutoff=1.0` (Hz; lower = steadier, laggier),
`-Dgesturefx.smooth.handBeta=3.0` / `faceBeta=3.0` (higher = less lag on fast moves, more jitter),
`-Dgesturefx.smooth.dCutoff=1.0`. Synthetic jitter/lag numbers: `java -cp target/classes dev.gesturefx.SmoothTest`.
Press `D` to show a smoothed per-stage line under the HUD chips: camera read, hands, face, effects+render (ms) and the share
of frames in which the palm detector ran (`PALM`). Hands and face run in parallel, so the frame time is roughly
CAM + max(HAND, FACE) + FX. `TrackBench` (`mvn exec:java -Dexec.mainClass=dev.gesturefx.TrackBench -Dexec.args="models image|cam:0 30"`)
compares both hand paths on a still image or camera frame.

## Pipeline (smooth video even when tracking is slow)
Three stages run on their own threads: **capture** keeps only the newest mirrored camera frame; **tracking** takes the
newest frame, runs hands + faces and publishes the latest raw detections; the **logic/render loop**
runs at a steady `-Dgesturefx.fps=30` with the real-clock `dt`, draws the newest camera frame and applies the newest
tracking result (gesture/face state is advanced once per result, effects every tick). Only the logic thread touches
`HandSlots`, `People`, filters and analyzers. Overlays come from a slightly older frame than the picture; `D` shows
`SHOW` (displayed fps), `TRACK` (tracking fps) and `OVERLAY AGE` (ms since the frame the overlays were computed on).
Test options: `-Dgesturefx.source=<image or video>` (loops a still image at `-Dgesturefx.sourceFps=30`, or a video file,
instead of the camera), `-Dgesturefx.trackDelayMs=250` (slow tracking on purpose), `-Dgesturefx.stats=true` (prints
shown/tracking/capture fps every 2 s), `-Dgesturefx.runSeconds=10` (quit by itself).

## Virtual camera (Teams / Zoom / Meet / OBS)
Press `V` to publish the video **with effects but without the tracking overlay** as a webcam called **GestureFX Camera**.

**Built-in Windows 11 camera (preferred, no OBS, no Python, no driver):** `native/vcam` contains a Media Foundation
camera source that Windows' own virtual-camera API (`MFCreateVirtualCamera`) hosts. The app starts a tiny helper
(`gfxvcam_host.exe`) that creates the camera while GestureFX runs and removes it when you stop (`V` again or quit); the
frames travel through a shared file in `%ProgramData%\GestureFX`. One-time setup (needs the MSVC Build Tools + Windows
SDK to build, and one UAC prompt to register one COM class machine-wide, because Windows' Frame Server runs as
LocalService):

```powershell
.\tools\setup-vcam.ps1          # build + register   (.\tools\setup-vcam.ps1 -Remove undoes it)
```

Details: `native/vcam/README.md`. Output is 1280x720 @ 30 fps; other input sizes are scaled.

**Fallback (any Windows, `-Dgesturefx.vcamBackend=python`):** frames are piped to `tools/vcam.py`, which uses
pyvirtualcam and the OBS Virtual Camera (install [OBS Studio](https://obsproject.com), `pip install pyvirtualcam`;
pick "OBS Virtual Camera" in your call app). With the default `auto` the app tries the built-in camera first and falls
back to this one. The HUD chip `VCAM` shows `ON <device>`, `OFF`, or `ERROR <reason>`.

Options: `-Dgesturefx.vcamMirror=true` mirrors the output (the preview in the window is already a mirror view, so
written words read correctly to you and appear reversed to others unless you set this), `-Dgesturefx.vcamBackend=auto|native|python`,
`-Dgesturefx.python=py` picks another Python, `-Dgesturefx.vcamArgs=--dry-run` tests the python pipe without any driver.

## Switching cameras
Press `K` while the app runs to switch to the next camera (the list wraps around). GestureFX's own virtual camera is
left out. A camera that cannot be opened is skipped and the current one keeps running. If the virtual camera is on and
the new camera has another resolution, it is restarted automatically. `App <index>` still picks the first camera.

## Other operating systems
The tracking, effects and HUD are plain Java + OpenCV and the Maven profiles pick the matching native libraries
(Linux x64/arm64, macOS arm64/x64, Windows x64; override with `-Djavacpp.platform=...`). Camera capture uses the native
OpenCV backend (DirectShow / AVFoundation / V4L2). **Only Windows 11 has been tested.**
* **Camera names for `K`:** Windows via `gfxvcam_host list`, Linux from `/sys/class/video4linux` (loopback devices are
  skipped), macOS shows numbered cameras.
* **Virtual camera:** the built-in route is Windows 11 only. On Linux the Python bridge writes to a `v4l2loopback`
  device (`sudo modprobe v4l2loopback exclusive_caps=1 card_label=GestureFX`, `pip install pyvirtualcam`); on macOS
  pyvirtualcam uses the OBS Virtual Camera (install OBS once and start its virtual camera). A native macOS camera
  extension needs Apple signing/notarization and is not implemented.

## Several people (up to 3)
By default up to 3 people are tracked at once; `P` lowers the limit (faces: the N largest, hands: 2 per person), which keeps
stray detections (posters, reflections) out and saves time. Each person has their own face analysis (blinks, gaze, smile, face
events and their effects; log entries are prefixed `P1`, `P2`, `P3`); the dashboard shows the largest face. Every hand gestures
independently, and in HERO a hand on a head fires the laser eyes of that person. The `PEOPLE seen (MAX n)` chip shows how many
faces are found. Clearing the ink needs any two open palms.
Cost: roughly +13-15 ms of face processing per extra person (`MultiTest` tiles a frame to measure it).

**Face mesh tracking.** Like MediaPipe, a face that had a good mesh last frame is followed with the mesh net alone (ROI from the
previous mesh); YuNet only runs every 5th frame, or at once when a face is lost, fails a geometry check (eye/nose/mouth layout,
proportions, ROI inside the image) or the people count changes. A tracked face YuNet misses twice in a row is dropped.
`-Dgesturefx.faceTrack=false` = old detect-every-frame path, `-Dgesturefx.faceDetectEvery=5`, `-Dgesturefx.trackScale=1.5`.
The emotion net runs for the largest face every 2nd frame, for the others about every 6th (`-Dgesturefx.faceEmotionOthers=3`
passes); they keep their last result in between. Measured with `MultiTest` (one face tiled 1/2/3 times, 1280x720): mean face
stage 38/53/69 ms before, 23/36/51 ms now (steady frames about 14/27/39 ms without emotion, +20 ms on detection frames).
`MultiTest [modelDir] [camera|image]` also takes an image path.

## Face events
Wink, big smile, mouth open (rainbow breath), eyebrows up, surprise, mood changes, looking away.

## HERO details
**Finger laser.** Show the finger gun (index + thumb out): a laser beam runs from the fingertip along the finger to the edge
of the picture and stays on while you hold the pose. A finger pointing straight at the camera shoots away from your head.
**Laser eyes.** A hand (any shape except the finger gun, which only shoots from the finger) with a fingertip or the palm on the head zone (hair to nose) for a quarter of a second fires
both eyes at your gaze point; they stop shortly after the hand leaves. A hand over the eyes can hide the face from the tracker,
so the last good face is used for up to a second.
**Hulk smash.** Two hands pressed together or folded (once per episode) = green shockwave, flying rubble, dust and a hard shake.

## Archived: lightsaber
The lightsaber and its object detector (YOLOX, optional DirectML GPU path) were removed from the app and live in
`archive/lightsaber/` with a note on how to bring them back (last wired-up commit: `bcb8bc8`).

## Models (models/)
MediaPipe palm + hand landmarks, YuNet, MediaPipe face mesh (Apache-2.0), MobileFaceNet expression
(all from the OpenCV model zoo / Hugging Face). `models/object_detection_yolox_2022nov_int8.onnx` is only used by the archived saber.

## Tools
`SelfTest`, `HudPreview` render/inspect still photos without a camera; `FxBench sheets <dir>` renders every effect on a synthetic scene.

The models are third-party: check each one's license (OpenCV model zoo, MediaPipe, Hugging Face) before redistributing. The font is Share Tech Mono (OFL).
