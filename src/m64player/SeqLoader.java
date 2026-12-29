package m64player;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** .m64 (バイナリ) または .mus (テキスト、SEQ64形式) を読み込み、m64のバイト列にして返す。 */
public final class SeqLoader {
    private SeqLoader() {}

    private static final Pattern LABEL = Pattern.compile("^(\\w+):$");
    private static final Pattern OP = Pattern.compile("^(seq|chan|layer|envelope|sound)_(\\w+)\\s*(.*)$");

    public static byte[] load(File f) throws IOException {
        byte[] raw = Files.readAllBytes(f.toPath());
        if (f.getName().toLowerCase().endsWith(".mus")) {
            return assemble(new String(raw, StandardCharsets.UTF_8));
        }
        return raw;
    }


    /** 命令の表 (seq_macros.asm と同じ)。 {名前, 命令コード(16進), "+"=最初の引数を命令コードに足す, 残りの引数の型}
     *  型: B=1バイト W=2バイト L=ラベル(2バイト) V=可変長(1～2バイト) N=2バイト長 */
    private static final Map<String, String[]> SPEC = new HashMap<String, String[]>();
    private static void sp(String name, String code, String add, String types) { SPEC.put(name, new String[] { code, add, types }); }
    static {
        // seq
        sp("seq_testchdisabled", "00", "+", ""); sp("seq_subvariation", "50", "+", ""); sp("seq_setvariation", "70", "+", "");
        sp("seq_getvariation", "80", "+", ""); sp("seq_startchannel", "90", "+", "L");
        sp("seq_subtract", "c8", "", "B"); sp("seq_bitand", "c9", "", "B"); sp("seq_setval", "cc", "", "B");
        sp("seq_setnoteallocationpolicy", "d0", "", "B"); sp("seq_setshortnotedurationtable", "d1", "", "L");
        sp("seq_setshortnotevelocitytable", "d2", "", "L"); sp("seq_setmutebhv", "d3", "", "B"); sp("seq_mute", "d4", "", "");
        sp("seq_setmutescale", "d5", "", "B"); sp("seq_disablechannels", "d6", "", "W"); sp("seq_initchannels", "d7", "", "W");
        sp("seq_changevol", "da", "", "B"); sp("seq_setvol", "db", "", "B"); sp("seq_addtempo", "dc", "", "B");
        sp("seq_settempo", "dd", "", "B"); sp("seq_transposerel", "de", "", "B"); sp("seq_transpose", "df", "", "B");
        sp("seq_unreservenotes", "f1", "", ""); sp("seq_reservenotes", "f2", "", "B");
        sp("seq_bgez", "f5", "", "L"); sp("seq_loopend", "f7", "", ""); sp("seq_loop", "f8", "", "B"); sp("seq_bltz", "f9", "", "L");
        sp("seq_beqz", "fa", "", "L"); sp("seq_jump", "fb", "", "L"); sp("seq_call", "fc", "", "L");
        sp("seq_delay", "fd", "", "V"); sp("seq_delay1", "fe", "", ""); sp("seq_end", "ff", "", "");
        // chan
        sp("chan_testlayerfinished", "00", "+", ""); sp("chan_startchannel", "10", "+", "L"); sp("chan_disablechannel", "20", "+", "");
        sp("chan_iowriteval2", "30", "+", "B"); sp("chan_ioreadval2", "40", "+", "B"); sp("chan_ioreadvalsub", "50", "+", "");
        sp("chan_setnotepriority", "60", "+", ""); sp("chan_iowriteval", "70", "+", ""); sp("chan_ioreadval", "80", "+", "");
        sp("chan_setlayer", "90", "+", "L"); sp("chan_freelayer", "a0", "+", ""); sp("chan_dynsetlayer", "b0", "+", "");
        sp("chan_setinstr", "c1", "", "B"); sp("chan_setdyntable", "c2", "", "L"); sp("chan_largenotesoff", "c3", "", "");
        sp("chan_largenoteson", "c4", "", ""); sp("chan_dynsetdyntable", "c5", "", ""); sp("chan_setbank", "c6", "", "B");
        sp("chan_writeseq", "c7", "", "BL"); sp("chan_subtract", "c8", "", "B"); sp("chan_bitand", "c9", "", "B");
        sp("chan_setmutebhv", "ca", "", "B"); sp("chan_readseq", "cb", "", "L"); sp("chan_setval", "cc", "", "B");
        sp("chan_external", "cd", "", ""); sp("chan_external_pop", "ce", "", "");
        sp("chan_stereoheadseteffects", "d0", "", "B"); sp("chan_setnoteallocationpolicy", "d1", "", "B");
        sp("chan_setsustain", "d2", "", "B"); sp("chan_pitchbend", "d3", "", "B"); sp("chan_setreverb", "d4", "", "B");
        sp("chan_setupdatesperframe_unimplemented", "d6", "", "B"); sp("chan_setvibratorate", "d7", "", "B");
        sp("chan_setvibratoextent", "d8", "", "B"); sp("chan_setdecayrelease", "d9", "", "B"); sp("chan_setenvelope", "da", "", "L");
        sp("chan_transpose", "db", "", "B"); sp("chan_setpanmix", "dc", "", "B"); sp("chan_setpan", "dd", "", "B");
        sp("chan_freqscale", "de", "", "W"); sp("chan_setvol", "df", "", "B"); sp("chan_setvolscale", "e0", "", "B");
        sp("chan_setvibratoratelinear", "e1", "", "BBB"); sp("chan_setvibratoextentlinear", "e2", "", "BBB");
        sp("chan_setvibratodelay", "e3", "", "B"); sp("chan_dyncall", "e4", "", "");
        sp("chan_unreservenotes", "f1", "", ""); sp("chan_reservenotes", "f2", "", "B"); sp("chan_hang", "f3", "", "");
        sp("chan_bgez", "f5", "", "L"); sp("chan_break", "f6", "", ""); sp("chan_loopend", "f7", "", ""); sp("chan_loop", "f8", "", "B");
        sp("chan_bltz", "f9", "", "L"); sp("chan_beqz", "fa", "", "L"); sp("chan_jump", "fb", "", "L"); sp("chan_call", "fc", "", "L");
        sp("chan_delay", "fd", "", "V"); sp("chan_delay_long", "fd", "", "N"); sp("chan_delay1", "fe", "", ""); sp("chan_end", "ff", "", "");
        // layer
        sp("layer_note0", "00", "+", "VBB"); sp("layer_note0_SHORT", "00", "+", "V"); sp("layer_note1", "40", "+", "VB");
        sp("layer_note1_SHORT", "40", "+", ""); sp("layer_note1_long", "40", "+", "NB"); sp("layer_note2", "80", "+", "BB");
        sp("layer_note2_SHORT", "80", "+", "");
        sp("layer_delay", "c0", "", "V"); sp("layer_delay_long", "c0", "", "N");
        sp("layer_setshortnotevelocity", "c1", "", "B"); sp("layer_transpose", "c2", "", "B");
        sp("layer_setshortnotedefaultplaypercentage", "c3", "", "V"); sp("layer_somethingon", "c4", "", "");
        sp("layer_somethingoff", "c5", "", ""); sp("layer_setinstr", "c6", "", "B"); sp("layer_portamento", "c7", "", "B");
        sp("layer_disableportamento", "c8", "", ""); sp("layer_setshortnoteduration", "c9", "", "B"); sp("layer_setpan", "ca", "", "B");
        sp("layer_setshortnotevelocityfromtable", "d0", "+", ""); sp("layer_setshortnotedurationfromtable", "e0", "+", "");
        sp("layer_loopend", "f7", "", ""); sp("layer_loop", "f8", "", "B"); sp("layer_jump", "fb", "", "L");
        sp("layer_call", "fc", "", "L"); sp("layer_end", "ff", "", "");
    }

