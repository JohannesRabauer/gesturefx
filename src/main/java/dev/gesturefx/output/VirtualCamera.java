package dev.gesturefx.output;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Publishes frames as a virtual webcam. Java cannot create a camera device itself, so frames are piped to
 * {@code tools/vcam.py} (pyvirtualcam / OBS Virtual Camera). Frames are handed over without ever blocking the main
 * loop: only the newest pending frame is kept.
 *
 * Properties: gesturefx.python (default "python"), gesturefx.vcamScript (default tools/vcam.py),
 * gesturefx.vcamMirror=true to mirror the output, gesturefx.vcamArgs (extra args, e.g. --dry-run).
 */
public final class VirtualCamera implements AutoCloseable {
    private Process proc;
    private OutputStream out;
    private Thread writer;
    private final Object lock = new Object();
    private byte[] pending;
    private volatile boolean running;
    private volatile String status = "OFF";
    private int w, h;
    private volatile long sent;

    /** "OFF", "STARTING", "ON <device>" or "ERROR <reason>": shown in the HUD. */
    public String status() {
        return status;
    }

    public boolean isOn() {
        return running;
    }

    public long framesSent() {
        return sent;
    }

    /** Start the bridge for frames of this size. Does nothing when already running. */
    public synchronized void start(int width, int height) {
        if (running) return;
        w = width;
        h = height;
        List<String> cmd = new ArrayList<>(List.of(System.getProperty("gesturefx.python", "python"),
            System.getProperty("gesturefx.vcamScript", "tools/vcam.py"),
            "--width", String.valueOf(w), "--height", String.valueOf(h), "--fps", "30"));
        if (Boolean.getBoolean("gesturefx.vcamMirror")) cmd.add("--flip");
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
            pending = data.clone();
            lock.notifyAll();
        }
    }

    private void readStatus(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("READY ")) status = "ON " + line.substring(6);
                else if (line.startsWith("ERROR ")) status = line;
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
                out.write(frame);
                out.flush();
                sent++;
            } catch (IOException e) {
                running = false;
                if (!status.startsWith("ERROR")) status = "ERROR helper stopped";
                return;
            }
        }
    }

    public synchronized void stop() {
        boolean was = running;
        running = false;
        synchronized (lock) {
            lock.notifyAll();
        }
        try {
            if (out != null) out.close();
        } catch (IOException ignored) {
            // already closed
        }
        if (proc != null) {
            try {
                if (!proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) proc.destroyForcibly();
            } catch (InterruptedException e) {
                proc.destroyForcibly();
                Thread.currentThread().interrupt();
            }
            proc = null;
        }
        if (was || !status.startsWith("ERROR")) status = "OFF";
    }

    @Override
    public void close() {
        stop();
    }
}
