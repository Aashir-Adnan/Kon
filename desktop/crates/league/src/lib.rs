//! Read-only League of Legends watcher. Talks to the local League Client API (LCU, 127.0.0.1,
//! credentials from the client's own `lockfile`) and READS the gameflow phase and ready-check state.
//! The only writes it can do are accept/decline of a PENDING ready check (`League::answer`) and starting the
//! queue from the lobby (`League::find`), and in champion select (`League::champ_write`: hover/ban/pick, lock in, ARAM bench
//! swap and reroll, teammate trades) each only when the phone user taps the button; never automatic, never retried.
//! Riot calls the LCU "not officially supported for use with third party applications": see
//! .claude/knowledge/riot.md.
use std::{path::PathBuf, time::Duration};
use serde_json::{json, Value};
use tokio::sync::{mpsc, watch};

mod champ;
mod lcu;
mod portrait;
pub mod mock;
pub use champ::{Champ, Trade, TradeOp, Turn, Write};
pub use lcu::{Lockfile, Phase, Ready};

/// What the phone is told. `running:false` = League client not open: a normal state, not an error.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Snapshot {
    pub running: bool,
    pub phase: Phase,
    pub ready: Option<Ready>,
    /// Champion select (phase ChampSelect only).
    pub champ: Option<Champ>,
    /// id -> name of every champion, once the client has told us.
    pub names: Vec<(i64, String)>,
}

/// At most this many portraits (or misses) are remembered and fetched per PC run: a bound on client requests and memory.
const MAX_PORTRAITS: usize = 400;

pub struct League(watch::Sender<Snapshot>, std::sync::Mutex<Option<Lockfile>>, std::sync::Mutex<std::collections::HashMap<i64, Option<portrait::Portrait>>>);

