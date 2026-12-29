package m64player;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * CTL/TBL から1つのバンクの楽器・打楽器を読む (N64SoundListToolのReadAudioMarioと同じ手順)。
 *   Instrument: [0]loaded [1]normalRangeLo [2]normalRangeHi [3]releaseRate [4]envelope
 *               [8]sound_lo(sample,tuning) [0x10]sound [0x18]sound_hi
 *   サンプル:   [4]TBL内の位置 [8]loop [0xC]book [0x10]長さ(バイト)
 * 位置はすべて「楽器データの先頭(CTLのバンク先頭+0x10)」からの相対。TBL内の位置は ot+base。
 */
public final class RomBank {
    private final byte[] ctl, tbl;
    private final int bank, oi, sd, ot;
    private final Set<String> missing;
    private final Map<Integer, SampleBank.Inst> insts = new HashMap<Integer, SampleBank.Inst>();
    private final Map<Integer, SampleBank.Wave> drums = new HashMap<Integer, SampleBank.Wave>();
    public final int instCount, drumCount;

    public RomBank(RomImage rom, int bank, Set<String> missing) {
        this.ctl = rom.ctl;
        this.tbl = rom.tbl;
        this.bank = bank;
        this.missing = missing;
        if (bank >= rom.banks) throw new IllegalArgumentException("Bank 0x" + Integer.toHexString(bank) + " does not exist");
        oi = RomImage.u32(ctl, 4 + bank * 8);
        sd = oi + 0x10;
        ot = RomImage.u32(tbl, 4 + bank * 8);
        instCount = RomImage.u32(ctl, oi);
        drumCount = RomImage.u32(ctl, oi + 4);
    }

    private int u32(int o) { return RomImage.u32(ctl, o); }
    private float f32(int o) { return Float.intBitsToFloat(u32(o)); }
    private short s16(byte[] d, int o) { return (short) RomImage.u16(d, o); }

    /** エンベロープ: {delay, arg} の並び。delay<=0 (終端命令) まで。無ければ null。 */
    private int[] envelope(int rel) {
        if (rel == 0) return null;
        int p = sd + rel;
        int[] tmp = new int[1024];
        int n = 0;
        while (n < 1024 && p + 4 <= ctl.length) {
            int d = s16(ctl, p), a = s16(ctl, p + 2);
            tmp[n++] = d;
            tmp[n++] = a;
            p += 4;
            if (d <= 0) break;
        }
        return java.util.Arrays.copyOf(tmp, n);
    }

    public SampleBank.Inst inst(int id) {
        if (insts.containsKey(id)) return insts.get(id);
        SampleBank.Inst r = null;
        if (id >= 0 && id < instCount) {
            int p = u32(sd + 4 + id * 4);
            if (p != 0) {
                int s = sd + p;
                r = new SampleBank.Inst();
                r.lo = ctl[s + 1] & 255;
                r.hi = ctl[s + 2] & 255;
                int release = ctl[s + 3] & 255;
                int[] env = envelope(u32(s + 4));
                r.prev = wave(u32(s + 8), f32(s + 0xC), env, release, String.format("Instrument 0x%02X Prev", id));
                r.main = wave(u32(s + 0x10), f32(s + 0x14), env, release, String.format("Instrument 0x%02X", id));
                r.sec = wave(u32(s + 0x18), f32(s + 0x1C), env, release, String.format("Instrument 0x%02X Sec", id));
            }
        }
        insts.put(id, r);
        return r;
    }

    public SampleBank.Wave drum(int id) {
        if (drums.containsKey(id)) return drums.get(id);
        SampleBank.Wave w = null;
        if (id >= 0 && id < drumCount) {
            int table = sd + u32(oi + 0x10);
            int p = u32(table + id * 4);
            if (p != 0) {
                int s = sd + p;
                int release = ctl[s] & 255;
                w = wave(u32(s + 4), f32(s + 8), envelope(u32(s + 0xC)), release, String.format("Percussion 0x%02X", id));
                if (w != null) w.pan = ctl[s + 1] & 255;
            }
        }
        drums.put(id, w);
        return w;
    }

    private SampleBank.Wave wave(int rel, float tune, int[] env, int release, String what) {
        if (rel == 0) return null;
        int w = sd + rel;
        int base = u32(w + 4), len = u32(w + 0x10);
        int pos = ot + base;
        if (len <= 0 || pos < 0 || pos + len > tbl.length) {
            missing.add(what + " (outside TBL)");
            return null;
        }
        int bk = u32(w + 0xC);
        if (bk == 0) { missing.add(what + " (no book)"); return null; }
        bk += sd;
        int order = u32(bk), npred = u32(bk + 4);
        if (order != 2 || npred < 1 || npred > 16) { missing.add(what + " (unsupported book)"); return null; }
        short[] book = new short[order * npred * 8];
        for (int i = 0; i < book.length; i++) book[i] = s16(ctl, bk + 8 + i * 2);

        SampleBank.Wave r = new SampleBank.Wave();
        r.data = decode(tbl, pos, len, book, npred);
        r.tune = tune > 0 ? tune : 1f;
        r.env = env;
        r.release = release;
        int lp = u32(w + 8);
        if (lp != 0) {
            lp += sd;
            int start = u32(lp), end = u32(lp + 4), count = u32(lp + 8);
            if (count != 0 && end > start && start >= 0) {
                r.loopStart = start;
                r.loopEnd = Math.min(end, r.data.length);
                r.loopCount = count;
            }
        }
        return r;
    }

    /** VADPCM (9バイト=16サンプル) を -1..1 のfloatに。ツールのdecode/decode_8と同じ計算。 */
    static float[] decode(byte[] in, int pos, int len, short[] book, int npred) {
        int blocks = len / 9;
        float[] out = new float[blocks * 16];
        int[] last = new int[8];
        int[] tmp = new int[8];
        int[] y = new int[8];
        int o = 0;
        for (int b = 0; b < blocks; b++) {
            int hdr = in[pos + b * 9] & 255;
            int scale = hdr >> 4;
            int pred = (hdr & 15) % npred;
            int c = pos + b * 9 + 1;
            for (int sub = 0; sub < 2; sub++) {
                for (int i = 0; i < 8; i++) {
                    int byt = in[c + i / 2] & 255;
                    int n = (i & 1) == 0 ? byt >> 4 : byt & 15;
                    if (n > 7) n -= 16;
                    tmp[i] = (short) (n << scale);
                }
                c += 4;
                int p1 = pred * 16, p2 = p1 + 8;
                for (int i = 0; i < 8; i++) {
                    long total = (long) book[p1 + i] * last[6] + (long) book[p2 + i] * last[7];
                    for (int k = 0; k < i; k++) total += (long) tmp[k] * book[p2 + i - 1 - k];
                    long v = (((long) tmp[i] << 11) + total) >> 11;
                    if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
                    y[i] = (int) v;
                    out[o++] = y[i] / 32768f;
                }
                System.arraycopy(y, 0, last, 0, 8);
            }
        }
        return out;
    }
}
