package dev.gesturefx.hud;

import java.awt.Color;
import java.awt.Font;
import java.awt.font.TextAttribute;
import java.io.File;
import java.util.Map;

/** Design tokens for the HUD ("HUD / Sci-Fi FUI": dark glass, terminal green, cyan + magenta accents, mono type). */
public final class Theme {
    private Theme() {}

    public static final Color BG = new Color(0x0D1117);
    public static final Color PANEL = new Color(13, 17, 23, 188);
    public static final Color FG = new Color(0xE6EDF3);
    public static final Color MUTED = new Color(0x94A3B8);
    public static final Color BORDER = new Color(255, 255, 255, 34);
    public static final Color PRIMARY = new Color(0x2BFF88);
    public static final Color CYAN = new Color(0x22E5FF);
    public static final Color MAGENTA = new Color(0xFF4FD8);
    public static final Color AMBER = new Color(0xFFC107);
    public static final Color ALERT = new Color(0xFF5C5C);
    public static final Color TRACK = new Color(255, 255, 255, 26);

    /** Order of Face.EMOTIONS: angry, disgust, fear, happy, neutral, sad, surprise. */
    public static final Color[] EMOTION = {
        new Color(0xFF5C5C), new Color(0xA3E635), new Color(0xA78BFA), new Color(0xFACC15),
        new Color(0x94A3B8), new Color(0x4D9BFF), new Color(0xFF4FD8)};

    private static final Font BASE = load();

    private static Font load() {
        for (String p : new String[] {"assets/ShareTechMono-Regular.ttf", "gesturefx/assets/ShareTechMono-Regular.ttf"}) {
            File f = new File(p);
            if (f.exists()) {
                try {
                    return Font.createFont(Font.TRUETYPE_FONT, f);
                } catch (Exception ignored) {
                    // fall through to the logical mono font
                }
            }
        }
        return new Font(Font.MONOSPACED, Font.PLAIN, 12);
    }

    public static Font font(double px) {
        return BASE.deriveFont((float) px);
    }

    public static Font bold(double px) {
        return BASE.deriveFont(Font.BOLD, (float) px);
    }

    /** Small-caps style label with a little letter spacing. */
    public static Font label(double px) {
        return BASE.deriveFont(Map.of(TextAttribute.SIZE, (float) px, TextAttribute.TRACKING, 0.12f));
    }

    public static Color alpha(Color c, double a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), (int) Math.max(0, Math.min(255, a * 255)));
    }
}
