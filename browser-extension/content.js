(() => {
  if (window.__museHelmContentInjected) return;
  window.__museHelmContentInjected = true;

  function detectSite() {
    const host = location.hostname.toLowerCase();
    if (host.includes("douyin.com") || host.includes("iesdouyin.com")) {
      return { adapter: "douyin", badge: "抖音" };
    }
    if (host.includes("bilibili.com")) {
      return { adapter: "bilibili", badge: "B站" };
    }
    if (host.includes("youtube.com") || host.includes("youtu.be")) {
      return { adapter: "youtube", badge: "YouTube" };
    }
    if (host.includes("music.163.com")) {
      return { adapter: "generic", badge: "网易云网页" };
    }
    if (host.includes("y.qq.com")) {
      return { adapter: "generic", badge: "QQ音乐网页" };
    }
    if (host.includes("iqiyi.com")) return { adapter: "generic", badge: "爱奇艺" };
    if (host.includes("v.qq.com")) return { adapter: "generic", badge: "腾讯视频" };
    if (host.includes("youku.com")) return { adapter: "generic", badge: "优酷" };
    return { adapter: "generic", badge: host.replace(/^www\./, "").split(".")[0] || "网页" };
  }

  function findPrimaryMedia() {
    const list = Array.from(document.querySelectorAll("video, audio"));
    if (!list.length) return null;

    // Score candidates: actively playing > visible in viewport > largest area > has valid duration
    let best = null;
    let bestScore = -1;
    for (const el of list) {
      if (el.readyState === 0 && !el.currentSrc && !el.src) continue;
      const rect = el.getBoundingClientRect();
      const area = Math.max(0, rect.width) * Math.max(0, rect.height);
      const inView =
        rect.bottom > 0 &&
        rect.right > 0 &&
        rect.top < window.innerHeight &&
        rect.left < window.innerWidth;
      let score = 0;
      if (!el.paused && !el.ended) score += 10000;
      if (el.tagName === "VIDEO") score += 1000;
      if (inView) score += 500;
      if (isFinite(el.duration) && el.duration > 1) score += 200;
      score += Math.min(400, area / 2000);
      if (score > bestScore) {
        bestScore = score;
        best = el;
      }
    }
    return best;
  }

  function extractTitle(adapter) {
    if (adapter === "douyin") {
      // Try active slide video caption on Douyin Web
      const desc =
        document.querySelector('[data-e2e="feed-active-video"] [data-e2e="video-desc"]') ||
        document.querySelector('[data-e2e="video-desc"]');
      if (desc?.textContent?.trim()) {
        return desc.textContent.trim().slice(0, 80);
      }
    }
    if (adapter === "bilibili") {
      const h1 = document.querySelector("h1.video-title, .video-title");
      if (h1?.textContent?.trim()) return h1.textContent.trim().slice(0, 80);
    }
    if (adapter === "youtube") {
      const h1 = document.querySelector("h1.ytd-watch-metadata yt-formatted-string, h1.title");
      if (h1?.textContent?.trim()) return h1.textContent.trim().slice(0, 80);
    }
    return (document.title || "网页媒体")
      .replace(/\s*[-_]\s*(抖音|哔哩哔哩.*|bilibili.*|YouTube)$/i, "")
      .trim()
      .slice(0, 80);
  }

  let lastPushTs = 0;
  function reportState(force = false) {
    const now = Date.now();
    if (!force && now - lastPushTs < 700) return;
    lastPushTs = now;

    const el = findPrimaryMedia();
    if (!el) {
      chrome.runtime.sendMessage({ type: "muse_helm_tab_state", hasMedia: false }, () => {
        void chrome.runtime.lastError;
      });
      return;
    }

    const { adapter, badge } = detectSite();
    const dur = isFinite(el.duration) && el.duration > 0 ? el.duration : null;
    const pos = isFinite(el.currentTime) ? el.currentTime : 0;

    chrome.runtime.sendMessage(
      {
        type: "muse_helm_tab_state",
        hasMedia: true,
        title: extractTitle(adapter),
        badge,
        siteAdapter: adapter,
        status: el.paused ? "paused" : "playing",
        positionSec: pos,
        durationSec: dur,
        canSeek: dur !== null,
        canSkip: adapter === "douyin" || adapter === "bilibili" || adapter === "youtube",
        muted: Boolean(el.muted),
        volume: typeof el.volume === "number" ? el.volume : 1.0,
      },
      () => {
        void chrome.runtime.lastError;
      }
    );
  }

  function clickFirst(selectors) {
    for (const sel of selectors) {
      const el = document.querySelector(sel);
      if (el) {
        el.click();
        return true;
      }
    }
    return false;
  }

  function dispatchKey(key, code, keyCode) {
    const target = document.activeElement || document.body || document.documentElement;
    const opts = { key, code, keyCode, which: keyCode, bubbles: true, cancelable: true };
    target.dispatchEvent(new KeyboardEvent("keydown", opts));
    target.dispatchEvent(new KeyboardEvent("keyup", opts));
  }

  function handleControl(action, value) {
    const el = findPrimaryMedia();
    const { adapter } = detectSite();

    if (action === "play_pause") {
      if (el) {
        if (el.paused) el.play().catch(() => {});
        else el.pause();
      }
    } else if (action === "play") {
      if (el) el.play().catch(() => {});
    } else if (action === "pause") {
      if (el) el.pause();
    } else if (action === "seek_to" && el && typeof value === "number") {
      if (isFinite(el.duration) && el.duration > 0) {
        el.currentTime = Math.max(0, Math.min(el.duration, value));
      }
    } else if (action === "seek_by" && el && typeof value === "number") {
      if (isFinite(el.duration) && el.duration > 0) {
        el.currentTime = Math.max(0, Math.min(el.duration, el.currentTime + value));
      }
    } else if (action === "next") {
      if (adapter === "douyin") {
        const clicked = clickFirst([
          '[data-e2e="video-switch-next-arrow"]',
          ".xgplayer-playswitch-next",
          'button[aria-label*="下一个"]',
        ]);
        if (!clicked) dispatchKey("ArrowDown", "ArrowDown", 40);
      } else if (adapter === "bilibili") {
        const clicked = clickFirst([
          ".bpx-player-ctrl-next",
          ".bilibili-player-video-btn-next",
        ]);
        if (!clicked) dispatchKey("]", "BracketRight", 221);
      } else if (adapter === "youtube") {
        clickFirst([".ytp-next-button"]);
      }
    } else if (action === "prev") {
      if (adapter === "douyin") {
        const clicked = clickFirst([
          '[data-e2e="video-switch-prev-arrow"]',
          ".xgplayer-playswitch-prev",
          'button[aria-label*="上一个"]',
        ]);
        if (!clicked) dispatchKey("ArrowUp", "ArrowUp", 38);
      } else if (adapter === "bilibili") {
        const clicked = clickFirst([
          ".bpx-player-ctrl-prev",
          ".bilibili-player-video-btn-prev",
        ]);
        if (!clicked) dispatchKey("[", "BracketLeft", 219);
      } else if (adapter === "youtube") {
        const clicked = clickFirst([".ytp-prev-button"]);
        if (!clicked && history.length > 1) history.back();
      }
    }

    setTimeout(() => reportState(true), 180);
  }

  chrome.runtime.onMessage.addListener((msg) => {
    if (msg?.type === "muse_helm_probe") {
      reportState(true);
    } else if (msg?.type === "muse_helm_control") {
      handleControl(msg.action, msg.value);
    }
  });

  // Listen to native media events via capture phase
  for (const evt of ["play", "pause", "ended", "seeked", "loadedmetadata", "volumechange"]) {
    document.addEventListener(
      evt,
      (e) => {
        if (e.target && (e.target.tagName === "VIDEO" || e.target.tagName === "AUDIO")) {
          reportState(true);
        }
      },
      true
    );
  }
  document.addEventListener(
    "timeupdate",
    (e) => {
      if (e.target && (e.target.tagName === "VIDEO" || e.target.tagName === "AUDIO")) {
        reportState(false);
      }
    },
    true
  );

  // Initial probe + light DOM mutation watch for SPA video mounts (Douyin / Bilibili / YouTube)
  setTimeout(() => reportState(true), 800);
  setInterval(() => {
    const el = findPrimaryMedia();
    if (el && !el.paused) reportState(false);
  }, 1500);
})();
