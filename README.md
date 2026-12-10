<div align="center">

# MIDAR Admin — مدار للإدارة

**Control app for the MIDAR platform: manage teachers, subscriptions and payments, send notifications, and audit every action — with role-based access.**

![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-API%2024%2B-3DDC84?logo=android&logoColor=white)
![Supabase](https://img.shields.io/badge/Backend-Supabase-3ECF8E?logo=supabase&logoColor=white)

</div>

---

**بالعربي:** تطبيق أندرويد للإدارة بيتحكم في منصة مدار: متابعة المعلمين والطلاب والاشتراكات وطلبات الدفع، إرسال إشعارات، متابعة صحة النظام، وسجل تدقيق لكل عملية، بصلاحيات مختلفة لكل مشرف.

This is the admin companion of the teacher app, **[MIDAR](https://github.com/moooatman2007-cpu/madar-download_updat)**. Both share the same Supabase project; every request is still enforced by Auth, Row Level Security and admin RPCs, so the client holds only a publishable key.

## Features

- **Dashboard & analytics** — platform overview, extended sections and revenue summary.
- **Teachers & students** — browse teachers and students, open teacher details, update account status (approve / reactivate), and permanently delete eligible accounts through a guarded Edge Function (atomic lock, status checks, cleanup across related tables).
- **Subscriptions, plans & payment requests** — review payment requests and manage subscription plans.
- **Notifications** — broadcast messages to teachers and receive push alerts for new registrations and subscription requests (Firebase Cloud Messaging, deduplicated on the server).
- **Background alerts** — foreground service + WorkManager so important events reach admins even when the app is closed.
- **Support center** — read support tickets, reply and update their status.
- **System health** — quick view of the platform's state.
- **Reports** — build and export reports.
- **Audit logs** — a record of admin actions.
- **Role-based access control** — five roles (`SUPER_ADMIN`, `OPERATIONS_ADMIN`, `FINANCE_ADMIN`, `SUPPORT_ADMIN`, `VIEWER_AUDITOR`) with granular permissions, plus a screen to manage admins and their roles.

## Tech stack

| Layer | Tools |
|---|---|
| App | Kotlin, Jetpack Compose, Material 3, Navigation Compose |
| Local | DataStore, WorkManager, session stored encrypted with Android Keystore (AES-GCM) |
| Backend | Supabase (Auth, PostgREST), Postgres migrations with RLS and admin RPCs |
| Serverless | Supabase Edge Functions (Deno / TypeScript) |
| Messaging | Firebase Cloud Messaging |
| CI | GitHub Actions — unit tests, lint, Edge Function tests, Deno type-check, debug APK build |

## Project structure

```
app/
  src/main/java/…/ui           screens and view models
  src/main/java/…/data         models, RBAC, Supabase client, secure session
  src/main/java/…/repository   admin repository and backend calls
  src/main/java/…/alerts       background alert engine, FCM, notifications
  src/main/java/…/export       report export
  sql/                         audit-log table definition
supabase/
  functions/                   admin-delete-teacher, send-admin-push,
                               send-push-notification, send-teacher-broadcast
  migrations/                  push system, revenue summary, admin controls, deletion lock
.github/workflows/             CI
```

## Getting started

**Requirements:** Android Studio (recent), JDK 21, Node.js 24 and Deno (Edge Function checks), and access to the MIDAR Supabase project.

```bash
git clone https://github.com/moooatman2007-cpu/admin-moder-.git
cd admin-moder-
cp .env.example .env     # then fill in the values
```

```properties
SUPABASE_URL=
SUPABASE_KEY=            # publishable key only
```

> Never commit a `service_role` key or any private key. Secrets used by the Edge Functions belong in the Supabase function environment, not in the app.

```bash
./gradlew assembleDebug                 # build a debug APK
./gradlew testDebugUnitTest lintDebug   # unit tests + lint
deno check supabase/functions/admin-delete-teacher/index.ts
```

## Related

- **[MIDAR — Teacher app](https://github.com/moooatman2007-cpu/madar-download_updat)** — the Android app teachers use for students, attendance, grades, reports and WhatsApp notifications.
