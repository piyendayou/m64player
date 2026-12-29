package m64player;

/** ソース(src/audio/data.c)の64サンプル波形。楽器番号 0x80=saw, 0x81=triangle, 0x82=sine, 0x83=square。
 *  0x84 はこのプレイヤー独自の追加波形 (SM64本来の命令には存在しない): 任意の倍音構成を
 *  加算合成した波形で、近似テスト用に用意した。符号はノコギリ波と同じ交代式、振幅だけ
 *  参照音声の実測スペクトルに合わせてある。 */
final class WaveTables {
    private WaveTables() {}

    /** 2024-12 近似テスト: Romantic_Tp_67.wav の倍音振幅 (1..24次) を基に加算合成。 */
    private static final double[] CUSTOM1_HARM = {
        1.0000,1.2733,1.8316,1.8265,1.4960,1.0174,0.9578,0.8664,0.7577,0.6403,
        0.5237,0.4879,0.3911,0.2972,0.2039,0.1583,0.1331,0.1132,0.0945,0.0755,
        0.0583,0.0473,0.0440,0.0402
    };

    static final float[][] TABLES = { saw(), triangle(), sine(), square(), custom1() };

    private static float[] custom1() {
        float[] t = new float[64];
        for (int i = 0; i < 64; i++) {
            double v = 0;
            for (int k = 1; k <= CUSTOM1_HARM.length; k++) {
                double sign = (k % 2 == 1) ? 1 : -1;
                v += CUSTOM1_HARM[k - 1] * sign * Math.sin(2 * Math.PI * k * i / 64);
            }
            t[i] = (float) v;
        }
        float max = 1e-9f;
        for (float v : t) max = Math.max(max, Math.abs(v));
        for (int i = 0; i < 64; i++) t[i] /= max;
        return t;
    }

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

    /** 0 → 最大 → 0 → 最小 を16サンプルずつ。 */
    private static float[] square() {
        float[] t = new float[64];
        for (int i = 0; i < 64; i++) t[i] = i < 16 ? 0 : i < 32 ? 32767 / 32768f : i < 48 ? 0 : -32767 / 32768f;
        return t;
    }
}
