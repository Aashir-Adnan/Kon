//! Champion select, read from the LCU session (`/lol-champ-select/v1/session`). Compact on purpose: it is what the phone draws.
//! Normal draft: phase, countdown, my current ban/pick action, picks and bans. ARAM (`benchEnabled`): my champion, the team, the bench, rerolls.
use serde_json::{json, Value};

/// The local player's own action that is open right now (a ban or a pick), the only thing the phone may act on.
#[derive(Clone, Debug, PartialEq)]
pub struct Turn {
    pub action_id: i64,
    pub kind: String, // "ban" | "pick"
    pub champion: i64, // hovered, 0 = none
}

/// A swap with a teammate (ARAM trade or a draft pick swap) as the session lists it. `state` is the client's:
/// AVAILABLE (I may request it), SENT (I asked, pending), RECEIVED (they asked me), BUSY, INVALID. `cell` is the other player.
#[derive(Clone, Debug, PartialEq)]
pub struct Trade { pub id: i64, pub cell: i64, pub state: String }

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Champ {
    pub aram: bool,
    /// PLANNING | BAN_PICK | FINALIZATION | GAME_STARTING ... as the client names it (lower-cased on the wire).
    pub phase: String,
    pub timer_s: i64,
    pub me: i64, // my hovered/locked champion, 0 = none
    pub turn: Option<Turn>,
    /// (cell id, champion id) for my team, in cell order; 0 = not picked yet.
    pub mine: Vec<(i64, i64)>,
    pub theirs: Vec<i64>,
    pub bans_mine: Vec<i64>,
    pub bans_theirs: Vec<i64>,
    pub bench: Vec<i64>,
    pub rerolls: i64,
    pub trades: Vec<Trade>,
    /// Champions I can choose in my open action (pickable for a pick, bannable for a ban). Filled by the caller.
    pub avail: Vec<i64>,
}

fn ids(v: &Value) -> Vec<i64> {
    v.as_array().map(|a| a.iter().filter_map(Value::as_i64).filter(|i| *i > 0).collect()).unwrap_or_default()
}

/// Parse a champ-select session. None when the payload is not a session (e.g. an error object).
pub fn parse(v: &Value) -> Option<Champ> {
    let cell = v["localPlayerCellId"].as_i64()?;
    let team = |k: &str| v[k].as_array().cloned().unwrap_or_default();
    let mine: Vec<(i64, i64)> = team("myTeam").iter().map(|p| (p["cellId"].as_i64().unwrap_or(-1), p["championId"].as_i64().filter(|c| *c > 0).or(p["championPickIntent"].as_i64()).unwrap_or(0).max(0))).collect();
    let me = mine.iter().find(|(c, _)| *c == cell).map(|(_, c)| *c).unwrap_or(0);
    let turn = v["actions"].as_array().into_iter().flatten().flat_map(|g| g.as_array().into_iter().flatten()).find(|a| {
        a["actorCellId"].as_i64() == Some(cell) && a["isInProgress"].as_bool() == Some(true) && a["completed"].as_bool() != Some(true) && matches!(a["type"].as_str(), Some("ban") | Some("pick"))
    }).map(|a| Turn { action_id: a["id"].as_i64().unwrap_or(-1), kind: a["type"].as_str().unwrap_or("pick").into(), champion: a["championId"].as_i64().unwrap_or(0).max(0) });
    Some(Champ {
        aram: v["benchEnabled"].as_bool() == Some(true),
        phase: v["timer"]["phase"].as_str().unwrap_or("").to_lowercase(),
        timer_s: (v["timer"]["adjustedTimeLeftInPhase"].as_f64().unwrap_or(0.0) / 1000.0).round().max(0.0) as i64,
        me,
        turn,
        mine,
        theirs: team("theirTeam").iter().filter_map(|p| p["championId"].as_i64()).filter(|c| *c > 0).collect(),
        bans_mine: ids(&v["bans"]["myTeamBans"]),
        bans_theirs: ids(&v["bans"]["theirTeamBans"]),
        bench: v["benchChampions"].as_array().map(|a| a.iter().filter_map(|b| b["championId"].as_i64()).filter(|c| *c > 0).collect()).unwrap_or_default(),
        rerolls: v["rerollsRemaining"].as_i64().unwrap_or(0),
        trades: v["trades"].as_array().into_iter().flatten().filter_map(|t| Some(Trade { id: t["id"].as_i64()?, cell: t["cellId"].as_i64()?, state: t["state"].as_str()?.to_lowercase() })).collect(),
        avail: vec![],
    })
}

