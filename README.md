# GestureFX

**Turn your hands and face into live effects.** GestureFX watches your webcam and reacts in real time: hearts from your
finger, flaming fists, a laser from a finger gun, laser eyes, a Hulk-smash clap, drawing in the air, and a synth and drum machine you play with your hands. Everything runs
locally on your computer (no cloud, no generative AI), and the result can show up as a normal webcam in Teams, Zoom and
Meet.

<p align="center"><img src="docs/img/webcam-laser.jpg" alt="A person on a webcam making a finger gun, with laser beams from the eyes and fingertip" width="96%"></p>

<p align="center"><img src="docs/img/laser-eyes.png" alt="Laser eyes effect" width="32%"> <img src="docs/img/rainbow.png" alt="Rainbow palm effect" width="32%"> <img src="docs/img/hearts.png" alt="Hearts effect" width="32%"></p>

**Contents:** [Quick start](#quick-start) · [What it does](#what-it-does) · [Making music](#making-music) · [Controls](#controls) · [Virtual camera](#virtual-camera-teams--zoom--meet) · [Other systems](#other-operating-systems) · [How it works](#how-it-works) · [Reference](#reference)

## Quick start
You need **Java 25** and **Maven**. The ONNX models are part of the repository. Tested on Windows 11.

```
git clone https://github.com/JohannesRabauer/gesturefx.git
cd gesturefx
mvn exec:java                      # default camera
mvn exec:java -Dexec.args="1"      # or camera 1 (press K in the app to switch cameras)
```

Click the window and press `1`, `2`, `3` or `4` to pick a gesture group, then show a gesture to the camera. Press `7` for an
on-screen guide of every gesture.

## What it does
Four groups. Only the selected group is recognised, which keeps recognition clean: look-alike hand shapes (fist and
thumbs up, pointing and finger gun) are told apart by the group. Both hands gesture independently.

| Group | Gesture | Effect |
|---|---|---|
| **HAPPY** (`1`) | Point | hearts float out of the finger |
| | I love you | hearts all around |
| | Open palm | rainbow wave that **wipes every other effect** it reaches |
| | Thumbs up / Peace / Rock on / OK | confetti / stars / fireworks / starburst |
| **HERO** (`2`) | Fist | flaming fists |
| | Finger gun | a laser from the fingertip for as long as you hold the pose; it goes straight out of the finger and stops at the first face it crosses, yours included when you aim at it |
| | Touch two index fingertips together, then pull them apart | a lightning stream between the fingertips, however far apart, for as long as both hands are visible with the index out (the finger gun of those hands is off meanwhile) |
| | Rock on sign (index + pinky up) | a fireball is charged in the hand and thrown in the direction the arm points (like a Kamehameha), shrinking as it flies away, and explodes; it stops at a face on its way; keep the sign up for the next one |
| | Hand on head or over the eyes | laser eyes, aimed at your gaze; a gaze that lands on another person's face hits that face |
| | Clap or folded hands | Hulk smash: shockwave, rubble, dust, screen shake |
| **DRAW** (`3`) | Point | write in the air (closer to the camera = thicker line) |
| | Two fingers | eraser |
| | Thumbs up | next ink colour |
| | Both open palms held 3 s | clear everything |
| **MUSIC** (`4`) | Right hand | synth: height = note, fingers = chord, thumb out = arpeggio, tilt = vibrato |
| | Left hand | drums: fingers = layers, sideways = style, flick down = fill; the beat stays on until a fist |
| | Key `T` | the teacher shows where to put your fingers |

The full MUSIC list is in [Making music](#making-music).
Face events work alongside: wink, big smile, mouth open (rainbow breath), eyebrows up, surprise, mood changes and looking
away. Drawings stay on screen until you erase or clear them. The pictures above and on the
[project page](docs/index.html) (except the webcam shot, an AI-generated stand-in photo with the app's real effects drawn over it by `FxBench photo`) are rendered by the app's own effect engine (`FxBench docs`), and so are the moving clips on the project page (`FxBench clips`). The people in the project page's webcam clips are AI-generated images; the effects on them are drawn by the app (`FxBench people`).

## Making music
Press `4`, show your hands and play. The picture is split in two: the **right half is a synth**, the **left half is the
drums**. Notes come from an A minor pentatonic scale (A3 to A5), so whatever you land on fits the rest and it always
sounds good. Press `T` for the **teacher**: glowing targets show where to hold your fingers and how many to raise, step
by step along a 12-note melody; the left side then cues the drum layers, the styles, the fill and the swing, and after
one run through the melody it adds the thumb and tilt tricks.

**Right hand (synth)**

| Do this | You get |
|---|---|
| Move the hand up or down | the note (higher hand, higher note); the ladder on screen shows the note names |
| Raise 1 / 2 / 3 / 4 fingers | single note / + fifth / minor chord / full chord. A fist is quiet |
| Move left or right in the half | brighter or darker sound, and stereo position |
| Thumb out | **arpeggio**: the chord as a run in time with the beat (16ths below about 105 BPM, 8ths above) |
| Tilt the hand sideways | **vibrato** |

**Left hand (drums)**

| Do this | You get |
|---|---|
| Raise 1 / 2 / 3 / 4 fingers | kick / + snare / + hats / + clap and percussion |
| 4 fingers and the thumb | + bass line |
| Move up or down | tempo, 70 to 140 BPM |
| Move sideways | style: house, boom bap, break, trap (the strip on screen shows which) |
| Flick the hand down quickly | **fill** (snare and tom roll, ending in a crash) |
| Tilt the hand | swing |
| **Take the hand away** | **the beat keeps playing exactly as set**, so both hands can play the synth |
| Hold a fist for a moment | the beat stops |

Under the hood: `dev.gesturefx.music` is a small synth and drum machine in plain `javax.sound` (no samples, no extra
libraries): detuned band-limited saws with a sub, a low-pass filter, a ping-pong delay, a 16-step sequencer with four
grooves, bass lines per style, a small variation every fourth bar and slight hit-to-hit variation, and the synth ducks
under every kick so the beat cuts through. Everything audible is produced on its own audio thread, so a slow video frame
never clicks.
* The sound plays on the default output, **not** into the virtual camera; route it with your audio tool for a call.
  Without an audio device the group still works with visuals only and the log says `NO AUDIO OUTPUT`.
* `-Dgesturefx.volume=0.8` is the master volume; `-Dgesturefx.leadGain=0.38` and `-Dgesturefx.drumGain=2.8` set the
  balance between synth and drums.
* `java -cp target/classes dev.gesturefx.music.MusicTest song.wav` renders a short song to a WAV file without a sound
  card and checks levels, pitches, arpeggio and fill timing.
* Only tested on Windows 11 so far. How finger counts and heights track depends on your camera and lighting; if a note
  flutters, hold your hand in a clearer part of the picture.

## Controls
| Key / button | Action |
|---|---|
| `1` `2` `3` `4` | gesture group HAPPY / HERO / DRAW / MUSIC (press again to switch hand tracking off) |
| `5` / FACE | face effects and face events (paused in HERO; the dashboard keeps analysing the face) |
| `6` / OVERLAY | hand skeleton, face outlines and brackets drawn on the video |
| `7` or `G` / GUIDE | the gesture guide (what every gesture does) |
| `T` | MUSIC: show / hide the teacher (where to hold your fingers) |
| `V` | virtual camera on / off |
| `K` | switch to the next camera |
| `P` | most people tracked at once (1-3, default 3: only the people actually present cost time) |
| `C` | calibrate gaze (look at the screen centre) |
| `M` / `H` | calm mode / hide the HUD |
| `D` | dense mesh dots + timing line |
| `Esc` | quit |

## Virtual camera (Teams / Zoom / Meet)
Press `V` to publish the video **with effects but without the tracking overlay** as a webcam called **GestureFX Camera**.

**Built-in Windows 11 camera (preferred, no OBS, no Python, no driver, no compiler):** `native/vcam` contains a Media
Foundation camera source that Windows' own virtual-camera API (`MFCreateVirtualCamera`) hosts. The compiled files are
part of the repository (`native/vcam/prebuilt`). The app starts a tiny helper (`gfxvcam_host.exe`) that creates the
camera while GestureFX runs and removes it when you stop (`V` again or quit); the frames travel through a shared file in
`%ProgramData%\GestureFX`.

**One-time setup** (Windows asks once for administrator permission, because it registers one COM class machine-wide and
Windows' Frame Server runs as LocalService). Either way works:

* **From the app:** press `V`. If the camera is not set up yet, a dialog explains it and offers **Set up now**.
* **From PowerShell**, in the repository folder:

```powershell
.\tools\setup-vcam.ps1          # register   (.\tools\setup-vcam.ps1 -Remove undoes it)
```

Then press `V` again and pick **GestureFX Camera** in Teams, Zoom or Meet. Keep the repository where it is (the
registration points at its `native/vcam/bin` folder) or run the script again after moving it.
Only when the prebuilt files are missing or you change the C++ code does the script build them, which needs the
[Microsoft C++ Build Tools](https://visualstudio.microsoft.com/visual-cpp-build-tools/)
(`winget install Microsoft.VisualStudio.2022.BuildTools --override "--quiet --wait --add Microsoft.VisualStudio.Workload.VCTools --includeRecommended"`);
`native/vcam/build.bat` also refreshes `native/vcam/prebuilt`.

Details: `native/vcam/README.md`. Output is 1280x720 @ 30 fps; other input sizes are scaled.

**Fallback (any Windows, `-Dgesturefx.vcamBackend=python`):** frames are piped to `tools/vcam.py`, which uses
pyvirtualcam and the OBS Virtual Camera (install [OBS Studio](https://obsproject.com), `pip install pyvirtualcam`;
pick "OBS Virtual Camera" in your call app). With the default `auto` the app tries the built-in camera first and falls
back to this one. The HUD chip `VCAM` shows `ON <device>`, `OFF`, or `ERROR <reason>`.

Options: `-Dgesturefx.vcamMirror=true` mirrors the output (the preview in the window is already a mirror view, so
written words read correctly to you and appear reversed to others unless you set this), `-Dgesturefx.vcamBackend=auto|native|python`,
`-Dgesturefx.python=py` picks another Python, `-Dgesturefx.vcamArgs=--dry-run` tests the python pipe without any driver.

### Switching cameras
Press `K` while the app runs to switch to the next camera (the list wraps around). GestureFX's own virtual camera is
left out. A camera that cannot be opened is skipped and the current one keeps running. If the virtual camera is on and
the new camera has another resolution, it is restarted automatically. `App <index>` still picks the first camera.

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

## How it works
```
webcam -> hands (palm + 21 landmarks) | face (YuNet -> 478-pt mesh + irises -> emotion net)
       -> geometric rules + smoothing -> effects (particles, ink, lasers) + HUD
```
Small ONNX networks (run through OpenCV DNN on the CPU) find hands and faces; plain geometric rules turn the landmarks
into gestures; a particle engine draws the effects over the live picture. Capture, tracking and drawing run on separate
threads, so the picture stays at a steady 30 fps even when tracking is slower. Details below.

## Reference
### Pipeline (smooth video even when tracking is slow)
Three stages run on their own threads: **capture** keeps only the newest mirrored camera frame; **tracking** takes the
newest frame, runs hands + faces and publishes the latest raw detections; the **logic/render loop**
runs at a steady `-Dgesturefx.fps=30` with the real-clock `dt`, draws the newest camera frame and applies the newest
tracking result (gesture/face state is advanced once per result, effects every tick). Only the logic thread touches
`HandSlots`, `People`, filters and analyzers. Overlays come from a slightly older frame than the picture; `D` shows
`SHOW` (displayed fps), `TRACK` (tracking fps) and `OVERLAY AGE` (ms since the frame the overlays were computed on).
Test options: `-Dgesturefx.source=<image or video>` (loops a still image at `-Dgesturefx.sourceFps=30`, or a video file,
instead of the camera), `-Dgesturefx.trackDelayMs=250` (slow tracking on purpose), `-Dgesturefx.stats=true` (prints
shown/tracking/capture fps every 2 s), `-Dgesturefx.runSeconds=10` (quit by itself).

### Performance and the timing readout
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

### HERO details
**Finger laser.** Show the finger gun (index + thumb clearly out; an index finger with the thumb tucked or only loosely beside it is just pointing and shoots nothing): a laser beam runs from the fingertip along the finger to the edge
of the picture and stays on while you hold the pose. A finger pointing straight at the camera shoots away from your head.
**Face hits.** A finger-gun beam goes straight out of the finger, exactly where you point, and ends at the first face it
crosses, with a flash, sparks and a ring; that includes your own face when you point at it (a fingertip that is already
inside a face shoots through it). A fireball thrown along the arm stops at a face on its way, but not at the face nearest to
the throwing hand, which counts as the thrower's own. Laser eyes whose gaze lands on or near another
person's face end on that face.
**Lightning.** Touch the tips of two index fingers together to start it, then pull the hands apart: a jagged bolt with a
second strand and side branches, rebuilt about 25 times a second, connects the fingertips at any distance. It stays on for
as long as both hands are visible with the index finger out (it fades half a second after you drop one) and the finger gun of
those two hands is switched off meanwhile.
**Fireball.** The rock-on sign (index and pinky up; an I-love-you sign with the thumb out counts too) held for a third of a second charges a ball of fire in the hand (energy streams in from all sides)
and throws it in the direction the arm points, which is read from the hand (wrist towards the fingers), so you aim by
turning the arm like a Kamehameha. The ball shrinks as if it flew away from the camera, trails a comet tail of flames and
embers, and explodes at the end of its flight or on the first face it meets. With the sign still up the next ball
follows about a second later. A hand on the head does not throw (that is the laser eyes).
**Laser eyes.** A hand (any shape, including a single pointing finger, except a real finger gun or the two hands of an active lightning, which do not trigger it) with a fingertip or the palm on the head zone (hair to nose) for a quarter of a second fires
both eyes at your gaze point; they stop shortly after the hand leaves. A hand over the eyes can hide the face from the tracker,
so the last good face is used for up to a second.
**Hulk smash.** Two hands pressed together or folded (once per episode) = green shockwave, flying rubble, dust and a hard shake.

### Models (models/)
MediaPipe palm + hand landmarks, YuNet, MediaPipe face mesh (Apache-2.0), MobileFaceNet expression
(all from the OpenCV model zoo / Hugging Face). `models/object_detection_yolox_2022nov_int8.onnx` is only used by the archived saber.

### Tools
`SelfTest`, `HudPreview` render/inspect still photos without a camera; `FxBench sheets <dir>` renders every effect on a synthetic scene.
`FxBench docs <dir>` renders the website's effect stills and `FxBench clips <dir>` renders every effect as a looping PNG
sequence (960x540, 30 fps, 3 to 6.4 seconds, seeded, so every run gives the same frames) plus a `featured` montage of six effects.
`FxBench people <photoDir> <outDir>` draws five of the effects over the webcam photos in `assets/photos/` (AI-generated
pictures of invented people), each effect placed on the hand in its photo, as looping PNG sequences plus a `people` montage.
`tools/make-clips.ps1` runs both modes and encodes the frames with ffmpeg into `docs/clips/` (WebM and MP4), with a still
per people clip in `docs/img/`, for the [project page](docs/index.html).

The models are third-party: check each one's license (OpenCV model zoo, MediaPipe, Hugging Face) before redistributing. The font is Share Tech Mono (OFL).
### Archived: lightsaber
The lightsaber and its object detector (YOLOX, optional DirectML GPU path) were removed from the app and live in
`archive/lightsaber/` with a note on how to bring them back (last wired-up commit: `bcb8bc8`).

