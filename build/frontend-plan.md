# Angular frontend: build plan (S-41)

Written 2026-12-30, so the build can resume from here alone. The decisions are in `decision-log.md`,
section **S-41**; the numbers in brackets below point there. Nothing is built yet.

## Ground rules

- **Where:** steps 1 to 3 on a branch from `main` (ad3cb38) in the backend repo. Steps 4 to 10 in a new
  repo (.18), for example `flowpay-frontend`. Ask the user before creating it on GitHub.
- **Before each step:** show the file list and wait for a yes. **After it:** explain what was built, then
  wait again.
- **Commits:** no Claude attribution; no S-/I- ids or mention of the decision log. Explicit paths.
- **Files:** Write/Edit for source, never Bash rewrites.
- **Checks:** backend steps run that service's `check`; frontend steps run lint, tests and a build.
  Verify locally and push once, because Actions minutes are limited.
- No test depends on real time passing. The idle clock and the resends take a fake clock.

## Questions for the user

| Question | Needed by | Proposal |
|---|---|---|
| When does "Check and finish" go away? The key is forgotten after 24 hours. | Step 6 | After 1 hour, then point to the activity list. |
| How long do waiting screens keep checking every 30 seconds? | Step 5 | 5 minutes, then a "Check again" button. |
| A demo login for visitors? Anyone could use it. | Deployment | Discuss then; not part of this plan. |

## Backend steps

### 1. Can the gateway carry an event stream? (throwaway test)

The one part of the design that may not work, so it comes first. A test service sends an event every few
seconds for over a minute, through the real gateway routes. Nothing is kept except the answer, and
perhaps the test.

- **Find out:** does each event arrive at once, or only when the response ends? Does `read-timeout: 15s`
  cut a stream that is open longer, or one that is silent longer? What does the circuit breaker record
  when the browser leaves, or when the service stops mid-stream?
- **Done when:** each question has an answer from a run, not from reading code.
- **If it fails:** stop and go back to the user. Options: a client of its own for the stream's route, or
  short polling on waiting screens only.

**Result, 2026-12-30** (`EventStreamTest`, local branch `gateway-event-stream`, uncommitted; 3 s timeout
in tests):

- Each event arrives at once. The gateway library flushes `text/event-stream` by itself.
- `read-timeout` covers the whole response, so it cuts every stream, busy or quiet. The browser sees a
  normal end. Two of the five checks fail for this reason, as they should until it is fixed.
- The breaker counts a stream as answered when its headers arrive. Neither a browser leaving nor a service
  stopping counts as a failure.
- The service learns that a browser left only when it next sends something, so the heartbeat is needed.
- A timeout that cuts a stream is logged as an ERROR ("Unhandled exception", `IOException: closed`). So the
  service should close its streams before the gateway's timeout does.
- **A fix that worked** in a throwaway test: a second `ProxyExchangeHandlerFunction` with its own
  `RestClient` (`HttpClientSettings.withReadTimeout`), for the stream's route only. It must be a bean, or the
  library never loads its header filters and every request is a 500; and `defaultCandidate = false`, so the
  other routes keep theirs. A hung wallet-service was still a 504 after 3 s.
- **Chosen: that fix** (.27), built in step 3 together with the stream.

### 2. `/me`, and idle time that ignores the stream (.3, .10, .12)

- `GET /api/v1/me` in the gateway: Customer id, display name, roles. A 401 without a session.
- A logged-out `/me` must not use up the 20 a minute per address that login attempts share. Give it a
  limit of its own rather than none.
- The gateway ends a session after 10 minutes without a request **that counts**. The stream's path doesn't
  count. Same shape as `LongestLogin`, which already ends a login after an hour.
- `/me` also says when the hour ends, so the app can warn. The gateway already reads `auth_time`.
- **Done when:** a session with only the stream open ends after 10 minutes; any other request extends it;
  the hour still can't be extended; `/me` never returns a token.

Watch for:
- Tomcat's own idle timeout sees every request, the stream included, so it can't do this job. It stays as
  the clean-up for closed browsers.
- Keycloak's idle limit for this client is 15 minutes and is longer on purpose. Keep it longer.
- Which name Keycloak puts in the ID token depends on its scopes. Check before promising a display name.
- "Stay logged in" calls `/me`, so `/me` with a session counts as activity.

