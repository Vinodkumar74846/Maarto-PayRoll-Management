import { useEffect, useState } from "react";
import { currentMonth } from "./period";
import { Link, useSearchParams } from "react-router-dom";
import { Spinner } from "react-bootstrap";
import Editor, { Details, Breakdown, label, money, type Row } from "./Editor";
import { api, changePassword, download } from "./client";
import { NotificationSettings } from "./Pwa";
function Dashboard({ summary }: { summary: Row }) {
  const paidMonth = summary.lastPaidMonth
    ? new Date(summary.lastPaidMonth + "-01T12:00:00").toLocaleDateString(undefined, {
        month: "long",
        year: "numeric",
      })
    : "last month";
  return (
    <div className="stats homepage-stats">
      <div>
        <i className="bi bi-people" />
        <span>Total employees</span>
        <strong>{summary.totalEmployees ?? 0}</strong>
      </div>
      <div>
        <i className="bi bi-wallet2" />
        <span>Total salary paid ({paidMonth})</span>
        <strong>{money(Number(summary.salaryPaidLastMonth || 0))}</strong>
      </div>
    </div>
  );
}
function EmployeeOverview({
  summary,
  notify,
}: {
  summary: Row;
  notify: (message: string) => void;
}) {
  const employee: Row = summary.profile.data;
  const months: Row[] = summary.months || [];
  const attendanceCount = months.filter((month) => month.attendance).length;
  const payslipCount = months.filter((month) => month.payroll).length;
  const paidLeaveDays = months.reduce((total, month) => total + (month.attendance?.paid || 0), 0);
  const unpaidLeaveDays = months.reduce((total, month) => total + (month.attendance?.unpaid || 0), 0);
  const monthName = (period: string) =>
    new Date(period + "-01T12:00:00").toLocaleDateString(undefined, {
      month: "long",
      year: "numeric",
    });
  return (
    <>
      <section className="panel employee-welcome">
        <div>
          <div className="kicker">EMPLOYEE PAYROLL</div>
          <h2>Welcome back, {employee.person}</h2>
          <p>
            {employee.code} · {employee.department} · {employee.designation}
          </p>
        </div>
        <Link className="btn btn-light" to="/attendance">
          View attendance
        </Link>
      </section>
      <div className="stats">
        {[
          ["calendar-check", "Attendance months", `${attendanceCount} of 3`],
          ["file-earmark-check", "Published payslips", `${payslipCount} of 3`],
          ["calendar2-check", "Paid leave days", paidLeaveDays],
          ["calendar2-x", "Unpaid leave days", unpaidLeaveDays],
          ["person-check", "PF deduction", employee.applicable ? "Enabled" : "Not applied"],
          ["calendar2-week", "Date joined", employee.joined],
        ].map(([icon, title, value]) => (
          <div key={title}>
            <i className={"bi bi-" + icon} />
            <span>{title}</span>
            <strong>{value}</strong>
          </div>
        ))}
      </div>
      <section className="panel employee-months">
        <div className="bar employee-months-heading">
          <div>
            <h3>Attendance &amp; salary history</h3>
            <p>Previous three completed months</p>
          </div>
          <Link to="/payslips?history=all">
            Full salary history <i className="bi bi-arrow-right" />
          </Link>
        </div>
        <div className="month-grid">
          {months.map((month) => {
            const attendance = month.attendance;
            const pay = month.payroll;
            const data = pay?.data;
            return (
              <article className="month-card" key={month.period}>
                <div className="bar month-heading">
                  <h3>{monthName(month.period)}</h3>
                  {pay && <span className={"pill " + pay.state}>{pay.state}</span>}
                </div>
                <section>
                  <h4>Attendance</h4>
                  {attendance ? (
                    <div className="month-metrics">
                      {[
                        ["Scheduled", attendance.scheduled],
                        ["Total attended days", attendance.present],
                        ["Paid leave", attendance.paid],
                        ["Unpaid leave", attendance.unpaid],
                        ["Half days", attendance.halves],
                        ["Sundays worked", attendance.sundays],
                      ].map(([label, value]) => (
                        <div key={label}>
                          <span>{label}</span>
                          <strong>{value}</strong>
                        </div>
                      ))}
                    </div>
                  ) : (
                    <p className="month-empty">Attendance has not been recorded for this month.</p>
                  )}
                </section>
                <section>
                  <h4>Salary &amp; payslip</h4>
                  {data ? (
                    <>
                      <div className="month-metrics">
                        <div>
                          <span>Total earnings</span>
                          <strong>{money(Number(data.gross))}</strong>
                        </div>
                        <div>
                          <span>Deductions</span>
                          <strong>{money(Number(data.deducted))}</strong>
                        </div>
                        <div>
                          <span>Net pay</span>
                          <strong>{money(Number(data.net))}</strong>
                        </div>
                      </div>
                      <button
                        className="btn btn-light mt-3"
                        onClick={() =>
                          download(
                            "/employee/payslips/" + pay.id + "/download",
                            employee.code + "-" + month.period + ".pdf",
                          ).catch((e) => notify(e.message))
                        }
                      >
                        <i className="bi bi-download" /> Download payslip
                      </button>
                    </>
                  ) : (
                    <p className="month-empty">
                      No published payslip yet. It will appear after your admin calculates, approves, and
                      publishes payroll.
                    </p>
                  )}
                </section>
              </article>
            );
          })}
        </div>
      </section>
    </>
  );
}

