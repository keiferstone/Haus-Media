package main

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"
)

type fakeTransport func(*http.Request) (*http.Response, error)

func (f fakeTransport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }
func fakeResponse(s string) *http.Response {
	return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(s))}
}
func fixture(t *testing.T) *metadata {
	t.Helper()
	dir := t.TempDir()
	dir, _ = filepath.EvalSymlinks(dir)
	l := &Library{file: filepath.Join(dir, "progress.json"), items: map[string]Item{}, marks: map[string]Bookmark{}}
	m := &metadata{l: l, dir: dir, pending: make(chan struct{}, 1), jobs: make(chan string, 32), opts: options{Embedded: true, Frames: true, LocalArt: true}, client: providerClient()}
	m.ctx, m.cancel = context.WithCancel(context.Background())
	l.meta = m
	return m
}
func call(t *testing.T, m *metadata, path, body string, code int) string {
	t.Helper()
	method := "GET"
	if body != "" {
		method = "PUT"
	}
	req := httptest.NewRequest(method, "/"+path, strings.NewReader(body))
	w := httptest.NewRecorder()
	m.l.routes().ServeHTTP(w, req)
	if w.Code != code {
		t.Fatalf("%s status %d, wanted %d", path, w.Code, code)
	}
	return w.Body.String()
}
func TestLocalMetadataAndPrivacy(t *testing.T) {
	t.Setenv("HAUS_TMDB_TOKEN", "mock")
	m := fixture(t)
	path := filepath.Join(m.dir, "Example (2024).mp4")
	if err := os.WriteFile(path, []byte("fixture"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(m.dir, "Example (2024).nfo"), []byte("<movie><title>Example</title><genre>History</genre><year>2024</year></movie>"), 0600); err != nil {
		t.Fatal(err)
	}
	m.l.items["id"] = Item{ID: "id", path: path, Title: "Example (2024)", FileTitle: "Example (2024)"}
	calls := 0
	m.client.Transport = fakeTransport(func(req *http.Request) (*http.Response, error) {
		calls++
		if req.URL.Host != "api.themoviedb.org" || req.URL.Query().Get("query") != "Example" || req.Header.Get("Authorization") != "Bearer mock" {
			t.Error("unexpected lookup")
		}
		return fakeResponse(`{"results":[{"title":"Example","overview":"Sample","poster_path":"/a.jpg"}]}`), nil
	})
	call(t, m, "lookup/id", "{}", 403)
	m.process("id", false)
	if i := m.l.items["id"]; i.Title != "Example" || i.Genre != "History" || i.Year != "2024" || i.Source != "" || calls != 0 {
		t.Fatal(i, calls)
	}
	call(t, m, "settings", `{"Online":true,"Embedded":true}`, 200)
	m.process("id", false)
	if calls != 0 {
		t.Fatal("Manual mode did an automatic lookup")
	}
	call(t, m, "lookup/id", "{}", 200)
	m.process(<-m.jobs, true)
	if calls != 1 || m.l.items["id"].Overview != "Sample" || m.l.items["id"].Art != "" {
		t.Fatal("Separate artwork consent failed")
	}
	m.process("id", false)
	if calls != 1 {
		t.Fatal("cache miss")
	}
	ctx := m.ctx
	call(t, m, "settings", `{"Revision":1,"Online":false,"Downloads":true,"Automatic":true}`, 200)
	if ctx.Err() == nil || m.opts.Online || m.opts.Automatic || m.opts.Downloads || m.l.items["id"].Overview != "" {
		t.Fatal("opt-out failed")
	}
	call(t, m, "settings", `{"Revision":1,"Online":true}`, 409)
	call(t, m, "lookup/id", "{}", 403)
	if files, _ := filepath.Glob(filepath.Join(m.dir, "web-*")); len(files) > 0 {
		t.Fatal("web cache retained")
	}
	data, _ := os.ReadFile(filepath.Join(m.dir, "settings.json"))
	var saved options
	if json.Unmarshal(data, &saved) != nil || saved.Online {
		t.Fatal("opt-out did not persist")
	}
}

func TestVideoThumbnailSeek(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("fake ffmpeg uses a shell script")
	}
	dir := t.TempDir()
	ffmpeg := filepath.Join(dir, "ffmpeg")
	script := `#!/bin/sh
while [ "$#" -gt 0 ]; do
	if [ "$1" = "-ss" ]; then
		echo "$2" >> "$HAUS_TEST_SEEKS"
		if [ "$2" = "90" ] && [ "$HAUS_TEST_FAIL_90" = "1" ]; then
			exit 1
		fi
		break
	fi
	shift
done
printf '\377\330x'
`
	if err := os.WriteFile(ffmpeg, []byte(script), 0700); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PATH", dir+string(os.PathListSeparator)+os.Getenv("PATH"))
	for _, tt := range []struct {
		name, fail, want string
	}{
		{"at one minute thirty", "0", "90\n"},
		{"fallback to start", "1", "90\n0\n"},
	} {
		t.Run(tt.name, func(t *testing.T) {
			m := fixture(t)
			m.opts = options{Frames: true}
			seeks := filepath.Join(t.TempDir(), "seeks")
			t.Setenv("HAUS_TEST_SEEKS", seeks)
			t.Setenv("HAUS_TEST_FAIL_90", tt.fail)
			path := filepath.Join(m.dir, "video.mp4")
			if err := os.WriteFile(path, []byte("video"), 0600); err != nil {
				t.Fatal(err)
			}
			m.l.items["id"] = Item{ID: "id", path: path}
			m.process("id", false)
			got, err := os.ReadFile(seeks)
			if err != nil || string(got) != tt.want || m.l.items["id"].Art == "" {
				t.Fatalf("seeks %q, artwork %q, error %v", got, m.l.items["id"].Art, err)
			}
		})
	}
}

