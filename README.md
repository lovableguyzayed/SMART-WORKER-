# Smart Worker — Workforce Management (Native Android)

Enterprise workforce management for construction & field teams: workers,
attendance (manual / bulk / employee-ID / QR), payroll with configurable pay
policies, transactions, sites/projects/tasks/departments, closures, leave
ledger, reports, CSV/PDF export and optional cloud replication.

Native Kotlin + Jetpack Compose port of the SmartWorker Flask application —
same business rules, offline-first architecture.

## Build & Run

**Requirements:** Android Studio (latest stable), JDK 17+. Everything else
(Gradle 9.1, SDK components) is fetched automatically.

```bash
./gradlew assembleDebug     # debug APK — works on a fresh clone, no setup
./gradlew assembleRelease   # release APK — falls back to debug signing if no upload key
./gradlew test              # JVM unit tests (payroll engine)
```

APKs land in `app/build/outputs/apk/`.

- **Debug signing:** uses the standard Android debug keystore automatically.
- **Release signing (Play Store):** provide `my-upload-key.jks` in the repo root
  (or `KEYSTORE_PATH`) plus `STORE_PASSWORD` and `KEY_PASSWORD` env vars.
  Without them, `assembleRelease` still succeeds using debug signing.

- **Published APKs:** built by the *Release APKs* workflow. The original key is
  public (it was committed here). To move to the new, secret key: add the
  `NEW_SIGNING_KEYSTORE_BASE64` and `NEW_SIGNING_PASSWORD` secrets, then rename
  `signing/lineage.pending` (the old key vouching for the new one) to
  `signing/lineage.bin`. Android 9+ then updates in place and accepts only the new
  key; Android 8 keeps checking the old one. After the first such release, never
  delete `lineage.bin` or lose the new key: phones would refuse every later update.

## First launch

The app starts empty and asks the owner to create their own account, or to bring
back a backup file. It then shows a recovery code once; that code is the only way
in after a forgotten password. There is no built-in login.

Eight invented workers can be added and removed from **More → Backup → Demo data**.

## Where the data lives

Everything is in a Room database on that one phone. Logins, attendance and payroll
are not shared between phones. **More → Backup** saves the whole app (all records
and photos, salaries included, not encrypted) to one zip file and restores it.

## Cloud sync (optional)

The app is fully offline-first — Room is the source of truth and no
configuration is needed. To enable automatic background replication to
Supabase, copy `.env.example` to `.env` and set:

```
SUPABASE_URL=https://<project>.supabase.co
SUPABASE_ANON_KEY=<anon key>
```

APKs built with these values replicate core tables (workers, attendance,
transactions, sites, projects, assignments) to `sw_*` tables via PostgREST —
every 6 hours in the background (WorkManager) and on demand from
**More → Cloud Backup**. Unconfigured builds skip sync silently.

## Architecture

```
ui/ (Compose screens + ViewModels)  →  data/repo/ (workflow rules)
        →  domain/PayrollCalculator (pure-Kotlin pay engine, unit-tested)
        →  data/db/ (Room: 15 entities)  →  data/sync/ (Supabase replication)
```

MVVM + repository pattern, manual DI (`AppContainer`), Material 3, single
activity, role-based permissions (admin/manager vs scoped attendance users).
