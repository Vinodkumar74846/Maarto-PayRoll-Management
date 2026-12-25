# Maarto notifications and birthdays

## Deployment

The existing Spring Boot service starts the scheduler automatically. On startup Flyway runs [V9](src/main/resources/db/migration/V9__push_schedule.sql). Do not run the SQL a second time. Back up production before release. The new tables are additive. Keep them if rolling the app back so history survives. No existing payroll or birth dates are updated.

In production, scheduled messages and birthdays use standard Web Push when the employee has no active Firebase registration or Firebase is off. Employees open Notifications and turn notifications on for each device. All messages also reach the inbox. History counts employees without registered devices as failed for push. Past messages are not replayed.

Flyway V10 adds per-browser delivery tracking. If no explicit VAPID keys are configured, production generates a pair once and stores the private key encrypted using JWT_SECRET. Preserve this secret across deployments. Before rotating it, provision a replacement VAPID pair and have employees register again. Firebase setup below is optional.

1. In Firebase Console register a Web app. In Project settings, Cloud Messaging, enable the HTTP v1 API and generate a Web Push certificate key pair. Check that the FCM Registration API is enabled. Use a service account dedicated to sending messages for this project. Keep the JSON key out of Git, browser builds and chat.
2. In Render, maarto-backend, Environment, add a secret file named `firebase.json` containing the service account JSON. Restrict access to this file and the database. Rotate the key if exposed.
3. Add the following environment variables and deploy. The server obtains the project ID from the credential file. Existing VAPID settings for ordinary announcements and payslip notifications stay unchanged.

| Variable | Value |
| --- | --- |
| FIREBASE_CREDENTIALS_FILE | /etc/secrets/firebase.json |
| FIREBASE_WEB_API_KEY | Web config apiKey |
| FIREBASE_APP_ID | Web config appId |
| FIREBASE_SENDER_ID | Web config messagingSenderId |
| FIREBASE_VAPID_PUBLIC_KEY | Public Web Push certificate key |
| APP_TIMEZONE | Optional IANA zone, defaults to Asia/Kolkata |
| PUSH_POLL_MS | Optional positive delay in milliseconds, default 10000 |

See [Firebase Web setup](https://firebase.google.com/docs/cloud-messaging/js/client), [background delivery](https://firebase.google.com/docs/cloud-messaging/js/receive) and [Render secrets](https://render.com/docs/configure-environment-variables).

## Acceptance checks

Use staging accounts and test devices. Never send trial messages to all employees in production.

1. Open the HTTPS site as an employee. On iPhone use the installed Home Screen app. Open Notifications and enable Scheduled alerts & birthdays. Grant permission. Repeat on a second device. Manual sign-out unregisters the browser. Leave the employee signed in and close the tab.
2. As admin, open Push Notification Management. Choose Individual employee and the test account, enter title and message and send now. Check the employee inbox and both devices. Click the alert to open Notifications. Check Delivery details. Sent means FCM accepted a device request, not proof that a person saw it.
3. Schedule a new alert two minutes ahead. Choose Custom, one minute, three total sends. Pause before the start, confirm no sends, then resume. Editing resets the future run count. Deleting cancels future runs and preserves history. For 09:00 through 17:00 every two hours use 120 minutes and five sends. End is inclusive. Recipient lists are snapshots taken at save time. Disabled and deleted accounts are skipped.
4. In staging use a test employee with today's month and day of birth. Sign in, refresh, navigate and compare with another employee and admin. Verify a single annual birthday entry and automatic removal at local midnight. The worker checks on startup, day changes and hourly for newly updated profiles. February 29 matches only February 29. Reduced motion turns animations off.
5. Run Maven tests with Java 25 and a valid PDF_FONT. Run npm ci and npm run build inside frontend. PushTest uses disposable H2 records and offline SDK initialization.

The backend maintains durable jobs and unique per-occurrence device rows. Temporary failures retry after one, two and four minutes. Expired registrations are removed. A crashed sender's lease expires after three minutes. Reusing a browser notification tag limits duplicate displays after ambiguous network failures, but FCM cannot guarantee exactly-once receipt. Missed intervals are coalesced. Expired schedules are not replayed. For punctual alerts use an always-running instance. [Render Free](https://render.com/docs/free) sleeps after inactivity.

## Files

Added this guide, frontend/public/firebase-messaging-sw.js, frontend/src/Push.tsx, frontend/src/push.css, src/main/java/maarto/{PushApi,PushWorker,FirebaseDelivery}.java, src/main/resources/db/migration/V9__push_schedule.sql and src/test/java/maarto/PushTest.java.

Updated pom.xml, frontend/package.json, frontend/package-lock.json, frontend/src/{client.ts,main.tsx,sw.ts} and src/main/java/maarto/{Security,WebPages}.java.