function EmployeeDetails({ profile }: { profile: Row }) {
  const data = profile.data;
  return (
    <main className="content">
      <div className="bar title">
        <div>
          <h1>Employee details</h1>
          <p>{data.code} · {data.person}</p>
        </div>
        <Link className="btn btn-light" to="/employees">Back to Employees</Link>
      </div>
      <section className="panel employee-details">
        <h3>Personal details</h3>
        <Details data={{ person: data.person, email: data.email, dateOfBirth: data.dateOfBirth }} />
      </section>
      <section className="panel employee-details">
        <h3>Employment details</h3>
        <Details data={{
          code: data.code,
          designation: data.designation,
          department: data.department,
          joined: data.joined,
          accountStatus: profile.deletedAt ? "Deleted history" : profile.enabled ? "Active" : "Inactive",
          gross: data.gross,
          basic: data.basic,
          applicable: data.applicable,
          pan: data.pan,
          uan: data.uan,
          member: data.member,
        }} />
      </section>
      <section className="panel employee-details">
        <h3>Bank details</h3>
        <Details data={{ bank: data.bank, numberText: data.numberText, ifsc: data.ifsc }} />
      </section>
      <section className="panel employee-details">
        <h3>Address</h3>
        <Details data={{ area: data.area, city: data.city, pincode: data.pincode, state: data.state }} />
      </section>
    </main>
  );
}

const personalFields = ["dateOfBirth", "pan", "area", "city", "pincode", "state"];