impl League {
    /// Start watching. `dirs` = candidate League install folders (see `candidate_dirs`).
    pub fn start(dirs: Vec<PathBuf>) -> std::sync::Arc<Self> {
        let me = std::sync::Arc::new(Self(watch::channel(Snapshot::default()).0, Default::default(), Default::default()));
        let bg = me.clone();
        tokio::spawn(async move { bg.run(dirs).await });
        me
    }
    pub fn snapshot(&self) -> Snapshot {
        self.0.borrow().clone()
    }
    pub fn watch(&self) -> watch::Receiver<Snapshot> {
        self.0.subscribe()
    }
    /// Accept (true) or decline (false) the ready check. Only called for a phone tap, and only while
    /// the ready check is pending: phase ReadyCheck, state InProgress, not yet answered. There is no
    /// automatic path to this function.
    pub async fn answer(&self, accept: bool) -> Result<(), &'static str> {
        let s = self.snapshot();
        let pending = s.running && s.phase == Phase::ReadyCheck && s.ready.as_ref().is_some_and(|r| r.state == "InProgress" && r.response == "None");
        if !pending {
            return Err("not-pending");
        }
        let lf = self.1.lock().unwrap().clone().ok_or("not-running")?;
        match lcu::answer_ready_check(&lf, accept).await {
            Ok(true) => Ok(()),
            _ => Err("failed"),
        }
    }
    /// Start the queue (the lobby's "Find match"). Only called for a phone tap, and only in the Lobby phase; one POST, no retry.
    /// Err = (code, the client's reason in a few words): `refused` when the client says no (not the party leader, no queue picked, ...).
    pub async fn find(&self) -> Result<(), (&'static str, Option<String>)> {
        let s = self.snapshot();
        if !s.running || s.phase != Phase::Lobby {
            tracing::info!("league: match.find not sent: running={} phase={}", s.running, s.phase.as_str());
            return Err(("not-in-lobby", None));
        }
        let Some(lf) = self.1.lock().unwrap().clone() else { return Err(("not-running", None)) };
        match lcu::start_queue(&lf).await {
            Ok(Ok(())) => { tracing::info!("league: match.find sent, the client accepted"); Ok(()) }
            Ok(Err(why)) => { tracing::info!("league: match.find refused by the client: {why}"); Err(("refused", Some(why.chars().take(80).collect()))) }
            Err(e) => { tracing::info!("league: match.find failed: {e}"); Err(("failed", None)) }
        }
    }
    /// A champion-select write for a phone tap (hover/ban/pick, lock in, ARAM swap or reroll, trades). Checked against the live
    /// session by `champ::plan` first; one call, no retry. Err = (code, the client's reason).
    pub async fn champ_write(&self, w: Write) -> Result<(), (&'static str, Option<String>)> {
        let s = self.snapshot();
        let Some(c) = s.champ.as_ref().filter(|_| s.running && s.phase == Phase::ChampSelect) else {
            tracing::info!("league: champ write not sent: running={} phase={}", s.running, s.phase.as_str());
            return Err(("not-in-champ-select", None));
        };
        let (method, path, body) = champ::plan(c, &w).inspect_err(|code| tracing::info!("league: champ write {w:?} refused here: {code}")).map_err(|code| (code, None))?;
        let Some(lf) = self.1.lock().unwrap().clone() else { return Err(("not-running", None)) };
        match lcu::write(&lf, method, &path, body.as_deref()).await {
            Ok(Ok(())) => Ok(()),
            Ok(Err(why)) => Err(("refused", Some(why.chars().take(80).collect()))),
            Err(e) => { tracing::info!("league: champ write failed: {e}"); Err(("failed", None)) }
        }
    }

    /// The shrunk portrait of a champion, from the client's own icon (cached; None when the client has none).
    pub async fn portrait(&self, id: i64) -> Option<portrait::Portrait> {
        if let Some(p) = self.2.lock().unwrap().get(&id) { return p.clone() }
        // bounds: real champion ids are small, and the cache (hits and misses) never holds more than MAX_PORTRAITS entries
        if id > 10_000 || self.2.lock().unwrap().len() >= MAX_PORTRAITS { return None }
        let lf = self.1.lock().unwrap().clone()?;
        let p = lcu::fetch(&lf, &format!("/lol-game-data/assets/v1/champion-icons/{id}.png")).await.ok().flatten().and_then(|b| portrait::shrink(&b));
        self.2.lock().unwrap().insert(id, p.clone());
        p
    }

    fn set(&self, s: Snapshot) {
        self.0.send_if_modified(|c| if *c != s { *c = s; true } else { false });
    }

    async fn run(&self, dirs: Vec<PathBuf>) {
        let (mut found, mut last_scan, mut said) = (None::<PathBuf>, None::<std::time::Instant>, String::new());
        let mut say = |m: String| if m != said { tracing::info!("league: {m}"); said = m; };
        loop {
            // Folder of the running client first (a non-default install), then the usual places.
            let list: Vec<PathBuf> = found.iter().cloned().chain(dirs.iter().cloned()).collect();
            let mut hit = list.iter().find_map(|d| Lockfile::read(&d.join("lockfile")).map(|l| (d.clone(), l)));
            if hit.is_none() && last_scan.is_none_or(|t| t.elapsed() > Duration::from_secs(15)) {
                last_scan = Some(std::time::Instant::now());
                found = running_client_dir().await;
                hit = found.iter().find_map(|d| Lockfile::read(&d.join("lockfile")).map(|l| (d.clone(), l)));
            }
            match hit {
                Some((dir, lf)) => {
                    say(format!("lockfile found in {} (port {})", dir.display(), lf.port));
                    *self.1.lock().unwrap() = Some(lf.clone());
                    // Ends when the client closes or errors; then we fall back to "not running" and retry.
                    if let Err(e) = lcu::watch(&lf, |s| self.set(s)).await {
                        say(format!("could not follow the client in {}: {e}", dir.display()));
                    }
                }
                None => say(format!("no lockfile: League is not running, or not installed in {}", list.iter().map(|d| d.display().to_string()).collect::<Vec<_>>().join(", "))),
            }
            *self.1.lock().unwrap() = None;
            self.set(Snapshot::default());
            tokio::time::sleep(Duration::from_secs(3)).await;
        }
    }
}

/// `--install-directory=...` from a League client command line (quoted or not).
#[cfg_attr(not(windows), allow(dead_code))]
fn install_dir(cmdline: &str) -> Option<PathBuf> {
    const FLAG: &str = "--install-directory=";
    let i = cmdline.find(FLAG)?;
    let rest = &cmdline[i + FLAG.len()..];
    let end = if i > 0 && cmdline.as_bytes()[i - 1] == b'"' { rest.find('"')? } else { rest.find(" --").unwrap_or(rest.len()) };
    let d = rest[..end].trim();
    (!d.is_empty()).then(|| PathBuf::from(d))
}

