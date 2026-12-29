package m64player;

/** 0x80=saw, 0x81=triangle, 0x82=sine, 0x83=square
 */
final class WaveTables {
    private WaveTables() {}

    static final float[][] TABLES = { saw(), triangle(), sine(), square() };

    private static float[] saw() {
        float[] t = new float[64];
        for (int i = 0; i < 64; i++) {
            int v = i == 0 ? 0 : i < 32 ? 1024 * i - 1 : i == 32 ? -32767 : -(1024 * (64 - i) - 1);
            t[i] = v / 32768f;
        }
        return t;
    }

    private static float[] triangle() {
        float[] t = new float[64];
        for (int i = 0; i < 64; i++) {
            int v;
            if (i == 0 || i == 32) v = 0;
            else if (i <= 16) v = 2048 * i - 1;
            else if (i < 32) v = 2048 * (32 - i) - 1;
            else if (i <= 48) v = -(2048 * (i - 32) - 1);
            else v = -(2048 * (64 - i) - 1);
            t[i] = v / 32768f;
        }
        return t;
    }

    private static float[] sine() {
        float[] t = new float[64];
        for (int i = 0; i < 64; i++) t[i] = (float) Math.round(32767 * Math.sin(2 * Math.PI * i / 64)) / 32768f;
        return t;
    }

    private static float[] square() {
        float[] t = new float[64];
        for (int i = 0; i < 64; i++) t[i] = i < 16 ? 0 : i < 32 ? 32767 / 32768f : i < 48 ? 0 : -32767 / 32768f;
        return t;
    }
}
