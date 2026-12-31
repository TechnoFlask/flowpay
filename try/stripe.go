package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"os/exec"
	"strings"
	"time"
)

const (
	stripeAPI      = "https://api.stripe.com/v1"
	stripeKeysPage = "https://dashboard.stripe.com/test/apikeys"
)

// checkKeys refuses everything but two test keys of one Stripe account. A live key never gets as
// far as being sent anywhere.
func checkKeys(ctx context.Context, publishable, secret string) error {
	switch {
	case strings.Contains(publishable, "_live_") || strings.Contains(secret, "_live_"):
		return errors.New("that is a live key: switch Stripe to test mode and copy the keys there")
	case !strings.HasPrefix(publishable, "pk_test_"):
		return errors.New("the publishable key starts with pk_test_")
	case !strings.HasPrefix(secret, "sk_test_"):
		return errors.New("the secret key starts with sk_test_")
	case !sameAccount(publishable, secret):
		return errors.New("the two keys belong to different Stripe accounts")
	}
	request, _ := http.NewRequestWithContext(ctx, http.MethodGet, stripeAPI+"/balance", nil)
	request.SetBasicAuth(secret, "")
	response, err := stripeClient.Do(request)
	if err != nil {
		return errors.New("couldn't reach Stripe: are you online?")
	}
	response.Body.Close()
	switch response.StatusCode {
	case http.StatusOK:
		return nil
	case http.StatusUnauthorized:
		return errors.New("Stripe doesn't know that secret key: copy it again")
	default:
		return fmt.Errorf("Stripe answered %s, try again in a minute", response.Status)
	}
}

var stripeClient = &http.Client{Timeout: 20 * time.Second}

// sameAccount: after "51", both keys go on with the account they belong to. Very old ones don't.
func sameAccount(publishable, secret string) bool {
	p, s := strings.TrimPrefix(publishable, "pk_test_"), strings.TrimPrefix(secret, "sk_test_")
	if !strings.HasPrefix(p, "51") || !strings.HasPrefix(s, "51") || len(p) < 16 || len(s) < 16 {
		return true
	}
	return p[:16] == s[:16]
}

// webhookSecretOf asks Stripe what it will sign its messages to this computer with.
func webhookSecretOf(ctx context.Context, secret string) (string, error) {
	cmd := exec.CommandContext(ctx, "docker", "run", "--rm", "-e", "STRIPE_API_KEY",
		"stripe/stripe-cli:v1.57.0", "listen", "--print-secret")
	cmd.Env = append(cmd.Environ(), "STRIPE_API_KEY="+secret)
	out, err := cmd.Output()
	signing := strings.TrimSpace(string(out))
	if err != nil || !strings.HasPrefix(signing, "whsec_") {
		return "", errors.New("Stripe's command line tool gave no signing secret, try again")
	}
	return signing, nil
}

// payByCard does what Stripe's card form in the browser does once a card is filled in.
func payByCard(ctx context.Context, publishable, clientSecret, card string) error {
	intent, _, _ := strings.Cut(clientSecret, "_secret_")
	form := url.Values{
		"key": {publishable}, "client_secret": {clientSecret}, "payment_method": {card}, "return_url": {appURL},
	}
	request, _ := http.NewRequestWithContext(ctx, http.MethodPost,
		stripeAPI+"/payment_intents/"+intent+"/confirm", strings.NewReader(form.Encode()))
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	response, err := stripeClient.Do(request)
	if err != nil {
		return errors.New("couldn't reach Stripe")
	}
	defer response.Body.Close()
	var answer struct {
		Status string
		Error  struct{ Code string }
	}
	if err := json.NewDecoder(response.Body).Decode(&answer); err != nil {
		return err
	}
	if answer.Error.Code == "card_declined" {
		return errCardDeclined
	}
	if answer.Status != "succeeded" {
		return fmt.Errorf("Stripe answered %s %s", answer.Status, answer.Error.Code)
	}
	return nil
}

var errCardDeclined = errors.New("the card was declined")
