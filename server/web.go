package main

import (
	"crypto/rand"
	"embed"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"strconv"
	"strings"
)

//go:embed web/*
var webAssets embed.FS

var webTypes = map[string]string{
	"/library/":            "text/html; charset=utf-8",
	"/library/library.js":  "text/javascript; charset=utf-8",
	"/library/library.css": "text/css; charset=utf-8",
	"/library/night.svg":   "image/svg+xml",
	"/library/haus.svg":    "image/svg+xml",
}

// The browser uses a separate device cookie, never the dashboard session or a
// credential in a media URL. Check authorization on every request, including seeks.
func (a *access) web(w http.ResponseWriter, r *http.Request, remote string, port int, media http.Handler) {
	w.Header().Set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self'; media-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
	w.Header().Set("Cross-Origin-Resource-Policy", "same-origin")
	path := r.URL.Path
	cookie := &http.Cookie{Name: "haus_web_" + strconv.Itoa(port), Path: "/library/", HttpOnly: true, SameSite: http.SameSiteStrictMode, Secure: r.TLS != nil}
	if c, err := r.Cookie(cookie.Name); err == nil && validToken(c.Value) {
		cookie.Value = c.Value
	}
	if path == "/library" {
		http.Redirect(w, r, "/library/", http.StatusTemporaryRedirect)
		return
	}
	if contentType, ok := webTypes[path]; ok {
		if r.Method != "GET" && r.Method != "HEAD" {
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		file := "web/" + strings.TrimPrefix(path, "/library/")
		if path == "/library/" {
			file += "index.html"
		}
		content, err := webAssets.ReadFile(file)
		if err != nil {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", contentType)
		if path == "/library/" {
			content = withNavigation(content, path)
		}
		w.Write(content)
		return
	}
	scheme := "http://"
	if r.TLS != nil {
		scheme = "https://"
	}
	if origin := r.Header.Get("Origin"); origin != "" && origin != scheme+r.Host {
		w.WriteHeader(http.StatusForbidden)
		return
	}
	if r.Method != "GET" && r.Method != "HEAD" && (r.Header.Get("X-Haus") != "web" || r.Header.Get("Content-Type") != "application/json") {
		w.WriteHeader(http.StatusForbidden)
		return
	}
	if path == "/library/connect" || path == "/library/forget" {
		if r.Method != "POST" {
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		if path == "/library/forget" {
			if cookie.Value != "" {
				a.Lock()
				id := hash(cookie.Value)
				delete(a.pending, id)
				delete(a.guests, id)
				a.Unlock()
			}
			cookie.MaxAge = -1
			cookie.Value = ""
			http.SetCookie(w, cookie)
			w.WriteHeader(http.StatusNoContent)
			return
		}
		var body struct {
			Name   string
			Cancel bool
		}
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 1024)).Decode(&body) != nil || len(body.Name) > 96 || strings.TrimSpace(body.Name) == "" {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		if cookie.Value == "" {
			var secret [32]byte
			if _, err := rand.Read(secret[:]); err != nil {
				w.WriteHeader(500)
				return
			}
			cookie.Value = hex.EncodeToString(secret[:])
			cookie.MaxAge = 365 * 24 * 3600
			http.SetCookie(w, cookie)
		}
		a.requestAccess(w, remote, "Web · "+strings.TrimSpace(body.Name), cookie.Value, body.Cancel)
		return
	}
	// Keep metadata administration and other device routes out of the web API.
	route, ok := strings.CutPrefix(path, "/library/api/")
	kind, id, hasID := strings.Cut(route, "/")
	read := r.Method == "GET" || r.Method == "HEAD"
	allowed := read && route == "library"
	if hasID && validToken(id) {
		allowed = read && (kind == "library" || kind == "media" || kind == "art") || (kind == "progress" && r.Method == "PUT")
	}
	if !ok || !allowed {
		http.NotFound(w, r)
		return
	}
	if !a.authorized(cookie.Value, remote) {
		w.WriteHeader(http.StatusForbidden)
		return
	}
	http.StripPrefix("/library/api", media).ServeHTTP(w, r)
}
