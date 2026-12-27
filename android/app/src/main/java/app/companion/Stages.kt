package app.companion

/** The connection stages shown as a checklist (see ui/Checklist.kt). Order = the order they must succeed. */
enum class Stage { Bluetooth, Permission, Computer, SecureLink }
enum class StageStatus { Ok, Now, Bad, Dim }
enum class Fix { TurnOnBluetooth, GrantPermission, Retry, PairAgain }
/** Why the PC was not reached over Bluetooth, from the transport's error ([app.companion.transport.BtErrors.describe]). */
enum class PcWhy { OutOfRange, AppNotRunning, Other }
data class StageRow(val stage: Stage, val status: StageStatus, val reason: String? = null, val fix: Fix? = null, val detail: String? = null, val why: PcWhy? = null)

/** A connect timeout means nothing answered (out of range, PC Bluetooth off); SDP/refused/closed means the PC is there without Kön listening. */
fun pcWhy(detail: String?): PcWhy {
    val d = detail?.lowercase() ?: return PcWhy.Other
    return when {
        "timed out" in d || "host is down" in d -> PcWhy.OutOfRange
        "sdp" in d || "service not found" in d || "refused" in d || "is the pc app listening" in d -> PcWhy.AppNotRunning
        else -> PcWhy.Other
    }
}

/**
 * Pure mapping from what the phone knows to the checklist rows (unit-tested).
 * System checks win over link state: if Bluetooth is off or not allowed, nothing below them can be true.
 * [btRequired] is false when the link goes over USB/TCP, which makes the first two stages pass.
 */
fun buildChecklist(pc: String, btRequired: Boolean, btEnabled: Boolean, permGranted: Boolean, link: LinkState): List<StageRow> {
    var at = Stage.entries.size // index of the first non-passing stage; size = all passed
    var status = StageStatus.Ok
    var reason: String? = null; var fix: Fix? = null; var detail: String? = null; var why: PcWhy? = null
    fun stop(s: Stage, st: StageStatus, r: String? = null, f: Fix? = null, d: String? = null) { at = s.ordinal; status = st; reason = r; fix = f; detail = d }
    when {
        btRequired && !btEnabled -> stop(Stage.Bluetooth, StageStatus.Bad, "Bluetooth is off", Fix.TurnOnBluetooth)
        btRequired && !permGranted -> stop(Stage.Permission, StageStatus.Bad, "Nearby devices not allowed", Fix.GrantPermission)
        link is LinkState.Connecting -> stop(link.stage, StageStatus.Now)
        link is LinkState.Failed -> when (link.stage) {
            Stage.SecureLink -> if (link.repair) stop(Stage.SecureLink, StageStatus.Bad, "Pairing no longer valid", Fix.PairAgain, link.detail)
                else stop(Stage.SecureLink, StageStatus.Bad, "Secure link failed", Fix.Retry, link.detail)
            else -> { why = pcWhy(link.detail); stop(Stage.Computer, StageStatus.Bad, when (why) {
                PcWhy.OutOfRange -> "$pc not in range"
                PcWhy.AppNotRunning -> "Kön not running on $pc"
                else -> "$pc not found"
            }, Fix.Retry, link.detail) }
        }
        link is LinkState.Connected -> {} // Sound Deck Studio is optional: its state never gates the link (each page shows its own idle screen)
        else -> stop(Stage.Computer, StageStatus.Now)
    }
    return Stage.entries.map { s ->
        when {
            s.ordinal < at -> StageRow(s, StageStatus.Ok)
            s.ordinal == at -> StageRow(s, status, reason, fix, detail, why)
            else -> StageRow(s, StageStatus.Dim)
        }
    }
}
