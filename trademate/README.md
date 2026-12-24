# TradeMate: your personal AI trading assistant

TradeMate is an app on your phone that talks to an AI (Claude) running through your
own Windows PC. The AI reads real prices from your MetaTrader 5 terminal (Amana),
calculates indicators, and gives you structured analysis in Arabic or English.

```
 Phone (TradeMate app)  --HTTPS-->  Your Windows PC  --> MetaTrader 5 (prices)
                                        |            --> Claude AI (analysis)
                                        └-- SQLite database (chats, costs, logs)
```

Your API keys and broker details stay on the PC. The phone only ever sees the app.

---

## What's in this version (all 5 phases)

| Feature | Status |
|---|---|
| Chat in Arabic / English, typed or spoken | ✅ |
| Analysis with trend, levels, entry/SL/TP, R:R, lot size, confidence, invalidation | ✅ |
| Chart screenshot analysis (photo from your phone) | ✅ |
| Indicators computed in code: RSI, MACD, EMA 20/50/200, ATR, support/resistance | ✅ |
| Quick price + position-size calculator (no AI, free) | ✅ |
| AI cost counter (today / month / total) | ✅ |
| Login with password + PIN, auto-lock after 5 min | ✅ |
| Audit log of every tool the AI uses | ✅ |
| Price & indicator alerts (RSI, MACD cross, EMA cross, close vs EMA) | ✅ Phase 2 |
| Phone notifications (Web Push) + Telegram backup | ✅ Phase 2 |
| Ask the AI to set alerts for you ("نبهني إذا وصل الذهب 2700") | ✅ Phase 2 |
| Trade journal with screenshots, R and P&L computed for you | ✅ Phase 3 |
| Stats: win rate, average R, profit factor, max drawdown, best/worst setups, equity curve | ✅ Phase 3 |
| Weekly review written by the AI (automatic every Sunday) | ✅ Phase 3 |
| MT5 account: balance, equity, margin, open positions with live P&L (read-only) | ✅ Phase 4 |
| Risk warnings (no stop-loss, limits, daily loss, low margin) + notifications | ✅ Phase 4 |
| Closed MT5 trades imported into the journal automatically | ✅ Phase 4 |
| Placing orders: the AI prepares a ticket, **you** confirm, limits enforced in code | ✅ Phase 5 |
| Kill switch: close everything and stop trading | ✅ Phase 5 |

Trading is **OFF** until you switch it on (with your PIN), works on a **demo account** only
unless you change a setting on the PC, and **nothing is ever sent without your tap on Confirm**.

---

## 1. What you need

1. **A Windows PC** that stays on while you want to use the app.
2. **MetaTrader 5** from Amana, logged in to your **demo** account.
3. **Python 3.12**, using the classic installer:
   https://www.python.org/ftp/python/3.12.10/python-3.12.10-amd64.exe
   On the first screen, **tick "Add python.exe to PATH"**, then click *Install Now*.
   (Don't use the new "Python Install Manager" from the main download page. It can
   clash with a copy from the Microsoft Store.)
4. **An Anthropic API key**: https://console.anthropic.com → *API keys* → *Create key*.
   Add a small amount of credit (for example $10) and set a monthly limit under *Limits*.
