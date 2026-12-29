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

/** m64Player*/
public class M64Player extends JFrame {
    private static final long serialVersionUID = 1L;

    
    private static final int[] BANKS = { 0x0C, 0x19, 0x1B, 0x22, 0x24, 0x25 };

    private final File baseDir = findBaseDir();
    private final File soundRoot = new File(baseDir, "sound");
    private final AudioOut audio = new AudioOut();

    private int[] banks = BANKS;       
    private RomImage rom;               
    private int bank = BANKS[0];
    private File seqFile;
    private SeqSim.Song song;
    private byte[] seqBytes;            
    private Renderer.Result rendered; 

    private static final String CACHE_NAME = "n64_sound_data.bin";
    private final Visualizer viz;
    private boolean repeat;
    private JDialog bankDialog;
    private boolean busy;
    private final boolean[] mute = new boolean[16];      
    private SampleBank lastBank;                         
    private int pendingStart = -1;                       
    private final java.util.concurrent.ExecutorService muteWorker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "m64-mute"); t.setDaemon(true); return t; });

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
        recentMenu = new JMenu("Recent .m64");
        recentMenu.setMnemonic(KeyEvent.VK_E);
        loadRecent();
        rebuildRecentMenu();
        file.add(open);
        file.add(recentMenu);
        file.add(saveM64);
        JMenuItem reloadSkin = new JMenuItem("Reload skin (texture/default.bmp)");
        reloadSkin.addActionListener((ActionEvent e) -> {
            Skin sk = Skin.load(baseDir);
            reloadSkin(sk);
        });
        file.add(reloadSkin);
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
            public void seek(double sec) { seekTo(sec); }
            public void toggleMute(int ch) { M64Player.this.toggleMute(ch); }
            public boolean isMuted(int ch) { return ch >= 0 && ch < 16 && mute[ch]; }
            public void solo(int ch) { M64Player.this.solo(ch); }
            public void stepBank(int dir) {
                int i = Math.max(0, Math.min(banks.length - 1, indexOfBank(bank) + dir));
                selectBank(banks[i]);
            }
        });
        viz.setSkin(Skin.load(baseDir)); // texture/default.bmp next to the jar (none: drawn by the program)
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
        viz.setBank(bank, (rom != null ? "ROM " + rom.banks + " BANKS" : "WAV " + soundRoot.getName().toUpperCase())
                + "   BANK " + bankLabel(bank));
    }

    /*
     * Names of the SM64 (US) sound banks (NLST 0-37), from the SM64 sound bank list
     */
    private static final String[] BANK_NAMES = {
        "SFX", "SFX, Footsteps", "SFX, Water", "SFX, Sand?", "SFX", "SFX", "SFX", "SFX, misc",
        "\"Mario's\" NLST", "SFX", "SFX, Voices", "Snow", "Unused", "Koopa the Quick, Slide Levels",
        "Inside Castle Walls", "Shifting Sand Land/Lethal Lava Land", "Haunted House", "Title Screen",
        "Bowser Battle", "Jolly Roger Bay/Dire Dire Docks", "Piranha Plant's Sleeping Melody", "Hazy Maze Cave",
        "Star Select", "Wing Cap", "Metal Cap", "Bowser Course", "Fanfare", "Boss Fight", "Looping Stairs",
        "Final Bowser Battle", "Peach's Letter", "High Score", "Toad", "Ghost Merry-Go-Round",
        "Bob-Omb Battlefield", "Cutscene Ending", "File Select", "Credits"
    };

    /** "0C (Unused)": EXT12,luna12,etc.. */
    static String bankLabel(int b) {
        String h = String.format("%02X", b);
        return b >= 0 && b < BANK_NAMES.length ? h + " (" + BANK_NAMES[b] + ")" : h;
    }

    /** Changes the bank (from the Bank window or the mouse wheel on BANK). */
    private void selectBank(int nb) {
        if (nb == bank) return;
        stopPlayback();
        bank = nb;
        rendered = null; 
        viz.setRendered(null);
        refreshBank();
        if (bankCombo != null && bankCombo.getSelectedIndex() != indexOfBank(bank)) bankCombo.setSelectedIndex(indexOfBank(bank));
        updateStatus("Bank " + bankLabel(bank) + " selected (applies from the next play)");
    }
    private JComboBox<String> bankCombo;

    private static String fmt(double sec) {
        int s = (int) sec;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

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
        bankDialog = null; 
        bankCombo = null;
        refreshBank();
        viz.setRendered(null);
        updateStatus(r == null ? "Sound data closed (wav only)" : "Sound data: " + r.desc + " / " + r.banks + " banks");
    }

    private void reloadSkin(Skin sk) {
        viz.setSkin(sk);
        viz.setStatus(sk == null ? "NO SKIN" : sk.file != null ? "SKIN: " + sk.file.getPath() : "SKIN: built-in (texture/default.bmp not found)");
        viz.repaint();
    }

    // ---- recently played files (File > Recent .m64), kept in m64Player_recent.txt next to the jar ----
    private static final int RECENT_MAX = 10;
    private static final String RECENT_NAME = "m64Player_recent.txt";
    private final List<File> recent = new ArrayList<File>();
    private JMenu recentMenu;

    private void loadRecent() {
        recent.clear();
        File f = new File(baseDir, RECENT_NAME);
        if (!f.isFile()) return;
        try {
            for (String line : java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                line = line.trim();
                if (line.isEmpty()) continue;
                File r = new File(line);
                if (!recent.contains(r) && recent.size() < RECENT_MAX) recent.add(r);
            }
        } catch (Exception ignore) { }
    }

    private void saveRecent() {
        StringBuilder sb = new StringBuilder();
        for (File r : recent) sb.append(r.getAbsolutePath()).append('\n');
        try {
            java.nio.file.Files.write(new File(baseDir, RECENT_NAME).toPath(), sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignore) { } // e.g. a read-only folder: the history then lasts only until the player is closed
    }

    private void addRecent(File f) {
        File a = f.getAbsoluteFile();
        recent.remove(a);
        recent.add(0, a);
        while (recent.size() > RECENT_MAX) recent.remove(recent.size() - 1);
        saveRecent();
        rebuildRecentMenu();
    }

    private void rebuildRecentMenu() {
        recentMenu.removeAll();
        if (recent.isEmpty()) {
            JMenuItem none = new JMenuItem("(no files yet)");
            none.setEnabled(false);
            recentMenu.add(none);
            return;
        }
        for (int i = 0; i < recent.size(); i++) {
            final File r = recent.get(i);
            String num = i < 9 ? String.valueOf(i + 1) : "0";
            JMenuItem it = new JMenuItem(num + "  " + r.getName() + (r.isFile() ? "" : "  (not found)"));
            it.setMnemonic(num.charAt(0));
            File dir = r.getParentFile();
            it.setToolTipText(r.getAbsolutePath());
            if (dir != null) it.setText(it.getText() + "   - " + dir.getName());
            it.addActionListener((ActionEvent e) -> openRecent(r));
            recentMenu.add(it);
        }
        recentMenu.addSeparator();
        JMenuItem clear = new JMenuItem("Clear history");
        clear.addActionListener((ActionEvent e) -> { recent.clear(); saveRecent(); rebuildRecentMenu(); });
        recentMenu.add(clear);
    }

    private void openRecent(File r) {
        if (!r.isFile()) {
            JOptionPane.showMessageDialog(this, "The file was not found:\n" + r.getAbsolutePath(), "m64Player", JOptionPane.WARNING_MESSAGE);
            recent.remove(r);
            saveRecent();
            rebuildRecentMenu();
            return;
        }
        loadFile(r);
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
            java.util.Arrays.fill(mute, false);
            viz.setSong(song, f);
            addRecent(f);
            String w = song.warnings.isEmpty() ? "" : " / Unsupported commands: " + song.warnings;
            updateStatus("Loaded (" + song.notes.size() + " notes, " + fmt(song.length) + ")" + w);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Could not load the file.\n" + ex.getMessage(), "m64Player", JOptionPane.ERROR_MESSAGE);
        }
    }

    // ---- playing ----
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
                Renderer.Result r = Renderer.render(s, sb, mute.clone());
                lastBank = sb;
                missing.addAll(sb.missing);
                return r;
            }
            protected void done() {
                setBusy(false);
                try {
                    Renderer.Result r = get();
                    if (s != song || b != bank) return; 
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
        int from = Math.max(0, pendingStart);
        pendingStart = -1;
        audio.start(rendered, (final String error) -> SwingUtilities.invokeLater(() -> {
            if (error != null) updateStatus(error);
        }), from);
    }

    private void seekTo(double sec) {
        if (song == null) return;
        int f = (int) Math.max(0, Math.min(song.length, sec) * Renderer.RATE);
        if (audio.isPlaying()) { audio.seek(f); return; }
        pendingStart = f;
        play();
    }

    private void toggleMute(final int ch) {
        if (ch < 0 || ch >= 16) return;
        mute[ch] = !mute[ch];
        updateStatus(String.format("CH%02d %s", ch + 1, mute[ch] ? "muted" : "unmuted"));
        applyMutes();
    }

    private void solo(final int ch) {
        if (ch < 0 || ch >= 16) return;
        boolean already = !mute[ch];
        for (int c = 0; c < 16; c++) if (c != ch && !mute[c]) already = false;
        for (int c = 0; c < 16; c++) mute[c] = !already && c != ch;
        updateStatus(already ? "All channels unmuted" : String.format("Solo CH%02d (others muted)", ch + 1));
        applyMutes();
    }

    private void applyMutes() {
        final Renderer.Result r = rendered;
        final SeqSim.Song s = song;
        final SampleBank sb = lastBank;
        if (r == null || s == null || sb == null) return;
        final boolean[] target = mute.clone();
        muteWorker.execute(() -> {
            if (r != rendered) return;                       
            Renderer.setMutes(r, s, sb, target);
        });
    }

    private void stopPlayback() {
        audio.stop();
    }


    private void showBankDialog() {
        if (bankDialog == null) {
            bankDialog = new JDialog(this, "Bank", false);
            String[] names = new String[banks.length];
            for (int i = 0; i < banks.length; i++) names[i] = "0x" + bankLabel(banks[i]);
            final JComboBox<String> combo = new JComboBox<String>(names);
            bankCombo = combo;
            combo.setSelectedIndex(indexOfBank(bank));
            combo.addActionListener((ActionEvent e) -> selectBank(banks[combo.getSelectedIndex()]));
            combo.addMouseWheelListener(e -> { // the wheel moves the selection without opening the list
                int i = Math.max(0, Math.min(banks.length - 1, combo.getSelectedIndex() + (e.getWheelRotation() > 0 ? 1 : -1)));
                if (e.getWheelRotation() != 0) combo.setSelectedIndex(i);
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
