package dev.gesturefx.output;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Publishes frames as a virtual webcam. Frames are handed over without ever blocking the main loop: only the newest
 * pending frame is kept.
 *
 * Two back ends:
 * <ul>
 * <li><b>native</b> (preferred, Windows 11): {@code native/vcam/bin/gfxvcam_host.exe} creates a Windows built-in
 * virtual camera "GestureFX Camera" (Media Foundation, no OBS, no Python, no driver). The frames reach its media
 * source through a shared file in %ProgramData%\GestureFX. Needs a one-time registration, see
 * {@code tools/setup-vcam.ps1}.</li>
 * <li><b>python</b> (fallback): frames are piped to {@code tools/vcam.py} (pyvirtualcam / OBS Virtual Camera).</li>
 * </ul>
 *
 * Properties: gesturefx.vcamBackend = auto (default) | native | python; gesturefx.vcamHost (host exe);
 * gesturefx.vcamMirror=true to mirror the output; gesturefx.python, gesturefx.vcamScript, gesturefx.vcamArgs (python
 * back end, e.g. --dry-run).
 */
public final class VirtualCamera implements AutoCloseable {
    // shared frame file layout, see native/vcam/src/frame_shm.h
    private static final int MAGIC = 0x56584647, VERSION = 1, HEADER = 64, FORMAT_BGR24 = 1;
    private static final int MAX_BYTES = 1920 * 1080 * 3;

    private Process proc;
    private OutputStream out; // python back end: frames go through stdin
    private MappedByteBuffer map; // native back end: frames go into the shared file
    private FileChannel mapChannel;
    private long counter;
    private Thread writer;
    private final Object lock = new Object();
    private byte[] pending;
    private volatile boolean running;
    private volatile String status = "OFF";
    private volatile boolean setupNeeded;
    private int w, h;
    private volatile long sent;
    private boolean mirror;
    private byte[] flipped;

    /** "OFF", "STARTING", "ON <device>" or "ERROR <reason>": shown in the HUD. */
    public String status() {
        return status;
    }

    /** True when the last start failed only because the built-in camera was never set up (see {@link VcamSetup}). */
    public boolean setupNeeded() {
        return setupNeeded;
    }

    public boolean isOn() {
        return running;
    }

    public long framesSent() {
        return sent;
    }

    private static Path hostExe() {
        return Path.of(System.getProperty("gesturefx.vcamHost", "native/vcam/bin/gfxvcam_host.exe"));
    }

    private static Path frameFile() {
        String pd = System.getenv("ProgramData");
        return Path.of(pd != null ? pd : "C:\\ProgramData", "GestureFX", "vcam.frame");
    }

    /** Start the bridge for frames of this size. Does nothing when already running. */
    public synchronized void start(int width, int height) {
        if (running) return;
        w = width;
        h = height;
        mirror = Boolean.getBoolean("gesturefx.vcamMirror");
        setupNeeded = false;
        String backend = System.getProperty("gesturefx.vcamBackend", "auto").toLowerCase();
        boolean nativeAvailable = System.getProperty("os.name", "").startsWith("Windows") && Files.isRegularFile(hostExe());
        if (!backend.equals("python") && nativeAvailable && w * h * 3 <= MAX_BYTES) {
            if (startNative()) return;
            if (backend.equals("native") || !Files.isRegularFile(Path.of(System.getProperty("gesturefx.vcamScript", "tools/vcam.py")))) return;
            // auto: fall through to python; keep the native error text if python cannot start either
        } else if (backend.equals("native")) {
            setupNeeded = VcamSetup.isWindows();
            status = "ERROR native camera not available (run tools\\setup-vcam.ps1)";
            return;
        } else if (!backend.equals("python") && VcamSetup.isWindows()) {
            setupNeeded = true; // Windows without the helper next to the app: ask the user to set it up
        }
        startPython();
    }