/// Install folder of a running League client, read from its own command line (read-only). Windows only.
/// shortcut: one PowerShell call per scan (rate-limited by the caller); a native process API if it ever shows up in profiles.
#[cfg(windows)]
async fn running_client_dir() -> Option<PathBuf> {
    use std::os::windows::process::CommandExt;
    tokio::task::spawn_blocking(|| {
        let out = std::process::Command::new("powershell")
            .args(["-NoProfile", "-NonInteractive", "-Command",
                "Get-CimInstance Win32_Process -Filter \"Name='LeagueClientUx.exe' OR Name='LeagueClient.exe'\" | ForEach-Object { $_.CommandLine }"])
            .creation_flags(0x0800_0000 /* CREATE_NO_WINDOW */).output().ok()?;
        String::from_utf8_lossy(&out.stdout).lines().find_map(install_dir)
    }).await.ok().flatten()
}
#[cfg(not(windows))]
async fn running_client_dir() -> Option<PathBuf> { None }

fn state_msg(s: &Snapshot) -> Value {
    let ready = s.ready.as_ref().map(|r| json!({"state":r.state,"timer":r.timer,"response":r.response}));
    json!({"type":"state","running":s.running,"phase":s.phase.as_str(),"ready":ready,"champ":s.champ.as_ref().map(champ::wire)})
}

enum Cmd { Accept, Decline, Find, Champ(Write), Portraits(Vec<i64>) }

/// Phone payload `{"type":"command","command":"match.<...>"}`; anything else is ignored. Returns the command name and what it asks.
fn parse_cmd(v: &Value) -> Option<(&'static str, Cmd)> {
    if v["type"] != "command" { return None }
    let n = v["command"].as_str()?;
    let id = |k: &str| v[k].as_i64().filter(|i| *i > 0);
    Some(match n {
        "match.accept" => ("match.accept", Cmd::Accept),
        "match.decline" => ("match.decline", Cmd::Decline),
        "match.find" => ("match.find", Cmd::Find),
        "match.champ.hover" => ("match.champ.hover", Cmd::Champ(Write::Hover(id("champion")?))),
        "match.champ.lock" => ("match.champ.lock", Cmd::Champ(Write::Lock)),
        "match.champ.swap" => ("match.champ.swap", Cmd::Champ(Write::Swap(id("champion")?))),
        "match.champ.reroll" => ("match.champ.reroll", Cmd::Champ(Write::Reroll)),
        "match.trade" => ("match.trade", Cmd::Champ(Write::Trade(id("id")?, match v["op"].as_str()? { "request" => TradeOp::Request, "accept" => TradeOp::Accept, "decline" => TradeOp::Decline, "cancel" => TradeOp::Cancel, _ => return None }))),
        "match.portrait" => ("match.portrait", Cmd::Portraits(v["ids"].as_array()?.iter().filter_map(Value::as_i64).filter(|i| *i > 0).take(40).collect())),
        _ => return None,
    })
}

