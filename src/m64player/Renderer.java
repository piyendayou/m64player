package m64player;

import java.util.List;

/** 曲の音符一覧とwavから、32000Hzのステレオ音声を作る。 */
public final class Renderer {
    private Renderer() {}

    public static final int RATE = SampleBank.RATE;
    private static final int BLOCK = 128;
    private static final int ATTACK = RATE / 300;  // 約3ms
    private static final int RELEASE = RATE / 25;  // 約40ms
    private static final float AMP = 0.25f;
    private static final float WAVE_AMP = 1.0f;    // 実機は合成波形を楽器サンプルと同じ倍率で鳴らす (以前の0.5は独自の調整だった)

    /** ゲームのADSR (effects.c adsr_update, 米国版)。UPDATE サンプルごとに1回進む。 */
    private static final int UPDATE = 132; // 528サンプル/フレーム ÷ 4回
    private static final class Env {
        private static final int LOOP = 1, FADE = 2, HANG = 3, RELEASE = 4, DISABLED = 5;
        private final int[] e;
        private double fadeOut;
        private int state = LOOP, idx = 0, delay = 0;
        private double cur = 0, vel = 0;
        private boolean relReq;

        Env(int[] env, int release) {
            e = env;
            fadeOut = (release > 0 ? release * 24 : 0x8000 / 4);
        }

        void release() { relReq = true; }
        void setRelease(int release) { fadeOut = (release > 0 ? release * 24 : 0x8000 / 4); }
        boolean done() { return state == DISABLED; }

        /** 1回進めて現在の値 (0～32767くらい) を返す。 */
        double update() {
            if (relReq && state != DISABLED) { state = RELEASE; relReq = false; }
            if (state == LOOP) {
                int guard = 0;
                while (state == LOOP && guard++ < 16) {
                    if (idx * 2 >= e.length) { state = HANG; break; }
                    int d = e[idx * 2], a = e[idx * 2 + 1];
                    if (d == 0) state = DISABLED;
                    else if (d == -1) state = HANG;
                    else if (d == -2) idx = a;
                    else if (d == -3) { cur = 0; idx = 0; }
                    else {
                        delay = d;
                        vel = (a - cur) / d;
                        state = FADE;
                        idx++;
                    }
                }
            }
            if (state == FADE) {
                cur += vel;
                if (--delay <= 0) state = LOOP;
            } else if (state == RELEASE) {
                cur -= fadeOut;
                if (cur < 100) { cur = 0; state = DISABLED; }
            }
            return cur;
        }
    }

    /** ゲームの標準エンベロープ (data.c gDefaultEnvelope)。 */
    private static final int[] DEFAULT_ENV = { 4, 32000, 1000, 32000, -1, 0 };

    /** ビブラート (effects.c get_vibrato_freq_scale)。UPDATEごとに1回進める。 */
    private static final class Vib {
        private static final int[] CURVE = { 0, 8, 16, 24, 32, 40, 48, 56, 64, 72, 80, 88, 96, 104, 112, 120 };
        private final int extentStart, extentTarget, extentDelay, rateStart, rateTarget, rateDelay;
        private int delay, extentTimer, rateTimer;
        private double extent, rate;
        private int time;

        Vib(int[] v) {
            extentStart = v[0]; extentTarget = v[1]; extentDelay = v[2];
            rateStart = v[3]; rateTarget = v[4]; rateDelay = v[5];
            delay = v[6];
            extentTimer = extentDelay;
            extent = extentTimer == 0 ? extentTarget : extentStart;
            rateTimer = rateDelay;
            rate = rateTimer == 0 ? rateTarget : rateStart;
        }

        double update() {
            if (delay != 0) { delay--; return 1; }
            if (extentTimer != 0) {
                if (extentTimer == 1) extent = extentTarget;
                else extent += (int) ((extentTarget - (int) extent) / extentTimer);
                extentTimer--;
            } else if (extentTarget != (int) extent) {
                extentTimer = extentDelay;
                if (extentTimer == 0) extent = extentTarget;
            }
            if (rateTimer != 0) {
                if (rateTimer == 1) rate = rateTarget;
                else rate += (int) ((rateTarget - (int) rate) / rateTimer);
                rateTimer--;
            } else if (rateTarget != (int) rate) {
                rateTimer = rateDelay;
                if (rateTimer == 0) rate = rateTarget;
            }
            if (extent == 0) return 1;
            time += (int) rate;
            int index = (time >> 10) & 0x3F, pc;
            switch (index & 0x30) {
                case 0x10: pc = CURVE[31 - index]; break;
                case 0x00: pc = CURVE[index]; break;
                case 0x20: pc = -CURVE[index - 0x20]; break;
                default: pc = -CURVE[63 - index]; break;
            }
            double scale = 0.5 * Math.pow(2, (pc + 127) / 127.0);
            return 1 + extent / 4096.0 * (scale - 1);
        }
    }

