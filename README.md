# GestureFX

Live webcam + gesture / face / object driven effects and a real-time analytics HUD.
Java 25, fully local (ONNX models via OpenCV DNN on the CPU; the object detector can optionally use the GPU), no cloud, no generative AI.

```
webcam -> hands (palm + 21 landmarks) | face (YuNet -> 478-pt mesh + irises -> emotion net) | objects (YOLOX)
       -> geometric rules + smoothing -> effects (particles, ink, laser, saber) + HUD
```

## Run
```
mvn exec:java                      # camera 0
mvn exec:java -Dexec.args="1"      # camera 1
```

## Optional: GPU for the object detector (lightsaber)
The object detector is the slowest part (about 300 ms per run on the CPU). `powershell tools/setup-gpu.ps1` downloads
ONNX Runtime with DirectML, Microsoft's `DirectML.dll` and a float32 YOLOX model into `gpu/` (about 240 MB, git-ignored,
checksum / signature checked). On the next start the detector runs on the fastest DirectX 12 GPU (about 30 ms here,
RTX 3060 Laptop) and the console prints `[gpu] object detector on DirectML adapter N`. Without `gpu/`, or after any GPU
error, it falls back to the CPU. `-Dgesturefx.gpu=false` forces the CPU, `-Dgesturefx.gpuDevice=N` picks an adapter.
`ObjCheck` (`mvn exec:java -Dexec.mainClass=dev.gesturefx.ObjCheck -Dexec.args="models photo.jpg"`) times and prints detections.
The face and hand nets stay on the CPU: they take 2-15 ms there and gained little on the GPU in a first test.

## Gesture groups
Only the selected group is recognised, which keeps recognition clean. Hand shapes that differ only by the thumb
(fist / thumbs up, rock on / I love you, pointing / finger gun) are split across groups, and a sloppy thumb is snapped
to the look-alike the group allows.

| Key | Group | Gestures |
|---|---|---|
| `1` | **CHEER** | thumbs up (confetti), peace (stars), rock on (fireworks), open palm (shockwaves), clap |
| `2` | **MAGIC** | fist (fire), I love you (heart rain), pointing (hearts), OK sign (starburst) |
| `3` | **HERO** | finger gun = laser eyes (aim with the finger, each eye fires only while open); hold an object = lightsaber |
| `4` | **DRAW** | point = write, two fingers = eraser, thumbs up = next ink colour, both open palms held 3 s = clear all |

Drawings stay on screen until you erase or clear them. Each hand can write on its own.

Press a group's key again to switch hand tracking off. Both hands gesture independently within a group.

## Other controls
| Key / button | Action |
|---|---|
| `5` / FACE | face effects and face events (paused in HERO; the dashboard keeps analysing the face) |
| `6` / OVERLAY | hand skeleton, face outlines, brackets, object boxes drawn on the video |
| `7` or `G` / GUIDE | the gesture guide (what every gesture does) |
| `P` | how many people are in front of the camera (1-3, default 1) |
| `D` | dense mesh dots + timing line | `H` hide HUD | `C` calibrate gaze (look at screen centre) | `M` calm mode | `Esc` quit |

## Performance and the timing readout
Hand tracking follows MediaPipe's scheme: once a hand is found, the next frame's landmark ROI is derived from its previous
landmarks and only the landmark net runs. The palm detector runs only when a hand is lost, every 5th frame while fewer than
the maximum number of hands are tracked (every 2nd frame when none is), and a tracked hand is kept while its confidence
stays above 0.5 (new hands need 0.7). Options: `-Dgesturefx.handTrack=false` (palm detector on every frame, the old path),
`-Dgesturefx.handKeep=0.5`, `-Dgesturefx.palmInterval=5`, `-Dgesturefx.handScore=0.7`.

**Landmark smoothing.** Hand landmarks (per hand slot) and the 478 face-mesh points (per person) go through a
[One Euro filter](https://cristal.univ-lille.fr/~casiez/1euro): steady at rest, little lag on fast moves. The
gesture rules, laser aim, ink, saber, face effects and the debug overlay all see the smoothed points. Filter state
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
newest frame, runs hands + faces (+ object watcher) and publishes the latest raw detections; the **logic/render loop**
runs at a steady `-Dgesturefx.fps=30` with the real-clock `dt`, draws the newest camera frame and applies the newest
tracking result (gesture/face state is advanced once per result, effects every tick). Only the logic thread touches
`HandSlots`, `People`, filters and analyzers. Overlays come from a slightly older frame than the picture; `D` shows
`SHOW` (displayed fps), `TRACK` (tracking fps) and `OVERLAY AGE` (ms since the frame the overlays were computed on).
Test options: `-Dgesturefx.source=<image or video>` (loops a still image at `-Dgesturefx.sourceFps=30`, or a video file,
instead of the camera), `-Dgesturefx.trackDelayMs=250` (slow tracking on purpose), `-Dgesturefx.stats=true` (prints
shown/tracking/capture fps every 2 s), `-Dgesturefx.runSeconds=10` (quit by itself).

## Virtual camera (Teams / Zoom / Meet / OBS)
Press `V` to publish the video **with effects but without the tracking overlay** as a virtual webcam. Java cannot create
a camera device, so frames are piped to `tools/vcam.py`, which uses pyvirtualcam and the OBS Virtual Camera.

One-time setup (Windows): install [OBS Studio](https://obsproject.com) (provides the virtual camera driver) and run
`pip install pyvirtualcam`. Then pick "OBS Virtual Camera" as the camera in your call app. The HUD chip `VCAM` shows
`ON <device>`, `OFF`, or `ERROR <reason>`.

Options: `-Dgesturefx.vcamMirror=true` mirrors the output (the preview in the window is already a mirror view, so
written words read correctly to you and appear reversed to others unless you set this), `-Dgesturefx.python=py` picks
another Python, `-Dgesturefx.vcamArgs=--dry-run` tests the pipe without any driver.

## Several people (up to 3)
Press `P` to set how many people are on screen. The number limits what the trackers look for (faces: the N largest, hands: 2 per
person), which keeps stray detections out and saves time. Each person has their own face analysis (blinks, gaze, smile, face
events and their effects; log entries are prefixed `P1`, `P2`, `P3`); the dashboard shows the largest face. Every hand gestures
independently, and in HERO each finger gun fires the laser eyes of the nearest person. The `PEOPLE seen/set` chip turns amber
while fewer people are found than set. Limits: one lightsaber at a time; clearing the ink needs any two open palms.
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

## Lightsaber
Hold a bottle, cup, bat, umbrella, phone ... in your hand: a local object detector sees it, and a blade ignites
along the object's axis from its far end. It disappears when you let go.

## Models (models/)
MediaPipe palm + hand landmarks, YuNet, MediaPipe face mesh (Apache-2.0), MobileFaceNet expression, YOLOX-S int8
(all from the OpenCV model zoo / Hugging Face). `-Dgesturefx.objScore=0.25` tunes object sensitivity.

## Tools
`SelfTest`, `HudPreview`, `EffectsPreview` render/inspect still photos without a camera.

The models are third-party: check each one's license (OpenCV model zoo, MediaPipe, Hugging Face) before redistributing. The font is Share Tech Mono (OFL).