/// One phone: the current state at once, then every change. Phone messages other than the three commands are ignored.
pub async fn run_session(l: std::sync::Arc<League>, mut from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
    let mut rx = l.watch();
    let mut named = 0;
    let pic_slots = std::sync::Arc::new(tokio::sync::Semaphore::new(4));
    let pic_one = std::sync::Arc::new(tokio::sync::Mutex::new(()));
    loop {
        let (m, names) = { let s = rx.borrow_and_update(); (state_msg(&s), s.names.clone()) };
        if !names.is_empty() && names.len() != named { // once per phone: id -> name of every champion
            named = names.len();
            let map: serde_json::Map<String, Value> = names.into_iter().map(|(i, n)| (i.to_string(), Value::String(n))).collect();
            if to_phone.send(json!({"type":"champs","names":map})).await.is_err() { return }
        }
        if to_phone.send(m).await.is_err() { return }
        loop {
            tokio::select! {
                c = rx.changed() => if c.is_err() { return } else { break },
                m = from_phone.recv() => match m {
                    None => return, // phone gone
                    // The only way anything is ever sent to the client: an explicit tap on the phone.
                    Some(v) => if let Some((name, cmd)) = parse_cmd(&v) {
                        tracing::info!("league: phone command {name}");
                        if let Cmd::Portraits(ids) = cmd {
                            // pictures travel apart from commands: a slow fetch never holds up a tap
                            // one fetch at a time per phone, and at most 4 queued requests: a flood of commands cannot flood the client
                            let Ok(permit) = pic_slots.clone().try_acquire_owned() else { tracing::info!("league: portrait request dropped (busy)"); continue };
                            let (l, to, one) = (l.clone(), to_phone.clone(), pic_one.clone());
                            tokio::spawn(async move { let _permit = permit; let _one = one.lock().await; for id in ids { let m = match l.portrait(id).await { Some(p) => p.message(id), None => json!({"type":"portrait","id":id,"missing":true}) }; if to.send(m).await.is_err() { return } } });
                            continue;
                        }
                        let done = match cmd { Cmd::Accept => l.answer(true).await.map_err(|c| (c, None)), Cmd::Decline => l.answer(false).await.map_err(|c| (c, None)), Cmd::Find => l.find().await, Cmd::Champ(w) => l.champ_write(w).await, Cmd::Portraits(_) => unreachable!() };
                        let mut r = match done { Ok(()) => json!({"ok":true}), Err((code, why)) => json!({"ok":false,"code":code,"reason":why}) };
                        r["type"] = "result".into(); r["command"] = name.into();
                        if to_phone.send(r).await.is_err() { return }
                    },
                },
            }
        }
    }
}

