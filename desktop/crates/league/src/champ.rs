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
        "bench": c.bench, "rerolls": c.rerolls, "avail": c.avail.iter().take(200).collect::<Vec<_>>(),
    })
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
}
