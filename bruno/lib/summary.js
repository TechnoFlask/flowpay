// The admin summary's arithmetic for Bruno's scripts (#70), the same rules as the e2e module's
// AdminSummary: the summary covers everything the stack ever did, so a request never checks a
// total, only how much each grew since a read made just before.
//
// - Money is counted in paise, as integers: no floating point near a sum.
// - Midnight: growth is counted over the days the later read has, each against the same day in
//   the earlier one (absent there is zero). A read at 23:59 IST and one at 00:01 have different
//   todays; a fact lands on one of the two days the later read has, and the day that dropped off
//   the front had nothing new. So the reads ask for `days=2`.
//
// Loaded with require("./lib/summary.js"), relative to the collection's root.

const DAYS = 2;

/** "250.00" → 25000. Two decimals at most, as ADR-0004's amounts are. */
function paise(amount) {
  const [rupees, fraction = ""] = amount.split(".");
  return Number(rupees) * 100 + Number((fraction + "00").slice(0, 2));
}

function totals(list) {
  const byCurrency = {};
  (list || []).forEach((total) => {
    byCurrency[total.currency] = { paise: paise(total.sum), count: total.count };
  });
  return byCurrency;
}

/** A summary response's body as plain numbers: per day, per currency; the stocks. */
function snapshot(body) {
  const days = {};
  body.days.forEach((day) => {
    days[day.day] = { payIns: totals(day.payIns), transfers: totals(day.transfers) };
  });
  const disputes = body.now.disputes;
  return {
    days,
    wallets: body.now.wallets,
    disputes: { open: totals(disputes.open), won: totals(disputes.won), lost: totals(disputes.lost) },
  };
}

const NONE = { paise: 0, count: 0 };

function minus(after, before) {
  return { paise: after.paise - before.paise, count: after.count - before.count };
}

/** How much `kind` ("payIns" or "transfers") grew in `currency` between two snapshots. */
function grown(before, after, kind, currency) {
  return Object.keys(after.days).reduce(
    (sum, day) => {
      const was = (before.days[day] && before.days[day][kind][currency]) || NONE;
      const is = after.days[day][kind][currency] || NONE;
      const delta = minus(is, was);
      return { paise: sum.paise + delta.paise, count: sum.count + delta.count };
    },
    { ...NONE }
  );
}

/** How much a dispute status ("open", "won", "lost") grew in `currency`. */
function disputesGrown(before, after, status, currency) {
  return minus(after.disputes[status][currency] || NONE, before.disputes[status][currency] || NONE);
}

/** GET the summary with the admin's token, inside a script: the snapshot, or null on failure. */
function read(bru, token) {
  const url = bru.interpolate("{{reportingUrl}}/v1/admin/summary?days=" + DAYS);
  return new Promise((resolve) =>
    bru.sendRequest(
      { method: "GET", url, headers: { Authorization: "Bearer " + token }, timeout: 5000 },
      (err, res) => resolve(err || !res || res.status !== 200 ? null : snapshot(res.data))
    )
  );
}

/**
 * Polls until `done(snapshot)` holds: events reach reporting through Debezium and Kafka, a second
 * or two after the money moved. Gives up after `attempts` seconds; the request's tests then fail
 * with what it saw.
 */
async function until(bru, token, done, attempts) {
  for (let attempt = 0; attempt < attempts; attempt++) {
    const now = await read(bru, token);
    if (now && done(now)) {
      return;
    }
    await bru.sleep(1000);
  }
}

/** Waits until two reads 2 s apart agree: nothing from an earlier run still flowing in. */
async function quiet(bru, token) {
  let last = await read(bru, token);
  for (let attempt = 0; attempt < 30; attempt++) {
    await bru.sleep(2000);
    const now = await read(bru, token);
    if (JSON.stringify(now) === JSON.stringify(last)) {
      return;
    }
    last = now;
  }
}

module.exports = { DAYS, paise, snapshot, grown, disputesGrown, until, quiet };