/// Folders where a running League client keeps its `lockfile`. `LEAGUE_DIR` overrides (any install
/// path); otherwise Riot's default `Riot Games\League of Legends` on common drives.
/// A client in another folder is found by `running_client_dir` (Windows).
pub fn candidate_dirs() -> Vec<PathBuf> {
    if let Some(d) = std::env::var_os("LEAGUE_DIR") {
        return vec![PathBuf::from(d)];
    }
    let mut v: Vec<PathBuf> = ["C", "D", "E", "F"].iter().map(|d| PathBuf::from(format!("{d}:\\Riot Games\\League of Legends"))).collect();
    v.push(PathBuf::from("/Applications/League of Legends.app/Contents/LoL"));
    v
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn until(rx: &mut watch::Receiver<Snapshot>, f: impl Fn(&Snapshot) -> bool) -> Snapshot {
        tokio::time::timeout(Duration::from_secs(10), async {
            loop {
                if f(&rx.borrow_and_update()) { return rx.borrow().clone() }
                rx.changed().await.unwrap();
            }
        })
        .await
        .unwrap_or_else(|_| panic!("timed out; last {:?}", rx.borrow()))
    }

    #[test]
    fn reads_install_dir_from_command_line() {
        let q = r#""C:\Riot Games\League of Legends\LeagueClientUx.exe" "--riotclient-auth-token=x" "--install-directory=D:\Games\Riot Games\League of Legends" "--app-port=5"#;
        assert_eq!(install_dir(q), Some(PathBuf::from(r"D:\Games\Riot Games\League of Legends")));
        let u = r"LeagueClientUx.exe --install-directory=E:\LoL --app-port=5";
        assert_eq!(install_dir(u), Some(PathBuf::from(r"E:\LoL")));
        assert_eq!(install_dir(r"LeagueClientUx.exe --app-port=5"), None);
        assert_eq!(install_dir(r#""--install-directory=""#), None);
    }

    #[tokio::test]
    async fn follows_phases_reconnects_and_reports_not_running() {
        let dir = std::env::temp_dir().join(format!("kon-league-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        // no lockfile: honest "not running"
        assert_eq!(l.snapshot(), Snapshot::default());

        let lcu = mock::Lcu::start(&dir).await;
        until(&mut rx, |s| s.running && s.phase == Phase::None).await;
        lcu.set_phase("Matchmaking");
        until(&mut rx, |s| s.phase == Phase::Matchmaking).await;
        lcu.set_ready_check("InProgress", 8.0, "None");
        lcu.set_phase("ReadyCheck");
        let s = until(&mut rx, |s| s.phase == Phase::ReadyCheck && s.ready.is_some()).await;
        assert_eq!(s.ready, Some(Ready { state: "InProgress".into(), timer: 8.0, response: "None".into() }));
        lcu.set_phase("ChampSelect");
        let s = until(&mut rx, |s| s.phase == Phase::ChampSelect).await;
        assert!(s.ready.is_none());

        // client closes: not running; a new client (new port/password) is picked up again
        lcu.stop();
        until(&mut rx, |s| !s.running).await;
        let lcu2 = mock::Lcu::start(&dir).await;
        lcu2.set_phase("InProgress");
        until(&mut rx, |s| s.running && s.phase == Phase::InProgress).await;
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn answers_only_on_a_phone_tap_and_only_while_pending() {
        let dir = std::env::temp_dir().join(format!("kon-league-ans-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let lcu = mock::Lcu::start(&dir).await;
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        let (tx, prx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(32);
        tokio::spawn(run_session(l.clone(), prx, otx));
        until(&mut rx, |s| s.running).await;

        // the mock itself, like the real client, refuses to answer outside a ready check
        let lf = Lockfile::read(&dir.join("lockfile")).unwrap();
        assert!(!lcu::answer_ready_check(&lf, true).await.unwrap());
        // and our guard stops it before it gets there
        assert_eq!(l.answer(true).await, Err("not-pending"));
        tx.send(json!({"type":"command","command":"match.accept"})).await.unwrap();
        let r = loop { let m = orx.recv().await.unwrap(); if m["type"] == "result" { break m } };
        assert_eq!((r["ok"].clone(), r["code"].clone()), (json!(false), json!("not-pending")));

        // a whole queue -> ready check -> game with no phone command: nothing is ever answered
        lcu.set_phase("Matchmaking");
        lcu.set_ready_check("InProgress", 9.0, "None");
        lcu.set_phase("ReadyCheck");
        until(&mut rx, |s| s.phase == Phase::ReadyCheck && s.ready.is_some()).await;
        tx.send(json!({"type":"command","command":"sound.press"})).await.unwrap(); // other commands are ignored
        tx.send(json!({"type":"state","command":"match.accept"})).await.unwrap(); // not a command
        tokio::time::sleep(Duration::from_millis(300)).await;
        assert_eq!(lcu.answers(), (0, 0));

        // the tap
        tx.send(json!({"type":"command","command":"match.accept"})).await.unwrap();
        let r = loop { let m = orx.recv().await.unwrap(); if m["type"] == "result" && m["ok"] == true { break m } };
        assert_eq!(r["command"], "match.accept");
        assert_eq!(lcu.answers(), (1, 0));
        until(&mut rx, |s| s.ready.as_ref().is_some_and(|r| r.response == "Accepted")).await;
        // already answered: a second tap (or decline) does nothing
        assert_eq!(l.answer(true).await, Err("not-pending"));
        assert_eq!(l.answer(false).await, Err("not-pending"));
        assert_eq!(lcu.answers(), (1, 0));

        // decline works on the next ready check
        lcu.set_phase("Matchmaking");
        lcu.set_ready_check("InProgress", 9.0, "None");
        lcu.set_phase("ReadyCheck");
        until(&mut rx, |s| s.ready.as_ref().is_some_and(|r| r.response == "None")).await;
        assert_eq!(l.answer(false).await, Ok(()));
        assert_eq!(lcu.answers(), (1, 1));
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn find_match_only_on_a_phone_tap_and_only_in_the_lobby() {
        let dir = std::env::temp_dir().join(format!("kon-league-find-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let lcu = mock::Lcu::start(&dir).await;
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        let (tx, prx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(32);
        tokio::spawn(run_session(l.clone(), prx, otx));
        until(&mut rx, |s| s.running).await;
        async fn result(orx: &mut mpsc::Receiver<Value>) -> Value { loop { let m = orx.recv().await.unwrap(); if m["type"] == "result" { return m } } }

        // not in the lobby: refused here, nothing reaches the client
        for ph in ["None", "Matchmaking", "ReadyCheck", "ChampSelect", "InProgress"] {
            lcu.set_phase(ph);
            until(&mut rx, |s| s.phase.as_str() == ph).await;
            assert_eq!(l.find().await, Err(("not-in-lobby", None)), "{ph}");
        }
        assert_eq!(lcu.searches(), 0);

        // in the lobby with no phone command (and with other commands): no POST, ever
        lcu.set_phase("Lobby");
        until(&mut rx, |s| s.phase == Phase::Lobby).await;
        tx.send(json!({"type":"command","command":"sound.press"})).await.unwrap();
        tx.send(json!({"type":"state","command":"match.find"})).await.unwrap();
        tokio::time::sleep(Duration::from_millis(300)).await;
        assert_eq!(lcu.searches(), 0);

        // the client refuses (not the party leader): a short code, nothing started, no retry
        lcu.set_refuse_search(true);
        tx.send(json!({"type":"command","command":"match.find"})).await.unwrap();
        let r = result(&mut orx).await;
        assert_eq!((r["command"].clone(), r["ok"].clone(), r["code"].clone()), (json!("match.find"), json!(false), json!("refused")));
        assert_eq!(r["reason"], "Only the party leader can start"); // the client's own words reach the phone
        tokio::time::sleep(Duration::from_millis(400)).await;
        assert_eq!(lcu.searches(), 0);

        // the tap: exactly one POST, then the queue state follows
        lcu.set_refuse_search(false);
        tx.send(json!({"type":"command","command":"match.find"})).await.unwrap();
        let r = result(&mut orx).await;
        assert_eq!(r["ok"], true);
        assert_eq!(lcu.searches(), 1);
        until(&mut rx, |s| s.phase == Phase::Matchmaking).await;
        assert_eq!(l.find().await, Err(("not-in-lobby", None))); // a second tap does nothing
        assert_eq!(lcu.searches(), 1);
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn champion_select_is_read_for_draft_and_aram() {
        let dir = std::env::temp_dir().join(format!("kon-league-champ-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let lcu = mock::Lcu::start(&dir).await;
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        let (_tx, prx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(32);
        tokio::spawn(run_session(l.clone(), prx, otx));
        until(&mut rx, |s| s.running && !s.names.is_empty()).await;
        // names reach the phone once
        let n = loop { let m = orx.recv().await.unwrap(); if m["type"] == "champs" { break m } };
        assert_eq!(n["names"]["103"], "Ahri");
        assert!(n["names"].get("-1").is_none());

        lcu.set_phase("ChampSelect");
        lcu.set_champ_session(champ::tests::draft_ban());
        let s = until(&mut rx, |s| s.champ.is_some()).await;
        let c = s.champ.unwrap();
        assert_eq!(c.turn.as_ref().map(|t| t.kind.as_str()), Some("ban"));
        assert_eq!(c.avail, vec![1, 103, 11, 22]); // the bannable list, because my open action is a ban
        let m = loop { let m = orx.recv().await.unwrap(); if m["type"] == "state" && m["champ"].is_object() { break m } };
        assert_eq!((m["champ"]["mode"].clone(), m["champ"]["turn"]["kind"].clone()), (json!("draft"), json!("ban")));

        lcu.set_champ_session(champ::tests::aram());
        let s = until(&mut rx, |s| s.champ.as_ref().is_some_and(|c| c.aram)).await;
        assert_eq!(s.champ.unwrap().bench, vec![11, 22, 99]);

        // leaving champ select clears it
        lcu.set_phase("InProgress");
        until(&mut rx, |s| s.champ.is_none()).await;
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn champion_select_writes_need_a_phone_tap_and_a_matching_session() {
        let dir = std::env::temp_dir().join(format!("kon-league-cw-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let lcu = mock::Lcu::start(&dir).await;
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        let (tx, prx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(64);
        tokio::spawn(run_session(l.clone(), prx, otx));
        until(&mut rx, |s| s.running).await;
        async fn result(orx: &mut mpsc::Receiver<Value>) -> Value { loop { let m = orx.recv().await.unwrap(); if m["type"] == "result" { return m } } }

        // wrong phase: refused on the PC, nothing reaches the client
        assert_eq!(l.champ_write(Write::Lock).await, Err(("not-in-champ-select", None)));
        lcu.set_phase("ChampSelect");
        lcu.set_champ_session(champ::tests::draft_ban());
        until(&mut rx, |s| s.champ.as_ref().is_some_and(|c| !c.avail.is_empty())).await;
        // a whole champ select with no phone command: no write
        tokio::time::sleep(Duration::from_millis(300)).await;
        assert!(lcu.writes().is_empty());

        // not available / not hovered: refused here
        assert_eq!(l.champ_write(Write::Hover(5)).await, Err(("not-available", None)));
        assert_eq!(l.champ_write(Write::Lock).await, Err(("nothing-hovered", None)));
        assert!(lcu.writes().is_empty());

        // the taps: hover (PATCH with the champion), then lock in once the client shows it hovered
        tx.send(json!({"type":"command","command":"match.champ.hover","champion":103})).await.unwrap();
        assert_eq!(result(&mut orx).await["ok"], true);
        assert_eq!(lcu.writes(), vec![r#"PATCH /lol-champ-select/v1/session/actions/1 {"championId":103}"#.to_string()]);
        let mut hovered = champ::tests::draft_ban();
        hovered["actions"][0][1]["championId"] = json!(103);
        lcu.set_champ_session(hovered);
        until(&mut rx, |s| s.champ.as_ref().and_then(|c| c.turn.as_ref()).is_some_and(|t| t.champion == 103)).await;
        tx.send(json!({"type":"command","command":"match.champ.lock"})).await.unwrap();
        assert_eq!(result(&mut orx).await["ok"], true);
        assert_eq!(lcu.writes().last().unwrap(), "POST /lol-champ-select/v1/session/actions/1/complete ");

        // ARAM: bench swap, reroll and a trade, each exactly once and only for what the session shows
        let mut a = champ::tests::aram();
        a["trades"] = json!([{"cellId":0,"id":55,"state":"AVAILABLE"}]);
        lcu.set_champ_session(a);
        until(&mut rx, |s| s.champ.as_ref().is_some_and(|c| c.aram && !c.trades.is_empty())).await;
        let n = lcu.writes().len();
        assert_eq!(l.champ_write(Write::Swap(5)).await, Err(("not-on-bench", None)));
        assert_eq!(l.champ_write(Write::Trade(56, TradeOp::Request)).await, Err(("no-such-trade", None)));
        assert_eq!(lcu.writes().len(), n);
        tx.send(json!({"type":"command","command":"match.champ.swap","champion":22})).await.unwrap();
        assert_eq!(result(&mut orx).await["ok"], true);
        tx.send(json!({"type":"command","command":"match.champ.reroll"})).await.unwrap();
        assert_eq!(result(&mut orx).await["ok"], true);
        tx.send(json!({"type":"command","command":"match.trade","id":55,"op":"request"})).await.unwrap();
        assert_eq!(result(&mut orx).await["ok"], true);
        assert_eq!(&lcu.writes()[n..], &[
            "POST /lol-champ-select/v1/session/bench/swap/22 ".to_string(),
            "POST /lol-champ-select/v1/session/my-selection/reroll ".to_string(),
            "POST /lol-champ-select/v1/session/trades/55/request ".to_string()]);
        std::fs::remove_dir_all(&dir).ok();
    }

    #[tokio::test]
    async fn portraits_are_sent_on_request_small_and_missing_ones_say_so() {
        let dir = std::env::temp_dir().join(format!("kon-league-pt-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let _lcu = mock::Lcu::start(&dir).await;
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        let (tx, prx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(64);
        tokio::spawn(run_session(l.clone(), prx, otx));
        until(&mut rx, |s| s.running).await;
        tx.send(json!({"type":"command","command":"match.portrait","ids":[103, 4242, -3]})).await.unwrap();
        let mut got = vec![];
        while got.len() < 2 { let m = orx.recv().await.unwrap(); if m["type"] == "portrait" { got.push(m) } }
        assert_eq!((got[0]["id"].clone(), got[0]["png"].as_str().map(|p| p.len() < 22_000)), (json!(103), Some(true)));
        assert!(got[0]["hash"].as_str().unwrap().len() == 16);
        assert_eq!((got[1]["id"].clone(), got[1]["missing"].clone()), (json!(4242), json!(true)));
        std::fs::remove_dir_all(&dir).ok();
    }
}
