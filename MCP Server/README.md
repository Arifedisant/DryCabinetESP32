# Dry Cabinet MCP server

Lets Claude read the dry cabinet and change it, over the same API as the apps.

| Tool | Use |
|---|---|
| `cabinet_status` | Humidity, temperature, drying, fan, light |
| `cabinet_history` | Lowest, average and highest, drying rests, power gaps |
| `cabinet_settings`, `cabinet_change_settings` | Read and change the settings |
| `cabinet_light` | Light on or off |
| `cabinet_test_relay` | Force one relay, automatic again after 2 minutes |
| `cabinet_update_firmware` | Install a firmware `.bin` file |
| `cabinet_change_wifi` | Forget the WiFi and start the setup hotspot |
| `cabinet_backup`, `cabinet_restore` | Copy history and settings to a folder, and put them back |
| `cabinet_pair` | Pair this computer |

## Installation (Windows)

1. Run `cargo build --release` and copy `target/release/drycabinet-mcp.exe` to `%LOCALAPPDATA%\DryCabinet`.
2. Create `%LOCALAPPDATA%\DryCabinet\mcp.json`. The addresses are tried in order:
   ```json
   { "addresses": ["drycabinet.local:80"], "key": "" }
   ```
3. Run `claude mcp add -s user drycabinet -- "<full path>\drycabinet-mcp.exe"`.
4. In a new session, ask Claude to pair with the cabinet, then give it the 6 digits from the cabinet screen.

## Backup

Add `"backup": "<folder>"` to `mcp.json`. `drycabinet-mcp backup` then adds the new records to `History <year>.csv` in that folder and saves the settings whenever they changed. The hour meter goes to `Hour Meter.json`. Run it from the Task Scheduler at least once a month, because the cabinet itself keeps 31 days. The WiFi password and pairing keys are not included.

The CSV files use `;` and a decimal comma. Do not remove the `Unix time` column, the restore needs it.

`drycabinet-mcp restore` puts the last 31 days, the newest settings and the hour meter back. After replacing the ESP32, first connect it to the WiFi, remove `id` from `mcp.json` and pair again.
