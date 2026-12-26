import Gallery from "./Gallery";
import { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter, NavLink, useLocation } from "react-router-dom";
import { useForm } from "react-hook-form";
import { Dropdown, Toast } from "react-bootstrap";
import { api, signIn, restore, shouldRestore, logout, idleRemaining, recordActivity, type Session } from "./client";
import { isAxiosError } from "axios";
import { PwaControls, PwaUpdateNotice } from "./Pwa";
import Workspace from "./Workspace";
import { PushManagerPage, Celebration } from "./Push";
import Support from "./Support";
import "./support.css";
import "bootstrap/dist/css/bootstrap.min.css";
import "bootstrap-icons/font/bootstrap-icons.css";
import "@fontsource/inter/latin-400.css";
import "@fontsource/inter/latin-500.css";
import "@fontsource/inter/latin-600.css";
import "@fontsource/montserrat/latin-700.css";
import "./style.css";

function Brand() {
  return (
    <div className="brand">
      <img src="/icons/maarto-mark.png" width="52" height="52" alt="Maarto" />
      <span className="wordmark">
        <img src="/icons/maarto-name.png" alt="" />
        <span className="brand-tagline">Home Service &amp; Spare Parts Ecosystem</span>
      </span>
    </div>
  );
}

function Login({ enter, manual }: { enter: (s: Session) => void; manual: () => void }) {
  const {
    register,
    handleSubmit,
    formState: { isSubmitting },
  } = useForm();
  const token = new URLSearchParams(location.hash.slice(1)).get("reset");
  const [mode, change] = useState(token ? "reset" : "login"),
    [visible, show] = useState(false),
    [note, tell] = useState("");
  // A tab left on the sign-in screen may outlive the free host's idle window.
  const lastWake = useRef(Date.now());
  function wakeIfIdle() {
    if (Date.now() - lastWake.current < 15 * 60_000) return;
    lastWake.current = Date.now();
    void fetch("/api/health", { cache: "no-store", credentials: "omit" }).catch(() => {});
  }
  useEffect(() => {
    window.addEventListener("focus", wakeIfIdle);
    return () => window.removeEventListener("focus", wakeIfIdle);
  }, []);
  const submit = handleSubmit(async (values) => {
    tell("");
    try {
      if (mode === "login") {
        enter(await signIn(values.email.trim(), values.password));
      } else {
        if (mode === "forgot") await api.post("/auth/forgot-password", { email: values.email });
        else await api.post("/auth/reset-password", { token, password: values.password, phone: values.phone, pin: values.pin });
        tell(
          mode === "forgot"
            ? "If your account exists, check your email for a reset link."
            : "Password updated. Sign in to continue.",
        );
        history.replaceState({}, "", "/");
        change("login");
      }
    } catch (e) {
      tell(
        mode === "login" && isAxiosError(e) && e.response?.status === 504
          ? "Sign-in service is temporarily unavailable."
          : (e as Error).message,
      );
    }
  });
  return (
    <div className="login" onFocus={wakeIfIdle} onInput={wakeIfIdle}>
      <section className="intro">
        <Brand />
        <Gallery />
      </section>
      <main>
        <form onSubmit={submit} onSubmitCapture={manual} onInput={manual} autoComplete="off">
          <div className="kicker">ACCOUNT ACCESS</div>
          <h1>
            {mode === "login" ? "Welcome back" : mode === "forgot" ? "Forgot password?" : "New password"}
          </h1>
          <p>
            {mode === "login"
              ? "Sign in to Maarto Private Limited."
              : mode === "forgot"
                ? "Enter your work email to receive a reset link."
                : "Use at least 5 characters."}
          </p>
          {mode !== "reset" && (
            <label>
              Work email
              <input
                className="form-control"
                required
                type="email"
                autoComplete="username"
                placeholder="you@company.com"
                {...register("email")}
              />
            </label>
          )}
          {mode !== "forgot" && (
            <label>
              Password
              <div className="position-relative">
                <input
                  required
                  minLength={mode === "reset" ? 5 : undefined}
                  className="form-control pe-5"
                  type={visible ? "text" : "password"}
                  placeholder="Enter your password"
                  autoComplete={mode === "login" ? "current-password" : "new-password"}
                  {...register("password")}
                />
                <button
                  type="button"
                  aria-label="Toggle password visibility"
                  className="eye"
                  onClick={() => show(!visible)}
                >
                  <i className={"bi bi-eye" + (visible ? "-slash" : "")} />
                </button>
              </div>
            </label>
          )}
          {mode === "reset" && <details className="mt-3">
            <summary>Admin verification (required for admins)</summary>
            <label>Admin phone number<input className="form-control" type="tel" inputMode="numeric" maxLength={10} {...register("phone")} /></label>
            <label>4-digit PIN<input className="form-control" type="password" inputMode="numeric" maxLength={4} autoComplete="off" {...register("pin")} /></label>
          </details>}
          {mode === "login" && (
            <button
              className="link float-end"
              type="button"
              onClick={() => {
                manual();
                change("forgot");
                tell("");
              }}
            >
              Forgot password?
            </button>
          )}
          <button className="btn btn-primary w-100 mt-4" disabled={isSubmitting}>
            {mode === "login" ? (
              "Sign in"
            ) : mode === "forgot" ? (
              "Send reset link"
            ) : (
              "Update password"
            )}{" "}
            <i className="bi bi-arrow-right" />
          </button>
          {mode !== "login" && (
            <button type="button" className="link mt-3" onClick={() => change("login")}>
              Back to sign in
            </button>
          )}
          {note && (
            <div role="alert" className="note">
              {note}
            </div>
          )}
        </form>
      </main>
    </div>
  );
}
const icons: Record<string, string> = {
  Profile: "person",
  Homepage: "grid",
  Employees: "people",
  Attendance: "calendar2-check",
  Payslips: "file-earmark-text",
  Notifications: "bell",
  "Push Notification Management": "broadcast",
  Settings: "sliders",
  Support: "question-circle",
  "Change Password": "key",
};
const slug = (name: string) => name.toLowerCase().replaceAll(" ", "-");
function AccountMenu({ admin }: { admin: boolean }) {
  const [name, setName] = useState(admin ? "Admin" : "Employee");
  useEffect(() => {
    if (admin) return;
    const controller = new AbortController();
    api.get("/employee/profile", { signal: controller.signal })
      .then(({ data }) => setName(data.data.person))
      .catch(() => {});
    return () => controller.abort();
  }, [admin]);
  const [filter, setFilter] = useState("");
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const items = (admin ? ["Profile", "Settings", "Change Password", "Logout"] : ["Profile", "Settings", "Logout"])
    .filter(name => name.toLowerCase().includes(filter.trim().toLowerCase()));
  return (
    <Dropdown align="end" className="admin-menu" show={open} onToggle={next => {
      setOpen(next);
      setFilter("");
    }}>
      <Dropdown.Toggle ref={trigger} id={admin ? "admin-menu" : "employee-menu"} variant="light">
        <i className="bi bi-person-circle" aria-hidden="true" /> <span title={name}>{name}</span>
      </Dropdown.Toggle>
      <Dropdown.Menu>
        <input type="search" className="form-control form-control-sm mb-2"
          aria-label="Filter account options" placeholder="Filter options"
          value={filter} onChange={event => setFilter(event.target.value)}
          onKeyDown={event => {
            if (event.key !== "Escape") return;
            event.preventDefault();
            event.stopPropagation();
            setOpen(false);
            trigger.current?.focus();
          }} />
        {items.map(name => name === "Logout" ? (
          <Dropdown.Item key={name} as="button" className="text-danger" onClick={logout}>
            <i className="bi bi-box-arrow-right" aria-hidden="true" /> Logout
          </Dropdown.Item>
        ) : (
          <Dropdown.Item key={name} eventKey={name} as={NavLink} to={"/" + slug(name)}>
            <i className={"bi bi-" + icons[name]} aria-hidden="true" /> {name}
          </Dropdown.Item>
        ))}
        {!items.length && <small className="d-block p-2">No matching options</small>}
      </Dropdown.Menu>
    </Dropdown>
  );
}
function App() {
  const [installTarget, setInstallTarget] = useState<HTMLDivElement | null>(null);
  const [session, enter] = useState<Session | null>(null),
    [collapsed, toggle] = useState(false),
    [notice, notify] = useState("");
  const path = useLocation().pathname.slice(1);
  const admin = session?.role === "ADMIN";
  const recovery = useRef<AbortController | null>(null);
  useEffect(() => {
    if (!session) return;
    let timer: number;
    let ended = false;
    const check = () => {
      if (ended) return;
      window.clearTimeout(timer);
      const remaining = idleRemaining();
      if (remaining > 0) {
        timer = window.setTimeout(check, remaining);
      } else {
        ended = true;
        enter(null);
        void logout().catch(() => {});
      }
    };
    const reset = () => {
      if (!ended && idleRemaining() > 0) recordActivity();
      else check();
    };
    check();
    document.addEventListener("visibilitychange", check);
    window.addEventListener("pageshow", check);
    const events = ["pointerdown", "pointermove", "keydown", "scroll", "touchstart", "click"];
    events.forEach((event) => window.addEventListener(event, reset, true));
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", check);
      window.removeEventListener("pageshow", check);
      events.forEach((event) => window.removeEventListener(event, reset, true));
    };
  }, [session]);
  useEffect(() => {
    if (!shouldRestore) return;
    const controller = new AbortController();
    recovery.current = controller;
    const { signal } = controller;
    restore(signal).then((saved) => {
      if (saved && !signal.aborted) enter(saved);
    }).catch(() => {
      if (!signal.aborted) notify("Could not reconnect. Please sign in.");
    }).finally(() => {
      recovery.current = null;
    });
    return () => controller.abort();
  }, []);
  const supportPage = "Support";
  const [openCount, setOpenCount] = useState(0);
  const viewingSupport = path === "support";
  useEffect(() => {
    if (!session) { setOpenCount(0); return; }
    if (viewingSupport) return;
    const controller = new AbortController();
    const check = () => {
      if (document.hidden) return;
      api.get<number>(admin ? "/admin/tickets/count" : "/employee/tickets/count", { signal: controller.signal })
        .then(({ data }) => { if (!controller.signal.aborted) setOpenCount(data); })
        .catch(() => {}); // Retry on focus or next poll.
    };
    check();
    const timer = window.setInterval(check, 20000);
    window.addEventListener("focus", check);
    return () => {
      controller.abort();
      clearInterval(timer);
      window.removeEventListener("focus", check);
    };
  }, [session, admin, viewingSupport]);
  const pages = session
    ? admin
      ? ["Homepage", "Employees", "Attendance", "Payslips", "Notifications", "Push Notification Management", "Settings", supportPage]
      : ["Homepage", "Attendance", "Payslips", "Notifications", "Settings", supportPage]
    : [];
  const employeeId = admin && /^employees\/\d+$/.test(path) ? path.split("/")[1] : undefined;
  const page = admin && path === "change-password" ? "Change Password" : path === "profile" ? "Profile" : employeeId
    ? "Employee Details"
    : pages.find((x) => slug(x) === path) || "Homepage";
  return (
    <>
      {session ? (
        <div className={"shell " + (collapsed ? "fold" : "")}>
          <aside>
            <Brand />
            {pages.map((p) => (
              <NavLink
                key={p}
                title={p}
                to={p === "Homepage" ? "/" : "/" + slug(p)}
                onClick={() => {
                  if (window.matchMedia("(max-width: 799px), (max-width: 1100px) and (any-pointer: coarse)").matches) toggle(false);
                }}
              >
                <i className={"bi bi-" + icons[p]} />
                <span>{p}</span>
                {p === supportPage && openCount > 0 && <b className="ticket-count" aria-label={openCount + " open tickets"}>{openCount}</b>}
              </NavLink>
            ))}
            <div ref={setInstallTarget} />
            <button onClick={logout} title="Sign out">
              <i className="bi bi-box-arrow-left" />
              <span>Logout</span>
            </button>
          </aside>
          <div className="work">
            <header>
              <button aria-label="Toggle navigation" onClick={() => toggle(!collapsed)}>
                <i className="bi bi-list" />
              </button>
              <strong><img className="mobile-logo" src="/icons/maarto-mark.png" alt="" width="34" height="34" />Maarto Private Limited</strong>
              <AccountMenu admin={admin} />
            </header>
            {!admin && <Celebration settings={page === "Notifications"} home={page === "Homepage"} />}
            {admin && page === "Push Notification Management" ? <PushManagerPage /> : page === supportPage
              ? <Support onCount={setOpenCount} admin={admin} notify={notify} />
              : <Workspace key={page} page={page} admin={admin} notify={notify} employeeId={employeeId} />}
            <nav className="mobile-nav" aria-label="Primary navigation">
              {pages.slice(0, 5).map((p) => (
                <NavLink key={p} to={p === "Homepage" ? "/" : "/" + slug(p)}>
                  <i className={"bi bi-" + icons[p]} />
                  <span>{p === "Homepage" ? "Home" : p === "Notifications" ? "Alerts" : p}</span>
                </NavLink>
              ))}
            </nav>
          </div>
        </div>
      ) : (
        <>
          <Login enter={enter} manual={() => recovery.current?.abort()} />
          <div ref={setInstallTarget} className="login-install" />
        </>
      )}
      <PwaControls target={installTarget} employee={session?.role === "EMPLOYEE"} />
      <PwaUpdateNotice notify={notify} />
      <Toast
        className="position-fixed bottom-0 end-0 m-3"
        show={!!notice}
        onClose={() => notify("")}
        delay={4500}
        autohide
      >
        <Toast.Body>{notice}</Toast.Body>
      </Toast>
    </>
  );
}
createRoot(document.getElementById("root")!).render(
  <BrowserRouter>
    <App />
  </BrowserRouter>,
);
