function refresh() {
  chrome.runtime.sendMessage({ type: "muse_helm_popup_status" }, (res) => {
    if (!res) return;
    document.getElementById("dot").classList.toggle("ok", res.connected);
    document.getElementById("status").textContent = res.connected ? "已连接 Muse_Helm" : "未连接到本机中枢";
    document.getElementById("browser").textContent = res.browserName || "";
    document.getElementById("port").value = res.port || 28910;
    document.getElementById("count").textContent = `活跃媒体标签页 (${res.tabCount || 0})`;
    const list = document.getElementById("list");
    if (!res.tabs || !res.tabs.length) {
      list.textContent = "打开抖音、B站或任意视频网页后将自动列出";
      return;
    }
    list.innerHTML = "";
    res.tabs.forEach((t) => {
      const div = document.createElement("div");
      div.className = "tab-item";
      div.textContent = `${t.status === "playing" ? "▶ " : "⏸ "}[${t.badge}] ${t.title}`;
      list.appendChild(div);
    });
  });
}

document.getElementById("save").onclick = () => {
  const val = Number(document.getElementById("port").value);
  if (val >= 1024 && val <= 65535) {
    chrome.storage.local.set({ port: val }, () => setTimeout(refresh, 400));
  }
};

refresh();
