package m64player;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** visallizer */
final class Visualizer extends JPanel {
    private static final long serialVersionUID = 1L;

    interface Host {
        void play();
        void stop();
        void pause();
        void toggleRepeat();
        void showBank();
        void seek(double sec);
        void toggleMute(int ch);
        boolean isMuted(int ch);
        void solo(int ch);
        /** Mouse wheel on the BANK button: +1 = next bank, -1 = previous bank. */
        void stepBank(int dir);
    }

    static final int W = 640, H = 398;
    private static final int NCH = 16;
    private static final int FFT_N = 2048, BARS = 44;

    private static final Color BG = Color.BLACK;
    private static final Color GREEN = new Color(0x30c830);
    private static final Color ORANGE = new Color(0xf0a030);
    private static final Color DIM = new Color(0x805818);
    private static final Color DIMGREEN = new Color(0x185018);
    private static final Color WHITEKEY = new Color(0xd8d0b0);
    private static final Color BLACKKEY = new Color(0x403828);
    private static final Color LIT = new Color(0xffe838);
    private static final Color KEYON = new Color(0xff2828);       // red
    private static final Color KEYMUTE = new Color(0x6a2020);     // dark red
    private static final Color MUTED = new Color(0xe82020);
    private static final Color TEXT = new Color(0xffd070);

    private static final String[] PAGE_NAMES = { "LEVEL", "CHANNEL", "EFFECT" };
    private static final String[] NOTE_NAMES = { "C-", "C#", "D-", "D#", "E-", "F-", "F#", "G-", "G#", "A-", "A#", "B-" };
    private static final boolean[] IS_WHITE = { true, false, true, false, true, true, false, true, false, true, false, true };
    private static final int[] WHITE_INDEX = { 0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6 };
    private static final int KEY_LO = 3, KEY_HI = 98; // octave0~8

    private final Host host;
    private final AudioOut audio;
    private final BufferedImage buf = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
    private int scale = 1;

    private SeqSim.Song song;
    private Renderer.Result rendered;
    private SeqSim.Note[] sorted = new SeqSim.Note[0];
    private double[][][] ctlT = new double[SeqSim.Ctl.KINDS][NCH][0], ctlV = new double[SeqSim.Ctl.KINDS][NCH][0];
    private String songName = "", dateText = "", timeText = "";
    private String status = " ";
    private boolean busy, repeat;
    private int bank;
    private String sourceText = "";

    private int page;
    private final double[] angle = new double[NCH];
    private final float[] lvDisp = new float[NCH + 1];
    private final float[] barDisp = new float[BARS], barPeak = new float[BARS];
    private final double[] re = new double[FFT_N], im = new double[FFT_N], win = new double[FFT_N];
    int debugPos = -1;
    private long lastNs = System.nanoTime();

    private final class Btn {
        final String label; final int x, y, w, h; final Runnable action;
        Btn(String label, int x, int y, int w, int h, Runnable action) { this.label = label; this.x = x; this.y = y; this.w = w; this.h = h; this.action = action; }
        boolean hit(int px, int py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }
    private final List<Btn> buttons = new ArrayList<Btn>();
    private Btn pressed;
    private boolean draggingVol;
    private static final int VOL_X = 322, VOL_W = 96;

    private static boolean inVol(int x, int y) { return x >= VOL_X - 4 && x < VOL_X + VOL_W + 4 && y >= 48 && y < 62; }
    private void setVol(int x) { audio.setVolume((x - VOL_X) / (float) VOL_W); }
    private Btn bStop, bPlay, bPause, bRepeat, bBank, bScale;
    private boolean draggingSeek;
    private static final int BAR_X = 76, BAR_W = 371;
    private static boolean inBar(int x, int y) { return x >= BAR_X - 2 && x < BAR_X + BAR_W + 4 && y >= 32 && y < 48; }
    private void seekAt(int x) {
        if (song == null || song.length <= 0) return;
        double f = Math.max(0, Math.min(1, (x - BAR_X) / (double) BAR_W));
        host.seek(f * song.length);
    }

    Visualizer(AudioOut audio, Host host) {
        this.audio = audio;
        this.host = host;
        setBackground(BG);
        setFocusable(true);
        for (int i = 0; i < FFT_N; i++) win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FFT_N - 1));

        bStop = add("STOP", 4, 14, 40, 14, new Runnable() { public void run() { Visualizer.this.host.stop(); } });
        bPlay = add("PLAY", 48, 14, 40, 14, new Runnable() { public void run() { Visualizer.this.host.play(); } });
        bPause = add("PAUSE", 92, 14, 48, 14, new Runnable() { public void run() { Visualizer.this.host.pause(); } });
        bRepeat = add("REPEAT", 148, 14, 56, 14, new Runnable() { public void run() { Visualizer.this.host.toggleRepeat(); } });
        bBank = add("BANK", 208, 14, 72, 14, new Runnable() { public void run() { Visualizer.this.host.showBank(); } });
        bScale = add("2X", 376, 14, 24, 14, new Runnable() { public void run() { setScale(scale == 1 ? 2 : 1); } });

        addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                int x = e.getX() / scale, y = e.getY() / scale;
                for (Btn b : buttons) if (b.hit(x, y)) { pressed = b; return; }
                if (inVol(x, y)) { draggingVol = true; setVol(x); return; }
                if (inBar(x, y)) { draggingSeek = true; seekAt(x); return; }
                if (y >= 84 && y < 196 && SwingUtilities.isRightMouseButton(e)) { 
                    Visualizer.this.host.solo((x >= 320 ? 8 : 0) + (y - 84) / 14);
                    return;
                }
                if (SwingUtilities.isRightMouseButton(e)) return;
                if (y >= 84 && y < 196 && e.getClickCount() == 2) { 
                    int c = (x >= 320 ? 8 : 0) + (y - 84) / 14;
                    Visualizer.this.host.toggleMute(c);
                    return;
                }
                if (y >= 200 && y < 348) page = (page + 1) % PAGE_NAMES.length; // anywhere in CHANNEL INFORMATION
            }
            public void mouseReleased(MouseEvent e) {
                draggingVol = false;
                draggingSeek = false;
                Btn b = pressed;
                pressed = null;
                if (b != null && b.hit(e.getX() / scale, e.getY() / scale)) b.action.run();
            }
        });
        addMouseMotionListener(new MouseAdapter() {
            public void mouseDragged(MouseEvent e) {
                if (draggingVol) setVol(e.getX() / scale);
                if (draggingSeek) seekAt(e.getX() / scale);
            }
        });
        addMouseWheelListener(e -> {
            int r = e.getWheelRotation();
            if (r == 0) return;
            if (bBank.hit(e.getX() / scale, e.getY() / scale)) host.stepBank(r > 0 ? 1 : -1); // on BANK: choose the bank
            else audio.setVolume(audio.getVolume() - r * 0.05f);                              // elsewhere: volume
        });
        new Timer(16, e -> repaint()).start();
    }

    private Btn add(String label, int x, int y, int w, int h, Runnable a) {
        Btn b = new Btn(label, x, y, w, h, a);
        buttons.add(b);
        return b;
    }

    void setScale(int s) {
        scale = s;
        setPreferredSize(new Dimension(W * s, H * s));
        revalidate();
        java.awt.Window w = SwingUtilities.getWindowAncestor(this);
        if (w != null) { w.pack(); }
    }

    int getScale() { return scale; }

    void setStatus(String s) { status = s; }
    void setBusy(boolean b) { busy = b; }
    void setRepeat(boolean r) { repeat = r; }
    void setBank(int b, String source) { bank = b; sourceText = source; }

    void setSong(SeqSim.Song s, File f) {
        song = s;
        rendered = null;
        if (s == null) { sorted = new SeqSim.Note[0]; songName = ""; dateText = ""; timeText = ""; return; }
        sorted = s.notes.toArray(new SeqSim.Note[0]);
        Arrays.sort(sorted, new Comparator<SeqSim.Note>() {
            public int compare(SeqSim.Note a, SeqSim.Note b) { return Double.compare(a.t, b.t); }
        });
        for (int k = 0; k < SeqSim.Ctl.KINDS; k++) {
            for (int c = 0; c < NCH; c++) {
                List<SeqSim.Ctl> l = new ArrayList<SeqSim.Ctl>();
                for (SeqSim.Ctl e : s.ctl) if (e.kind == k && e.ch == c) l.add(e);
                ctlT[k][c] = new double[l.size()];
                ctlV[k][c] = new double[l.size()];
                for (int i = 0; i < l.size(); i++) { ctlT[k][c][i] = l.get(i).t; ctlV[k][c][i] = l.get(i).v; }
            }
        }
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        songName = dot > 0 ? n.substring(0, dot) : n;
        dateText = "";
        try {
            BasicFileAttributes a = Files.readAttributes(f.toPath(), BasicFileAttributes.class);
            dateText = new SimpleDateFormat("yyyy/MM/dd").format(new Date(a.creationTime().toMillis()));
        } catch (Exception ignore) { }
        timeText = fmt(s.length);
    }

    void setRendered(Renderer.Result r) { rendered = r; }

    // ---- skin (texture/default.bmp) ----
    private Skin skin;
    void setSkin(Skin s) { skin = s; }
    Skin getSkin() { return skin; }
    private int txt(Graphics2D g, String s, int x, int y, Color c) {
        if (skin != null) {
            String f = skin.fontFor(c, TEXT, LIT, ORANGE, DIM, MUTED);
            if (f != null && skin.part(f) != null) return skin.text(g, f, s, x, y);
        }
        return Skin.plainText(g, s, x, y, c);
    }

    private static String fmt(double sec) {
        int s = (int) sec;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }
    protected void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = buf.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        try { draw(g); } finally { g.dispose(); }
        Graphics2D g2 = (Graphics2D) g0;
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g2.drawImage(buf, 0, 0, W * scale, H * scale, null);
    }

    private static void rect(Graphics2D g, int x, int y, int w, int h, Color c) {
        g.setColor(c);
        g.drawRect(x, y, w - 1, h - 1);
    }

    private static void fill(Graphics2D g, int x, int y, int w, int h, Color c) {
        g.setColor(c);
        g.fillRect(x, y, w, h);
    }

    private static String noteName(int p) {
        int pc = Math.floorMod(p - 39, 12);
        int oct = 3 + Math.floorDiv(p - 39, 12);
        return NOTE_NAMES[pc] + oct;
    }

    private static final int[][] CHORD_SET = {
        { 0, 4, 7 }, { 0, 3, 7 }, { 0, 3, 6 }, { 0, 4, 8 }, { 0, 5, 7 }, { 0, 2, 7 },
        { 0, 4, 7, 10 }, { 0, 4, 7, 11 }, { 0, 3, 7, 10 }, { 0, 3, 6, 9 }, { 0, 3, 6, 10 },
        { 0, 4, 7, 9 }, { 0, 3, 7, 9 }, { 0, 2, 4, 7 }, { 0, 2, 3, 7 },
        { 0, 4, 10 }, { 0, 3, 10 }, { 0, 4, 11 }, { 0, 7 } };
    private static final String[] CHORD_NAME = {
        "", "MIN", "DIM", "AUG", "SUS4", "SUS2",
        "7", "MAJ7", "MIN7", "DIM7", "M7B5",
        "6", "MIN6", "ADD9", "MADD9",
        "7", "MIN7", "MAJ7", "5" };
    private static final String[] ROOT_NAME = { "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B" };

    /** chord visualizer */
    static String chordName(boolean[] pcs, int bass) {
        int cnt = 0;
        for (boolean b : pcs) if (b) cnt++;
        if (cnt < 2) return null;
        String best = null;
        int bestScore = -1;
        for (int root = 0; root < 12; root++) {
            if (!pcs[root]) continue;
            for (int i = 0; i < CHORD_SET.length; i++) {
                int[] set = CHORD_SET[i];
                if (set.length != cnt) continue;
                boolean ok = true;
                for (int iv : set) if (!pcs[(root + iv) % 12]) { ok = false; break; }
                if (!ok) continue;
                int score = (root == bass ? 100 : 0) + (set.length == 3 ? 10 : 0) - i; 
                if (score > bestScore) { bestScore = score; best = ROOT_NAME[root] + CHORD_NAME[i]; }
            }
        }
        if (best != null && bass >= 0) {
            String r = best.length() > 1 && best.charAt(1) == '#' ? best.substring(0, 2) : best.substring(0, 1);
            if (!r.equals(ROOT_NAME[bass])) best += "/" + ROOT_NAME[bass];
        }
        return best;
    }

    private double tempoAt(double t) {
        if (song == null || song.tempos.isEmpty()) return -1;
        double v = song.tempos.get(0)[1];
        for (double[] e : song.tempos) { if (e[0] <= t) v = e[1]; else break; }
        return v;
    }

    private static double ctlAt(double[] t, double[] v, double time, double def) {
        int lo = 0, hi = t.length - 1, r = -1;
        while (lo <= hi) {
            int m = (lo + hi) >>> 1;
            if (t[m] <= time) { r = m; lo = m + 1; } else hi = m - 1;
        }
        return r < 0 ? def : v[r];
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = i + k + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                    double nr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = nr;
                }
            }
        }
    }

    private void draw(Graphics2D g) {
        long now = System.nanoTime();
        double dtFrames = Math.min(4, (now - lastNs) / 16.6667e6); // 60fps
        lastNs = now;

        boolean playing = (audio.isPlaying() || debugPos >= 0) && rendered != null;
        boolean paused = playing && debugPos < 0 && audio.isPaused();
        int pos = debugPos >= 0 ? debugPos : playing ? audio.audiblePosition() : 0;
        double t = pos / (double) Renderer.RATE;

        final boolean sk = skin != null;   // skin: the background and the parts come from texture/default.bmp
        if (sk) { fill(g, 0, 0, W, H, BG); skin.draw(g, "screen", 0, 0); }
        else fill(g, 0, 0, W, H, BG);

        // --- State of channel ---
        boolean[][] on = new boolean[NCH][128];
        int[] poly = new int[NCH];
        SeqSim.Note[] last = new SeqSim.Note[NCH], cur = new SeqSim.Note[NCH];
        boolean[][] pcs = new boolean[NCH][12];
        boolean[] allPcs = new boolean[12];
        String[] chord = new String[NCH];
        int[] lowP = new int[NCH];
        Arrays.fill(lowP, 999);
        int allLow = 999;
        if (playing) {
            for (SeqSim.Note n : sorted) {
                if (n.t > t) break;
                if (n.ch < 0 || n.ch >= NCH) continue;
                last[n.ch] = n;
                if (t < n.t + n.dur) {
                    int kp = n.p;
                    if (n.inst != 0x7f) {   // vend slider (chan_pitchbend / chan_freqscale) 
                        double cents = ctlAt(ctlT[SeqSim.Ctl.BEND][n.ch], ctlV[SeqSim.Ctl.BEND][n.ch], t, 0);
                        int sh = (int) Math.round(cents / 100.0);
                        if (sh != 0 && n.p + sh >= KEY_LO && n.p + sh <= KEY_HI) kp = n.p + sh;
                    }
                    if (kp >= 0 && kp < 128) on[n.ch][kp] = true;
                    poly[n.ch]++;
                    cur[n.ch] = n;
                    if (n.inst != 0x7f) {
                        int pc = Math.floorMod(n.p - 39, 12);
                        pcs[n.ch][pc] = true;
                        allPcs[pc] = true;
                        lowP[n.ch] = Math.min(lowP[n.ch], n.p);
                        allLow = Math.min(allLow, n.p);
                    }
                }
            }
        }

        if (!sk) {
            txt(g, "N64 AUDIO", 4, 2, ORANGE);
            txt(g, "M64 PLAYER", 64, 2, DIM);
        }

        for (Btn b : buttons) {
            boolean act = (b == bPlay && playing && !paused) || (b == bPause && paused) || (b == bRepeat && repeat)
                    || (b == bScale && scale == 2) || (b == bStop && !playing && song != null);
            if (b == bPlay && busy) act = true;
            if (b == pressed) act = true;
            String label = b == bBank ? String.format("BANK %02X", bank) : b.label;
            if (b == bPlay && busy) label = "WAIT";
            if (sk) {
                String nm = b == bStop ? "stop" : b == bPlay ? "play" : b == bPause ? "pause" : b == bRepeat ? "repeat" : b == bBank ? "bank" : "2x";
                String part = (b == bPlay && busy) ? "btn_wait_on" : "btn_" + nm + (act ? "_on" : "_off");
                skin.draw(g, part, b.x, b.y);
                if (b == bBank) { // the bank number changes: paint over the two digits of "BANK 0C"
                    java.awt.image.BufferedImage bi = skin.part(part);
                    int dx = b.x + (b.w - 7 * Skin.ADV) / 2 + 5 * Skin.ADV;
                    if (bi != null) fill(g, dx, b.y + 3, 2 * Skin.ADV, 8, new Color(bi.getRGB(2, 2)));
                    txt(g, String.format("%02X", bank), dx, b.y + 3, act ? LIT : ORANGE);
                }
                continue;
            }
            if (act) fill(g, b.x, b.y, b.w, b.h, DIMGREEN);
            rect(g, b.x, b.y, b.w, b.h, GREEN);
            int tw = label.length() * Skin.ADV;
            txt(g, label, b.x + (b.w - tw) / 2, b.y + 3, act ? LIT : ORANGE);
        }
        double tp = tempoAt(t);
        if (!sk) {
            rect(g, 284, 14, 86, 14, GREEN);
            txt(g, "TEMPO", 289, 17, DIM);
        }
        txt(g, tp < 0 ? "---" : String.valueOf((int) Math.round(tp)), 325, 17, TEXT);

        double len = song != null ? song.length : 0;
        String tm = fmt(t) + "/" + fmt(len);
        txt(g, tm, 4, 36, TEXT);
        if (!sk) rect(g, 74, 34, 376, 12, GREEN);
        if (len > 0) {
            int w = (int) Math.max(0, Math.min(372, 372 * t / len));
            if (sk) skin.drawWidth(g, "progress_fill", 76, 36, w);
            else fill(g, 76, 36, w, 8, ORANGE);
            if (song.loopStart >= 0 && song.loopStart < len) { 
                int lx = 76 + (int) Math.round(371 * song.loopStart / len);
                if (sk) skin.draw(g, "loop_marker", lx, 33);
                else fill(g, lx, 33, 2, 14, new Color(0xe82020));
            }
        }
        String st = busy ? "RENDERING" : paused ? "PAUSED" : playing ? "PLAYING" : "STOPPED";
        txt(g, st, 4, 52, LIT);
        String all = allLow < 999 ? chordName(allPcs, Math.floorMod(allLow - 39, 12)) : null;

        float mv = audio.getVolume();
        if (sk) skin.drawWidth(g, "volume_fill", VOL_X + 1, 51, Math.round(mv * (VOL_W - 1)));
        else {
            txt(g, "VOL", 294, 52, DIM);
            rect(g, VOL_X, 50, VOL_W + 1, 10, GREEN);
            fill(g, VOL_X + 1, 51, Math.round(mv * (VOL_W - 1)), 8, ORANGE);
        }
        txt(g, Math.round(mv * 100) + "%", VOL_X + VOL_W + 6, 52, TEXT);
        if (!sk) txt(g, "CHORD", 100, 52, DIM);
        txt(g, all != null ? all : "---", 136, 52, all != null ? LIT : DIM);
        int np = 0;
        for (int c = 0; c < NCH; c++) np += poly[c];
        int px = 4 + txt(g, "NOTES " + (song != null ? song.notes.size() : 0) + "  POLY ", 4, 62, DIM);
        px += txt(g, String.valueOf(np), px, 62, polyColor(np, DIM));
        txt(g, "  " + Renderer.RATE + "HZ", px, 62, DIM);
        txt(g, sourceText, 4, 72, DIM);

        // --- spectrum analizer ---
        spectrum(g, playing && !paused, pos);

        if (!sk) rect(g, 0, 82, W, 116, GREEN);
        for (int c = 0; c < NCH; c++) {
            int x0 = (c / 8) * 320, y0 = 84 + (c % 8) * 14;
            boolean act = poly[c] > 0;
            if (act) angle[c] += dtFrames * Math.toRadians(12); // 
            // (unused: the turning dial)  dial(g, x0 + 10, y0 + 7, angle[c], act);
            chanPan(g, x0 + 10, y0 + 7, c, t, cur[c]);
            txt(g, String.format("CH%02d", c + 1), x0 + 20, y0 + 3, act ? TEXT : DIM);
            boolean mt = host.isMuted(c);
            keyboard(g, x0 + 46, y0 + 2, on[c], mt);
            if (mt) txt(g, String.format("CH%02d", c + 1), x0 + 20, y0 + 3, MUTED);
            SeqSim.Note ln = cur[c] != null ? cur[c] : last[c];
            chord[c] = lowP[c] < 999 ? chordName(pcs[c], Math.floorMod(lowP[c] - 39, 12)) : null;
            String lab = chord[c] != null ? chord[c] : (ln != null ? noteName(ln.p) : null);
            g.setClip(x0 + 272, y0, 48, 14);
            if (lab != null) txt(g, lab, x0 + 274, y0 + 3, act ? LIT : DIM);
            g.setClip(null);
        }

        // --- infobar ---
        if (!sk) {
            fill(g, 0, 200, W, 12, DIMGREEN);
            rect(g, 0, 200, W, 12, GREEN);
            txt(g, "CHANNEL INFORMATION", 4, 202, ORANGE);
        }
        String pg = "< " + (page + 1) + "/" + PAGE_NAMES.length + " " + PAGE_NAMES[page] + " >";
        txt(g, pg, W - 4 - pg.length() * Skin.ADV, 202, LIT);
        if (!sk) rect(g, 0, 212, W, 136, GREEN);
        else if (page != 0) fill(g, 1, 213, W - 2, 134, BG); // the background holds the LEVEL page
        if (page == 0) levelPage(g, pos, playing && !paused, t, cur);
        else if (page == 1) channelPage(g, t, poly, cur, last, chord);
        else effectPage(g, t, cur, last);

        if (!sk) {
            rect(g, 0, 350, W, 32, GREEN);
            txt(g, "SONGNAME", 4, 355, DIM);
            txt(g, "DATE", 340, 355, DIM);
            txt(g, "TIME", 340, 369, DIM);
        }
        g.setClip(58, 350, 272, 30);
        txt(g, songName, 58, 355, TEXT);
        g.setClip(null);
        txt(g, dateText, 376, 355, TEXT);
        txt(g, timeText, 376, 369, TEXT);


        g.setClip(2, 384, W - 4, 12);
        txt(g, status, 4, 387, ORANGE);
        g.setClip(null);
    }

    private void dial(Graphics2D g, int cx, int cy, double a, boolean act) {
        g.setColor(act ? GREEN : DIMGREEN);
        g.drawOval(cx - 6, cy - 6, 12, 12);
        for (int k = 0; k < 12; k++) {
            double an = a + k * Math.PI / 6;
            int x1 = cx + (int) Math.round(Math.cos(an) * 2), y1 = cy + (int) Math.round(Math.sin(an) * 2);
            int x2 = cx + (int) Math.round(Math.cos(an) * 5), y2 = cy + (int) Math.round(Math.sin(an) * 5);
            g.setColor(act ? (k % 2 == 0 ? LIT : ORANGE) : DIM);
            g.drawLine(x1, y1, x2, y2);
        }
    }

    private void keyboard(Graphics2D g, int x, int y, boolean[] on, boolean muted) {
        if (skin != null) { // the background has the unlit keys: draw only the lit ones
            String wn = muted ? "key_white_mute" : "key_white_on", bn = muted ? "key_black_mute" : "key_black_on";
            for (int p = KEY_LO; p <= KEY_HI; p++) {
                int k = (p - KEY_LO) % 12, o = (p - KEY_LO) / 12;
                if (on[p] && IS_WHITE[k]) skin.draw(g, wn, x + (o * 7 + WHITE_INDEX[k]) * 4, y);
            }
            for (int p = KEY_LO; p <= KEY_HI; p++) { // black keys sit over the white ones: draw them after
                int k = (p - KEY_LO) % 12, o = (p - KEY_LO) / 12;
                if (IS_WHITE[k]) continue;
                boolean nb = (p + 1 <= KEY_HI && on[p + 1]) || on[p - 1];
                if (on[p] || nb) skin.draw(g, on[p] ? bn : "key_black_off", x + (o * 7 + WHITE_INDEX[k - 1]) * 4 + 3, y);
            }
            return;
        }
        Color lit = muted ? KEYMUTE : KEYON;
        for (int p = KEY_LO; p <= KEY_HI; p++) {
            int k = (p - KEY_LO) % 12, o = (p - KEY_LO) / 12;
            if (!IS_WHITE[k]) continue;
            int wx = x + (o * 7 + WHITE_INDEX[k]) * 4;
            fill(g, wx, y, 3, 10, on[p] ? lit : WHITEKEY);
        }
        for (int p = KEY_LO; p <= KEY_HI; p++) {
            int k = (p - KEY_LO) % 12, o = (p - KEY_LO) / 12;
            if (IS_WHITE[k]) continue;
            int bx = x + (o * 7 + WHITE_INDEX[k - 1]) * 4 + 3;
            fill(g, bx, y, 2, 6, on[p] ? lit : BLACKKEY);
        }
    }

    private void spectrum(Graphics2D g, boolean running, int pos) {
        if (skin == null) rect(g, 456, 12, 180, 68, GREEN);
        float[] bars = new float[BARS];
        if (running && rendered != null) {
            short[] pcm = rendered.pcm;
            int start = Math.max(0, Math.min(rendered.frames - FFT_N, pos));
            for (int i = 0; i < FFT_N; i++) {
                int k = 2 * (start + i);
                double m = k + 1 < pcm.length ? (pcm[k] + pcm[k + 1]) / 65536.0 : 0;
                re[i] = m * win[i];
                im[i] = 0;
            }
            fft(re, im);
            double binHz = (double) Renderer.RATE / FFT_N;
            for (int b = 0; b < BARS; b++) {
                double f0 = 40 * Math.pow(15000.0 / 40, (double) b / BARS), f1 = 40 * Math.pow(15000.0 / 40, (double) (b + 1) / BARS);
                int i0 = (int) Math.floor(f0 / binHz), i1 = Math.max(i0, (int) Math.floor(f1 / binHz));
                double mx = 0;
                for (int i = i0; i <= i1 && i < FFT_N / 2; i++) mx = Math.max(mx, Math.hypot(re[i], im[i]));
                double amp = mx / (FFT_N / 4.0);
                double db = 20 * Math.log10(amp + 1e-9);
                bars[b] = (float) Math.max(0, Math.min(1, (db + 66) / 66));
            }
        }
        for (int b = 0; b < BARS; b++) {
            barDisp[b] = Math.max(bars[b], barDisp[b] - 0.04f);
            barPeak[b] = Math.max(barDisp[b], barPeak[b] - 0.012f);
            int h = Math.round(barDisp[b] * 64);
            for (int yy = 0; yy < h; yy += 2) {
                float f = yy / 64f;
                if (skin != null) {
                    skin.draw(g, f > 0.85f ? "spectrum_seg_red" : f > 0.6f ? "spectrum_seg_yellow" : "spectrum_seg_green", 458 + b * 4, 78 - yy - 1);
                    continue;
                }
                g.setColor(f > 0.85f ? new Color(0xe83020) : f > 0.6f ? new Color(0xe8c820) : new Color(0x30d040));
                g.fillRect(458 + b * 4, 78 - yy - 1, 3, 1);
            }
            int ph = Math.round(barPeak[b] * 64);
            if (ph > 0) {
                if (skin != null) skin.draw(g, "spectrum_peak", 458 + b * 4, 78 - ph);
                else fill(g, 458 + b * 4, 78 - ph, 3, 1, TEXT);
            }
        }
    }

    private float dbMeter(float rms) {
        if (rms <= 0) return 0;
        double db = 20 * Math.log10(rms);
        return (float) Math.max(0, Math.min(1, (db + 54) / 54));
    }

    private void levelPage(Graphics2D g, int pos, boolean running, double t, SeqSim.Note[] cur) {
        float[] v = new float[NCH + 1];
        if (running && rendered != null) {
            float[][] lv = rendered.level;
            int bin = Math.min(lv[0].length - 1, (int) ((long) pos * 60 / Renderer.RATE));
            for (int c = 0; c < NCH; c++) v[c] = host.isMuted(c) ? 0 : dbMeter(lv[c][bin]);
            short[] pcm = rendered.pcm;
            int s0 = Math.max(0, pos - 266), s1 = Math.min(rendered.frames, pos + 267);
            double acc = 0;
            for (int i = s0; i < s1; i++) { double m = (pcm[2 * i] + pcm[2 * i + 1]) / 65536.0; acc += m * m; }
            v[NCH] = dbMeter((float) Math.sqrt(acc / Math.max(1, s1 - s0)));
        }
        final boolean sk = skin != null;
        String[] lab = { "0", "-12", "-24", "-36", "-48" };
        if (!sk) {
            for (int i = 0; i < 5; i++) txt(g, lab[i], 2, 217 + i * 23, DIM);
        }
        for (int i = 0; i <= NCH; i++) {
            lvDisp[i] = Math.max(v[i], lvDisp[i] - 0.03f);
            int x = 34 + i * 35 + (i == NCH ? 8 : 0);
            int segs = Math.round(lvDisp[i] * 32);
            for (int s = 0; s < 32; s++) {
                int y = 312 - s * 3;
                if (sk) { // the background has the unlit segments
                    if (s < segs) skin.draw(g, s > 28 ? "level_seg_red" : s > 22 ? "level_seg_yellow" : "level_seg_green", x, y);
                    continue;
                }
                Color c = s < segs ? (s > 28 ? new Color(0xe83020) : s > 22 ? new Color(0xe8c820) : new Color(0x30d040)) : new Color(0x182818);
                fill(g, x, y, 20, 2, c);
            }
            if (!sk) txt(g, i == NCH ? "MASTER" : String.valueOf(i + 1), x + (i == NCH ? -8 : 10 - String.valueOf(i + 1).length() * 3), 316, i == NCH ? LIT : ORANGE);
        }
    }


    private double effPan(int c, double t, SeqSim.Note n) {
        double chPan = ctlAt(ctlT[1][c], ctlV[1][c], t, 0);
        double w = ctlAt(ctlT[3][c], ctlV[3][c], t, 1);
        double lp = (n != null && n.inst != 0x7f && n.layerPan >= 0) ? n.layerPan : 0.5;
        return Math.max(-1, Math.min(1, (lp * (1 - w) + (chPan + 1) / 2 * w) * 2 - 1));
    }


    private void chanPan(Graphics2D g, int cx, int cy, int c, double t, SeqSim.Note n) {
        double eff = effPan(c, t, n);
        boolean act = n != null;
        if (skin != null) {
            int k = (int) Math.round((eff + 1) * 8);
            skin.draw(g, String.format("pan_ch_%s_%02d", act ? "on" : "off", Math.max(0, Math.min(16, k))), cx - 6, cy - 6);
            return;
        }
        smallKnob(g, cx, cy, eff, act);
    }

    static void smallKnob(Graphics2D g, int cx, int cy, double eff, boolean act) {
        g.setColor(act ? GREEN : DIMGREEN);
        g.drawOval(cx - 6, cy - 6, 12, 12);
        double a = eff * Math.toRadians(135);
        g.setColor(act ? LIT : ORANGE);
        g.drawLine(cx, cy, cx + (int) Math.round(Math.sin(a) * 5), cy - (int) Math.round(Math.cos(a) * 5));
        fill(g, cx - 1, cy - 1, 2, 2, act ? LIT : ORANGE);
    }

    /** (unused) */
    private void panKnob(Graphics2D g, int cx, int cy, int c, double t, SeqSim.Note n) {
        double chPan = ctlAt(ctlT[1][c], ctlV[1][c], t, 0);
        double w = ctlAt(ctlT[3][c], ctlV[3][c], t, 1);
        double lp = (n != null && n.inst != 0x7f && n.layerPan >= 0) ? n.layerPan : 0.5;
        double eff = Math.max(-1, Math.min(1, (lp * (1 - w) + (chPan + 1) / 2 * w) * 2 - 1));
        boolean act = n != null;
        if (skin != null) { // 17 positions, L..C..R
            int k = (int) Math.round((eff + 1) * 8);
            skin.draw(g, String.format("pan_%s_%02d", act ? "on" : "off", Math.max(0, Math.min(16, k))), cx - 10, cy - 10);
            return;
        }
        g.setColor(act ? GREEN : DIMGREEN);
        g.drawOval(cx - 7, cy - 7, 14, 14);
        double a = eff * Math.toRadians(135);
        g.setColor(DIM);
        g.drawLine(cx + (int) Math.round(Math.sin(-Math.toRadians(135)) * 7), cy - (int) Math.round(Math.cos(Math.toRadians(135)) * 7), cx + (int) Math.round(Math.sin(-Math.toRadians(135)) * 9), cy - (int) Math.round(Math.cos(Math.toRadians(135)) * 9));
        g.drawLine(cx + (int) Math.round(Math.sin(Math.toRadians(135)) * 7), cy - (int) Math.round(Math.cos(Math.toRadians(135)) * 7), cx + (int) Math.round(Math.sin(Math.toRadians(135)) * 9), cy - (int) Math.round(Math.cos(Math.toRadians(135)) * 9));
        g.setColor(act ? LIT : ORANGE);
        g.drawLine(cx, cy, cx + (int) Math.round(Math.sin(a) * 6), cy - (int) Math.round(Math.cos(a) * 6));
        fill(g, cx - 1, cy - 1, 2, 2, act ? LIT : ORANGE);
    }

    /** Polyphony over 16: yellow, over 24: red. */
    private static Color polyColor(int n, Color normal) {
        return n > 24 ? MUTED : n > 16 ? LIT : normal;
    }

    private static String pan(double v) {
        return String.valueOf(Math.max(0, Math.min(128, (int) Math.round(v * 64 + 64)))); // 0 = L, 64 = C, 128 = R
    }

    private static String instName(int inst) {
        if (inst == 0x7f) return "PRC";
        if (inst == 0x80) return "SAW";
        if (inst == 0x81) return "TRI";
        if (inst == 0x82) return "SIN";
        if (inst == 0x83) return "SQR";
        return inst < 0 ? "---" : String.format("%02X", inst);
    }

    private void channelPage(Graphics2D g, double t, int[] poly, SeqSim.Note[] cur, SeqSim.Note[] last, String[] chord) {
        String[] head = { "CH", "INST", "VOL", "PAN", "NOTE", "VEL", "BEND", "POLY", "CHORD" };
        int[] cx = { 4, 28, 64, 94, 124, 160, 190, 232, 262 };
        for (int h = 0; h < 2; h++) for (int i = 0; i < head.length; i++) txt(g, head[i], h * 320 + cx[i], 216, DIM);
        for (int c = 0; c < NCH; c++) {
            int x0 = (c / 8) * 320, y = 228 + (c % 8) * 13;
            SeqSim.Note n = cur[c] != null ? cur[c] : last[c];
            boolean act = cur[c] != null;
            Color col = act ? TEXT : DIM;
            txt(g, String.format("%02d", c + 1), x0 + cx[0], y, col);
            txt(g, n == null ? "---" : instName(n.inst), x0 + cx[1], y, col);
            double vol = ctlAt(ctlT[0][c], ctlV[0][c], t, 1) * 127;
            txt(g, String.valueOf((int) Math.round(vol)), x0 + cx[2], y, col);
            txt(g, pan(ctlAt(ctlT[1][c], ctlV[1][c], t, 0)), x0 + cx[3], y, col);
            txt(g, n == null ? "---" : noteName(n.p), x0 + cx[4], y, col);
            txt(g, n == null ? "---" : String.valueOf(Math.round(n.vel * 127)), x0 + cx[5], y, col);
            txt(g, String.format("%+d", (int) Math.round(ctlAt(ctlT[2][c], ctlV[2][c], t, 0))), x0 + cx[6], y, col);
            txt(g, String.valueOf(poly[c]), x0 + cx[7], y, polyColor(poly[c], col));
            txt(g, chord[c] != null ? chord[c] : "---", x0 + cx[8], y, col);
        }
    }

    private void effectPage(Graphics2D g, double t, SeqSim.Note[] cur, SeqSim.Note[] last) {
        // REV = chan_setreverb, DECAY = chan_setdecayrelease, ENV = chan_setenvelope, SUS = chan_setsustain,
        // VIB = vibrato rate/extent (arguments; start>target when it moves), HANG = chan_hang
        String[] head = { "CH", "REV", "DECAY", "ENV", "SUS", "VIB RATE/EXT", "HANG" };
        int[] cx = { 4, 28, 58, 100, 128, 158, 268 };
        for (int h = 0; h < 2; h++) for (int i = 0; i < head.length; i++) txt(g, head[i], h * 320 + cx[i], 216, DIM);
        for (int c = 0; c < NCH; c++) {
            int x0 = (c / 8) * 320, y = 228 + (c % 8) * 13;
            SeqSim.Note n = cur[c] != null ? cur[c] : last[c];
            Color col = cur[c] != null ? TEXT : DIM;
            txt(g, String.format("%02d", c + 1), x0 + cx[0], y, col);
            int rev = (int) Math.round(ctlAt(ctlT[SeqSim.Ctl.REV][c], ctlV[SeqSim.Ctl.REV][c], t, 0));
            double rv = ctlAt(ctlT[SeqSim.Ctl.REL][c], ctlV[SeqSim.Ctl.REL][c], t, -1);
            int sus = (int) Math.round(ctlAt(ctlT[SeqSim.Ctl.SUS][c], ctlV[SeqSim.Ctl.SUS][c], t, 0));
            boolean hang = ctlAt(ctlT[SeqSim.Ctl.HANG][c], ctlV[SeqSim.Ctl.HANG][c], t, 0) > 0;
            boolean env = n != null && n.inst != 0x7f && n.env != null;
            txt(g, rev > 0 ? String.valueOf(rev) : "---", x0 + cx[1], y, col);
            txt(g, rv >= 0 ? "0x" + Integer.toHexString((int) rv).toUpperCase() : "---", x0 + cx[2], y, col);
            txt(g, env ? "ON" : "---", x0 + cx[3], y, col);
            txt(g, sus > 0 ? String.valueOf(sus) : "---", x0 + cx[4], y, col);
            String vib = "---";
            if (n != null && n.vib != null) {
                String r = n.vib[3] != n.vib[4] ? (n.vib[3] / 32) + ">" + (n.vib[4] / 32) : String.valueOf(n.vib[4] / 32);
                String e = n.vib[0] != n.vib[1] ? (n.vib[0] / 8) + ">" + (n.vib[1] / 8) : String.valueOf(n.vib[1] / 8);
                vib = r + "/" + e;
            }
            g.setClip(x0 + cx[5], y, cx[6] - cx[5] - 4, 8);
            txt(g, vib, x0 + cx[5], y, col);
            g.setClip(null);
            txt(g, hang ? "ON" : "---", x0 + cx[6], y, col);
        }
    }
}
