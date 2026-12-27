//! MCP server for the Dry Cabinet: lets Claude read the humidity and change the settings over the cabinet's own API.
//! Settings file: %LOCALAPPDATA%\DryCabinet\mcp.json  {"addresses": ["host:port", ...], "id": "...", "key": "...", "backup": "folder"}
//! Without Claude: `drycabinet-mcp backup` (for a scheduled task) and `drycabinet-mcp restore`.
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::io::{BufRead, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

type Res<T> = Result<T, String>;
const WIB: i64 = 7 * 3600;
const SLOT_MIN: f64 = 12.0;

fn conf_path() -> PathBuf {
    PathBuf::from(std::env::var("LOCALAPPDATA").unwrap_or_else(|_| ".".into())).join("DryCabinet").join("mcp.json")
}
fn conf() -> Res<Value> {
    let p = conf_path();
    let s = std::fs::read_to_string(&p).map_err(|e| format!("Cannot read {}: {e}", p.display()))?;
    serde_json::from_str(&s).map_err(|e| format!("{} is not valid: {e}", p.display()))
}

struct Reply { code: u16, body: Vec<u8> }

fn http(addr: &str, method: &str, path: &str, key: &str, form: &str) -> Res<Reply> {
    http_raw(addr, method, path, key, "Content-Type: application/x-www-form-urlencoded\r\n", form.as_bytes())
}

fn http_raw(addr: &str, method: &str, path: &str, key: &str, extra: &str, body: &[u8]) -> Res<Reply> {
    let to = addr.to_socket_addrs().map_err(|e| e.to_string())?.find(|a| a.is_ipv4()).ok_or("no address")?;
    let mut s = TcpStream::connect_timeout(&to, Duration::from_millis(2500)).map_err(|e| e.to_string())?;
    s.set_read_timeout(Some(Duration::from_secs(20))).ok();
    s.set_write_timeout(Some(Duration::from_secs(5))).ok();
    // HTTP/1.0: the cabinet then sends plain bytes until it closes, never chunks.
    let mut q = format!("{method} {path} HTTP/1.0\r\nHost: {addr}\r\nConnection: close\r\n");
    if !key.is_empty() { q += &format!("X-Key: {key}\r\n"); }
    if method == "POST" {
        q += &format!("{extra}Content-Length: {}\r\n", body.len());
    }
    q += "\r\n";
    s.write_all(q.as_bytes()).and_then(|_| s.write_all(body)).map_err(|e| e.to_string())?;
    let mut b = Vec::new();
    let end = s.read_to_end(&mut b);
    let cut = b.windows(4).position(|w| w == b"\r\n\r\n").ok_or_else(|| format!("no answer {:?}", end.err()))?;
    let head = String::from_utf8_lossy(&b[..cut]).into_owned();
    let code = head.split_whitespace().nth(1).and_then(|c| c.parse().ok()).ok_or("bad answer")?;
    let body = b[cut + 4..].to_vec();
    let want = head.lines().filter_map(|l| l.split_once(':')).find(|(k, _)| k.eq_ignore_ascii_case("content-length"))
        .and_then(|(_, v)| v.trim().parse::<usize>().ok());
    if want.map_or(false, |n| body.len() < n) { return Err("the answer was cut off".into()); }
    Ok(Reply { code, body })
}

/// The first address that answers as our cabinet. The key is only ever sent after this check.
fn find(c: &Value) -> Res<String> {
    let mut why = Vec::new();
    for a in c["addresses"].as_array().into_iter().flatten().filter_map(Value::as_str) {
        for _ in 0..2 {
            match http(a, "GET", "/api/hello", "", "") {
                Ok(r) if r.code == 200 => {
                    let j: Value = serde_json::from_slice(&r.body).unwrap_or_default();
                    if j["app"] == "drycabinet" && (c["id"].is_null() || j["id"] == c["id"]) { return Ok(a.into()); }
                    why.push(format!("{a}: another device"));
                    break;
                }
                Ok(r) => { why.push(format!("{a}: refused ({})", r.code)); break; }
                Err(e) => why.push(format!("{a}: {e}")),
            }
        }
    }
    Err(format!("The cabinet did not answer. Check its power and that ZeroTier is on. {}", why.join("; ")))
}

fn call(method: &str, path: &str, form: &str) -> Res<Vec<u8>> {
    let c = conf()?;
    let key = c["key"].as_str().unwrap_or("");
    if key.is_empty() { return Err("Not paired yet. Use cabinet_pair without a code, read the 6 digits on the cabinet screen, then call it again with the code.".into()); }
    let r = http(&find(&c)?, method, path, key, form)?;
    match r.code {
        200 => Ok(r.body),
        401 => Err("The cabinet no longer knows this computer. Pair again with cabinet_pair.".into()),
        n => Err(format!("The cabinet refused ({n}): {}", String::from_utf8_lossy(&r.body))),
    }
}
fn call_json(method: &str, path: &str, form: &str) -> Res<Value> {
    serde_json::from_slice(&call(method, path, form)?).map_err(|e| e.to_string())
}

fn pair(a: &Value) -> Res<Value> {
    let mut c = conf()?;
    let at = find(&c)?;
    let Some(code) = a["code"].as_str().map(|s| s.chars().filter(char::is_ascii_digit).collect::<String>()) else {
        let r = http(&at, "POST", "/api/pair/start", "", "x=1")?;
        return if r.code == 200 { Ok(json!("A 6 digit code is on the cabinet screen for 2 minutes. Call cabinet_pair again with it.")) }
        else { Err("Too many wrong codes. Wait 30 seconds.".into()) };
    };
    if code.len() != 6 { return Err("The code has 6 digits.".into()); }
    let r = http(&at, "POST", "/api/pair/finish", "", &format!("code={code}"))?;
    let j: Value = serde_json::from_slice(&r.body).unwrap_or_default();
    let Some(k) = j["key"].as_str() else { return Err(format!("Not paired: {}", j["error"].as_str().unwrap_or("unknown"))); };
    c["key"] = json!(k);
    std::fs::write(conf_path(), serde_json::to_string_pretty(&c).unwrap()).map_err(|e| e.to_string())?;
    Ok(json!("Paired."))
}

/// Local time text (WIB) without a date library.
fn when(t: i64) -> String {
    let l = t + WIB;
    let (d, s) = (l.div_euclid(86400), l.rem_euclid(86400));
    let z = d + 719468;
    let era = z.div_euclid(146097);
    let doe = z.rem_euclid(146097);
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = yoe + era * 400 + (m <= 2) as i64;
    format!("{y}-{m:02}-{:02} {:02}:{:02}", doy - (153 * mp + 2) / 5 + 1, s / 3600, s / 60 % 60)
}

fn now() -> i64 { SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64 }

// ---------- backup and restore ----------
/// Time -> humidity x10, temperature x10, share of drying in percent. The same numbers as in the cabinet.
type Recs = BTreeMap<i64, (i32, i32, i32)>;
const HEAD: &str = "\u{feff}Time;Humidity (%);Temperature (°C);Dehumidifying (%);Unix time";

/// Decimal comma, because Excel here expects it.
fn comma(v: i32) -> String { format!("{}{},{}", if v < 0 { "-" } else { "" }, v.abs() / 10, v.abs() % 10) }

fn read_csv(p: &Path) -> Res<Recs> {
    let bytes = std::fs::read(p).map_err(|e| format!("Cannot read {}: {e}", p.display()))?;
    let mut out = Recs::new();
    for (i, l) in String::from_utf8_lossy(&bytes).lines().enumerate().skip(1).filter(|(_, l)| !l.trim_matches([';', ' ']).is_empty()) {
        let v: Vec<f64> = l.split(';').skip(1).take(4).filter_map(|x| x.trim().replace(',', ".").parse().ok()).collect();
        // Never guess and never overwrite a file that is not understood.
        let [rh, t, run, at] = v[..] else { return Err(format!("{} line {} is damaged. Nothing was changed.", p.display(), i + 1)); };
        out.insert(at as i64, ((rh * 10.0).round() as i32, (t * 10.0).round() as i32, run as i32));
    }
    Ok(out)
}

fn folder() -> Res<PathBuf> {
    let c = conf()?;
    Ok(PathBuf::from(c["backup"].as_str().filter(|f| !f.is_empty()).ok_or("No backup folder. Add \"backup\": \"<folder>\" to mcp.json.")?))
}
/// Files in the backup folder that start and end like this, oldest first.
fn files(dir: &Path, start: &str, end: &str) -> Res<Vec<PathBuf>> {
    let mut v: Vec<PathBuf> = std::fs::read_dir(dir).map_err(|e| format!("Cannot open {}: {e}", dir.display()))?.flatten().map(|e| e.path())
        .filter(|p| p.file_name().and_then(|n| n.to_str()).map_or(false, |n| n.starts_with(start) && n.ends_with(end))).collect();
    v.sort();
    Ok(v)
}
fn save(p: &Path, text: &str) -> Res<()> {
    let t = p.with_extension("new");
    std::fs::write(&t, text).and_then(|_| std::fs::rename(&t, p)).map_err(|e| format!("Cannot write {}: {e}", p.display()))
}

const HOURS: &str = "Hour Meter.json";
/// Seconds of drying and of the fan in the backup, 0 when there is none yet.
fn hour_meter(dir: &Path) -> Res<(u64, u64)> {
    let p = dir.join(HOURS);
    if !p.exists() { return Ok((0, 0)); }
    let v: Value = std::fs::read(&p).map_err(|e| e.to_string()).and_then(|b| serde_json::from_slice(&b).map_err(|e| e.to_string())).map_err(|e| format!("Cannot read {}: {e}", p.display()))?;
    Ok((v["dryRun"].as_u64().unwrap_or(0), v["fanRun"].as_u64().unwrap_or(0)))
}

/// Adds what is new to one CSV file per year. Old rows are never removed. Settings get a new file when they changed.
fn backup() -> Res<Value> {
    let dir = folder()?;
    std::fs::create_dir_all(&dir).map_err(|e| format!("Cannot open {}: {e}", dir.display()))?;
    let b = call("GET", &format!("/api/history?from={}", now() - 30 * 86400), "")?;
    let mut years: BTreeMap<String, Recs> = BTreeMap::new();
    for r in b.chunks_exact(12) {
        let t = u32::from_le_bytes([r[0], r[1], r[2], r[3]]) as i64;
        years.entry(when(t)[..4].into()).or_default()
            .insert(t, (i16::from_le_bytes([r[4], r[5]]) as i32, i16::from_le_bytes([r[6], r[7]]) as i32, r[8] as i32));
    }
    let (mut added, mut total) = (0, 0);
    for (y, new) in years {
        let p = dir.join(format!("History {y}.csv"));
        let mut all = if p.exists() { read_csv(&p)? } else { Recs::new() };
        let had = all.len();
        for (t, r) in new { all.entry(t).or_insert(r); }
        total += all.len();
        if all.len() == had { continue; }
        added += all.len() - had;
        let mut s = String::from(HEAD);
        for (t, r) in &all { s += &format!("\r\n{};{};{};{};{t}", when(*t), comma(r.0), comma(r.1), r.2); }
        save(&p, &(s + "\r\n"))?;
    }
    let all = call_json("GET", "/api/settings", "")?;
    let set: Map<String, Value> = FIELDS.iter().filter(|f| f.0 != "dark" && !all[f.0].is_null()).map(|f| (f.0.into(), all[f.0].clone())).collect();
    let last = files(&dir, "Settings ", ".json")?.pop().and_then(|p| std::fs::read(p).ok()).and_then(|b| serde_json::from_slice::<Value>(&b).ok());
    let changed = last != Some(json!(set));
    if changed { save(&dir.join(format!("Settings {}.json", when(now()).replace(':', "."))), &serde_json::to_string_pretty(&set).unwrap())?; }
    let s = call_json("GET", "/api/state", "")?;
    if let (Some(d), Some(f)) = (s["dryRun"].as_u64(), s["fanRun"].as_u64()) {
        // Another ESP32 starts at zero. Its low numbers must not replace the real ones before they are restored.
        let (had_d, had_f) = hour_meter(&dir)?;
        save(&dir.join(HOURS), &format!("{}\n", json!({"dryRun": d.max(had_d), "fanRun": f.max(had_f)})))?;
    }
    Ok(json!({"folder": dir, "records_added": added, "records_in_these_years": total, "settings_saved": changed}))
}

/// Puts the last 31 days and the settings back. The cabinet keeps every record it already has.
fn restore(a: &Value) -> Res<Value> {
    let dir = folder()?;
    let set = match a["settings_file"].as_str() { Some(f) => Some(dir.join(f)), None => files(&dir, "Settings ", ".json")?.pop() };
    let set: Option<Value> = set.map(|p| std::fs::read(&p).map_err(|e| e.to_string()).and_then(|b| serde_json::from_slice(&b).map_err(|e| e.to_string()))
        .map_err(|e| format!("Cannot read {}: {e}", p.display()))).transpose()?;
    let mut days: BTreeMap<i64, String> = BTreeMap::new();
    for p in files(&dir, "History ", ".csv")? {
        for (t, r) in read_csv(&p)? {
            if t <= now() && t / 86400 + 30 >= now() / 86400 { *days.entry(t / 86400).or_default() += &format!("{t},{},{},{};", r.0, r.1, r.2); }
        }
    }
    let mut added = 0;
    for (d, recs) in &days { added += call_json("POST", "/api/history", &format!("day={d}&recs={recs}"))?["added"].as_i64().unwrap_or(0); }
    let changed = match &set { Some(s) => change(s)?["changed"].clone(), None => json!("no settings in the backup") };
    let (d, f) = hour_meter(&dir)?;
    let hours = if d + f == 0 { json!("no hour meter in the backup") } else { let s = call_json("POST", "/api/hours", &format!("dry={d}&fan={f}"))?; json!({"dryRun": s["dryRun"], "fanRun": s["fanRun"]}) };
    Ok(json!({"days": days.len(), "records_restored": added, "settings_changed": changed, "hour_meter": hours}))
}

fn history(a: &Value) -> Res<Value> {
    let hours = a["hours"].as_f64().unwrap_or(24.0).clamp(1.0, 744.0);
    let b = call("GET", &format!("/api/history?from={}", now() - (hours * 3600.0) as i64), "")?;
    let mut v: Vec<(i64, f64, f64, f64)> = b.chunks_exact(12).map(|r| (
        u32::from_le_bytes([r[0], r[1], r[2], r[3]]) as i64,
        i16::from_le_bytes([r[4], r[5]]) as f64 / 10.0,
        i16::from_le_bytes([r[6], r[7]]) as f64 / 10.0,
        r[8] as f64,
    )).collect();
    v.sort_by_key(|r| r.0);
    if v.is_empty() { return Ok(json!("No records in this period.")); }
    let stat = |f: fn(&(i64, f64, f64, f64)) -> f64| {
        let x: Vec<f64> = v.iter().map(f).collect();
        json!({"lowest": x.iter().cloned().fold(f64::MAX, f64::min), "highest": x.iter().cloned().fold(f64::MIN, f64::max),
               "average": r1(x.iter().sum::<f64>() / x.len() as f64)})
    };
    // A rest is an unbroken stretch in which drying was off for part of a record or more.
    let (mut rests, mut gaps, mut off, mut start) = (Vec::new(), Vec::new(), 0.0, 0);
    for (i, r) in v.iter().enumerate() {
        if i > 0 && r.0 - v[i - 1].0 > 1500 {
            gaps.push(json!({"from": when(v[i - 1].0), "to": when(r.0)}));
            off = 0.0;                                       // cut short by the power, so not a complete rest
        }
        if r.3 < 100.0 {
            if off == 0.0 { start = r.0; }
            off += SLOT_MIN * (100.0 - r.3) / 100.0;
        } else {
            if off > 1.0 && start != v[0].0 { rests.push((start, off)); }
            off = 0.0;
        }
    }
    let mut o = json!({
        "from": when(v[0].0), "to": when(v[v.len() - 1].0), "records": v.len(), "note": "each record is a 12 minute average, times are WIB",
        "humidity_percent": stat(|r| r.1), "temperature_c": stat(|r| r.2),
        "drying_share_percent": r1(v.iter().map(|r| r.3).sum::<f64>() / v.len() as f64),
        "completed_rests": rests.len(),
        "rest_minutes_average": if rests.is_empty() { Value::Null } else { json!(r1(rests.iter().map(|r| r.1).sum::<f64>() / rests.len() as f64)) },
        "rests": rests.iter().map(|r| json!({"start": when(r.0), "minutes": r1(r.1)})).collect::<Vec<_>>(),
        "no_data": gaps,
    });
    if a["points"].as_bool() == Some(true) {
        o["points"] = json!(v.iter().map(|r| format!("{} {}% {}C dry{}%", when(r.0), r.1, r.2, r.3)).collect::<Vec<_>>());
    }
    Ok(o)
}
fn r1(v: f64) -> f64 { (v * 10.0).round() / 10.0 }

const FIELDS: [(&str, &str, &str); 14] = [
    ("stop", "number", "stop drying at this humidity, 35 to 57"),
    ("start", "number", "start drying again at this humidity, at least stop + 3, up to 60"),
    ("autoLight", "boolean", "turn the light on when humidity jumps (door opened)"),
    ("lightRh", "number", "humidity that turns the light on, up to 80"),
    ("lightMin", "integer", "light off after this many minutes, 0 to 120, 0 = never"),
    ("alertLow", "number", "too dry below"),
    ("alertHigh", "number", "too humid above"),
    ("bright", "integer", "cabinet screen brightness, 10 to 100"),
    ("autoDim", "boolean", "dim the cabinet screen after 10 minutes"),
    ("pages", "integer", "2 = show clock on the cabinet screen, 0 = hide"),
    ("dark", "boolean", "true = cabinet screen off"),
    ("night", "boolean", "quiet hours on"),
    ("nightFrom", "integer", "quiet hours start, 0 to 23"),
    ("nightTo", "integer", "quiet hours end, 0 to 23"),
];

fn change(a: &Value) -> Res<Value> {
    let a = a.as_object().filter(|m| !m.is_empty()).ok_or("Give at least one setting to change.")?;
    let old = call_json("GET", "/api/settings", "")?;
    let mut send = Map::new();
    for (k, v) in a {
        let f = FIELDS.iter().find(|f| f.0 == k).ok_or_else(|| format!("Unknown setting: {k}"))?;
        let good = if f.1 == "boolean" { v.is_boolean() } else { v.is_number() };
        if !good { return Err(format!("{k} must be a {}", f.1)); }
        send.insert(k.clone(), v.clone());
    }
    // The cabinet takes the quiet hours as one set.
    if ["night", "nightFrom", "nightTo"].iter().any(|k| send.contains_key(*k)) {
        for k in ["night", "nightFrom", "nightTo"] { if !send.contains_key(k) { send.insert(k.into(), old[k].clone()); } }
    }
    let form = send.iter().map(|(k, v)| format!("{k}={}", match v { Value::Bool(b) => (*b as u8).to_string(), v => v.to_string() }))
        .collect::<Vec<_>>().join("&");
    let new = call_json("POST", "/api/settings", &form)?;
    let diff: Map<String, Value> = new.as_object().into_iter().flatten().filter(|(k, v)| old[k.as_str()] != **v)
        .map(|(k, v)| (k.clone(), json!({"before": old[k.as_str()], "after": v}))).collect();
    Ok(json!({"changed": diff, "settings": new}))
}


fn relay(a: &Value) -> Res<Value> {
    let k = a["relay"].as_i64().filter(|k| [0, 1, 3, 4].contains(k)).ok_or("relay must be 0, 1, 3 or 4")?;
    if k != 0 && !a["on"].is_boolean() { return Err("on must be true or false".into()); }
    call_json("POST", "/api/test", &format!("k={k}&on={}", (a["on"] == true) as u8))
}

fn update(a: &Value) -> Res<Value> {
    const MARK: &[u8] = b"DRYCABINET-FW1|";
    let bin = std::fs::read(a["file"].as_str().ok_or("file is missing")?).map_err(|e| format!("Cannot read the file: {e}"))?;
    let at = bin.windows(MARK.len()).position(|w| w == MARK);
    let Some(at) = at.filter(|_| bin[0] == 0xE9 && (100_000..=0x140000).contains(&bin.len())) else { return Err("This file is not Dry Cabinet firmware.".into()); };
    let tag = String::from_utf8_lossy(&bin[at + MARK.len()..bin.len().min(at + MARK.len() + 40)]).into_owned();
    let mut parts = tag.split('|');
    let (code, name) = (parts.next().and_then(|c| c.parse::<i64>().ok()).ok_or("No version in the file.")?, parts.next().unwrap_or("").to_string());
    let old = call_json("GET", "/api/state", "")?;
    let c = conf()?;
    let head = format!("Content-Type: application/octet-stream\r\nX-Name: {name}\r\nX-Size: {}\r\nX-MD5: {:x}\r\n", bin.len(), md5::compute(&bin));
    let r = http_raw(&find(&c)?, "POST", "/api/update", c["key"].as_str().unwrap_or(""), &head, &bin)?;
    if r.code != 200 { return Err(format!("The cabinet refused the file: {}", String::from_utf8_lossy(&r.body))); }
    // The cabinet keeps a new version only after it has run for 30 seconds and joined the WiFi.
    let end = std::time::Instant::now() + Duration::from_secs(120);
    std::thread::sleep(Duration::from_secs(6));
    while std::time::Instant::now() < end {
        std::thread::sleep(Duration::from_secs(3));
        let Ok(s) = call_json("GET", "/api/state", "") else { continue };
        if s["up"].as_i64().unwrap_or(0) < 40 { continue; }
        return if s["fw"] == code { Ok(json!({"installed": name, "before": old["fwName"], "state": s})) }
        else { Err(format!("Version {name} did not start properly. The cabinet returned to {}.", s["fwName"])) };
    }
    Err("The file was accepted, but the cabinet has not come back within 2 minutes. If the new version cannot join the WiFi, the old one returns within 5 minutes. Read cabinet_status again then.".into())
}
fn tools() -> Value {
    let props: Map<String, Value> = FIELDS.iter().map(|f| (f.0.into(), json!({"type": f.1, "description": f.2}))).collect();
    let none = json!({"type": "object", "properties": {}});
    let read = json!({"readOnlyHint": true});
    json!([
        {"name": "cabinet_status", "description": "Dry cabinet now: humidity, temperature, drying, fan, light, alerts, firmware, uptime, hour meter (dryRun and fanRun = total running time in seconds).", "inputSchema": none, "annotations": read},
        {"name": "cabinet_history", "description": "Humidity and temperature history of the dry cabinet: lowest, average, highest, how often and how long drying rested, power gaps.",
         "inputSchema": {"type": "object", "properties": {"hours": {"type": "number", "description": "how far back, default 24, at most 744"}, "points": {"type": "boolean", "description": "also list every 12 minute record"}}}, "annotations": read},
        {"name": "cabinet_settings", "description": "Read the dry cabinet settings.", "inputSchema": none, "annotations": read},
        {"name": "cabinet_change_settings", "description": "Change dry cabinet settings. Give only the ones to change. The cabinet corrects values outside its limits, so check the result.",
         "inputSchema": {"type": "object", "properties": props, "additionalProperties": false}},
        {"name": "cabinet_light", "description": "Turn the dry cabinet light on or off.", "inputSchema": {"type": "object", "properties": {"on": {"type": "boolean"}}, "required": ["on"]}},
        {"name": "cabinet_test_relay", "description": "Force one relay of the dry cabinet for a check. Everything returns to automatic after 2 minutes, or at once with relay 0. Relay 1 = fan, 3 = light, 4 = drying (on STOPS the drying).",
         "inputSchema": {"type": "object", "properties": {"relay": {"type": "integer", "enum": [0, 1, 3, 4]}, "on": {"type": "boolean"}}, "required": ["relay"]}},
        {"name": "cabinet_update_firmware", "description": "Install a dry cabinet firmware .bin file from this computer. Takes about a minute and restarts the cabinet. Only when the user asked for it.",
         "inputSchema": {"type": "object", "properties": {"file": {"type": "string", "description": "full path of the .bin file"}}, "required": ["file"]}, "annotations": {"destructiveHint": true}},
        {"name": "cabinet_change_wifi", "description": "Makes the cabinet forget its WiFi and show the DryCabinet-Setup hotspot. It is then unreachable until someone standing at the cabinet enters a new WiFi. Ask the user to confirm that they are at the cabinet first.",
         "inputSchema": {"type": "object", "properties": {"user_is_at_cabinet": {"type": "boolean", "description": "true only after the user confirmed it"}}, "required": ["user_is_at_cabinet"]}, "annotations": {"destructiveHint": true}},
        {"name": "cabinet_backup", "description": "Copy the history and the settings of the cabinet to the backup folder. Also runs by itself several times a day.", "inputSchema": none},
        {"name": "cabinet_restore", "description": "Put the history of the last 31 days and the settings from the backup folder back into the cabinet, for example after its ESP32 was replaced. Records in the cabinet are kept, its settings are replaced. Only when the user asked for it.",
         "inputSchema": {"type": "object", "properties": {"settings_file": {"type": "string", "description": "name of an older Settings file, default the newest"}}}},
        {"name": "cabinet_pair", "description": "Pair this computer with the dry cabinet. Without a code: shows one on the cabinet screen. With the code: finishes.",
         "inputSchema": {"type": "object", "properties": {"code": {"type": "string", "description": "6 digits from the cabinet screen"}}}},
    ])
}

fn run(name: &str, a: &Value) -> Res<Value> {
    match name {
        "cabinet_status" => call_json("GET", "/api/state", ""),
        "cabinet_history" => history(a),
        "cabinet_settings" => call_json("GET", "/api/settings", ""),
        "cabinet_change_settings" => change(a),
        "cabinet_light" => call_json("POST", "/api/light", if a["on"].as_bool().ok_or("on must be true or false")? { "on=1" } else { "on=0" }),
        "cabinet_test_relay" => relay(a),
        "cabinet_update_firmware" => update(a),
        "cabinet_change_wifi" => if a["user_is_at_cabinet"] == true { call_json("POST", "/api/wifi/forget", "x=1") }
            else { Err("Nothing changed. Ask the user first: the cabinet can only be reconnected by someone standing next to it.".into()) },
        "cabinet_backup" => backup(),
        "cabinet_restore" => restore(a),
        "cabinet_pair" => pair(a),
        _ => Err(format!("Unknown tool: {name}")),
    }
}

/// Started by hand or by the task scheduler instead of by Claude.
fn by_hand(what: &str) -> bool {
    let r = match what {
        "backup" => backup(),
        "restore" => {
            println!("This puts the history and the settings from the backup back into the dry cabinet.\nType yes and press Enter to start:");
            let mut s = String::new();
            std::io::stdin().read_line(&mut s).ok();
            if s.trim().eq_ignore_ascii_case("yes") { restore(&json!({})) } else { Err("Nothing was changed.".into()) }
        }
        _ => Err("Use: drycabinet-mcp backup | restore".into()),
    };
    let text = match &r { Ok(v) => v.to_string(), Err(e) => format!("FAILED: {e}") };
    println!("{text}");
    if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(conf_path().with_file_name("backup.log")) {
        writeln!(f, "{} {what} {text}", when(now())).ok();
    }
    if what == "restore" { println!("Press Enter to close."); std::io::stdin().read_line(&mut String::new()).ok(); }
    r.is_ok()
}

fn main() {
    if let Some(what) = std::env::args().nth(1) { std::process::exit(!by_hand(&what) as i32); }
    let mut out = std::io::stdout().lock();
    for line in std::io::stdin().lock().lines().map_while(Result::ok) {
        let Ok(m) = serde_json::from_str::<Value>(&line) else { continue };
        let Some(id) = m.get("id").filter(|i| !i.is_null()) else { continue };       // notifications need no answer
        let p = &m["params"];
        let r = match m["method"].as_str().unwrap_or("") {
            "initialize" => Ok(json!({"protocolVersion": p["protocolVersion"].as_str().unwrap_or("2025-06-18"), "capabilities": {"tools": {}},
                "serverInfo": {"name": "drycabinet", "version": env!("CARGO_PKG_VERSION")}})),
            "ping" => Ok(json!({})),
            "tools/list" => Ok(json!({"tools": tools()})),
            "tools/call" => {
                let (text, bad) = match run(p["name"].as_str().unwrap_or(""), &p["arguments"]) {
                    Ok(Value::String(s)) => (s, false),
                    Ok(v) => (v.to_string(), false),
                    Err(e) => (e, true),
                };
                Ok(json!({"content": [{"type": "text", "text": text}], "isError": bad}))
            }
            _ => Err(json!({"code": -32601, "message": "Method not found"})),
        };
        let a = match r { Ok(v) => json!({"jsonrpc": "2.0", "id": id, "result": v}), Err(e) => json!({"jsonrpc": "2.0", "id": id, "error": e}) };
        if writeln!(out, "{a}").and_then(|_| out.flush()).is_err() { break; }
    }
}
