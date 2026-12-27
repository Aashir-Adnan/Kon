//! One phone connection: handshake, then route envelopes to modules and module output back.
use crate::{app::Companion, transport::Io};
use protocol::{read_msg, ready_msg, server_auth, unwrap, wrap, write_msg, Accepted};
use serde_json::{json, Value};
use std::{collections::HashMap, sync::{Arc, Mutex}, time::{Duration, Instant}};
use tokio::{io::split, sync::mpsc, task::JoinSet, time::timeout};

/// Unauthenticated connections allowed at once on network transports (each lives <= 10 s).
const MAX_PENDING: usize = 8;

/// Encryption is mandatory everywhere except Bluetooth, which still accepts v0.4.x phones' legacy
/// handshake (short range; see docs/protocol.md and .claude/knowledge/security.md).
pub fn requires_secure(transport: &str) -> bool {
    transport != "bluetooth"
}

pub async fn run(app: Arc<Companion>, io: Io, label: String, transport: &'static str) {
    let src = crate::lockout::source_key(&label);
    if !app.lockout.allowed(&src, std::time::Instant::now()) {
        app.event(transport, &format!("{label} refused: locked out after repeated failed handshakes"));
        return;
    }
    let pending = app.pending.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
    if pending >= MAX_PENDING && requires_secure(transport) {
        app.pending.fetch_sub(1, std::sync::atomic::Ordering::SeqCst);
        app.event(transport, &format!("{label} refused: too many handshakes in progress"));
        return;
    }
    app.event(transport, &format!("connection from {label}, starting handshake"));
    match session(&app, io, &label, transport, &src).await {
        Ok(()) => app.event(transport, &format!("{label} disconnected")),
        Err(e) => app.event(transport, &format!("{label} ended: {e}")),
    }
}

