package main

import (
	"encoding/json"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestHandoff(t *testing.T) {
	root := t.TempDir()
	root, _ = filepath.EvalSymlinks(root)
	dir := filepath.Join(root, "TV Shows", "Series", "Season 1")
	if err := os.MkdirAll(dir, 0700); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"Episode_01.MP4", "notes.txt", ".hidden.mp3"} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte("0123456789"), 0600); err != nil {
			t.Fatal(err)
		}
	}
	open := func() *Library {
		l := &Library{file: filepath.Join(root, "progress.json")}
		if err := l.load(); err != nil {
			t.Fatal(err)
		}
		if err := l.scan([]string{root}); err != nil {
			t.Fatal(err)
		}
		return l
	}
	l := open()
	serve := func(method, path, body string, code int) string {
		r := httptest.NewRequest(method, path, strings.NewReader(body))
		if code == 206 {
			r.Header.Set("Range", "bytes=3-6")
		}
		w := httptest.NewRecorder()
		l.apiRoutes().ServeHTTP(w, r)
		if w.Code != code {
			t.Fatalf("%s got %d: %s", path, w.Code, w.Body.String())
		}
		return w.Body.String()
	}
	list := func() Item {
		var items []Item
		data := serve("GET", "/library", "", 200)
		if err := json.Unmarshal([]byte(data), &items); err != nil || len(items) != 1 || strings.Contains(data, root) {
			t.Fatal(data)
		}
		return items[0]
	}
	serve("GET", "/wrong/library", "", 404)
	i := list()
	if i.Category != "TV Shows" || i.Title != "Episode 01" || i.Folder != "TV Shows/Series/Season 1" || i.Size != 10 {
		t.Fatal(i)
	}
	if serve("GET", "/media/"+i.ID, "", 206) != "3456" {
		t.Fatal("seek")
	}
	media := httptest.NewRecorder()
	l.apiRoutes().ServeHTTP(media, httptest.NewRequest("GET", "/media/"+i.ID, nil))
	resume := httptest.NewRequest("GET", "/media/"+i.ID, nil)
	resume.Header.Set("Range", "bytes=3-")
	resume.Header.Set("If-Match", media.Header().Get("ETag"))
	rest := httptest.NewRecorder()
	l.apiRoutes().ServeHTTP(rest, resume)
	if media.Header().Get("ETag") == "" || rest.Code != 206 || rest.Body.String() != "3456789" {
		t.Fatal("interrupted download cannot resume", rest.Code)
	}
	path := "/progress/" + i.ID
	serve("PUT", path, `{"Duration":100000,"Position":-1}`, 400)
	serve("PUT", path, `{"Duration":100000,"Position":32000,"Version":0}`, 200)
	l = open()
	var resumed Item
	if err := json.Unmarshal([]byte(serve("GET", "/library/"+i.ID, "", 200)), &resumed); err != nil || resumed.Position != 32000 || resumed.Version != 1 {
		t.Fatal(resumed, err)
	}
	if b := list(); b.Position != 32000 || b.Version != 1 {
		t.Fatal(b)
	}
	serve("PUT", path, `{"Duration":100000,"Position":60000,"Version":1}`, 200)
	serve("PUT", path, `{"Duration":100000,"Position":32000,"Version":1}`, 409)
	if list().Position != 60000 {
		t.Fatal("stale update")
	}
	serve("PUT", path, `{"Duration":100000,"Position":0,"Version":2}`, 200)
	if list().Position != 0 {
		t.Fatal("completion")
	}
	if err := os.Remove(filepath.Join(dir, "Episode_01.MP4")); err != nil {
		t.Fatal(err)
	}
	l = open()
	serve("GET", "/media/"+i.ID, "", 404)
}
