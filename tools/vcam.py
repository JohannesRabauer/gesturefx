"""Virtual camera bridge for GestureFX.

The Java app writes raw BGR frames (width*height*3 bytes each) to this script's stdin; this script publishes them as a
virtual webcam through pyvirtualcam (OBS Virtual Camera backend on Windows), so Teams / Zoom / Meet / OBS can pick it.

    python tools/vcam.py --width 1280 --height 720 --fps 30 [--flip] [--device NAME] [--dry-run]

Status lines on stdout, read by the app:  READY <device>  |  ERROR <message>
--dry-run needs no camera driver and no packages; it only counts frames (used for testing the pipe).
"""
import argparse
import sys


def say(msg):
    print(msg, flush=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--width", type=int, required=True)
    ap.add_argument("--height", type=int, required=True)
    ap.add_argument("--fps", type=int, default=30)
    ap.add_argument("--flip", action="store_true", help="mirror horizontally")
    ap.add_argument("--device", default=None)
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    size = a.width * a.height * 3

    cam = None
    np = None
    if not a.dry_run:
        try:
            import numpy as np  # noqa: F811
            import pyvirtualcam
        except ImportError:
            say("ERROR pyvirtualcam is not installed (run: pip install pyvirtualcam)")
            return 2
        try:
            cam = pyvirtualcam.Camera(width=a.width, height=a.height, fps=a.fps,
                                      fmt=pyvirtualcam.PixelFormat.BGR, device=a.device)
        except Exception as e:  # driver missing, camera busy ...
            say("ERROR " + (str(e).strip().splitlines() or [type(e).__name__])[0][:120])
            return 3
        say("READY " + str(cam.device))
    else:
        say("READY dry-run")

    stdin = sys.stdin.buffer
    buf = bytearray(size)
    view = memoryview(buf)
    frames = 0
    try:
        while True:
            got = 0
            while got < size:
                n = stdin.readinto(view[got:])
                if not n:  # app closed the pipe
                    if cam:
                        cam.close()
                    say("FRAMES %d" % frames)
                    return 0
                got += n
            frames += 1
            if cam:
                frame = np.frombuffer(buf, dtype=np.uint8).reshape(a.height, a.width, 3)
                cam.send(frame[:, ::-1] if a.flip else frame)
    except KeyboardInterrupt:
        pass
    finally:
        if cam:
            cam.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
