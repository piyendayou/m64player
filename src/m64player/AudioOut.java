package m64player;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
public final class AudioOut {
    public interface Listener {
        
        void ended(String error);
    }

    private static final int CHUNK = 2048;

    private final class Session {
        volatile boolean stop;
        volatile int pos;
        volatile long written;
        volatile boolean paused;
        volatile int loopLen;
        volatile SourceDataLine line;
        volatile int seekTo = -1;
    }

    private volatile boolean repeat;
    private volatile float volume = 1f;


    public void setVolume(float v) { volume = Math.max(0f, Math.min(1f, v)); }
    public float getVolume() { return volume; }
    private Session cur;

    public void setRepeat(boolean r) { repeat = r; }

    public synchronized boolean isPlaying() { return cur != null; }


    public synchronized int position() { return cur == null ? 0 : cur.pos; }


    public synchronized int audiblePosition() {
        if (cur == null) return 0;
        SourceDataLine l = cur.line;
        if (l == null) return 0;
        long lag = Math.max(0, cur.written - l.getLongFramePosition());
        long p = cur.pos - lag;
        if (p < 0) p = cur.loopLen > 0 ? p + cur.loopLen : 0;
        return (int) p;
    }

    public synchronized boolean isPaused() { return cur != null && cur.paused; }


    public synchronized void togglePause() { if (cur != null) cur.paused = !cur.paused; }

    public synchronized void stop() {
        if (cur != null) {
            cur.stop = true;
            SourceDataLine l = cur.line;
            if (l != null) l.flush();
        }
    }


    public synchronized void seek(int frame) {
        if (cur != null) { cur.seekTo = Math.max(0, frame); cur.pos = Math.max(0, frame); }
    }

    public synchronized void start(final Renderer.Result r, final Listener listener) { start(r, listener, 0); }

    public synchronized void start(final Renderer.Result r, final Listener listener, final int startFrame) {
        stop();
        final Session s = new Session();
        cur = s;
        Thread t = new Thread(new Runnable() {
            public void run() {
                String error = null;
                SourceDataLine ln = null;
                try {
                    AudioFormat fmt = new AudioFormat(Renderer.RATE, 16, 2, true, false);
                    ln = AudioSystem.getSourceDataLine(fmt);
                    ln.open(fmt, 16384);
                    s.line = ln;
                    ln.start();
                    byte[] buf = new byte[CHUNK * 4];
                    int p = Math.max(0, Math.min(startFrame, r.frames));
                    s.pos = p;
                    int tailIdx = -1; 
                    s.loopLen = Math.max(0, r.loopEnd - r.loopStart);
                    boolean wasPaused = false;
                    while (!s.stop) {
                        int sk = s.seekTo;
                        if (sk >= 0) {
                            s.seekTo = -1;
                            p = Math.min(sk, r.frames);
                            tailIdx = -1;
                            ln.flush();
                            s.written = ln.getLongFramePosition();
                            s.pos = p;
                        }
                        if (s.paused) {
                            if (!wasPaused) { ln.stop(); wasPaused = true; }
                            Thread.sleep(20);
                            continue;
                        }
                        if (wasPaused) { ln.start(); wasPaused = false; }
                        boolean rep = repeat;
                        int limit = rep ? r.loopEnd : r.frames;
                        if (p >= limit) {
                            if (rep && r.loopEnd > r.loopStart) { p = r.loopStart; s.loopLen = r.loopEnd - r.loopStart; tailIdx = 0; continue; }
                            break;
                        }
                        int n = Math.min(CHUNK, limit - p);
                        final short[] pc = r.pcm;      
                        for (int i = 0; i < n; i++) {
                            float vol = volume;
                            int li = pc[2 * (p + i)], ri = pc[2 * (p + i) + 1];
                            if (tailIdx >= 0 && r.loopEnd + tailIdx < r.frames) {
                                li += pc[2 * (r.loopEnd + tailIdx)];
                                ri += pc[2 * (r.loopEnd + tailIdx) + 1];
                                tailIdx++;
                            }
                            short l = (short) (Math.max(-32768, Math.min(32767, li)) * vol), rr = (short) (Math.max(-32768, Math.min(32767, ri)) * vol);
                            buf[4 * i] = (byte) l;
                            buf[4 * i + 1] = (byte) (l >> 8);
                            buf[4 * i + 2] = (byte) rr;
                            buf[4 * i + 3] = (byte) (rr >> 8);
                        }
                        ln.write(buf, 0, n * 4);
                        p += n;
                        s.pos = p;
                        s.written += n;
                    }
                    if (!s.stop) ln.drain();
                } catch (Exception e) {
                    error = "Cannot play audio: " + e.getMessage();
                } finally {
                    if (ln != null) { ln.stop(); ln.close(); }
                    synchronized (AudioOut.this) { if (cur == s) cur = null; }
                    if (listener != null) listener.ended(error);
                }
            }
        }, "m64-audio");
        t.setDaemon(true);
        t.start();
    }
}
