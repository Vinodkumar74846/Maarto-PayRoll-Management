import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Dropdown, Modal, Toast } from "react-bootstrap";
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

type EmployeeOption = {
  id: number;
  code: string;
  person: string;
  enabled: boolean;
};

type InboxItem = {
  id: number;
  title: string;
  body: string;
  createdAt: string;
  hasImage: boolean;
  readAt?: string;
};

type InboxData = {
  items: InboxItem[];
  unreadCount: number;
};

function decodeApplicationKey(key: string) {
  const base64 = key.replace(/-/g, "+").replace(/_/g, "/");
  const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, "=");
  const binary = atob(padded);
  return Uint8Array.from(binary, (character) => character.charCodeAt(0));
}

async function enableAlerts(pushStatus: PushStatus) {
  if (!("serviceWorker" in navigator) || !("PushManager" in window) || typeof Notification === "undefined") {
    throw new Error("Push notifications are not supported by this browser.");
  }
  const permission =
    Notification.permission === "granted" ? "granted" : await Notification.requestPermission();
  if (permission !== "granted") throw new Error("Allow notifications in your browser settings first.");
  const registration = await navigator.serviceWorker.ready;
  let current = await registration.pushManager.getSubscription();
  const key = decodeApplicationKey(pushStatus.publicKey);
  const previous = current?.options.applicationServerKey;
  if (current && previous && (previous.byteLength !== key.byteLength ||
      new Uint8Array(previous).some((value, i) => value !== key[i]))) {
    await current.unsubscribe();
    current = null;
  }
  const subscription = current || await registration.pushManager.subscribe({
    userVisibleOnly: true,
    applicationServerKey: key,
  });
  const { keys } = subscription.toJSON();
  if (!keys?.p256dh || !keys.auth) throw new Error("The browser returned an incomplete notification subscription.");
  await api.post("/notifications/subscription", {
    endpoint: subscription.endpoint,
    p256dh: keys.p256dh,
    auth: keys.auth,
  });
}

const promptKey = "maarto-notification-welcome-v1";

