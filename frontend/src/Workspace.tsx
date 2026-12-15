import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { Spinner } from "react-bootstrap";
import { AreaChart, Area, XAxis, YAxis, Tooltip, ResponsiveContainer, CartesianGrid } from "recharts";
import Editor, { Details, Breakdown, label, money, type Row } from "./Editor";
import { api, download } from "./client";
function Trend({ trend }: { trend: Row[] }) {
  return (
    <section className="panel trend">
      <div className="bar">
        <h3>Payroll trend</h3>
        <span>
          <i className="bi bi-circle-fill" /> Net pay
        </span>
      </div>
      <ResponsiveContainer width="100%" height={216}>
        <AreaChart data={trend} margin={{ left: 5, right: 20, top: 14 }}>
          <defs>
            <linearGradient id="fill" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor="#ff712e" stopOpacity=".32" />
              <stop offset="100%" stopColor="#ff712e" stopOpacity=".01" />
            </linearGradient>
          </defs>
          <CartesianGrid vertical={false} strokeDasharray="4 5" />
          <XAxis
            dataKey="period"
            axisLine={false}
            tickLine={false}
            tickFormatter={(v) => new Date(v + "-01").toLocaleString("en", { month: "short" })}
          />
          <YAxis
            axisLine={false}
            tickLine={false}
            tickFormatter={(v) => "₹" + Intl.NumberFormat("en-IN", { notation: "compact" }).format(v)}
          />
          <Tooltip formatter={(v) => money(Number(v))} />
          <Area
            isAnimationActive={false}
            dataKey="net"
            name="Net pay"
            stroke="#f56720"
            fill="url(#fill)"
            strokeWidth={3}
            type="monotone"
            dot={{ r: 4, fill: "#fff", strokeWidth: 2 }}
          />
        </AreaChart>
      </ResponsiveContainer>
    </section>
  );
}
function Dashboard({ summary }: { summary: Row }) {
  const current = summary.trend.at(-1);
  return (
    <>
      <div className="stats">
        {[
          ["wallet2", "Net payroll", money(current.net)],
          ["people", "Active employees", summary.active],
          ["calendar-check", "Attendance filed", summary.attendance],
          ["hourglass-split", "Awaiting approval", summary.drafts],
        ].map(([icon, title, value]) => (
          <div key={title}>
            <i className={"bi bi-" + icon} />
            <span>{title}</span>
            <strong>{value}</strong>
          </div>
        ))}
      </div>
      <div className="visual">
        <Trend trend={summary.trend} />
        <section className="panel quick">
          <h3>Monthly workflow</h3>
          {["Employees", "Attendance", "Payroll", "Payslips"].map((name, i) => (
            <Link key={name} to={"/" + name.toLowerCase()}>
              <small>0{i + 1}</small>
              {["Manage employees", "Record attendance", "Review payroll", "Download payslips"][i]}
              <i className="bi bi-arrow-up-right" />
            </Link>
          ))}
        </section>
      </div>
    </>
  );
}
function CurrentSalary({ employee }: { employee: Row }) {
  return (
    <section className="panel current-salary">
      <div>
        <div className="kicker">CURRENT MONTHLY SALARY</div>
        <strong className="salary-amount">{money(Number(employee.gross))}</strong>
        <p>
          {employee.code} · {employee.designation}
        </p>
      </div>
      <div className="salary-facts">
        <div>
          <small>Basic + DA</small>
          <strong>{money(Number(employee.basic))}</strong>
        </div>
        <div>
          <small>Employee PF</small>
          <strong>{employee.applicable ? "Deducted per policy" : "Not deducted"}</strong>
        </div>
        <div>
          <small>Date joined</small>
          <strong>{employee.joined}</strong>
        </div>
      </div>
    </section>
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
      <CurrentSalary employee={employee} />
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
          <Link to="/salary">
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
                        ["Present", attendance.present],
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
const months = new Date().toLocaleDateString("sv-SE").slice(0, 7);
const financial = ["net", "gross", "deducted", "employeePF", "employerPF", "sundayPay"];
const transitions: Record<string, string> = { DRAFT: "approve", APPROVED: "publish", PUBLISHED: "mark-paid" };
export default function Workspace({
  admin,
  page,
  notify,
}: {
  admin: boolean;
  page: string;
  notify: (s: string) => void;
}) {
  const base = admin ? "/admin" : "/employee",
    overview = page === "Overview",
    staff = page === "Employees",
    attendance = page === "Attendance" || page === "Leave",
    reports = page === "Reports",
    settings = page === "Settings",
    profile = page === "Profile",
    slips = page === "Payslips";
  const [month, setMonth] = useState(
    overview && !admin ? "" : admin ? sessionStorage.getItem("period") || months : "",
  );
  const [type, report] = useState("payroll"),
    [employeeCode, chooseEmployee] = useState(""),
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
    [employeeProfile, setEmployeeProfile] = useState<Row>(),
    [dialog, open] = useState<Row>(),
    [ids, select] = useState<number[]>([]);
  const size = overview ? 6 : 12;
  const route = overview
    ? admin
      ? "payroll"
      : "dashboard"
    : reports
      ? "reports/" + type
      : page === "Salary"
        ? "salary/history"
        : page === "Leave"
          ? "attendance"
        : page.toLowerCase();
  const params = {
    employeeCode: admin && attendance ? employeeCode : undefined,
    period: staff || settings || profile ? undefined : month,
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
    let active = true;
    spin(true);
    fail("");
    select([]);
    const timer = setTimeout(async () => {
      try {
        const [data, more, employee] = await Promise.all([
          api.get(base + "/" + route, { params }),
          overview && admin ? api.get("/admin/dashboard", { params: { period: month } }) : null,
          page === "Salary" && !admin ? api.get("/employee/profile") : null,
        ]);
        if (active) {
          if (overview && !admin) {
            set({});
            stats(data.data);
          } else {
            set(data.data);
            stats(more?.data);
          }
          setEmployeeProfile(employee?.data);
        }
      } catch (e) {
        if (active) fail((e as Error).message);
      } finally {
        if (active) spin(false);
      }
    }, 150);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [month, search, sort, index, type, revision, state, page, admin, employeeCode]);
  const rows: Row[] = result.items || [];
  const action = (kind: string, row?: Row, action?: string) => open({ kind, row, action, ids });
  function saveFile(url: string, name: string, query = {}) {
    download(base + url, name, query).catch((e) => notify(e.message));
  }
  const columns = reports
    ? Object.keys(rows[0] || {})
    : staff
      ? ["person", "department", "designation", "gross", "state"]
      : attendance
        ? page === "Leave"
          ? ["person", "period", "scheduled", "present", "paid", "unpaid", "halves"]
          : ["person", "period", "scheduled", "present", "paid", "unpaid", "halves", "sundays", "loss"]
        : ["person", "period", "gross", "deducted", "net", "state"];
  const showMonth = !staff && !settings && !profile && !(overview && !admin);
  const canFilter = staff || page === "Payroll" || (slips && admin);
  function cell(r: Row, k: string) {
    const data = staff ? r.data : attendance || reports ? r : r.data;
    const person = staff || attendance || reports ? data : data.employee;
    if (k === "person")
      return (
        <div className="identity">
          <b>{person.person.slice(0, 1)}</b>
          <div>
            {person.person}
            <small>{person.code}</small>
          </div>
        </div>
      );
    if (k === "state") {
      const status = staff ? (r.enabled ? "ACTIVE" : "INACTIVE") : r.state;
      return <span className={"pill " + status}>{status}</span>;
    }
    if (k === "period") return data.period || data.attendance.period;
    return financial.includes(k) ? money(data[k]) : data[k];
  }
  function actions(r: Row) {
    if (staff)
      return (
        <>
          <button onClick={() => action("Employees", r)}>Edit</button>
          <button onClick={() => action("Confirm", r, r.enabled ? "Deactivate" : "Activate")}>
            {r.enabled ? "Deactivate" : "Activate"}
          </button>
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
        {admin && page === "Payroll" && r.state !== "PAID" && (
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
  return (
    <main className="content">
      <div className="bar title">
        <div>
          <div className="kicker">{admin ? "ADMINISTRATION" : "EMPLOYEE PORTAL"}</div>
          <h1>{overview ? (admin ? "Payroll overview" : "My overview") : page}</h1>
        </div>
        <div className="buttons">
          {showMonth && (
            <input
              aria-label="Pay period"
              type="month"
              className="form-control"
              value={month}
              onChange={(e) => {
                const m = e.target.value;
                if (!m && admin && overview) return;
                setMonth(m);
                turn(0);
                if (admin && m) sessionStorage.setItem("period", m);
              }}
            />
          )}
          {admin && overview && (
            <Link className="btn btn-primary" to="/attendance">
              Record attendance <i className="bi bi-arrow-right" />
            </Link>
          )}
          {staff && (
            <>
              <span className="text-muted">{result.total}/50 employees</span>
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
          {reports && (
            <button
              className="btn btn-primary"
              onClick={() => saveFile("/reports/export", type + ".csv", { ...params, type })}
            >
              Export CSV
            </button>
          )}
          {admin && slips && (
            <button
              disabled={!month}
              className="btn btn-primary"
              onClick={() =>
                saveFile("/payslips/bulk-download", "Payslips-" + month + ".zip", { period: month })
              }
            >
              Download month
            </button>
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
      ) : settings || profile ? (
        <section className="panel">
          <Details data={profile ? result.data : result} />
          {settings && (
            <button className="btn btn-primary" onClick={() => action("Settings", result)}>
              Edit settings
            </button>
          )}
        </section>
      ) : overview && !admin && summary ? (
        <EmployeeOverview summary={summary} notify={notify} />
      ) : (
        <>
          {page === "Leave" && (
            <div className="panel leave-note">
              This view summarizes paid and unpaid leave recorded in your monthly attendance. Leave balances
              and leave requests are not managed in this payroll system.
            </div>
          )}
          {overview && admin && summary && <Dashboard summary={summary} />}
          {!admin && page === "Salary" && employeeProfile && (
            <CurrentSalary employee={employeeProfile.data} />
          )}
          <section className="panel listing">
            <div className="bar">
              <h3>
                {overview
                  ? admin
                    ? "Monthly payroll"
                    : "Salary history"
                  : reports
                    ? "Report"
                    : page === "Payroll"
                      ? "Payroll register"
                      : page}{" "}
                <small>{result.total}</small>
              </h3>
              {overview ? (
                <Link to={admin ? "/payroll" : "/salary"}>
                  View all <i className="bi bi-arrow-right" />
                </Link>
              ) : (
                <div className="buttons">
                  {reports && (
                    <select
                      aria-label="Report type"
                      className="form-select"
                      value={type}
                      onChange={(e) => {
                        report(e.target.value);
                        turn(0);
                      }}
                    >
                      {["payroll", "attendance", "pf", "sunday-payments"].map((v) => (
                        <option key={v} value={v}>
                          {v === "pf" ? "PF" : label(v)}
                        </option>
                      ))}
                    </select>
                  )}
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
                        ? ["ACTIVE", "INACTIVE"]
                        : slips
                          ? ["APPROVED", "PUBLISHED", "PAID"]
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
                    {!staff && !attendance && !reports && <option value="net">Net ascending</option>}
                  </select>
                </div>
              )}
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
                  {admin && page === "Payroll" ? (
                    <Link to="/attendance">Calculate payroll from attendance</Link>
                  ) : overview && admin ? (
                    "Record attendance to start this month’s payroll."
                  ) : !admin && page === "Salary" ? (
                    "Your current salary is shown above. Salary history appears after payroll is published."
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
                <table className="table">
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
                        <th key={k}>{k === "gross" && !staff ? "Gross earnings" : label(k)}</th>
                      ))}
                      {!reports && (admin || !attendance) && <th>Actions</th>}
                    </tr>
                  </thead>
                  <tbody>
                    {rows.map((r, i) => (
                      <tr key={r.id || i}>
                        {attendance && admin && (
                          <td>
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
                          <td key={k}>{cell(r, k)}</td>
                        ))}
                        {!reports && (admin || !attendance) && <td className="actions">{actions(r)}</td>}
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
          month={month || months}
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
