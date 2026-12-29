package m64player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/** Read 16-bit/8-bit PCM WAV files. If an smpl chunk is present, also extract the loop points. */
final class WavReader {
    private WavReader() {}

    private static int le16(byte[] b, int p) { return (b[p] & 0xff) | ((b[p + 1] & 0xff) << 8); }
    private static int le32(byte[] b, int p) { return le16(b, p) | (le16(b, p + 2) << 16); }

    static SampleBank.Wave read(File f) throws IOException {
        byte[] b = Files.readAllBytes(f.toPath());
        if (b.length < 12 || b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F') throw new IOException("Not a wav file");
        int channels = 1, bits = 16, dataOff = -1, dataLen = 0, ls = -1, le = -1;
        int p = 12;
        while (p + 8 <= b.length) {
            String id = new String(b, p, 4, "ISO-8859-1");
            int sz = le32(b, p + 4);
            int body = p + 8;
            if (sz < 0 || body + sz > b.length) sz = Math.max(0, b.length - body);
            if (id.equals("fmt ")) {
                if (le16(b, body) != 1) throw new IOException("Only PCM is supported");
                channels = le16(b, body + 2);
                bits = le16(b, body + 14);
            } else if (id.equals("data")) {
                dataOff = body;
                dataLen = sz;
            } else if (id.equals("smpl") && sz >= 36 && le32(b, body + 28) > 0 && sz >= 60) {
                ls = le32(b, body + 44);
                le = le32(b, body + 48);
            }
            p = body + sz + (sz & 1);
        }
        if (dataOff < 0) throw new IOException("No data chunk");
        if (bits != 16 && bits != 8) throw new IOException(bits + "-bit is not supported");
        int bytes = bits / 8, frames = dataLen / (bytes * channels);
        float[] out = new float[frames];
        for (int i = 0; i < frames; i++) {
            float sum = 0;
            for (int c = 0; c < channels; c++) {
                int q = dataOff + (i * channels + c) * bytes;
                sum += bits == 16 ? (short) le16(b, q) / 32768f : ((b[q] & 0xff) - 128) / 128f;
            }
            out[i] = sum / channels;
        }
        SampleBank.Wave w = new SampleBank.Wave();
        w.data = out;
        if (ls >= 0 && le > ls && ls < frames) {
            w.loopStart = ls;
            w.loopEnd = Math.min(le + 1, frames); 
        }
        return w;
    }
}
