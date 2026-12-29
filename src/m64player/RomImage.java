package m64player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * 音源データ (CTL と TBL) の入れ物。次のファイルを読み込める:
 *  ・ROM (.z64 / .v64 / .n64)   … ROMの中からCTL/TBLを探す
 *  ・CTL+TBLを連結したbin       … 先頭が 00 01 00 xx (CTL)。後ろにTBL(00 02 00 xx)が続く
 *  ・TBLだけのbin               … 先頭が 00 02 00 xx
 *  複数ファイルを同時に選んだとき、TBLだけのファイルがあればそのTBLを使う (CTLは別ファイルのもの)。
 */
public final class RomImage {
    public final byte[] ctl, tbl;
    public final int banks;
    public final String desc;

    private RomImage(byte[] ctl, byte[] tbl, String desc) {
        this.ctl = ctl;
        this.tbl = tbl;
        this.banks = u16(ctl, 2);
        this.desc = desc;
    }

    /** CTLとTBLを連結して保存する。次回からはこのファイルだけで読める (TBLは使われている範囲まで)。 */
    public void save(File f) throws IOException {
        long end = 0;
        for (int i = 0; i < u16(tbl, 2); i++) end = Math.max(end, (u32(tbl, 4 + i * 8) & 0xffffffffL) + (u32(tbl, 8 + i * 8) & 0xffffffffL));
        int tlen = (int) Math.min(tbl.length, Math.max(end, 0x140));
        int clen = (ctl.length + 15) & ~15;
        byte[] o = new byte[clen + tlen];
        System.arraycopy(ctl, 0, o, 0, ctl.length);
        System.arraycopy(tbl, 0, o, clen, tlen);
        Files.write(f.toPath(), o);
    }

    /** ROMから読み込んだものか (保存の対象かどうか)。 */
    public boolean fromRom() { return desc.startsWith("ROM"); }

    static int u16(byte[] d, int o) { return ((d[o] & 255) << 8) | (d[o + 1] & 255); }
    static int u32(byte[] d, int o) { return (u16(d, o) << 16) | u16(d, o + 2); }

    private static boolean header(byte[] d, int pos, int type, int count) {
        if (pos < 0 || pos + 12 > d.length) return false;
        if (u16(d, pos) != type) return false;
        int c = u16(d, pos + 2);
        if (c < 1 || c > 128 || (count > 0 && c != count)) return false;
        return u32(d, pos + 4) == ((4 + c * 8 + 15) & ~15);
    }

    private static int findHeader(byte[] d, int from, int type, int count) {
        for (int p = (from + 15) & ~15; p + 12 <= d.length; p += 16) if (header(d, p, type, count)) return p;
        return -1;
    }

    /** ROMならz64 (ビッグエンディアン) に直す。ROMでなければそのまま。 */
    private static byte[] normalize(byte[] d) {
        if (d.length < 0x1000) return d;
        int m = u32(d, 0);
        if (m == 0x80371240) return d;
        byte[] o = d.clone();
        if (m == 0x37804012) { // v64: 2バイトずつ入れ替え
            for (int i = 0; i + 1 < o.length; i += 2) { byte t = o[i]; o[i] = o[i + 1]; o[i + 1] = t; }
            return o;
        }
        if (m == 0x40123780) { // n64: 4バイトを逆順
            for (int i = 0; i + 3 < o.length; i += 4) {
                byte a = o[i], b = o[i + 1];
                o[i] = o[i + 3]; o[i + 1] = o[i + 2]; o[i + 2] = b; o[i + 3] = a;
            }
            return o;
        }
        return d;
    }

    public static RomImage load(File[] files) throws IOException {
        byte[] ctl = null, tbl = null, tblOnly = null;
        StringBuilder sb = new StringBuilder();
        for (File f : files) {
            byte[] d = Files.readAllBytes(f.toPath());
            byte[] z = normalize(d);
            boolean rom = z != d || (z.length > 0x100000 && u32(z, 0) == 0x80371240);
            if (rom) {
                int cp = header(z, 0x57B720, 1, 0) ? 0x57B720 : findHeader(z, 0x100000, 1, 0);
                if (cp < 0) throw new IOException(f.getName() + ": no CTL found in the ROM");
                int cnt = u16(z, cp + 2);
                int tp = header(z, 0x593560, 2, cnt) ? 0x593560 : findHeader(z, cp + 16, 2, cnt);
                if (tp < 0) throw new IOException(f.getName() + ": no TBL found in the ROM");
                ctl = java.util.Arrays.copyOfRange(z, cp, tp);
                tbl = java.util.Arrays.copyOfRange(z, tp, z.length);
                sb.append("ROM ").append(f.getName()).append(String.format(" (CTL 0x%X, TBL 0x%X) ", cp, tp));
            } else if (header(d, 0, 2, 0)) {
                tblOnly = d;
                sb.append("TBL ").append(f.getName()).append(' ');
            } else if (header(d, 0, 1, 0)) {
                int cnt = u16(d, 2);
                int tp = findHeader(d, 0x1000, 2, cnt);
                if (tp < 0) { ctl = d; sb.append("CTL ").append(f.getName()).append(' '); }
                else {
                    ctl = java.util.Arrays.copyOfRange(d, 0, tp);
                    tbl = java.util.Arrays.copyOfRange(d, tp, d.length);
                    sb.append("CTL+TBL ").append(f.getName()).append(' ');
                }
            } else {
                throw new IOException(f.getName() + ": not readable as ROM / CTL / TBL");
            }
        }
        if (tblOnly != null) tbl = tblOnly;
        if (ctl == null) throw new IOException("CTL (instrument definitions) not found. Also select a ROM or a bin that contains the CTL.");
        if (tbl == null) throw new IOException("TBL (sample data) not found. Also select the TBL bin.");
        return new RomImage(ctl, tbl, sb.toString().trim());
    }
}
