"""Draws the three diagrams of the READMEs as plain SVG files."""
import os, sys
from xml.sax.saxutils import escape as esc

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)

PAPER, SAND, NAVY, INK = "#f7f2e6", "#ebd9b4", "#14223b", "#14223b"
TEAL, ORANGE, RED, GREY, WHITE = "#0f6c66", "#b4540a", "#b3282d", "#5b6474", "#ffffff"

STYLE = f"""<style>
text {{ font-family: "Segoe UI", -apple-system, BlinkMacSystemFont, "Helvetica Neue", Arial, sans-serif; fill: {INK}; }}
.h {{ font-size: 19px; font-weight: 700; }}
.b {{ font-size: 14.5px; }}
.s {{ font-size: 13.5px; fill: {GREY}; }}
.m {{ font-size: 13.5px; font-weight: 600; }}
.light {{ fill: {SAND}; }}
.pale {{ fill: #d5dbe6; }}
</style>"""


class Svg:
    def __init__(self, w, h, title, desc):
        self.w, self.h, self.items = w, h, []
        self.title, self.desc = title, desc

    def add(self, s):
        self.items.append(s)

    def text(self, x, y, s, cls="b", anchor="start", fill=None, extra=""):
        f = f' style="fill:{fill}"' if fill else ""
        self.add(f'<text x="{x}" y="{y}" class="{cls}" text-anchor="{anchor}"{f}{extra}>{esc(s)}</text>')

    def rect(self, x, y, w, h, fill=WHITE, stroke=NAVY, r=8, sw=1.6, extra=""):
        self.add(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"{extra}/>')

    def line(self, pts, color=NAVY, sw=2, end=True, start=False, dash=None, halo=False):
        d = "M" + " L".join(f"{x} {y}" for x, y in pts)
        if halo:
            self.add(f'<path d="{d}" fill="none" stroke="{PAPER}" stroke-width="{sw + 7}"/>')
        name = {NAVY: "navy", TEAL: "teal", RED: "red", ORANGE: "orange", GREY: "grey"}[color]
        a = f' marker-end="url(#{name})"' if end else ""
        a += f' marker-start="url(#{name})"' if start else ""
        a += f' stroke-dasharray="{dash}"' if dash else ""
        self.add(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{sw}" stroke-linejoin="round"{a}/>')

    def label(self, x, y, s, color=INK, anchor="middle", cls="m", w=None):
        """Text on a line, on a piece of paper of its own."""
        w = w or len(s) * 7.1 + 10
        left = {"middle": x - w / 2, "start": x - 5, "end": x - w + 5}[anchor]
        self.add(f'<rect x="{left:.0f}" y="{y - 14}" width="{w:.0f}" height="20" fill="{PAPER}"/>')
        self.text(x, y, s, cls, anchor, color)

    def save(self, name):
        marks = "".join(
            f'<marker id="{n}" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse"><path d="M0 0.6 L10 5 L0 9.4 z" fill="{c}"/></marker>'
            for n, c in [("navy", NAVY), ("teal", TEAL), ("red", RED), ("orange", ORANGE), ("grey", GREY)]
        )
        body = "\n".join(self.items)
        with open(f"{OUT}/{name}", "w") as f:
            f.write(
                f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {self.w} {self.h}" width="{self.w}" height="{self.h}" role="img" aria-labelledby="t d">\n'
                f'<title id="t">{esc(self.title)}</title>\n<desc id="d">{esc(self.desc)}</desc>\n{STYLE}\n<defs>{marks}</defs>\n'
                f'<rect width="{self.w}" height="{self.h}" rx="14" fill="{PAPER}"/>\n{body}\n</svg>\n'
            )


# ---------------------------------------------------------------- 1. The system
s = Svg(1280, 1000, "FlowPay's architecture",
        "A browser talks to Caddy, which serves the Angular app and passes API calls to the API gateway. "
        "The gateway routes to five services with a database each. Events travel from their outboxes through "
        "Debezium and Kafka. Notification-service pushes live events back to the browser.")


def dark(x, y, w, h, title, sub):
    s.rect(x, y, w, h, NAVY, NAVY, 10)
    s.text(x + w / 2, y + 30, title, "h light", "middle")
    s.text(x + w / 2, y + 52, sub, "b pale", "middle")


CX = 640
s.rect(CX - 160, 34, 320, 68, WHITE, NAVY, 10)
s.text(CX, 64, "Browser", "h", "middle")
s.text(CX, 86, "holds a session cookie, never a token", "s", "middle")
dark(CX - 160, 172, 320, 68, "Caddy", "the only address the browser needs")
s.rect(45, 310, 300, 68, SAND, NAVY, 10)
s.text(195, 340, "Angular app", "h", "middle")
s.text(195, 362, "static files, built once", "b", "middle")
dark(CX - 200, 310, 400, 68, "API gateway", "sessions, CSRF, rate limits, circuit breakers")
s.rect(975, 310, 260, 68, WHITE, NAVY, 10)
s.text(1105, 340, "Keycloak", "h", "middle")
s.text(1105, 362, "sign-up, login, signed tokens", "s", "middle")

s.line([(CX - 60, 102), (CX - 60, 172)])
s.line([(CX - 60, 240), (CX - 60, 310)])
s.label(CX - 74, 280, "/api, /oauth2, /logout", anchor="end")
s.line([(CX - 160, 206), (195, 206), (195, 310)])
s.label(320, 211, "every other path")
s.line([(CX + 200, 344), (975, 344)], start=True)
s.label(907, 349, "OpenID", w=58)
s.line([(CX + 160, 68), (1105, 68), (1105, 310)])
s.label(1105, 186, "the password is typed here, and nowhere else", w=300)

# The services.
W, GAP, X0, Y, H = 180, 18, 45, 490, 134
col = [X0 + i * (W + GAP) for i in range(5)] + [1075]
SW = 160  # the last column
mid = [x + W / 2 for x in col]
names = [
    ("reporting", ["daily totals for admins,", "no personal data"], False),
    ("notification", ["every customer's inbox,", "and the live stream"], False),
    ("kyc", ["identity checks, with", "the PAN encrypted"], True),
    ("wallet", ["balances, limits, and a", "double-entry ledger"], True),
    ("payment", ["card top-ups, refunds,", "disputes"], True),
]
BUS = 450
s.line([(CX, 378), (CX, BUS)], end=False)
s.line([(mid[0], BUS), (mid[4], BUS)], end=False)
for i in range(5):
    s.line([(mid[i], BUS), (mid[i], Y)])
for i, (name, lines, outbox) in enumerate(names):
    x = col[i]
    s.rect(x, Y, W, H, WHITE, NAVY, 10)
    s.text(x + 14, Y + 29, f"{name}", "h")
    for j, l in enumerate(lines):
        s.text(x + 14, Y + 52 + j * 19, l, "s")
    s.add(f'<path d="M{x + .8} {Y + 92} H{x + W - .8} V{Y + H - 10} a9.2 9.2 0 0 1 -9.2 9.2 H{x + 10} a9.2 9.2 0 0 1 -9.2 -9.2 z" fill="{SAND}"/>')
    s.add(f'<g transform="translate({x + 14} {Y + 103})" fill="none" stroke="{NAVY}" stroke-width="1.5"><ellipse cx="8" cy="4" rx="8" ry="3.4"/><path d="M0 4 V16 a8 3.4 0 0 0 16 0 V4"/></g>')
    s.text(x + 38, Y + 118, "Postgres, outbox" if outbox else "Postgres", "m")
s.rect(col[5], Y, SW, H, PAPER, NAVY, 10, extra=' stroke-dasharray="6 5"')
s.text(col[5] + 14, Y + 29, "Stripe", "h")
for j, l in enumerate(["in test mode. Card", "numbers go straight", "to it, and never", "through FlowPay"]):
    s.text(col[5] + 14, Y + 52 + j * 19, l, "s")
s.line([(col[4] + W, Y + 60), (col[5], Y + 60)], start=True)

# Live events, all the way back up.
lx = mid[1] + 50
s.line([(lx, Y), (lx, 418), (CX - 130, 418), (CX - 130, 378)], RED, 2.6, dash="7 5", halo=True)
s.text(lx + 6, 409, "live events", "m", fill=RED)
s.line([(CX + 60, 310), (CX + 60, 240)], RED, 2.6, dash="7 5")
s.line([(CX + 60, 172), (CX + 60, 102)], RED, 2.6, dash="7 5")
s.label(CX + 74, 280, "server-sent events", RED, "start")
s.label(CX + 74, 142, "“something changed, look again”", RED, "start", w=226)

# Temporal, between the two that share a saga.
ty = 660
s.rect(col[3] + 146, ty, 164, 54, NAVY, NAVY, 10)
s.text(col[3] + 228, ty + 23, "Temporal", "h light", "middle", extra="")
s.text(col[3] + 228, ty + 43, "the top-up saga", "b pale", "middle")
s.line([(col[3] + 163, ty), (col[3] + 163, Y + H)], ORANGE, start=True)
s.line([(col[4] + 40, ty), (col[4] + 40, Y + H)], ORANGE, start=True)

# The event bus.
DY, KY = 744, 826
for i, px, lineAt in [(2, col[2], 48), (3, col[3], 48), (4, col[4] + 84, 48)]:
    s.line([(px + lineAt, Y + H), (px + lineAt, DY)], TEAL)
    s.rect(px, DY, 96, 32, WHITE, TEAL, 16)
    s.text(px + 48, DY + 21, "Debezium", "m", "middle", TEAL)
    s.line([(px + lineAt, DY + 32), (px + lineAt, KY)], TEAL)
for x in [mid[0], mid[1], col[2] + 140, col[3] + 120]:
    s.line([(x, KY), (x, Y + H)], TEAL)
s.label(mid[0], 730, "TransferCompleted…", TEAL, w=140)
s.label(mid[1], 730, "KycVerified…", TEAL, w=98)
s.rect(45, KY, col[4] + W - 45, 78, TEAL, TEAL, 10)
s.text(67, KY + 32, "Kafka", "h", fill=WHITE)
s.text(67, KY + 57, "Delivered at least once, handled once: every consumer keeps an inbox. What can't be handled waits in a dead-letter topic.", "b", fill=WHITE)
for i, topic in enumerate(["kyc.application", "wallet.wallet", "wallet.transfer", "payment.top-up", "payment.dispute"]):
    s.text(150 + i * 140, KY + 32, topic, "b", fill="#cfe6e3")

s.rect(col[5], ty, SW, KY + 78 - ty, WHITE, NAVY, 10)
s.text(col[5] + 14, ty + 30, "Grafana", "h")
for j, l in enumerate(["Traces, logs and", "metrics, sent with", "OpenTelemetry.", "", "One payment is one", "trace, from gateway", "through Kafka to", "the notification."]):
    s.text(col[5] + 14, ty + 56 + j * 21, l, "s")

# What the lines mean.
ky = 954
x = 45
for color, dash, label, w in [(NAVY, None, "HTTP request", 175), (TEAL, None, "event", 122), (RED, "7 5", "live event to the browser", 252), (ORANGE, None, "step of a saga", 0)]:
    s.line([(x, ky), (x + 44, ky)], color, 2.4, dash=dash)
    s.text(x + 54, ky + 5, label, "b")
    x += w
s.text(1235, ky + 5, "No service calls another over HTTP, or reads its tables.", "m", "end")
s.save("architecture.svg")


# ---------------------------------------------------------------- 2 and 3. What happens, in order
class Sequence(Svg):
    def __init__(self, w, h, title, desc, lanes, top=34):
        super().__init__(w, h, title, desc)
        self.lanes = {}
        for key, x, name, sub, fill in lanes:
            self.lanes[key] = x
            self.line([(x, top + 58), (x, h - 34)], GREY, 1.2, end=False, dash="2 5")
            isDark = fill in (NAVY, TEAL)
            self.rect(x - 78, top, 156, 58, fill, TEAL if fill == TEAL else NAVY, 10)
            self.text(x, top + 25, name, "h light" if isDark else "h", "middle", WHITE if fill == TEAL else None)
            self.text(x, top + 45, sub, "b pale" if isDark else "s", "middle", "#cfe6e3" if fill == TEAL else None)

    def step(self, n, y, a, b, text, sub=None, color=NAVY, dash=None):
        xa, xb = self.lanes[a], self.lanes[b]
        sign = 1 if xb > xa else -1
        self.line([(xa + sign * 14, y), (xb - sign * 6, y)], color, 2.2, dash=dash, halo=True)
        self.add(f'<circle cx="{xa}" cy="{y}" r="13" fill="{color}"/>')
        self.text(xa, y + 5, str(n), "m", "middle", WHITE)
        left = min(xa, xb) + 24
        self.label(left + 5, y - 9, text, INK, "start")
        if sub:
            self.label(left + 5, y + 21, sub, GREY, "start", "s")

    def box(self, x, y, w, title, lines, stroke=NAVY, fill=WHITE):
        h = 42 + len(lines) * 21
        self.rect(x, y, w, h, fill, stroke, 8)
        self.text(x + 14, y + 25, title, "m", fill=stroke)
        for i, l in enumerate(lines):
            self.text(x + 14, y + 48 + i * 21, l, "b")
        return y + h


q = Sequence(1280, 860, "What happens when Asha sends Ravi ₹120.50",
             "The payment is one database transaction in wallet-service. Its event travels through the outbox, Debezium "
             "and Kafka to notification-service, which tells Ravi's open page to look again.",
             [("asha", 123, "Asha", "browser", WHITE), ("gw", 345, "API gateway", "behind Caddy", NAVY),
              ("wallet", 580, "wallet", "service", WHITE), ("kafka", 790, "Kafka", "wallet.transfer", TEAL),
              ("note", 980, "notification", "service", WHITE), ("ravi", 1157, "Ravi", "browser", WHITE)])
q.step(1, 138, "asha", "gw", "POST /api/v1/transfers", "with an Idempotency-Key")
q.box(235, 176, 220, "Before it goes on", ["session and CSRF token", "at most 10 a minute"])
q.step(2, 292, "gw", "wallet", "the same request", "cookie out, token in")
end = q.box(446, 330, 268, "One database transaction", ["lock both accounts, in a fixed order", "check balance and limits", "ledger: Asha −120.50, Ravi +120.50", "keep the answer under the key", "outbox: TransferCompleted"])
q.step(3, 508, "wallet", "asha", "201, the receipt")
q.step(4, 562, "wallet", "kafka", "Debezium reads the", "outbox from the WAL", TEAL)
q.step(5, 616, "kafka", "note", "the event", None, TEAL)
q.box(860, 642, 240, "One database transaction", ["inbox: seen before? then skip", "a notification for each of them"])
q.step(6, 758, "note", "ravi", "live event", None, RED, "7 5")
q.step(7, 806, "ravi", "wallet", "GET /api/v1/wallets/me, through the gateway: ₹120.50 more, without a reload")
q.box(45, 600, 432, "If the answer gets lost", ["The app sends the same payment again with the same key.", "It gets the first answer back: the money moves once."], ORANGE, "#fdf6e9")
q.save("payment.svg")

t = Sequence(1280, 900, "Adding money by card, as a saga",
             "Payment-service runs a Temporal workflow: reserve room in the wallet, create the payment at Stripe, wait for the "
             "card, and put the money into the wallet. If the last step says no, the card is refunded.",
             [("you", 123, "Customer", "browser", WHITE), ("pay", 440, "payment", "Temporal workflow", NAVY),
              ("wallet", 790, "wallet", "Temporal worker", WHITE), ("stripe", 1120, "Stripe", "test mode", SAND)])
t.step(1, 138, "you", "pay", "POST /api/v1/top-ups")
t.step(2, 192, "pay", "wallet", "Open Funding: is there room for it?", "reserves the room, so it can't be used twice", ORANGE)
t.step(3, 262, "pay", "stripe", "create the payment")
t.step(4, 316, "pay", "you", "what Stripe's card form needs")
t.step(5, 370, "you", "stripe", "the card number, straight into Stripe's own fields, never through FlowPay")
t.step(6, 424, "stripe", "pay", "signed webhook: paid", "through the gateway, and safe to arrive twice")
t.step(7, 494, "pay", "wallet", "FundWallet", "one ledger entry, one event", ORANGE)
t.box(48, 416, 250, "While it waits", ["The workflow sleeps in", "Temporal. A crash or a new", "version loses nothing. After", "5 minutes it is cancelled."], ORANGE, "#fdf6e9")
t.rect(45, 566, 1190, 300, "none", RED, 12, 1.6, ' stroke-dasharray="7 5"')
t.label(66, 571, "Only if the wallet says no after the card was charged", RED, "start", w=372)
t.step(8, 622, "wallet", "pay", "declined, or broken for good", None, RED)
t.step(9, 676, "pay", "stripe", "refund the card", "with a key of its own, so never twice", RED)
t.step(10, 746, "pay", "wallet", "release the reserved room", None, RED)
t.step(11, 800, "pay", "you", "“refunded”, as a notification", "through Kafka, like every event", RED)
t.box(890, 748, 325, "If even the refund fails", ["The workflow stops, alerts, and waits for", "a person: try again, or settle by hand."], RED, "#fbeeee")
t.save("top-up.svg")


# ---------------------------------------------------------------- 4. How a page stays true
v = Svg(1280, 560, "How an open page stays up to date",
        "A live event reaches the tab over one stream. It carries no data: whatever is on screen is loaded again.")


def card(x, y, w, h, title, sub, fill=WHITE):
    isDark = fill == NAVY
    v.rect(x, y, w, h, fill, NAVY, 10)
    v.text(x + w / 2, y + h / 2 - 3, title, "h light" if isDark else "h", "middle")
    v.text(x + w / 2, y + h / 2 + 19, sub, "b pale" if isDark else "s", "middle")


card(45, 60, 220, 230, "Backend", "through Caddy", NAVY)
card(430, 60, 230, 74, "LiveChanges", "one stream for the tab")
v.rect(430, 196, 230, 148, WHITE, NAVY, 10)
v.text(448, 226, "What is on screen", "h")
for i, l in enumerate(["wallet and balance", "passbook, month totals", "notifications", "the identity check"]):
    v.text(448, 252 + i * 24, l, "b")
card(805, 196, 190, 94, "Signals", "the last known answer")
card(1085, 196, 150, 94, "The page", "redraws itself", SAND)
v.line([(265, 97), (430, 97)], RED, 2.6, dash="7 5")
v.label(347, 87, "“look again”", RED, w=92)
v.line([(545, 134), (545, 196)], RED)
v.label(556, 170, "load again", RED, "start", w=80)
v.line([(430, 226), (265, 226)])
v.label(347, 216, "GET", w=38)
v.line([(265, 264), (430, 264)])
v.label(347, 284, "the truth", w=70)
v.line([(660, 243), (805, 243)])
v.line([(995, 243), (1085, 243)])
for x, title, lines in [
    (45, "An event was missed", ["Every connection, also the first and", "every new one, counts as a change.", "So nothing is missed for long."]),
    (455, "The backend is down", ["The last answer stays on screen, and", "is asked for again every 5 seconds", "until it is there."]),
    (865, "Nobody is at the computer", ["These requests are marked, and don't", "count as using the app. After 10 idle", "minutes the login ends all the same."]),
]:
    v.rect(x, 412, 370, 112, "#fdf6e9", ORANGE, 8)
    v.text(x + 16, 438, title, "m", fill=ORANGE)
    for i, l in enumerate(lines):
        v.text(x + 16, 462 + i * 21, l, "b")
v.save("live.svg")
