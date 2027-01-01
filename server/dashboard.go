package main

import (
	_ "embed"
	"encoding/json"
	"net"
	"net/http"
	"strings"
	"time"
)

//go:embed dashboard.html
var dashboardHTML []byte

//go:embed dashboard.js
var dashboardJS []byte

func (a *access) dashboard(w http.ResponseWriter, r *http.Request, l *Library, name, remote string, media http.Handler) {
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
		a.web(w, r, remote, local.Port, media)
		return
	}
	switch r.URL.Path {
	case "/", "/dashboard.js":
		if r.Method != "GET" {
			w.WriteHeader(405)
			return
		}
		if r.URL.Path == "/" {
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			w.Write(dashboardHTML)
		} else {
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
