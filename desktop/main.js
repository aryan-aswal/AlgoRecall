// AlgoRecall desktop shell: runs a bundled PostgreSQL + Spring Boot server and shows the web UI.
const { app, BrowserWindow, Menu, Notification, dialog, ipcMain, nativeTheme, shell, systemPreferences } = require("electron");
const { spawn, spawnSync } = require("child_process");
const crypto = require("crypto");
const fs = require("fs");
const http = require("http");
const net = require("net");
const path = require("path");

const WEB_PORT = 47821;
const API_PORT = 47822;
const DB_PORT = 47823;
const DB_USER = "algorecall";
const WEB_ORIGIN = `http://localhost:${WEB_PORT}`;

const RES = app.isPackaged ? process.resourcesPath : path.join(__dirname, "resources");
const DATA = app.getPath("userData"); // ~/Library/Application Support/AlgoRecall
const PGDATA = path.join(DATA, "pgdata");
const LOGS = path.join(DATA, "logs");
const PG_CTL = path.join(RES, "pgsql", "bin", "pg_ctl");
const INITDB = path.join(RES, "pgsql", "bin", "initdb");
const JAVA = path.join(RES, "jre", "bin", "java");
const JAR = path.join(RES, "algorecall-server.jar");
const WEB_DIR = path.join(RES, "web");

let mainWindow = null;
let javaProc = null;
let webServer = null;
let shuttingDown = false;
let serverReady = false;

// ---------- settings ----------

// Persistent per-install state (JWT key, local account) lives in settings.json.
const SETTINGS_FILE = () => path.join(DATA, "settings.json");

// Write to a temp file and rename, so a crash mid-write can't truncate settings.json.
function saveSettings(settings) {
  const tmp = `${SETTINGS_FILE()}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(settings, null, 2), { mode: 0o600 });
  fs.renameSync(tmp, SETTINGS_FILE());
}

function loadSettings() {
  let settings = {};
  try {
    settings = JSON.parse(fs.readFileSync(SETTINGS_FILE(), "utf8"));
  } catch (err) {
    if (err.code !== "ENOENT") {
      // Never silently replace a damaged file: it holds the key to the user's profile.
      const backup = `${SETTINGS_FILE()}.corrupt-${Date.now()}`;
      fs.renameSync(SETTINGS_FILE(), backup);
      throw new Error(`AlgoRecall's settings file was damaged and has been moved to:\n${backup}\n\nRestore it from a backup, or delete it to start with a new profile.`);
    }
  }
  if (!settings.jwtSecret) {
    settings.jwtSecret = crypto.randomBytes(64).toString("base64");
    saveSettings(settings);
  }
  return settings;
}

// Optional advanced overrides as KEY=VALUE lines. Not needed for normal use: Google Calendar is set up in
// Settings with the user's own OAuth client.
function loadUserEnv() {
  const file = path.join(DATA, "server.env");
  if (!fs.existsSync(file)) {
    fs.writeFileSync(file,
      "# Extra settings for the AlgoRecall server, one KEY=VALUE per line.\n" +
      "# Not needed for normal use; Google Calendar is set up in Settings.\n" +
      "# Restart AlgoRecall after editing.\n", { mode: 0o600 });
    return {};
  }
  const env = {};
  for (const line of fs.readFileSync(file, "utf8").split("\n")) {
    const m = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)\s*$/);
    if (m) env[m[1]] = m[2];
  }
  return env;
}

// ---------- PostgreSQL ----------

function pgCtl(args) {
  return spawnSync(PG_CTL, ["-D", PGDATA, ...args], { encoding: "utf8" });
}

function isAlive(pid) {
  try { process.kill(pid, 0); return true; } catch { return false; }
}

function processCommand(pid) {
  return spawnSync("ps", ["-p", String(pid), "-o", "command="], { encoding: "utf8" }).stdout.trim();
}

function logTail(file, lines = 8) {
  try { return fs.readFileSync(file, "utf8").trim().split("\n").slice(-lines).join("\n"); } catch { return ""; }
}

