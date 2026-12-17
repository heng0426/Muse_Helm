const DEFAULT_PORT = 28910;
const browserName = navigator.userAgent.includes("Edg/") ? "Edge" : "Chrome";

let ws = null;
let port = DEFAULT_PORT;
let reconnectTimer = null;
const tabMediaMap = new Map(); // tabId -> media payload

chrome.storage.local.get(["port"], (res) => {
  if (res.port && Number(res.port) >= 1024) port = Number(res.port);
  connect();
});

chrome.storage.onChanged.addListener((changes) => {
  if (changes.port?.newValue) {
    port = Number(changes.port.newValue);
    if (ws) ws.close();
    connect();
  }
});

// Keep MV3 service worker awake and socket healthy
chrome.alarms.create("muse_helm_keepalive", { periodInMinutes: 0.5 });
chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === "muse_helm_keepalive") {
    if (!ws || ws.readyState !== WebSocket.OPEN) {
      connect();
    } else {
      pushTabsToHub();
    }
  }
});

function connect() {
  clearTimeout(reconnectTimer);
  if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
    return;
  }
  try {
    ws = new WebSocket(`ws://127.0.0.1:${port}/ws/extension`);
  } catch {
    scheduleReconnect();
    return;
  }

  ws.onopen = () => {
    ws.send(
      JSON.stringify({
        v: 1,
        type: "ext.hello",
        payload: { browserName, version: "1.0.0" },
      })
    );
    scanAllTabs();
    pushTabsToHub();
  };

  ws.onmessage = (ev) => {
    try {
      const msg = JSON.parse(ev.data);
      if (msg.type === "ext.media_control" && msg.payload) {
        const { tabId, action, value } = msg.payload;
        if (typeof tabId === "number") {
          chrome.tabs.sendMessage(tabId, { type: "muse_helm_control", action, value }, () => {
            void chrome.runtime.lastError;
          });
        }
      }
    } catch {
      // ignore malformed messages
    }
  };

  ws.onclose = () => {
    ws = null;
    scheduleReconnect();
  };

  ws.onerror = () => {
    if (ws) {
      try {
        ws.close();
      } catch {
        // ignore
      }
    }
  };
}

function scheduleReconnect() {
  clearTimeout(reconnectTimer);
  reconnectTimer = setTimeout(connect, 2500);
}

function scanAllTabs() {
  chrome.tabs.query({}, (tabs) => {
    for (const tab of tabs) {
      if (tab.id && tab.url && /^https?:\/\//.test(tab.url)) {
        chrome.tabs.sendMessage(tab.id, { type: "muse_helm_probe" }, () => {
          void chrome.runtime.lastError;
        });
      }
    }
  });
}

function pushTabsToHub() {
  if (!ws || ws.readyState !== WebSocket.OPEN) return;
  const tabs = Array.from(tabMediaMap.values());
  ws.send(
    JSON.stringify({
      v: 1,
      type: "ext.tabs_update",
      payload: { browserName, tabs },
    })
  );
}

chrome.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg?.type === "muse_helm_tab_state" && sender.tab?.id != null) {
    const tabId = sender.tab.id;
    if (!msg.hasMedia) {
      if (tabMediaMap.delete(tabId)) pushTabsToHub();
    } else {
      tabMediaMap.set(tabId, {
        tabId,
        browserName,
        url: sender.tab.url || "",
        title: msg.title || sender.tab.title || "网页视频",
        badge: msg.badge || "网页",
        siteAdapter: msg.siteAdapter || "generic",
        status: msg.status || "paused",
        positionSec: typeof msg.positionSec === "number" ? msg.positionSec : null,
        durationSec: typeof msg.durationSec === "number" ? msg.durationSec : null,
        canSeek: Boolean(msg.canSeek),
        canSkip: Boolean(msg.canSkip),
        muted: Boolean(msg.muted),
        volume: typeof msg.volume === "number" ? msg.volume : 1.0,
      });
      pushTabsToHub();
    }
    return false;
  }

  if (msg?.type === "muse_helm_popup_status") {
    sendResponse({
      connected: Boolean(ws && ws.readyState === WebSocket.OPEN),
      port,
      browserName,
      tabCount: tabMediaMap.size,
      tabs: Array.from(tabMediaMap.values()),
    });
    return true;
  }
  return false;
});

chrome.tabs.onRemoved.addListener((tabId) => {
  if (tabMediaMap.delete(tabId)) {
    pushTabsToHub();
  }
});

chrome.tabs.onUpdated.addListener((tabId, changeInfo) => {
  if (changeInfo.status === "loading" && tabMediaMap.delete(tabId)) {
    pushTabsToHub();
  }
});
