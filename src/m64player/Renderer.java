package m64player;

import java.util.List;

/** Sample data */
public final class Renderer {
    private Renderer() {}

    public static final int RATE = SampleBank.RATE;
    private static final int BLOCK = 128;
    private static final int ATTACK = RATE / 300;  // 3ms
    private static final int RELEASE = RATE / 25;  // 40ms
    private static final float AMP = 0.25f;
    private static final float WAVE_AMP = 1.0f;    
    /** ADSR (effects.c adsr_update) */
    private static final int UPDATE = 132; // 528/frame / 4
    // Reverb (gAudioSessionPresets[0]:  0x0C00, gain 0x2FFF)

    static int reverbWindow = 0x0C00;
    static int reverbGain = 0x2FFF;
    private static final class Env {
        private static final int LOOP = 1, FADE = 2, HANG = 3, RELEASE = 4, DISABLED = 5, DECAY = 6, SUSTAIN = 7;
        private final int[] e;
        private double fadeOut;
        private int state = LOOP, idx = 0, delay = 0;
        private double cur = 0, vel = 0;
        private boolean relReq;
        private int susArg;
        private double susLevel;

        Env(int[] env, int release) {
            e = env;
            fadeOut = (release > 0 ? release * 24 : 0x8000 / 4);
        }

        /** (seq_channel_layer_note_decay)sustain = chan_setsustain  */
        void release(int sustain) { relReq = true; susArg = sustain; }
        void setRelease(int release) { fadeOut = (release > 0 ? release * 24 : 0x8000 / 4); }
        boolean done() { return state == DISABLED; }