func TestProviderScope(t *testing.T) {
	m := fixture(t)
	m.opts.Online = true
	m.opts.Automatic = true
	m.client.Transport = fakeTransport(func(req *http.Request) (*http.Response, error) {
		if req.Header.Get("Authorization") != "" {
			t.Error("Token disclosure")
		}
		switch req.URL.Host {
		case "musicbrainz.org":
			return fakeResponse(`{"releases":[{"title":"Test Album","artist-credit":[{"name":"Artist"}],"date":"2018-01-01"}]}`), nil
		case "openlibrary.org":
			return fakeResponse(`{"docs":[{"title":"Book","author_name":["Writer"],"first_publish_year":2004}]}`), nil
		default:
			t.Fatal("unexpected network request")
			return nil, nil
		}
	})
	var music, book record
	m.lookup(m.ctx, m.opts, Item{Audio: true, FileTitle: "01 Title", Folder: "Music/Artist/Test Album"}, &music, "")
	if music.Artist != "Artist" || music.Album != "Test Album" || music.Year != "2018" {
		t.Fatal(music)
	}
	m.last = time.Time{}
	m.lookup(m.ctx, m.opts, Item{Audio: true, Format: "m4b", FileTitle: "Book"}, &book, "")
	if book.Artist != "Writer" || book.Year != "2004" {
		t.Fatal(book)
	}
}
func TestOptOutCancelsNetwork(t *testing.T) {
	m := fixture(t)
	m.opts.Online = true
	started := make(chan struct{})
	done := make(chan struct{})
	m.client.Transport = fakeTransport(func(req *http.Request) (*http.Response, error) {
		close(started)
		<-req.Context().Done()
		return nil, req.Context().Err()
	})
	ctx := m.ctx
	go func() { m.fetch(ctx, "https://musicbrainz.org/", 1024); close(done) }()
	<-started
	call(t, m, "settings", `{"Online":false}`, 200)
	select {
	case <-done:
	case <-time.After(time.Second):
		t.Fatal("still fetching")
	}
}
