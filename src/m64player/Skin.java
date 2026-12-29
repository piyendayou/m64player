package m64player;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Skin: texture/default.bmp (next to the jar). The bmp holds the background screen and every moving part;
 * texture/default.txt (optional) says where each part is in the bmp ("name x y w h").
 */
final class Skin {
    /** Built-in places (the layout of the default.bmp that comes with the player). */
    private static final String DEFAULT_MAP = "screen,0,111,640,398 font_text,0,0,96,32 font_lit,98,0,96,32 font_orange,196,0,96,32 font_dim,294,0,96,32 font_muted,392,0,96,32 btn_stop_off,0,34,40,14 btn_play_off,42,34,40,14 btn_pause_off,84,34,48,14 btn_repeat_off,134,34,56,14 btn_bank_off,192,34,72,14 btn_2x_off,266,34,24,14 btn_frame_on,292,34,14,14 btn_stop_on,0,50,40,14 btn_play_on,42,50,40,14 btn_pause_on,84,50,48,14 btn_repeat_on,134,50,56,14 btn_bank_on,192,50,72,14 btn_2x_on,266,50,24,14 btn_wait_on,292,50,40,14 pan_ch_on_00,0,66,13,13 pan_ch_on_01,15,66,13,13 pan_ch_on_02,30,66,13,13 pan_ch_on_03,45,66,13,13 pan_ch_on_04,60,66,13,13 pan_ch_on_05,75,66,13,13 pan_ch_on_06,90,66,13,13 pan_ch_on_07,105,66,13,13 pan_ch_on_08,120,66,13,13 pan_ch_on_09,135,66,13,13 pan_ch_on_10,150,66,13,13 pan_ch_on_11,165,66,13,13 pan_ch_on_12,180,66,13,13 pan_ch_on_13,195,66,13,13 pan_ch_on_14,210,66,13,13 pan_ch_on_15,225,66,13,13 pan_ch_on_16,240,66,13,13 pan_ch_off_00,255,66,13,13 pan_ch_off_01,270,66,13,13 pan_ch_off_02,285,66,13,13 pan_ch_off_03,300,66,13,13 pan_ch_off_04,315,66,13,13 pan_ch_off_05,330,66,13,13 pan_ch_off_06,345,66,13,13 pan_ch_off_07,360,66,13,13 pan_ch_off_08,375,66,13,13 pan_ch_off_09,390,66,13,13 pan_ch_off_10,405,66,13,13 pan_ch_off_11,420,66,13,13 pan_ch_off_12,435,66,13,13 pan_ch_off_13,450,66,13,13 pan_ch_off_14,465,66,13,13 pan_ch_off_15,480,66,13,13 pan_ch_off_16,495,66,13,13 key_white_off,0,81,3,10 key_white_on,5,81,3,10 key_white_mute,10,81,3,10 key_black_off,15,81,2,6 key_black_on,19,81,2,6 key_black_mute,23,81,2,6 keyboard_row,27,81,224,10 level_seg_off,253,81,20,2 level_seg_green,275,81,20,2 level_seg_yellow,297,81,20,2 level_seg_red,319,81,20,2 spectrum_seg_green,341,81,3,1 spectrum_seg_yellow,346,81,3,1 spectrum_seg_red,351,81,3,1 spectrum_peak,356,81,3,1 progress_fill,0,93,372,8 loop_marker,374,93,2,14 volume_fill,378,93,95,8 dial_off,475,93,13,13 dial_on_0,490,93,13,13 dial_on_1,505,93,13,13 dial_on_2,520,93,13,13 dial_on_3,535,93,13,13 dial_on_4,550,93,13,13";

    final BufferedImage sheet;
    private final Map<String, BufferedImage> parts = new HashMap<String, BufferedImage>();
    final File file;

    private Skin(BufferedImage sheet, File file) { this.sheet = sheet; this.file = file; }

    /** Width of one character (the font sheets are 6x8 per character). */
    static final int ADV = 6;
    /** Characters the font sheets do not have (outside 32-95, e.g. Japanese file names) are drawn with this. */
    private static final java.awt.Font FALLBACK = new java.awt.Font(java.awt.Font.DIALOG, java.awt.Font.PLAIN, 9);

    /**
     * Loads dir/texture/default.bmp (with texture/default.txt). When it is not there or cannot be read,
     * the copy built into the jar (m64player/default.bmp) is used, so there is always a skin.
     */
    static Skin load(File dir) {
        File bmp = new File(new File(dir, "texture"), "default.bmp");
        Skin s = bmp.isFile() ? loadFile(bmp) : null;
        return s != null ? s : builtIn();
    }

    /** The skin built into the jar. */
    static Skin builtIn() {
        try (java.io.InputStream in = Skin.class.getResourceAsStream("default.bmp")) {
            if (in == null) return null;
            BufferedImage src = ImageIO.read(in);
            return src == null ? null : make(src, null);
        } catch (Exception ex) {
            return null;
        }
    }

    private static Skin loadFile(File bmp) {
        try {
            BufferedImage src = ImageIO.read(bmp);
            if (src == null) return null;
            return make(src, bmp);
        } catch (Exception ex) {
            return null;
        }
    }

