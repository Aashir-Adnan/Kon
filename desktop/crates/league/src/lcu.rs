//! Minimal LCU client: lockfile parsing, HTTP GET and the event WebSocket over loopback.
use crate::Snapshot;
use base64::{engine::general_purpose::STANDARD, Engine};
use futures_util::{SinkExt, StreamExt};
use serde_json::Value;
use std::{path::Path, sync::Arc, time::Duration};
use tokio::{io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt}, net::TcpStream, time::timeout};
use tokio_tungstenite::tungstenite::{client::IntoClientRequest, Message};

const PHASE_URI: &str = "/lol-gameflow/v1/gameflow-phase";
const CHAMP_URI: &str = "/lol-champ-select/v1/session";
const PICKABLE_URI: &str = "/lol-champ-select/v1/pickable-champion-ids";
const BANNABLE_URI: &str = "/lol-champ-select/v1/bannable-champion-ids";
const NAMES_URI: &str = "/lol-game-data/assets/v1/champion-summary.json";
const READY_URI: &str = "/lol-matchmaking/v1/ready-check";
pub(crate) const READY_ACCEPT: &str = "/lol-matchmaking/v1/ready-check/accept";
pub(crate) const READY_DECLINE: &str = "/lol-matchmaking/v1/ready-check/decline";
pub(crate) const SEARCH: &str = "/lol-lobby/v2/lobby/matchmaking/search";

/// `name:pid:port:password:protocol`, written by the League client while it runs.
#[derive(Clone, Debug, PartialEq)]
pub struct Lockfile {
    pub port: u16,
    pub password: String,
    pub https: bool,
}
impl Lockfile {
    pub fn parse(s: &str) -> Option<Self> {
        let p: Vec<&str> = s.trim().split(':').collect();
        if p.len() != 5 || p[3].is_empty() {
            return None;
        }
        Some(Self { port: p[2].parse().ok().filter(|p| *p != 0)?, password: p[3].into(), https: p[4] != "http" })
    }
    pub fn read(path: &Path) -> Option<Self> {
        Self::parse(&std::fs::read_to_string(path).ok()?)
    }
    fn auth(&self) -> String {
        format!("Basic {}", STANDARD.encode(format!("riot:{}", self.password)))
    }
}

#[derive(Clone, Debug, Default, PartialEq)]
pub enum Phase {
    #[default]
    None,
    Lobby,
    Matchmaking,
    ReadyCheck,
    ChampSelect,
    GameStart,
    InProgress,
    Reconnect,
    WaitingForStats,
    PreEndOfGame,
    EndOfGame,
    Other(String),
}
impl Phase {
    pub fn parse(s: &str) -> Self {
        match s {
            "None" => Self::None,
            "Lobby" => Self::Lobby,
            "Matchmaking" => Self::Matchmaking,
            "ReadyCheck" => Self::ReadyCheck,
            "ChampSelect" => Self::ChampSelect,
            "GameStart" => Self::GameStart,
            "InProgress" => Self::InProgress,
            "Reconnect" => Self::Reconnect,
            "WaitingForStats" => Self::WaitingForStats,
            "PreEndOfGame" => Self::PreEndOfGame,
            "EndOfGame" => Self::EndOfGame,
            o => Self::Other(o.into()),
        }
    }
    pub fn as_str(&self) -> &str {
        match self {
            Self::None => "None",
            Self::Lobby => "Lobby",
            Self::Matchmaking => "Matchmaking",
            Self::ReadyCheck => "ReadyCheck",
            Self::ChampSelect => "ChampSelect",
            Self::GameStart => "GameStart",
            Self::InProgress => "InProgress",
            Self::Reconnect => "Reconnect",
            Self::WaitingForStats => "WaitingForStats",
            Self::PreEndOfGame => "PreEndOfGame",
            Self::EndOfGame => "EndOfGame",
            Self::Other(s) => s,
        }
    }
}

/// `/lol-matchmaking/v1/ready-check`: `state` InProgress|Invalid|..., `timer` seconds left,
/// `response` None|Accepted|Declined (what the PC player did; we only report it).
#[derive(Clone, Debug, PartialEq)]
pub struct Ready {
    pub state: String,
    pub timer: f64,
    pub response: String,
}
fn ready_from(v: &Value) -> Option<Ready> {
    Some(Ready { state: v["state"].as_str()?.into(), timer: v["timer"].as_f64().unwrap_or(0.0), response: v["playerResponse"].as_str().unwrap_or("None").into() })
}

trait Io: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> Io for T {}
type Stream = Box<dyn Io>;

