import { useEffect, useState, useRef } from "react";
import { api } from "./client";
import "./push.css";

type Profile = {
  name: string;
  owner: number;
  birthday: boolean;
  tomorrow: number;
  config: Record<string, string>;
};
const installationKey = "maarto-fcm";

async function register(profile: Profile) {
  if (!("Notification" in window) || !navigator.serviceWorker)
    throw Error("Install the app or use a supported browser.");
  if ((await Notification.requestPermission()) !== "granted")
    throw Error("Allow notifications in your browser settings.");
  const [sdk, fcm] = await Promise.all([
    import("firebase/app"),
    import("firebase/messaging"),
  ]);
  if (!(await fcm.isSupported()))
    throw Error("This device does not support Firebase messaging.");
  const { vapidKey, ...options } = profile.config;
  const app = sdk.getApps()[0] || sdk.initializeApp(options);
  const serviceWorkerRegistration = await navigator.serviceWorker.register(
    "/firebase-messaging-sw.js",
    { scope: "/fcm/" },
  );
  const token = await fcm.getToken(fcm.getMessaging(app), {
    vapidKey,
    serviceWorkerRegistration,
  });
  if (!token) throw Error("Registration failed. Try again.");
  const installation =
    localStorage.getItem(installationKey) || crypto.randomUUID();
  await api.post("/employee/device", { installation, token });
  localStorage.setItem(installationKey, installation);
}