**Built 2026-12-30**, uncommitted on `gateway-event-stream`: `MeController`, `Me`, `IdleLogin`, and a limit
of 60 a minute for a logged-out `/me`. Gateway `check` green (122 tests, 2 stream checks disabled until
step 3). Checked with a real login against a throwaway Keycloak and a 1-minute idle limit: the display name
arrives ("Casey Customer"), `/me` sets the CSRF cookie, a session with only the stream ended, one in use
stayed.

- `roles` holds staff roles only (`["admin"]`), so a Customer gets `[]`. There is no "customer" role in
  Keycloak, only a few of its own that mean nothing to the app.
- The idle limit is `server.servlet.session.timeout`, the same setting Tomcat uses.
- `/me` answers browsers only. A request with an `Authorization` header gets a 404.

### 3. The event stream (.5, .27, .28, .29)

`GET /v1/events` in notification-service, in a `live` package beside `inbox`; `/api/v1/events` for the
browser. A new route in the gateway, with its own longer timeout (step 1's result says how). Point
`EventStreamTest` at the new path and switch its two disabled checks back on.

- An event is sent only after the Notification's transaction has committed, in the same flow.
- The service's README opens with its job: tells Customers what happened, saved and live.
- Open connections are kept in memory per Customer: several tabs each get the event.
- A small heartbeat keeps the connection alive. The service closes it every few minutes, because the token
  is checked only when it opens. The browser reconnects by itself.
- **Done when:** a committed Notification reaches only its own Customer's open tabs; a rolled-back one
  reaches nobody; a redelivered event isn't sent twice; a closed tab leaves nothing behind.

Watch for:
- One copy of the service only. Several would need to tell each other; write that in its docs.
- A slow browser must not hold up the Kafka listener.
- Open streams must not delay a shutdown.
- Not every change has a Notification: a cancelled Top-up and a refund have none. The 30-second check
  covers those.

**Built 2026-12-30**, uncommitted on `gateway-event-stream`: `EventsController`, `EventStreams`, `LiveEvent`
and `HeartbeatSchedule` in `live`; one announcement in `NotifyCustomer`; the gateway's `/api/v1/events` route
with its own client and a 6-minute timeout. Both services' `check` green (gateway 123 tests, notification 85,
none skipped). Run for real on a throwaway stack, from a browser session to a Kafka event: the event arrived,
a heartbeat came every 30 s, and the stream ended cleanly after 5 minutes.

- An event's data is `{"type":"FUNDING_COMPLETED"}`, one of the Notification types. No id (.32).
- It has no `event:` name, so `EventSource.onmessage` gets them all.
- The gateway sends the browser nothing until the service's first byte, so the service sends a comment at
  once. Otherwise `onopen` would come only with the first event or heartbeat.

## Frontend steps

### 4. New repo, colours, login and logout (.2, .3, .10, .15, .16, .18, .19, .21, .22)

- Angular 22 (22.3.4 when this was written), Tailwind through `ng add`, Angular Aria and the CDK, Vitest.
- The folders of .16, and the lint rule that a page never imports from another page.
- The navy and sand colours, named by job, light and dark, with a switch.
- `/me` on load; the public page; the two halves (Customer, `/admin`) as lazy routes with a guard.
- The idle clock: warning at 9 minutes, shared between tabs, checked again on wake. Logout is `POST /logout`,
  then a full page load.
- CI: lint, tests, build. READMEs that link to each other.
- Built in three parts: the look, then login and logout, then the idle warning.
- **Part 1 built 2026-12-30** in `flowpay/frontend` (own git repo, nothing committed, not on GitHub yet): the
  public page, colours, theme switch (Auto, Light, Dark), import rule, CI, README. Then the typeface
  and the arriving payment (.34), then a full landing page (.35, .36). Lint, 7 tests and the build pass; seen on phone and desktop, light and dark. Aria and the CDK wait for the first dialog (part 3).
- Part 2 must decide: "Create an account" goes to the same login address, where Keycloak has a "Register"
  link. Going straight to the sign-up form needs a small gateway change.
- The import rule allows only `core`, `shared` and the folder itself. Add `wallet` to it in step 5 (.16).
- Part 3 must also handle a 401 from any call: straight to `/` with a full page load (user, 2026-12-30). Today
  the app only learns at the next reload that a session is over.