5. **A free Tailscale account** (https://tailscale.com). This gives you a private HTTPS
   address without buying a domain. More on this in step 6.
6. **Your Android phone** with Chrome.

---

## 2. Install (one time)

Open **PowerShell** (Start menu → type `PowerShell`, use the normal one, not "as
administrator"). First download TradeMate into `C:\TradeMate\trademate` with this
**one line**:

```powershell
irm https://raw.githubusercontent.com/mrirani1986-hub/araco-live-app/main/trademate/get-trademate.ps1 | iex
```
(If that says *404 Not Found*, the code isn't on `main` yet: use the same line with
`main` replaced by `ccr-f3720eb0-bwhk6p`.)

It ends with a green **Done**. Run the same line again later to get updates. It never
touches your `.env`, `.venv` or `data` folder.

Then run these lines **one at a time** (paste a line, press Enter, wait, then the next):

```powershell
cd C:\TradeMate\trademate\backend
& "$env:LOCALAPPDATA\Programs\Python\Python312\python.exe" -m venv .venv
.\.venv\Scripts\Activate.ps1
python --version
pip install -r requirements-dev.txt
```

`python --version` must say **3.12.x**. The second line uses the full path to Python 3.12
on purpose: if you also have another Python (e.g. 3.14), a plain `python` may start that one.
Use a normal PowerShell window, not "Run as administrator".

> If PowerShell says *"running scripts is disabled"*, run this once, then try again:
> `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`

From now on, every time you open a new PowerShell window for TradeMate, first run:

```powershell
cd C:\TradeMate\trademate\backend
.\.venv\Scripts\Activate.ps1
```

---

## 3. Settings (.env file)

```powershell
copy .env.example .env
notepad .env
```

In Notepad:

- Paste your key after `ANTHROPIC_API_KEY=`
- Leave `MARKET_PROVIDER=mock` for the first test (fake prices). Change it to `mt5` later (step 7).
- Save and close.

Now **encrypt the secrets** inside `.env`:

```powershell
python -m app.cli encrypt-env
```

This creates `data\master.key`. **Copy that file to a USB stick.** Without it, the
encrypted values in `.env` can't be read. Never send `.env` or `master.key` to anyone.

---

## 4. Create your login

```powershell
python -m app.cli set-password
```

Choose a password (10+ characters) and a PIN (4 to 8 digits). Typing is hidden, which is normal.

---

## 5. Test and start

```powershell
python -m pytest            # should end with "passed" (tests use fake data, no cost)
python -m app.cli check     # checks the AI key and market data
python run.py               # starts TradeMate
```

**Shortcuts (double-click, no typing):** in `C:\TradeMate\trademate\` you'll find
- `start-trademate.bat`: starts TradeMate
- `check-trademate.bat`: tests the AI key, login and MT5 connection
- `update-trademate.bat`: downloads the latest version (close TradeMate first)

Tip: right-click `start-trademate.bat` → *Send to* → *Desktop (create shortcut)*.

Open http://localhost:8000 in the PC's browser and log in. Leave the PowerShell window
open: closing it stops TradeMate. Press `Ctrl+C` in it to stop.

---

## 6. Reach it from your phone (HTTPS, no domain needed)

We use **Tailscale**. It connects your phone and PC privately, with a real HTTPS
certificate, and nobody else on the internet can even see the app.

**On the PC**
1. Install Tailscale from https://tailscale.com/download/windows and sign in.
2. Open https://login.tailscale.com/admin/dns and make sure **MagicDNS** is on, then
   click **Enable HTTPS** (under *HTTPS Certificates*).
3. In PowerShell (TradeMate must be running in another window):
   ```powershell
   tailscale serve --bg 8000
   ```
   It prints an address like `https://my-pc.tail1234.ts.net`. That's your app's address.
   (`--bg` keeps it running after reboot. To stop it: `tailscale serve reset`.)

**On the phone**
1. Install **Tailscale** from the Play Store and sign in with the **same account**.
2. Turn the Tailscale switch on.
3. Open Chrome and go to your `https://....ts.net` address.

> Tailscale must be switched on in the phone to reach TradeMate. It uses very little battery.

---

## 7. Install the app on your Android home screen

1. In Chrome, open your `https://....ts.net` address and log in once.
2. Tap the **⋮** menu (top right).
3. Tap **Add to Home screen** → **Install**.
4. The TradeMate icon appears on your home screen. It opens full-screen like a normal app.

To change the language, tap **Settings → English / العربية**.
For voice input, tap the 🎤 button and allow the microphone when asked.

---

## 8. Switch from fake prices to your MT5 (Amana) data

1. Open MetaTrader 5 and log in to your **demo** account.
2. In `.env`, set `MARKET_PROVIDER=mt5`. Leave `MT5_LOGIN`, `MT5_PASSWORD` and `MT5_SERVER`
   **empty**. TradeMate then uses the terminal you're already logged into, so your broker
   password is not stored anywhere.
3. If Amana's symbols have an ending (for example `XAUUSD.m`), put it in `MT5_SYMBOL_SUFFIX`.
   You can see the exact names in MT5's *Market Watch*. TradeMate also searches automatically.
4. Restart TradeMate (`Ctrl+C`, then `python run.py`) and run `python -m app.cli check`.
   It should show a real gold price.

MT5 must stay open while TradeMate runs. Settings → *System* shows whether it's connected
and whether the account is demo or real.

---

## 9. Alerts and notifications (Phase 2)

### Turn on notifications on your phone
1. Open the **installed** TradeMate app (from the home screen icon, see step 7).
2. Go to the **🔔 Alerts** tab and tap **Enable notifications**, then **Allow**.
3. Tap **Send test**. A notification should appear within a few seconds.

Notifications reach your phone through Google's push service, even when the app is
closed. **The PC must be on and TradeMate running** to check alerts and send them.

### Create an alert
- **In the Alerts tab:** choose the symbol and type, fill in the fields, then tap **Create alert**.
- **Or ask in chat:** "نبهني إذا وصل الذهب 2700", or "alert me when EURUSD H1 RSI goes below 30".
  The AI asks before creating alerts. Alerts it created are marked *by assistant*.

| Type | Example | Fires when |
|---|---|---|
| Price reaches a level | XAUUSD 2700 | the price touches the level. Up or down is detected automatically. |
| RSI | H1, above 70 | RSI(14) moves above/below the value |
| MACD cross | H4, bullish | the MACD line crosses its signal line |
| EMA cross | H1, EMA20/EMA50, bullish | the fast EMA crosses the slow EMA |
| Close vs EMA | D1, below EMA200 | a candle closes on the other side of the EMA |

Good to know:
- Alerts are checked every 30 seconds (`ALERT_CHECK_SECONDS` in `.env`).
- Indicator alerts look at **closed candles only**, so a candle that's still forming can't trigger a false alarm.
- An alert fires **once**, when the condition **becomes** true. If it's already true when you create it, the app warns you and waits for the next time.
- After an alert fires it moves to **Triggered**. Tap **Re-arm** to watch it again.
- Alerts only notify you. They never open or close trades.

### Let Claude add price alerts from outside the app (optional, 7.4)
Claude (or any script you trust) can add a **price alert** like "XAU/USD above 3725"
with a secret key. It appears in the Alerts tab on the PC and the phone with its number
and time, marked *from Claude (external)*, and notifies you like any other alert.

1. On the PC, in the `backend` folder: `python -m app.cli external-key`
   It prints a key starting with `tmx_` **once**. Give it to Claude. Running the command
   again makes a new key and the old one stops working.
2. Claude sends:
   ```
   POST <address>/api/external/alerts
   Authorization: Bearer tmx_...
   x-trademate: 1
   Content-Type: application/json

   {"text": "XAU/USD above 3725"}
   ```
   or `{"symbol": "XAU/USD", "op": "below", "level": 3610, "note": "optional"}`.
   The answer has the alert's `id`, `created_at` and `description`.
3. To switch it off: `python -m app.cli external-key-off`

What the key can do: **only add price alerts**. It can't log in, read your chats,
account or other alerts, delete anything or trade. Wrong keys are counted: after 10 in
15 minutes every external call is refused for a while. At most 30 external alerts per hour.
Every call is in the audit log.

**Where Claude can reach it from**
- *Claude running on this PC* (Claude Code / Desktop): use `http://127.0.0.1:8000`.
- *A device on your Tailscale network*: your `https://....ts.net` address.
- *Claude in the cloud* can't see your Tailscale network. If you need that, publish
  **only this one address** with Tailscale Funnel on a separate port:
  ```powershell
  tailscale funnel --bg --https=8443 --set-path=/api/external http://127.0.0.1:8000/api/external
  ```
  then check with `tailscale funnel status` that only `/api/external` is listed on 8443.
  Never run `tailscale funnel 8000`: that would put the whole app on the internet.

## 10. Telegram backup (optional)

If a push notification can't be delivered (for example, you turned notifications off),
TradeMate can send the alert to Telegram instead.

1. In Telegram, open **@BotFather**, send `/newbot`, choose a name, and copy the **token** it gives you.
2. On the PC, put it in `.env`: `TELEGRAM_BOT_TOKEN=...`, then run `python -m app.cli encrypt-env` and restart TradeMate.
3. In Telegram, open your new bot and send it any message (e.g. `hi`).
4. In the app: **Alerts → Telegram (backup) → Connect Telegram**. You'll get a "✅ connected" message in Telegram.
5. Choose when to use it: **only if push fails** (default), **always**, or **off**.

## 11. Trade journal (Phase 3)

Open the **📒 Journal** tab (الدفتر).

**Log a trade:** tap **Log a trade** and fill in symbol, buy/sell, entry, stop-loss,
lots, exit, setup, notes and (optionally) a chart screenshot. Then tap **Save**.
- **Leave the exit empty** while the trade is still open. Tap the trade later to add the exit.
- **Always enter the stop-loss.** It's needed to measure the trade in **R**.
- **Real P&L** (optional): type what MT5 shows, including commission and swap, and it
  replaces the calculated amount.
- **Or just tell the AI** in a new chat: "سجّل صفقة شراء ذهب دخول 3778 وقف 3747 خروج 3826
  لوت 0.03 Pullback". It shows you the details first and saves only after you confirm.

**What R means:** R is your result divided by what you risked. Risking $50 and making
$100 is **+2R**. Losing the full stop is **-1R**. R lets you compare trades of different
sizes fairly.

**The numbers** (week / month / all):

| Number | Meaning | Good sign |
|---|---|---|
| Win rate | % of trades that made money | Depends on your R: 40% is fine if wins are +2R |
| Avg R (expectancy) | average result per trade | above 0 |
| Profit factor | money won ÷ money lost | above 1 (1.5+ is solid) |
| Max drawdown | biggest drop from a high point | as small as possible |
| By setup | which setups work for *you* | keep the best, reduce the weakest |

Results only become trustworthy after about **20 closed trades**. The app reminds you.

**Weekly review:** every **Sunday at 8 pm** (PC time), the AI reads your week and writes
what went well, what to fix, which setups to keep, and 1 or 2 focus points. A notification
tells you when it's ready. You can also tap **Write review now** at any time, and turn the
automatic review off with the checkbox. Each review costs about $0.05 to $0.10 (free if
there were no trades).

**Your setup list** is at the bottom of the Journal tab (*Setup list*): one name per line.

## 12. Your MT5 account and risk warnings (Phase 4)

Open the **Account** tab (الحساب). It needs `MARKET_PROVIDER=mt5` and MT5 open.

- **Top:** balance, equity, open profit/loss, **today's result** against your daily limit,
  margin level and free margin. A green **demo** or red **REAL** badge shows which account
  MT5 is logged into.
- **Open positions:** each with entry → current price, SL/TP, live profit/loss, and how
  much it risks (money and % of balance). Refreshes every 5 seconds while the tab is open.
- **Read-only:** TradeMate can only *read* your account. It has no code that can open,
  change or close a trade (a test checks this). Trading arrives in Phase 5, demo first,
  and only with your confirmation.

**Risk warnings:** set your limits in **Settings → Risk settings**:

| Limit | Default | Warning when… |
|---|---|---|
| Max risk per trade | 2% | one position would lose more than this at its stop-loss |
| Max total open risk | 5% | all open positions together risk more than this |
| Max open positions | 5 | you have more positions open |
| Max daily loss | 3% | today's closed + open result is down by this much |
| (always) | | a position has **no stop-loss**, or margin level is below 200% / 100% |

Warnings show in red/yellow at the top of the Account tab. TradeMate checks every minute
and sends **one notification** when a new warning appears (not every minute). You can turn
the notifications off in Settings.

**Journal import:** every 10 minutes, trades you closed in MT5 are copied into the journal
with MT5's exact profit (incl. commission and swap). Tap a trade to add the setup and notes.
R is calculated when the trade was opened with a stop-loss. There's also an **Import from
MT5** button in the Journal tab (last 30 days). Times of imported trades are your
broker's server time.

**Lot calculator:** now uses your **real MT5 balance** automatically.

## 13. Placing trades with confirmation (Phase 5)

**Read this whole section before switching trading on.**

### How an order happens
1. **A ticket is prepared.** Either you fill in **Account → Trading → New order**, or you ask
   the AI in chat ("اشترِ ذهب بمخاطرة 1% ووقف تحت الدعم"). The AI can only *propose*.
2. **The code checks every limit.** If anything fails, the ticket is marked **Rejected**
   with the reasons, and it can never be sent.
3. **You review and tap ✅ Confirm & send** within 2 minutes (otherwise it expires).
   Just before sending, all checks run **again with fresh prices**.
4. The order goes to MT5 as a **market order with your stop-loss** (comment "TradeMate",
   magic number 260505). You get a notification with the fill price.

### The hard limits (the AI cannot change them)
- Trading switch ON. Turning it on needs your **PIN**.
- Symbol is in your **allowed list** (default XAUUSD, EURUSD, GBPUSD, USDJPY).
- **A stop-loss is required**, on the correct side of the price.
- Risk per trade ≤ your max (default 2%). Lots are sized from risk % if you leave them empty.
- Total open risk ≤ your max (5%). No new orders while any position has **no stop-loss**.
- Open positions < your max (5). Today's loss hasn't hit your daily limit (3%).
- Market open, and a volume your broker accepts.

### One-time MT5 setting: "Algo Trading"
MT5 has its own master switch for orders sent by programs. In the MT5 toolbar, click
**Algo Trading** so its icon turns **green**. Also check **Tools → Options → Expert Advisors →
"Allow algorithmic trading"**. If it's off, TradeMate's ticket shows *"MT5 'Algo Trading'
button is OFF"* and nothing is sent. (Switching it on does not trade by itself. TradeMate
still needs your Confirm for every order.)

### Demo first, real only on purpose
- With a **demo** account, it works as soon as you switch trading on.
- A **real** account is **blocked** unless `ALLOW_REAL_TRADING=true` is set in `backend\.env`
  (on the PC, not in the app). Even then, **every** confirmation asks for your PIN. Only
  consider it after weeks of testing on demo.

### 🛑 Kill switch
The big red button on the Account tab **closes every open position at market** (including
ones you opened in MT5 yourself), cancels waiting tickets and turns trading OFF. Use it
when something looks wrong. You can still close trades in MT5 directly, as always.

### Good to know
- Everything (proposals, rejections, confirmations, fills, kill switch) is in **Settings → Audit log**.
- Executed trades appear in the journal automatically once you close them (Phase 4 import).
- If the PC, MT5 or internet is down, nothing can be sent. Your stop-losses live at the
  broker, so they still work.

## 14. Start TradeMate automatically when the PC starts (optional)

1. Press `Win+R`, type `shell:startup`, press Enter.
2. Put a **shortcut** to `C:\TradeMate\trademate\start-trademate.bat` in that folder.
4. Also add MetaTrader 5 to the same folder, and in Windows *Power settings* set
   **Sleep: Never** while plugged in.

---

## 15. How much does the AI cost?

Every answer shows its cost, and **Settings → AI cost** shows today, this month and all time.
Rough guide:

| Mode | Model | Typical cost per question |
|---|---|---|
| **Deep analysis** | Claude Opus 5.5 | about $0.05 to $0.30 (several AI steps per answer) |
| **Quick** | Claude Haiku 5.5 | under $0.01 |

- The price check and the lot calculator in the **Market** tab don't use the AI, so they're free.
- **Journal statistics don't use the AI** (free). Only the weekly review does.
- **Alerts don't use the AI**, so they're free no matter how many you have. Only asking the AI to create one costs a little.
- Chart screenshots add a little (the app shrinks them first).
- Long chats cost more per question, because the AI re-reads the chat. Start a **new chat** (＋) for each new idea.
- Set a monthly spending limit at https://console.anthropic.com (Settings → Limits).
- **AI daily budget** (Settings → Risk settings, default **$5/day**): once today's AI cost
  reaches it, the chat pauses until tomorrow (free features keep working). 0 = no cap.
- Long chats get cheaper automatically: after ~40k tokens, old tool results (stale prices and
  candles) are dropped from what's sent to the AI, keeping the last 6. Still, start a
  **new chat** for each new idea.
- The counter is an estimate from list prices. Your real bill is in the Anthropic console.

To make deep analysis cheaper but a bit less thorough, set `ANALYSIS_EFFORT=low` in `.env`.
To make it more thorough (and more expensive), set `ANALYSIS_EFFORT=high`.

If the main model ever declines a request for safety reasons, Anthropic automatically
re-runs it on a recommended backup model. This is the "fallback" setting in
`app/agent/loop.py`, and it's billed at that model's price.

---

## 16. Security checklist ✅

- [ ] `.env` secrets encrypted (`python -m app.cli encrypt-env`) and `master.key` backed up on a USB stick.
- [ ] `HOST=127.0.0.1` in `.env`. That way only Tailscale's HTTPS can reach the app.
- [ ] Strong password + PIN. 5 wrong logins block logins for 15 minutes; 5 wrong PINs log the phone out.
- [ ] Monthly limit set in the Anthropic console.
- [ ] **When you create any broker or exchange API key (later phases):**
  - **Disable withdrawals.** TradeMate never needs them.
  - **Turn on IP whitelisting** for your PC's public IP only.
  - Give only the permissions needed (read-only for Phase 4).
- [ ] Windows is updated and has a password; the PC is not shared.
- [ ] Keep `ALLOW_REAL_TRADING=false` and use your **demo** account until you've tested trading for weeks. The Account tab shows a red **REAL** badge if MT5 is logged into a live account.
- [ ] Settings → *Audit log* lists every tool the AI used. Check it now and then.
- [ ] If you made an external alert key, keep it secret like a password. Lost or shared it? Run `python -m app.cli external-key` (new key) or `external-key-off`.

---

## 17. Backups

Everything lives in `backend\data\`:
- `trademate.db`: chats, settings, costs, audit log
- `uploads\`: your chart screenshots
- `master.key`: needed to read the encrypted `.env`
- `vapid_private.pem`: your notification key. If it's lost, just tap *Enable notifications* again on the phone.

Stop TradeMate and copy the whole `data` folder somewhere safe (USB or cloud) every week.

---

## 18. Problems?

| Problem | Fix |
|---|---|
| `python` is not recognized | Install Python with the classic installer from step 1 and tick **Add python.exe to PATH**. Then **close PowerShell and open a new one**. If it still fails: Windows Settings → Apps → Advanced app settings → **App execution aliases** → turn **off** `python.exe` and `python3.exe`. |
| *Python Install Manager installation failed … already installed* | Ignore that installer. Use the classic installer link from step 1. |
| Chat says *API key is missing or invalid* | Check `ANTHROPIC_API_KEY` in `.env`, run `encrypt-env` again, restart. |
| *Cannot connect to MetaTrader 5* | Open MT5 and log in. If you have 2 MT5s, set `MT5_PATH` to the right `terminal64.exe`. |
| *Symbol not found at your broker* | Check the exact name in MT5 Market Watch (right-click → *Show All*). |
| Phone can't open the page | Tailscale must be ON on the phone, and `python run.py` running on the PC. |
| *Add to Home screen* missing | Use the `https://` address (not `http://`) in Chrome. |
| Asked for PIN often | Change `PIN_LOCK_MINUTES` in `.env` (default 5). |
| Forgot password / PIN | On the PC: `python -m app.cli set-password` |
| Order fails: *AutoTrading disabled by client (10027)* | Click **Algo Trading** in the MT5 toolbar so it turns green (see section 13). |
| Ticket says *Market closed* on a weekday | Check MT5 shows moving prices. If your broker's server time is unusual, set `MT5_SERVER_UTC_OFFSET` in `.env`. |
| *Enable notifications* is greyed out | Notifications are blocked: Chrome → ⋮ → Settings → Site settings → Notifications → allow your `ts.net` address. |
| Test notification says *not delivered* | Enable notifications first, or connect Telegram. Check that the PC has internet. |
| Alert shows an error | Usually MT5 is closed or the symbol name is wrong. It retries automatically every check. |
| Notifications stopped after reinstalling the app | Tap *Enable notifications* again. Old phones are removed automatically. |

---

## For developers: project layout

```
trademate/
├── backend/
│   ├── run.py                 start the server
│   ├── .env.example           settings template
│   ├── app/
│   │   ├── main.py            web server + API routes + security headers
│   │   ├── auth.py            password + PIN login, sessions, lockouts
│   │   ├── config.py          loads .env (decrypts ENC: values)
│   │   ├── secretbox.py       encryption of secrets in .env
│   │   ├── db.py              SQLite tables
│   │   ├── audit.py           audit log
│   │   ├── costs.py           Claude API cost counter (price table here)
│   │   ├── indicators.py      RSI, MACD, EMA, ATR, support/resistance (pandas)
│   │   ├── risk.py            position-size calculator
│   │   ├── alerts.py          alert conditions + background checker (Phase 2)
│   │   ├── external.py        key-protected endpoint: add price alerts from outside (7.4)
│   │   ├── journal.py         trade journal: R, P&L and statistics (Phase 3)
│   │   ├── review.py          weekly AI review + Sunday scheduler
│   │   ├── risk_monitor.py    account snapshot, risk warnings, background watcher (Phase 4)
│   │   ├── execution.py       order tickets, hard limits, confirmation, kill switch (Phase 5)
│   │   ├── notifier.py        sends notifications: Web Push, then Telegram
│   │   ├── webpush.py         Web Push encryption (RFC 8291) + VAPID signing
│   │   ├── telegram.py        Telegram bot messages
│   │   ├── cli.py             set-password, encrypt-env, check, external-key(-off)
│   │   ├── market/            data sources: mock.py (fake), mt5.py (MetaTrader 5, read-only),
│   │   │                      trader.py (the ONLY file that sends orders)
│   │   └── agent/             prompts.py (rules), tools.py (what the AI can call), loop.py
│   └── tests/                 pytest, all with mock data and a fake AI (free to run)
└── frontend/                  the phone app (PWA): HTML/CSS/JS, no build step
```

How the AI works: `agent/loop.py` sends your message to Claude with the tool list from
`agent/tools.py`. Claude asks for tools (`get_price`, `compute_indicators`, ...); the
backend runs them, logs them to the audit log, and sends the results back. This repeats
until Claude writes the answer. The system prompt forbids stating any number that didn't
come from a tool.

**Agent version 6 (Dec 2026 upgrade):** answers run as a background job on the PC. The
phone shows each step live (📊 indicators XAUUSD H1, 💼 positions…), and if the phone
sleeps or you reload, it picks the answer up again. The AI knows the current date and
time, must tell you about stale data or a closed market, and has a **scan_market** tool:
ask "what looks good today?" to get one overview of your symbols before going deeper.

**Agent version 7:** the AI can delete alerts (**delete_alerts**). Say "delete the gold
alert" or "delete all my alerts". For something vague like "delete the old ones", it lists
the matching alerts first and asks which to remove. Every deletion is in the audit log.

Each phase adds a new *agent version* (prompt + tool list) in `agent/tools.py`. A chat
keeps the version it started with, because changing Claude's tools mid-chat invalidates
its saved reasoning. Start a **new chat** to use the newest tools.
