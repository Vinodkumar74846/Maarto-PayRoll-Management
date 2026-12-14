# Maarto Payroll Management

Spring Boot 3.5 and Java 25 own authentication, attendance, payroll calculations, PDFs and reporting. The React TypeScript client uses Vite during development and Nginx after packaging. PostgreSQL stores approved documents and payroll history. All UI requests use /api/v1.

## Quick start with Docker Compose

1. Copy `.env.example` to `.env`. Keep secrets outside source control. Set DB_PASSWORD, JWT_SECRET (at least 32 random bytes encoded as text), ADMIN_EMAIL and ADMIN_PASSWORD (at least 5 characters, at most 72 UTF-8 bytes). Generate different high entropy values for each secret. Set SMTP_HOST, SMTP_USER and SMTP_PASSWORD for reset email with authenticated STARTTLS. The sender is SMTP_USER.
2. For a disposable demonstration, set SPRING_PROFILES_ACTIVE=dev, ADMIN_EMAIL=admin@maarto.test and choose a local admin password. Always use a separate database for development. The default prod profile has no demo users.
3. Run `docker compose up --build -d` and check `docker compose logs backend` for successful startup. Open [Maarto](http://localhost:8088). The default port is bound to loopback. Keep APP_ORIGIN equal to the exact browser origin, without a trailing slash.
4. Stop services with `docker compose down`. The named volume retains payroll data. Initial administrator credentials only apply when no admin exists. Updating environment values will not change an existing account password.

## Progressive web application

The existing React/Vite frontend builds an installable Maarto PWA. `npm run build --prefix frontend` generates the web manifest, icons and service worker under `frontend/dist`; `npm run dev --prefix frontend` is for ordinary local UI development. Verify installation and offline behavior with a production build served from `docker compose up --build` or a local HTTPS-capable preview server. The service worker precaches only versioned application assets and the app shell. API calls, attendance, salary data, tokens and downloaded payslips are never cached. The shell can open offline, but signing in and viewing employee or admin data require a network connection.

The app checks for a new service-worker release hourly and offers a reload prompt rather than interrupting an active session. Android Chrome users can choose **Install** when the browser offers it or use its menu's **Install app** action. On iPhone/iPad, open the HTTPS site in Safari and choose **Share → Add to Home Screen**. iOS push notifications require iOS/iPadOS 16.4 or newer and the app added to the Home Screen.

Employee browsers can optionally enable push notifications for newly published payslips. Push payloads contain only a generic message, never employee names, salary amounts or payslip data. To configure push, generate a VAPID key pair with `npx --yes web-push generate-vapid-keys`, put its public and private keys in the deployment secret store as `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY`, and set `VAPID_SUBJECT` to a valid `mailto:` address or HTTPS contact URL. The private key must remain server-side. If the VAPID keys are blank, the app continues to work and the notification control is hidden. Push subscriptions are stored against the signed-in employee account; the API accepts only HTTPS endpoints from supported browser push providers.

For production, terminate TLS at a trusted HTTPS reverse proxy in front of the Compose frontend's loopback port. Set `APP_ORIGIN` to the exact public HTTPS origin (scheme, hostname and optional port, no trailing slash), keep the backend and database private, and allow secure-context service workers/notifications through the proxy. The `.env` VAPID private key and the existing database/JWT secrets must be injected through a protected secret store.

## Netlify frontend

Deploy the Java API and PostgreSQL first. If using the Render Blueprint below, copy the public URL of maarto-backend. Set the backend APP_ORIGIN to the exact Netlify site origin without a trailing slash and redeploy the backend. Use that same site address for login.

Connect this repository to Netlify using the root netlify.toml. Set BACKEND_URL in the Netlify build environment to the Java service HTTPS origin without /api. Rebuild and deploy. For a manual upload, set BACKEND_URL locally, run `npm run build:netlify --prefix frontend` and upload frontend/dist including _redirects. Keep database credentials, JWT and admin secrets on the backend only.

## Render free-tier demo

### Check the active deployment

1. Compare Netlify's BACKEND_URL with the public HTTPS address of the Render service you are inspecting. Two services with similar names can have different environment settings. Verify the deployed commit and use the Dockerfile's default start command.
2. Use one PostgreSQL connection source. The Blueprint supplies DATABASE_URL, DB_USER and DB_PASSWORD from the same database. For a manually created service, use the internal PostgreSQL URL as DATABASE_URL. A URL containing credentials can supply both values. Explicit DB_USER and DB_PASSWORD take priority over embedded credentials. Do not paste connection URLs into build logs or frontend settings.
3. Check for stale overrides. SPRING_DATASOURCE_URL takes priority over DB_URL, which takes priority over DATABASE_URL. Production accepts postgresql://, postgres:// and jdbc:postgresql:// URLs. Keep credentials out of query parameters. Use the same database as the existing deployment to preserve accounts and payroll records.
4. Set SPRING_PROFILES_ACTIVE=prod, APP_ORIGIN to the published frontend origin, and keep the existing JWT_SECRET (at least 32 characters). Supply ADMIN_EMAIL and ADMIN_PASSWORD for initial admin creation. Changing these values does not reset an existing account. Production does not create demo employees.
5. After deployment, open /actuator/health on the Render service, then /api/health on the published Netlify site. Both should return JSON with status UP. If Netlify returns a login redirect, authenticate to the protected site before checking its API. If Render is healthy but Netlify fails, check BACKEND_URL and rebuild the Netlify site.
6. Sign in using an existing production account. If a deployment fails, check the first startup exception for the latest instance. Share only redacted errors.

Database health remains part of the deployment check. SMTP is optional and email delivery needs separate verification. Set MAIL_HEALTH_ENABLED=true if SMTP availability should also determine deployment health.

The root `render.yaml` deploys the Java API and PostgreSQL on Render. Netlify hosts the frontend. Check that APP_ORIGIN in the Blueprint matches your published Netlify URL. For a new Blueprint, select this repository and main branch and supply the admin email and password. For an existing Blueprint, sync the updated main branch. Check that maarto-backend is live and /actuator/health returns UP before rebuilding Netlify.

This Blueprint intentionally selects Render's free plans for a temporary demo. Free web services can sleep, and free PostgreSQL databases expire after a limited period. Do not use this deployment for real payroll data; use paid persistent services and database backups for production.

## Run directly

For a temporary Windows backend demo, run ` .\run-demo.cmd` from the project root or use VS Code's **Run Code** on any Java file. The script prefers the local JDK 25 and Maven under `.tools` when present, otherwise it falls back to installed Java/Maven. It runs on loopback with an in-memory H2 database. Stopping it with Ctrl+C discards demo changes.

For persistent development, use Java 25, Maven 3.9, PostgreSQL 16 and Node 22.12+ for the frontend. Create an empty database and a user with permission to create tables in its schema. On Windows, set these variables for a local PowerShell session. Supply the password of your local database user.

```powershell
$env:SPRING_PROFILES_ACTIVE = "dev"
$env:DB_URL = "jdbc:postgresql://localhost:5432/maarto"
$env:DB_USER = "maarto"
$env:DB_PASSWORD = Read-Host "Local DB password"
$env:JWT_SECRET = [guid]::NewGuid().ToString() + [guid]::NewGuid().ToString()
$env:PDF_FONT = "C:/Windows/Fonts/arial.ttf"
mvn spring-boot:run
```

On this repository's Windows setup, the project-bundled Java 25 and Maven can be used without installing Maven globally:

```powershell
$env:JAVA_HOME = (Resolve-Path ".tools\jdk25\jdk-25.0.2").Path
$env:PATH = "$env:JAVA_HOME\bin;$PWD\.tools\apache-maven-3.9.11\bin;$env:PATH"
& "$PWD\.tools\apache-maven-3.9.11\bin\mvn.cmd" -B -e clean package
```

Local Docker builds require Docker Desktop to be running. Render builds the Docker images remotely, so Docker Desktop is not needed to deploy from the connected Git repository.

On Linux the default PDF font is /usr/share/fonts/truetype/dejavu/DejaVuSans.ttf. Install fonts-dejavu-core or set PDF_FONT to a licensed embeddable TrueType font containing U+20B9. In another terminal run `npm ci --prefix frontend` then `npm run dev --prefix frontend`. Use [localhost:5173](http://localhost:5173). Vite proxies the API to port 8080. If you change origins also change APP_ORIGIN.

Admins and employees use the same sign-in page. Your account determines which dashboard opens. On a fresh dev database without admin overrides, use the credentials below.

| Portal | Email | Password |
| --- | --- | --- |
| Admin | Admin@maarto.com | Admin@2026 |
| Jai (EMP001) | emp01@maarto.com | Maarto@2026 |
| Vinod (EMP002) | emp02@maarto.com | Maarto@2026 |
| Sireesha (EMP003) | emp03@maarto.com | Maarto@2026 |
| Raj (EMP004) | emp04@maarto.com | Maarto@2026 |
| Gopi (EMP005) | emp05@maarto.com | Maarto@2026 |
| Lokesh (EMP006) | emp06@maarto.com | Maarto@2026 |
| Naveen (EMP007) | emp07@maarto.com | Maarto@2026 |
| Siri (EMP008) | emp08@maarto.com | Maarto@2026 |

Dev startup creates missing demo employees and publishes sample attendance and payslips for the previous completed month when no attendance already exists for that employee. Demo accounts and payroll data are available only in the dev profile; never share a dev database with production. Use the [interactive API documentation](http://localhost:8080/swagger-ui/index.html) or [OpenAPI JSON](http://localhost:8080/v3/api-docs) on the direct dev backend. POST /api/v1/auth/login with email and password, then paste the access field into Swagger's bearer authorization dialog. Production disables the documentation endpoints. Health is available internally at /actuator/health.

## Monthly operations

1. Review Settings, including PF basis, rates, divisor and company address. Create employees with permanent employee IDs, work email, department, joining date, monthly gross, eligible Basic + DA, identifiers, bank information and an initial password. Each employee signs in with their own account. In Employees, admins can update the login email (username) and set a new password; passwords are never displayed and changing a password revokes the employee's active sessions. Set **Deduct PF from salary** per employee; when enabled, the configured PF contribution (12% of gross by default) is deducted. Deactivation revokes sessions. Salary edits append a revision.
   The employee directory supports up to 50 employee accounts. Employees use the same sign-in page as admins; their role opens their employee portal, which displays their own profile and published salary/payslip history.
2. Choose a month in Attendance. Manual entry accepts whole-day counts. Half days are counts of separate dates. Regular full days, paid leave, unpaid leave and half-day dates must sum to scheduled days. Calendar days, scheduled days, available Sundays and loss of pay are derived by Java. The schedule runs Monday through Saturday from joining, excluding dates in holidays. Populate company holidays by migration before processing. Sunday work is extra. The entered Sunday count is the admin's approval.
3. For imports, download the CSV header or use the same first sheet in XLS/XLSX. Files are limited to 3 MB and 25,000 daily rows. Use employee IDs formatted as text, ISO dates or actual Excel date cells and a status of PRESENT, PAID, UNPAID, HALF, SUNDAY or OFF. Supply every scheduled date once per employee and month. Omit unworked Sundays and holidays or use OFF. Use SUNDAY only for approved Sunday work. Example excerpt follows.

```csv
employeeId,date,status
EMP001,2024-06-01,PRESENT
EMP001,2024-06-02,SUNDAY
EMP001,2024-06-03,PAID
```

Preview validates without saving. Confirmation reuploads and validates the file and compares its SHA-256 digest. Correct the first reported error and preview again. The entire batch commits together. Existing monthly records must be edited, and manual replacement clears daily detail. POST /admin/attendance/bulk also accepts an array of manual entries.

4. Choose Calculate beside an attendance row. Set pay date and approved adjustments. Select several rows to calculate together with zero adjustments. The calculation takes the current salary and policy at calculation time, including for past periods. Check those values before any back calculation. Drafts appear in Payroll. Duplicate employee and month calculations are blocked.
5. View the draft and approve it to generate a PDF. Publish to give the employee access. Mark paid only after payment has settled externally. This application records payment status and does not initiate transfers. Reopening an unpaid record archives its snapshot and PDF, withdraws publication and permits a fresh calculation from Attendance. Paid records are final. Download individual PDFs or a month of approved PDFs as ZIP from Payslips. Employee Overview always shows current monthly gross and summarizes the previous three completed months; payslip history appears after payroll is published.
6. Reports offers payroll, PF, Sunday and attendance CSV downloads. Exports include all matches across pages. Payroll reports and dashboard totals include drafts. The payroll report includes the state. Employee history includes only their published and paid records. Employees can download their own attendance CSV; the backend scopes that export to the authenticated employee. Leave views show paid and unpaid days recorded in attendance; there is no separate leave-balance or leave-request workflow.

### Calculation rules

All monetary computation uses BigDecimal. Each line rounds once to two decimal places using HALF_UP. The displayed daily rate is also rounded, while multi-day lines divide after multiplication. Salary is monthly gross plus approved Sundays, incentives, bonus and additional earnings. Regular salary starts at the full fixed amount even for partial joining months. Confirm partial-month treatment before rollout. Paid leave costs zero. Unpaid leave deducts one daily rate per day, half days deduct half each. Loss-of-pay days are informational and never deducted again. Use actual month length or a fixed divisor of 30. Negative net amounts are rejected.

PF defaults to 12% of gross for applicable employees. BASIC_DA uses eligible Basic + DA, CEILING uses the lesser of that value and the configured ceiling, and FIXED uses an approved employee amount. Employer PF uses its own percentage, default zero, on the chosen wage base (gross in FIXED mode). Employer contributions are reported separately. ESI, TDS, professional tax, advance recovery and other authorized deductions are admin inputs. Obtain applicable payroll and statutory review before live use.

For EMP001 in June 2024 enter 25 present, one approved Sunday and no leave or adjustments. Gross earnings are ₹18,600, PF is ₹2,160 and net pay is ₹16,440.

## API and source layout

* src/main/java/maarto contains MVC controllers in Api and Security, DTOs, entity mappings and Spring Data repositories in Models, Office and Mapper for employee data, AttendanceService and AttendanceReader, PayrollCalculationService, PayrollService, PayslipPdf, DirectoryService, and shared validation, ledger and exception handling in Application.
* src/main/resources contains profile configuration and Flyway migrations. Hibernate validates the schema on startup. Apply changes with new versioned migrations.
* frontend/src contains login and navigation in main.tsx, API and in-memory sessions in client.ts, lists and dashboard in Workspace.tsx, forms and pay statements in Editor.tsx and custom Bootstrap styling.
* List responses use items and total. Parameters include period=YYYY-MM, q for name or ID, state, sort=name/code/net, zero-based page and size from 1 to 500. Updates use the returned version. Payroll actions require ?version=N. Payslip IDs are payroll IDs. Upload the multipart field file and pass digest as a query parameter on confirmation.
* Access JWTs last ten minutes. Single-use refresh tokens last seven days, and reset tokens expire after fifteen minutes. Only digests of opaque tokens are stored. Reloading clears browser memory and requires signing in again. Logout revokes all sessions of the account. Five failed attempts lock an account for fifteen minutes. Authentication requests are rate-limited per instance. Requests use explicit bearer tokens and no automatic cookie credentials. The PWA does not persist tokens or cache authenticated API responses. Revisit CSRF protection if switching to cookies.

## Tests and deployment

Run `mvn clean verify` with the PDF font installed and `npm ci --prefix frontend` followed by `npm run build --prefix frontend`. Unit tests exercise arithmetic, PF modes, Excel and leap-year scheduling. MockMvc runs the workflow with H2 PostgreSQL mode. With Docker available, PostgresTest repeats it in PostgreSQL Testcontainers. Without Docker that class skips. To run WorkflowTest directly against an **empty disposable PostgreSQL database** set TEST_DB to its JDBC URL and TEST_PASSWORD for the postgres user and run `mvn -Dtest=WorkflowTest test`. This writes test accounts and payroll data. Never point it at live data. The PWA build generates and precaches the app shell; test with a production build because the service worker is disabled in Vite's normal development server.

Before deployment, require passing tests including PostgreSQL, validate the intended PDF font and company artwork, and verify SMTP delivery and password resets. The supplied PDF implements the requested fields with a text wordmark. The referenced DOCX and original logo were unavailable for comparison.

For production, set the prod profile explicitly. Configure an HTTPS gateway in front of the loopback Nginx port with the external host and APP_ORIGIN, enforce TLS and HSTS, and restrict direct backend access. Configure trusted client IP forwarding for your gateway so rate limiting distinguishes users. Inject secrets from your deployment secret store. Use a dedicated least-privilege runtime database account and separately managed Flyway credentials in hardened deployments. The included Compose database bootstrap uses its database owner for migrations and runtime. Protect and encrypt database storage, backups and network transport. Back up before migrations and rehearse restoring to an isolated database. Review retention for payroll archives, audit logs, tokens and bank data. Monitor health, JVM memory, failed authentication and mail delivery. Size memory and load-test large Excel imports, CSV exports and ZIP downloads, which buffer data in memory. Test the release in staging with synthetic records before processing real salaries.