- **Part 2 built 2026-12-30**, tried by the user: `Session`, route checks, home and admin placeholders,
  top bar, messages; `LoginOrSignUp` in the gateway; port 4200 in the realm file. Gateway `check` green (124
  tests), frontend 23. Run for real on a throwaway Keycloak: Casey, Ada, a new sign-up, `/admin` refused,
  logout and Back, a failed login, the gateway down at logout and at load.
- The user's own `flowpay-keycloak-1` was created from the deleted `payment-build` folder, so it must be created
  again to get today's realm file. That loses the accounts in it: ask first.
- The theme must also cover the login page's other form: a fixed email with a "start over" button, shown when
  a session here ended without a logout.
- **Keycloak's theme and the sign-up rules built 2026-12-30** (.40, .41). Checked on a
  throwaway Keycloak: login, wrong password, every sign-up mistake, a sign-up with accents, the fixed-email page,
  error and expired pages, a stand-in Google button; light, dark and phone.
- After deployment: Google login (.42).
- **Part 3 built 2026-12-30** (.43 to .45), tried by the user: `LoginClock`, `loginInterceptor`, the warning
  box, the "logged out" message. 40 tests. Run for real: a full 10 minutes idle in two tabs, Esc, typing, the
  hour's notice, a login ended elsewhere, Back. Not tried: a laptop that really sleeps (only with a fake clock).
- Built right after part 2: Keycloak's theme (.37). Our templates for the frame, login and sign-up; our CSS for the rest.
- **Done when:** a Customer and an admin each log in and land in the right place; a Customer on `/admin` is
  turned away; an idle session warns and then clears; the back button shows nothing after logout.

Watch for:
- Angular's dev server is another port, and login builds its return address from the address it sees. The
  dev address must be added to `flowpay-gateway` in `flowpay-realm.json`, and the dev server must forward
  `/api`, `/oauth2`, `/login/oauth2` and `/logout` without changing the host.
- A changed realm file is only read on a fresh start: `down -v`, which wipes local data. Warn the user.
- The browser needs the `XSRF-TOKEN` cookie before the first write. Check that `/me` sets it.

### 5. Home: Wallet, KYC and waiting (.4, .5, .13, .14, .20)

- `WalletService` with one `httpResource`; the last value stays if a reload fails.
- The stream as an observable, with one listener that calls `reload()`. Connect first, then fetch, and
  refetch on every reconnect.
- The six home states from .4. Only 409 `WALLET_NOT_PROVISIONED` means "no Wallet".
- The KYC form, with the backend's field errors next to the fields.
- One line above the KYC form asks for made-up details (.46).
- Built in three parts: the home page and its states with the balance, the KYC form, then the live stream.
- **Part 1 built and committed 2026-12-30** (.47), not pushed: `WalletService`, `KycService`, the wallet card, the KYC
  states, "couldn't load". 62 tests. Run for real on the end-to-end stack: no KYC yet, checking (PAN digits
  9999), rejected (0000), a Wallet about a second after KYC, wallet-service stopped and started again. Not
  seen for real: a balance above zero, a frozen Wallet, a failed refresh, "Setting up your wallet".
- The 11 end-to-end tests pass with the new seeded passwords (2026-12-30).
- **Part 2 built and committed 2026-12-30** (.48), not pushed: `kyc-form.ts`, `field-errors.ts`. 78 tests. Run for real:
  empty form, a birth date under 18, kyc-service stopped (details kept, retry works), then a Wallet through the
  form. Not seen for real: a 409 or 429, and applying again after a rejection.
- **Part 3 built and committed 2026-12-30** (.49, .50), not pushed: `live-changes.ts` in `frontend`, and `IdleLogin` in the gateway
  (`X-Background`). 88 app tests, 125 gateway tests. Run for real: form to Wallet in 1.5 s without a refresh; with
  notification-service stopped, 30 s, and the stream came back by itself; an untouched tab was logged out exactly 10
  minutes after its last use, although it had loaded the Wallet again in between.
- **Open, for the user:** when a login idles out with its tab closed, Keycloak's session lives a few minutes longer. A
  different person logging in or signing up in that browser then gets "already authenticated as different user", with
  the first person's email. Likely fix: the gateway also ends Keycloak's session when its own times out.
