# MNP Management System (Mobile Number Portability)

Keep your mobile number while switching networks. Users register, sign in, submit
port requests and track their status. Admins review and approve/reject/complete
requests.

The app now runs on **Supabase as the online backend** (Auth + PostgreSQL + Row
Level Security) and the frontend is a static site deployable to **Vercel**. There
is no server to run or maintain.

## Stack

- Frontend: plain HTML + CSS + JS. `js/script.js` talks to Supabase through
  `@supabase/supabase-js` (loaded from the jsDelivr CDN).
- Backend: Supabase Auth (email/password) + PostgreSQL with Row Level Security.
- Config: `js/config.js` holds the Supabase URL and **anon/public** key (safe for
  the browser). On Vercel these come from environment variables at build time.
- Database schema: `supabase/schema.sql` (run once in the Supabase SQL Editor).

## Project layout

```
index.html  login.html  register.html  dashboard.html
port-request.html  track-request.html  404.html
admin/admin-login.html  admin/admin-dashboard.html  admin/requests.html
css/style.css  js/config.js  js/script.js
supabase/schema.sql
scripts/build-frontend.js  package.json  vercel.json  .env.example
```

The old Java/MySQL server (`backend/`, `Dockerfile*`, `render.yaml`,
`docker-compose.yml`, `start-all.*`) is kept for reference but is no longer used
by the deployed app. You can delete it if you do not need it.

## 1. Set up Supabase

1. Create a free project at <https://supabase.com> and wait for it to finish
   provisioning.
2. Open **SQL Editor > New query**, paste the entire contents of
   `supabase/schema.sql`, and click **Run**. This creates `profiles`,
   `mnp_requests`, `request_history`, the triggers, and all Row Level Security
   policies. It is safe to re-run.
3. **Authentication > Providers > Email**: for a quick demo, turn **off**
   "Confirm email" so new accounts can log in immediately. (With it on,
   Supabase sends a confirmation email and the user must confirm first.)
4. **Project Settings > API** — copy the **Project URL** and the **anon public**
   key. You will paste these into the frontend config below.

> Never use the `service_role` / secret key in the frontend. `scripts/build-frontend.js`
> refuses to build with a secret key.

### Create an admin

Admins are normal Supabase Auth users with `profiles.role = 'admin'`:

1. **Authentication > Users > Add user** — set an email and password
   (enable "Auto Confirm User").
2. Copy the user's UUID from **Authentication > Users**, then in **SQL Editor**
   run (replace the UUID):

   ```sql
   update public.profiles set role = 'admin'
   where id = '00000000-0000-0000-0000-000000000000';
   ```

   Use the UUID, not the email: normal users cannot change their profile email.

3. Sign in at `admin/admin-login.html` with that email + password.

## 2. Configure the frontend

### Option A — local development

Edit `js/config.js` and replace the placeholders:

```js
global.MNP_CONFIG = {
    supabaseUrl: "https://YOUR-PROJECT.supabase.co",
    supabaseAnonKey: "YOUR_SUPABASE_ANON_KEY"
};
```

Then serve the repository root with any static server, for example:

```sh
npx serve .
```

Open the printed URL. (`file://` will not work because of browser storage rules.)

### Option B — build with env vars

Copy `.env.example` to `.env`, fill in the values, then:

```sh
npm run build
```

`npm run build` copies the site into `dist/` and writes `dist/js/config.js` from
`SUPABASE_URL` / `SUPABASE_ANON_KEY`. Serve `dist/` to preview the production build.

## 3. Deploy to Vercel

1. Push the repository to GitHub (already wired to this project).
2. In Vercel, **Add New > Project**, import the repo.
3. Framework preset: **Other**. Build command `npm run build`, output directory
   `dist` (already set in `vercel.json`).
4. **Environment Variables** — add both for Production/Preview/Development:
   - `SUPABASE_URL` = `https://YOUR-PROJECT.supabase.co`
   - `SUPABASE_ANON_KEY` = your anon/public key
5. Deploy. The build succeeds even if the variables are missing, but the site
   will show "Supabase is not configured" until they are set. A secret key is
   rejected by the build.
6. In Supabase, no CORS setup is needed for the default `*.supabase.co` API.

Redeploy whenever you change the Supabase keys.

## Data model and security

- `profiles`: `id` (references `auth.users`), `full_name`, `email`, `mobile`,
  `role` (`user`/`admin`). A trigger creates the row automatically on sign-up
  using the `full_name` and `mobile` passed to `signUp`.
- `mnp_requests`: one row per port request with a generated `request_id`
  (`MNP-XXXXXXXXXX`), `status` in `Pending/Approved/Rejected/Completed/Cancelled`.
  A partial unique index blocks duplicate Pending requests for the same
  user + number + route.
- `request_history`: written automatically by triggers on submit and on every
  status change.
- RLS policies:
  - Users can read/update only their own profile and requests, and may only
    cancel (or edit details of) their own **Pending** requests.
  - Admins (via the `is_admin()` helper) can read all requests and update status.
  - A trigger prevents a user from changing `role` or `email`, and the insert
    policy keeps new requests `Pending` so users cannot self-approve.
- Passwords are handled entirely by Supabase Auth (hashed server-side; never
  readable or returned to the browser). This is the "login/fetch account"
  behavior: the browser sends the password to Supabase, which verifies it.

## Troubleshooting

- **"Supabase is not configured"** — the placeholders in `js/config.js` were not
  replaced, or the Vercel env vars are missing. On Vercel, redeploy after adding
  them.
- **Login fails right after registering** — email confirmation is on. Confirm the
  email, or turn confirmation off in **Authentication > Providers > Email**. If you
  keep confirmation on, set **Authentication > URL Configuration > Site URL** to
  your deployed URL so the confirmation link redirects correctly.
- **Admin login says "no admin access"** — the user exists but `profiles.role`
  was not set to `admin`. Run the update SQL above.
- **Permission denied / no rows returned** — the schema/RLS was not applied.
  Re-run `supabase/schema.sql`.
