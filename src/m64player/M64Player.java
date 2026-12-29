package m64player;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;

/** m64Player: .m64 / .mus を sound/xx/ のwavで試聴するアプリ。 */
public class M64Player extends JFrame {
    private static final long serialVersionUID = 1L;

    /** 選べる楽器セット (バンク)。 */
    private static final int[] BANKS = { 0x0C, 0x19, 0x1B, 0x22, 0x24, 0x25 };

    private final File baseDir = findBaseDir();
    private final File soundRoot = new File(baseDir, "sound");
    private final AudioOut audio = new AudioOut();

    private int[] banks = BANKS;       // 選べるバンク (ROM読み込み後は全バンク)
    private RomImage rom;               // 読み込んだ音源データ。無ければ wav だけで鳴らす
    private int bank = BANKS[0];
    private File seqFile;
    private SeqSim.Song song;
    private byte[] seqBytes;            // 読み込んだ曲のm64バイト列 (.musの場合は変換した結果)
    private Renderer.Result rendered; // 現在のバンクで作った音声。曲やバンクが変わると null

    private static final String CACHE_NAME = "n64_sound_data.bin";
    private final Visualizer viz;
    private boolean repeat;
    private JDialog bankDialog;
    private boolean busy;

    public M64Player() {
        super("m64Player");
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        JMenuBar bar = new JMenuBar();
        JMenu file = new JMenu("File(F)");
        file.setMnemonic(KeyEvent.VK_F);
        JMenuItem open = new JMenuItem("Open...(O)");
        open.setMnemonic(KeyEvent.VK_O);
        open.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, java.awt.event.InputEvent.CTRL_DOWN_MASK));
        open.addActionListener((ActionEvent e) -> chooseFile());
        JMenuItem saveM64 = new JMenuItem("Save sequence as .m64... (converts a loaded .mus)");
        saveM64.addActionListener((ActionEvent e) -> saveM64());
        JMenuItem exit = new JMenuItem("Exit(X)");
        exit.setMnemonic(KeyEvent.VK_X);
        exit.addActionListener((ActionEvent e) -> dispose());
        JMenuItem openRom = new JMenuItem("Open sound data (ROM/bin)...(R)");
        openRom.setMnemonic(KeyEvent.VK_R);
        openRom.addActionListener((ActionEvent e) -> chooseRom());
        JMenuItem saveRom = new JMenuItem("Save extracted sound data (no ROM needed afterwards)");
        saveRom.addActionListener((ActionEvent e) -> saveRom(true));
        JMenuItem closeRom = new JMenuItem("Close sound data (wav only)");
        closeRom.addActionListener((ActionEvent e) -> setRom(null));
        file.add(open);
        file.add(saveM64);
        file.addSeparator();
        file.add(openRom);
        file.add(saveRom);
        file.add(closeRom);
        file.addSeparator();
        file.add(exit);
        bar.add(file);
        setJMenuBar(bar);
        // window / taskbar icon: m64Player.ico in the same folder as the jar (optional)
        File ico = new File(baseDir, "m64Player.ico");
        if (ico.isFile()) {
            try {
                java.util.List<java.awt.image.BufferedImage> icons = IcoReader.read(ico);
                if (!icons.isEmpty()) setIconImages(icons);
            } catch (Exception ignore) { }
        }

        viz = new Visualizer(audio, new Visualizer.Host() {
            public void play() { if (audio.isPlaying() && audio.isPaused()) audio.togglePause(); else M64Player.this.play(); }
            public void stop() { stopPlayback(); }
            public void pause() { if (audio.isPlaying()) audio.togglePause(); }
            public void toggleRepeat() { repeat = !repeat; audio.setRepeat(repeat); viz.setRepeat(repeat); }
            public void showBank() { showBankDialog(); }
        });
        setContentPane(viz);
        viz.setScale(1);
        pack();
        setResizable(false);
        setLocationRelativeTo(null);
        File cache = new File(baseDir, CACHE_NAME);
        if (cache.isFile()) {
            try { setRom(RomImage.load(new File[] { cache })); }
            catch (Exception ex) { updateStatus("Could not read " + CACHE_NAME + ": " + ex.getMessage()); }
        }
        refreshBank();
        if (rom == null) updateStatus("Choose File > Open to load a .m64 / .mus");
    }

    private void refreshBank() {
        viz.setBank(bank, rom != null ? "ROM " + rom.banks + " BANKS" : "WAV " + soundRoot.getName().toUpperCase());
    }

    private static String fmt(double sec) {
        int s = (int) sec;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    /** jarのあるフォルダ。Eclipseから実行したときはプロジェクトのフォルダ。 */
    private static File findBaseDir() {
        try {
            File f = new File(M64Player.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (f.isFile()) return f.getParentFile();
        } catch (Exception ignore) { }
        return new File(System.getProperty("user.dir"));
    }

    private void updateStatus(String s) { viz.setStatus(s); }

    private void setBusy(boolean b) {
        busy = b;
        viz.setBusy(b);
    }

    // ---- ファイル ----
    /** OS標準のファイルダイアログ (アドレスバーにフォルダを直接入力できる)。 */
    private File[] openDialog(String title, File dir, final String[] exts, boolean multi) {
        java.awt.FileDialog fd = new java.awt.FileDialog(this, title, java.awt.FileDialog.LOAD);
        if (dir != null && dir.isDirectory()) fd.setDirectory(dir.getPath());
        StringBuilder pat = new StringBuilder();
        for (String e : exts) pat.append(pat.length() > 0 ? ";" : "").append("*.").append(e);
        fd.setFile(pat.toString()); // Windowsではこの指定が絞り込みになる
        fd.setFilenameFilter(new java.io.FilenameFilter() {
            public boolean accept(File d, String name) {
                String n = name.toLowerCase();
                for (String e : exts) if (n.endsWith("." + e)) return true;
                return new File(d, name).isDirectory();
            }
        });
        fd.setMultipleMode(multi);
        fd.setVisible(true);
        File[] r = fd.getFiles();
        return (r == null || r.length == 0) ? null : r;
    }

    private void saveM64() {
        if (seqBytes == null || seqFile == null) { updateStatus("Load a .mus / .m64 first"); return; }
        String n = seqFile.getName();
        int dot = n.lastIndexOf('.');
        java.awt.FileDialog fd = new java.awt.FileDialog(this, "Save as .m64", java.awt.FileDialog.SAVE);
        fd.setDirectory(seqFile.getParent());
        fd.setFile((dot > 0 ? n.substring(0, dot) : n) + ".m64");
        fd.setVisible(true);
        if (fd.getFile() == null) return;
        File out = new File(fd.getDirectory(), fd.getFile());
        try {
            java.nio.file.Files.write(out.toPath(), seqBytes);
            updateStatus("Saved " + out.getPath() + " (" + seqBytes.length + " bytes)");
        } catch (Exception ex) {
            updateStatus("Could not save: " + ex.getMessage());
        }
    }

    private void chooseFile() {
        File[] r = openDialog("Open sequence (.m64 / .mus)", seqFile != null ? seqFile.getParentFile() : baseDir, new String[] { "m64", "mus" }, false);
        if (r != null) loadFile(r[0]);
    }

    private void chooseRom() {
        File[] r = openDialog("Select ROM (.z64/.v64/.n64) or CTL/TBL bin files (multiple allowed)", baseDir,
                new String[] { "z64", "v64", "n64", "bin", "ctl", "tbl" }, true);
        if (r == null) return;
        try {
            setRom(RomImage.load(r));
            if (rom.fromRom() && !new File(baseDir, CACHE_NAME).exists()) saveRom(false); // first time: keep the extracted data so the ROM is not needed again
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Could not load the sound data.\n" + ex.getMessage(), "m64Player", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveRom(boolean verbose) {
        if (rom == null) { updateStatus("No sound data is loaded"); return; }
        File f = new File(baseDir, CACHE_NAME);
        try {
            rom.save(f);
            updateStatus("Saved " + f.getPath() + " (" + (f.length() / 1024) + " KB). It is loaded automatically at startup; the ROM is no longer needed.");
        } catch (Exception ex) {
            updateStatus("Could not save " + f.getPath() + ": " + ex.getMessage());
        }
    }

    private void setRom(RomImage r) {
        stopPlayback();
        rom = r;
        rendered = null;
        if (r == null) {
            banks = BANKS;
        } else {
            banks = new int[r.banks];
            for (int i = 0; i < banks.length; i++) banks[i] = i;
        }
        boolean has = false;
        for (int b : banks) if (b == bank) has = true;
        if (!has) bank = banks[0];
        bankDialog = null; // 選択肢を作り直す
        refreshBank();
        viz.setRendered(null);
        updateStatus(r == null ? "Sound data closed (wav only)" : "Sound data: " + r.desc + " / " + r.banks + " banks");
    }

    private void loadFile(File f) {
        try {
            byte[] data = SeqLoader.load(f);
            SeqSim.Song s = SeqSim.run(data);
            seqBytes = data;
            if (s.notes.isEmpty()) throw new IllegalStateException("No notes found");
            stopPlayback();
            seqFile = f;
            song = s;
            rendered = null;
            viz.setSong(song, f);
            String w = song.warnings.isEmpty() ? "" : " / Unsupported commands: " + song.warnings;
            updateStatus("Loaded (" + song.notes.size() + " notes, " + fmt(song.length) + ")" + w);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Could not load the file.\n" + ex.getMessage(), "m64Player", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ---- 再生 ----
    private void play() {
        if (song == null) {
            updateStatus("Choose File > Open to load a .m64 / .mus");
            return;
        }
        if (audio.isPlaying() || busy) return;
        if (rendered != null) { startAudio(); return; }
        setBusy(true);
        updateStatus("Rendering with bank 0x" + String.format("%02X", bank) + "...");
        final SeqSim.Song s = song;
        final int b = bank;
        final RomImage image = rom;
        final List<String> missing = new ArrayList<String>();
        new SwingWorker<Renderer.Result, Void>() {
            protected Renderer.Result doInBackground() {
                SampleBank sb = new SampleBank(soundRoot, b, image);
                Renderer.Result r = Renderer.render(s, sb);
                missing.addAll(sb.missing);
                return r;
            }
            protected void done() {
                setBusy(false);
                try {
                    Renderer.Result r = get();
                    if (s != song || b != bank) return; // 作っている間に曲やバンクが変わった
                    rendered = r;
                    viz.setRendered(r);
                    startAudio();
                    String m = missing.isEmpty() ? "" : " / Missing samples: " + missing;
                    updateStatus("Bank 0x" + String.format("%02X", b) + m);
                } catch (Exception ex) {
                    updateStatus("Rendering failed: " + ex);
                }
            }
        }.execute();
    }

    private void startAudio() {
        audio.setRepeat(repeat);
        audio.start(rendered, (final String error) -> SwingUtilities.invokeLater(() -> {
            if (error != null) updateStatus(error);
        }));
    }

    private void stopPlayback() {
        audio.stop();
    }

    // ---- 楽器セット (B) ----
    private void showBankDialog() {
        if (bankDialog == null) {
            bankDialog = new JDialog(this, "Bank", false);
            String[] names = new String[banks.length];
            for (int i = 0; i < banks.length; i++) names[i] = String.format("0x%02X", banks[i]);
            final JComboBox<String> combo = new JComboBox<String>(names);
            combo.setSelectedIndex(indexOfBank(bank));
            combo.addActionListener((ActionEvent e) -> {
                int nb = banks[combo.getSelectedIndex()];
                if (nb == bank) return;
                stopPlayback();
                bank = nb;
                rendered = null; // 次の再生で作り直す
                viz.setRendered(null);
                refreshBank();
                updateStatus("Bank 0x" + String.format("%02X", bank) + " selected (applies from the next play)");
            });
            JPanel p = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 10));
            p.add(new JLabel("Bank:"));
            p.add(combo);
            bankDialog.add(p);
            bankDialog.pack();
            bankDialog.setResizable(false);
            bankDialog.setLocationRelativeTo(this);
        }
        bankDialog.setVisible(true);
        bankDialog.toFront();
    }

    private int indexOfBank(int b) {
        for (int i = 0; i < banks.length; i++) if (banks[i] == b) return i;
        return 0;
    }

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignore) { }
        SwingUtilities.invokeLater(() -> new M64Player().setVisible(true));
    }
}
