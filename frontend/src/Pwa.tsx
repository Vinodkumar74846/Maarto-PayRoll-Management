import { useEffect, useState } from "react";
import { Toast } from "react-bootstrap";
import { useRegisterSW } from "virtual:pwa-register/react";
import { api } from "./client";

type InstallPrompt = Event & {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed"; platform: string }>;
};

type PushStatus = {
  supported: boolean;
  subscribed: boolean;
  publicKey: string;
};

function decodeApplicationKey(key: string) {
  const base64 = key.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, "=");
  const binary = atob(padded);
  return Uint8Array.from(binary, (character) => character.charCodeAt(0));
}

export function PwaControls() {
  const [installPrompt, setInstallPrompt] = useState<InstallPrompt | null>(null);
  const [online, setOnline] = useState(navigator.onLine);

  useEffect(() => {
    const install = (event: Event) => {
      event.preventDefault();
      setInstallPrompt(event as InstallPrompt);
    };
    const updateConnection = () => setOnline(navigator.onLine);
    window.addEventListener("beforeinstallprompt", install);
    window.addEventListener("online", updateConnection);
    window.addEventListener("offline", updateConnection);
    return () => {
      window.removeEventListener("beforeinstallprompt", install);
      window.removeEventListener("online", updateConnection);
      window.removeEventListener("offline", updateConnection);
    };
  }, []);

  async function installApp() {
    if (!installPrompt) return;
    try {
      await installPrompt.prompt();
      await installPrompt.userChoice;
    } finally {
      setInstallPrompt(null);
    }
  }

  return (
    <div className="pwa-controls">
      {!online && (
        <span className="connectivity" role="status">
          Offline · only the app shell is available
        </span>
      )}
      {installPrompt && (
        <button className="btn btn-light pwa-action" onClick={() => void installApp()}>
          <i className="bi bi-download" /> Install
        </button>
      )}
    </div>
  );
}

export function NotificationSettings({ notify }: { notify: (message: string) => void }) {
  const [pushStatus, setPushStatus] = useState<PushStatus>();
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let active = true;
    api.get("/notifications")
      .then(({ data }) => {
        if (active) setPushStatus(data);
      })
      .catch((error: Error) => {
        if (active) notify(error.message);
      });
    return () => {
      active = false;
    };
  }, [notify]);

  async function toggleNotifications() {
    if (!pushStatus || busy) return;
    setBusy(true);
    try {
      if (pushStatus.subscribed) {
        const registration = await navigator.serviceWorker.ready;
        const subscription = await registration.pushManager.getSubscription();
        if (subscription) {
          await api.delete("/notifications/subscription", { data: { endpoint: subscription.endpoint } });
          await subscription.unsubscribe();
        }
        setPushStatus({ ...pushStatus, subscribed: false });
        notify("Payroll notifications are off on this device.");
        return;
      }

      if (!("serviceWorker" in navigator) || !("PushManager" in window) || typeof Notification === "undefined") {
        throw new Error("Push notifications are not supported by this browser.");
      }
      const permission =
        Notification.permission === "granted" ? "granted" : await Notification.requestPermission();
      if (permission !== "granted") throw new Error("Allow notifications in your browser settings first.");
      const registration = await navigator.serviceWorker.ready;
      const subscription =
        (await registration.pushManager.getSubscription()) ||
        (await registration.pushManager.subscribe({
          userVisibleOnly: true,
          applicationServerKey: decodeApplicationKey(pushStatus.publicKey),
        }));
      const { keys } = subscription.toJSON();
      if (!keys?.p256dh || !keys.auth) throw new Error("The browser returned an incomplete notification subscription.");
      await api.post("/notifications/subscription", {
        endpoint: subscription.endpoint,
        p256dh: keys.p256dh,
        auth: keys.auth,
      });
      setPushStatus({ ...pushStatus, subscribed: true });
      notify("Payroll notifications are on for this device.");
    } catch (error) {
      notify((error as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="panel notification-settings">
      <h3>Device notifications</h3>
      <p>Get a browser notification when a new payslip is published.</p>
      {!pushStatus ? (
        <p role="status">Notification status is unavailable.</p>
      ) : !pushStatus.supported ? (
        <p>Notifications are not configured for this application.</p>
      ) : (
        <button
          className="btn btn-primary"
          onClick={() => void toggleNotifications()}
          disabled={busy}
          aria-pressed={pushStatus.subscribed}
        >
          <i className={"bi bi-bell" + (pushStatus.subscribed ? "-fill" : "")} />
          {pushStatus.subscribed ? "Turn notifications off" : "Turn notifications on"}
        </button>
      )}
    </section>
  );
}

export function PwaUpdateNotice({ notify }: { notify: (message: string) => void }) {
  const [registration, setRegistration] = useState<ServiceWorkerRegistration>();
  const {
    offlineReady: [offlineReady, setOfflineReady],
    needRefresh: [needRefresh, setNeedRefresh],
    updateServiceWorker,
  } = useRegisterSW({
    immediate: true,
    onRegisteredSW: (_url, worker) => setRegistration(worker),
    onRegisterError: () => notify("Offline support could not be initialized. Refresh and try again."),
  });

  useEffect(() => {
    if (!registration) return;
    const timer = window.setInterval(() => void registration.update(), 60 * 60 * 1000);
    return () => window.clearInterval(timer);
  }, [registration]);

  const close = () => {
    setOfflineReady(false);
    setNeedRefresh(false);
  };

  return (
    <Toast
      className="position-fixed bottom-0 end-0 m-3 pwa-toast"
      show={offlineReady || needRefresh}
      onClose={close}
      delay={offlineReady ? 4500 : undefined}
      autohide={offlineReady}
    >
      <Toast.Body className="d-flex align-items-center gap-3">
        <span>{needRefresh ? "A Maarto update is ready." : "Maarto is ready to work offline."}</span>
        {needRefresh && (
          <button className="btn btn-primary btn-sm" onClick={() => void updateServiceWorker(true)}>
            Reload
          </button>
        )}
        <button className="link" onClick={close}>
          Close
        </button>
      </Toast.Body>
    </Toast>
  );
}