- The shared parts: ₹ amount, status label, "couldn't load, try again", toast.
- **Done when:** a new Customer goes from the form to a Wallet without refreshing, also with the stream
  blocked; with wallet-service down, nobody is told to do KYC.

Watch for:
- Reading a resource's value after an error throws. Check `hasValue()` first.
- The PAN is sensitive: never in a URL, a log line or `sessionStorage`.

### 6. Send money (.7, .8, .9, .11, .12, .17, .20)

- The review screen shows the Handle in its three colours (.51).
- Built in two parts: form, review and answer; then a missing answer (Processing, resends, "Check again", after a refresh or
  a new login).
- **Part 1 built 2026-12-30, committed 2026-12-31** (.51, .52): the `send` folder, `shared/handle.ts`, `shared/field-error.ts` (the KYC form uses it
  too). Redesigned 2026-12-31 as a
  payment slip, with the balance and the people paid before beside it (.53): `send/send-people.ts`. 115 tests. Run for real: a Handle that doesn't exist, one's own, over the maximum, wallet-service stopped
  during a payment and the same key sent again afterwards (paid once). Not seen for real: a 429, a recipient who can't receive.
- **Part 2 built and committed 2026-12-31** (.54), outages tried by the user too: `wallet/unfinished-payment.ts`, the resends in `send-service.ts`, a notice on the home
  page. 126 tests. Run for real: an answer lost after the money moved (two 201s, one Transfer), and wallet-service
  down until "Check again", then finished from the home page after a reload (one Transfer). Not seen for real: a new
  login in between, and the 12 hours.
- With step 8, "too late to check" links to the activity list.
- Form, review, Processing, and a definite answer. The logic is a service of its own.
- The review screen makes the key when it opens, never the button. Key, details and Customer id go in
  `sessionStorage`. Full rules: `angular-frontend-notes.md`.
- No answer, or a 500, 502, 503 or 504: resend with the same key a few times, then "Check again".
- A definite answer finishes the key. After a new login the payment is offered, never sent by itself.
- **Done when**, as logic tests with a fake clock: a lost answer is resent with the same key and then stops;
  the same details after a decline get a new key; another Customer's unfinished payment is deleted, and
  nothing about it is available before `/me` has answered. As a screen test: a limit refusal stays on the
  form.

Watch for:
- Resends count towards the 10 transfers a minute. A 429 is not an answer about the money: keep the key.
- A 401 during a resend keeps the key too.
- `IDEMPOTENCY_KEY_REUSED` means our own bug. Show an error and log it; never make a new key to get past it.

### 7. Top-up (.6, .23)

- **Part 1 built and committed 2026-12-31** (.56): everything but the card form, in the `top-up` folder. Now shared with the send page:
  `core/send-again.ts`, `shared/amount-field.ts`, `wallet/your-balance.ts`. 162 tests. Run for real against the fake Stripe: too little,
  too much, paid (page and balance changed by themselves), out of time, someone else's or a wrong address. Not seen
  for real: the refund states, a dispute.
- **Part 2 built and committed 2026-12-31** (.57 to .60): `top-up/card-form.ts`, `top-up/stripe.ts`, `ng.mjs` + `.env.example` (the publishable key),
  `e2e/compose.real-stripe.yaml` in the backend repo. Run with real Stripe (test mode): a good card (1.3 s from Pay to the new
  balance), one Top-up declined, then failed 3-D Secure, then passed it (added once), one left alone (out of time after 5 minutes).
  Attacked for real (.59): left while paying, one Top-up paid three times at once, start answers lost, payment-service killed while the card
  was charged (webhook lost for good), wallet-service killed, Stripe's script blocked, a forged address. One bug found and fixed.
  Then the gateway, Kafka and Postgres killed while the card was charged (.60): no money lost or added twice. Found: 15 seconds of an empty
  box while Postgres is down (fixed, `shared/loading.ts`), and no sign of a paid Top-up on home (for step 8, below). 180 tests.
  Not seen for real: a bank's own full page (`return_url`), refunds, disputes.
- Amount, then `/top-ups/{id}` with Stripe's Payment Element, coloured to match, light and dark.
- `confirmPayment` with `redirect: 'if_required'`; the same page is the `return_url`.
- The states in .6. When `FUNDING_COMPLETED` arrives, check the Funding, then reload the Wallet.
- The start also needs a key, by the same rules as step 6. A 202 means "not ready yet": check the Top-up.
- **Done when:** by hand with Stripe's test cards: paid, declined then paid with another card, 3-D Secure
  passed and failed, a refresh halfway, and a Top-up left to expire. The page's states have screen tests.