/// Riot's client uses a self-signed cert (their root cert is published; we skip chain checks).
/// Only ever used for 127.0.0.1, and we only read non-secret game state over it.
#[derive(Debug)]
struct LoopbackOnly(Arc<rustls::crypto::CryptoProvider>);
impl rustls::client::danger::ServerCertVerifier for LoopbackOnly {
    fn verify_server_cert(&self, _: &rustls::pki_types::CertificateDer<'_>, _: &[rustls::pki_types::CertificateDer<'_>], _: &rustls::pki_types::ServerName<'_>, _: &[u8], _: rustls::pki_types::UnixTime) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        Ok(rustls::client::danger::ServerCertVerified::assertion())
    }
    fn verify_tls12_signature(&self, m: &[u8], c: &rustls::pki_types::CertificateDer<'_>, d: &rustls::DigitallySignedStruct) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls12_signature(m, c, d, &self.0.signature_verification_algorithms)
    }
    fn verify_tls13_signature(&self, m: &[u8], c: &rustls::pki_types::CertificateDer<'_>, d: &rustls::DigitallySignedStruct) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls13_signature(m, c, d, &self.0.signature_verification_algorithms)
    }
    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        self.0.signature_verification_algorithms.supported_schemes()
    }
}

async fn open(lf: &Lockfile) -> Result<Stream, Box<dyn std::error::Error + Send + Sync>> {
    let tcp = timeout(Duration::from_secs(3), TcpStream::connect(("127.0.0.1", lf.port))).await??;
    if !lf.https {
        return Ok(Box::new(tcp)); // the mock LCU in tests
    }
    #[allow(deprecated)] // the PQ-capable provider is not needed for loopback
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let cfg = rustls::ClientConfig::builder_with_provider(provider.clone())
        .with_safe_default_protocol_versions()?
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(LoopbackOnly(provider)))
        .with_no_client_auth();
    let name = rustls::pki_types::ServerName::try_from("127.0.0.1")?;
    Ok(Box::new(timeout(Duration::from_secs(3), tokio_rustls::TlsConnector::from(Arc::new(cfg)).connect(name, tcp)).await??))
}

/// GET `path` as JSON. HTTP/1.0 + close, so the body is never chunked. None on any non-2xx.
async fn get(lf: &Lockfile, path: &str) -> Result<Option<Value>, Box<dyn std::error::Error + Send + Sync>> {
    request(lf, "GET", path).await.map(|r| if r.0 { r.1 } else { None })
}

/// A write the watcher can do: answer the pending ready check, when the phone user tapped
/// Accept/Decline (the others: `start_queue`). `accept` false = decline. Returns whether the client said 2xx.
pub async fn answer_ready_check(lf: &Lockfile, accept: bool) -> Result<bool, Box<dyn std::error::Error + Send + Sync>> {
    Ok(request(lf, "POST", if accept { READY_ACCEPT } else { READY_DECLINE }).await?.0)
}

/// The other write: start the queue from the lobby, when the phone user tapped "Find match". Ok(()) if the client
/// accepted; Err(text) with the client's own reason when it refused (not the party leader, lobby not ready, ...).
pub async fn start_queue(lf: &Lockfile) -> Result<Result<(), String>, Box<dyn std::error::Error + Send + Sync>> {
    let (ok, body) = request(lf, "POST", SEARCH).await?;
    let why = |b: Value| b["message"].as_str().or(b["errorCode"].as_str()).map(String::from);
    Ok(if ok { Ok(()) } else { Err(body.and_then(why).unwrap_or_else(|| "refused".into())) })
}

async fn request(lf: &Lockfile, method: &str, path: &str) -> Result<(bool, Option<Value>), Box<dyn std::error::Error + Send + Sync>> {
    let (ok, body) = raw(lf, method, path, None).await?;
    Ok((ok, serde_json::from_slice(&body).ok())) // the body is kept on errors too: the client says why it refused
}

/// A write the phone asked for (champion select: hover, lock, bench swap, reroll, trades). Ok(()) when the client said 2xx;
/// Err(its reason) when it refused. `body` is a JSON string (hover), else empty.
pub async fn write(lf: &Lockfile, method: &str, path: &str, body: Option<&str>) -> Result<Result<(), String>, Box<dyn std::error::Error + Send + Sync>> {
    let (ok, resp) = raw(lf, method, path, body).await?;
    let why = |b: Value| b["message"].as_str().or(b["errorCode"].as_str()).map(String::from);
    Ok(if ok { Ok(()) } else { Err(serde_json::from_slice(&resp).ok().and_then(why).unwrap_or_else(|| "refused".into())) })
}

/// GET a binary asset (a champion icon). None on any non-2xx.
pub async fn fetch(lf: &Lockfile, path: &str) -> Result<Option<Vec<u8>>, Box<dyn std::error::Error + Send + Sync>> {
    let (ok, body) = raw(lf, "GET", path, None).await?;
    Ok(ok.then_some(body))
}

