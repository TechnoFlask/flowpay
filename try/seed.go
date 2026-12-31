package main

import (
	"context"
	"crypto/sha1"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"time"
)

// seeding acts out the story in hogwarts.go. Nobody is written into a database: everyone signs up,
// has their identity checked, pays with Stripe's test cards and sends money, as you would.
//
// It can be stopped and run again: people who exist log in, and every payment has the same
// idempotency key each time, so none is made twice.
type seeding struct {
	stack     stack
	say       func(string)
	customers map[person]*customer
}

func (s stack) seed(ctx context.Context, say func(string)) error {
	seeding := seeding{stack: s, say: say, customers: make(map[person]*customer)}
	for _, step := range []func(context.Context) error{
		seeding.enrol, seeding.awaitWallets, seeding.addMoney, seeding.sendMoney, seeding.checkBalances, seeding.nameEachOther, seeding.appointTheHead,
	} {
		if err := step(ctx); err != nil {
			return err
		}
	}
	return s.settings.set(map[string]string{hogwarts: "moved-in"})
}

func (s *seeding) enrol(ctx context.Context) error {
	for _, p := range people {
		c, err := signIn(ctx, p)
		if err != nil {
			return err
		}
		s.customers[p] = c
		if p.ending == noForm {
			s.say(p.name() + " signs up, and never fills in the form")
			continue
		}
		status, err := c.call(ctx, http.MethodGet, "/v1/kyc/applications/current", "", nil, nil)
		if status == http.StatusNotFound {
			_, err = c.call(ctx, http.MethodPost, "/v1/kyc/applications", "",
				map[string]string{"legalName": p.name(), "dateOfBirth": p.born, "pan": p.pan}, nil)
		}
		if err != nil {
			return fmt.Errorf("%s's application: %w", p.name(), err)
		}
		s.say(p.name() + " signs up and hands in the form")
	}
	return nil
}

func (s *seeding) awaitWallets(ctx context.Context) error {
	for _, p := range people {
		c := s.customers[p]
		switch p.ending {
		case verified:
			var wallet struct{ Handle string }
			if err := await(ctx, p.name()+"'s wallet", func() (bool, error) {
				status, err := c.call(ctx, http.MethodGet, "/v1/wallets/me", "", nil, &wallet)
				if status == http.StatusConflict {
					return false, nil
				}
				return err == nil, err
			}); err != nil {
				return err
			}
			c.handle = wallet.Handle
			s.say(fmt.Sprintf("%s is %s", p.name(), c.handle))
		case declined:
			var application struct{ Status string }
			if err := await(ctx, p.name()+"'s answer", func() (bool, error) {
				_, err := c.call(ctx, http.MethodGet, "/v1/kyc/applications/current", "", nil, &application)
				return application.Status == "REJECTED", err
			}); err != nil {
				return err
			}
			s.say(p.name() + " is declined, whatever name he goes by now")
		case waiting:
			s.say(p.name() + " is still being checked, he may be hiding")
		}
	}
	return nil
}

func (s *seeding) addMoney(ctx context.Context) error {
	for i, t := range topUps {
		var started struct{ ID, ClientSecret string }
		c, key := s.customers[t.who], keyFor("top-up", i)
		_, err := c.call(ctx, http.MethodPost, "/v1/top-ups", key, rupees(t.amount), &started)
		var refusal problem
		switch {
		case t.refused && errors.As(err, &refusal):
			s.say(t.line)
			continue
		case t.refused:
			return fmt.Errorf("%s's ₹%s should have been refused: %w", t.who.first, t.amount, err)
		case err != nil:
			return fmt.Errorf("%s adds ₹%s: %w", t.who.first, t.amount, err)
		}
		if t.card == brokenCard {
			// The answer to a repeated request is the first one's, so its secret may be used up.
			if err := payByCard(ctx, s.stack.settings.get(publishableKey), started.ClientSecret, t.card); !errors.Is(err, errCardDeclined) {
				s.say(t.line + ", as last time")
				continue
			}
			s.say(t.line)
			continue
		}
		if err := s.payFor(ctx, c, started.ID, started.ClientSecret, t); err != nil {
			return err
		}
		s.say(fmt.Sprintf("%s: ₹%s", t.line, t.amount))
	}
	return nil
}

// payFor pays a Top-up that is still open, and waits until the money is in the wallet.
func (s *seeding) payFor(ctx context.Context, c *customer, id, clientSecret string, t topUp) error {
	paid := false
	return await(ctx, fmt.Sprintf("%s's ₹%s", t.who.first, t.amount), func() (bool, error) {
		var now struct{ State string }
		if _, err := c.call(ctx, http.MethodGet, "/v1/top-ups/"+id, "", nil, &now); err != nil {
			return false, err
		}
		switch now.State {
		case "FUNDED":
			return true, nil
		case "AWAITING_PAYMENT":
			if paid {
				return false, nil
			}
			paid = true
			return false, payByCard(ctx, s.stack.settings.get(publishableKey), clientSecret, t.card)
		case "CREATED", "PAID":
			return false, nil
		default:
			return false, fmt.Errorf("%s's ₹%s ended as %s", t.who.first, t.amount, now.State)
		}
	})
}