/// The `champ` object inside the phone's `state` message. Capped: lists are short by nature (<=10 players, <=10 bans, bench <=10, avail <=200 ids).
pub fn wire(c: &Champ) -> Value {
    json!({
        "mode": if c.aram { "aram" } else { "draft" }, "phase": c.phase, "timer": c.timer_s, "me": c.me,
        "turn": c.turn.as_ref().map(|t| json!({"action": t.action_id, "kind": t.kind, "champion": t.champion})),
        "mine": c.mine.iter().map(|(cell, ch)| json!([cell, ch])).collect::<Vec<_>>(),
        "theirs": c.theirs, "bansMine": c.bans_mine, "bansTheirs": c.bans_theirs,
        "bench": c.bench, "rerolls": c.rerolls, "trades": c.trades.iter().map(|t| json!([t.id, t.cell, t.state])).collect::<Vec<_>>(), "avail": c.avail.iter().take(200).collect::<Vec<_>>(),
    })
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum TradeOp { Request, Accept, Decline, Cancel }

/// What the phone may ask for. Only ids travel; the PC finds the action/trade in the live session itself.
#[derive(Clone, Debug, PartialEq)]
pub enum Write { Hover(i64), Lock, Swap(i64), Reroll, Trade(i64, TradeOp) }

const BASE: &str = "/lol-champ-select/v1/session";

/// Check a phone request against the live session and build the one call it allows: (method, path, JSON body).
/// Err(code) = refused here, nothing is sent: `not-your-turn`, `not-available`, `nothing-hovered`, `not-on-bench`, `no-reroll`, `no-such-trade`.
pub fn plan(c: &Champ, w: &Write) -> Result<(&'static str, String, Option<String>), &'static str> {
    match w {
        Write::Hover(ch) => {
            let t = c.turn.as_ref().ok_or("not-your-turn")?;
            if !c.avail.contains(ch) { return Err("not-available") }
            Ok(("PATCH", format!("{BASE}/actions/{}", t.action_id), Some(json!({"championId": ch}).to_string())))
        }
        Write::Lock => {
            let t = c.turn.as_ref().ok_or("not-your-turn")?;
            if t.champion <= 0 { return Err("nothing-hovered") }
            Ok(("POST", format!("{BASE}/actions/{}/complete", t.action_id), None))
        }
        Write::Swap(ch) => if c.aram && c.bench.contains(ch) { Ok(("POST", format!("{BASE}/bench/swap/{ch}"), None)) } else { Err("not-on-bench") },
        Write::Reroll => if c.aram && c.rerolls > 0 { Ok(("POST", format!("{BASE}/my-selection/reroll"), None)) } else { Err("no-reroll") },
        Write::Trade(id, op) => {
            let (want, verb) = match op { TradeOp::Request => ("available", "request"), TradeOp::Accept => ("received", "accept"), TradeOp::Decline => ("received", "decline"), TradeOp::Cancel => ("sent", "cancel") };
            if !c.trades.iter().any(|t| t.id == *id && t.state == want) { return Err("no-such-trade") }
            Ok(("POST", format!("{BASE}/trades/{id}/{verb}"), None))
        }
    }
}

/// `champion-summary.json` -> id -> name (skips the "None" entry with id -1).
pub fn names(v: &Value) -> Vec<(i64, String)> {
    v.as_array().into_iter().flatten().filter_map(|c| Some((c["id"].as_i64().filter(|i| *i > 0)?, c["name"].as_str()?.chars().take(24).collect()))).collect()
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Shape of a real normal-draft session mid ban phase (trimmed): my cell 2, my ban in progress.
    pub(crate) fn draft_ban() -> Value {
        json!({"localPlayerCellId":2,"benchEnabled":false,"benchChampions":[],"rerollsRemaining":0,
          "timer":{"phase":"BAN_PICK","adjustedTimeLeftInPhase":27400,"isInfinite":false},
          "bans":{"myTeamBans":[238],"theirTeamBans":[],"numBans":10},
          "myTeam":[{"cellId":0,"championId":0,"championPickIntent":0},{"cellId":1,"championId":0,"championPickIntent":0},{"cellId":2,"championId":0,"championPickIntent":103},{"cellId":3,"championId":0},{"cellId":4,"championId":0}],
          "theirTeam":[{"cellId":5,"championId":0},{"cellId":6,"championId":0}],
          "actions":[[{"id":0,"actorCellId":0,"championId":238,"completed":true,"isInProgress":false,"type":"ban"},{"id":1,"actorCellId":2,"championId":0,"completed":false,"isInProgress":true,"type":"ban"}],
                     [{"id":10,"actorCellId":2,"championId":0,"completed":false,"isInProgress":false,"type":"pick"}]]})
    }

    pub(crate) fn aram() -> Value {
        json!({"localPlayerCellId":1,"benchEnabled":true,"rerollsRemaining":2,
          "benchChampions":[{"championId":11},{"championId":22},{"championId":99}],
          "timer":{"phase":"BAN_PICK","adjustedTimeLeftInPhase":18000},"bans":{"myTeamBans":[],"theirTeamBans":[]},
          "myTeam":[{"cellId":0,"championId":51},{"cellId":1,"championId":103}],"theirTeam":[{"cellId":5,"championId":0}],"actions":[]})
    }

    #[test]
    fn draft_session_gives_my_open_ban_and_the_bans() {
        let c = parse(&draft_ban()).unwrap();
        assert!(!c.aram);
        assert_eq!((c.phase.as_str(), c.timer_s, c.me), ("ban_pick", 27, 103)); // pick intent counts as my hover
        assert_eq!(c.turn, Some(Turn { action_id: 1, kind: "ban".into(), champion: 0 }));
        assert_eq!(c.bans_mine, vec![238]);
        assert_eq!(c.mine.len(), 5);
    }

    #[test]
    fn no_open_action_for_me_means_no_turn() {
        let mut v = draft_ban();
        v["actions"][0][1]["isInProgress"] = json!(false); // someone else's / not yet
        assert!(parse(&v).unwrap().turn.is_none());
        v["actions"][0][1]["isInProgress"] = json!(true);
        v["actions"][0][1]["actorCellId"] = json!(4); // another player's action in progress
        assert!(parse(&v).unwrap().turn.is_none());
    }

    #[test]
    fn aram_session_gives_bench_team_and_rerolls() {
        let c = parse(&aram()).unwrap();
        assert!(c.aram && c.turn.is_none());
        assert_eq!((c.me, c.rerolls, c.bench.clone()), (103, 2, vec![11, 22, 99]));
        assert_eq!(wire(&c)["mode"], "aram");
    }

    #[test]
    fn non_sessions_and_names() {
        assert!(parse(&json!({"errorCode":"RPC_ERROR","httpStatus":404})).is_none());
        let n = names(&json!([{"id":-1,"name":"None"},{"id":1,"name":"Annie"},{"id":103,"name":"Ahri"}]));
        assert_eq!(n, vec![(1, "Annie".to_string()), (103, "Ahri".to_string())]);
    }

    #[test]
    fn writes_are_checked_against_the_live_session() {
        let mut c = parse(&draft_ban()).unwrap();
        c.avail = vec![1, 103];
        // hover: only my open action, only an available champion
        assert_eq!(plan(&c, &Write::Hover(103)), Ok(("PATCH", "/lol-champ-select/v1/session/actions/1".into(), Some(r#"{"championId":103}"#.into()))));
        assert_eq!(plan(&c, &Write::Hover(238)), Err("not-available"));
        assert_eq!(plan(&c, &Write::Lock), Err("nothing-hovered"));
        c.turn.as_mut().unwrap().champion = 103;
        assert_eq!(plan(&c, &Write::Lock), Ok(("POST", "/lol-champ-select/v1/session/actions/1/complete".into(), None)));
        c.turn = None; // not my turn (wrong cell / not in progress)
        assert_eq!(plan(&c, &Write::Hover(103)), Err("not-your-turn"));
        assert_eq!(plan(&c, &Write::Lock), Err("not-your-turn"));
        // ARAM swaps
        let mut a = parse(&aram()).unwrap();
        assert_eq!(plan(&a, &Write::Swap(22)), Ok(("POST", "/lol-champ-select/v1/session/bench/swap/22".into(), None)));
        assert_eq!(plan(&a, &Write::Swap(5)), Err("not-on-bench"));
        assert_eq!(plan(&a, &Write::Reroll), Ok(("POST", "/lol-champ-select/v1/session/my-selection/reroll".into(), None)));
        a.rerolls = 0;
        assert_eq!(plan(&a, &Write::Reroll), Err("no-reroll"));
        assert_eq!(plan(&c, &Write::Swap(22)), Err("not-on-bench")); // draft has no bench
        // trades: each op needs the trade in the right state
        a.trades = vec![Trade { id: 7, cell: 3, state: "available".into() }, Trade { id: 8, cell: 4, state: "received".into() }, Trade { id: 9, cell: 2, state: "sent".into() }];
        assert!(plan(&a, &Write::Trade(7, TradeOp::Request)).is_ok());
        assert_eq!(plan(&a, &Write::Trade(7, TradeOp::Accept)), Err("no-such-trade"));
        assert_eq!(plan(&a, &Write::Trade(8, TradeOp::Accept)).unwrap().1, "/lol-champ-select/v1/session/trades/8/accept");
        assert_eq!(plan(&a, &Write::Trade(8, TradeOp::Decline)).unwrap().1, "/lol-champ-select/v1/session/trades/8/decline");
        assert_eq!(plan(&a, &Write::Trade(9, TradeOp::Cancel)).unwrap().1, "/lol-champ-select/v1/session/trades/9/cancel");
        assert_eq!(plan(&a, &Write::Trade(99, TradeOp::Cancel)), Err("no-such-trade"));
    }

    #[test]
    fn trades_are_read_from_the_session() {
        let mut v = aram();
        v["trades"] = json!([{"cellId":3,"id":101,"state":"AVAILABLE"},{"cellId":4,"id":102,"state":"RECEIVED"}]);
        let c = parse(&v).unwrap();
        assert_eq!(c.trades, vec![Trade { id: 101, cell: 3, state: "available".into() }, Trade { id: 102, cell: 4, state: "received".into() }]);
        assert_eq!(wire(&c)["trades"][1], json!([102, 4, "received"]));
    }
}
