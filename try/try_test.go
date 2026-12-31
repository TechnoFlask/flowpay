package main

import (
	"os"
	"path/filepath"
	"testing"
)

// The limits of a wallet on a local stack (services/wallet-service/db/local).
const (
	fundingLimit = 10000 * rupee
	balanceCap   = 10000 * rupee
)

func TestTheStoryFitsTheLimits(t *testing.T) {
	added, balances := make(map[person]paise), make(map[person]paise)
	for _, line := range topUps {
		if line.card != workingCard {
			continue
		}
		tooMuch := added[line.who]+line.amount > fundingLimit || balances[line.who]+line.amount > balanceCap
		if tooMuch != line.refused {
			t.Errorf("%q: refused is %v, the limits say %v", line.line, line.refused, tooMuch)
		}
		if !line.refused {
			added[line.who] += line.amount
			balances[line.who] += line.amount
		}
	}
	for _, line := range transfers {
		if balances[line.from] < line.amount {
			t.Errorf("%s can't afford %q", line.from.first, line.note)
		}
		if len(line.note) > 100 {
			t.Errorf("too long: %q", line.note)
		}
		balances[line.from] -= line.amount
		if balances[line.to] += line.amount; balances[line.to] > balanceCap {
			t.Errorf("%s can't hold %q", line.to.first, line.note)
		}
	}
	for who, balance := range endBalances() {
		if balances[who] != balance {
			t.Errorf("%s ends with %s, endBalances says %s", who.first, balances[who], balance)
		}
		if who.ending != verified {
			t.Errorf("%s has no wallet", who.first)
		}
	}
}

func TestNobodyInTheStoryIsJustAHandle(t *testing.T) {
	names := make(map[[2]person]string)
	for _, k := range acquaintances {
		if k.who.ending != verified || k.whom.ending != verified {
			t.Errorf("%s and %s need a wallet each", k.who.first, k.whom.first)
		}
		names[[2]person{k.who, k.whom}] = k.as
	}
	for _, line := range transfers {
		if names[[2]person{line.from, line.to}] == "" || names[[2]person{line.to, line.from}] == "" {
			t.Errorf("%s and %s should have named each other", line.from.first, line.to.first)
		}
	}
}

func TestEveryPanBelongsToOnePerson(t *testing.T) {
	seen := make(map[string]string)
	for _, p := range people {
		if p.ending == noForm {
			continue
		}
		if other := seen[p.pan]; other != "" {
			t.Errorf("%s and %s share a PAN", p.first, other)
		}
		seen[p.pan] = p.first
		if len(p.pan) != 10 || p.pan[3] != 'P' || p.pan[4] != p.last[0] || p.pan[9] == 'Z' {
			t.Errorf("%s's PAN is %s", p.first, p.pan)
		}
		digits := p.pan[5:9]
		if (digits == "0000") != (p.ending == declined) || (digits == "9999") != (p.ending == waiting) {
			t.Errorf("%s's PAN ends otherwise than %q", p.first, p.ending)
		}
	}
}

func TestSettingsKeepWhatTheyDontKnow(t *testing.T) {
	path := filepath.Join(t.TempDir(), ".env")
	os.WriteFile(path, []byte("# mine\nKAFKA_PORT=1\nOTHER=x\n"), 0o644)
	s, err := readSettings(path)
	if err != nil {
		t.Fatal(err)
	}
	if err := s.set(map[string]string{"KAFKA_PORT": "2"}); err != nil {
		t.Fatal(err)
	}
	if err := s.set(map[string]string{"OTHER": "", "NEW": "y"}); err != nil {
		t.Fatal(err)
	}
	if got, _ := os.ReadFile(path); string(got) != "# mine\nKAFKA_PORT=2\nNEW=y\n" {
		t.Errorf("got %q", got)
	}
}

func TestOnlyTestKeysOfOneAccountPass(t *testing.T) {
	const pk, sk = "pk_test_51AAAAAAAAAAAAAAxyz", "sk_test_51AAAAAAAAAAAAAAabc"
	for name, keys := range map[string][2]string{
		"live":          {"pk_live_51AAAAAAAAAAAAAAxyz", sk},
		"live secret":   {pk, "sk_live_51AAAAAAAAAAAAAAabc"},
		"swapped":       {sk, pk},
		"two accounts":  {pk, "sk_test_51BBBBBBBBBBBBBBabc"},
		"nothing typed": {"", ""},
	} {
		// Refused before anything is sent, so this needs no network.
		if checkKeys(t.Context(), keys[0], keys[1]) == nil {
			t.Errorf("%s: accepted", name)
		}
	}
	if !sameAccount(pk, sk) {
		t.Error("the same account isn't recognised")
	}
}

func TestStateOfAContainer(t *testing.T) {
	for _, tt := range []struct {
		container container
		want      state
	}{
		{container{State: "running"}, running},
		{container{State: "running", Health: "healthy"}, running},
		{container{State: "running", Health: "starting"}, starting},
		{container{State: "created"}, stopped},
		{container{State: "exited", ExitCode: 143}, stopped},
		{container{State: "exited", ExitCode: 137}, killed},
		{container{State: "exited", ExitCode: 1}, crashed},
	} {
		if got := tt.container.state(); got != tt.want {
			t.Errorf("%+v is %s, want %s", tt.container, got, tt.want)
		}
	}
}

func TestVersions(t *testing.T) {
	for version, want := range map[string]bool{
		"5.8.1": true, "2.24.0": true, "v2.24.6-desktop.1": true, "2.23.9": false, "1.29.2": false, "": false,
	} {
		if atLeast(version, 2, 24) != want {
			t.Errorf("%q: want %v", version, want)
		}
	}
}

func TestWebAddress(t *testing.T) {
	for _, origin := range []string{"git@github.com:a/b.git", "https://github.com/a/b.git", "https://github.com/a/b"} {
		if got := webAddress(origin); got != "https://github.com/a/b" {
			t.Errorf("%s became %s", origin, got)
		}
	}
}

func TestAFailureShowsItsCause(t *testing.T) {
	lines := withoutStackTraces([]string{
		"Exception in thread \"main\" java.net.SocketTimeoutException: Connect timed out",
		"\tat java.base/sun.nio.ch.NioSocketImpl.connect(NioSocketImpl.java:589)",
		"\t... 6 more",
	})
	if len(lines) != 1 {
		t.Errorf("kept %q", lines)
	}
}
