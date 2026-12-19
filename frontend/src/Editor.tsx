import { useEffect, useState } from "react";
import { useForm } from "react-hook-form";
import { Modal, Spinner } from "react-bootstrap";
import { api, download } from "./client";
export type Row = Record<string, any>;
export const money = (n: number) =>
  new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR" }).format(n);
export const label = (s: string) =>
  (
    ({
      numberText: "Bank Account Number",
      bank: "Bank Name",
      joined: "Joined Date",
      dateOfBirth: "Date of Birth",
      confirmPassword: "Confirm Password",
      area: "Area",
      city: "City",
      pincode: "Pincode",
      state: "State",
      member: "PF member ID",
      basic: "Basic + DA",
      rate: "Employee PF (%)",
      employer: "Employer PF (%)",
      applicable: "Deduct PF from salary",
      email: "Login email (username)",
      fullDays: "Present (full days only)",
      present: "Total attended days",
      halves: "Half days",
      sundays: "Sundays worked",
      paid: "Paid leave",
      unpaid: "Unpaid leave",
      advance: "Salary advance to deduct (₹)",
      person: "Employee name",
      code: "Employee ID",
      gross: "Monthly gross",
      basis: "PF wage basis",
      fixed: "Fixed employee PF",
      ceiling: "PF wage ceiling",
      pan: "PAN",
      uan: "UAN",
      ifsc: "IFSC",
      esi: "ESI",
      tds: "TDS",
      employeePF: "Employee PF",
      employerPF: "Employer PF",
      loss: "Loss of pay days",
    }) as Record<string, string>
  )[s] || s.replace(/([A-Z])/g, " $1").replace(/^./, (c) => c.toUpperCase());
export function Details({ data }: { data: Row }) {
  return (
    <div className="details">
      {Object.entries(data)
        .filter(([k]) => !["version", "id", "thirty"].includes(k))
        .map(([k, v]) => (
          <div key={k}>
            <small>{label(k)}</small>
            <strong>{typeof v === "boolean" ? (v ? "Yes" : "No") : String(v || (v === 0 ? 0 : "—"))}</strong>
          </div>
        ))}
    </div>
  );
}
export function Breakdown({ row }: { row: Row }) {
  const s = row.data;
  return (
    <>
      <div className="summary">
        <div>
          <small>
            {s.settings.company} · {s.attendance.period}
          </small>
          <h3>{s.employee.person}</h3>
          {s.employee.code} · {s.employee.designation}
        </div>
        <div>
          Net payable<h3>{money(s.net)}</h3>
        </div>
      </div>
      <Details
        data={{
          payDate: s.payDate,
          daily: money(s.daily),
          employerPF: money(s.employerPf),
          present: s.attendance.present,
          halves: s.attendance.halves,
          unpaid: s.attendance.unpaid,
          paid: s.attendance.paid,
          scheduled: s.attendance.scheduled,
          sundays: s.attendance.sundays,
          loss: s.attendance.loss,
        }}
      />
      <div className="columns">
        {["earnings", "deductions"].map((title, i) => (
          <section key={title}>
            <h4>{label(title)}</h4>
            {Object.keys(s[title]).map((k) => (
              <div key={k}>
                {k}
                <span>{money(s[title][k])}</span>
              </div>
            ))}
            <strong>
              Total<span>{money(i ? s.deducted : s.gross)}</span>
            </strong>
          </section>
        ))}
      </div>
    </>
  );
}
const fields: Record<string, string> = {
  Employees:
    "sectionPersonal code person email password confirmPassword sectionEmployment department designation joined dateOfBirth gross basic applicable pan uan member sectionBank bank numberText ifsc sectionAddress area city pincode state",
  Attendance: "code period fullDays halves paid unpaid sundays remarks",
  Settings: "company address basis rate employer ceiling fixed",
  Calculate: "payDate incentives bonus additional esi tds professionalTax advance other",
  Batch: "payDate",
};
const numbers =
  "gross basic rate employer ceiling fixed incentives bonus additional esi tds professionalTax advance other".split(
    " ",
  );