    /** XMLの命令表との差異 (米国版の実装を優先して残したもの)。 */
    static final List<String> XML_DIFFS = new ArrayList<String>();
    /** XMLで追加された命令の数。 */
    static int xmlAdded = 0, xmlSame = 0;

    /** 同梱の sm64_cmds.xml (SM64 decomp 命令リスト) を読み込み、SPECに取り込む。
     *  既にある命令と内容が違う場合は米国版ソースに合わせた既存定義を残し、差異を XML_DIFFS に記録する。 */
    private static void loadXml() {
        try {
            java.io.InputStream in = SeqLoader.class.getResourceAsStream("sm64_cmds.xml");
            if (in == null) return;
            javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            org.w3c.dom.Document doc = f.newDocumentBuilder().parse(in);
            org.w3c.dom.NodeList cl = doc.getElementsByTagName("command");
            for (int i = 0; i < cl.getLength(); i++) {
                org.w3c.dom.Element c = (org.w3c.dom.Element) cl.item(i);
                String name = c.getAttribute("name");
                int cmd = Integer.parseInt(c.getAttribute("cmd"));
                String add = "", types = "";
                org.w3c.dom.NodeList pl = c.getElementsByTagName("parameter");
                for (int k = 0; k < pl.getLength(); k++) {
                    org.w3c.dom.Element p = (org.w3c.dom.Element) pl.item(k);
                    String ds = p.getAttribute("datasrc");
                    int len = p.getAttribute("datalen").isEmpty() ? 0 : Integer.parseInt(p.getAttribute("datalen"));
                    if (ds.equals("offset")) add = "+";
                    else if (ds.equals("variable")) types += "V";
                    else if (ds.equals("fixed")) {
                        if (len == 2) types += p.getAttribute("meaning").equals("Absolute Address") ? "L" : "W";
                        else types += "B";
                    }
                }
                String[] spec = { String.format("%02x", cmd), add, types };
                String[] old = SPEC.get(name);
                if (old == null) { SPEC.put(name, spec); xmlAdded++; }
                else if (old[0].equals(spec[0]) && old[1].equals(spec[1]) && old[2].equals(spec[2])) xmlSame++;
                else XML_DIFFS.add(name + " XML=" + spec[0] + "," + spec[1] + "," + spec[2] + " impl=" + old[0] + "," + old[1] + "," + old[2]);
            }
        } catch (Exception e) {
            XML_DIFFS.add("Failed to load sm64_cmds.xml: " + e);
        }
    }
    static { loadXml(); }