async fn raw(lf: &Lockfile, method: &str, path: &str, body: Option<&str>) -> Result<(bool, Vec<u8>), Box<dyn std::error::Error + Send + Sync>> {
    let mut s = open(lf).await?;
    // Writes say their body is JSON (empty or not), like the client's own libraries do (the real LCU is stricter than a bare request).
    let ctype = if method == "GET" { "" } else { "Content-Type: application/json\r\n" };
    let body = body.unwrap_or("");
    s.write_all(format!("{method} {path} HTTP/1.0\r\nContent-Length: {}\r\n{ctype}Host: 127.0.0.1:{}\r\nAuthorization: {}\r\nAccept: application/json\r\n\r\n{body}", body.len(), lf.port, lf.auth()).as_bytes()).await?;
    let (mut buf, mut chunk) = (Vec::new(), [0u8; 4096]);
    let end = tokio::time::Instant::now() + Duration::from_secs(5);
    // Stop as soon as the response is complete: the client may keep the connection open even for HTTP/1.0.
    while parse_http(&buf, false).is_none() {
        match tokio::time::timeout_at(end, s.read(&mut chunk)).await {
            Ok(Ok(n)) if n > 0 => buf.extend_from_slice(&chunk[..n]),
            _ => break, // EOF, TLS close without close_notify, or timeout: use what we have
        }
    }
    let (ok, resp) = parse_http(&buf, true).ok_or("no HTTP response from the client")?;
    if method != "GET" { // every write is logged: what we sent, what the client said
        let text = String::from_utf8_lossy(&buf);
        let b = String::from_utf8_lossy(&resp);
        tracing::info!("league: {method} {path} {body} -> {} {}", text.lines().next().unwrap_or("(no status)"), b.chars().take(200).collect::<String>());
    }
    Ok((ok, resp))
}

/// (2xx?, body) once `buf` holds a whole HTTP response (Content-Length or chunked), or at `eof` with whatever arrived.
fn parse_http(buf: &[u8], eof: bool) -> Option<(bool, Vec<u8>)> {
    let split = buf.windows(4).position(|w| w == b"\r\n\r\n")?;
    let head = String::from_utf8_lossy(&buf[..split]).to_lowercase();
    let body = &buf[split + 4..];
    let ok = head.lines().next().unwrap_or("").split_whitespace().nth(1).is_some_and(|c| c.starts_with('2'));
    let header = |n: &str| head.lines().find_map(|l| l.strip_prefix(n)).map(|v| v.trim().to_string());
    if header("transfer-encoding:").is_some_and(|v| v.contains("chunked")) {
        let (mut out, mut rest) = (Vec::new(), body);
        loop {
            let Some(i) = rest.windows(2).position(|w| w == b"\r\n") else { break };
            let Ok(n) = usize::from_str_radix(String::from_utf8_lossy(&rest[..i]).split(';').next().unwrap_or("").trim(), 16) else { break };
            if n == 0 { return Some((ok, out)) }
            if rest.len() < i + 2 + n + 2 { break }
            out.extend_from_slice(&rest[i + 2..i + 2 + n]);
            rest = &rest[i + 2 + n + 2..];
        }
        return eof.then_some((ok, out));
    }
    match header("content-length:").and_then(|v| v.parse::<usize>().ok()) {
        Some(n) if body.len() >= n => Some((ok, body[..n].to_vec())),
        _ => eof.then(|| (ok, body.to_vec())),
    }
}

/// The phone's champion-select view: only in ChampSelect. While I have an open ban/pick, also the champions I may choose
/// (fetched again only when the open action changes, so the list is not re-read on every timer event).
async fn champ_view(lf: &Lockfile, phase: &Phase, raw: Option<&Value>, prev: &Option<crate::Champ>) -> Option<crate::Champ> {
    if *phase != Phase::ChampSelect { return None }
    let mut c = crate::champ::parse(raw?)?;
    if let Some(t) = &c.turn {
        match prev.as_ref().and_then(|p| p.turn.as_ref().map(|pt| (pt.action_id, &p.avail))) {
            Some((id, avail)) if id == t.action_id && !avail.is_empty() => c.avail = avail.clone(),
            _ => c.avail = get(lf, if t.kind == "ban" { BANNABLE_URI } else { PICKABLE_URI }).await.ok().flatten()
                .and_then(|v| v.as_array().map(|a| a.iter().filter_map(Value::as_i64).collect())).unwrap_or_default(),
        }
    }
    Some(c)
}