    public static final class Result {
        public short[] pcm;           // 左右交互
        public int frames;            // 全フレーム数 (余韻込み)
        public int loopStart, loopEnd; // リピート時にここを繰り返す
        public float[][] level;       // チャンネルごとの音量(実効値)。1/60秒ごと [16][bin]
        public float scale = 1f;      // 正規化の倍率 (pcm = 元の値 × scale)。元の大きさで比べるときに使う
    }

    public static Result render(SeqSim.Song song, SampleBank bank) {
        int frames = (int) ((song.length + 1.0) * RATE);
        int nb = frames / BLOCK + 2;
        float[][] vol = new float[16][nb], pan = new float[16][nb], bend = new float[16][nb], mixw = new float[16][nb], relc = new float[16][nb];
        double[][] cur = new double[5][16];
        for (int c = 0; c < 16; c++) { cur[SeqSim.Ctl.VOL][c] = 1; cur[SeqSim.Ctl.MIX][c] = 1; cur[SeqSim.Ctl.REL][c] = -1; }
        List<SeqSim.Ctl> ctl = song.ctl;
        int ci = 0;
        for (int b = 0; b < nb; b++) {
            double tb = (double) b * BLOCK / RATE;
            while (ci < ctl.size() && ctl.get(ci).t <= tb) {
                SeqSim.Ctl e = ctl.get(ci++);
                cur[e.kind][e.ch] = e.v;
            }
            for (int c = 0; c < 16; c++) {
                vol[c][b] = (float) cur[SeqSim.Ctl.VOL][c];
                pan[c][b] = (float) cur[SeqSim.Ctl.PAN][c];
                bend[c][b] = (float) cur[SeqSim.Ctl.BEND][c];
                mixw[c][b] = (float) cur[SeqSim.Ctl.MIX][c];
                relc[c][b] = (float) cur[SeqSim.Ctl.REL][c];
            }
        }

        float[] left = new float[frames], right = new float[frames];
        float[][] lv = new float[16][(int) ((long) frames * 60 / RATE) + 2];
        float master = (float) song.master * AMP;
        for (SeqSim.Note n : song.notes) {
            int start = (int) (n.t * RATE);
            if (start >= frames) continue;
            boolean wave = n.inst >= 0x80 && n.inst <= 0x84;
            boolean drum = n.inst == 0x7f;
            SampleBank.Wave w = null;
            if (drum) w = bank.drum(n.p);
            else if (!wave) {
                if (n.inst > 0x7f) { bank.missing.add(String.format("Instrument 0x%02X (unsupported number)", n.inst)); continue; }
                w = bank.inst(n.inst).pick(n.p);
            }
            if (!wave && (w == null || w.data.length == 0)) continue;
            mix(left, right, frames, n, start, wave, drum, w, vol, pan, bend, mixw, relc, master, lv);
        }

        float peak = 0;
        for (int i = 0; i < frames; i++) peak = Math.max(peak, Math.max(Math.abs(left[i]), Math.abs(right[i])));
        float scale = peak > 0 ? 0.9f / peak : 1f;
        Result r = new Result();
        r.frames = frames;
        r.scale = scale;
        r.pcm = new short[frames * 2];
        for (int i = 0; i < frames; i++) {
            r.pcm[2 * i] = (short) Math.round(left[i] * scale * 32767);
            r.pcm[2 * i + 1] = (short) Math.round(right[i] * scale * 32767);
        }
        float per = RATE / 60f;
        for (float[] a : lv) for (int i = 0; i < a.length; i++) a[i] = (float) Math.sqrt(a[i] / per) * scale;
        r.level = lv;
        int len = Math.min(frames, (int) (song.length * RATE));
        r.loopStart = song.loopStart >= 0 ? (int) (song.loopStart * RATE) : 0;
        r.loopEnd = len;
        return r;
    }