// The database only listens on localhost and holds this user's own study data.
function startPostgres() {
  if (!fs.existsSync(path.join(PGDATA, "PG_VERSION"))) {
    const r = spawnSync(INITDB, ["-D", PGDATA, "-U", DB_USER, "-A", "trust", "-E", "UTF8", "--locale=C"], { encoding: "utf8" });
    if (r.status !== 0) throw new Error(`Database setup failed:\n${r.stderr || r.stdout}`);
  }
  if (pgCtl(["status"]).status === 0) return; // still running from a previous session

  // A crash or forced shutdown can leave postmaster.pid behind; remove it if that process is gone.
  const pidFile = path.join(PGDATA, "postmaster.pid");
  if (fs.existsSync(pidFile)) {
    const pid = parseInt(fs.readFileSync(pidFile, "utf8").split("\n")[0], 10);
    if (!pid || !isAlive(pid) || !processCommand(pid).includes("postgres")) fs.rmSync(pidFile, { force: true });
  }

  const logFile = path.join(LOGS, "postgres.log");
  const opts = `-p ${DB_PORT} -c listen_addresses=localhost -c unix_socket_directories=''`;
  const r = pgCtl(["-o", opts, "-l", logFile, "-w", "-t", "60", "start"]);
  if (r.status !== 0) {
    throw new Error(`The database failed to start.\n\n${logTail(logFile) || r.stderr}\n\nFull log: ${logFile}`);
  }
}

function stopPostgres() {
  if (fs.existsSync(path.join(PGDATA, "postmaster.pid"))) pgCtl(["-m", "fast", "-w", "stop"]);
}

// ---------- Spring Boot server ----------

const SERVER_PID = () => path.join(DATA, "server.pid");

// If a previous run crashed, its Java server may still hold the port.
async function stopStaleServer() {
  let pid;
  try { pid = parseInt(fs.readFileSync(SERVER_PID(), "utf8"), 10); } catch { return; }
  if (pid && isAlive(pid) && processCommand(pid).includes("algorecall-server.jar")) {
    process.kill(pid, "SIGTERM");
    for (let i = 0; i < 50 && isAlive(pid); i++) await new Promise((r) => setTimeout(r, 100));
    if (isAlive(pid)) process.kill(pid, "SIGKILL");
  }
  fs.rmSync(SERVER_PID(), { force: true });
}

function assertPortFree(port, what) {
  return new Promise((resolve, reject) => {
    const probe = net.createServer();
    probe.once("error", () => reject(new Error(`Port ${port}, which AlgoRecall uses for its ${what}, is already in use by another app.`)));
    probe.listen(port, "127.0.0.1", () => probe.close(resolve));
  });
}

function startServer(settings) {
  const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  const env = {
    ...process.env,
    SERVER_PORT: String(API_PORT),
    SERVER_ADDRESS: "127.0.0.1",
    SPRING_DATASOURCE_URL: `jdbc:postgresql://localhost:${DB_PORT}/postgres`,
    DB_USERNAME: DB_USER,
    DB_PASSWORD: "",
    APP_TIMEZONE: timezone,
    JWT_SECRET: settings.jwtSecret,
    APP_FRONTEND_URL: WEB_ORIGIN,
    APP_CORS_ALLOWED_ORIGINS: WEB_ORIGIN,
    ...loadUserEnv(),
  };
  const log = fs.openSync(path.join(LOGS, "server.log"), "w");
  javaProc = spawn(JAVA, ["-Xmx512m", `-Duser.timezone=${timezone}`, "-jar", JAR], { cwd: DATA, env, stdio: ["ignore", log, log] });
  fs.writeFileSync(SERVER_PID(), String(javaProc.pid));
  javaProc.on("error", (err) => {
    javaProc = null;
    if (!shuttingDown) dialog.showErrorBox("AlgoRecall", `Couldn't start the AlgoRecall server: ${err.message}`);
  });
  javaProc.on("exit", (code) => {
    javaProc = null;
    fs.rmSync(SERVER_PID(), { force: true });
    // Failures during startup are reported by boot(); only report crashes after that.
    if (serverReady && !shuttingDown) {
      dialog.showErrorBox("AlgoRecall", `The AlgoRecall server stopped unexpectedly (code ${code}).\nSee ${path.join(LOGS, "server.log")}`);
      app.quit();
    }
  });
}

function stopServer() {
  return new Promise((resolve) => {
    if (!javaProc) return resolve();
    const timer = setTimeout(() => { javaProc && javaProc.kill("SIGKILL"); }, 10000);
    javaProc.once("exit", () => { clearTimeout(timer); resolve(); });
    javaProc.kill("SIGTERM");
  });
}

