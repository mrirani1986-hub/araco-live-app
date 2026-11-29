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

## What's in this version (Phase 1)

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
| Alerts + notifications | Phase 2 |
| Trade journal + stats | Phase 3 |
| Account / positions from MT5 | Phase 4 |
| Placing orders (with confirmation, demo first) | Phase 5 |

TradeMate **cannot place trades** in this version. The code for orders doesn't exist yet.

---

## 1. What you need

1. **A Windows PC** that stays on while you want to use the app.
2. **MetaTrader 5** from Amana, logged in to your **demo** account.
3. **Python 3.12** from https://www.python.org/downloads/windows/.
   During install, **tick "Add python.exe to PATH"**.
4. **An Anthropic API key**: https://console.anthropic.com → *API keys* → *Create key*.
   Add a small amount of credit (for example $10) and set a monthly limit under *Limits*.
5. **A free Tailscale account** (https://tailscale.com). This gives you a private HTTPS
   address without buying a domain. More on this in step 6.
6. **Your Android phone** with Chrome.

---

## 2. Install (one time)

Open **PowerShell** (Start menu → type `PowerShell`) and run these lines one by one.
Change the first line to wherever you downloaded the project.

```powershell
cd C:\TradeMate\trademate\backend
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements-dev.txt
```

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

## 9. Start TradeMate automatically when the PC starts (optional)

1. Create a file `C:\TradeMate\start-trademate.bat` containing:
   ```bat
   @echo off
   cd /d C:\TradeMate\trademate\backend
   call .venv\Scripts\activate.bat
   python run.py
   ```
2. Press `Win+R`, type `shell:startup`, press Enter.
3. Put a **shortcut** to `start-trademate.bat` in that folder.
4. Also add MetaTrader 5 to the same folder, and in Windows *Power settings* set
   **Sleep: Never** while plugged in.

---

## 10. How much does the AI cost?

Every answer shows its cost, and **Settings → AI cost** shows today, this month and all time.
Rough guide:

| Mode | Model | Typical cost per question |
|---|---|---|
| **Deep analysis** | Claude Opus 5.5 | about $0.05 to $0.30 (several AI steps per answer) |
| **Quick** | Claude Haiku 5.5 | under $0.01 |

- The price check and the lot calculator in the **Market** tab don't use the AI, so they're free.
- Chart screenshots add a little (the app shrinks them first).
- Long chats cost more per question, because the AI re-reads the chat. Start a **new chat** (＋) for each new idea.
- Set a monthly spending limit at https://console.anthropic.com (Settings → Limits).
- The counter is an estimate from list prices. Your real bill is in the Anthropic console.

To make deep analysis cheaper but a bit less thorough, set `ANALYSIS_EFFORT=low` in `.env`.
To make it more thorough (and more expensive), set `ANALYSIS_EFFORT=high`.

If the main model ever declines a request for safety reasons, Anthropic automatically
re-runs it on a recommended backup model. This is the "fallback" setting in
`app/agent/loop.py`, and it's billed at that model's price.

---

## 11. Security checklist ✅

- [ ] `.env` secrets encrypted (`python -m app.cli encrypt-env`) and `master.key` backed up on a USB stick.
- [ ] `HOST=127.0.0.1` in `.env`. That way only Tailscale's HTTPS can reach the app.
- [ ] Strong password + PIN. 5 wrong logins block logins for 15 minutes; 5 wrong PINs log the phone out.
- [ ] Monthly limit set in the Anthropic console.
- [ ] **When you create any broker or exchange API key (later phases):**
  - **Disable withdrawals.** TradeMate never needs them.
  - **Turn on IP whitelisting** for your PC's public IP only.
  - Give only the permissions needed (read-only for Phase 4).
- [ ] Windows is updated and has a password; the PC is not shared.
- [ ] Settings → *Audit log* lists every tool the AI used. Check it now and then.

---

## 12. Backups

Everything lives in `backend\data\`:
- `trademate.db`: chats, settings, costs, audit log
- `uploads\`: your chart screenshots
- `master.key`: needed to read the encrypted `.env`

Stop TradeMate and copy the whole `data` folder somewhere safe (USB or cloud) every week.

---

## 13. Problems?

| Problem | Fix |
|---|---|
| `python` is not recognized | Reinstall Python and tick **Add to PATH**, then open a new PowerShell. |
| Chat says *API key is missing or invalid* | Check `ANTHROPIC_API_KEY` in `.env`, run `encrypt-env` again, restart. |
| *Cannot connect to MetaTrader 5* | Open MT5 and log in. If you have 2 MT5s, set `MT5_PATH` to the right `terminal64.exe`. |
| *Symbol not found at your broker* | Check the exact name in MT5 Market Watch (right-click → *Show All*). |
| Phone can't open the page | Tailscale must be ON on the phone, and `python run.py` running on the PC. |
| *Add to Home screen* missing | Use the `https://` address (not `http://`) in Chrome. |
| Asked for PIN often | Change `PIN_LOCK_MINUTES` in `.env` (default 5). |
| Forgot password / PIN | On the PC: `python -m app.cli set-password` |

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
│   │   ├── cli.py             set-password, encrypt-env, check
│   │   ├── market/            data sources: mock.py (fake), mt5.py (MetaTrader 5)
│   │   └── agent/             prompts.py (rules), tools.py (what the AI can call), loop.py
│   └── tests/                 pytest, all with mock data and a fake AI (free to run)
└── frontend/                  the phone app (PWA): HTML/CSS/JS, no build step
```

How the AI works: `agent/loop.py` sends your message to Claude with the tool list from
`agent/tools.py`. Claude asks for tools (`get_price`, `compute_indicators`, ...); the
backend runs them, logs them to the audit log, and sends the results back. This repeats
until Claude writes the answer. The system prompt forbids stating any number that didn't
come from a tool.