/// Connect, subscribe, then read the current state (subscribe first so no change is missed) and
/// follow events. Returns when the client closes or errors; `set` gets every changed snapshot.
pub async fn watch(lf: &Lockfile, mut set: impl FnMut(Snapshot)) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let mut req = format!("ws://127.0.0.1:{}/", lf.port).into_client_request()?;
    req.headers_mut().insert("Authorization", lf.auth().parse()?);
    let (mut ws, _) = tokio_tungstenite::client_async(req, open(lf).await?).await?;
    for ev in ["lol-gameflow_v1_gameflow-phase", "lol-matchmaking_v1_ready-check", "lol-champ-select_v1_session"] {
        ws.send(Message::text(format!("[5,\"OnJsonApiEvent_{ev}\"]"))).await?;
    }
    let mut snap = Snapshot { running: true, ..Default::default() };
    // A failed initial read is not fatal: the subscribed events still deliver the state.
    if let Some(p) = get(lf, PHASE_URI).await.ok().flatten().as_ref().and_then(Value::as_str) {
        snap.phase = Phase::parse(p);
    }
    if snap.phase == Phase::ReadyCheck {
        snap.ready = get(lf, READY_URI).await.ok().flatten().as_ref().and_then(ready_from);
    }
    snap.names = get(lf, NAMES_URI).await.ok().flatten().map(|v| crate::champ::names(&v)).unwrap_or_default();
    let mut champ_raw: Option<Value> = if snap.phase == Phase::ChampSelect { get(lf, CHAMP_URI).await.ok().flatten() } else { None };
    snap.champ = champ_view(lf, &snap.phase, champ_raw.as_ref(), &None).await;
    set(snap.clone());
    // Ready-check events can arrive before or after the phase event: keep the latest, show it only in ReadyCheck.
    let mut ready = snap.ready.clone();
    while let Some(m) = ws.next().await {
        let Message::Text(t) = m? else { continue };
        // `[8, "OnJsonApiEvent_...", {"data":..., "eventType":"Update", "uri":"..."}]`
        let Ok(Value::Array(a)) = serde_json::from_str::<Value>(&t) else { continue };
        let Some(ev) = a.get(2) else { continue };
        match ev["uri"].as_str() {
            Some(PHASE_URI) => {
                snap.phase = Phase::parse(ev["data"].as_str().unwrap_or("None"));
                if snap.phase == Phase::ReadyCheck && ready.is_none() {
                    ready = get(lf, READY_URI).await.ok().flatten().as_ref().and_then(ready_from);
                }
            }
            Some(READY_URI) => ready = ready_from(&ev["data"]),
            Some(CHAMP_URI) => champ_raw = if ev["eventType"] == "Delete" { None } else { Some(ev["data"].clone()) },
            _ => continue,
        }
        if snap.phase == Phase::ChampSelect && champ_raw.is_none() { champ_raw = get(lf, CHAMP_URI).await.ok().flatten(); }
        snap.champ = champ_view(lf, &snap.phase, champ_raw.as_ref(), &snap.champ).await;
        snap.ready = if snap.phase == Phase::ReadyCheck { ready.clone() } else { None };
        set(snap.clone());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_lockfile() {
        let l = Lockfile::parse("LeagueClient:4242:53211:s3cr3t-pw:https\n").unwrap();
        assert_eq!((l.port, l.password.as_str(), l.https), (53211, "s3cr3t-pw", true));
        assert!(!Lockfile::parse("a:1:2:pw:http").unwrap().https);
        for bad in ["", "a:b:c", "a:1:xx:pw:https", "a:1:0:pw:https", "a:1:2::https", "a:1:2:pw:https:extra"] {
            assert!(Lockfile::parse(bad).is_none(), "{bad}");
        }
        assert_eq!(l.auth(), "Basic cmlvdDpzM2NyM3QtcHc=");
    }

    #[test]
    fn parses_http_responses_incrementally() {
        let full = b"HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n\"Lobby\"abc";
        assert!(parse_http(&full[..full.len() - 3], false).is_none(), "body not complete yet");
        assert_eq!(parse_http(full, false), Some((true, b"\"Lobby\"abc".to_vec())));
        let chunked = b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\n\"Lo\r\n4\r\nbby\"\r\n0\r\n\r\n";
        assert_eq!(parse_http(chunked, false), Some((true, b"\"Lobby\"".to_vec())));
        assert!(parse_http(&chunked[..chunked.len() - 8], false).is_none());
        assert_eq!(parse_http(b"HTTP/1.1 404 Not Found\r\n\r\nnope", true), Some((false, b"nope".to_vec())));
        assert!(parse_http(b"HTTP/1.1 200 OK\r\nHost: x", true).is_none());
    }

    #[test]
    fn phases_round_trip() {
        for p in ["None", "Lobby", "Matchmaking", "ReadyCheck", "ChampSelect", "GameStart", "InProgress", "Reconnect", "WaitingForStats", "PreEndOfGame", "EndOfGame", "TerminatedInError"] {
            assert_eq!(Phase::parse(p).as_str(), p);
        }
    }
}
