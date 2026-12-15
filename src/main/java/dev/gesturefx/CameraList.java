package dev.gesturefx;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The cameras that can be selected, in OpenCV index order. GestureFX's own virtual camera is left out so the app never
 * films itself. On Windows the names come from {@code native/vcam/bin/gfxvcam_host.exe list} (DirectShow order, the
 * same as OpenCV's CAP_DSHOW index); without it the cameras are just numbered.
 */
public final class CameraList {
    public record Cam(int index, String name) { }

    public static final String OWN = "GestureFX Camera";

    private CameraList() { }

    private static String os() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    }

    /** The OpenCV capture backend for this OS (DirectShow / AVFoundation / V4L2). */
    public static int api() {
        String o = os();
        if (o.startsWith("windows")) return org.bytedeco.opencv.global.opencv_videoio.CAP_DSHOW;
        if (o.startsWith("mac")) return org.bytedeco.opencv.global.opencv_videoio.CAP_AVFOUNDATION;
        return org.bytedeco.opencv.global.opencv_videoio.CAP_V4L2;
    }

    /**
     * Selectable cameras without our own virtual camera. {@code current} is the index that is already open (never
     * probed again).
     */
    public static List<Cam> list(int current) {
        List<Cam> all = os().startsWith("windows") ? windows() : os().contains("linux") ? linux() : new ArrayList<>();
        all.removeIf(c -> c.name().contains(OWN));
        if (all.isEmpty()) all = probe(current); // names unknown (macOS, or no helper): just number what opens
        return all;
    }

    private static List<Cam> probe(int current) {
        List<Cam> all = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            if (i == current) {
                all.add(new Cam(i, "CAMERA " + i));
                continue;
            }
            try (org.bytedeco.opencv.opencv_videoio.VideoCapture c = new org.bytedeco.opencv.opencv_videoio.VideoCapture(i, api())) {
                if (c.isOpened()) all.add(new Cam(i, "CAMERA " + i));
            }
        }
        return all;
    }

    /** Linux: /dev/videoN capture nodes with their names; v4l2loopback / dummy devices are virtual cameras. */
    private static List<Cam> linux() {
        List<Cam> all = new ArrayList<>();
        Path root = Path.of("/sys/class/video4linux");
        if (!Files.isDirectory(root)) return all;
        try (var dirs = Files.list(root)) {
            dirs.filter(d -> d.getFileName().toString().matches("video\\d+")).forEach(d -> {
                try {
                    String name = Files.readString(d.resolve("name")).trim();
                    Path idx = d.resolve("index"); // metadata nodes of one camera have index > 0
                    if (Files.exists(idx) && !Files.readString(idx).trim().equals("0")) return;
                    String low = name.toLowerCase(Locale.ROOT);
                    if (low.contains("loopback") || low.contains("dummy")) return;
                    all.add(new Cam(Integer.parseInt(d.getFileName().toString().substring(5)), name));
                } catch (Exception ignored) {
                    // unreadable node
                }
            });
        } catch (Exception ignored) {
            // no listing
        }
        all.sort(java.util.Comparator.comparingInt(Cam::index));
        return all;
    }

    private static List<Cam> windows() {
        List<Cam> all = new ArrayList<>();
        Path host = Path.of(System.getProperty("gesturefx.vcamHost", "native/vcam/bin/gfxvcam_host.exe"));
        if (Files.isRegularFile(host)) {
            try {
                Process p = new ProcessBuilder(host.toString(), "list").redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (!line.startsWith("CAM ")) continue;
                        String[] parts = line.split(" ", 3);
                        all.add(new Cam(Integer.parseInt(parts[1]), parts.length > 2 ? parts[2] : "camera " + parts[1]));
                    }
                }
                p.waitFor(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                all.clear();
            }
        }
        return all;
    }
}
