# The web app (decision 0036)

[Back to the README](../README.md)

## Screenshots

| Sign in | Home: the cards, the balance and the latest payments |
| --- | --- |
| ![Sign in](screenshots/sign-in.jpg) | ![Home](screenshots/home.jpg) |

| Send money, with an optional note | Light mode, with the People card in front |
| --- | --- |
| ![Send money](screenshots/send.jpg) | ![People card in light mode](screenshots/people.jpg) |

| The last 30 days: day by day, where it went, and the monthly limit | Statement: one month, saved as PDF or spreadsheet |
| --- | --- |
| ![Last 30 days](screenshots/spending.jpg) | ![Statement](screenshots/statement.jpg) |

## Build and test it

React 19 and TypeScript, built with Vite, in `frontend/`. `npm run build` writes `frontend/dist`, and Maven packs it into the jar, so the jar serves the page at `/` and the API from one origin (no CORS). Without a build the jar simply has no page; the API is unaffected. The Docker image builds it in its own stage.

```bash
cd frontend
npm ci                       # once
npm test                     # unit tests (Vitest)
npm run build                # type check and production build into frontend/dist
npm run dev                  # http://localhost:5173 with hot reload; /api is proxied to the app on 8080
npx playwright install chromium   # once, for the browser tests
npm run test:e2e             # four browser tests against the running app (demo deposits on); FINCORE_URL if it is not on 8080
```

Each run of the browser tests creates 7 accounts and the app allows 10 sign-ups an hour, so restart the app before running them again.

To put the build into `target/fincore.jar`, run `mvn package` from the project root.

## What it does

The web app looks like a phone wallet (decision 0054). Home is a stack of four cards: FinCore Cash with the balance (which can be hidden), the people you paid, money in and out for the last 30 days with a bar per day, a ring of where it went and an optional monthly limit (`GET /api/v1/wallet/summary` and `/spending`), and the statement. Tapping a card brings it to the front and shows what belongs to it. Send, Add and Withdraw open as a sheet over the wallet, with recent people, quick amounts and an amount you can type. Activity is grouped by day, with a search (person, note or amount), a filter and a detail view for each payment. The statement can be read for one month and saved as a PDF (through the browser's print window) or a spreadsheet file (CSV). Both lists are read page by page with the server's cursor. Two buttons at the top switch between light and dark, and turn the mirror (glass and reflections) on and off; both choices are remembered on the device. The rolling balance is copied from [React Bits](https://reactbits.dev) (licence in `frontend/src/components/reactbits/`).

**Try it as a guest** makes an account with a made-up address and a random password, so nobody has to give a real one; it is gone when you sign out. The sign-up screen says that this is a demo (decision 0061).

How it handles money and sessions:
- **Amounts stay strings.** The form only checks their shape (at most 2 decimals, 0.01 to 1,000,000,000.00) and the server checks again. The few sums the page makes itself (quick amounts adding up, "where it went") are done in whole paise.
- **Retries are safe.** Each payment gets its own `Idempotency-Key`, kept in the tab until the server gives a definite answer. After a network failure, a 5xx, a 429 or an expired sign-in the same payment reuses it, even if other payments were made in between, so confirming again returns the stored result instead of moving money twice, and the success screen says it went through only once.
- **The access token lives in memory only**, never in `localStorage`, so a script injected into the page cannot read it from storage. A browser stays signed in for 7 days through a refresh token in an `HttpOnly`, `SameSite=Strict` cookie that no script can read (decision 0058): after a reload, or when the 15-minute token ends, the page trades it for a new one. Signing out deletes it on the server.
- **Errors show the server's own message and its request id** ("Reference: ..."), so a problem a user reports can be found in the log.
- **The screen answers the click, but never claims more than is true.** Confirm shows "sending" at once and "sent" only when the server has said so; a refusal brings the form back with the amount and the reason. Lists opened before appear at once and are read again behind (decision 0053).
- **The balance is read again** after every movement, on every tab change and when you come back to the window, since money can arrive from someone else.
- **A strict Content-Security-Policy** on the page: scripts, styles and data from this origin only, no inline script, no framing. Only the page and its files (`/`, `/index.html`, `/assets/...`, `/favicon.svg`, GET only) are public; everything else still needs a token.
