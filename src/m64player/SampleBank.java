package m64player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * sound/xx/ にあるwavを読み込む。
 *   楽器: BANK_xx_INSTR_00yy_SND_0000.wav (Primary) / ...wavPrev.wav / ...wavSec.wav
 *   打楽器: BANK_xx_PERC_00yy.wav (または BANK_xx__PERC_00yy.wav)
 * saw / triangle / sine / square (楽器番号 0x80～0x83) はwavを使わずコードから作る。
 */
public final class SampleBank {
    /** wavのヘッダのレートに関係なく、このレートで鳴らす (仕様: 32000)。 */
    public static final int RATE = 32000;

    /** 1つのwav。loopStart/loopEnd はwav内のsmplチャンクから。無ければ -1。 */
    public static final class Wave {
        public float[] data;
        public int loopStart = -1, loopEnd = -1;
        /** 以下はROM読み込み時だけ。tune=音程の倍率 (音符39で1.0なら原音)、loopCount=-1で無限。 */
        public float tune = 1f;
        public int loopCount = -1;
        public int[] env;       // エンベロープ {delay,arg,...}。無ければ null
        public int release = -1; // releaseRate。-1=不明
        public int pan = -1;     // 打楽器のpan (0～127)。-1=なし
    }

    public static final class Inst {
        public Wave prev, main, sec;
        public int lo = 0, hi = 127; // note < lo → Prev, note > hi → Sec

        public Wave pick(int note) {
            Wave w;
            if (prev != null && note < lo) w = prev;
            else if (sec != null && note > hi) w = sec;
            else w = main;
            if (w == null) w = main != null ? main : (prev != null ? prev : sec);
            return w;
        }
    }

    /** 音域の初期値 (バンク0x25の定義から)。他の楽器は DEFAULT_LO / DEFAULT_HI。sound/ranges.csv で上書きできる。 */
    private static final int DEFAULT_LO = 36, DEFAULT_HI = 60;
    private static final int[][] KNOWN = { // 楽器番号, lo, hi
        { 0x05, 0, 50 }, { 0x07, 27, 46 }, { 0x0A, 24, 127 }, { 0x0B, 28, 28 }, { 0x0C, 60, 60 } };

    private final File root, dir;
    private final int bank;
    private final Map<Integer, Inst> insts = new HashMap<Integer, Inst>();
    private final Map<Integer, Wave> drums = new HashMap<Integer, Wave>();
    private final Map<Integer, int[]> ranges = new HashMap<Integer, int[]>();
    public final Set<String> missing = new LinkedHashSet<String>();

    private final RomBank rom;

    public SampleBank(File soundRoot, int bank) { this(soundRoot, bank, null); }

    /** rom があれば楽器・打楽器はROMから読み、ROMに無いものだけwavで補う。 */
    public SampleBank(File soundRoot, int bank, RomImage image) {
        this.root = soundRoot;
        this.bank = bank;
        RomBank rb = null;
        if (image != null) {
            try { rb = new RomBank(image, bank, missing); }
            catch (RuntimeException e) { missing.add("ROM: " + e.getMessage()); }
        }
        this.rom = rb;
        this.dir = new File(soundRoot, String.format("%02X", bank));
        for (int[] k : KNOWN) ranges.put(k[0], new int[] { k[1], k[2] });
        loadRanges();
    }

    /** ranges.csv: 「バンク(16進),楽器番号(16進),lo,hi」を1行ずつ。 */
    private void loadRanges() {
        File f = new File(root, "ranges.csv");
        if (!f.isFile()) return;
        try {
            for (String line : Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                String[] a = line.trim().split("\\s*,\\s*");
                if (a.length < 4 || a[0].startsWith("#")) continue;
                try {
                    if (Integer.parseInt(a[0], 16) != bank) continue;
                    ranges.put(Integer.parseInt(a[1], 16), new int[] { Integer.parseInt(a[2]), Integer.parseInt(a[3]) });
                } catch (NumberFormatException ignore) { }
            }
        } catch (IOException ignore) { }
    }

    private File find(String name) {
        File f = new File(dir, name);
        if (f.isFile()) return f;
        f = new File(root, name); // sound/ 直下に置いた場合
        return f.isFile() ? f : null;
    }

    private Wave read(String name) {
        File f = find(name);
        if (f == null) return null;
        try {
            return WavReader.read(f);
        } catch (Exception e) {
            missing.add(name + " (" + e.getMessage() + ")");
            return null;
        }
    }

    public Inst inst(int id) {
        Inst r = insts.get(id);
        if (r == null && rom != null) {
            r = rom.inst(id);
            if (r != null) { insts.put(id, r); return r; }
        }
        if (r == null) {
            String base = String.format("BANK_%02X_INSTR_%04X_SND_0000.wav", bank, id);
            r = new Inst();
            r.main = read(base);
            r.prev = read(base + "Prev.wav");
            r.sec = read(base + "Sec.wav");
            int[] rg = ranges.get(id);
            r.lo = rg != null ? rg[0] : (r.prev != null ? DEFAULT_LO : 0);
            r.hi = rg != null ? rg[1] : (r.sec != null ? DEFAULT_HI : 127);
            if (r.main == null && r.prev == null && r.sec == null) missing.add(String.format("Instrument 0x%02X", id));
            insts.put(id, r);
        }
        return r;
    }

    public Wave drum(int id) {
        if (rom != null && rom.drumCount > 0 && id >= rom.drumCount) id = rom.drumCount - 1; // ゲームと同じく範囲外は最後の打楽器
        if (id < 0) id = 0;
        if (rom == null && id > 63) id = 63;
        if (drums.containsKey(id)) return drums.get(id);
        Wave w = rom != null ? rom.drum(id) : null;
        if (w != null) { drums.put(id, w); return w; }
        w = read(String.format("BANK_%02X_PERC_%04X.wav", bank, id));
        if (w == null) w = read(String.format("BANK_%02X__PERC_%04X.wav", bank, id));
        if (w == null) missing.add(String.format("Percussion 0x%02X", id));
        drums.put(id, w);
        return w;
    }
}
