// All desktop UI text, one place. Grouped per component; functions take the dynamic parts.
const T = {
  app: "Kön",
  bt: {
    ready: "Bluetooth ready", off: "Bluetooth is off", offHint: "Turn Bluetooth on", noAdapter: "No Bluetooth adapter",
    unsupported: "Not supported here", error: "Bluetooth error", wait: "Starting…",
    log: "Bluetooth log", logEmpty: "No Bluetooth events yet.", lastError: (e) => "Last error: " + e, copy: "Copy log", openLogs: "Open log folder", checkAgain: "Check again",
  },
  sd: {
    name: "Sound Deck Studio · optional", connected: "Connected", disabled: "External control is off", notRunning: "Not running",
    path: "Settings ▸ External control", replay: "Replay", aria: (s) => `Sound Deck Studio (optional): ${s}`,
  },
  // the newest command a phone sent (UiState.phones[].lastCommand) and the PC-side media prerequisite (UiState.media)
  cmd: {
    ok: "ok", aria: (c, r) => `Last command: ${c}, ${r}`,
    code: {
      unavailable: "Sound Deck Studio not connected", "no-media-session": "nothing is playing", "refused-by-player": "the player refused",
      busy: "PC busy", "no-result": "no answer", "not-found": "sound not found", unsupported: "needs Windows", "unknown-command": "unknown command", failed: "failed",
    },
  },
  media: {
    connected: "Media controls: play something in any app that shows in Windows’ media overlay (Spotify, a browser…)",
    unavailable: "Media controls need Windows",
  },
  ago: { never: "never", now: "just now", min: (m) => `${m} min ago`, h: (h) => `${h} h ago`, d: (d) => `${d} d ago` },
  chain: {
    aria: "Connection steps",
    steps: { adapter: "Bluetooth adapter", wifi: "Wi-Fi", listen: "Listening", phone: "Phone", secure: "Secure link", sd: "Sound Deck Studio (optional)" },
    state: { ok: "ok", fail: "failed", pend: "waiting", idle: "not started" },
    fail: {
      off: "Bluetooth is off", "no-adapter": "No Bluetooth adapter", unsupported: "Bluetooth not supported",
      listen: "Couldn’t start Bluetooth service", secure: "Phone code didn’t match",
    },
  },
  act: { firewall: "Allow", netsettings: "Settings", bts: "Open Bluetooth settings", log: "Open log folder", retry: "Retry", pair: "Show pairing code", again: "Pair again", guide: "Show me how", details: "Details" },
  pop: {
    usb: "USB isn’t available yet. Use Bluetooth for now.",
    sdOk: "Sound Deck Studio is connected. Pads on your phone will play.",
    sdOff: "Optional. Sound Deck Studio is running, but External control is off. Turn it on to use the soundboard page; everything else works without it.",
    sdDown: "Optional. Start Sound Deck Studio on this PC to use the soundboard page; everything else works without it.",
    adapter: {
      ok: "Bluetooth is on. Phones can find this PC.", pend: "Starting Bluetooth…",
      off: "Bluetooth is switched off, so phones can’t find this PC. Turn it on.",
      "no-adapter": "This PC has no Bluetooth adapter, so phones can’t pair over Bluetooth.",
      unsupported: "Bluetooth isn’t supported on this system.",
      wifi: "Bluetooth isn’t ready, but phones can reach this PC over Wi-Fi.",
    },
    listen: { ok: "Kön is advertising its service, so your phone can connect.", fail: "Kön couldn’t start its Bluetooth service. The log has the details." },
    phone: { ok: "A phone is connected.", pend: "Waiting for a phone. Open Kön on it and scan the code." },
    secure: { ok: "The link is encrypted and the phone is verified.", fail: "The phone’s code didn’t match this PC. Pair it again." },
        waiting: "Waiting for the earlier steps.",
  },
  // Wi-Fi link + which transport carries each phone (UiState.transports["wifi"], .firewall, phones[].via)
  links: {
    aria: "Links", bt: "Bluetooth", wifi: "Wi-Fi", via: { wifi: "on Wi-Fi", bluetooth: "on Bluetooth" }, on: (v) => `Connected ${v}`, offline: (a) => `Offline · last seen ${a}`,
    btState: { ready: "Ready", off: "Off", "no-adapter": "No adapter", unsupported: "Not supported", error: "Error", wait: "Starting…" },
  },
  wifi: {
    ready: "Advertised", noAdvert: "Not advertised", off: "Off", noNet: "No network", error: "Error", wait: "Starting…",
    offHint: "Starts when a phone is paired", noNetHint: "This PC isn’t on a network",
    detail: (pc, addr) => `${pc} · ${addr}`,
  },
  // short line in the failline; the long one is its tooltip
  firewall: {
    "no-rule": "Firewall will block Wi-Fi", blocked: "Firewall blocks Wi-Fi", "public-network": "Network is set to Public", failed: "Firewall not changed",
    long: {
      "no-rule": "Windows Firewall will block phones on Wi-Fi. Allow adds one rule for Kön on private networks; Windows asks for admin approval.",
      blocked: "Windows Firewall blocks Kön on Wi-Fi. Allow adds one rule for Kön on private networks; Windows asks for admin approval.",
      "public-network": "Windows keeps phones out on Public networks. If this is your home Wi-Fi, set it to Private in Windows settings.",
    },
  },
  nav: { back: "Back", close: "Close", settings: "Settings", usbSoon: "USB: coming soon", skip: "Skip", next: "Next", finish: "Finish", done: "Done" },
  home: { pair: "Pair a phone", phones: "Phones", forget: "Hold to forget", forgotten: "Forgotten" },
  upd: { ready: (v) => `Version ${v} is ready`, installing: (v) => `Installing ${v}…`, failed: "Update failed", install: "Install", later: "Later", retry: "Retry", dismiss: "Dismiss" },
  pair: { title: "Scan with Kön", newCode: "New code", expired: "Code expired" },
  welcome: { title: "Your phone, a deck for this PC", start: "Begin" },
  guide: {
    aria: "Setup steps", step: (i, done) => `Step ${i}${done ? " done" : ""}`,
    get: "Get Kön on your phone", sdOn: "Sound Deck Studio is connected", sdTurnOn: "Turn on External control", optional: " (optional)", scan: "Scan with Kön", works: "It works", tap: "Tap a pad on your phone",
  },
  settings: { title: "Settings", autostart: "Start on login", launcher: "Launcher", guide: "Guide", version: (v, mock) => `Version ${v}${mock ? " · mock" : ""}`, check: "Check for updates", upToDate: "Up to date" },
  launch: {
    title: "Launcher", browser: "Browser", sysDefault: "System default",
    jam: "Spotify Jam link", jamPh: "https://open.spotify.com/…", jamAria: "Spotify Jam invite link", save: "Save", saveJam: "Save Jam link",
    jamNote: "Paste a Jam invite link here and it joins that Jam. Spotify does not let apps create, name or stop a Jam.", jamName: "Spotify Jam",
    preset: (p) => `In “${p}”`, remove: (n) => `Remove ${n}`,
    addTitle: "Add a program", name: "Name", nameAria: "Program name", pathPh: "C:\\Path\\program.exe", pathAria: "Program path", add: "Add", addAria: "Add program",
  },
  cc: {
    name: "Claude Code", aria: "Claude Code hooks", unavailable: "Unavailable",
    state: { "not-installed": "Not connected", installed: "Connected", outdated: "Needs reinstall" }, running: (n) => ` · ${n} running`,
    install: "Install", remove: "Remove", reinstall: "Reinstall", cancel: "Cancel", connected: "Connected", removed: "Removed",
    askInstall: "Let Kön watch Claude Code?", askRemove: "Remove Kön from Claude Code?",
    installLead: "Kön adds small status hooks to", removeLead: "Kön removes only its own entries from",
    installTail: ". A backup is saved next to it first. Only the project folder name, state and tool name are used; prompts and file contents are never stored or sent.", removeTail: ".",
  },
};