Watch for:
- Test that a card's 3-D Secure check stays in the dialog. It is expected, not proven.
- `return_url` puts the `client_secret` in the address. Remove it from the address bar once read.
- The API doesn't say when a Top-up expires, so there is no countdown.
- Locally the payment window is 1 minute; raise `TOP_UP_PAYMENT_WINDOW` for hand tests.

### 8. Activity and Notifications

- **The passbook built and committed 2026-12-31** (.61): `wallet/activity-service.ts`, `wallet/passbook.ts` (both pages use it),
  `activity/activity.ts`, and the line about unfinished Top-ups in `home/wallet-card.ts`. 206 tests. Run for real: sent, two kinds of
  decline, a Top-up paid while home was open, 25 rows over two pages, wallet-service killed, phone size, dark mode.
  Not seen for real by Claude: dispute rows, and money received from another person (the user tried incoming money).
- **Rows unfold a slip** (.62, `wallet/passbook-slip.ts`) and **Cancel on both forms** (.63), built and committed 2026-12-31. 214 tests. Run for
  real: a note with HTML in it, a very long word, a Limit, a new row while slips were open, wallet-service killed.
- **Months with a ring** (.64, .65) built and committed 2026-12-31: `GET /v1/wallets/me/months` in wallet-service (`MonthTotalsQuery`,
  `ReadMonthTotals`), `wallet/month-totals.ts` and `wallet/month-ring.ts`. 225 tests, also with a New York clock. Run for real: the ring
  followed a payment by itself, wallet-service killed and Try again, phone size, dark mode, and all 22 test Wallets add up to their balance.
- **One month to a page** (.66) built and committed 2026-12-31: `?month=` on the activity endpoint (`ReadActivity`, `shared/Months`), and
  `activity/activity.ts` (cover and month tabs) with `activity/month.ts` (one month). 232 tests. Run for real with a test person's history moved to October
  and November: a Top-up a second either side of midnight, 46 rows over three pages, Back, fast clicking, nonsense in the address,
  wallet-service killed while turning the page, phone size. Not seen for real: New Year (has a test).