function MyProfile({ profile, saved }: { profile: Row; saved: (value: Row) => void }) {
  const [editing, edit] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, fail] = useState("");
  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const data: Row = { version: profile.version };
    for (const key of personalFields) data[key] = form.get(key);
    data.dateOfBirth ||= null;
    setBusy(true);
    fail("");
    try {
      const response = await api.put("/employee/profile", data);
      saved(response.data);
      edit(false);
    } catch (e) {
      fail((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="panel">
      <div className="bar">
        <h3>{profile.data.person} · {profile.data.code}</h3>
        {!editing && <button className="btn btn-primary" onClick={() => edit(true)}>Edit profile</button>}
      </div>
      {editing ? (
        <form onSubmit={submit} className="fields mt-3">
          {personalFields.map(key => (
            <label key={key}>{label(key)}
              <input name={key} className="form-control" type={key === "dateOfBirth" ? "date" : "text"}
                inputMode={key === "pincode" ? "numeric" : undefined}
                maxLength={key === "pan" ? 30 : key === "pincode" ? 20 : 120}
                defaultValue={profile.data[key] ?? ""} />
            </label>
          ))}
          {error && <div className="alert alert-danger" role="alert">{error}</div>}
          <div className="buttons">
            <button disabled={busy} type="button" className="btn btn-light" onClick={() => { fail(""); edit(false); }}>Cancel</button>
            <button disabled={busy} className="btn btn-primary">Save changes</button>
          </div>
        </form>
      ) : <Details data={profile.data} />}
    </section>
  );
}

function PasswordSettings({ notify }: { notify: (message: string) => void }) {
  const [busy, setBusy] = useState(false);
  const [error, fail] = useState("");

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    fail("");
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    const currentPassword = String(form.get("currentPassword") || "");
    const newPassword = String(form.get("newPassword") || "");
    const confirmation = String(form.get("confirmPassword") || "");
    if (newPassword !== confirmation) {
      fail("New password and confirmation do not match.");
      return;
    }
    setBusy(true);
    try {
      await changePassword(currentPassword, newPassword, String(form.get("phone")), String(form.get("pin")));
      formElement.reset();
      notify("Password updated.");
    } catch (e) {
      fail((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="panel password-settings">
      <h3>Verify your admin account</h3>
      <p>Enter the registered phone number and fixed PIN. No SMS will be sent.</p>
      <form className="fields" onSubmit={submit}>
        <label>
          Admin phone number
          <input className="form-control" type="tel" inputMode="numeric" name="phone" autoComplete="tel-national" pattern="[0-9]{10}" maxLength={10} placeholder="10 digits" required />
        </label>
        <label>
          4-digit PIN
          <input className="form-control" type="password" inputMode="numeric" name="pin" autoComplete="off" pattern="[0-9]{4}" maxLength={4} required />
        </label>
        <label>
          Current password
          <input className="form-control" type="password" name="currentPassword" autoComplete="current-password" required />
        </label>
        <label>
          New password
          <input className="form-control" type="password" name="newPassword" autoComplete="new-password" minLength={5} maxLength={72} required />
        </label>
        <label>
          Confirm new password
          <input className="form-control" type="password" name="confirmPassword" autoComplete="new-password" minLength={5} maxLength={72} required />
        </label>
        <p>Use at least 5 characters. Updating your password signs out other active sessions.</p>
        {error && <div role="alert" className="text-danger">{error}</div>}
        <button className="btn btn-primary" type="submit" disabled={busy}>
          {busy ? "Updating…" : "Update password"}
        </button>
      </form>
    </section>
  );
}

const financial = ["net", "gross", "deducted", "employeePF", "employerPF", "sundayPay"];
const transitions: Record<string, string> = { DRAFT: "approve", APPROVED: "publish", PUBLISHED: "mark-paid" };
export default function Workspace({
  admin,
  page,
  notify,
  employeeId,
}: {
  admin: boolean;
  page: string;
  notify: (s: string) => void;
  employeeId?: string;
}) {
  const base = admin ? "/admin" : "/employee",
    overview = page === "Homepage",
    staff = page === "Employees",
    attendance = page === "Attendance",
    settings = page === "Settings" && admin,
    profile = page === "Profile" || (!admin && page === "Settings"),
    slips = page === "Payslips",
    employeeDetails = page === "Employee Details",
    notifications = page === "Notifications",
    passwordChange = admin && page === "Change Password";
  const [filters, setFilters] = useSearchParams();
  const fullHistory = !admin && slips && filters.get("history") === "all";
  const [selectedMonth, setMonth] = useState(currentMonth);
  const month = fullHistory ? "" : selectedMonth;
  const [employeeCode, chooseEmployee] = useState(""),
    [options, setOptions] = useState<Row[]>([]),
    [search, find] = useState(""),
    [sort, order] = useState(""),
    [state, filter] = useState("");
  const [index, turn] = useState(0),
    [revision, refresh] = useState(0),
    [busy, spin] = useState(true),
    [error, fail] = useState("");
  const [result, set] = useState<Row>({}),
    [summary, stats] = useState<Row>(),
    [dialog, open] = useState<Row>(),
    [ids, select] = useState<number[]>([]);
  const size = overview ? 6 : 12;
  const route = overview
    ? "dashboard"
    : employeeDetails
      ? "employees/" + employeeId
      : slips && admin
        ? "payroll"
      : profile
        ? "profile"
        : page.toLowerCase();
  const params = {
    employeeCode: admin && attendance ? employeeCode : undefined,
    period: attendance || slips || page === "Payroll" ? month || undefined : undefined,
    q: search,
    state,
    sort,
    page: index,
    size,
  };
  useEffect(() => {
    if (!admin || !attendance) return;
    const controller = new AbortController();
    api.get("/admin/employees/options", { signal: controller.signal })
      .then(({ data }) => setOptions(data))
      .catch(() => {
        if (!controller.signal.aborted) notify("Unable to load employee names. Reopen Attendance to retry.");
      });
    return () => controller.abort();
  }, [admin, attendance, revision]);
  useEffect(() => {
    if (notifications || passwordChange) {
      spin(false);
      return;
    }
    let active = true;
    spin(true);
    fail("");
    select([]);
    const timer = setTimeout(async () => {
      try {
        const { data } = overview && admin
          ? await api.get(base + "/" + route)
          : await api.get(base + "/" + route, { params });
        if (active) {
          if (overview && !admin) {
            set({});
            stats(data);
          } else {
            set(data);
            stats(overview && admin ? data : undefined);
          }
        }
      } catch (e) {
        if (active) fail((e as Error).message);
      } finally {
        if (active) spin(false);
      }
    }, search ? 150 : 0);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [month, search, sort, index, revision, state, page, admin, employeeCode, employeeId, notifications, passwordChange]);
  const rows: Row[] = result.items || [];
  const action = (kind: string, row?: Row, action?: string) => open({ kind, row, action, ids, selected: rows.filter(r => ids.includes(r.id)) });
  function saveFile(url: string, name: string, query = {}) {
    download(base + url, name, query).catch((e) => notify(e.message));
  }
  const columns = staff
    ? ["serial", "person", "designation", "dateOfBirth", "state"]
    : attendance
      ? ["person", "period", "scheduled", "fullDays", "halves", "present", "paid", "unpaid", "sundays", "loss"]
      : ["person", "period", "gross", "deducted", "net", "state"];
  const columnTitle = (k: string) => k === "serial" ? "SI No." :
    k === "person" && staff ? "Employee ID & Name" :
    k === "dateOfBirth" ? "Date of Birth" :
    k === "gross" && !staff ? "Gross earnings" : label(k);
  const showMonth = attendance || page === "Payroll" || slips;
  const canFilter = staff || page === "Payroll" || (slips && admin);
  function cell(r: Row, k: string) {
    const data = staff ? r.data : attendance ? r : r.data;
    const person = staff || attendance ? data : data.employee;
    if (k === "fullDays") return data.present - data.halves;
    if (k === "serial") return index * size + rows.indexOf(r) + 1;
    if (k === "person")
      return (
        <div className="identity">
          <b>{person.person.slice(0, 1)}</b>
          <div>
            {person.person}
            <small>
              {person.code}
              {staff && r.deletedAt && <span className="pill DELETED ms-2">DELETED</span>}
            </small>
          </div>
        </div>
      );
      if (k === "state") return staff ? data.state || "—" : <span className={"pill " + r.state}>{r.state}</span>;
    if (k === "dateOfBirth") return data.dateOfBirth || "—";
    if (k === "period") return data.period || data.attendance.period;
    return financial.includes(k) ? money(data[k]) : data[k];
  }
  function actions(r: Row) {
    if (staff)
      return (
        <>
          <Link to={"/employees/" + r.id}>View</Link>
          {r.deletedAt ? (
            <>
              <button onClick={() => action("Confirm", r, "Restore")}>Restore</button>
              <button className="text-danger" onClick={() => action("Confirm", r, "Delete permanently")}>Delete permanently</button>
            </>
          ) : (
            <>
              <button onClick={() => action("Employees", r)}>Edit</button>
              <button onClick={() => action("Confirm", r, r.enabled ? "Deactivate" : "Activate")}>
                {r.enabled ? "Deactivate" : "Activate"}
              </button>
              <button className="text-danger" onClick={() => action("Confirm", r, "Delete")}>Delete</button>
            </>
          )}
        </>
      );
    if (attendance)
      return (
        <>
          <button onClick={() => action("Attendance", r)}>Edit</button>
          <button onClick={() => action("Calculate", r)}>Calculate</button>
          {admin && <button className="text-danger" onClick={() => action("Delete attendance", r)}>Delete</button>}
        </>
      );
    return (
      <>
        <button onClick={() => action("Preview", r)}>View</button>
        {admin && (page === "Payroll" || slips) && r.state !== "PAID" && (
          <>
            <button onClick={() => action("Confirm", r, transitions[r.state])}>
              {label(transitions[r.state])}
            </button>
            <button onClick={() => action("Confirm", r, "reopen")}>Reopen</button>
          </>
        )}
        {r.state !== "DRAFT" && (
          <button
            title="Download PDF"
            aria-label="Download PDF"
            onClick={() =>
              saveFile(
                "/payslips/" + r.id + "/download",
                r.data.employee.code + "-" + r.data.attendance.period + ".pdf",
              )
            }
          >
            <i className="bi bi-download" />
          </button>
        )}
      </>
    );
  }
  if (employeeDetails) {
    if (busy) return <main className="content"><Spinner /></main>;
    if (error) return <main className="content"><div role="alert" className="alert alert-danger">{error}</div></main>;
    return <EmployeeDetails profile={result} />;
  }
  if (notifications || passwordChange) {
    return (
      <main className="content">
        <div className="bar title"><h1>{page}</h1></div>
        {notifications
          ? <NotificationSettings admin={admin} notify={notify} />
          : <PasswordSettings notify={notify} />}
      </main>
    );
  }
  return (
    <main className="content">
      <div className="bar title">
        <div>
          <h1>{page}</h1>
        </div>
              <div className="buttons">
          {showMonth && (
            <input
              aria-label="Pay period"
              type="month"
              className="form-control"
              value={selectedMonth}
              disabled={fullHistory}
              onChange={(e) => {
                const m = e.target.value;
                setMonth(m);
                turn(0);
              }}
            />
          )}
          {!admin && slips && (
            <label className="d-flex gap-2 align-items-center">
              <input type="checkbox" checked={fullHistory} onChange={(event) => {
                setFilters(event.target.checked ? { history: "all" } : {}, { replace: true });
                turn(0);
              }} />
              All months
            </label>
          )}
          {staff && (
            <>
              <span className="text-muted">{result.total}/50 employees</span>
              <button
                className="btn btn-light"
                onClick={() => saveFile("/employees/export", "employees.csv", params)}
              >
                <i className="bi bi-download" /> Export employees CSV
              </button>
              <button
                className="btn btn-primary"
                disabled={Number(result.total) >= 50}
                onClick={() => action("Employees")}
              >
                + Add employee
              </button>
            </>
          )}
          {attendance && admin && (
            <>
              <button className="btn btn-light" onClick={() => action("Import")}>
                <i className="bi bi-upload" /> Import
              </button>
              <button className="btn btn-primary" onClick={() => action("Attendance")}>
                + Manual entry
              </button>
            </>
          )}
          {attendance && !admin && (
            <button
              className="btn btn-primary"
              onClick={() =>
                saveFile(
                  "/attendance/export",
                  "Attendance-" + (month || "all") + ".csv",
                  month ? { period: month } : {},
                )
              }
            >
              <i className="bi bi-download" /> Download report
            </button>
          )}
          {admin && slips && (
            <>
              <button
                disabled={!month}
                className="btn btn-light"
                onClick={() => saveFile("/reports/export", "payroll-" + month + ".csv", { period: month, type: "payroll" })}
              >
                Reports CSV Export
              </button>
              <button
                disabled={!month}
                className="btn btn-primary"
                onClick={() =>
                  saveFile("/payslips/bulk-download", "Payslips-" + month + ".zip", { period: month })
                }
              >
                Download month
              </button>
            </>
          )}
        </div>
      </div>
      {error ? (
        <div role="alert" className="alert alert-danger">
          {error}{" "}
          <button className="link" onClick={() => refresh(revision + 1)}>
            Retry
          </button>
        </div>
      ) : busy && (settings || profile || overview) ? (
        <Spinner />
      ) : profile && !admin && page === "Profile" ? (
        <MyProfile profile={result} saved={value => { set(value); notify("Profile updated."); }} />
      ) : settings || profile ? (
        <section className="panel">
          {profile && !admin ? (
            <>
              <h3>Account settings</h3>
              <Details data={{ email: result.data.email, code: result.data.code }} />
              <div className="buttons">
                <Link className="btn btn-light" to="/profile">Profile</Link>
                <Link className="btn btn-light" to="/notifications">Notification settings</Link>
              </div>
            </>
          ) : <Details data={result} />}
          {settings && (
            <button className="btn btn-primary" onClick={() => action("Settings", result)}>
              Edit settings
            </button>
          )}
        </section>
      ) : overview && admin && summary ? (
        <Dashboard summary={summary} />
      ) : overview && !admin && summary ? (
        <EmployeeOverview summary={summary} notify={notify} />
      ) : (
        <>
          <section className="panel listing">
            <div className="bar">
              <h3>
                {page}{" "}
                <small>{result.total}</small>
              </h3>
              <div className="buttons">
                  {admin && attendance && (
                    <select className="form-select" aria-label="Filter employee" value={employeeCode}
                      onChange={(e) => { chooseEmployee(e.target.value); find(""); turn(0); }}>
                      <option value="">All employees</option>
                      {options.map((o) => <option key={o.code} value={o.code}>{o.code} — {o.person}</option>)}
                    </select>
                  )}
                  {admin && (
                    <input
                      className="form-control"
                      type="search"
                      aria-label="Search"
                      placeholder="Search name or ID"
                      value={search}
                      onChange={(e) => {
                        find(e.target.value);
                        turn(0);
                      }}
                    />
                  )}
                  {canFilter && (
                    <select
                      className="form-select"
                      aria-label="Filter status"
                      value={state}
                      onChange={(e) => {
                        filter(e.target.value);
                        turn(0);
                      }}
                    >
                      <option value="">All statuses</option>
                      {(staff
                        ? ["ACTIVE", "INACTIVE", "DELETED"]
                        : slips
                          ? ["DRAFT", "APPROVED", "PUBLISHED", "PAID"]
                          : ["DRAFT", "APPROVED", "PUBLISHED", "PAID"]
                      ).map((x) => (
                        <option key={x}>{x}</option>
                      ))}
                    </select>
                  )}
                  <select
                    className="form-select"
                    aria-label="Sort"
                    value={sort}
                    onChange={(e) => {
                      order(e.target.value);
                      turn(0);
                    }}
                  >
                    <option value="">{staff ? "ID descending" : "Latest first"}</option>
                    <option value="name">Name A–Z</option>
                    <option value="code">ID ascending</option>
                    {!staff && !attendance && <option value="net">Net ascending</option>}
                  </select>
                </div>
            </div>
            {admin && attendance && ids.length > 0 && (
              <button className="btn btn-primary m-3" onClick={() => action("Batch")}>
                Calculate selected ({ids.length})
              </button>
            )}
            {busy ? (
              <div className="empty">
                <Spinner />
              </div>
            ) : !rows.length ? (
              <div className="empty">
                <i className="bi bi-inbox" />
                <strong>No records found</strong>
                <p>
                  {admin && slips ? (
                    <Link to="/attendance">Calculate payroll from attendance</Link>
                  ) : overview && admin ? (
                    "Record attendance to start this month’s payroll."
                  ) : !admin && slips ? (
                    "Payslips appear here after your admin calculates, approves, and publishes payroll."
                  ) : admin ? (
                    "Check the filters or select a different period."
                  ) : (
                    "Your records will appear here when available."
                  )}
                </p>
              </div>
            ) : (
              <div className="table-responsive">
                <table className="table records">
                  <thead>
                    <tr>
                      {attendance && admin && (
                        <th>
                          <input
                            aria-label="Select page"
                            type="checkbox"
                            checked={ids.length === rows.length}
                            onChange={(e) => select(e.target.checked ? rows.map((r) => r.id) : [])}
                          />
                        </th>
                      )}
                      {columns.map((k) => (
                        <th key={k}>
                          {columnTitle(k)}
                        </th>
                      ))}
                      {(admin || !attendance) && <th>Actions</th>}
                    </tr>
                  </thead>
                  <tbody>
                    {rows.map((r, i) => (
                      <tr key={r.id || i}>
                        {attendance && admin && (
                          <td data-label="Select">
                            <input
                              type="checkbox"
                              aria-label={"Select " + r.code}
                              checked={ids.includes(r.id)}
                              onChange={(e) =>
                                select(e.target.checked ? [...ids, r.id] : ids.filter((id) => id !== r.id))
                              }
                            />
                          </td>
                        )}
                        {columns.map((k) => (
                          <td key={k} data-label={columnTitle(k)}>{k === "serial" ? index * size + i + 1 : cell(r, k)}</td>
                        ))}
                        {(admin || !attendance) && <td className="actions">{actions(r)}</td>}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            {!overview && result.total > size && (
              <footer>
                <button disabled={!index} onClick={() => turn(index - 1)}>
                  Previous
                </button>{" "}
                Page {index + 1} of {Math.ceil(result.total / size)}{" "}
                <button disabled={(index + 1) * size >= result.total} onClick={() => turn(index + 1)}>
                  Next
                </button>
              </footer>
            )}
          </section>
        </>
      )}
      {dialog && (
        <Editor
          dialog={{ ...dialog, options, employeeCode }}
          base={base}
          month={month || currentMonth()}
          close={() => open(undefined)}
          done={(s) => {
            if (dialog.kind === "Delete attendance" && rows.length === 1 && index > 0) turn(index - 1);
            open(undefined);
            notify(s);
            refresh(revision + 1);
          }}
        />
      )}
    </main>
  );
}