// Any HTTP response from the API (even 401) means the server is up.
function waitForServer(timeoutMs) {
  const deadline = Date.now() + timeoutMs;
  return new Promise((resolve, reject) => {
    const attempt = () => {
      if (!javaProc) return reject(new Error(`The server stopped during startup.\n\n${logTail(path.join(LOGS, "server.log"))}`));
      const req = http.get(`http://localhost:${API_PORT}/api/auth/login`, (res) => { res.resume(); resolve(); });
      req.on("error", () => {
        if (Date.now() > deadline) reject(new Error(`Server did not start in time.\nSee ${path.join(LOGS, "server.log")}`));
        else setTimeout(attempt, 500);
      });
    };
    attempt();
  });
}

// ---------- local account ----------

const ADJECTIVES = ["Curious", "Clever", "Swift", "Bright", "Calm", "Bold", "Keen", "Witty", "Nimble", "Steady", "Sunny", "Quiet"];
const ANIMALS = ["Otter", "Falcon", "Panda", "Fox", "Koala", "Dolphin", "Owl", "Lynx", "Heron", "Badger", "Tiger", "Penguin"];
const AVATAR_COLORS = ["blue", "purple", "pink", "red", "orange", "yellow", "green", "teal", "graphite"];
const pick = (list) => list[crypto.randomInt(list.length)];

function apiRequest(method, urlPath, body, token) {
  return new Promise((resolve, reject) => {
    const data = body ? JSON.stringify(body) : null;
    const headers = { "Content-Type": "application/json" };
    if (data) headers["Content-Length"] = Buffer.byteLength(data);
    if (token) headers.Authorization = `Bearer ${token}`;
    const req = http.request({ host: "127.0.0.1", port: API_PORT, path: `/api${urlPath}`, method, headers }, (res) => {
      let raw = "";
      res.on("data", (c) => { raw += c; });
      res.on("end", () => {
        let json = null;
        try { json = JSON.parse(raw); } catch { /* empty body */ }
        resolve({ status: res.statusCode, json });
      });
    });
    req.on("error", reject);
    if (data) req.write(data);
    req.end();
  });
}

// Every install gets one local profile, created on first launch and signed in automatically.
async function getSession() {
  const settings = loadSettings();
  if (!settings.account) {
    const username = `user_${crypto.randomBytes(5).toString("hex")}`;
    settings.account = {
      username,
      password: crypto.randomBytes(24).toString("hex"),
      email: `${username}@algorecall.local`,
      displayName: `${pick(ADJECTIVES)} ${pick(ANIMALS)}`,
      avatarColor: pick(AVATAR_COLORS),
    };
    settings.pendingWelcome = true;
    saveSettings(settings);
  }
  const { username, password, email, displayName, avatarColor } = settings.account;

  let res = await apiRequest("POST", "/auth/login", { username, password });
  if (res.status === 401) {
    // Account not in the database yet (first launch, or the database was reset).
    res = await apiRequest("POST", "/auth/register", { username, email, password });
    if (res.status !== 201) throw new Error(`Could not create your profile: ${res.json?.message || res.status}`);
    await apiRequest("PUT", "/users/me", { displayName, avatarColor }, res.json.token);
  } else if (res.status !== 200) {
    throw new Error(`Could not sign in: ${res.json?.message || res.status}`);
  }
  return { token: res.json.token, isNew: !!settings.pendingWelcome };
}

// Only the app's own pages may use the bridge (not popups such as Google sign-in).
const fromApp = (e) => {
  try { return new URL(e.senderFrame.url).origin === new URL(WEB_ORIGIN).origin; } catch { return false; }
};
const guard = (fn) => (e, ...args) => {
  if (!fromApp(e)) throw new Error("Not allowed");
  return fn(e, ...args);
};

let pendingSession = null; // concurrent calls must not register the account twice
const session = () => (pendingSession ??= getSession().finally(() => { pendingSession = null; }));
ipcMain.handle("session:get", guard(() => session()));
ipcMain.handle("session:welcomed", guard(() => {
  const settings = loadSettings();
  delete settings.pendingWelcome;
  saveSettings(settings);
}));
ipcMain.handle("theme:set", guard((_e, source) => {
  if (["system", "light", "dark"].includes(source)) nativeTheme.themeSource = source;
}));
ipcMain.handle("accent:get", guard(() => systemPreferences.getAccentColor()));

