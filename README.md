# m64Player

This software was developed as a tool to support general music modification.

For instructions on how to use seq64 and other related information, please refer to the following documentation:

https://docs.google.com/document/d/19g7B-RCEde8AP1UEJV00R5rfstBqD5H0pZn_0jpxe7A/edit?tab=t.0#heading=h.d5iencvdilbt

**Features:**
- Playback of `.m64` and `.mus` files (created using seq64 or armips).
- Music emulation compatible with decompiled `seq_macro` sequences.
  (https://gitlab.com/scuttlebugraiser/soundplay/-/blob/master/seq_macros.asm)
- A prebuilt JAR file is included in the `m64player` directory.

## How to Use

**1. Load Sound Data**

Under "Open Sound Data", select a BIN file from the `n64sounddatabin` directory.

Note: EXT12 is exclusively for the Luna Extended Bank 12.

**2. Open an M64 or MUS File**

Open an `.m64` or `.mus` file.
<img width="1281" height="394" alt="スクリーンショット 2026-12-29 202352" src="https://github.com/user-attachments/assets/92642e85-6dce-411c-ad0c-85c656fff88f" />　<br>
Click **BANK** to select your preferred sound bank.

You can click anywhere on the progress bar to jump to a specific point in the playback.

**3. Channel Controls**

Double-click a channel to toggle mute on or off.

Right-click a channel to mute all other channels while keeping the selected channel active.

### Information
