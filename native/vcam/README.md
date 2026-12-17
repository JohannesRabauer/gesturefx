# GestureFX virtual camera (Windows 11, built-in API)

Creates a camera called **GestureFX Camera** without OBS, Python or a kernel driver:

```
GestureFX (Java)  --frames-->  %ProgramData%\GestureFX\vcam.frame  --read-->  gfxvcam.dll  --NV12 1280x720@30-->  Windows Frame Server  -->  Teams / Zoom / browsers
        \--spawns--> gfxvcam_host.exe (MFCreateVirtualCamera, session lifetime, removed when its stdin closes)
```

* `src/gfxvcam.cpp` – COM in-proc DLL: an `IMFActivate` that creates an `IMFMediaSourceEx` with one NV12 stream. Pull
  model (`RequestSample` tokens) with a push fallback, 30 fps pacing, BGR24 -> NV12 (BT.601), nearest-neighbour scaling,
  dark placeholder when no fresh frame arrives for 1.5 s. Debug log: `%ProgramData%\GestureFX\vcam-source.log`.
* `src/gfxvcam_host.cpp` – `run` (create the camera, print `READY`, stay until stdin closes), `register|unregister
  [user|machine]`. `IMFVirtualCamera` is declared by hand (the installed SDK 10.0.19041 predates `mfvirtualcamera.h`);
  `MFCreateVirtualCamera` is loaded from `mfsensorgroup.dll`.
* `src/vcam_probe.cpp` – reads the camera back through Media Foundation like an app would; saves a BMP, prints the fps.
* `src/frame_shm.h` – the shared-file layout (also mirrored in `VirtualCamera.java`).
* `build.bat` – MSVC Build Tools (any recent version, found with vswhere) + Windows SDK. Output in `bin/` (git-ignored);
  `gfxvcam.dll` and `gfxvcam_host.exe` are also copied to `prebuilt/`, which is **committed** so that users need no
  compiler: `tools/setup-vcam.ps1` copies them to `bin/`. Rebuild and commit `prebuilt/` after changing the C++ code.

Registration must be **machine-wide** (HKLM): with a per-user (HKCU) registration the Frame Server (LocalService) fails
with `0x80070003` and "Streams: 0". `tools/setup-vcam.ps1` does it with a UAC prompt. The DLL stays loaded by the Frame
Server for a while after the camera stops; rebuild it after `net stop FrameServer` (admin) or a few idle minutes.
