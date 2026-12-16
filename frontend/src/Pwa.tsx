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
  const [target, setTarget] = useState("ALL");
  const [search, setSearch] = useState("");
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

  const filtered = employees.filter((employee) =>
    `${employee.code} ${employee.person}`.toLowerCase().includes(search.trim().toLowerCase()),
  );
  const selectedEmployee = employees.find((employee) => String(employee.id) === target);
  const visibleEmployees =
    selectedEmployee && !filtered.some((employee) => employee.id === selectedEmployee.id)
      ? [selectedEmployee, ...filtered]
      : filtered;

  async function send(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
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
            allEmployees: target === "ALL",
            employeeId: target === "ALL" ? null : Number(target),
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
      setTarget("ALL");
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
      <p>Send a message to one active employee or all active employees.</p>
      <form className="announcement-form" onSubmit={send}>
        <label>
          Search employees
          <input
            className="form-control"
            type="search"
            placeholder="Search by employee name or ID"
            value={search}
            onChange={(event) => setSearch(event.currentTarget.value)}
          />
        </label>
        <label>
          Send to
          <select className="form-select" value={target} onChange={(event) => setTarget(event.currentTarget.value)}>
            <option value="ALL">All active employees</option>
            {visibleEmployees.map((employee) => (
              <option key={employee.id} value={employee.id}>
                {employee.code} — {employee.person}
              </option>
            ))}
          </select>
        </label>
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
        <button className="btn btn-primary" type="submit" disabled={busy || !employeesLoaded || !employees.length}>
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
    <div className="notification-page">
      {admin ? <AdminAnnouncementComposer notify={notify} /> : <EmployeeInbox notify={notify} />}
      <section className="panel notification-settings">
        <h3>Browser notifications</h3>
        <p>
          {admin
            ? "Employees who enable browser notifications receive admin announcements and published-payslip alerts."
            : "Get browser alerts for admin announcements and newly published payslips."}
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