func (s *seeding) sendMoney(ctx context.Context) error {
	for i, t := range transfers {
		body := rupees(t.amount)
		body["recipientHandle"], body["note"] = s.customers[t.to].handle, t.note
		if _, err := s.customers[t.from].call(ctx, http.MethodPost, "/v1/transfers", keyFor("transfer", i), body, nil); err != nil {
			return fmt.Errorf("%s pays %s: %w", t.from.first, t.to.first, err)
		}
		s.say(fmt.Sprintf("%s pays %s ₹%s: %s", t.from.first, t.to.first, t.amount, t.note))
	}
	return nil
}

// checkBalances compares every wallet with the story.
func (s *seeding) checkBalances(ctx context.Context) error {
	for p, expected := range endBalances() {
		var wallet struct{ MainBalance struct{ Amount string } }
		if _, err := s.customers[p].call(ctx, http.MethodGet, "/v1/wallets/me", "", nil, &wallet); err != nil {
			return err
		}
		if wallet.MainBalance.Amount != expected.String() {
			return fmt.Errorf("%s has ₹%s and should have ₹%s: that is worth a bug report",
				p.name(), wallet.MainBalance.Amount, expected)
		}
	}
	s.say("Every wallet holds exactly what the story says")
	return nil
}

// nameEachOther fills the address books. A name that is there already stays, as you may have
// written it.
func (s *seeding) nameEachOther(ctx context.Context) error {
	const contacts = "/v1/wallets/me/contacts"
	named := make(map[person]map[string]bool)
	for _, k := range acquaintances {
		c, handle := s.customers[k.who], s.customers[k.whom].handle
		if named[k.who] == nil {
			var book struct{ Contacts []struct{ Handle string } }
			if _, err := c.call(ctx, http.MethodGet, contacts, "", nil, &book); err != nil {
				return fmt.Errorf("%s's address book: %w", k.who.first, err)
			}
			named[k.who] = make(map[string]bool)
			for _, contact := range book.Contacts {
				named[k.who][contact.Handle] = true
			}
		}
		if named[k.who][handle] {
			continue
		}
		if _, err := c.call(ctx, http.MethodPut, contacts+"/"+handle, "", map[string]string{"name": k.as}, nil); err != nil {
			return fmt.Errorf("%s writes down %s: %w", k.who.first, k.as, err)
		}
	}
	s.say("Everyone writes down who is who")
	return nil
}

// appointTheHead makes an admin. That can't be done by signing up, so it goes through Keycloak's
// own admin tool.
func (s *seeding) appointTheHead(ctx context.Context) error {
	script := `cd /opt/keycloak/bin && export C="--config /tmp/seed.config" &&
./kcadm.sh config credentials $C --server http://localhost:8080 --realm master --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" &&
{ ./kcadm.sh create users $C -r flowpay -s username="$1" -s email="$1" -s firstName="$2" -s lastName="$3" -s emailVerified=true -s enabled=true || true; } &&
./kcadm.sh set-password $C -r flowpay --username "$1" --new-password "$4" &&
./kcadm.sh add-roles $C -r flowpay --uusername "$1" --rolename admin
result=$?; rm -f /tmp/seed.config; exit $result`
	cmd := s.stack.compose(ctx, "exec", "-T", "keycloak", "sh", "-c", script, "sh",
		theHead.email(), theHead.first, theHead.last, everyonesPassword)
	if out, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("making Dumbledore an admin: %w: %s", err, strings.TrimSpace(string(out)))
	}
	s.say(theHead.name() + " takes the admin's chair")
	return nil
}

func rupees(amount paise) map[string]string {
	return map[string]string{"amount": amount.String(), "currency": "INR"}
}

// keyFor is the same UUID every time for the same line of the story.
func keyFor(kind string, line int) string {
	h := sha1.Sum(fmt.Appendf(nil, "hogwarts/%s/%d", kind, line))
	h[6], h[8] = h[6]&0x0f|0x50, h[8]&0x3f|0x80
	return fmt.Sprintf("%x-%x-%x-%x-%x", h[0:4], h[4:6], h[6:8], h[8:10], h[10:16])
}

// await asks once a second until it is done, for two minutes at most.
func await(ctx context.Context, what string, isDone func() (bool, error)) error {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Minute)
	defer cancel()
	for {
		done, err := isDone()
		switch {
		case ctx.Err() != nil:
			return fmt.Errorf("%s took more than 2 minutes", what)
		case err != nil:
			return fmt.Errorf("%s: %w", what, err)
		case done:
			return nil
		}
		pause(ctx, time.Second)
	}
}
