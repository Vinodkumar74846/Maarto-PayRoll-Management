/// <reference lib="webworker" />

import { clientsClaim } from "workbox-core";
import { createHandlerBoundToURL, precacheAndRoute } from "workbox-precaching";
import { NavigationRoute, registerRoute } from "workbox-routing";

declare let self: ServiceWorkerGlobalScope & {
  __WB_MANIFEST: Array<{ revision: string | null; url: string }>;
};

precacheAndRoute(self.__WB_MANIFEST);
registerRoute(
  new NavigationRoute(createHandlerBoundToURL("/index.html"), {
    denylist: [/^\/api\//],
  }),
);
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