// ---------- static web UI ----------

const MIME = {
  ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml",
  ".png": "image/png", ".ico": "image/x-icon", ".json": "application/json", ".woff2": "font/woff2",
};

function startWebServer() {
  return new Promise((resolve, reject) => {
    webServer = http.createServer((req, res) => {
      let urlPath;
      try { urlPath = decodeURIComponent(new URL(req.url, WEB_ORIGIN).pathname); } catch { res.writeHead(400).end(); return; }
      let file = path.normalize(path.join(WEB_DIR, urlPath));
      const inside = file === WEB_DIR || file.startsWith(WEB_DIR + path.sep);
      if (!inside || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
        file = path.join(WEB_DIR, "index.html"); // SPA fallback for client-side routes
      }
      const headers = { "Content-Type": MIME[path.extname(file)] || "application/octet-stream" };
      // Hashed assets never change; index.html must always be fresh after an update.
      headers["Cache-Control"] = file.includes(`${path.sep}assets${path.sep}`) ? "public, max-age=31536000, immutable" : "no-cache";
      res.writeHead(200, headers);
      fs.createReadStream(file).on("error", () => res.destroy()).pipe(res);
    });
    webServer.once("error", () => reject(new Error(`Port ${WEB_PORT}, which AlgoRecall uses for its window, is already in use by another app.`)));
    webServer.listen(WEB_PORT, "127.0.0.1", resolve);
  });
}

// ---------- windows ----------

const SPLASH = `data:text/html,${encodeURIComponent(`<!doctype html><html><head><meta name="color-scheme" content="light dark"><style>
body{margin:0;height:100vh;display:flex;align-items:center;justify-content:center;font:13px -apple-system,sans-serif;color:rgba(0,0,0,.5);-webkit-app-region:drag;user-select:none}
h1{font-size:20px;font-weight:600;color:rgba(0,0,0,.85);margin:12px 0 4px}
@media (prefers-color-scheme:dark){body{color:rgba(255,255,255,.55)}h1{color:rgba(255,255,255,.85)}}
.s{width:20px;height:20px;margin:16px auto 0;border-radius:50%;border:2px solid currentColor;border-right-color:transparent;animation:r .8s linear infinite;opacity:.6}
@keyframes r{to{transform:rotate(360deg)}}</style></head>
<body><div style="text-align:center"><h1>AlgoRecall</h1><div>Starting up…</div><div class="s"></div></div></body></html>`)}`;

function navigate(route) {
  if (mainWindow) mainWindow.webContents.send("navigate", route);
}

function buildMenu() {
  const go = (label, route, accelerator) => ({ label, accelerator, click: () => navigate(route) });
  Menu.setApplicationMenu(Menu.buildFromTemplate([
    {
      label: app.name,
      submenu: [
        { role: "about" },
        { type: "separator" },
        go("Settings…", "/settings", "Cmd+,"),
        { type: "separator" },
        { role: "services" },
        { type: "separator" },
        { role: "hide" }, { role: "hideOthers" }, { role: "unhide" },
        { type: "separator" },
        { role: "quit" },
      ],
    },
    { label: "File", submenu: [go("New Study Plan", "/add", "Cmd+N"), { type: "separator" }, { role: "close" }] },
    { role: "editMenu" },
    {
      label: "View",
      submenu: [
        go("Today", "/", "Cmd+1"),
        go("Study Plans", "/library", "Cmd+2"),
        go("Calendar", "/calendar", "Cmd+3"),
        go("Analytics", "/analytics", "Cmd+4"),
        go("Coding Profiles", "/profiles", "Cmd+5"),
        { type: "separator" },
        { role: "reload" },
        { role: "togglefullscreen" },
        ...(app.isPackaged ? [] : [{ role: "toggleDevTools" }]),
      ],
    },
    { role: "windowMenu" },
  ]));
}

