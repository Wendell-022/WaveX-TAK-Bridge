# WaveX UV-32 Bluetooth protocol, as this app uses it

From the WaveX Link page and the WaveX source (`docs/BLUETOOTH.md`, `src/main.c` in [uv32-wavex/wavex-uv32](https://github.com/uv32-wavex/wavex-uv32)), firmware 9.0. Check again after each WaveX release.

## Transport
- BLE serial module (HM-10 style). Advertised name `walkie-talkie` on the radios seen so far.
- Service `FFE0`, characteristic `FFE1` (read, write, write-without-response, notify): one characteristic for both directions. `FF31` (write) and `FFE2` (read) are not used.
- ASCII lines ending in `\n`, written 20 bytes at a time. The radio's lines end in CR LF.
- Handshake: send `?` every 350–400 ms until the radio answers `#UV32 fw 9.0 Bluetooth`; until then it is still matching its serial speed (9600 baud on the units seen so far).
- While linked, the radio pushes an `S;…` status line about twice a second; send `S` only if it goes quiet.

## Commands (phone → radio)
| Send | Does | Reply |
|---|---|---|
| `?` | hello / version | `#UV32 fw <ver>` |
| `S` | status | `S;…` line |
| `T<text>` | transmit a text, up to 50 printable ASCII characters | `OK` or `ERR`; then `K` (delivered) or `X` (not confirmed) |
| `F<hz>` | tune the VFO, e.g. `F146520000` | `OK` / `ERR` |
| `G<n>` | go to channel index n (from 0) | `OK` / `ERR` |
| `C<start>` | channel list, 5 a page | `c;idx;num;hz;name;flags` lines, then `c;more;<next>` or `c;end` |
| `K<code>` | press a key: back 0, OK 1, 3=4, 6=5, 9=6, #=7, 2=8, 5=9, 8=10, 0=11, 1=12, 4=13, 7=14, *=15, up 16, down 17, P2 18, P1 19 | status |
| `N<name>` | rename the Bluetooth module | `OK` |
| `U<len>,<crc32>` | start a firmware update (below) | `OK` / `ERR` |

## Radio → phone
- `S;hz;name;bars;open;tx;battery%;lat,lon;mode;chan;level;sql;scan;dual;screen`: lat,lon are integers ÷ 1e5 (empty with no fix); mode `C` channel, `V` VFO, `F` FM broadcast; `level` on the radio's scale (S9 = 134 = −73 dBm, 12 per S unit, 2 per dB).
- `R<text>`: a text heard on the current frequency. **The sender isn't included**, so this app puts the callsign in the text itself.
- `K` / `X`: the last text was delivered / not confirmed.

## Text formats on the air
- WaveX "where I am" position: exactly 22 characters, `@+DDD.DDDDD,+DDD.DDDDD` (e.g. `@+010.12345,-020.12345`).
- This app: `CALL@+DDD.DDDDD,+DDD.DDDDD` for positions and `CALL: text` for messages.

## Firmware update
1. `U<length>,<CRC32 of the whole image, 8 hex digits>` → `OK`.
2. The radio asks for pages: `N` + 3 hex digits.
3. Each page: `A5 5A`, page number (2 bytes LE), 1024 bytes of image padded with `FF`, CRC32 of those 1024 bytes (4 bytes LE). Pace about 24 ms per 20-byte write (the module passes ~960 bytes/s to the radio).
4. After the last page: `D` = done, the radio restarts; `E` = image check failed, it starts again from page 0.
5. The radio's loader is never erased, so an interrupted update can be finished with the same file, or with the cable flasher.

The app's frames were checked byte-for-byte against the Link page's own code on WaveX 6.8, 8.5e and 9.0.