async fn session(app: &Arc<Companion>, mut io: Io, label: &str, transport: &'static str, src: &str) -> anyhow::Result<()> {
    let pairs = app.store.secrets();
    let secrets: Vec<Vec<u8>> = pairs.iter().map(|p| p.1.clone()).collect();
    // wrong/missing auth: close without detail
    let auth = timeout(Duration::from_secs(10), server_auth(&mut io, &secrets, requires_secure(transport))).await;
    app.pending.fetch_sub(1, std::sync::atomic::Ordering::SeqCst);
    let Accepted { idx, legacy_mac, channel } = match auth {
        Ok(Ok(a)) => a,
        r => {
            // a dropped link mid-handshake (Io) is not an attempt; wrong auth, garbage and stalling are
            if !matches!(r, Ok(Err(protocol::Error::Io(_)))) {
                app.lockout.failed(src, std::time::Instant::now());
            }
            return Err(match r {
                Err(_) => anyhow::anyhow!("auth timeout"),
                Ok(Err(e)) => e.into(),
                Ok(Ok(_)) => unreachable!(),
            });
        }
    };
    app.lockout.succeeded(src);
    let secure = channel.is_some();
    let (mut seal, mut open) = channel.map_or((None, None), |(s, o)| (Some(s), Some(o)));
    let mut forgotten = app.forgotten(); // subscribe before auth so a Forget during the handshake is seen
    let (mut rd, mut wr) = split(io);
    let phone_id = pairs[idx].0.clone();
    app.store.mark_authed(&phone_id)?;

    let mods = app.registry.all();
    let names: Vec<&str> = mods.iter().map(|m| m.name()).collect();
    let status: serde_json::Map<String, Value> = mods.iter().map(|m| (m.name().to_string(), json!({"status":m.status()}))).collect();
    write_msg(&mut wr, &ready_msg(legacy_mac.as_deref(), &names, Value::Object(status), &app.version), seal.as_mut()).await?;
    app.event(transport, &format!("handshake ok with {label} ({})", if secure { "encrypted" } else { "legacy, unencrypted" }));
    app.phone_connected(&phone_id, transport, true);

    // Commands waiting for their module's `result` ((module, id) -> command, when): logged once it arrives.
    let open_cmds: Arc<Mutex<HashMap<(String, String), (String, Instant)>>> = Default::default();
    // Single writer task; every sender goes through `out` (module output) or `ctl` so frames never interleave.
    // `ctl` (acks, pongs, refusals) goes first: on Bluetooth `out` can hold megabytes of pictures, and the phone
    // times commands out on the ack. Unbounded so the read loop never waits; it holds one small frame per phone frame.
    let (out, mut out_rx) = mpsc::channel::<Value>(256);
    let (ctl, mut ctl_rx) = mpsc::unbounded_channel::<Value>();
    let (app_w, phone_w, open_w) = (app.clone(), phone_id.clone(), open_cmds.clone());
    let writer = tokio::spawn(async move {
        loop {
            let m = tokio::select! {
                biased;
                Some(m) = ctl_rx.recv() => m,
                m = out_rx.recv() => match m { Some(m) => m, None => break },
            };
            if m["type"] == "result" {
                let (module, id) = (m["module"].as_str().unwrap_or_default(), m["id"].as_str().unwrap_or_default());
                if let Some((cmd, at)) = open_w.lock().unwrap().remove(&(module.to_string(), id.to_string())) {
                    let code = (m["ok"] != true).then(|| m["code"].as_str().unwrap_or("failed"));
                    app_w.command_done(&phone_w, transport, module, &cmd, code, Some(at.elapsed().as_millis()));
                }
            }
            match write_msg(&mut wr, &m, seal.as_mut()).await {
                Ok(()) => {}
                Err(protocol::Error::TooLarge(n)) => {
                    // e.g. a sound.image over 1 MiB: fail that command instead of the connection
                    tracing::warn!("dropping {n}-byte frame");
                    if m["type"] == "result" {
                        let r = wrap(m["module"].as_str().unwrap_or("core"), json!({"type":"result","id":m["id"],"ok":false,"code":"payload-too-large"}));
                        if write_msg(&mut wr, &r, seal.as_mut()).await.is_err() { break }
                    }
                }
                Err(_) => break,
            }
        }
    });

    let mut tasks = JoinSet::new();
    let mut to_mod: HashMap<&'static str, mpsc::Sender<Value>> = HashMap::new();
    for m in mods {
        let name = m.name();
        let (tx, rx) = mpsc::channel(64);
        let (mtx, mut mrx) = mpsc::channel::<Value>(256);
        m.attach(rx, mtx);
        to_mod.insert(name, tx);
        let o = out.clone();
        tasks.spawn(async move {
            while let Some(v) = mrx.recv().await {
                if o.send(wrap(name, v)).await.is_err() { break }
            }
        });
        let (o, mut w) = (out.clone(), m.watch());
        tasks.spawn(async move {
            while w.changed().await.is_ok() {
                let s = *w.borrow_and_update();
                if o.send(wrap("core", json!({"type":"status", name: {"status":s}}))).await.is_err() { break }
            }
        });
    }

    let res = loop {
        // (read_msg is not cancel-safe, but when `forgotten` wins we never read again)
        let msg = tokio::select! {
            m = read_msg(&mut rd, open.as_mut()) => match m {
                Ok(m) => m,
                Err(e) => break Err(e.into()),
            },
            f = forgotten.recv() => match f {
                Ok(id) if id != phone_id => continue,
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => continue,
                _ => break Err(anyhow::anyhow!("phone was forgotten")),
            },
        };
        let (module, mut payload) = unwrap(msg);
        // At-least-once delivery from the phone across a transport switch: ack every `mid`, run each once.
        if let Some(mid) = payload.as_object_mut().and_then(|o| o.remove("mid")) {
            let _ = ctl.send(wrap("core", json!({"type":"ack","mid":mid})));
            if module != "core" && app.seen_before(&phone_id, &mid.to_string()) {
                continue;
            }
        }
        match module.as_str() {
            "core" if payload["type"] == "ping" => {
                let _ = ctl.send(wrap("core", json!({"type":"pong"})));
            }
            "core" => {}
            m => match to_mod.get(m) {
                Some(tx) => {
                    let cmd = (payload["type"] == "command").then(|| payload["command"].as_str().unwrap_or("?").to_string());
                    let id = payload["id"].as_str().map(str::to_string);
                    if let Some(c) = &cmd {
                        if matches!(c.as_str(), "sound.press" | "sound.play") { app.note_press() }
                        match &id {
                            Some(id) => track(app, &phone_id, transport, &open_cmds, m, id, c),
                            None => app.command_done(&phone_id, transport, m, c, None, None), // no id: no result to wait for (older phones)
                        }
                    }
                    // Never wait on one module here: this loop also carries every other module's commands and the
                    // acks, so a slow one (Windows media calls) must not stall the rest. Refuse instead.
                    if let Err(e) = tx.try_send(payload) {
                        let code = if matches!(e, mpsc::error::TrySendError::Full(_)) { "busy" } else { "unavailable" };
                        match (&cmd, id) {
                            (Some(_), Some(id)) => { let _ = ctl.send(wrap(m, json!({"type":"result","id":id,"ok":false,"code":code}))); }
                            (Some(c), None) => app.command_done(&phone_id, transport, m, c, Some(code), None),
                            _ => {}
                        }
                    }
                }
                None => tracing::debug!("ignoring unknown module {m:?}"),
            },
        }
    };
    drop(to_mod); // closes module sessions (SoundDeck upstream releases held presses)
    tasks.abort_all();
    drop(out);
    drop(ctl);
    let _ = writer.await;
    app.phone_connected(&phone_id, transport, false);
    res
}

/// Remember a command until its `result`; ones that never got one (module gone quiet) are logged as "no-result".
fn track(app: &Companion, phone: &str, transport: &'static str, open: &Mutex<HashMap<(String, String), (String, Instant)>>, module: &str, id: &str, cmd: &str) {
    let mut o = open.lock().unwrap();
    let stale: Vec<_> = o.iter().filter(|(_, (_, t))| t.elapsed() > Duration::from_secs(10)).map(|(k, _)| k.clone()).collect();
    for k in stale {
        if let Some((c, _)) = o.remove(&k) {
            app.command_done(phone, transport, &k.0, &c, Some("no-result"), None);
        }
    }
    if o.len() < 512 {
        o.insert((module.to_string(), id.to_string()), (cmd.to_string(), Instant::now()));
    }
}
