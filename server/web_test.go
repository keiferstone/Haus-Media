package main

import (
	"context"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestBrowserPlayback(t *testing.T) {
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "Clip.mp4"), []byte("0123456789"), 0600); err != nil {
		t.Fatal(err)
	}
	l := &Library{file: filepath.Join(root, "progress.json")}
	if err := l.load(); err != nil {
		t.Fatal(err)
	}
	if err := l.scan([]string{root}); err != nil {
		t.Fatal(err)
	}
	a, err := loadAccess(l.file)
	if err != nil {
		t.Fatal(err)
	}
	if _, code := a.login("browser-test-only", true); code != 200 {
		t.Fatal(code)
	}
	h := a.handler(l, "Test")
	const base = "http://127.0.0.1:8098"
	var cookie *http.Cookie
	origin, header := base, "web"
	call := func(method, path, body string, want int) *httptest.ResponseRecorder {
		t.Helper()
		r := httptest.NewRequest(method, base+path, strings.NewReader(body))
		r = r.WithContext(context.WithValue(r.Context(), http.LocalAddrContextKey, &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 8098}))
		r.RemoteAddr = "127.0.0.1:12345"
		if strings.HasPrefix(path, "/library/") {
			if cookie != nil {
				r.AddCookie(cookie)
			}
			if method != "GET" {
				r.Header.Set("X-Haus", header)
				r.Header.Set("Origin", origin)
				r.Header.Set("Content-Type", "application/json")
			}
		}
		if strings.Contains(path, "/media/") {
			r.Header.Set("Range", "bytes=2-4")
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s %s: got %d want %d", method, path, w.Code, want)
		}
		return w
	}
	pages := []string{"/", "/library/", "/metadata/"}
	for _, page := range pages {
		html := call("GET", page, "", 200).Body.String()
		if strings.Count(html, `aria-current="page"`) != 1 || !strings.Contains(html, `href="`+page+`" aria-current="page"`) || !strings.Contains(html, `href="/navigation.css"`) {
			t.Fatalf("incorrect navigation for %s", page)
		}
		_, nav, found := strings.Cut(html, `<nav aria-label="Main">`)
		nav, _, closed := strings.Cut(nav, "</nav>")
		if !found || !closed || strings.Contains(nav, "target=") {
			t.Fatalf("missing or inconsistent main navigation for %s", page)
		}
		for _, target := range pages {
			_, nav, found = strings.Cut(nav, `href="`+target+`"`)
			if !found {
				t.Fatalf("missing or misplaced link to %s on %s", target, page)
			}
		}
	}
	if !strings.HasPrefix(call("GET", "/navigation.css", "", 200).Header().Get("Content-Type"), "text/css") {
		t.Fatal("wrong stylesheet type")
	}
	if call("GET", "/library", "", 307).Header().Get("Location") != "/library/" {
		t.Fatal("bad library redirect")
	}
	for _, path := range []string{"/web", "/web/", "/web/library.js", "/web/api/library"} {
		call("GET", path, "", 404)
	}
	call("POST", "/web/connect", "{}", 404)
	for path := range webTypes {
		call("GET", path, "", 200)
	}
	const library = "/library/api/library"
	const connect = "/library/connect"
	const name = `{"name":"Laptop"}`
	call("GET", library, "", 403)
	origin = "https://elsewhere.invalid"
	call("POST", connect, name, 403)
	origin, header = base, ""
	call("POST", connect, name, 403)
	header = "web"
	w := call("POST", connect, name, 200)
	cs := w.Result().Cookies()
	if len(cs) != 1 {
		t.Fatal("expected one browser credential")
	}
	cookie = cs[0]
	if !cookie.HttpOnly || cookie.Path != "/library/" || cookie.SameSite != http.SameSiteStrictMode || !validToken(cookie.Value) || strings.Contains(w.Body.String(), cookie.Value) {
		t.Fatal("invalid browser credential")
	}
	id := hash(cookie.Value)
	call("GET", library, "", 403)
	call("POST", connect, `{"name":"Laptop","cancel":true}`, 200)
	if a.change("approve", id) != 409 {
		t.Fatal("cancelled browser still pending")
	}
	call("POST", connect, name, 200)
	if a.change("approve", id) != 200 {
		t.Fatal("approval failed")
	}
	call("GET", "/library/api/settings", "", 404)
	var items []Item
	if err := json.Unmarshal(call("GET", library, "", 200).Body.Bytes(), &items); err != nil || len(items) != 1 {
		t.Fatal("missing clip", err)
	}
	clip := items[0].ID
	media := "/library/api/media/" + clip
	if call("GET", media, "", 206).Body.String() != "234" {
		t.Fatal("seek failed")
	}
	progress := "/library/api/progress/" + clip
	const mark = `{"Duration":100000,"Position":32000,"Version":0}`
	call("PUT", progress, mark, 200)
	phone := strings.Repeat("b", 64)
	a.requestAccess(httptest.NewRecorder(), "127.0.0.1", "Phone", phone, false)
	if a.change("approve", hash(phone)) != 200 {
		t.Fatal("phone approval failed")
	}
	var item Item
	if err := json.Unmarshal(call("GET", "/device/"+phone+"/library/"+clip, "", 200).Body.Bytes(), &item); err != nil || item.Position != 32000 || item.Version != 1 {
		t.Fatal("handoff failed", err)
	}
	call("PUT", progress, mark, 409)
	if a.change("revoke", id) != 200 {
		t.Fatal("revocation failed")
	}
	call("GET", media, "", 403)
	call("PUT", progress, mark, 403)
	if cs := call("POST", "/library/forget", "{}", 204).Result().Cookies(); len(cs) != 1 || cs[0].MaxAge >= 0 {
		t.Fatal("cookie not cleared")
	}
	cookie = nil
	if a.change("allow-all-lan-devices", "") != 200 {
		t.Fatal("guest access")
	}
	cookie = call("POST", connect, name, 200).Result().Cookies()[0]
	call("GET", library, "", 200)
	if a.change("restrict", "") != 200 {
		t.Fatal("restrict")
	}
	call("GET", library, "", 403)
}