        double update() {
            if (relReq && state != DISABLED) {
                relReq = false;
                if (susArg != 0) { // : sustain = current * (arg << 8) / 0x10000
                    state = DECAY;
                    susLevel = (int) cur * (susArg << 8) / 0x10000;
                } else state = RELEASE;
            }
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
            } else if (state == RELEASE || state == DECAY) {
                cur -= fadeOut;
                if (state == DECAY && susLevel != 0) {
                    // sustain/16  (effects.c adsr_update)
                    if (cur < susLevel) { cur = susLevel; delay = (int) susLevel / 16; state = SUSTAIN; }
                } else if (cur < 100) { cur = 0; state = DISABLED; }
            } else if (state == SUSTAIN) {
                delay = (short) (delay - 1); // s16 (looping)
                if (delay == 0) state = RELEASE;
            }
            return cur;
        }
    }

    /** Envelope (data.c gDefaultEnvelope) */
    private static final int[] DEFAULT_ENV = { 4, 32000, 1000, 32000, -1, 0 };

    /** Vibrato (effects.c get_vibrato_freq_scale) */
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
        public volatile short[] pcm;  
        public int frames;            
        public int loopStart, loopEnd;
        public float[][] level;       // chan_vol
        public float scale = 1f;      
        float[] rawL, rawR;         
        float[] fullL, fullR;         
        boolean[] mute = new boolean[16]; // rawL/rawR 
    }

    public static Result render(SeqSim.Song song, SampleBank bank, boolean[] mute) {
        Result r = render(song, bank);
        if (mute != null) setMutes(r, song, bank, mute);
        return r;
    }

    public static void applyMute(Result r, SeqSim.Song song, SampleBank bank, int ch, boolean mute) {
        boolean[] m = r.mute.clone();
        m[ch] = mute;
        setMutes(r, song, bank, m);
    }


    public static void setMutes(Result r, SeqSim.Song song, SampleBank bank, boolean[] target) {
        boolean[] t = new boolean[16];
        for (int c = 0; c < 16 && c < target.length; c++) t[c] = target[c];
        int[] cnt = new int[16];
        for (SeqSim.Note n : song.notes) if (n.ch >= 0 && n.ch < 16) cnt[n.ch]++;
        int costDelta = 0, costFromFull = 0, costFromZero = 0;
        boolean[] changed = new boolean[16], muted = new boolean[16], kept = new boolean[16];
        for (int c = 0; c < 16; c++) {
            changed[c] = t[c] != r.mute[c];
            muted[c] = t[c];
            kept[c] = !t[c];
            if (changed[c]) costDelta += cnt[c];
            if (t[c]) costFromFull += cnt[c]; else costFromZero += cnt[c];
        }
        if (costDelta == 0) { r.mute = t; return; }
        int frames = r.rawL.length;
        float[] L = r.rawL, R = r.rawR;
        if (costDelta <= costFromFull && costDelta <= costFromZero) {
            float[][] st = mixNotes(song, bank, frames, changed, null, t, r.mute);
            for (int i = 0; i < frames; i++) { L[i] += st[0][i]; R[i] += st[1][i]; }
        } else if (costFromFull <= costFromZero) {
            float[][] st = mixNotes(song, bank, frames, muted, null);
            for (int i = 0; i < frames; i++) { L[i] = r.fullL[i] - st[0][i]; R[i] = r.fullR[i] - st[1][i]; }
        } else {
            float[][] st = mixNotes(song, bank, frames, kept, null);
            System.arraycopy(st[0], 0, L, 0, frames);
            System.arraycopy(st[1], 0, R, 0, frames);
        }
        short[] pcm = new short[frames * 2];
        float k = r.scale * 32767;
        for (int i = 0; i < frames; i++) {
            pcm[2 * i] = (short) Math.max(-32768, Math.min(32767, Math.round(L[i] * k)));
            pcm[2 * i + 1] = (short) Math.max(-32768, Math.min(32767, Math.round(R[i] * k)));
        }
        r.mute = t;
        r.pcm = pcm;
    }


    private static float[][] mixNotes(SeqSim.Song song, SampleBank bank, int frames, boolean[] chans, float[][] lv, boolean[] now, boolean[] before) {
        float[][] out = new float[][] { new float[frames], new float[frames] };
        for (int c = 0; c < 16; c++) {
            if (!chans[c]) continue;
            boolean[] one = new boolean[16];
            one[c] = true;
            float[][] st = mixNotes(song, bank, frames, one, null);
            float sg = now[c] ? -1f : 1f;
            for (int i = 0; i < frames; i++) { out[0][i] += sg * st[0][i]; out[1][i] += sg * st[1][i]; }
        }
        return out;
    }

    /** Stereo pan mix */
    static float[][] mixNotes(SeqSim.Song song, SampleBank bank, int frames, boolean[] chans, float[][] lv) {
        int nb = frames / BLOCK + 2;
        float[][] vol = new float[16][nb], pan = new float[16][nb], bend = new float[16][nb], mixw = new float[16][nb], relc = new float[16][nb];
        float[][] susc = new float[16][nb], revc = new float[16][nb];
        double[][] cur = new double[SeqSim.Ctl.KINDS][16];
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
                susc[c][b] = (float) cur[SeqSim.Ctl.SUS][c];
                revc[c][b] = (float) cur[SeqSim.Ctl.REV][c];
            }
        }

        float[] left = new float[frames], right = new float[frames];
        float[] wetL = new float[frames], wetR = new float[frames];
        boolean anyWet = false;
        if (lv == null) lv = new float[16][(int) ((long) frames * 60 / RATE) + 2];
        float master = (float) song.master * AMP;
        for (SeqSim.Note n : song.notes) {
            if (chans != null && (n.ch < 0 || n.ch >= 16 || !chans[n.ch])) continue;
            int start = (int) (n.t * RATE);
            if (start >= frames) continue;
            boolean wave = n.inst >= 0x80 && n.inst < 0x80 + WaveTables.TABLES.length;
            boolean drum = n.inst == 0x7f;
            SampleBank.Wave w = null;
            if (drum) w = bank.drum(n.p);
            else if (!wave) {
                if (n.inst > 0x7f) { bank.missing.add(String.format("Instrument 0x%02X (unsupported number)", n.inst)); continue; }
                w = bank.inst(n.inst).pick(n.p);
            }
            if (!wave && (w == null || w.data.length == 0)) continue;
            anyWet |= mix(left, right, wetL, wetR, frames, n, start, wave, drum, w, vol, pan, bend, mixw, relc, susc, revc, master, lv);
        }
        if (anyWet) applyReverb(left, right, wetL, wetR, frames);
        return new float[][] { left, right };
    }

    /** Reverb */
    private static void applyReverb(float[] left, float[] right, float[] wetL, float[] wetR, int frames) {
        int W = Math.max(1, reverbWindow);
        float g = reverbGain / 32768f;
        float[] rl = new float[W], rr = new float[W];
        for (int i = 0; i < frames; i++) {
            int k = i % W;
            float dl = rl[k], dr = rr[k];          
            left[i] += dl; right[i] += dr;
            rl[k] = dl * g + wetL[i];
            rr[k] = dr * g + wetR[i];
        }
    }

    public static Result render(SeqSim.Song song, SampleBank bank) {
        int frames = (int) ((song.length + 1.0) * RATE);
        float[][] lv = new float[16][(int) ((long) frames * 60 / RATE) + 2];
        float[][] lr = mixNotes(song, bank, frames, null, lv);
        float[] left = lr[0], right = lr[1];

        float peak = 0;
        for (int i = 0; i < frames; i++) peak = Math.max(peak, Math.max(Math.abs(left[i]), Math.abs(right[i])));
        float scale = peak > 0 ? 0.9f / peak : 1f;
        Result r = new Result();
        r.frames = frames;
        r.scale = scale;
        r.fullL = left; r.fullR = right;
        r.rawL = left.clone(); r.rawR = right.clone();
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

    private static boolean mix(float[] left, float[] right, float[] wetL, float[] wetR, int frames, SeqSim.Note n, int start, boolean wave, boolean drum,
            SampleBank.Wave w, float[][] vol, float[][] pan, float[][] bend, float[][] mixw, float[][] relc, float[][] susc, float[][] revc,
            float master, float[][] lv) {
        boolean sent = false;
        int relAt = start + (int) (n.dur * RATE);
        double f = Math.pow(2, (n.p - 39) / 12.0) * (n.p >= 117 ? 0.5 : 1.0); 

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
        int[] envArr;
        int relRate;
        if (drum) { envArr = w.env; relRate = w.release; }
        else {
            envArr = n.env != null ? n.env : (w != null ? w.env : null);
            relRate = n.rel >= 0 ? n.rel : (w != null ? w.release : -1);
            if (wave) { 
                if (envArr == null) envArr = DEFAULT_ENV;
                if (relRate < 0) relRate = 32;
            }
        }
        Env env = envArr != null ? new Env(envArr, relRate) : null;
        double envPrev = 0, envNext = 0;
        boolean relDone = false;
        // Panmix of percussion
        float layerPan = (drum && w.pan >= 0) ? w.pan / 128f : (!drum && n.layerPan >= 0 ? n.layerPan : 0.5f);
        Vib vib = n.vib != null ? new Vib(n.vib) : null;
        double vibMul = 1;

        double pos = 0, step = 1;
        int lastBlk = -1;
        float gl = 0, gr = 0, rv = 0;
        for (int i = start; i < frames; i++) {
            int blk = i / BLOCK;
            if (blk != lastBlk) {
                lastBlk = blk;
                // notePan = layerPan*(1-weight) + channelPan*weight 
                double wgt = mixw[n.ch][blk];
                double np = layerPan * (1 - wgt) + ((pan[n.ch][blk] + 1) / 2) * wgt;
                double pv = Math.max(-1, Math.min(1, np * 2 - 1));
                double ang = (pv + 1) * Math.PI / 4;
                float g = vol[n.ch][blk] * n.vel * master * (wave ? WAVE_AMP : 1f);
                gl = (float) (Math.cos(ang) * g);
                gr = (float) (Math.sin(ang) * g);
                rv = revc[n.ch][Math.min(blk, revc[n.ch].length - 1)] / 128f; // aSetVolume(A_AUX, reverbVol << 8)
                double bm = Math.pow(2, bend[n.ch][blk] / 1200.0);
                step = drum ? tune * bm : (wave ? f * waveScale * bm : f * tune * bm);
                if (env != null && !drum) step = Math.min(step, 3.99992); 
            }
            float eg = 1f;
            int k = i - start;
            if (vib != null && k % UPDATE == 0) vibMul = vib.update();
            if (env != null) {
                if (k % UPDATE == 0) {
                    if (i >= relAt) {
                        if (!relDone) {
                            if (!drum) { 
                                float rr = relc[n.ch][Math.min(blk, relc[n.ch].length - 1)];
                                if (rr >= 0) env.setRelease((int) rr);
                                else if (w != null && w.release >= 0) env.setRelease(w.release);
                                else if (wave) env.setRelease(32);
                            }
                            // chan_setsustain 
                            env.release((int) susc[n.ch][Math.min(blk, susc[n.ch].length - 1)]);
                        }
                        relDone = true;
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
            if (rv > 0) { wetL[i] += s * gl * rv; wetR[i] += s * gr * rv; sent = true; }
            float mm = s * (gl + gr) * 0.5f;
            lv[n.ch][(int) ((long) i * 60 / RATE)] += mm * mm;
        }
        return sent;
    }
}
