package m64player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * m64のスクリプトを実行し、「いつ・どのチャンネルが・どの楽器で・どの高さの音を鳴らすか」の一覧にする。
 * 命令の一覧と意味は seq_macros.asm (soundplay) と seqplayer.c に合わせてある。
 */
public final class SeqSim {
    private SeqSim() {}

    public static final class Note {
        public double t, dur;
        public int ch, inst, p;
        public float vel;
        /** チャンネル/レイヤーで指定されたADSR (無ければ null / -1 = 楽器の値を使う)。 */
        public int[] env;
        public int rel = -1;
        /** レイヤーのpan (0～1、0.5=中央)。-1=未指定 */
        public float layerPan = -1;
        /** ビブラート: extentStart,extentTarget,extentDelay,rateStart,rateTarget,rateDelay,delay (null=なし) */
        public int[] vib;
    }

    public static final class Ctl {
        public static final int VOL = 0, PAN = 1, BEND = 2, MIX = 3, REL = 4; // REL: チャンネルの解放レート (-1=楽器の値)
        public double t, v;
        public int ch, kind;
    }

    public static final class Song {
        public final List<Note> notes = new ArrayList<Note>();
        public final List<Ctl> ctl = new ArrayList<Ctl>();
        public double length, loopStart = -1, master = 1;
        /** テンポの変化 {時刻(秒), テンポ} */
        public final List<double[]> tempos = new ArrayList<double[]>();
        public final Set<String> warnings = new LinkedHashSet<String>();
    }

    private static final int MAX_TICKS = 400000;

    /** チャンネル/レイヤー/シーケンスの実行状態。 */
    private static final class Sc {
        int pc, wait, tr, last, inst = -1, idx, value;
        boolean off;
        final List<int[]> st = new ArrayList<int[]>(); // {0,戻り先} = call, {1,ループ先,残り回数} = loop
        Sc[] ly = new Sc[4];
        // チャンネル
        int no;
        boolean largeNotes;
        int vol = 127, pan = 64, freqU16 = 32768, bendRaw;
        double volScale = 1;
        int[] env;
        int rel = -1;
        int vRS = 0x800, vRT = 0x800, vRD = 0, vES = 0, vET = 0, vED = 0, vDelay = 0;
        // レイヤー
        Sc ch;
        int linst = -1;
        float lpan = -1;
        int shortVel = 0, shortDur = 0, defPct = 0;
        Sc(int pc) { this.pc = pc; }
    }

    private static int u8(byte[] d, Sc s) {
        if (s.pc >= d.length) throw new IllegalStateException("Data ends unexpectedly");
        return d[s.pc++] & 0xff;
    }

    private static int u16(byte[] d, Sc s) { return (u8(d, s) << 8) | u8(d, s); }

    private static int vr(byte[] d, Sc s) {
        int x = u8(d, s);
        return (x & 0x80) != 0 ? ((x & 0x7f) << 8) | u8(d, s) : x;
    }

    private static int sg(int x) { return (byte) x; }

    /** 0: 流れ制御ではない / 1: 処理した / 2: スクリプト終了 */
    private static int flow(byte[] d, Sc s, int c) {
        switch (c) {
            case 0xff:
                while (!s.st.isEmpty()) {
                    int[] e = s.st.remove(s.st.size() - 1);
                    if (e[0] == 0) { s.pc = e[1]; return 1; }
                }
                return 2;
            case 0xfc: { int a = u16(d, s); s.st.add(new int[] { 0, s.pc }); s.pc = a; return 1; }
            case 0xfb: s.pc = u16(d, s); return 1;
            case 0xf8: { int n = u8(d, s); if (n == 0) n = 256; s.st.add(new int[] { 1, s.pc, n }); return 1; }
            case 0xf7: {
                if (s.st.isEmpty()) return 2;
                int[] e = s.st.get(s.st.size() - 1);
                if (--e[2] != 0) s.pc = e[1]; else s.st.remove(s.st.size() - 1);
                return 1;
            }
            case 0xf5: { int a = u16(d, s); if (s.value >= 0) s.pc = a; return 1; }  // bgez
            case 0xf9: { int a = u16(d, s); if (s.value < 0) s.pc = a; return 1; }   // bltz
            case 0xfa: { int a = u16(d, s); if (s.value == 0) s.pc = a; return 1; }  // beqz
            default: return 0;
        }
    }

