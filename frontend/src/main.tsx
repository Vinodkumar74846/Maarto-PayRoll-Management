import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter, NavLink, useLocation } from "react-router-dom";
import { useForm } from "react-hook-form";
import { Toast, Spinner } from "react-bootstrap";
import { api, checkLoginService, signIn, restore, shouldRestore, logout, type Session } from "./client";
import { isAxiosError } from "axios";
import { PwaControls, PwaUpdateNotice } from "./Pwa";
import Workspace from "./Workspace";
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
      <svg width="36" height="36" viewBox="0 0 40 40" aria-hidden="true">
        <path fill="#f56421" d="M1 32V8h7l12 14L32 8h7v24h-8V20L20 33 9 20v12Z" />
        <path fill="#159163" d="M13 7h14l-7 9Z" />
      </svg>
      <span>Maarto</span>
    </div>
  );
}

function Login({ enter }: { enter: (s: Session) => void }) {
  const {
    register,
    handleSubmit,
    formState: { isSubmitting },
  } = useForm();
  const token = new URLSearchParams(location.hash.slice(1)).get("reset");
  const [waiting, setWaiting] = useState(false);
  useEffect(() => {
    if (!isSubmitting) {
      setWaiting(false);
      return;
    }
    const timer = window.setTimeout(() => setWaiting(true), 2500);
    return () => window.clearTimeout(timer);
  }, [isSubmitting]);
  const [mode, change] = useState(token ? "reset" : "login"),
    [visible, show] = useState(false),
    [note, tell] = useState("");
  const submit = handleSubmit(async (values) => {
    tell("");
    try {
      if (mode === "login") {
        enter(await signIn(values.email.trim(), values.password));
      } else {
        if (mode === "forgot") await api.post("/auth/forgot-password", { email: values.email });
        else await api.post("/auth/reset-password", { token, password: values.password });
        tell(
          mode === "forgot"
            ? "If your account exists, check your email for a reset link."
            : "Password updated. Sign in to continue.",
        );
        history.replaceState({}, "", "/");
        change("login");
      }
    } catch (e) {
      if (mode === "login" && isAxiosError(e) && e.response?.status === 504) {
        tell("Sign-in timed out (HTTP 504). Checking if the server is ready…");
        tell(await checkLoginService()
          ? "The server is responding again. Please sign in again."
          : "Sign-in timed out (HTTP 504). Ask your administrator to check the Render service.");
      } else {
        tell((e as Error).message);
      }
    }
  });
  return (
    <div className="login">
      <section className="intro">
        <Brand />
        <div className="art" aria-hidden="true">
          <div className="orbit" />
          <div className="paper back" />
          <div className="paper">
            <div className="money">₹</div>
            <strong>PAYSLIP</strong>
            <hr />
            <b />
            <b />
            <b />
            <hr />
            <div className="graph">
              {[22, 39, 28, 54, 45, 73, 84].map((v) => (
                <span key={v} style={{ height: v }} />
              ))}
            </div>
          </div>
          <div className="seal">
            <i className="bi bi-check-lg" />
          </div>
        </div>
        <div>
          <small>MAARTO PAYROLL MANAGEMENT</small>
          <h1>
            Every payday,
            <br />
            in one place.
          </h1>
        </div>
      </section>
      <main>
        <form onSubmit={submit} autoComplete="off">
          <Brand />
          <div className="kicker">ACCOUNT ACCESS</div>
          <h1>
            {mode === "login" ? "Welcome back" : mode === "forgot" ? "Forgot password?" : "New password"}
          </h1>
          <p>
            {mode === "login"
              ? "Sign in to Maarto Payroll Management."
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
          {mode === "login" && (
            <button
              className="link float-end"
              type="button"
              onClick={() => {
                change("forgot");
                tell("");
              }}
            >
              Forgot password?
            </button>
          )}
          <button className="btn btn-primary w-100 mt-4" disabled={isSubmitting}>
            {isSubmitting ? (
              <Spinner size="sm" />
            ) : mode === "login" ? (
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
          {waiting && isSubmitting && !note && (
            <div role="status" className="note">
              Connecting to Maarto… The server may take a minute to wake up. Keep this page open.
            </div>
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
  Overview: "grid",
  Employees: "people",
  Attendance: "calendar2-check",
  Leave: "calendar2-week",
  Payroll: "wallet2",
  Payslips: "file-earmark-text",
  Reports: "bar-chart",
  Settings: "sliders",
  Salary: "wallet2",
  Profile: "person",
  Help: "question-circle",
  "Support Tickets": "inbox",
};
const slug = (name: string) => name.toLowerCase().replaceAll(" ", "-");
function App() {
  const [session, enter] = useState<Session | null>(null),
    [collapsed, toggle] = useState(false),
    [notice, notify] = useState("");
  const path = useLocation().pathname.slice(1);
  const admin = session?.role === "ADMIN";
  const [restoring, setRestoring] = useState(shouldRestore);
  useEffect(() => {
    if (!restoring) return;
    const controller = new AbortController();
    const { signal } = controller;
    const timer = window.setTimeout(() => {
      controller.abort();
      setRestoring(false);
      notify("The server is slow to respond. Sign in below or refresh to reconnect.");
    }, 15000);
    restore(signal).then((saved) => {
      if (!signal.aborted) enter(saved);
    }).catch((error) => {
      if (!signal.aborted) notify(error.message || "Unable to reconnect. Please sign in.");
    }).finally(() => {
      if (!signal.aborted) setRestoring(false);
    });
    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [restoring]);
  const [pending, setPending] = useState(0);
  const supportPage = admin ? "Support Tickets" : "Help";
  useEffect(() => {
    if (!admin) return;
    let active = true;
    const update = () => {
      if (!document.hidden) api.get<number>("/admin/tickets/count")
        .then(({ data }) => { if (active) setPending(data); })
        .catch(() => {});
    };
    update();
    const timer = window.setInterval(update, 30000);
    window.addEventListener("focus", update);
    return () => {
      active = false;
      window.clearInterval(timer);
      window.removeEventListener("focus", update);
    };
  }, [admin]);
  const pages = session
    ? admin
      ? ["Overview", "Employees", "Attendance", "Payroll", "Payslips", "Reports", supportPage, "Settings"]
      : ["Overview", "Attendance", "Leave", "Salary", "Payslips", supportPage, "Profile"]
    : [];
  const page = pages.find((x) => slug(x) === path) || "Overview";
  return (
    <>
      {restoring ? (
        <main className="vh-100 d-flex flex-column align-items-center justify-content-center p-4 text-center">
          <h1 className="h4" role="status">Opening Maarto…</h1>
          <p>Reconnecting to your account. The server may be waking up.</p>
          <button type="button" className="btn btn-primary" onClick={() => setRestoring(false)}>
            Sign in instead
          </button>
        </main>
      ) : session ? (
        <div className={"shell " + (collapsed ? "fold" : "")}>
          <aside>
            <Brand />
            <small>WORKSPACE</small>
            {pages.map((p) => (
              <NavLink
                key={p}
                title={p}
                to={p === "Overview" ? "/" : "/" + slug(p)}
                onClick={() => {
                  if (innerWidth < 800) toggle(false);
                }}
              >
                <i className={"bi bi-" + icons[p]} />
                <span>{p}</span>
                {admin && p === supportPage && pending > 0 && <span className="ticket-count">{pending}</span>}
              </NavLink>
            ))}
            <button onClick={logout} title="Sign out">
              <i className="bi bi-box-arrow-left" />
              <span>Sign out</span>
            </button>
          </aside>
          <div className="work">
            <header>
              <button aria-label="Toggle navigation" onClick={() => toggle(!collapsed)}>
                <i className="bi bi-list" />
              </button>
              <strong>Maarto Payroll Management</strong>
              <NavLink className="support-link" to={"/" + slug(supportPage)} title={supportPage}
                onClick={() => { if (innerWidth < 800) toggle(false); }}>
                <i className={"bi bi-" + icons[supportPage]} /> {admin ? "Tickets" : "Help"}
                {admin && pending > 0 && <span className="ticket-count">{pending}</span>}
              </NavLink>
              <span className="role">
                <i className="bi bi-person-circle" /> {admin ? "Administrator" : "Employee"}
              </span>
            </header>
            {page === supportPage
              ? <Support admin={admin} notify={notify} setPending={setPending} />
              : <Workspace key={page} page={page} admin={admin} notify={notify} />}
            <nav className="mobile-nav" aria-label="Primary navigation">
              {pages.slice(0, 5).map((p) => (
                <NavLink key={p} to={p === "Overview" ? "/" : "/" + p.toLowerCase()}>
                  <i className={"bi bi-" + icons[p]} />
                  <span>{p}</span>
                </NavLink>
              ))}
            </nav>
          </div>
        </div>
      ) : (
        <Login enter={enter} />
      )}
      <PwaControls employee={session?.role === "EMPLOYEE"} notify={notify} />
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
