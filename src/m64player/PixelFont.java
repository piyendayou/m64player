package m64player;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;

/** 6x8ドットのビットマップ文字 (英数字と記号)。小文字は大文字で描く。日本語などはJavaのフォントで描く。 */
final class PixelFont {
    private PixelFont() {}

    static final int ADV = 6, H = 8;
    /** ASCII 32..95 の各文字 8行分 (1行=6ビット、左端が最上位ビット) */
    private static final String DATA =
        "000000000000000004040404040004000a0a0a00000000000a0a1f143e141400040f141c07051e0438283a0c170507000e080c1513120d000404040000000000" +
        "08080808080808040804040404040808150e0e15000000000004041f040400000000000000000808000000000e00000000000000000008000102020404080810" +
        "0e11111511110e001c04040404041f000e11010306081f000e11010e01110e0002060a1a1f0202001e101e0101011e000f18101e11110e001f03020204040800" +
        "0e11110e11110e000e11110f01031e000000080000000800000008000000080800010e100e01000000003e003e00000000100e010e1000001e02040808000800" +
        "0e0917151515170804040a0a0e1111001e11111e11111e000f19101010190f001e13111111131e001f10101f10101f001f10101f101010000e19101311190f00" +
        "1111111f111111001f04040404041f000e02020202120c0011121418141211001010101010101f00111b1b151111110011191915131311000e11111111110e00" +
        "1e11111e101010000e11111111110e031e11111e131110000e11100e01110e001f040404040404001111111111110e0011110a0a0a040400212d2d1e12121200" +
        "110a0a040a0a1100110a0a04040404001f02020408081f00080808080808080c1008080404020201040404040404040c08142200000000000000000000000000";
    private static final int[] BITS = new int[64 * 8];
    static {
        for (int i = 0; i < BITS.length; i++) BITS[i] = Integer.parseInt(DATA.substring(i * 2, i * 2 + 2), 16);
    }
    private static final Font FALLBACK = new Font(Font.DIALOG, Font.PLAIN, 9);

    /** 文字列を描いて、描いた幅(ドット)を返す。(x,y) は左上。 */
    static int draw(Graphics2D g, String s, int x, int y, Color c) {
        g.setColor(c);
        int cx = x;
        for (int i = 0; i < s.length(); i++) {
            char ch = Character.toUpperCase(s.charAt(i));
            if (ch >= 32 && ch < 96) {
                int base = (ch - 32) * 8;
                for (int r = 0; r < 8; r++) {
                    int v = BITS[base + r];
                    for (int b = 0; b < 6; b++) if ((v & (0x20 >> b)) != 0) g.fillRect(cx + b, y + r, 1, 1);
                }
                cx += ADV;
            } else {
                Font old = g.getFont();
                g.setFont(FALLBACK);
                g.drawString(String.valueOf(s.charAt(i)), cx, y + 7);
                cx += g.getFontMetrics().charWidth(s.charAt(i));
                g.setFont(old);
            }
        }
        return cx - x;
    }

    static int width(Graphics2D g, String s) {
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            w += (Character.toUpperCase(ch) >= 32 && Character.toUpperCase(ch) < 96) ? ADV : g.getFontMetrics(FALLBACK).charWidth(ch);
        }
        return w;
    }
}