    private boolean startNative() {
        try {
            Path f = frameFile();
            Files.createDirectories(f.getParent());
            mapChannel = FileChannel.open(f, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.READ,
                java.nio.file.StandardOpenOption.WRITE);
            map = mapChannel.map(FileChannel.MapMode.READ_WRITE, 0, HEADER + MAX_BYTES);
            map.order(ByteOrder.LITTLE_ENDIAN);
            map.putLong(24, 0);
            map.putInt(4, VERSION);
            map.putInt(8, w);
            map.putInt(12, h);
            map.putInt(16, FORMAT_BGR24);
            map.putInt(20, 0);
            map.putInt(0, MAGIC);
            counter = 0;
        } catch (IOException | RuntimeException e) {
            closeMap();
            status = "ERROR shared frame file: " + e.getMessage();
            return false;
        }
        try {
            proc = new ProcessBuilder(hostExe().toString(), "run").redirectErrorStream(true).start();
        } catch (IOException e) {
            closeMap();
            status = "ERROR cannot run gfxvcam_host";
            return false;
        }
        running = true;
        status = "STARTING";
        pending = null;
        sent = 0;
        Process p = proc;
        Thread reader = new Thread(() -> readStatus(p), "gesturefx-vcam-status");
        reader.setDaemon(true);
        reader.start();
        writer = new Thread(this::writeLoop, "gesturefx-vcam-writer");
        writer.setDaemon(true);
        writer.start();
        // the host reports ERROR quickly (e.g. not registered): wait briefly so "auto" can fall back to python
        long end = System.currentTimeMillis() + 4000;
        while (System.currentTimeMillis() < end && status.equals("STARTING") && running) {
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (status.startsWith("ERROR") || !running) {
            String err = status;
            stop();
            status = err.startsWith("ERROR") ? err : "ERROR gfxvcam_host stopped";
            return false;
        }
        return true;
    }

    private void startPython() {
        List<String> cmd = new ArrayList<>(List.of(System.getProperty("gesturefx.python", System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3"),
            System.getProperty("gesturefx.vcamScript", "tools/vcam.py"),
            "--width", String.valueOf(w), "--height", String.valueOf(h), "--fps", "30"));
        if (mirror) cmd.add("--flip");
        String extra = System.getProperty("gesturefx.vcamArgs", "");
        if (!extra.isBlank()) cmd.addAll(List.of(extra.trim().split("\\s+")));
        try {
            proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        } catch (IOException e) {
            status = "ERROR cannot run python";
            return;
        }
        out = proc.getOutputStream();
        running = true;
        status = "STARTING";
        pending = null;
        sent = 0;
        Process p = proc;
        Thread reader = new Thread(() -> readStatus(p), "gesturefx-vcam-status");
        reader.setDaemon(true);
        reader.start();
        writer = new Thread(this::writeLoop, "gesturefx-vcam-writer");
        writer.setDaemon(true);
        writer.start();
    }

    /** Offer a frame (TYPE_3BYTE_BGR, the size given to start). Never blocks. */
    public void send(BufferedImage img) {
        if (!running || img.getWidth() != w || img.getHeight() != h || img.getType() != BufferedImage.TYPE_3BYTE_BGR) return;
        byte[] data = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
        synchronized (lock) {
            if (pending == null || pending.length != data.length) pending = new byte[data.length];
            System.arraycopy(data, 0, pending, 0, data.length);
            lock.notifyAll();
        }
    }

    private void readStatus(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("READY ")) status = "ON " + line.substring(6);
                else if (line.startsWith("ERROR ")) {
                    status = line;
                    if (line.contains("NOT_REGISTERED")) setupNeeded = true;
                }
                if (Boolean.getBoolean("gesturefx.debug")) System.out.println("[vcam] " + line);
            }
        } catch (IOException ignored) {
            // process ended
        }
        if (p == proc) { // helper exited by itself: keep an error text, otherwise go back to OFF
            running = false;
            if (!status.startsWith("ERROR")) status = "OFF";
        }
    }

    private void writeLoop() {
        while (running) {
            byte[] frame;
            synchronized (lock) {
                while (pending == null && running) {
                    try {
                        lock.wait(200);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                frame = pending;
                pending = null;
            }
            if (frame == null) continue;
            try {
                if (map != null) writeShared(frame);
                else {
                    out.write(frame);
                    out.flush();
                }
                sent++;
            } catch (IOException | RuntimeException e) {
                running = false;
                if (!status.startsWith("ERROR")) status = "ERROR helper stopped";
                return;
            }
        }
    }

    /** Pixels first, then the counter, so the reader never sees a half-written frame as new. */
    private void writeShared(byte[] frame) {
        byte[] src = frame;
        if (mirror) {
            if (flipped == null || flipped.length != frame.length) flipped = new byte[frame.length];
            int row = w * 3;
            for (int y = 0; y < h; y++) {
                int o = y * row;
                for (int x = 0; x < w; x++) {
                    int s = o + x * 3, d = o + (w - 1 - x) * 3;
                    flipped[d] = frame[s];
                    flipped[d + 1] = frame[s + 1];
                    flipped[d + 2] = frame[s + 2];
                }
            }
            src = flipped;
        }
        map.put(HEADER, src, 0, src.length);
        map.putLong(24, ++counter);
    }

    private void closeMap() {
        map = null;
        try {
            if (mapChannel != null) mapChannel.close();
        } catch (IOException ignored) {
            // nothing to do
        }
        mapChannel = null;
    }

    public synchronized void stop() {
        boolean was = running;
        running = false;
        synchronized (lock) {
            lock.notifyAll();
        }
        if (writer != null && writer != Thread.currentThread()) {
            try {
                writer.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            if (out != null) out.close();
            else if (proc != null) proc.getOutputStream().close(); // native host exits when stdin closes
        } catch (IOException ignored) {
            // already closed
        }
        out = null;
        if (proc != null) {
            try {
                if (!proc.waitFor(3, TimeUnit.SECONDS)) proc.destroyForcibly();
            } catch (InterruptedException e) {
                proc.destroyForcibly();
                Thread.currentThread().interrupt();
            }
            proc = null;
        }
        if (map != null) {
            // leave a stale counter so the camera falls back to its placeholder
            closeMap();
        }
        if (was || !status.startsWith("ERROR")) status = "OFF";
    }

    @Override
    public void close() {
        stop();
    }
}