function EmployeeAlertPrompt() {
  const [status, setStatus] = useState<PushStatus>();
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  useEffect(() => {
    let active = true;
    async function check() {
      if (!navigator.serviceWorker || !window.PushManager || !window.Notification ||
          localStorage.getItem(promptKey)) return;
      const { data } = await api.get<PushStatus>("/notifications");
      if (!active || !data.supported || !data.publicKey) return;
      if (data.subscribed && Notification.permission === "granted") {
        const worker = await navigator.serviceWorker.getRegistration("/");
        const subscription = await worker?.pushManager.getSubscription();
        if (subscription && (await api.post<boolean>("/notifications/registered", {
          endpoint: subscription.endpoint,
        })).data) return;
      }
      if (active) setStatus(data);
    }
    void check().catch(() => {}); // Leave the next launch eligible after a connection failure.
    return () => { active = false; };
  }, []);

  function dismiss() {
    setStatus(undefined);
    try { localStorage.setItem(promptKey, "done"); } catch {}
  }
  async function allow() {
    if (!status || busy) return;
    setBusy(true);
    try {
      await enableAlerts(status);
      window.dispatchEvent(new Event("maarto-alerts-enabled"));
      dismiss();
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  if (!status) return null;
  const blocked = Notification.permission === "denied";
  return (
    <Modal show centered onHide={() => { if (!busy) dismiss(); }} aria-labelledby="employee-alert-title">
      <Modal.Header>
        <Modal.Title id="employee-alert-title">{blocked ? "Notifications are blocked" : "Allow Maarto notifications?"}</Modal.Title>
      </Modal.Header>
      <Modal.Body>
        {blocked
          ? "Allow notifications for Maarto in your browser or phone settings, then open Notifications in the app to connect this device."
          : "Get announcements, birthday wishes and payslip alerts on this device, even when Maarto is closed."}
        <p className="mt-2 mb-0 text-secondary">You can change this anytime in Notifications.</p>
        {!blocked && message && <p role="alert" className="text-danger mt-2">{message}</p>}
      </Modal.Body>
      <Modal.Footer>
        <button className="btn btn-light" disabled={busy} onClick={dismiss}>{blocked ? "Close" : "Not now"}</button>
        {!blocked && <button className="btn btn-primary" disabled={busy} onClick={allow}>
          {busy ? "Connecting…" : "Allow notifications"}
        </button>}
      </Modal.Footer>
    </Modal>
  );
}

export function PwaControls({ target, employee }: { target: HTMLElement | null; employee: boolean }) {
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent) ||
    (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
  const [guide, showGuide] = useState(false);
  const [installed, setInstalled] = useState(() =>
    matchMedia("(display-mode: standalone)").matches ||
    !!(navigator as Navigator & { standalone?: boolean }).standalone);

  const [installPrompt, setInstallPrompt] = useState<InstallPrompt | null>(null);
  const [online, setOnline] = useState(navigator.onLine);

  useEffect(() => {
    const install = (event: Event) => {
      event.preventDefault();
      setInstallPrompt(event as InstallPrompt);
    };
    const updateConnection = () => setOnline(navigator.onLine);
    const installed = () => setInstalled(true);
    window.addEventListener("appinstalled", installed);
    window.addEventListener("beforeinstallprompt", install);
    window.addEventListener("online", updateConnection);
    window.addEventListener("offline", updateConnection);
    return () => {
      window.removeEventListener("appinstalled", installed);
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

  if (!target) return null;
  return createPortal(
    <div className="pwa-controls">
      {employee && installed && <EmployeeAlertPrompt />}
      {!online && (
        <span className="connectivity" role="status">
          Offline · only the app shell is available
        </span>
      )}
      {!installed && ios && (
        <button type="button" className="btn btn-light pwa-action" onClick={() => showGuide(true)}>
          <i className="bi bi-box-arrow-up" /> Install on iPhone or iPad
        </button>
      )}
      {!installed && !ios && installPrompt && (
        <button type="button" className="btn btn-light pwa-action" onClick={() => void installApp()}>
          <i className="bi bi-download" /> Install
        </button>
      )}
      <Modal show={guide} centered onHide={() => showGuide(false)}>
        <Modal.Header closeButton><Modal.Title>Install Maarto Payroll</Modal.Title></Modal.Header>
        <Modal.Body>
          <ol>
            <li>Open this page in Safari.</li>
            <li>Tap Share <i className="bi bi-box-arrow-up" /> in the toolbar or the More menu.</li>
            <li>Choose <strong>Add to Home Screen</strong>.</li>
            <li>Turn on <strong>Open as Web App</strong> if shown, then tap <strong>Add</strong>.</li>
          </ol>
          Open Maarto Payroll from your Home Screen to use it in its own window.
        </Modal.Body>
      </Modal>
    </div>, target
  );
}

function AnnouncementImage({ id }: { id: number }) {
  const [source, setSource] = useState("");
  const [error, fail] = useState("");

  useEffect(() => {
    let active = true;
    let objectUrl = "";
    api.get(`/notifications/inbox/${id}/image`, { responseType: "blob" })
      .then(({ data }) => {
        objectUrl = URL.createObjectURL(data);
        if (active) setSource(objectUrl);
        else URL.revokeObjectURL(objectUrl);
      })
      .catch((e: Error) => {
        if (active) fail(e.message);
      });
    return () => {
      active = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [id]);

  if (error) return <p role="alert" className="text-danger">{error}</p>;
  if (!source) return <p role="status">Loading image…</p>;
  return <img className="announcement-image" src={source} alt="Notification attachment" />;
}

function EmployeeInbox({ notify }: { notify: (message: string) => void }) {
  const [inbox, setInbox] = useState<InboxData>();
  const [busy, setBusy] = useState(true);
  const [error, fail] = useState("");
  const [openImages, showImage] = useState<number[]>([]);

  useEffect(() => {
    let active = true;
    const load = () => {
      api.get<InboxData>("/notifications/inbox")
        .then(({ data }) => {
          if (active) {
            setInbox(data);
            fail("");
          }
        })
        .catch((e: Error) => {
          if (active) fail(e.message);
        })
        .finally(() => {
          if (active) setBusy(false);
        });
    };
    load();
    const refresh = () => {
      if (document.visibilityState === "visible") load();
    };
    const timer = window.setInterval(refresh, 30000);
    window.addEventListener("focus", refresh);
    return () => {
      active = false;
      window.clearInterval(timer);
      window.removeEventListener("focus", refresh);
    };
  }, []);

  async function markRead(id: number) {
    try {
      await api.post(`/notifications/inbox/${id}/read`);
      setInbox((current) => {
        if (!current) return current;
        const wasUnread = current.items.some((item) => item.id === id && !item.readAt);
        return {
          ...current,
          unreadCount: Math.max(0, current.unreadCount - (wasUnread ? 1 : 0)),
          items: current.items.map((item) =>
            item.id === id && !item.readAt ? { ...item, readAt: new Date().toISOString() } : item,
          ),
        };
      });
    } catch (e) {
      notify((e as Error).message);
    }
  }

  return (
    <section className="panel notification-inbox">
      <div className="bar">
        <div>
          <h3>Admin announcements</h3>
          <p>Messages sent to you by your administrator.</p>
        </div>
        {!!inbox?.unreadCount && <span className="pill">New · {inbox.unreadCount}</span>}
      </div>
      {busy ? (
        <p role="status">Loading notifications…</p>
      ) : error ? (
        <div role="alert" className="alert alert-danger">{error}</div>
      ) : !inbox?.items.length ? (
        <p className="empty-notifications">No admin announcements yet.</p>
      ) : (
        <div className="announcement-list">
          {inbox.items.map((item) => {
            const imageOpen = openImages.includes(item.id);
            return (
              <article className={"announcement-card" + (item.readAt ? "" : " unread")} key={item.id}>
                <div className="bar announcement-heading">
                  <h4>{item.title}</h4>
                  {!item.readAt && <span className="pill">New</span>}
                </div>
                <p className="announcement-body">{item.body}</p>
                <small>{new Date(item.createdAt).toLocaleString()}</small>
                <div className="announcement-actions">
                  {item.hasImage && (
                    <button
                      className="link"
                      type="button"
                      aria-expanded={imageOpen}
                      onClick={() => showImage((current) =>
                        imageOpen ? current.filter((id) => id !== item.id) : [...current, item.id],
                      )}
                    >
                      {imageOpen ? "Hide image" : "View image"}
                    </button>
                  )}
                  {!item.readAt && (
                    <button className="link" type="button" onClick={() => void markRead(item.id)}>
                      Mark as read
                    </button>
                  )}
                </div>
                {imageOpen && <AnnouncementImage id={item.id} />}
              </article>
            );
          })}
        </div>
      )}
    </section>
  );
}

function AdminAnnouncementComposer({ notify }: { notify: (message: string) => void }) {
  const [employees, setEmployees] = useState<EmployeeOption[]>([]);
  const [employeesLoaded, setEmployeesLoaded] = useState(false);
  const [selected, setSelected] = useState<number[]>([]);
  const [title, setTitle] = useState("");
  const [body, setBody] = useState("");
  const [image, setImage] = useState<File | null>(null);
  const [imageInputKey, resetImageInput] = useState(0);
  const [preview, setPreview] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, fail] = useState("");

  useEffect(() => {
    let active = true;
    api.get<EmployeeOption[]>("/admin/employees/options")
      .then(({ data }) => {
        if (active) setEmployees(data.filter((employee) => employee.enabled));
      })
      .catch((e: Error) => {
        if (active) fail(e.message);
      })
      .finally(() => {
        if (active) setEmployeesLoaded(true);
      });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (!image) {
      setPreview("");
      return;
    }
    const url = URL.createObjectURL(image);
    setPreview(url);
    return () => URL.revokeObjectURL(url);
  }, [image]);

  async function send(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    if (busy || !selected.length) return;
    fail("");
    setBusy(true);
    try {
      const form = new FormData();
      form.append(
        "announcement",
        new Blob(
          [JSON.stringify({
            title: title.trim(),
            body: body.trim(),
            employeeIds: selected,
          })],
          { type: "application/json" },
        ),
      );
      if (image) form.append("image", image);
      const { data } = await api.post<{ recipientCount: number }>("/admin/notifications", form);
      notify(`Notification sent to ${data.recipientCount} employee${data.recipientCount === 1 ? "" : "s"}.`);
      setTitle("");
      setBody("");
      setImage(null);
      setSelected([]);
      formElement.reset();
    } catch (e) {
      fail((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  function chooseImage(event: React.ChangeEvent<HTMLInputElement>) {
    const selected = event.currentTarget.files?.[0] ?? null;
    if (selected && !selected.type.toLowerCase().startsWith("image/")) {
      fail("Choose an image file.");
      event.currentTarget.value = "";
      setImage(null);
      return;
    }
    if (selected && selected.size > 3 * 1024 * 1024) {
      fail("Images must be 3 MB or smaller.");
      event.currentTarget.value = "";
      setImage(null);
      return;
    }
    fail("");
    setImage(selected);
  }

  return (
    <section className="panel announcement-composer">
      <h3>Send an announcement</h3>
      <p>Send a message to one or more active employees.</p>
      <form className="announcement-form" onSubmit={send}>
        <Dropdown autoClose="outside">
          <Dropdown.Toggle variant="outline-secondary" disabled={busy || !employees.length}>
            Send to &middot; {selected.length} of {employees.length} selected
          </Dropdown.Toggle>
          <Dropdown.Menu className="recipient-picker">
            <div className="d-flex gap-2 p-2">
              <button type="button" className="btn btn-light" onClick={() => setSelected(employees.map(e => e.id))}>Select all</button>
              <button type="button" className="btn btn-light" onClick={() => setSelected([])}>Clear</button>
            </div>
            {employees.map(({ id, code, person }) => (
              <label key={id} className="d-flex align-items-center px-3 py-2">
                <input type="checkbox" checked={selected.includes(id)}
                  onChange={() => setSelected(ids => ids.includes(id) ? ids.filter(i => i !== id) : [...ids, id])} />
                {code} &mdash; {person}
              </label>
            ))}
          </Dropdown.Menu>
        </Dropdown>
        {!employeesLoaded ? (
          <p role="status">Loading employee list…</p>
        ) : !employees.length ? (
          <p role="status">No active employees are available to notify.</p>
        ) : null}
        <label>
          Title
          <input
            className="form-control"
            required
            maxLength={120}
            value={title}
            onChange={(event) => setTitle(event.currentTarget.value)}
          />
        </label>
        <label>
          Message
          <textarea
            className="form-control"
            required
            maxLength={2000}
            rows={5}
            value={body}
            onChange={(event) => setBody(event.currentTarget.value)}
          />
        </label>
        <label>
          Image attachment (optional)
          <input
            key={imageInputKey}
            className="form-control"
            type="file"
            accept="image/*"
            onChange={chooseImage}
          />
          <small>Any image format supported by the browser; maximum 3 MB.</small>
        </label>
        {preview && image && (
          <div className="announcement-preview">
            <img className="announcement-image" src={preview} alt="Selected notification attachment preview" />
            <span>{image.name}</span>
            <button
              type="button"
              className="link"
              onClick={() => {
                setImage(null);
                resetImageInput((key) => key + 1);
              }}
            >
              Remove image
            </button>
          </div>
        )}
        {error && <div role="alert" className="alert alert-danger">{error}</div>}
        <button className="btn btn-primary" type="submit" disabled={busy || !selected.length}>
          {busy ? "Sending…" : "Send notification"}
        </button>
      </form>
    </section>
  );
}

export function NotificationSettings({
  admin,
  notify,
}: {
  admin: boolean;
  notify: (message: string) => void;
}) {
  const [pushStatus, setPushStatus] = useState<PushStatus>();
  useEffect(() => {
    const enabled = () => setPushStatus(s => s && {...s, subscribed:true});
    window.addEventListener("maarto-alerts-enabled", enabled);
    return () => window.removeEventListener("maarto-alerts-enabled", enabled);
  }, []);
  const [testStatus, setTestStatus] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let active = true;
    api.get("/notifications")
        .then(async ({ data }) => {
          let subscribed = false;
          if (data.supported && data.subscribed && navigator.serviceWorker && window.PushManager) {
            const worker = await navigator.serviceWorker.getRegistration("/");
            const current = await worker?.pushManager.getSubscription();
            if (current) {
              subscribed = (await api.post<boolean>("/notifications/registered", {endpoint: current.endpoint})).data;
            }
          }
          if (active) setPushStatus({...data, subscribed});
      })
      .catch((error: Error) => {
        if (active) notify(error.message);
      });
    return () => {
      active = false;
    };
  }, [notify]);

  async function testPhone() {
    setBusy(true);
    setTestStatus("Sending a test to this device…");
    try {
      const worker = await navigator.serviceWorker.getRegistration("/");
      const subscription = await worker?.pushManager.getSubscription();
      if (!subscription || Notification.permission !== "granted") {
        setPushStatus(s=>s && {...s, subscribed:false});
        throw Error("Allow alerts in your phone settings, then turn notifications on.");
      }
      const {data} = await api.post<{state:string;reason?:string}>("/notifications/test-device",
        {endpoint:subscription.endpoint},{timeout:20000});
      if (data.state === "Sent") {
        setTestStatus("Provider accepted the test. Check the notification tray. If nothing appears, check phone notification permissions and Do Not Disturb.");
      } else {
        if (/HTTP (404|410)\b/.test(data.reason || "")) {
          await subscription.unsubscribe();
          setPushStatus(s=>s && {...s, subscribed:false});
        }
        setTestStatus(data.reason || "Test failed. Turn notifications off and on again.");
      }
    } catch (error) {
      setTestStatus((error as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function toggleNotifications() {
    if (!pushStatus || busy) return;
    setTestStatus("");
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

      await enableAlerts(pushStatus);
      setPushStatus({ ...pushStatus, subscribed: true });
        notify("Payroll notifications are on for this device.");
        setTestStatus("Registered. Select Test this phone to check delivery.");
    } catch (error) {
      notify((error as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="notification-page">
      {admin ? <AdminAnnouncementComposer notify={notify} /> : <EmployeeInbox notify={notify} />}
      <section className="panel notification-settings">
          <h3>Phone and browser notifications</h3>
        <p>
          {admin
            ? "Employees who enable browser notifications receive admin announcements and published-payslip alerts."
              : "Allow notifications on this device for announcements, scheduled alerts, birthdays and payslips. Messages also appear in your inbox. On iPhone, first open Maarto from your Home Screen."}
        </p>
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
          {pushStatus?.supported && pushStatus.subscribed && (
            <button className="btn btn-outline-secondary ms-2" disabled={busy} onClick={testPhone}>Test this phone</button>
          )}
          {testStatus && <p className="mt-2" role="status">{testStatus}</p>}
      </section>
    </div>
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
