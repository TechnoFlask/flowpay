# Angular frontend: notes for the design

The frontend isn't designed yet. These are points to bring into that design, collected as they come up.

## Idempotency keys: one per intention to pay, not one per click

Raised by the user, 2026-12-24: if the key is made in the click handler, two clicks make two keys, and
the backend sees two valid requests. Both transfers go through. The backend can't detect this, so the
frontend has to get it right.

**The review screen owns the key.** It applies to every write that takes an `Idempotency-Key`.

1. Create the key when the review screen opens ("Send ₹500 to Ravi"), with `crypto.randomUUID()`.
   Never in the click handler.
2. Every attempt at that payment sends the same key: a second click, a retry after a timeout.
3. Keep the key until there is a definite answer. After a timeout, 502, 503 or 504 the money may have
   moved, so a retry must use the same key.
4. Changed details (amount, recipient) are a new payment, so a new key. So is the next payment.
5. Keep the key and the payment's details in `sessionStorage`, so a refresh in the middle of a payment
   doesn't make a new key. The key isn't a secret.
6. Disable the button after the first click. That is for the user; the key is the protection.

What the backend does: the same key with the same request returns the first result, and a second
request that arrives meanwhile waits for it. The same key with different details is refused
(`IDEMPOTENCY_KEY_REUSED`), which means a client bug.

**Not covered:** two tabs paying the same person the same amount get two keys, so two transfers. It
can't be told apart from really paying twice.

**Open:** a warning for that case ("You just sent ₹500 to Ravi. Send again?"). A separate feature, not
decided.
