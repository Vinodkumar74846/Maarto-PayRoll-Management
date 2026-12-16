/// <reference lib="webworker" />

import { clientsClaim } from "workbox-core";
import { matchPrecache, precacheAndRoute } from "workbox-precaching";
import { NavigationRoute, registerRoute } from "workbox-routing";

declare let self: ServiceWorkerGlobalScope & {
  __WB_MANIFEST: Array<{ revision: string | null; url: string }>;
};

// A sleeping host may serve its own loading page with a successful HTTP status.
// Only the public app shell is precached. API responses always need the server.
async function currentShell(request: Request) {
  try {
    const response = await fetch(request, { cache: "no-store" });
    if (!response.ok || !response.headers.get("Content-Type")?.includes("text/html")) return;
    const html = await response.clone().text();
    if (html.includes('<div id="root"></div>') && html.includes("Maarto Payroll Management")) return response;
  } catch {
    // The offline shell remains available when the network is down.
  }
}

registerRoute(
  new NavigationRoute(async ({ request, event }) => {
    const fresh = currentShell(request);
    event.waitUntil(fresh.then(() => undefined));
    const cached = await matchPrecache("/index.html");
    if (!cached) return (await fresh) ?? Response.error();
    // The worker updates its versioned HTML and assets together in the background.
    return cached;
  }, {
    allowlist: [
      /^\/(?:index\.html|(?:employees(?:\/\d+)?|attendance|payslips|notifications|settings|support|change-password|overview|leave|payroll|reports|salary|profile|help|support-tickets))?\/?(?:\?.*)?$/,
    ],
  }),
);
precacheAndRoute(self.__WB_MANIFEST);
// Replace a stale worker without reloading open tabs or interrupting payroll edits.
void self.skipWaiting();
clientsClaim();

self.addEventListener("message", (event: ExtendableMessageEvent) => {
  if (event.data?.type === "SKIP_WAITING") void self.skipWaiting();
});

self.addEventListener("push", (event: PushEvent) => {
  const message = (event.data?.json() || {}) as {
    title?: string;
    body?: string;
    url?: string;
  };
  const target = new URL(message.url || "/", self.location.origin);
  const url = target.origin === self.location.origin ? target.pathname + target.search : "/";
  event.waitUntil(
    self.registration.showNotification(message.title || "Maarto Payroll", {
      body: message.body || "There is a new update in your employee portal.",
      icon: "/icons/maarto-192.png",
      badge: "/icons/maarto-192.png",
      data: { url },
    }),
  );
});

self.addEventListener("notificationclick", (event: NotificationEvent) => {
  event.notification.close();
  const path =
    typeof event.notification.data?.url === "string" && event.notification.data.url.startsWith("/")
      ? event.notification.data.url
      : "/";
  const target = new URL(path, self.location.origin);
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then(async (windows) => {
      const current = windows.find((client) => new URL(client.url).origin === self.location.origin);
      if (current) {
        if (current.url !== target.href) await current.navigate(target.href);
        await current.focus();
        return;
      }
      await self.clients.openWindow(target.href);
    }),
  );
});
