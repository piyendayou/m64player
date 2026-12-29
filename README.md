# m64Player
This tool was made to help with general SM64 music hacking. For how to use SEQ64 and related tools, see:
https://docs.google.com/document/d/19g7B-RCEde8AP1UEJV00R5rfstBqD5H0pZn_0jpxe7A/edit?tab=t.0#heading=h.d5iencvdilbt <br>
**Features**: <br>
         Plays .m64 and .mus files (made with SEQ64 / armips)<br> 
         Music emulation based on the decomp's seq_macros<br> (https://gitlab.com/scuttlebugraiser/soundplay/-/blob/master/seq_macros.asm)
         

## How to Use
1. Click file to  **Open Sound data** and select a .bin file from the n64sounddatabin folder.<br>
EXT12 is only for Luna Extended Bank 12.<br>
<img width="1281" height="394" alt="Screenshot 2026-12-29 202352" src="https://github.com/user-attachments/assets/92642e85-6dce-411c-ad0c-85c656fff88f" /><br>
2. Open an .m64 or .mus file. Click **BANK** to choose any bank.<br>

Example,when you listen "slider",then you select BANK 0D.<br>
<img width="1279" height="769" alt="スクリーンショット 2026-12-29 215558" src="https://github.com/user-attachments/assets/553f59e7-b883-404f-a177-293395f805e6" />

Click the progress bar to jump to any point in the song.<br>

3. Double-click a channel to mute or unmute it. Right-click a channel to mute every other channel (solo).<br>

### Information
**POLY** stands for **polyphony** (the number of notes sounding at once). In vanilla SM64 it is recommended to keep it at 16 or less; 24 or more notes at once in particular can cause problems.

**CHANNEL INFORMATION**<br>
This section has three pages: **LEVEL**, **CHANNEL** and **EFFECT**.<br>
<img width="589" height="101" alt="Screenshot 2026-12-29 212653" src="https://github.com/user-attachments/assets/dd539572-8b20-47d0-978b-4869a4ff6e9a" /><br>
The **EFFECT** page corresponds to the following commands when you use armips:<br>
<img width="576" height="303" alt="Screenshot 2026-12-29 212725" src="https://github.com/user-attachments/assets/604aa739-321c-4703-a42e-6128b5d81fb2" />
