package m64player;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

/** Reads every image in a Windows .ico file (PNG entries and 32/24/8/4/1-bit BMP entries). */
final class IcoReader {
    private IcoReader() { }

    static List<BufferedImage> read(File f) throws IOException {
        byte[] b = Files.readAllBytes(f.toPath());
        if (b.length < 6 || u16(b, 0) != 0 || u16(b, 2) != 1) throw new IOException("not an .ico file");
        int n = u16(b, 4);
        List<BufferedImage> out = new ArrayList<BufferedImage>();
        for (int i = 0; i < n; i++) {
            int e = 6 + i * 16;
            if (e + 16 > b.length) break;
            int size = s32(b, e + 8), off = s32(b, e + 12);
            if (off < 0 || size <= 0 || off + size > b.length) continue;
            try {
                BufferedImage im;
                if (size >= 8 && (b[off] & 0xff) == 0x89 && b[off + 1] == 'P' && b[off + 2] == 'N' && b[off + 3] == 'G')
                    im = ImageIO.read(new ByteArrayInputStream(b, off, size));
                else im = bmp(b, off);
                if (im != null) out.add(im);
            } catch (Exception ignore) { }   // skip a broken entry, keep the others
        }
        return out;
    }

    /** DIB entry: header, optional palette, XOR bitmap (bottom-up), AND mask */
    private static BufferedImage bmp(byte[] b, int off) {
        int hs = s32(b, off), w = s32(b, off + 4), h = s32(b, off + 8) / 2, bpp = u16(b, off + 14);
        int colors = s32(b, off + 32);
        if (w <= 0 || h <= 0 || w > 1024 || h > 1024) return null;
        int pal = off + hs;
        if (bpp <= 8 && colors == 0) colors = 1 << bpp;
        int px = pal + (bpp <= 8 ? colors * 4 : 0);
        int stride = ((w * bpp + 31) / 32) * 4, mstride = ((w + 31) / 32) * 4, mask = px + stride * h;
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        boolean anyAlpha = false;
        if (bpp == 32) for (int y = 0; y < h && !anyAlpha; y++) for (int x = 0; x < w; x++) if ((b[px + y * stride + x * 4 + 3] & 0xff) != 0) { anyAlpha = true; break; }
        for (int y = 0; y < h; y++) {
            int row = px + (h - 1 - y) * stride;
            for (int x = 0; x < w; x++) {
                int argb;
                if (bpp == 32) {
                    int p = row + x * 4;
                    int a = anyAlpha ? b[p + 3] & 0xff : 255;
                    argb = (a << 24) | ((b[p + 2] & 0xff) << 16) | ((b[p + 1] & 0xff) << 8) | (b[p] & 0xff);
                } else if (bpp == 24) {
                    int p = row + x * 3;
                    argb = 0xff000000 | ((b[p + 2] & 0xff) << 16) | ((b[p + 1] & 0xff) << 8) | (b[p] & 0xff);
                } else {
                    int bit = x * bpp, v = ((b[row + bit / 8] & 0xff) >> (8 - bpp - bit % 8)) & ((1 << bpp) - 1);
                    int q = pal + v * 4;
                    argb = 0xff000000 | ((b[q + 2] & 0xff) << 16) | ((b[q + 1] & 0xff) << 8) | (b[q] & 0xff);
                }
                if (!(bpp == 32 && anyAlpha) && mask + (h - 1 - y) * mstride + x / 8 < b.length) {
                    int m = (b[mask + (h - 1 - y) * mstride + x / 8] >> (7 - x % 8)) & 1;
                    if (m == 1) argb = 0;
                }
                im.setRGB(x, y, argb);
            }
        }
        return im;
    }

    private static int u16(byte[] b, int p) { return (b[p] & 0xff) | ((b[p + 1] & 0xff) << 8); }
    private static int s32(byte[] b, int p) { return u16(b, p) | (u16(b, p + 2) << 16); }
}