const counts = "fullDays paid unpaid halves sundays".split(" ");
type Props = { dialog: Row; close: () => void; done: (message: string) => void; month: string; base: string };
export default function Editor({ dialog, close, done, month, base }: Props) {
  const { kind, row = {}, action } = dialog;
  const edit = !!row.id;
  const [pfOverrides, setPfOverrides] = useState<Record<number, boolean>>({});
  const calculations: Row[] = kind === "Batch" ? dialog.selected : kind === "Calculate" ? [row] : [];
  const deductPf = (entry: Row): boolean | undefined =>
    pfOverrides[entry.id] ?? dialog.options.find((o: Row) => o.code === entry.code)?.applicable;
  const missingPf = calculations.some(entry => deductPf(entry) === undefined);
  const deleting = kind === "Delete attendance";
  const [error, fail] = useState(""),
    [employeeSearch, searchEmployees] = useState(""),
    [schedule, setSchedule] = useState<Row>(),
    [file, choose] = useState<File>(),
    [preview, setPreview] = useState<Row>();
  const {
    register,
    setValue,
    handleSubmit,
    watch,
    formState: { isSubmitting },
  } = useForm<Row>({
    defaultValues:
      kind === "Employees"
        ? row.data || { applicable: true }
        : kind === "Attendance"
          ? {
              code: row.code ?? dialog.employeeCode, period: row.period ?? month, version: row.version,
              // The API returns all visits. Split them only for manual entry.
              fullDays: (row.present ?? 0) - (row.halves ?? 0), halves: row.halves ?? 0,
              paid: row.paid ?? 0, sundays: row.sundays ?? 0, remarks: row.remarks ?? "",
            }
          : kind === "Settings"
            ? row
            : { payDate: new Date().toLocaleDateString("sv-SE") },
  });
  const code = watch("code"),
    period = watch("period");
  const fullDays = Number(watch("fullDays")) || 0;
  const halves = Number(watch("halves")) || 0;
  const paid = Number(watch("paid")) || 0;
  const sundays = Number(watch("sundays")) || 0;
  const attended = fullDays + halves;
  const unpaid = schedule ? schedule.scheduled - attended - paid : 0;
  const employeeOptions = (dialog.options as Row[]).filter((o) =>
    (o.code + " " + o.person).toLowerCase().includes(employeeSearch.trim().toLowerCase()));
  const invalid = !schedule ? "" :
    [fullDays, halves, paid, sundays].some(n => !Number.isInteger(n) || n < 0) ? "Enter whole, non-negative day counts." :
    unpaid < 0 ? "Full days, half days and paid leave exceed the scheduled days." :
    sundays > schedule.sundays ? "There are only " + schedule.sundays + " available Sundays." : "";
  useEffect(() => {
    setSchedule(undefined);
    fail("");
    if (kind !== "Attendance" || !code || !period) return;
    let active = true;
    const t = setTimeout(
      () =>
        api
          .get("/admin/attendance/schedule", { params: { code, period } })
          .then((r) => {
            if (active) setSchedule(r.data);
          })
          .catch((e) => {
            if (active) fail(e.message);
          }),
      300,
    );
    return () => {
      active = false;
      clearTimeout(t);
    };
  }, [code, period, kind]);
  const submit = handleSubmit(async (values) => {
    fail("");
    try {
      if (missingPf) return;
      if (deleting) {
        await api.delete("/admin/attendance/" + row.id, { params: { version: row.version } });
        done("Attendance deleted for " + row.code + " · " + row.period);
        return;
      }
      if (kind === "Import") {
        if (!file) return;
        const data = new FormData();
        data.append("file", file);
        const r = await api.post("/admin/attendance/import/" + (preview ? "confirm" : "preview"), data, {
          params: { digest: preview?.digest },
        });
        if (!preview) {
          setPreview(r.data);
          return;
        }
      } else if (kind === "Confirm") {
        if (action === "Deactivate" || action === "Activate")
          await api.patch("/admin/employees/" + row.id + "/status", null, {
            params: { enabled: !row.enabled },
          });
        else if (action === "Delete")
          await api.delete("/admin/employees/" + row.id);
        else if (action === "Delete permanently")
          await api.delete("/admin/employees/" + row.id + "/permanent", {
            params: { version: row.version, confirmCode: values.confirmCode },
          });
        else if (action === "Restore")
          await api.post("/admin/employees/" + row.id + "/restore");
        else
          await api.post("/admin/payroll/" + row.id + "/" + action, null, {
            params: { version: row.version },
          });
      } else if (kind === "Employees") {
        const { password, confirmPassword, ...data } = values;
        if ((password || "") !== (confirmPassword || "")) {
          fail("Password and confirmation do not match.");
          return;
        }
        await api({
          method: edit ? "put" : "post",
          url: "/admin/employees" + (edit ? "/" + row.id : ""),
          data: { data, password, version: row.version },
        });
      } else if (kind === "Attendance") {
        if (!schedule || invalid) return;
        await api({
          method: edit ? "put" : "post",
          url: "/admin/attendance/" + (edit ? row.id : "manual"),
          data: { code, period, present: attended, halves, paid, unpaid, sundays, remarks: values.remarks, version: row.version },
        });
      } else if (kind === "Settings") await api.put("/admin/settings", values);
      else if (kind === "Calculate") {
        const { payDate, ...adjustments } = values;
        await api.post("/admin/payroll/calculate", { attendanceId: row.id, payDate, adjustments, deductPf: deductPf(row) });
      } else if (kind === "Batch")
        await api.post(
          "/admin/payroll/bulk-calculate",
          calculations.map(entry => ({ attendanceId: entry.id, payDate: values.payDate, deductPf: deductPf(entry) })),
        );
      else if (kind === "Preview") {
        await download(
          base + "/payslips/" + row.id + "/download",
          "Payslip-" + row.data.attendance.period + ".pdf",
        );
        close();
        return;
      }
      done(["Calculate", "Batch"].includes(kind) ? "Draft created. Review in Payslips." : "Changes saved.");
    } catch (e) {
      fail((e as Error).message);
    }
  });
  const heading =
    kind === "Confirm"
      ? label(action)
      : kind === "Preview"
        ? "Pay statement"
        : kind === "Batch"
          ? "Calculate " + dialog.ids.length + " drafts"
          : kind === "Employees"
            ? (edit ? "Edit" : "Add") + " employee"
            : kind === "Attendance"
              ? "Monthly attendance"
              : kind === "Calculate"
                ? "Calculate payroll"
                : kind === "Import"
                  ? "Import attendance"
                  : "Payroll settings";
  return (
    <Modal
      show
      onHide={close}
      backdrop={kind === "Employees" ? "static" : true}
      keyboard={kind !== "Employees"}
      size={kind === "Confirm" ? "sm" : "lg"}
      centered
      scrollable
    >
      <Modal.Header closeButton>
        <Modal.Title>{deleting ? "Delete attendance?" : heading}</Modal.Title>
      </Modal.Header>
      <Modal.Body>
        {deleting && (
          <>
            <p>Delete attendance for <strong>{row.person} ({row.code})</strong> for <strong>{row.period}</strong>?</p>
            <p>This permanently removes the monthly entry and its daily records. Archived payslips are kept.</p>
            <p>For a correction, choose Reopen in Payslips first, then edit attendance or delete and re-enter it. Paid months are locked.</p>
          </>
        )}
        {kind === "Preview" && <Breakdown row={row} />}
        {kind === "Confirm" && (
          <p>
            {row.data.person || row.data.employee.person} · {row.data.code || row.data.attendance.period}
            <br />
            {action === "Delete permanently"
              ? "This immediately removes the employee, account, attendance, payroll, payslips and support history. This cannot be undone."
              : action === "Delete"
              ? "This moves the employee to deleted history for 3 months. You can restore the employee during that period; after it expires, the employee and linked records are permanently removed."
              : action === "Restore"
                ? "Restore this employee and their previous account status?"
                : action === "reopen"
                  ? "Archive this payroll and withdraw any published payslip? You can then edit or delete attendance. Recalculate payroll after correcting it."
                  : action === "mark-paid"
                    ? "Paid records cannot be reopened. Continue?"
                    : "Confirm this action?"}
          </p>
        )}
        {action === "Delete permanently" && (
          <label>Type {row.data.code} to permanently delete this employee
            <input form="editor" className="form-control" autoComplete="off" required {...register("confirmCode")} />
          </label>
        )}
        {kind === "Import" && (
          <>
            <p>
              Use YYYY-MM-DD and PRESENT, PAID, UNPAID, HALF, SUNDAY or OFF.
              Missing scheduled dates count as unpaid leave. Use HALF for a half-day visit and SUNDAY for a worked Sunday.
            </p>
            <button
              className="link"
              onClick={() =>
                download("/admin/attendance/template", "attendance.csv").catch((e) => fail(e.message))
              }
            >
              Download CSV template
            </button>
            <input
              className="form-control my-3"
              type="file"
              accept=".xlsx,.xls,.csv"
              onChange={(e) => {
                choose(e.target.files?.[0]);
                setPreview(undefined);
              }}
            />
            {preview && preview.rows.map((a: Row) => <Details key={a.code + a.period} data={a} />)}
          </>
        )}
        {kind === "Calculate" && (
          <p>
            {row.person} · {row.period} · {row.scheduled} scheduled days.
            {" "}Enter adjustments in INR. An advance already paid is deducted once from net pay.
          </p>
        )}
        {kind === "Batch" && (
          <p>
            Selected attendance rows will be calculated with no adjustments. A duplicate cancels the batch.
          </p>
        )}
        {calculations.length > 0 && (
          <fieldset className="mb-3">
            <legend className="fs-6 fw-semibold">Deduct employee PF</legend>
            <p>Applies to this payroll only. Employer PF stays unchanged.</p>
            {calculations.map(entry => (
              <label className="d-flex align-items-center gap-2 mb-2" key={entry.id}>
                <input type="checkbox" className="form-check-input mt-0"
                  disabled={isSubmitting || deductPf(entry) === undefined}
                  checked={deductPf(entry) ?? false}
                  onChange={event => setPfOverrides({ ...pfOverrides, [entry.id]: event.target.checked })} />
                Deduct PF for {entry.person} ({entry.code})
              </label>
            ))}
            {missingPf && <p role="status">Waiting for employee PF settings. Reload Attendance if unavailable.</p>}
          </fieldset>
        )}
        {(kind === "Settings" || calculations.length > 0) && (
          <p>Daily rate = monthly salary / 30. Changes apply to new calculations.</p>
        )}
        {kind === "Attendance" && (
          <div className="note" aria-live="polite">
            {schedule && <strong>{schedule.calendarDays} calendar days · {schedule.scheduled} scheduled · {schedule.sundays} Sundays</strong>}
            <div>Enter full days and half days separately. Each half day counts as one visit at half pay.</div>
            {schedule && (invalid ? <div className="text-danger" role="alert">{invalid}</div> :
              <>
                <div>{fullDays} full days + {halves} half days = <strong>{attended} attended days</strong></div>
                <div>Paid leave: {paid} &middot; Unpaid leave: {unpaid} &middot; Sundays worked: {sundays}</div>
                <div>Salary adjustment: deduct {unpaid + halves / 2} days and add {sundays} Sundays.</div>
              </>)}
          </div>
        )}
        {kind === "Attendance" && !edit && (
          <input type="search" className="form-control mb-3" placeholder="Filter employees by ID or name"
            aria-label="Filter employees by ID or name" value={employeeSearch}
            onChange={(e) => { searchEmployees(e.target.value); setValue("code", ""); }} />
        )}
        <form id="editor" onSubmit={submit} className="fields">
          {fields[kind] && fields[kind].split(" ").map((k) => {
              if (k.startsWith("section")) {
                const title = k.slice("section".length);
                return (
                  <h4 className="field-section" key={k}>
                    {title[0].toUpperCase() + title.slice(1)} details
                  </h4>
                );
              }
              const check = k === "applicable",
                num = numbers.includes(k) || counts.includes(k);
              const type = check
                ? "checkbox"
                : num
                  ? "number"
                  : k === "period"
                    ? "month"
                    : ["joined", "dateOfBirth", "payDate"].includes(k)
                      ? "date"
                      : k === "confirmPassword" ? "password"
                      : ["email", "password"].includes(k)
                        ? k
                        : "text";
              const required =
                !check &&
                ![
                  "remarks", "pan", "uan", "member", "bank", "numberText", "ifsc", "address",
                  "dateOfBirth", "area", "city", "pincode", "state",
                ].includes(k) &&
                !(kind === "Employees" && ["password", "confirmPassword"].includes(k) && edit) &&
                !(kind === "Calculate" && num);
              return (
                <label key={k}>
                  {kind === "Attendance" && k === "code" ? "Employee ID and name" : label(k)}
                  {required && k !== "unpaid" ? " *" : ""}
                  {kind === "Attendance" && k === "code" ? (
                    <select className="form-select" required disabled={edit} {...register(k)}>
                      <option value="">{employeeOptions.length ? "Select employee" : "No employees found"}</option>
                      {employeeOptions.map((o) => (
                        <option key={o.code} value={o.code} disabled={!o.enabled}>
                          {o.code} — {o.person}{o.enabled ? "" : " (inactive)"}
                        </option>
                      ))}
                    </select>
                  ) : k === "unpaid" ? (
                    <input className="form-control bg-light" readOnly value={schedule && unpaid >= 0 ? unpaid : ""}
                      placeholder="Automatic" />
                  ) : k === "basis" ? (
                    <select className="form-select" {...register(k)}>
                      {["GROSS", "BASIC_DA", "CEILING", "FIXED"].map((v) => (
                        <option key={v}>{v}</option>
                      ))}
                    </select>
                  ) : (
                    <input
                      type={type}
                      required={required}
                      className={check ? "form-check-input ms-2" : "form-control"}
                      min={num ? 0 : undefined}
                      minLength={k === "password" ? 5 : undefined}
                      placeholder={
                        k === "password"
                          ? edit
                            ? "Leave blank to keep current"
                            : "At least 5 characters"
                          : num
                            ? "0"
                            : ""
                      }
                      readOnly={edit && (k === "code" || k === "period")}
                      step={
                        counts.includes(k)
                          ? 1
                          : ["rate", "employer"].includes(k)
                            ? 0.001
                            : num
                              ? 0.01
                              : undefined
                      }
                      {...register(
                        k,
                        num
                          ? { valueAsNumber: true }
                          : {},
                      )}
                    />
                  )}
                </label>
              );
            })}
        </form>
        {error && kind !== "Employees" && (
          <div role="alert" className="alert alert-danger mt-3">
            {error}
          </div>
        )}
      </Modal.Body>
      <Modal.Footer>
        {error && kind === "Employees" && (
          <div role="alert" className="text-danger me-auto">
            {error === "Duplicate or concurrently changed record" && !edit
              ? "Employee ID or email already in use. Check both and try again."
              : error}
          </div>
        )}
        <button className="btn btn-light" disabled={isSubmitting} onClick={close}>
          {deleting ? "Cancel" : "Close"}
        </button>
        {(kind !== "Preview" || row.state !== "DRAFT") && (
          <button
            className={deleting || action === "Delete permanently" ? "btn btn-danger" : "btn btn-primary"}
            type="submit"
            form="editor"
            disabled={isSubmitting || missingPf || (action === "Delete permanently" && watch("confirmCode") !== row.data.code) || (kind === "Import" && !file) ||
              (kind === "Attendance" && (!schedule || !!invalid || !dialog.options.some((o: Row) => o.code === code && o.enabled)))}
          >
            {isSubmitting ? (
              <Spinner size="sm" />
            ) : deleting ? (
              "Delete attendance"
            ) : kind === "Preview" ? (
              "Download PDF"
            ) : kind === "Import" ? (
              preview ? (
                "Confirm import"
              ) : (
                "Preview file"
              )
            ) : kind === "Confirm" ? (
              "Confirm"
            ) : ["Batch", "Calculate"].includes(kind) ? (
              "Calculate"
            ) : (
              "Save changes"
            )}
          </button>
        )}
      </Modal.Footer>
    </Modal>
  );
}