    private static void mix(float[] left, float[] right, int frames, SeqSim.Note n, int start, boolean wave, boolean drum,
            SampleBank.Wave w, float[][] vol, float[][] pan, float[][] bend, float[][] mixw, float[][] relc, float master, float[][] lv) {
        int relAt = start + (int) (n.dur * RATE);
        double f = Math.pow(2, (n.p - 39) / 12.0) * (n.p >= 117 ? 0.5 : 1.0); // 音符39で元の高さ (waveは32000Hzとみなす)
        // 合成波形: 高い音ほど1周期のサンプル数を減らす (ソースのbuild_synthetic_waveと同じ)
        float[] tab = null;
        double waveScale = 1;
        if (wave) {
            int cnt, stepSize;
            if (f < 1) { cnt = 64; waveScale = 1.0465; stepSize = 1; }
            else if (f < 2) { cnt = 32; waveScale = 0.52325; stepSize = 2; }
            else if (f < 4) { cnt = 16; waveScale = 0.26263; stepSize = 4; }
            else { cnt = 8; waveScale = 0.13081; stepSize = 8; }
            float[] src = WaveTables.TABLES[n.inst - 0x80];
            tab = new float[cnt];
            for (int k = 0; k < cnt; k++) tab[k] = src[k * stepSize];
        }
        int loopS = -1, loopE = -1, loopsLeft = -1;
        if (!wave && w.loopStart >= 0) { loopS = w.loopStart; loopE = w.loopEnd; loopsLeft = w.loopCount; }
        float tune = wave ? 1f : w.tune;
        // ADSR: 打楽器は打楽器自身の値。それ以外はシーケンスで指定された値があればそれ、無ければ楽器の値。
        int[] envArr;
        int relRate;
        if (drum) { envArr = w.env; relRate = w.release; }
        else {
            envArr = n.env != null ? n.env : (w != null ? w.env : null);
            relRate = n.rel >= 0 ? n.rel : (w != null ? w.release : -1);
            if (wave) { // 合成波形はゲームの標準エンベロープ (gDefaultEnvelope, 解放 0x20)
                if (envArr == null) envArr = DEFAULT_ENV;
                if (relRate < 0) relRate = 32;
            }
        }
        Env env = envArr != null ? new Env(envArr, relRate) : null;
        double envPrev = 0, envNext = 0;
        boolean relDone = false;
        // 打楽器自身のpan (0.5=中央)。それ以外はレイヤーのpan。
        float layerPan = (drum && w.pan >= 0) ? w.pan / 128f : (!drum && n.layerPan >= 0 ? n.layerPan : 0.5f);
        Vib vib = n.vib != null ? new Vib(n.vib) : null;
        double vibMul = 1;

        double pos = 0, step = 1;
        int lastBlk = -1;
        float gl = 0, gr = 0;
        for (int i = start; i < frames; i++) {
            int blk = i / BLOCK;
            if (blk != lastBlk) {
                lastBlk = blk;
                // ゲームの式: notePan = layerPan*(1-weight) + channelPan*weight (weightの初期値は1)
                double wgt = mixw[n.ch][blk];
                double np = layerPan * (1 - wgt) + ((pan[n.ch][blk] + 1) / 2) * wgt;
                double pv = Math.max(-1, Math.min(1, np * 2 - 1));
                double ang = (pv + 1) * Math.PI / 4;
                float g = vol[n.ch][blk] * n.vel * master * (wave ? WAVE_AMP : 1f);
                gl = (float) (Math.cos(ang) * g);
                gr = (float) (Math.sin(ang) * g);
                double bm = Math.pow(2, bend[n.ch][blk] / 1200.0);
                step = drum ? tune * bm : (wave ? f * waveScale * bm : f * tune * bm);
                if (env != null && !drum) step = Math.min(step, 3.99992); // ゲームの上限
            }
            float eg = 1f;
            int k = i - start;
            if (vib != null && k % UPDATE == 0) vibMul = vib.update();
            if (env != null) {
                if (k % UPDATE == 0) {
                    if (i >= relAt) {
                        if (!relDone && !drum) { // 解放時点のチャンネルの解放レートを使う (エンジンは解放の瞬間に読む)
                            float rv = relc[n.ch][Math.min(blk, relc[n.ch].length - 1)];
                            if (rv >= 0) env.setRelease((int) rv);
                            else if (w != null && w.release >= 0) env.setRelease(w.release);
                            else if (wave) env.setRelease(32);
                        }
                        relDone = true;
                        env.release();
                    }
                    envPrev = k == 0 ? 0 : envNext;
                    double c = env.update();
                    envNext = c * 4.3498e-5;
                    envNext *= envNext;
                    if (env.done() && envNext == 0 && k > 0) break;
                }
                eg = (float) (envPrev + (envNext - envPrev) * (k % UPDATE + 1) / UPDATE);
            } else {
                if (k < ATTACK) eg = (k + 1f) / ATTACK;
                if (!drum && i >= relAt) {
                    int r = i - relAt;
                    if (r >= RELEASE) break;
                    eg *= 1f - (float) r / RELEASE;
                }
            }
            float s;
            int p0 = (int) pos;
            float fr = (float) (pos - p0);
            if (wave) {
                int nn = tab.length;
                s = tab[p0 % nn] * (1 - fr) + tab[(p0 + 1) % nn] * fr;
                pos += step * vibMul;
                if (pos >= nn) pos -= nn;
            } else {
                float[] d = w.data;
                if (p0 >= d.length) break;
                float a = d[p0], b = p0 + 1 < d.length ? d[p0 + 1] : a;
                s = a * (1 - fr) + b * fr;
                pos += step * vibMul;
                if (loopS >= 0 && pos >= loopE && loopE > loopS && loopsLeft != 0) {
                    pos = loopS + (pos - loopE) % (loopE - loopS);
                    if (loopsLeft > 0) loopsLeft--;
                }
            }
            s *= eg;
            left[i] += s * gl;
            right[i] += s * gr;
            float mm = s * (gl + gr) * 0.5f;
            lv[n.ch][(int) ((long) i * 60 / RATE)] += mm * mm;
        }
    }
}
