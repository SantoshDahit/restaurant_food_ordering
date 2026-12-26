# Free investor demo: Render + TiDB Cloud

Costs nothing. Meant for a demo with made-up data, not for real customers.

## 1. Database (TiDB Cloud)
1. Sign up at https://tidbcloud.com and create a **Starter** instance in **Singapore**. Leave the spending limit at 0.
2. Click **Connect**, generate a password, and note the **host**, **username** (it looks like `abc123.root`) and **password**.

The app creates its own database, tables and demo data on first start.

## 2. App (Render)
1. Push this code to GitHub, on the branch you want Render to use.
2. Sign up at https://render.com with GitHub, then choose **New > Blueprint** and pick this repository and branch. Render reads `render.yaml`.
3. Fill in the values it asks for:

| Name | Value |
|---|---|
| `DB_HOST`, `DB_USERNAME`, `DB_PASSWORD` | from TiDB |
| `SEED_ADMIN_PASSWORD` | your private admin password, 12+ characters |
| `SEED_DEMO_PASSWORD` | the password you give investors, 12+ characters |

The seed passwords apply only on the first start. Changing them in Render later does not change existing accounts.

4. When both services are live, open the `restaurant-demo` address. That is the link to share.

## 3. Keep it awake
Do not skip this. Render stops the backend after 15 minutes without traffic. In a local test with Render's limits, starting again took over 2 minutes; Render may be slower. Create a free monitor (for example at https://uptimerobot.com) that opens this address every 5 to 10 minutes:

`https://<restaurant-demo-api address>/api/v1/health`

One service running all month fits in Render's 750 free hours, but only if the workspace has no other free backend.

Before a meeting, open the site and log in once. The first use of each page is slower than the next.

## Logins
- Investors: `ram.thapa@himalayan.np` with `SEED_DEMO_PASSWORD` (Himalayan Kitchen, which has the most demo data)
- You: `admin@platform.np` with `SEED_ADMIN_PASSWORD`
- Kiosk, no login: `/kiosk/HIMAKL`

## Limits
- New sign-ups do not work: Render's free plan blocks the email that carries the verification code.
- eSewa and Fonepay run in sandbox mode, and only for a restaurant whose sandbox credentials are saved in its settings. Cash and card always work.
- Recent demo sales are topped up each time the backend starts.