export function Celebration({
  home,
  settings,
}: {
  home: boolean;
  settings: boolean;
}) {
  const [data, set] = useState<Profile>();
  const [notice, show] = useState("");
  const [enabled, enable] = useState(!!localStorage.getItem(installationKey));
  const [busy, wait] = useState(false);
  useEffect(() => {
    let alive = true,
      timer = 0;
    async function load() {
      clearTimeout(timer);
      try {
        const { data: p } = await api.get<Profile>("/employee/celebration");
        if (!alive) return;
        set(p);
        timer = window.setTimeout(
          load,
          Math.max(1000, Math.min(3600000, p.tomorrow - Date.now() + 100)),
        );
        if (
          localStorage.getItem(installationKey) &&
          window.Notification?.permission === "granted" &&
          p.config.apiKey
        )
          await register(p).catch(() =>
            show(
              "Could not renew push registration. Check notification settings.",
            ),
          );
      } catch {
        if (alive) timer = window.setTimeout(load, 60000);
      }
    }
    void load();
    const resume = () => {
      if (!document.hidden) void load();
    };
    document.addEventListener("visibilitychange", resume);
    return () => {
      alive = false;
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", resume);
    };
  }, []);
  useEffect(() => {
    if (!data?.birthday) return;
    const timer = setTimeout(
      () => set((p) => p && { ...p, birthday: false }),
      Math.max(0, data.tomorrow - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [data]);
  if (!data) return null;
  async function toggle() {
    wait(true);
    show("");
    try {
      if (enabled) {
        await api.delete(
          "/employee/device/" + localStorage.getItem(installationKey),
        );
        localStorage.removeItem(installationKey);
        enable(false);
      } else if (data) {
        await register(data);
        enable(true);
      }
    } catch (e) {
      show((e as Error).message);
    } finally {
      wait(false);
    }
  }
  return (
    <>
      {data.birthday && (
        <section className={"birthday" + (home ? "" : " compact")}>
          <div aria-hidden="true" className="party">
            {Array.from({ length: 28 }, (_, i) => (
              <i
                key={i}
                style={{
                  left: ((i * 37) % 100) + "%",
                  animationDelay: -(((Date.now() / 1000) % 7) + i * 0.43) + "s",
                  background: ["#ff762e", "#16b886", "#ecc346", "#e56b99"][
                    i % 4
                  ],
                }}
              />
            ))}
            <b>🎈</b>
            <b>🎈</b>
            <b>🎈</b>
            <b>🎈</b>
          </div>
          <div className="wish">
            <span aria-hidden="true">✨ 🎂 ✨</span>
            <h2>HAPPY BIRTHDAY!</h2>
            <strong>Dear {data.name},</strong>
            {home && (
              <p>
                Wishing you a wonderful birthday filled with happiness, success
                and beautiful moments. Have an amazing year ahead!
              </p>
            )}
          </div>
        </section>
      )}
      {settings && (
        <section className="panel push-opt">
          <h3>Scheduled alerts & birthdays</h3>
          {data.config.apiKey ? (
            <button
              className="btn btn-primary"
              disabled={busy}
              onClick={toggle}
            >
              {enabled ? "Disable" : "Enable"} on this device
            </button>
          ) : (
            <p>
              Turn on phone notifications below to receive alerts alongside your inbox messages.
            </p>
          )}
          <div role="status">{notice}</div>
        </section>
      )}
    </>
  );
}

type Person = { id: number; person: string; code: string; label: string; registrations: number };
type Job = {
  id: number;
  title: string;
  body: string;
  targets: number[];
  state: string;
  starts: number;
  next_ms: number;
  until_ms: number;
  interval_min: number;
  max_runs: number;
  successes: number;
  failures: number;
  pending: number;
  last_sent: number;
  birthday: boolean;
};
type Log = Person & {
  title: string;
  body: string;
  scheduled: number;
  sent: number;
  state: string;
  attempts: number;
  failure_reason?: string;
  interval_min: number;
};
type Board = { jobs: Job[]; people: Person[]; zone: string; ready: boolean };
const blank = {
  id: undefined as number | undefined,
  title: "",
  body: "",
  targets: [] as number[],
  start: "",
  end: "",
  minutes: 0,
  limit: 1,
};
const choices = [15, 30, 60, 180, 360, 720, 1440, 10080];
const frequency = (m: number) =>
  m === 10080
    ? "Weekly"
    : m === 1440
      ? "Daily"
      : m >= 60 && m % 60 === 0
        ? m / 60 + " h"
        : m
          ? m + " min"
          : "Once";
const normalize = (s: string) =>
  JSON.parse(s, (_, v) =>
    v && typeof v === "object" && !Array.isArray(v)
      ? Object.fromEntries(
          Object.entries(v).map(([k, val]) => [k.toLowerCase(), val]),
        )
      : v,
  );
export function PushManagerPage() {
  const [board, set] = useState<Board>();
  const [draft, edit] = useState(blank);
  const [mode, choose] = useState("All employees");
  const [departments, select] = useState<string[]>([]);
  const [page, go] = useState(0);
  const [revision, reload] = useState(0);
  const [log, view] = useState<{ id: number; offset: number; items: Log[] }>();
  const [repeat, toggle] = useState(false);
  const [custom, adjust] = useState(false);
  const [later, schedule] = useState(false);
  const [busy, wait] = useState(false);
  const [notice, show] = useState("");
  const form = useRef<HTMLFormElement>(null);
  useEffect(() => {
    let alive = true;
    const load = () =>
      api
        .get<Board>("/admin/push?page=" + page, {
          transformResponse: normalize,
        })
        .then((r) => {
          if (alive) set(r.data);
        })
        .catch((e) => {
          if (alive) show(e.message);
        });
    void load();
    const timer = setInterval(() => {
      if (!document.hidden) void load();
    }, 30000);
    return () => {
      alive = false;
      clearInterval(timer);
    };
  }, [page, revision]);
  if (!board) return <p role="status">{notice || "Loading schedules…"}</p>;
  const { people, jobs, zone } = board;
  const time = (ms: number) =>
    ms ? new Date(ms).toLocaleString("en-IN", { timeZone: zone }) : "—";
  const local = (ms: number) =>
    ms
      ? new Date(ms)
          .toLocaleString("sv-SE", { timeZone: zone })
          .slice(0, 16)
          .replace(" ", "T")
      : "";
  const targets =
    mode === "All employees"
      ? people.map((p) => p.id)
      : mode === "Departments"
        ? people.filter((p) => departments.includes(p.label)).map((p) => p.id)
        : draft.targets;
  const missing = people.filter(p=>targets.includes(p.id) && !p.registrations);
  function reset(j?: Job) {
    edit(
      j
        ? {
            ...blank,
            id: j.id,
            title: j.title,
            body: j.body,
            targets: j.targets,
            start: local(j.next_ms),
            end: local(j.until_ms),
            minutes: j.interval_min,
            limit: j.max_runs,
          }
        : blank,
    );
    choose(j ? "Selected employees" : "All employees");
    select([]);
    schedule(!!j);
    toggle(!!j?.interval_min);
    adjust(!!j && !choices.includes(j.interval_min));
    form.current?.scrollIntoView();
  }
  async function perform(path: string, payload?: object) {
    wait(true);
    show("");
    try {
      await api.post("/admin/push" + path, payload);
      if (payload) {
        reset();
        go(0);
      }
      reload((v) => v + 1);
      show(
        payload
          ? "Schedule saved. Check history for delivery results."
          : "Schedule updated.",
      );
    } catch (e) {
      show((e as Error).message);
    } finally {
      wait(false);
    }
  }
  async function history(id: number, offset: number) {
    try {
      view({
        id,
        offset,
        items: (
          await api.get<Log[]>("/admin/push/" + id + "?page=" + offset, {
            transformResponse: normalize,
          })
        ).data,
      });
    } catch (e) {
      show((e as Error).message);
    }
  }
  return (
    <div className="push-page">
      <h1>Push Notification Management</h1>
      {!board.ready && (
        <p className="alert alert-warning">
          Phone delivery is unavailable. Messages will still reach employee inboxes.
        </p>
      )}
      {board.ready && <p className="alert alert-success">Messages go to the employee inbox and to devices with notifications enabled.</p>}
      {board.ready && missing.length > 0 && <details className="alert alert-warning">
        <summary>Inbox only · {missing.length} selected without a registered device</summary>
        <p>{missing.map(p=>p.code+" · "+p.person).join(", ")}</p>
        Ask each employee to open Notifications on their phone and select Turn notifications on.
      </details>}
      <form
        ref={form}
        className="panel"
        onSubmit={(e) => {
          e.preventDefault();
          void perform("", {
            ...draft,
            targets,
            start: later ? draft.start : null,
            end: (repeat && draft.end) || null,
            minutes: repeat ? draft.minutes : 0,
            limit: repeat ? draft.limit : 1,
          });
        }}
      >
        <h3>{draft.id ? "Edit schedule" : "New notification"}</h3>
        <label>
          Title
          <input
            required
            maxLength={120}
            value={draft.title}
            onChange={(e) => edit({ ...draft, title: e.target.value })}
          />
        </label>
        <label>
          Message
          <textarea
            required
            maxLength={750}
            value={draft.body}
            onChange={(e) => edit({ ...draft, body: e.target.value })}
          />
        </label>
        <label>
          Recipients · {targets.length} selected
          <select
            value={mode}
            onChange={(e) => {
              choose(e.target.value);
              edit({ ...draft, targets: [] });
            }}
          >
            {[
              "All employees",
              "Selected employees",
              "Departments",
              "Individual employee",
            ].map((m) => (
              <option key={m}>{m}</option>
            ))}
          </select>
        </label>
        {mode !== "All employees" && (
          <div className="push-list">
            {mode === "Departments"
              ? [...new Set(people.map((p) => p.label))].map((d) => (
                  <label key={d}>
                    <input
                      type="checkbox"
                      checked={departments.includes(d)}
                      onChange={(e) =>
                        select(
                          e.target.checked
                            ? [...departments, d]
                            : departments.filter((v) => v !== d),
                        )
                      }
                    />
                    {d}
                  </label>
                ))
              : people.map((p) => (
                  <label key={p.id}>
                    <input
                      type={
                        mode === "Individual employee" ? "radio" : "checkbox"
                      }
                      checked={targets.includes(p.id)}
                      onChange={(e) =>
                        edit({
                          ...draft,
                          targets:
                            mode === "Individual employee"
                              ? [p.id]
                              : e.target.checked
                                ? [...targets, p.id]
                                : targets.filter((v) => v !== p.id),
                        })
                      }
                    />
                    {p.code} · {p.person} · {p.registrations ? "Device registered" : "Inbox only"}
                  </label>
                ))}
          </div>
        )}
        <div className="push-row">
          <label>
            <input
              type="checkbox"
              checked={later}
              onChange={(e) => schedule(e.target.checked)}
            />{" "}
            Schedule for later
          </label>
          <label>
            <input
              type="checkbox"
              checked={repeat}
              onChange={(e) => {
                toggle(e.target.checked);
                if (!draft.minutes) edit({ ...draft, minutes: 15, limit: 4 });
              }}
            />{" "}
            Repeat
          </label>
          <small>{zone}</small>
        </div>
        {later && (
          <label>
            Start date and time
            <input
              type="datetime-local"
              required
              value={draft.start}
              onChange={(e) => edit({ ...draft, start: e.target.value })}
            />
          </label>
        )}
        {repeat && (
          <>
            <div className="push-row">
              <label>
                Repeat every
                <select
                  value={custom ? "custom" : draft.minutes}
                  onChange={(e) => {
                    adjust(e.target.value === "custom");
                    edit({ ...draft, minutes: Number(e.target.value) || 120 });
                  }}
                >
                  {choices.map((m) => (
                    <option key={m} value={m}>
                      {frequency(m)}
                    </option>
                  ))}
                  <option value="custom">Custom</option>
                </select>
              </label>
              {custom && (
                <label>
                  Minutes
                  <input
                    required
                    type="number"
                    min={1}
                    max={525600}
                    value={draft.minutes || ""}
                    onChange={(e) =>
                      edit({ ...draft, minutes: +e.target.value })
                    }
                  />
                </label>
              )}
              <label>
                Maximum sends including first
                <input
                  required
                  type="number"
                  min={2}
                  max={10000}
                  value={draft.limit || ""}
                  onChange={(e) => edit({ ...draft, limit: +e.target.value })}
                />
              </label>
              <label>
                End date and time (optional)
                <input
                  type="datetime-local"
                  value={draft.end}
                  onChange={(e) => edit({ ...draft, end: e.target.value })}
                />
              </label>
            </div>
            <small>
              Repeat duration up to{" "}
              {frequency(draft.minutes * (draft.limit - 1))}. The earlier limit
              wins.
            </small>
          </>
        )}
        <div className="push-row">
          <button
            className="btn btn-primary"
            disabled={busy || !targets.length}
          >
            {draft.id
              ? "Save future deliveries"
              : later
                ? "Schedule"
                : "Send now"}
          </button>
          {draft.id && (
            <button
              type="button"
              className="btn btn-light"
              onClick={() => reset()}
            >
              Discard edits
            </button>
          )}
        </div>
      </form>
      <p role="status">{notice}</p>
      <h2>Notification history</h2>
      <small>
        Device counts reflect push provider acceptance. Employees without a
        registered device count as failed.
      </small>
      {jobs.map((j) => (
        <article key={j.id} className="panel">
          <strong>{j.title}</strong> ·{" "}
          {j.state === "Complete"
            ? j.pending
              ? "Processing"
              : j.failures
                ? j.successes
                  ? "Partially Failed"
                  : "Failed"
                : "Sent"
            : j.state}
          <p>{j.body}</p>
          <details>
            <summary>{j.targets.length} recipients</summary>
            {people
              .filter((p) => j.targets.includes(p.id))
              .map((p) => p.code + " " + p.person)
              .join(", ")}
          </details>
          <p>
            {frequency(j.interval_min)} · Start {time(j.starts)} · Last sent{" "}
            {time(j.last_sent)} · Next{" "}
            {j.state === "Scheduled" ? time(j.next_ms) : "—"}
          </p>
          <p>
            {j.successes} sent · {j.failures} failed · {j.pending} processing
          </p>
          <div className="push-row">
            <button
              onClick={() =>
                log?.id === j.id ? view(undefined) : history(j.id, 0)
              }
            >
              Delivery details
            </button>
            {!j.birthday && ["Scheduled", "Paused"].includes(j.state) && (
              <>
                <button onClick={() => reset(j)}>Edit</button>
                <button
                  disabled={busy}
                  onClick={() =>
                    perform(
                      "/" +
                        j.id +
                        (j.state === "Paused" ? "/resume" : "/pause"),
                    )
                  }
                >
                  {j.state === "Paused" ? "Resume" : "Pause"}
                </button>
                <button
                  disabled={busy}
                  onClick={() =>
                    confirm(
                      "Cancel future deliveries? History will be retained.",
                    ) && perform("/" + j.id + "/delete")
                  }
                >
                  Delete
                </button>
              </>
            )}
          </div>
          {log?.id === j.id && (
            <div>
              {!log.items.length && "No deliveries yet."}
              {log.items.map((r, i) => (
                <p key={i}>
                  {r.code} · {r.person} · {r.title} — {r.body} ·{" "}
                  {frequency(r.interval_min)} · Scheduled {time(r.scheduled)} ·{" "}
                  {r.state} · Sent {time(r.sent)} · Attempts {r.attempts}
                  {r.state !== "Sent" && <strong className="d-block">
                    {r.failure_reason || (r.state === "Failed" ? (r.attempts === 0 ? "No registered device at send time." : "Earlier delivery failed. Test the phone for current status.") : "Waiting for delivery.")}
                  </strong>}
                </p>
              ))}
              <button
                disabled={!log.offset}
                onClick={() => history(j.id, log.offset - 1)}
              >
                Previous deliveries
              </button>
              <button
                disabled={log.items.length < 50}
                onClick={() => history(j.id, log.offset + 1)}
              >
                More deliveries
              </button>
            </div>
          )}
        </article>
      ))}
      <button disabled={!page} onClick={() => go(page - 1)}>
        Previous
      </button>
      <button disabled={jobs.length < 30} onClick={() => go(page + 1)}>
        Next
      </button>
    </div>
  );
}
