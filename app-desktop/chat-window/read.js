(() => {
  // The TikTok page may have navigated while this read was queued.
  if (location.origin !== "https://www.tiktok.com" ||
      location.pathname.replace(/\/$/, "").toLowerCase() !== "/@__HANDLE__/live") return null;
  const chat = document.querySelector('[data-e2e="live-chat-container"]');
  if (!chat) return null;
  const rows = [];
  for (const line of chat.querySelectorAll('[data-e2e="chat-message"]')) {
    const name = line.querySelector("div.flex-auto.overflow-hidden.inline-block");
    const text = line.querySelector("div.break-words.align-middle");
    const idx = line.parentElement.getAttribute("data-index");
    if (!name || !text || !idx || !/^\d{1,9}$/.test(idx)) continue;
    const author = name.innerText.trim();
    const message = text.innerText.trim();
    if (author && message && author.length <= 100 && message.length <= 500)
      rows.push({index: Number(idx), name: author, text: message});
  }
  return rows.slice(-160);
})()
