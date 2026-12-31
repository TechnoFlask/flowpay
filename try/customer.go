package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
)

func lower(s string) string { return strings.ToLower(s) }

// customer uses FlowPay as a person's browser does: Keycloak's own pages, the login cookie, and
// the same API calls as the web app, all through localhost:4200.
type customer struct {
	person
	browser *http.Client
	handle  string
}

// localJar keeps cookies marked Secure too. Browsers do that for localhost, Go's jar doesn't.
type localJar struct{ *cookiejar.Jar }

func (j localJar) SetCookies(u *url.URL, cookies []*http.Cookie) {
	for _, cookie := range cookies {
		cookie.Secure = false
	}
	j.Jar.SetCookies(u, cookies)
}

func newBrowser() *http.Client {
	jar, _ := cookiejar.New(nil)
	return &http.Client{Jar: localJar{jar}, Timeout: 30 * time.Second}
}

// signIn signs somebody up, or logs them in if they have an account already.
func signIn(ctx context.Context, p person) (*customer, error) {
	c := &customer{person: p}
	err := c.throughKeycloak(ctx, "?sign-up", url.Values{
		"firstName": {p.first}, "lastName": {p.last}, "email": {p.email()},
		"password": {everyonesPassword}, "password-confirm": {everyonesPassword},
	})
	if errors.Is(err, errFormAgain) {
		err = c.throughKeycloak(ctx, "", url.Values{"username": {p.email()}, "password": {everyonesPassword}})
	}
	if err != nil {
		return nil, fmt.Errorf("%s can't log in: %w", p.name(), err)
	}
	// Also brings the cookie that every later change has to repeat (XSRF-TOKEN).
	_, err = c.call(ctx, http.MethodGet, "/v1/me", "", nil, nil)
	return c, err
}

// errFormAgain: Keycloak showed the form again, so it didn't like what was filled in.
var errFormAgain = errors.New("Keycloak didn't accept the form")

var formAction = regexp.MustCompile(`<form[^>]* action="([^"]+)"`)

func (c *customer) throughKeycloak(ctx context.Context, query string, form url.Values) error {
	c.browser = newBrowser()
	request, _ := http.NewRequestWithContext(ctx, http.MethodGet, appURL+"/oauth2/authorization/keycloak"+query, nil)
	response, page, err := c.send(request)
	if err != nil {
		return err
	}
	action := formAction.FindStringSubmatch(page)
	if action == nil {
		return fmt.Errorf("no form on the login page (%s)", response.Status)
	}
	request, err = http.NewRequestWithContext(ctx, http.MethodPost, html.UnescapeString(action[1]), strings.NewReader(form.Encode()))
	if err != nil {
		return err
	}
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	response, _, err = c.send(request)
	switch {
	case err != nil:
		return err
	case !strings.HasPrefix(response.Request.URL.String(), appURL):
		return errFormAgain
	}
	return nil
}

// problem is what the API answers when it says no.
type problem struct {
	status int
	Code   string
	Detail string
}

func (p problem) Error() string { return fmt.Sprintf("%d %s %s", p.status, p.Code, p.Detail) }

// call sends a request to the API. An idempotency key makes it safe to send again, so without an
// answer it is.
func (c *customer) call(ctx context.Context, method, path, key string, body, answer any) (int, error) {
	content, _ := json.Marshal(body)
	for attempt := 1; ; attempt++ {
		request, _ := http.NewRequestWithContext(ctx, method, appURL+"/api"+path, nil)
		if body != nil {
			request, _ = http.NewRequestWithContext(ctx, method, appURL+"/api"+path, bytes.NewReader(content))
			request.Header.Set("Content-Type", "application/json")
			request.Header.Set("X-XSRF-TOKEN", c.cookie("XSRF-TOKEN"))
		}
		if key != "" {
			request.Header.Set("Idempotency-Key", key)
		}
		response, text, err := c.send(request)
		mayRepeat := method == http.MethodGet || method == http.MethodPut || key != ""
		if err != nil || response.StatusCode >= 500 {
			if mayRepeat && attempt < 5 && ctx.Err() == nil {
				pause(ctx, 2*time.Second)
				continue
			}
			if err == nil {
				err = problem{status: response.StatusCode}
			}
			return 0, err
		}
		if response.StatusCode >= 400 {
			refusal := problem{status: response.StatusCode}
			json.Unmarshal([]byte(text), &refusal)
			return response.StatusCode, refusal
		}
		if answer != nil {
			err = json.Unmarshal([]byte(text), answer)
		}
		return response.StatusCode, err
	}
}

// send waits as long as the gateway asks when it says 429, too many requests.
func (c *customer) send(request *http.Request) (*http.Response, string, error) {
	for {
		response, err := c.browser.Do(request)
		if err != nil {
			return nil, "", err
		}
		text, err := io.ReadAll(response.Body)
		response.Body.Close()
		if response.StatusCode != http.StatusTooManyRequests {
			return response, string(text), err
		}
		seconds, _ := strconv.Atoi(response.Header.Get("Retry-After"))
		pause(request.Context(), time.Duration(max(seconds, 1))*time.Second)
		if request.Context().Err() != nil {
			return nil, "", request.Context().Err()
		}
		// A login that was stopped halfway goes on from the address that said no.
		if response.Request.Method == http.MethodGet {
			request = response.Request.Clone(request.Context())
		} else if request.GetBody != nil {
			request.Body, _ = request.GetBody()
		}
	}
}

func (c *customer) cookie(name string) string {
	address, _ := url.Parse(appURL)
	for _, cookie := range c.browser.Jar.Cookies(address) {
		if cookie.Name == name {
			return cookie.Value
		}
	}
	return ""
}