function openExternalSafe(url) {
  try {
    if (["http:", "https:"].includes(new URL(url).protocol)) shell.openExternal(url);
  } catch { /* malformed URL */ }
}

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1200, height: 780, minWidth: 900, minHeight: 600,
    title: "AlgoRecall",
    titleBarStyle: "hiddenInset",
    trafficLightPosition: { x: 20, y: 19 },
    vibrancy: "sidebar",
    visualEffectState: "followWindow",
    backgroundColor: "#00000000",
    webPreferences: { contextIsolation: true, nodeIntegration: false, preload: path.join(__dirname, "preload.js") },
  });
  // Links (including Google sign-in, which Google blocks inside embedded browsers) open in the default browser.
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    openExternalSafe(url);
    return { action: "deny" };
  });
  // The window only ever shows the app itself.
  mainWindow.webContents.on("will-navigate", (e, url) => {
    if (!url.startsWith(WEB_ORIGIN)) { e.preventDefault(); openExternalSafe(url); }
  });
  mainWindow.on("closed", () => { mainWindow = null; });
  mainWindow.loadURL(SPLASH);
}

// ---------- study reminders as macOS notifications ----------

const REMINDER_POLL_MS = 60_000;
const shownNotes = new Set(); // keep references so click handlers survive garbage collection
let reminderToken = null;

// Opens the app at an in-app route (only plain paths are accepted), reopening the window if it was closed.
function openRoute(link) {
  const route = typeof link === "string" && /^\/(?!\/)[\w\-/?=&]*$/.test(link) ? link : "/";
  if (!mainWindow) {
    createWindow();
    if (serverReady) mainWindow.loadURL(WEB_ORIGIN + route);
  } else {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    navigate(route);
  }
  mainWindow.focus();
  app.focus({ steal: true });
}

function showNotification(title, body, link = "/") {
  if (!Notification.isSupported()) return false;
  const note = new Notification({ title, body });
  shownNotes.add(note);
  note.on("click", () => { shownNotes.delete(note); openRoute(link); });
  note.on("close", () => shownNotes.delete(note));
  note.show();
  return true;
}

// The server keeps reminders; this collects the due ones and shows each once.
async function pollReminders() {
  if (!serverReady || shuttingDown) return;
  try {
    if (!reminderToken) reminderToken = (await session()).token;
    let res = await apiRequest("POST", "/notifications/claim", null, reminderToken);
    if (res.status === 401) {
      reminderToken = (await session()).token;
      res = await apiRequest("POST", "/notifications/claim", null, reminderToken);
    }
    if (res.status === 200 && Array.isArray(res.json)) {
      for (const n of res.json) showNotification("Time to study", n.message, n.link);
    }
  } catch { /* server busy or restarting: try again next minute */ }
}

ipcMain.handle("notifications:test", guard(() =>
  showNotification("AlgoRecall reminders are on", "You'll get a notification like this 30 minutes before each study session.")));

async function boot() {
  fs.mkdirSync(LOGS, { recursive: true });
  buildMenu();
  systemPreferences.subscribeNotification("AppleColorPreferencesChangedNotification", () => {
    if (mainWindow) mainWindow.webContents.send("accent:changed", systemPreferences.getAccentColor());
  });
  createWindow();
  try {
    const settings = loadSettings();
    startPostgres();
    await stopStaleServer();
    await assertPortFree(API_PORT, "server");
    startServer(settings);
    await startWebServer();
    await waitForServer(180000);
    serverReady = true;
    if (mainWindow) mainWindow.loadURL(WEB_ORIGIN);
    pollReminders();
    setInterval(pollReminders, REMINDER_POLL_MS);
  } catch (err) {
    if (shuttingDown) return; // quit during startup
    dialog.showErrorBox("AlgoRecall failed to start", String(err.message || err));
    app.quit();
  }
}

// ---------- lifecycle ----------

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on("second-instance", () => {
    if (mainWindow) { if (mainWindow.isMinimized()) mainWindow.restore(); mainWindow.focus(); }
  });
  app.whenReady().then(boot);
  app.on("activate", () => { if (!mainWindow && !shuttingDown) { createWindow(); if (serverReady) mainWindow.loadURL(WEB_ORIGIN); } });
  // Like other Mac apps, AlgoRecall keeps running in the Dock when its window is closed, so reminders still arrive.
  app.on("window-all-closed", () => {});
  app.on("before-quit", async (event) => {
    if (shuttingDown) return;
    event.preventDefault();
    shuttingDown = true;
    await stopServer();
    stopPostgres();
    if (webServer) webServer.close();
    app.exit(0);
  });
}