    private static Skin make(BufferedImage src, File bmp) throws java.io.IOException {
        {
            BufferedImage img = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
            Skin s = new Skin(img, bmp);
            Map<String, int[]> rect = new HashMap<String, int[]>();
            for (String e : DEFAULT_MAP.split(" ")) {
                String[] f = e.split(",");
                rect.put(f[0], new int[] { Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]) });
            }
            File txt = bmp == null ? null : new File(bmp.getParentFile(), "default.txt");
            if (txt != null && txt.isFile()) {
                for (String line : Files.readAllLines(txt.toPath(), StandardCharsets.UTF_8)) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] f = line.split("[\\s,]+");
                    if (f.length < 5) continue;
                    try {
                        rect.put(f[0], new int[] { Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]) });
                    } catch (NumberFormatException ignore) { }
                }
            }
            for (Map.Entry<String, int[]> e : rect.entrySet()) {
                int[] r = e.getValue();
                int x = Math.max(0, r[0]), y = Math.max(0, r[1]);
                int w = Math.min(r[2], img.getWidth() - x), h = Math.min(r[3], img.getHeight() - y);
                if (w > 0 && h > 0) s.parts.put(e.getKey(), img.getSubimage(x, y, w, h));
            }
            if (!s.parts.containsKey("screen")) return null;
            return s;
        }
    }

    BufferedImage part(String name) { return parts.get(name); }

    /** Draws a part with its top-left at (x, y). */
    void draw(Graphics2D g, String name, int x, int y) {
        BufferedImage p = parts.get(name);
        if (p != null) g.drawImage(p, x, y, null);
    }

    /** Draws only the left w pixels of a part (progress / volume bars). */
    void drawWidth(Graphics2D g, String name, int x, int y, int w) {
        BufferedImage p = parts.get(name);
        if (p == null || w <= 0) return;
        w = Math.min(w, p.getWidth());
        g.drawImage(p, x, y, x + w, y + p.getHeight(), 0, 0, w, p.getHeight(), null);
    }

    /** Copies a piece of the background screen back (to clear an area before drawing over it). */
    void restore(Graphics2D g, int x, int y, int w, int h) {
        BufferedImage s = parts.get("screen");
        if (s == null) return;
        int x1 = Math.min(s.getWidth(), x + w), y1 = Math.min(s.getHeight(), y + h);
        if (x1 > x && y1 > y) g.drawImage(s, x, y, x1, y1, x, y, x1, y1, null);
    }

    /** The font sheet for one of the text colours, or null. */
    String fontFor(Color c, Color text, Color lit, Color orange, Color dim, Color muted) {
        if (c.equals(text)) return "font_text";
        if (c.equals(lit)) return "font_lit";
        if (c.equals(orange)) return "font_orange";
        if (c.equals(dim)) return "font_dim";
        if (c.equals(muted)) return "font_muted";
        return null;
    }

    private final Map<String, BufferedImage> glyphs = new HashMap<String, BufferedImage>();
    private final Map<String, Color> fontColors = new HashMap<String, Color>();

    /** The colour of a font sheet (its brightest pixel). */
    private Color fontColor(String font) {
        Color c = fontColors.get(font);
        if (c != null) return c;
        BufferedImage f = parts.get(font);
        int best = 0xFFFFFF, bl = -1;
        if (f != null) for (int y = 0; y < f.getHeight(); y++) for (int x = 0; x < f.getWidth(); x++) {
            int rgb = f.getRGB(x, y) & 0xFFFFFF, l = ((rgb >> 16) & 255) + ((rgb >> 8) & 255) + (rgb & 255);
            if (l > bl) { bl = l; best = rgb; }
        }
        c = new Color(best);
        fontColors.put(font, c);
        return c;
    }

    /** Text without a font sheet (only if a skin has none): the system font. */
    static int plainText(Graphics2D g, String s, int x, int y, Color c) {
        g.setColor(c);
        g.setFont(FALLBACK);
        g.drawString(s, x, y + 8);
        return g.getFontMetrics(FALLBACK).stringWidth(s);
    }

    /** Text from a font sheet (characters 32-95, 16 per row, 6x8 each). Black is see-through. */
    int text(Graphics2D g, String font, String s, int x, int y) {
        BufferedImage f = glyphs.get(font);
        if (f == null) {
            BufferedImage src = parts.get(font);
            if (src == null) return 0;
            f = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
            for (int yy = 0; yy < src.getHeight(); yy++)
                for (int xx = 0; xx < src.getWidth(); xx++) {
                    int rgb = src.getRGB(xx, yy) & 0xFFFFFF;
                    f.setRGB(xx, yy, rgb == 0 ? 0 : 0xFF000000 | rgb);
                }
            glyphs.put(font, f);
        }
        int cx = x;
        for (int i = 0; i < s.length(); i++) {
            char c0 = s.charAt(i);
            int ch = Character.toUpperCase(c0);
            if (ch >= 32 && ch < 96) {
                if (ch > 32) {
                    int sx = ((ch - 32) % 16) * 6, sy = ((ch - 32) / 16) * 8;
                    g.drawImage(f, cx, y, cx + 6, y + 8, sx, sy, sx + 6, sy + 8, null);
                }
                cx += ADV;
            } else { // not in the sheet: the system font, in the colour of this sheet
                g.setColor(fontColor(font));
                g.setFont(FALLBACK);
                g.drawString(String.valueOf(c0), cx, y + 8);
                cx += g.getFontMetrics(FALLBACK).charWidth(c0);
            }
        }
        return cx - x;
    }
}
