package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestDeviceAccess(t *testing.T) {
	l := &Library{file: filepath.Join(t.TempDir(), "progress.json"), items: map[string]Item{"1": {Audio: true}, "2": {}}}
	a, err := loadAccess(l.file)
	if err != nil {
		t.Fatal(err)
	}
	h := a.handler(l, "Test")
	var cookie *http.Cookie
	remote := "127.0.0.1:1234"
	call := func(method, path string, body any, want int) string {
		t.Helper()
		data, _ := json.Marshal(body)
		r := httptest.NewRequest(method, "http://127.0.0.1:8098"+path, bytes.NewReader(data))
		r = r.WithContext(context.WithValue(r.Context(), http.LocalAddrContextKey, &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 8098}))
		r.RemoteAddr = remote
		r.Header.Set("Content-Type", "application/json")
		if strings.HasPrefix(path, "/admin/") {
			r.Header.Set("X-Haus", "dashboard")
			r.Header.Set("Origin", "http://127.0.0.1:8098")
			if cookie != nil {
				r.AddCookie(cookie)
			}
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s got %d want %d", path, w.Code, want)
		}
		if cs := w.Result().Cookies(); len(cs) > 0 {
			cookie = cs[0]
		}
		return w.Body.String()
	}
	post := func(action string, body any, want int) string {
		t.Helper()
		return call("POST", "/admin/"+action, body, want)
	}
	phone, tv := strings.Repeat("a", 64), strings.Repeat("b", 64)
	connect := func(token, state string) {
		t.Helper()
		result := call("POST", "/connect", map[string]string{"token": token, "name": "Test phone"}, 200)
		if !strings.Contains(result, "\""+state+"\"") {
			t.Fatal(result)
		}
	}
	id := func(token string) any { return map[string]string{"id": hash(token)} }
	library := func(token string, want int) { t.Helper(); call("GET", "/device/"+token+"/library", nil, want) }
	password := map[string]string{"password": "this-is-a-test-only"}
	if html := call("GET", "/", nil, 200); !strings.Contains(html, `href="/dashboard.css"`) {
		t.Fatal("dashboard stylesheet link missing")
	}
	call("GET", "/dashboard.css", nil, 200)
	call("GET", "/dashboard.js", nil, 200)
	call("GET", "/join", nil, 404)
	call("POST", "/pair", nil, 404)
	call("GET", "/0123456789ab/library", nil, 404)
	connect(phone, "setup")
	post("allow-all-lan-devices", nil, 401)
	post("setup", map[string]string{"password": "short"}, 400)
	post("setup", password, 204)
	if cookie == nil || !cookie.HttpOnly || cookie.SameSite != http.SameSiteStrictMode {
		t.Fatal("cookie")
	}
	post("setup", password, 409)
	connect(phone, "pending")
	library(phone, 403)
	if status := post("status", nil, 200); strings.Contains(status, phone) || !strings.Contains(status, hash(phone)) || !strings.Contains(status, "\"allLANDevicesAllowed\":false") {
		t.Fatal("invalid dashboard state")
	}
	post("approve", id(phone), 200)
	connect(phone, "allowed")
	library(phone, 200)
	connect(tv, "pending")
	call("POST", "/connect", map[string]any{"token": tv, "name": "TV", "cancel": true}, 200)
	post("approve", id(tv), 409)
	connect(tv, "pending")
	post("deny", id(tv), 200)
	connect(tv, "denied")
	post("logout", nil, 204)
	post("allow-all-lan-devices", nil, 401)
	post("login", map[string]string{"password": "wrong-test-password"}, 401)
	post("login", password, 204)
	post("allow-all-lan-devices", nil, 200)
	guest := strings.Repeat("c", 64)
	connect(guest, "allowed")
	library(guest, 200)
	remote = "203.0.113.10:1234"
	library(guest, 403)
	call("POST", "/connect", nil, 403)
	remote = "127.0.0.1:1234"
	post("restrict", nil, 200)
	library(guest, 403)
	library(phone, 200)
	data, err := os.ReadFile(a.file)
	if err != nil || bytes.Contains(data, []byte(password["password"])) || bytes.Contains(data, []byte(phone)) {
		t.Fatal("credential storage")
	}
	restart := func() {
		t.Helper()
		a, err = loadAccess(l.file)
		if err != nil {
			t.Fatal(err)
		}
		h = a.handler(l, "Test")
		post("status", nil, 401)
		post("login", password, 204)
	}
	restart()
	library(phone, 200)
	post("revoke", id(phone), 200)
	library(phone, 403)
	post("allow-all-lan-devices", nil, 200)
	restart()
	connect(guest, "allowed")
	post("restrict", nil, 200)
	restart()
	library(phone, 403)
	connect(guest, "pending")
	a.expire(time.Now().Add(6 * time.Minute))
	post("approve", id(guest), 409)
}

func TestDashboardGuards(t *testing.T) {
	a, err := loadAccess(filepath.Join(t.TempDir(), "state"))
	if err != nil {
		t.Fatal(err)
	}
	h := a.handler(&Library{}, "test")
	for _, origin := range []string{"", "http://other.local"} {
		r := httptest.NewRequest("POST", "http://127.0.0.1/admin/setup", strings.NewReader("{}"))
		r.RemoteAddr = "127.0.0.1:5000"
		r = r.WithContext(context.WithValue(r.Context(), http.LocalAddrContextKey, &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)}))
		r.Header.Set("Content-Type", "application/json")
		if origin != "" {
			r.Header.Set("Origin", origin)
			r.Header.Set("X-Haus", "dashboard")
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != 403 {
			t.Fatal("origin guard")
		}
	}
	if _, code := a.login("test-password-123", true); code != 200 {
		t.Fatal(code)
	}
	for i := 0; i < 5; i++ {
		a.login("wrong-test-password", false)
	}
	if _, code := a.login("test-password-123", false); code != 429 {
		t.Fatal("throttle")
	}
	if err := os.WriteFile(a.file, []byte("{}"), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := loadAccess(strings.TrimSuffix(a.file, ".access.json")); err == nil {
		t.Fatal("invalid file must fail closed")
	}
	if s, err := advertise(&net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 8098}, "Test"); err == nil {
		s.Shutdown()
		t.Fatal("loopback advertised")
	}
}

func TestDashboardHostGuard(t *testing.T) {
	a, err := loadAccess(filepath.Join(t.TempDir(), "state"))
	if err != nil {
		t.Fatal(err)
	}
	h := a.handler(&Library{}, "test")
	for _, tt := range []struct {
		host string
		want int
	}{
		{"127.0.0.1:8098", http.StatusOK},
		{"localhost:8098", http.StatusOK},
		{"haus.local:8098", http.StatusForbidden},
		{"192.168.1.20:8098", http.StatusForbidden},
	} {
		t.Run(tt.host, func(t *testing.T) {
			r := httptest.NewRequest("GET", "http://"+tt.host+"/", nil)
			r.RemoteAddr = "127.0.0.1:5000"
			r = r.WithContext(context.WithValue(r.Context(), http.LocalAddrContextKey, &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 8098}))
			w := httptest.NewRecorder()
			h.ServeHTTP(w, r)
			if w.Code != tt.want {
				t.Fatalf("got %d, want %d", w.Code, tt.want)
			}
		})
	}
}
