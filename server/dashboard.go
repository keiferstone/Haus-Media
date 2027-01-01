package main

import (
	"bytes"
	_ "embed"
	"encoding/json"
	"net"
	"net/http"
	"strings"
	"time"
)

//go:embed navigation/navigation.html
var navigationHTML []byte

//go:embed navigation/navigation.css
var navigationCSS []byte

// Insert the shared header before sending the page, including on sign-in screens.
// Only the three fixed page paths are passed here.
func withNavigation(page []byte, path string) []byte {
	link := []byte(`href="` + path + `"`)
	active := []byte(`href="` + path + `" aria-current="page"`)
	nav := bytes.Replace(navigationHTML, link, active, 1)
	return bytes.Replace(page, []byte("<!-- navigation -->"), nav, 1)
}

//go:embed dashboard/index.html
var dashboardHTML []byte

//go:embed dashboard/dashboard.js
var dashboardJS []byte

//go:embed dashboard/dashboard.css
var dashboardCSS []byte

func (a *access) dashboard(w http.ResponseWriter, r *http.Request, l *Library, name, remote string, api http.Handler) {
	local, ok := r.Context().Value(http.LocalAddrContextKey).(*net.TCPAddr)
	if !ok {
		w.WriteHeader(500)
		return
	}
	host := strings.ToLower(r.Host)
	if h, _, err := net.SplitHostPort(host); err == nil {
		host = h
	}
	if host != "localhost" && !net.ParseIP(host).Equal(local.IP) {
		w.WriteHeader(403)
		return
	}
	if r.URL.Path == "/library" || strings.HasPrefix(r.URL.Path, "/library/") {
		a.web(w, r, remote, local.Port, api)
		return
	}
	if r.URL.Path == "/metadata" || strings.HasPrefix(r.URL.Path, "/metadata/") {
		managerPage(w, r)
		return
	}
	switch r.URL.Path {
	case "/", "/dashboard.js", "/dashboard.css", "/navigation.css":
		if r.Method != "GET" {
			w.WriteHeader(405)
			return
		}
		switch r.URL.Path {
		case "/navigation.css":
			w.Header().Set("Content-Type", "text/css; charset=utf-8")
			w.Write(navigationCSS)
		case "/dashboard.css":
			w.Header().Set("Content-Type", "text/css; charset=utf-8")
			w.Write(dashboardCSS)
		case "/":
			w.Header().Set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			w.Write(withNavigation(dashboardHTML, "/"))
		default:
			w.Header().Set("Content-Type", "text/javascript")
			w.Write(dashboardJS)
		}
		return
	}
	action, ok := strings.CutPrefix(r.URL.Path, "/admin/")
	if !ok {
		w.WriteHeader(404)
		return
	}
	if r.Method != "POST" {
		w.WriteHeader(405)
		return
	}
	// Only the same-origin dashboard can send this custom header from a browser.
	if r.Header.Get("X-Haus") != "dashboard" || r.Header.Get("Content-Type") != "application/json" {
		w.WriteHeader(403)
		return
	}
	if origin := r.Header.Get("Origin"); origin != "" && origin != "http://"+r.Host && origin != "https://"+r.Host {
		w.WriteHeader(403)
		return
	}
	if operation, ok := strings.CutPrefix(action, "metadata/"); ok {
		c, err := r.Cookie("haus_session")
		a.Lock()
		signedIn := err == nil && time.Now().Before(a.sessions[hash(c.Value)])
		a.Unlock()
		if !signedIn {
			w.WriteHeader(401)
			return
		}
		l.manage(w, r, operation)
		return
	}
	var body struct{ Password, ID string }
	if json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048)).Decode(&body) != nil {
		w.WriteHeader(400)
		return
	}
	a.Lock()
	defer a.Unlock()
	a.expire(time.Now())
	cookie := &http.Cookie{Name: "haus_session", Path: "/admin/", HttpOnly: true, SameSite: http.SameSiteStrictMode, Secure: r.TLS != nil}
	switch action {
	case "setup", "login":
		token, status := a.login(body.Password, action == "setup")
		if status != 200 {
			w.WriteHeader(status)
			return
		}
		cookie.Value = token
		cookie.MaxAge = 30 * 24 * 3600
		http.SetCookie(w, cookie)
		w.WriteHeader(204)
		return
	case "status":
		if a.policy.Verifier == nil {
			json.NewEncoder(w).Encode(map[string]bool{"setup": true})
			return
		}
	}
	c, err := r.Cookie(cookie.Name)
	if err != nil || !time.Now().Before(a.sessions[hash(c.Value)]) {
		w.WriteHeader(401)
		return
	}
	if action == "logout" {
		delete(a.sessions, hash(c.Value))
		cookie.MaxAge = -1
		http.SetCookie(w, cookie)
		w.WriteHeader(204)
		return
	}
	if action != "status" {
		if code := a.change(action, body.ID); code != 200 {
			w.WriteHeader(code)
			return
		}
	}
	l.RLock()
	count, audio := len(l.items), 0
	for _, i := range l.items {
		if i.Audio {
			audio++
		}
	}
	l.RUnlock()
	json.NewEncoder(w).Encode(map[string]any{
		"server": name, "address": local.String(), "video": count - audio, "audio": audio,
		"allLANDevicesAllowed": a.policy.AllLANDevicesAllowed, "pending": a.pending, "devices": a.policy.Devices, "guests": a.guests,
	})
}
