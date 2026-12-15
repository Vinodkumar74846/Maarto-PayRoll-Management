import { useEffect, useState } from "react";
import { Modal } from "react-bootstrap";
import { api } from "./client";

const states = { OPEN: "Open", IN_PROGRESS: "In progress", RESOLVED: "Resolved" };
type Ticket = {
  id: number; version: number; subject: string; category: string; period?: string;
  person: string; code: string; updatedAt: string; state: keyof typeof states;
};
type Thread = {
  ticket: Ticket;
  messages: { body: string; admin: boolean; resolution: boolean; createdAt: string }[];
};
const date = (stamp: string) => new Date(stamp).toLocaleString("en-IN", {
  day: "numeric", month: "short", year: "numeric", hour: "numeric", minute: "2-digit",
});

function Status({ ticket }: { ticket: Ticket }) {
  return <span className={"ticket-status " + ticket.state}>{states[ticket.state]}</span>;
}

type Props = { admin: boolean; notify: (s: string) => void; setPending: (n: number) => void };
export default function Support({ admin, notify, setPending }: Props) {
  const base = admin ? "/admin/tickets" : "/employee/tickets";
  const [items, setItems] = useState<Ticket[]>(), [filter, setFilter] = useState("ALL");
  const [query, search] = useState(""), [refresh, reload] = useState(0);
  const [selected, select] = useState<number | "new">(), [thread, show] = useState<Thread>();
  const [body, write] = useState(""), [busy, saving] = useState(false);
  const [error, fail] = useState(""), [listError, warn] = useState("");
  const creating = selected === "new";
  const ticket = thread?.ticket;

  useEffect(() => {
    let active = true;
    const update = async () => {
      try {
        const { data } = await api.get<Ticket[]>(base);
        if (!active) return;
        setItems(data);
        if (admin) setPending(data.filter((t) => t.state !== "RESOLVED").length);
        warn("");
      } catch (e) {
        if (active) warn((e as Error).message);
      }
    };
    const tick = () => { if (!document.hidden) void update(); };
    void update();
    const timer = window.setInterval(tick, 20000);
    window.addEventListener("focus", tick);
    return () => { active = false; clearInterval(timer); window.removeEventListener("focus", tick); };
  }, [base, admin, refresh, setPending]);

  const latest = items?.find((t) => t.id === selected)?.version;
  useEffect(() => {
    if (typeof selected !== "number" || (ticket && ticket.version >= (latest ?? 0))) return;
    let active = true;
    api.get<Thread>(base + "/" + selected)
      .then(({ data }) => { if (active) show(data); })
      .catch((e) => { if (active) fail(e.message); });
    return () => { active = false; };
  }, [base, selected, latest, ticket]);

  function open(id?: number | "new") {
    select(id);
    show(undefined);
    write("");
    fail("");
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy || !body.trim()) return;
    const form = new FormData(event.currentTarget);
    const resolve = (event.nativeEvent as SubmitEvent).submitter?.getAttribute("value") === "resolve";
    const url = creating ? base : base + "/" + selected + (resolve ? "/resolve" : "/reply");
    saving(true);
    fail("");
    try {
      const input = creating
        ? { subject: form.get("subject"), category: form.get("category"), period: form.get("period"), body }
        : { version: ticket?.version, body };
      const { data } = await api.post<Thread>(url, input);
      if (creating) { search(""); setFilter("ALL"); }
      show(data);
      select(data.ticket.id);
      write("");
      setItems((prev) => [data.ticket, ...(prev ?? []).filter((t) => t.id !== data.ticket.id)]);
      notify(creating ? "Ticket submitted" : resolve ? "Ticket resolved" : "Reply sent");
    } catch (e) {
      fail((e as Error).message);
    } finally {
      saving(false);
      reload((n) => n + 1);
    }
  }

  const visible = items?.filter((t) =>
    (filter === "ALL" || filter === t.state) &&
    [t.code, t.person, t.subject, t.category, "#" + t.id, t.period].join(" ").toLowerCase().includes(query.trim().toLowerCase())
  );
  return (
    <main className="content support">
      <div className="bar title">
        <div>
          <div className="kicker">{admin ? "Administration" : "Employee portal"}</div>
          <h1>{admin ? "Support Tickets" : "Help"}</h1>
        </div>
        {!admin && <button className="btn btn-primary" onClick={() => open("new")}>+ Raise ticket</button>}
      </div>
      <p>{admin ? "Review employee questions, reply and record how each issue was resolved."
        : "Something wrong with attendance, salary or a payslip? Raise a ticket and track the reply here."}</p>
      <section className="panel">
        <div className="bar">
          <h3>{admin ? "Employee requests" : "My tickets"} <small>{visible?.length}</small></h3>
          <div className="buttons">
            <input type="search" className="form-control" aria-label="Search tickets" value={query}
              onChange={(e) => search(e.target.value)} placeholder={admin ? "Name, ID or subject" : "Ticket or subject"} />
            <select className="form-select" aria-label="Ticket status" value={filter} onChange={(e) => setFilter(e.target.value)}>
              <option value="ALL">All statuses</option>
              {Object.entries(states).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
            <button className="link" onClick={() => reload((n) => n + 1)}>Refresh</button>
          </div>
        </div>
        {listError && <p role="alert" className="text-danger">{listError}</p>}
        {!items && !listError && <p className="empty">Loading tickets…</p>}
        {visible?.length === 0 && <p className="empty">{items?.length ? "No matching tickets." : "No tickets yet."}</p>}
        {visible?.map((t) => (
          <button key={t.id} className="ticket-row" onClick={() => open(t.id)}>
            <span>
              <small>#{t.id} · {t.category}{t.period && " · " + t.period}</small>
              <strong>{t.subject}</strong>
              {admin && <span>{t.person} · {t.code}</span>}
            </span>
            <span><Status ticket={t} /><small>Updated {date(t.updatedAt)}</small></span>
          </button>
        ))}
      </section>
      <Modal show={selected !== undefined} onHide={() => { if (!busy) open(); }} centered scrollable>
        <Modal.Header closeButton={!busy}>
          <Modal.Title>{creating ? "Raise a ticket" : "Ticket #" + selected}</Modal.Title>
        </Modal.Header>
        <Modal.Body>
          {ticket && <div className="ticket-info">
            <div className="bar"><small>{ticket.category} {ticket.period}</small><Status ticket={ticket} /></div>
            <h3>{ticket.subject}</h3>
            {admin && <p>{ticket.person} · {ticket.code}</p>}
            {thread?.messages.map((m, i) => (
              <section className={"ticket-message" + (m.admin ? " staff-message" : "")} key={i}>
                <small>{m.resolution ? "Resolution" : m.admin ? "Admin" : ticket.person} · {date(m.createdAt)}</small>
                <p>{m.body}</p>
              </section>
            ))}
          </div>}
          {!creating && !thread && !error && <p>Loading conversation…</p>}
          {(creating || (ticket && ticket.state !== "RESOLVED")) && (
            <form id="ticket-form" onSubmit={submit} className="ticket-form">
              {creating && <>
                <label>Category<select className="form-select" name="category">
                  {["Attendance","Salary","Payslip","Leave","Other"].map((c) => <option key={c}>{c}</option>)}
                </select></label>
                <label>Related month (optional)<input className="form-control" type="month" name="period" /></label>
                <label>Subject<input className="form-control" name="subject" required maxLength={120}
                  placeholder="For example, missing half day" /></label>
              </>}
              <label>{creating ? "Describe the issue" : admin ? "Reply or resolution note" : "Reply"}
                <textarea className="form-control" required maxLength={2000} rows={4} value={body}
                  onChange={(e) => write(e.target.value)} disabled={busy} />
              </label>
              <small>{admin ? "Resolving a ticket does not change attendance or payroll."
                : "Do not include passwords or bank account numbers."}</small>
            </form>
          )}
          {error && <div className="alert alert-danger mt-2" role="alert">{error}</div>}
        </Modal.Body>
        <Modal.Footer>
          <button className="btn btn-light" disabled={busy} onClick={() => open()}>Close</button>
          {(creating || (ticket && ticket.state !== "RESOLVED")) && <>
            <button form="ticket-form" type="submit" className="btn btn-primary" disabled={busy || !body.trim()}>
              {creating ? "Submit ticket" : "Send reply"}
            </button>
            {admin && <button form="ticket-form" type="submit" value="resolve" className="btn btn-success"
              disabled={busy || !body.trim()}>Resolve ticket</button>}
          </>}
        </Modal.Footer>
      </Modal>
    </main>
  );
}
