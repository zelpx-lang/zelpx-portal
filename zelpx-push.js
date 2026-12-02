// Canonicalize ZELPX portal access and retire Push subscriptions on Vercel preview origins.
(() => {
  const host = window.location.hostname.toLowerCase();
  const isZelpxVercelHost =
    host === "zelpx-portal.vercel.app" ||
    (host.startsWith("zelpx-portal-") && host.endsWith("-zelpx.vercel.app"));
  if (!isZelpxVercelHost) return;

  const canonicalUrl = new URL(window.location.href);
  canonicalUrl.protocol = "https:";
  canonicalUrl.host = "app.zelpx.com";
  canonicalUrl.port = "";

  (async () => {
    try {
      if ("serviceWorker" in navigator) {
        const registrations = await navigator.serviceWorker.getRegistrations();
        await Promise.all(registrations.map(async (registration) => {
          try {
            const subscription = await registration.pushManager.getSubscription();
            if (subscription) await subscription.unsubscribe();
          } catch (_) {}
          try { await registration.unregister(); } catch (_) {}
        }));
      }
    } finally {
      window.location.replace(canonicalUrl.href);
    }
  })();
})();

(() => {
  "use strict";
  const VAPID_PUBLIC_KEY = "BDg8nl8YDU3tiBIVpdTBWYmRR4XDz_2t09FREFgkMzEPXJ9xalUg84ndy5vyNqKQ3xLmn9NR8jOZRV4ZEKymui0";
  const PUSH_STATE_KEY = "zelpx_push_enabled_v1";
  function rememberPushEnabled(kind, id) {
    try {
      const state = JSON.parse(localStorage.getItem(PUSH_STATE_KEY) || "{}");
      state[kind + (id ? ":" + id : "")] = true;
      localStorage.setItem(PUSH_STATE_KEY, JSON.stringify(state));
    } catch (_) {}
  }
  async function restorePushButton(button, kind, enabledText) {
    if (!button) return;
    try {
      const state = JSON.parse(localStorage.getItem(PUSH_STATE_KEY) || "{}");
      const remembered = !!state[kind];
      const permissionGranted = "Notification" in window && Notification.permission === "granted";
      const registration = ("serviceWorker" in navigator) ? await navigator.serviceWorker.getRegistration("/") : null;
      const subscription = registration && await registration.pushManager.getSubscription();
      if (remembered && permissionGranted && subscription) button.textContent = enabledText;
    } catch (_) {}
  }
  document.addEventListener("DOMContentLoaded", () => {
    restorePushButton(document.getElementById("enableContractorPushBtn"), "contractor_leads", "🔔 Lead alerts enabled");
    restorePushButton(document.getElementById("enableAdminPushBtn"), "admin", "🔔 Admin notifications enabled");
  });

  let autoRole = null, autoDb = null, autoPromptInstalled = false, autoBusy = false;
  let autoSubscriptionBusy = false;
  async function subscribeForRole(db, role) {
    if (autoSubscriptionBusy) return false;
    autoSubscriptionBusy = true;
    try {
      // Register the worker as soon as an authenticated dashboard initializes.
      const registration = await navigator.serviceWorker.register("/zelpx-sw.js", { scope: "/" });
      await navigator.serviceWorker.ready;
      if (Notification.permission !== "granted") return false;
      if (role === "customer") await window.ZELPXEnableCustomerPurchasePush(db, null);
      else if (role === "admin") await window.ZELPXEnableAdminPush(db, null);
      else await window.ZELPXEnableContractorLeadPush(db, null);
      return !!registration;
    } finally { autoSubscriptionBusy = false; }
  }
  window.ZELPXAutoSubscribe = async function(db, role) {
    autoDb = db; autoRole = role;
    if (!("Notification" in window) || !("serviceWorker" in navigator) || !("PushManager" in window)) return false;
    try { await navigator.serviceWorker.register("/zelpx-sw.js", { scope: "/" }); }
    catch (e) { console.warn("ZELPX service worker registration failed:", e); }
    if (Notification.permission === "granted") {
      try { return await subscribeForRole(db, role); }
      catch (e) { console.warn("Automatic push subscription failed:", e); return false; }
    }
    if (Notification.permission === "default" && !autoPromptInstalled) {
      autoPromptInstalled = true;
      const ask = async (event) => {
        if (event && event.isTrusted === false) return;
        if (autoBusy || !autoDb || !autoRole || Notification.permission !== "default") return;
        autoBusy = true;
        try {
          // Request permission directly inside a real user interaction.
          const permission = await Notification.requestPermission();
          if (permission === "granted") await subscribeForRole(autoDb, autoRole);
          if (permission !== "default") {
            window.removeEventListener("click", ask, true);
            window.removeEventListener("keydown", ask, true);
            autoPromptInstalled = false;
          }
        } catch (e) { console.warn("Notification permission request failed:", e); }
        finally { autoBusy = false; }
      };
      window.addEventListener("click", ask, true);
      window.addEventListener("keydown", ask, true);
    }
    return false;
  };
  function urlBase64ToUint8Array(value) {
    const padding = "=".repeat((4 - value.length % 4) % 4);
    const raw = atob((value + padding).replace(/-/g, "+").replace(/_/g, "/"));
    return Uint8Array.from(raw, ch => ch.charCodeAt(0));
  }
  async function getCurrentVapidSubscription(registration) {
    const expectedKey = urlBase64ToUint8Array(VAPID_PUBLIC_KEY);
    let subscription = await registration.pushManager.getSubscription();
    const markerKey = "zelpx_vapid_public_key_v1";
    let rememberedKey = "";
    try { rememberedKey = localStorage.getItem(markerKey) || ""; } catch (_) {}
    if (subscription) {
      const currentKey = subscription.options && subscription.options.applicationServerKey;
      if (currentKey) {
        const matches = currentKey.byteLength === expectedKey.byteLength &&
          Array.from(new Uint8Array(currentKey)).every((byte, index) => byte === expectedKey[index]);
        if (!matches) {
          await subscription.unsubscribe();
          subscription = null;
        } else {
          try { localStorage.setItem(markerKey, VAPID_PUBLIC_KEY); } catch (_) {}
        }
      } else if (rememberedKey !== VAPID_PUBLIC_KEY) {
        // Some mobile browsers hide applicationServerKey. If this browser has
        // never confirmed the current key, renew the stale subscription once.
        await subscription.unsubscribe();
        subscription = null;
      }
    }
    if (!subscription) {
      subscription = await registration.pushManager.subscribe({
        userVisibleOnly: true,
        applicationServerKey: expectedKey
      });
      try { localStorage.setItem(markerKey, VAPID_PUBLIC_KEY); } catch (_) {}
    }
    return subscription;
  }
  window.ZELPXEnableCustomerPurchasePush = async function(db, button) {
    if (!( "serviceWorker" in navigator) || !( "PushManager" in window) || !( "Notification" in window)) {
      throw new Error("Push notifications are not supported by this browser.");
    }
    if (button) button.disabled = true;
    try {
      const registration = await navigator.serviceWorker.register("/zelpx-sw.js", { scope: "/" });
      if (Notification.permission !== "granted") {
        const permission = await Notification.requestPermission();
        if (permission !== "granted") throw new Error("Allow notifications for this site in browser settings, then try again.");
      }
      const subscription = await getCurrentVapidSubscription(registration);
      const { error } = await db.functions.invoke("send-chat-push", {
        body: { action: "customer_purchase_subscribe", subscription: subscription.toJSON() }
      });
      if (error) throw error;
      rememberPushEnabled("customer_purchases");
      if (button) button.textContent = "✓ Purchase notifications enabled";
      return true;
    } finally { if (button) button.disabled = false; }
  };
  window.ZELPXEnableContractorLeadPush = async function(db, button) {
    if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
      throw new Error("Push notifications are not supported by this browser.");
    }
    if (button) button.disabled = true;
    try {
      const registration = await navigator.serviceWorker.register("/zelpx-sw.js", { scope: "/" });
      if (Notification.permission !== "granted") {
        const permission = await Notification.requestPermission();
        if (permission !== "granted") throw new Error("Allow notifications for this site in browser settings, then try again.");
      }
      const subscription = await getCurrentVapidSubscription(registration);
      const { error } = await db.functions.invoke("send-chat-push", {
        body: { action: "contractor_subscribe", subscription: subscription.toJSON() }
      });
      if (error) throw error;
      rememberPushEnabled("contractor_leads");
      if (button) button.textContent = "🔔 Lead alerts enabled";
      return true;
    } finally { if (button) button.disabled = false; }
  };
  window.ZELPXEnableAdminPush = async function(db, button) {
    if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
      throw new Error("Push notifications are not supported by this browser.");
    }
    if (button) button.disabled = true;
    try {
      const registration = await navigator.serviceWorker.register("/zelpx-sw.js", { scope: "/" });
      if (Notification.permission !== "granted") {
        const permission = await Notification.requestPermission();
        if (permission !== "granted") throw new Error("Allow notifications for this site in browser settings, then try again.");
      }
      const subscription = await getCurrentVapidSubscription(registration);
      const { error } = await db.functions.invoke("send-chat-push", {
        body: { action: "admin_subscribe", subscription: subscription.toJSON() }
      });
      if (error) throw error;
      rememberPushEnabled("admin");
      if (button) button.textContent = "🔔 Admin notifications enabled";
      return true;
    } finally { if (button) button.disabled = false; }
  };
  window.ZELPXRefreshPushForConversation = async function(db, conversationId, recipientType = "contractor") {
    if (!("Notification" in window) || Notification.permission !== "granted") return false;
    return window.ZELPXEnablePushForConversation(db, conversationId, null, recipientType);
  };
  window.ZELPXEnablePushForConversation = async function(db, conversationId, button, recipientType = "contractor") {
    if (!conversationId || !("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
      throw new Error("Push notifications are not supported by this browser.");
    }
    if (button) button.disabled = true;
    try {
      const registration = await navigator.serviceWorker.register("/zelpx-sw.js", { scope: "/" });
      if (Notification.permission !== "granted") {
        const permission = await Notification.requestPermission();
        if (permission !== "granted") throw new Error("Allow notifications in your browser settings, then try again.");
      }
      const subscription = await getCurrentVapidSubscription(registration);
      const { error } = await db.functions.invoke("send-chat-push", {
        body: { action: "subscribe", recipient_type: recipientType, conversation_id: conversationId, subscription: subscription.toJSON() }
      });
      if (error) throw error;
      rememberPushEnabled("chat:" + recipientType + ":" + conversationId);
      if (button) button.textContent = "🔔 Chat notifications enabled";
      return true;
    } finally { if (button) button.disabled = false; }
  };
})();