self.addEventListener("install", event => {
  event.waitUntil(self.skipWaiting());
});

self.addEventListener("activate", event => {
  event.waitUntil(self.clients.claim());
});

function hidePhoneNumbers(value) {
  return String(value || "")
    .replace(/(?:\\+?1[\\s.-]?)?(?:\\(\\s*\\d{3}\\s*\\)|\\d{3})[\\s.-]?\\d{3}[\\s.-]?\\d{4}/g, "")
    .replace(/^[\\s•|,:;–—-]+|[\\s•|,:;–—-]+$/g, "")
    .replace(/\\s{2,}/g, " ")
    .trim();
}

self.addEventListener("push", event => {
  let data = {};
  try { data = event.data ? event.data.json() : {}; } catch (_) {}
  const sender = hidePhoneNumbers(data.title || "New message");
  const message = hidePhoneNumbers(data.body || "You have a new message.");
  // Use ZELPX as the branded notification title. Chrome adds the site origin
  // (app.zelpx.com) itself; websites cannot suppress that browser-owned line.
  const title = "ZELPX";
  const options = {
    body: [sender, message].filter(Boolean).join(" · "),
    icon: data.icon || "/icons/zelpx-192.svg",
    image: data.image || undefined,
    badge: "/icons/zelpx-192.svg",
    tag: data.tag || "zelpx-chat-message",
    renotify: true,
    silent: false,
    vibrate: [200, 100, 200],
    data: { url: data.url || "/" }
  };
  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener("notificationclick", event => {
  event.notification.close();
  const target = event.notification.data && event.notification.data.url || "/";
  event.waitUntil((async () => {
    const clientsList = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    for (const client of clientsList) {
      if ("focus" in client) {
        await client.focus();
        if ("navigate" in client) await client.navigate(target);
        return;
      }
    }
    if (self.clients.openWindow) await self.clients.openWindow(target);
  })());
});