    private static int num(String s) {
        s = s.trim();
        boolean neg = s.startsWith("-");
        if (neg) s = s.substring(1);
        int v = (s.startsWith("0x") || s.startsWith("0X")) ? Integer.parseInt(s.substring(2), 16) : Integer.parseInt(s);
        return neg ? -v : v;
    }

    private static void var(ByteArrayOutputStream o, int x) {
        if (x >= 128) {
            o.write(0x80 | ((x >> 8) & 0x7f));
            o.write(x & 0xff);
        } else {
            o.write(x);
        }
    }

    public static byte[] assemble(String src) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, Integer> labels = new HashMap<String, Integer>();
        List<Object[]> fixups = new ArrayList<Object[]>();
        for (String line : src.split("\\r?\\n")) {
            int sc = line.indexOf(';');
            if (sc >= 0) line = line.substring(0, sc);
            line = line.trim();
            if (line.isEmpty()) continue;
            Matcher m = LABEL.matcher(line);
            if (m.matches()) {
                labels.put(m.group(1), out.size());
                continue;
            }
            m = OP.matcher(line);
            if (!m.matches()) continue; // .n64 / .open など
            String kind = m.group(1), op = m.group(2), rest = m.group(3).trim();
            String[] a = rest.isEmpty() ? new String[0] : rest.split(",");
            for (int i = 0; i < a.length; i++) a[i] = a[i].trim();
            String key = kind + "_" + op;
            if (kind.equals("envelope")) { // エンベロープ: 2バイトずつ
                int x0 = 0, x1 = 0, ai2 = 0;
                switch (op) {
                    case "line": x0 = num(a[0]); x1 = num(a[1]); out.write((x0 >> 8) & 0xff); out.write(x0 & 0xff); out.write((x1 >> 8) & 0xff); out.write(x1 & 0xff); continue;
                    case "disable": out.write(0); out.write(0); break;
                    case "hang": out.write(0xff); out.write(0xff); break;
                    case "goto": out.write(0xff); out.write(0xfe); break;
                    case "restart": out.write(0xff); out.write(0xfd); break;
                    default: throw new IllegalArgumentException("Unsupported command: " + key);
                }
                int x = num(a[0]);
                out.write((x >> 8) & 0xff); out.write(x & 0xff);
                continue;
            }
            if (key.equals("sound_ref")) { ref(out, fixups, a[0]); continue; }
            String[] sp = SPEC.get(key);
            if (sp == null) throw new IllegalArgumentException("Unsupported command: " + key);
            int base = Integer.parseInt(sp[0], 16);
            int ai = 0;
            if (sp[1].equals("+")) base += num(a[ai++]);
            out.write(base);
            for (char t : sp[2].toCharArray()) {
                if (ai >= a.length) throw new IllegalArgumentException(key + ": missing arguments: " + line);
                String v = a[ai++];
                switch (t) {
                    case 'B': out.write(num(v) & 0xff); break;
                    case 'W': { int x = num(v); out.write((x >> 8) & 0xff); out.write(x & 0xff); break; }
                    case 'L': ref(out, fixups, v); break;
                    case 'V': var(out, num(v)); break;
                    case 'N': { int x = num(v); out.write(0x80 | ((x >> 8) & 0x7f)); out.write(x & 0xff); break; }
                    default: throw new IllegalStateException("spec " + t);
                }
            }
            if (key.equals("layer_portamento")) { // c7, mode, target, time(mode bit7=0: var / 1: u8)
                int mode = num(a[0]);
                out.write(num(a[1]) & 0xff);
                if ((mode & 0x80) == 0) var(out, num(a[2])); else out.write(num(a[2]) & 0xff);
            }
        }
        byte[] b = out.toByteArray();
        for (Object[] f : fixups) {
            Integer addr = labels.get((String) f[1]);
            if (addr == null) throw new IllegalArgumentException("Label not found: " + f[1]);
            int p = (Integer) f[0];
            b[p] = (byte) (addr >> 8);
            b[p + 1] = (byte) addr.intValue();
        }
        return b;
    }

    private static void ref(ByteArrayOutputStream out, List<Object[]> fix, String name) {
        fix.add(new Object[] { out.size(), name });
        out.write(0);
        out.write(0);
    }
}
