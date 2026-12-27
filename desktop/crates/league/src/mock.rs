//! A fake League client for tests and `--mock`: writes a `lockfile`, serves the two GET endpoints
//! and the event WebSocket on loopback (plain `http` protocol, so no certificate is needed).
use futures_util::{SinkExt, StreamExt};
use std::{path::{Path, PathBuf}, sync::{Arc, Mutex}};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream}, sync::{broadcast, watch}};
use tokio_tungstenite::tungstenite::Message;

#[derive(Default)]
struct State {
    phase: String,
    ready: Option<(String, f64, String)>, // ready-check state, timer, playerResponse
    accepts: u32,
    searches: u32,
    refuse_search: bool,
    champ: Option<String>,
    writes: Vec<String>,
    declines: u32,
}
fn ready_json(r: &(String, f64, String)) -> String {
    format!(r#"{{"state":"{}","timer":{},"playerResponse":"{}"}}"#, r.0, r.1, r.2)
}
pub struct Lcu {
    state: Arc<Mutex<State>>,
    ev: broadcast::Sender<String>,
    stop: watch::Sender<bool>,
    lockfile: PathBuf,
}
const PW: &str = "mock-pw";

impl Lcu {
    pub async fn start(dir: &Path) -> Arc<Self> {
        let l = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = l.local_addr().unwrap().port();
        let lockfile = dir.join("lockfile");
        std::fs::write(&lockfile, format!("LeagueClient:1:{port}:{PW}:http")).unwrap();
        let me = Arc::new(Self { state: Arc::new(Mutex::new(State { phase: "None".into(), ready: None, accepts: 0, searches: 0, refuse_search: false, champ: None, writes: vec![], declines: 0 })), ev: broadcast::channel(64).0, stop: watch::channel(false).0, lockfile });
        let bg = me.clone();
        tokio::spawn(async move {
            let mut stop = bg.stop.subscribe();
            loop {
                tokio::select! {
                    Ok((s, _)) = l.accept() => { tokio::spawn(bg.clone().conn(s)); }
                    _ = stop.changed() => return,
                }
            }
        });
        me
    }
    pub fn set_phase(&self, p: &str) {
        self.state.lock().unwrap().phase = p.into();
        let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-gameflow_v1_gameflow-phase",{{"data":"{p}","eventType":"Update","uri":"/lol-gameflow/v1/gameflow-phase"}}]"#));
    }
    pub fn set_ready_check(&self, state: &str, timer: f64, response: &str) {
        let j = ready_json(&(state.into(), timer, response.into()));
        self.state.lock().unwrap().ready = Some((state.into(), timer, response.into()));
        let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-matchmaking_v1_ready-check",{{"data":{j},"eventType":"Update","uri":"/lol-matchmaking/v1/ready-check"}}]"#));
    }
    /// How many accept / decline calls the "client" honoured.
    /// The champ-select session the "client" has (and tells subscribers about).
    pub fn set_champ_session(&self, v: serde_json::Value) {
        let j = v.to_string();
        self.state.lock().unwrap().champ = Some(j.clone());
        let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-champ-select_v1_session",{{"data":{j},"eventType":"Update","uri":"/lol-champ-select/v1/session"}}]"#));
    }
    /// Champion-select writes the "client" honoured, as "METHOD path body", in order.
    pub fn writes(&self) -> Vec<String> {
        self.state.lock().unwrap().writes.clone()
    }
    /// Make the "client" refuse to start the queue (a non-leader).
    pub fn set_refuse_search(&self, v: bool) {
        self.state.lock().unwrap().refuse_search = v;
    }
    /// How many "start the queue" calls the "client" honoured.
    pub fn searches(&self) -> u32 {
        self.state.lock().unwrap().searches
    }
    pub fn answers(&self) -> (u32, u32) {
        let s = self.state.lock().unwrap();
        (s.accepts, s.declines)
    }
    /// Demo for `--mock`: walk a full queue -> game -> end cycle forever.
    pub fn demo(self: &Arc<Self>) {
        let me = self.clone();
        tokio::spawn(async move {
            let mut stop = me.stop.subscribe();
            loop {
                for (p, secs) in [("None", 6), ("Lobby", 3), ("Matchmaking", 6), ("ReadyCheck", 8), ("ChampSelect", 8), ("InProgress", 10), ("EndOfGame", 4)] {
                    if p == "ReadyCheck" { me.set_ready_check("InProgress", 8.0, "None") }
                    me.set_phase(p);
                    tokio::select! { _ = tokio::time::sleep(std::time::Duration::from_secs(secs)) => {}, _ = stop.changed() => return }
                }
            }
        });
    }
    /// Client "exits": sockets close, lockfile removed.
    pub fn stop(&self) {
        self.stop.send_replace(true);
        let _ = std::fs::remove_file(&self.lockfile);
    }

    async fn conn(self: Arc<Self>, mut s: TcpStream) {
        // read the request head without consuming it (a WebSocket upgrade needs it intact)
        let mut head = vec![0u8; 4096];
        let n = loop {
            let n = match s.peek(&mut head).await { Ok(n) if n > 0 => n, _ => return };
            if head[..n].windows(4).any(|w| w == b"\r\n\r\n") { break n }
            tokio::time::sleep(std::time::Duration::from_millis(5)).await;
        };
        let text = String::from_utf8_lossy(&head[..n]).to_string();
        let want = format!("authorization: basic {}", base64::Engine::encode(&base64::engine::general_purpose::STANDARD, format!("riot:{PW}")).to_lowercase());
        if !text.to_lowercase().contains(&want) {
            let _ = s.read(&mut head).await;
            let _ = s.write_all(b"HTTP/1.0 401 Unauthorized\r\n\r\n").await;
            return;
        }
        if text.to_lowercase().contains("upgrade: websocket") {
            let Ok(mut ws) = tokio_tungstenite::accept_async(s).await else { return };
            let (mut rx, mut stop) = (self.ev.subscribe(), self.stop.subscribe());
            loop {
                tokio::select! {
                    m = ws.next() => if !matches!(m, Some(Ok(_))) { return },
                    Ok(e) = rx.recv() => if ws.send(Message::text(e)).await.is_err() { return },
                    _ = stop.changed() => { let _ = ws.close(None).await; return }
                }
            }
        }
        let _ = s.read(&mut head).await;
        let path = text.split_whitespace().nth(1).unwrap_or("");
        let body = {
            let st = self.state.lock().unwrap();
            match path {
                "/lol-gameflow/v1/gameflow-phase" => Some(format!("\"{}\"", st.phase)),
                "/lol-matchmaking/v1/ready-check" => st.ready.as_ref().map(ready_json),
                "/lol-champ-select/v1/session" => st.champ.clone(),
                "/lol-champ-select/v1/pickable-champion-ids" => Some("[1,103,11]".into()),
                "/lol-champ-select/v1/bannable-champion-ids" => Some("[1,103,11,22]".into()),
                "/lol-game-data/assets/v1/champion-summary.json" => Some(r#"[{"id":-1,"name":"None"},{"id":1,"name":"Annie"},{"id":11,"name":"Master Yi"},{"id":103,"name":"Ahri"}]"#.into()),
                _ => None,
            }
        };
        if path.starts_with("/lol-game-data/assets/v1/champion-icons/") {
            // a 120 px "portrait" for champion 103 only; everything else is missing like on the real client
            if path.ends_with("/103.png") {
                use image::{codecs::png::PngEncoder, ImageEncoder};
                let px: Vec<u8> = (0..120u32 * 120 * 4).map(|i| (i * 7 % 251) as u8).collect();
                let mut png = vec![];
                PngEncoder::new(&mut png).write_image(&px, 120, 120, image::ExtendedColorType::Rgba8).unwrap();
                let _ = s.write_all(format!("HTTP/1.0 200 OK\r\nContent-Type: image/png\r\nContent-Length: {}\r\n\r\n", png.len()).as_bytes()).await;
                let _ = s.write_all(&png).await;
            } else { let _ = s.write_all(b"HTTP/1.0 404 Not Found\r\n\r\n").await; }
            return;
        }
        if (text.starts_with("POST ") || text.starts_with("PATCH ")) && path.starts_with("/lol-champ-select/v1/session/") {
            // like the real client: only in champion select; the call is recorded with its body
            let ok = { let mut st = self.state.lock().unwrap(); let ok = st.phase == "ChampSelect" && text.to_lowercase().contains("content-type: application/json");
                if ok { let method = text.split_whitespace().next().unwrap_or(""); let body = text.split("\r\n\r\n").nth(1).unwrap_or("").trim_end_matches('\0'); st.writes.push(format!("{method} {path} {body}")); } ok };
            let _ = s.write_all(if ok { "HTTP/1.0 204 No Content\r\n\r\n" } else { "HTTP/1.0 409 Conflict\r\n\r\n" }.as_bytes()).await;
            return;
        }
        if text.starts_with("POST ") && path == "/lol-lobby/v2/lobby/matchmaking/search" {
            // like the real client: only from a lobby, and (mock rule) only the party leader: `refuse_search`
            let ok = { let mut st = self.state.lock().unwrap(); let ok = st.phase == "Lobby" && !st.refuse_search && text.to_lowercase().contains("content-type: application/json"); if ok { st.searches += 1; st.phase = "Matchmaking".into(); let _ = self.ev.send(r#"[8,"OnJsonApiEvent_lol-gameflow_v1_gameflow-phase",{"data":"Matchmaking","eventType":"Update","uri":"/lol-gameflow/v1/gameflow-phase"}]"#.to_string()); } ok };
            let _ = s.write_all(if ok { "HTTP/1.0 204 No Content\r\n\r\n" } else { "HTTP/1.0 400 Bad Request\r\nContent-Type: application/json\r\n\r\n{\"message\":\"Only the party leader can start\"}" }.as_bytes()).await;
            return;
        }
        if text.starts_with("POST ") {
            // like the real client: only a pending ready check can be answered, else 409
            let accept = path == "/lol-matchmaking/v1/ready-check/accept";
            let ok = (accept || path == "/lol-matchmaking/v1/ready-check/decline") && {
                let mut st = self.state.lock().unwrap();
                let pending = st.phase == "ReadyCheck" && st.ready.as_ref().is_some_and(|r| r.0 == "InProgress" && r.2 == "None");
                if pending {
                    if accept { st.accepts += 1 } else { st.declines += 1 }
                    let r = st.ready.as_mut().unwrap();
                    r.2 = if accept { "Accepted" } else { "Declined" }.into();
                    let j = ready_json(r);
                    let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-matchmaking_v1_ready-check",{{"data":{j},"eventType":"Update","uri":"/lol-matchmaking/v1/ready-check"}}]"#));
                }
                pending
            };
            let _ = s.write_all(if ok { "HTTP/1.0 204 No Content\r\n\r\n" } else { "HTTP/1.0 409 Conflict\r\n\r\n" }.as_bytes()).await;
            return;
        }
        let resp = match body {
            Some(b) => format!("HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n{b}"),
            None => "HTTP/1.0 404 Not Found\r\n\r\n".into(),
        };
        let _ = s.write_all(resp.as_bytes()).await;
    }
}