    /** エンベロープ {delay,arg,...} を読む。delay<=0 (終端) まで。 */
    private static int[] readEnv(byte[] d, int off) {
        List<Integer> l = new ArrayList<Integer>();
        int p = off;
        while (p + 4 <= d.length && l.size() < 8192) {
            int dl = (short) (((d[p] & 255) << 8) | (d[p + 1] & 255));
            int a = (short) (((d[p + 2] & 255) << 8) | (d[p + 3] & 255));
            l.add(dl);
            l.add(a);
            p += 4;
            if (dl <= 0) break;
        }
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    private static int[] table16(byte[] d, int off) {
        int[] t = new int[16];
        for (int i = 0; i < 16 && off + i < d.length; i++) t[i] = d[off + i] & 255;
        return t;
    }

    public static Song run(byte[] d) {
        Song song = new Song();
        Sc seq = new Sc(0);
        Sc[] ch = new Sc[16];
        Map<Integer, Double> pcTime = new HashMap<Integer, Double>();
        double tempo = 120, time = 0;
        int vol = 127, loopTarget = -1;
        int[] shortDurTable = new int[16], shortVelTable = new int[16];
        boolean done = false;

        for (int tick = 0; tick < MAX_TICKS && !done; tick++) {
            if (seq.wait > 0) seq.wait--;
            for (int g = 0; seq.wait == 0 && !done; g++) {
                if (g > 1000) throw new IllegalStateException("Sequence is not advancing");
                int at = seq.pc;
                if (!pcTime.containsKey(at)) pcTime.put(at, time);
                int c = u8(d, seq);
                if (c == 0xfb) {
                    int a = u16(d, seq);
                    if (a < at) { loopTarget = a; done = true; } else seq.pc = a;
                    continue;
                }
                int f = flow(d, seq, c);
                if (f == 2) done = true;
                if (f != 0) continue;
                if (c < 0x10) { Sc t = ch[c & 15]; seq.value = (t == null || t.off) ? 1 : 0; } // seq_testchdisabled
                else if (c >= 0x50 && c < 0x90 && (c & 0xf0) != 0x90) { if (c >= 0x80) seq.value = 0; } // variation系 (引数なし)
                else if ((c & 0xf0) == 0x90) {
                    int i = c & 15;
                    int entry = u16(d, seq);
                    Sc s = ch[i];
                    if (s == null) { // 初回: チャンネルを作る
                        s = new Sc(0);
                        s.no = i;
                        ch[i] = s;
                        ctl(song, time, i, Ctl.VOL, 1);
                        ctl(song, time, i, Ctl.PAN, 0);
                        ctl(song, time, i, Ctl.BEND, 0);
                        ctl(song, time, i, Ctl.REL, -1);
                    }
                    // 2回目以降 (sequence_channel_enable): 位置・待ち・レイヤーだけ戻し、楽器や音量などの状態は残る
                    s.pc = entry; s.wait = 0; s.off = false; s.st.clear(); s.ly = new Sc[4];
                } else switch (c) {
                    case 0xc8: seq.value -= u8(d, seq); break;          // seq_subtract
                    case 0xc9: seq.value &= u8(d, seq); break;          // seq_bitand
                    case 0xcc: seq.value = u8(d, seq); break;           // seq_setval
                    case 0xd0: u8(d, seq); break;                       // setnoteallocationpolicy
                    case 0xd1: shortDurTable = table16(d, u16(d, seq)); break;
                    case 0xd2: shortVelTable = table16(d, u16(d, seq)); break;
                    case 0xd3: case 0xd5: u8(d, seq); break;            // mutebhv, mutescale
                    case 0xd4: break;                                    // seq_mute
                    case 0xd6: case 0xd7: u16(d, seq); break;           // disable/initchannels
                    case 0xda: vol = Math.max(0, Math.min(127, vol + sg(u8(d, seq)))); break; // seq_changevol
                    case 0xdb: vol = u8(d, seq); break;
                    case 0xdc: tempo = Math.max(1, Math.min(255, tempo + sg(u8(d, seq)))); song.tempos.add(new double[] { time, tempo }); break; // seq_addtempo
                    case 0xdd: tempo = u8(d, seq); song.tempos.add(new double[] { time, tempo }); break;
                    case 0xde: seq.tr += sg(u8(d, seq)); break;        // seq_transposerel
                    case 0xdf: seq.tr = sg(u8(d, seq)); break;
                    case 0xf1: break;                                    // unreservenotes
                    case 0xf2: u8(d, seq); break;                       // reservenotes
                    case 0xfd: seq.wait = vr(d, seq); break;
                    case 0xfe: seq.wait = 1; break;
                    default: warn(song, "Unknown sequence command (ignored) pc=0x" + Integer.toHexString(seq.pc - 1), c);
                }
            }
            if (done) break;
            double dt = 60.0 / (Math.max(1, tempo) * 48.0);
            for (Sc s : ch) {
                if (s == null || s.off) continue;
                if (s.wait > 0) s.wait--;
                for (int g = 0; s.wait == 0 && !s.off; g++) {
                    if (g > 1000) { s.off = true; break; }
                    int c = u8(d, s);
                    int f = flow(d, s, c);
                    if (f == 2) s.off = true;
                    if (f != 0) continue;
                    chanOp(d, song, s, ch, c, time);
                }
                if (s.off) continue;
                for (Sc l : s.ly) {
                    if (l == null || l.off) continue;
                    if (l.wait > 0) l.wait--;
                    for (int g = 0; l.wait == 0 && !l.off; g++) {
                        if (g > 1000) { l.off = true; break; }
                        int c = u8(d, l);
                        int f = flow(d, l, c);
                        if (f == 2) l.off = true;
                        if (f != 0) continue;
                        layerOp(d, song, seq, s, l, c, time, dt, shortDurTable, shortVelTable);
                    }
                }
            }
            time += dt;
        }
        song.length = time;
        song.master = vol / 127.0;
        if (loopTarget >= 0 && pcTime.containsKey(loopTarget)) song.loopStart = pcTime.get(loopTarget);
        Collections.sort(song.notes, new Comparator<Note>() {
            public int compare(Note a, Note b) { return Double.compare(a.t, b.t); }
        });
        return song;
    }

    private static void warn(Song song, String what, int c) {
        song.warnings.add(String.format("%s 0x%02X", what, c));
    }

    private static void bend(Song song, double time, Sc s) {
        double cents = s.bendRaw / 127.0 * 1200.0 + 1200.0 * Math.log(s.freqU16 / 32768.0) / Math.log(2);
        ctl(song, time, s.no, Ctl.BEND, cents);
    }

    /** チャンネルの命令 (seq_macros.asm の chan_*)。 */
    private static void chanOp(byte[] d, Song song, Sc s, Sc[] ch, int c, double time) {
        if (c < 0xc0) {
            int hi = c & 0xf0, a = c & 15;
            switch (hi) {
                case 0x00: { Sc l = s.ly[a & 3]; s.value = (a > 3 || l == null || l.off) ? 1 : 0; return; } // testlayerfinished
                case 0x10: u16(d, s); warn(song, "chan_startchannel (unsupported)", c); return;
                case 0x20: return; // disablechannel
                case 0x30: u8(d, s); return; // iowriteval2
                case 0x40: u8(d, s); s.value = 0; return; // ioreadval2
                case 0x50: case 0x60: case 0x70: return; // ioreadvalsub, setnotepriority, iowriteval
                case 0x80: s.value = 0; return; // ioreadval
                case 0x90: {
                    int i = a & 3;
                    Sc l = new Sc(u16(d, s));
                    l.ch = s;
                    s.ly[i] = l;
                    return;
                }
                case 0xa0: s.ly[a & 3] = null; return; // freelayer
                case 0xb0: warn(song, "chan_dynsetlayer (unsupported)", c); return;
                default: break;
            }
        }
        switch (c) {
            case 0xfd: s.wait = vr(d, s); return;
            case 0xfe: s.wait = 1; return;
            case 0xc1: s.inst = u8(d, s); s.env = null; s.rel = -1; ctl(song, time, s.no, Ctl.REL, -1); return; // setinstr: ADSRは楽器の値に戻る
            case 0xc2: u16(d, s); return;                       // setdyntable
            case 0xc3: s.largeNotes = false; return;
            case 0xc4: s.largeNotes = true; return;
            case 0xc5: return;                                   // dynsetdyntable
            case 0xc6: u8(d, s); return;                        // setbank
            case 0xc7: u8(d, s); u16(d, s); warn(song, "chan_writeseq (unsupported)", c); return;
            case 0xc8: s.value -= u8(d, s); return;
            case 0xc9: s.value &= u8(d, s); return;
            case 0xca: u8(d, s); return;                        // setmutebhv
            case 0xcb: { int a = u16(d, s); int p = a + s.value; s.value = (p >= 0 && p < d.length) ? (d[p] & 255) : 0; return; } // readseq
            case 0xcc: s.value = u8(d, s); return;
            case 0xcd: case 0xce: case 0xe4: return;            // external, external_pop, dyncall
            case 0xd0: case 0xd1: case 0xd6: u8(d, s); return;  // headset, allocation policy, updatesperframe
            case 0xd2: u8(d, s); return;                        // setsustain (未反映)
            case 0xd3: s.bendRaw = sg(u8(d, s)); s.freqU16 = 32768; bend(song, time, s); return; // pitchbendとfreqscaleは同じ変数に書く (後勝ち)
            case 0xd4: u8(d, s); return;                        // setreverb
            case 0xd7: s.vRS = s.vRT = u8(d, s) * 32; s.vRD = 0; return;
            case 0xd8: s.vET = u8(d, s) * 8; s.vES = 0; s.vED = 0; return;
            case 0xd9: s.rel = u8(d, s); ctl(song, time, s.no, Ctl.REL, s.rel); return;                // setdecayrelease
            case 0xda: s.env = readEnv(d, u16(d, s)); return;   // setenvelope
            case 0xdb: s.tr = sg(u8(d, s)); return;
            case 0xdc: ctl(song, time, s.no, Ctl.MIX, u8(d, s) / 128.0); return;
            case 0xdd: s.pan = u8(d, s); ctl(song, time, s.no, Ctl.PAN, (s.pan - 64) / 64.0); return;
            case 0xde: s.freqU16 = u16(d, s); s.bendRaw = 0; bend(song, time, s); return; // 同上
            case 0xdf: s.vol = u8(d, s); ctl(song, time, s.no, Ctl.VOL, s.vol / 127.0 * s.volScale); return;
            case 0xe0: s.volScale = u8(d, s) / 128.0; ctl(song, time, s.no, Ctl.VOL, s.vol / 127.0 * s.volScale); return;
            case 0xe1: s.vRS = u8(d, s) * 32; s.vRT = u8(d, s) * 32; s.vRD = u8(d, s) * 16; return;
            case 0xe2: s.vES = u8(d, s) * 8; s.vET = u8(d, s) * 8; s.vED = u8(d, s) * 16; return;
            case 0xe3: s.vDelay = u8(d, s) * 16; return;
            case 0xf1: return;
            case 0xf2: u8(d, s); return;
            case 0xf3: s.off = true; return;                     // chan_hang
            case 0xf6: return;                                   // chan_break
            default: warn(song, "Unknown channel command (ignored) ch" + s.no + " pc=0x" + Integer.toHexString(s.pc - 1), c);
        }
    }

    /** レイヤーの命令 (seq_macros.asm の layer_*) と音符。 */
    private static void layerOp(byte[] d, Song song, Sc seq, Sc s, Sc l, int c, double time, double dt,
            int[] shortDurTable, int[] shortVelTable) {
        if (c < 0xc0) {
            int len, vel, gate;
            int type = c & 0xc0;
            if (s.largeNotes) {
                if (type == 0x00) { len = l.last = vr(d, l); vel = u8(d, l); gate = u8(d, l); }
                else if (type == 0x40) { len = l.last = vr(d, l); vel = u8(d, l); gate = 0; }
                else { len = l.last; vel = u8(d, l); gate = u8(d, l); }
            } else {
                if (type == 0x00) len = l.last = vr(d, l);
                else if (type == 0x40) len = l.defPct;
                else len = l.last;
                vel = l.shortVel;
                gate = l.shortDur;
            }
            l.wait = len;
            Note n = new Note();
            n.t = time;
            n.ch = s.no;
            n.inst = l.linst >= 0 ? l.linst : s.inst;
            boolean drum = n.inst == 127;
            n.p = (c & 63) + l.idx + s.tr + (drum ? 0 : seq.tr); // 打楽器はシーケンス全体のtransposeを受けない
            n.vel = (float) ((vel / 127.0) * (vel / 127.0));
            n.dur = Math.max(0.02, (len - ((len * gate) >> 8)) * dt);
            n.env = s.env;
            n.rel = s.rel;
            n.layerPan = l.lpan;
            if (s.vET != 0 || s.vES != 0) n.vib = new int[] { s.vES, s.vET, s.vED, s.vRS, s.vRT, s.vRD, s.vDelay };
            song.notes.add(n);
            return;
        }
        if (c >= 0xd0 && c < 0xe0) { l.shortVel = shortVelTable[c & 15]; return; }   // setshortnotevelocityfromtable
        if (c >= 0xe0 && c < 0xf0) { l.shortDur = shortDurTable[c & 15]; return; }   // setshortnotedurationfromtable
        switch (c) {
            case 0xc0: l.wait = vr(d, l); return;               // layer_delay
            case 0xc1: l.shortVel = u8(d, l); return;           // setshortnotevelocity
            case 0xc2: l.idx = sg(u8(d, l)); return;            // layer_transpose
            case 0xc3: l.defPct = vr(d, l); return;             // setshortnotedefaultplaypercentage
            case 0xc4: case 0xc5: warn(song, "Legato (unsupported)", c); return;
            case 0xc6: l.linst = u8(d, l); return;              // layer_setinstr
            case 0xc7: { int mode = u8(d, l); u8(d, l); if ((mode & 0x80) == 0) vr(d, l); else u8(d, l); warn(song, "Portamento (unsupported) ch" + s.no + " pc=0x" + Integer.toHexString(l.pc), c); return; }
            case 0xc8: return;                                   // disableportamento
            case 0xc9: l.shortDur = u8(d, l); return;           // setshortnoteduration
            case 0xca: l.lpan = u8(d, l) / 128f; return;        // layer_setpan
            default: warn(song, "Unknown layer command (ignored) ch" + s.no + " pc=0x" + Integer.toHexString(l.pc - 1), c);
        }
    }

    private static void ctl(Song s, double t, int ch, int kind, double v) {
        Ctl c = new Ctl();
        c.t = t; c.ch = ch; c.kind = kind; c.v = v;
        s.ctl.add(c);
    }
}
