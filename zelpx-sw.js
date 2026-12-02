self.addEventListener("push", event => {
  let payload = {};
  try {
    payload = event.data ? event.data.json() : {};
  } catch (_) {
    try { payload = { body: event.data ? event.data.text() : "" }; } catch (_) {}
  }

  const targetUrl = payload.url || payload.target_url || payload.chat_url || "/";
  const options = {
    body: payload.body || "You have a new message.",
    icon: payload.icon || "/icons/zelpx-192.svg",
    image: payload.image || undefined,
    badge: "/icons/zelpx-192.svg",
    tag: payload.tag || (payload.conversation_id ? "zelpx-chat-" + payload.conversation_id : "zelpx-chat-message"),
    renotify: true,
    silent: false,
    vibrate: [200, 100, 200],
    // Preserve routing identifiers supplied by the push sender for app-side
    // deep-link handling; never put private message content in notification data.
    data: {
      url: targetUrl,
      conversation_id: payload.conversation_id || null,
      lead_id: payload.lead_id || null,
      notification_type: payload.notification_type || payload.type || "chat"
    }
  };
  event.waitUntil(self.registration.showNotification(payload.title || "ZELPX — New chat message", options));
});

self.addEventListener("notificationclick", event => {
  event.notification.close();
  event.waitUntil((async () => {
    const data = event.notification.data || {};
    let target;
    try {
      target = new URL(data.url || "/", self.location.origin);
      if (target.origin !== self.location.origin) target = new URL("/", self.location.origin);
    } catch (_) {
      target = new URL("/", self.location.origin);
    }

    // Carry identifiers even when the sender supplied only IDs and no URL.
    if (data.conversation_id && !target.searchParams.has("conversation_id")) {
      target.searchParams.set("conversation_id", String(data.conversation_id));
    }
    if (data.lead_id && !target.searchParams.has("lead_id")) {
      target.searchParams.set("lead_id", String(data.lead_id));
    }
    const targetHref = target.href;
    const windows = await self.clients.matchAll({ type: "window", includeUncontrolled: true });

    // Navigate the existing app window first, then focus it. If navigation is
    // unavailable or fails (some Android/TWA versions), fall back to openWindow.
    for (const client of windows) {
      if (!("navigate" in client)) continue;
      try {
        const navigated = await client.navigate(targetHref);
        if (navigated && "focus" in navigated) await navigated.focus();
        else if ("focus" in client) await client.focus();
        return;
      } catch (_) {}
    }
    if (self.clients.openWindow) await self.clients.openWindow(targetHref);
  })());
});
