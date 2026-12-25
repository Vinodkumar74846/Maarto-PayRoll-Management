// Dedicated subscription so the original VAPID payslip channel remains intact.
self.addEventListener("push", (event) => {
  const data = event.data?.json()?.data;
  if (!data?.tag?.startsWith("maarto-")) return;
  event.waitUntil(
    self.registration.showNotification(data.title, {
      body: data.body,
      tag: data.tag,
      icon: "/icons/maarto-app-192.png",
      data: data.url === "/notifications" ? "/notifications" : "/",
    }),
  );
});
self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const target = new URL(
    event.notification.data === "/notifications" ? "/notifications" : "/",
    self.location.origin,
  );
  event.waitUntil(
    self.clients
      .matchAll({ type: "window", includeUncontrolled: true })
      .then(async (windows) => {
        const match = windows.find((w) => w.url === target.href);
        if (match) return match.focus();
        return self.clients.openWindow(target.href);
      }),
  );
});
