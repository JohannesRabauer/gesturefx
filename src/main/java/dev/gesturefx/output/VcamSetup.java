package dev.gesturefx.output;

import java.awt.Component;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/**
 * One-time setup of the built-in Windows 11 virtual camera: explains it in a dialog and, on request, runs
 * {@code tools/setup-vcam.ps1} (which asks for administrator rights through a UAC prompt).
 */
public final class VcamSetup {
    private VcamSetup() {
    }

    public static boolean isWindows() {
        return System.getProperty("os.name", "").startsWith("Windows");
    }

    private static Path script() {
        return Path.of(System.getProperty("gesturefx.vcamSetup", "tools/setup-vcam.ps1"));
    }

    /**
     * Shows the "virtual camera needs a one-time setup" dialog and runs the setup when the user agrees. Blocks until
     * the dialog (and the setup) is done, so call it from a background thread. Returns true when the setup ran
     * successfully.
     */
    public static boolean offer(Component parent) {
        String[] options = {"Set up now", "Not now"};
        int[] choice = {-1};
        String text = """
            The virtual camera ("GestureFX Camera" in Teams, Zoom and Meet) needs a one-time setup on this PC.

            Setup registers a small camera component with Windows. Windows will ask for administrator
            permission once (UAC prompt). It needs Windows 11 and nothing else: no OBS, no Python, no driver.

            You can run it later yourself:   .\\tools\\setup-vcam.ps1
            (Remove it again with:           .\\tools\\setup-vcam.ps1 -Remove)

            Set it up now?""";
        try {
            SwingUtilities.invokeAndWait(() -> choice[0] = JOptionPane.showOptionDialog(parent, text,
                "GestureFX virtual camera", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]));
        } catch (Exception e) {
            return false;
        }
        if (choice[0] != 0) return false;
        if (!isWindows() || !Files.isRegularFile(script())) {
            message(parent, "Setup script not found: " + script().toAbsolutePath()
                + "\nStart GestureFX from the repository folder, or see the README (\"Virtual camera\").", true);
            return false;
        }
        StringBuilder log = new StringBuilder();
        int code;
        try {
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script().toString())
                .redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) log.append(line).append('\n');
            }
            code = p.waitFor();
        } catch (IOException e) {
            message(parent, "Could not start PowerShell: " + e.getMessage(), true);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (code == 0) {
            message(parent, "Done. Press V again to switch the virtual camera on, then pick \"GestureFX Camera\" in your call app.", false);
            return true;
        }
        String tail = log.length() > 1200 ? log.substring(log.length() - 1200) : log.toString();
        message(parent, "Setup did not finish (exit code " + code + "). If you declined the administrator prompt, press V to try again.\n\n"
            + tail.trim() + "\n\nSee README, section \"Virtual camera\".", true);
        return false;
    }

    private static void message(Component parent, String text, boolean error) {
        try {
            SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(parent, text, "GestureFX virtual camera",
                error ? JOptionPane.WARNING_MESSAGE : JOptionPane.INFORMATION_MESSAGE));
        } catch (Exception ignored) {
            // no UI to show it on
        }
    }
}
