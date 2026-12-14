// Bridge exposed to the web UI as window.algorecallDesktop.
const { contextBridge, ipcRenderer } = require("electron");

// Only the app's own pages get the bridge — never popups such as Google sign-in.
if (location.origin === "http://localhost:47821") contextBridge.exposeInMainWorld("algorecallDesktop", {
  getSession: () => ipcRenderer.invoke("session:get"),
  markWelcomed: () => ipcRenderer.invoke("session:welcomed"),
  setTheme: (source) => ipcRenderer.invoke("theme:set", source),
  getAccentColor: () => ipcRenderer.invoke("accent:get"),
  onAccentChange: (cb) => {
    const listener = (_e, color) => cb(color);
    ipcRenderer.on("accent:changed", listener);
    return () => ipcRenderer.removeListener("accent:changed", listener);
  },
  testNotification: () => ipcRenderer.invoke("notifications:test"),
  onNavigate: (cb) => {
    const listener = (_e, route) => cb(route);
    ipcRenderer.on("navigate", listener);
    return () => ipcRenderer.removeListener("navigate", listener);
  },
});