- **The page as a book** (.67) built and committed 2026-12-31: cover, month tabs, page turn. Run for real: frantic clicking, a book of 25
  months, wallet-service killed, a won dispute's rows, phone size, dark mode. The test account Severus was given August to November by SQL
  (net zero, so the balance is unchanged; reporting-service doesn't know these rows).
- **The bell** (.68), **the note when money arrives** (.69) and the passbook link on a payment too old to check (.70) built and
  committed 2026-12-31: `notifications/`, `shared/toast.ts`, `core/pages.ts`, `shared/just-printed.ts`. 250 tests. Run for real: a Top-up paid while the send page was open (balance,
  dot and note came by themselves), HTML and a very long word in a note, notification-service killed and back, phone size, dark mode.
  The user tried the note and the bell live; new entries now print in on the open roll. Not seen for real by Claude: marking as read failing, Safari and Firefox.
- **Done when:** a received Transfer shows up in the bell, the balance and the activity without a refresh.

Watch for: the API has no unread count. Show a dot if the first page has an unread one, not a number.

### 8b. Tell the Customer about a refund (.30, backend)

- **Built and committed 2026-12-31** (.71): `TopUpRefunded` from payment-service, `TopUpListener` and V4 in notification-service, topic
  `flowpay.payment.top-up`. No frontend change. Checks green for payment (325 tests), notification (87) and reporting (81).
  Run for real with Stripe's test mode, the Wallet frozen by SQL between opening and paying: refunded and in the bell about 3 seconds after the card
  was charged. Again with notification-service down and payment-service killed mid-refund: one refund at Stripe, one event, one message.
  Not seen for real: a refund that fails or stays pending (tests only).
- A deployment must create the topic and its DLT before the new payment-service publishes (`infra/kafka/topics.txt`, topic-init does it).

### 9. Admin dashboard (.1, .2)

- **Built 2026-12-31** (.72 to .74): in `admin/`: `admin.ts` (cover, wallets, tabs), `daybook-days.ts` (a page), `figure.ts` (a number that
  is printed anew when it changes), `summary-service.ts`; in main, reporting-service's `walletsThisMonth` (migration V4). 261 frontend and 83 reporting
  tests. **reporting-service must be deployed before this page.** Its code is a chunk of its own, so a Customer's browser doesn't load it.
- Test admin on the throwaway stack: Albus Dumbledore, with the realm file's admin password.
- One page on `/api/v1/admin/summary`: pay-ins and Transfers per day, Wallets, disputes. Read only.
- **Done when:** it matches the summary endpoint; today is marked as still counting; a Customer's browser
  doesn't download its code on a normal visit.

### 10. The full test and Keycloak's login page (.23, .24, .25, .26)

- The page's GitHub link goes to the backend repo, which is private: visitors get a 404. Before deploying, make it
  public (the user's call; the `notes` branch is in the same repo, so it must move out first).
- One Playwright test against the whole local stack: sign up, KYC, Wallet, top-up, send. It pays through
  Stripe's API with a test card, never through the form. Run by hand before each deploy.
- **Done when:** the full test passes twice in a row from a clean stack, and fails when `mainBalance` is
  renamed.
- **The test is built 2026-12-31, committed** (.89): passes in all three browsers on the running stack, fails when broken on purpose. Run from an empty system the same day:
  it found a Keycloak fault at the first logins (.92), then passed twice in a row in all three browsers.

### 11. Refinement, once every page works (user, 2026-12-31)

- **Cheque book, part 1 committed 2026-12-31** (.75 to .77): the send page. `wallet/most-allowed.ts`, `wallet/limit-stub.ts`,
  `send/earlier-slips.ts`; utilities `cheque-book`, `stub`, `cheque`, `torn-off`; `send/signature.ts` (.77). 273 tests. Paid for real, also with wallet-service stopped mid-payment.
- **Part 2 committed 2026-12-31** (.78 to .80): add money. `wallet/cheque-book.ts` (the book around both pages), `top-up/banknotes.ts`,
  `top-up/top-up-stub.ts`, `shared/figure.ts` (moved from admin); WalletService tries again. `desk` and `slip` are gone. 281 tests. Real Stripe test cards: paid, declined
  and then paid, paid with wallet-service stopped.
- **Navbar committed 2026-12-31** (.81): `frame/signs.ts`, `frame/name-plate.ts`, utilities `beam`, `signs`, `sign`, `name-plate`, `account`. 290 tests.
- **Wide passbook and home as a wallet committed 2026-12-31** (.82 to .85): `home/leather-wallet.ts`, `home/wallet-and-passbook.ts` (was `wallet-card.ts`),
  `core/keep-fresh.ts`. 301 tests.
- **KYC form as an account-opening form built 2026-12-31, committed** (.86, .87): `home/kyc-status.ts`, `kyc/kyc-form.ts`, `kyc/letter-boxes.ts`; the signature moved to `shared`. 313 tests.
- **Empty ruled lines in the home passbook built 2026-12-31, committed** (.88).
- **The daybook as an open ledger built 2026-12-31, committed** (.90): `admin/daybook-days.ts`, utilities `open-ledger`, `right-page`, `ledger-date`. 315 tests.
- **The public page follows one cheque, built 2026-12-31, committed** (.91): `welcome/cheque-journey.ts`, `example-cheque.ts`, `thread.ts`; the login theme in `main` too. 321 tests.

The payment slip (.53) is the bar: the user called it beautiful. Give these the same care:

- The KYC form: still labelled boxes on a card, so it looks generic next to the slip.
- Maybe the home page's balance section too.

## Before deployment, not in this plan

- Caddy serves the built files, and must send the stream on without holding it back.
- Locally over plain HTTP a browser allows only a few connections to one address, and each open tab's
  stream holds one, so many tabs can stall the app. HTTP/2 through Caddy removes this.
- Stopping the gateway waits its full 30 s for open streams, then cuts them (measured). Nothing new is
  accepted meanwhile, and Docker kills a container after 10 s by default. Decide how to stop it: a shorter
  wait, or ending the streams first. notification-service already ends its own, in about 2 s.
- Security headers for the page, with Stripe allowed.
- The demo login, and adding the full test to the deploy checklist.
