package main

import (
	"bytes"
	"context"
	"encoding/json"
	"image/jpeg"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func fixture(t *testing.T) *metadata {
	t.Helper()
	dir := t.TempDir()
	dir, _ = filepath.EvalSymlinks(dir)
	l := &Library{file: filepath.Join(dir, "progress.json"), items: map[string]Item{}, marks: map[string]Bookmark{}}
	m := &metadata{extract: extractImage, l: l, dir: dir, pending: make(chan struct{}, 1), opts: metadataOptions{Embedded: true, Frames: true, LocalArt: true}}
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
	m.l.apiRoutes().ServeHTTP(w, req)
	if w.Code != code {
		t.Fatalf("%s status %d, wanted %d", path, w.Code, code)
	}
	return w.Body.String()
}
func TestLocalMetadataAndPrivacy(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	m := fixture(t)
	path := filepath.Join(m.dir, "Example (2024).mp4")
	if err := os.WriteFile(path, []byte("fixture"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(m.dir, "Example (2024).nfo"), []byte("<movie><title>Example</title><genre>History</genre><year>2024</year></movie>"), 0600); err != nil {
		t.Fatal(err)
	}
	m.l.items["id"] = Item{ID: "id", path: path, Title: "Example (2024)", FileTitle: "Example (2024)"}
	// Legacy options and cached results must not enable a network lookup.
	legacy := `{"Online":true,"Downloads":true,"Automatic":true,"Embedded":true,"Frames":true,"LocalArt":true}`
	call(t, m, "settings", legacy, 200)
	call(t, m, "lookup/id", "{}", 404)
	cached := filepath.Join(m.dir, "item-id.json")
	if err := os.WriteFile(cached, []byte(`{"Name":"Stale","Source":"Provider","Art":"stale","Stamp":"old"}`), 0600); err != nil {
		t.Fatal(err)
	}
	m.process("id")
	if i := m.l.items["id"]; i.Title != "Example" || i.Genre != "History" || i.Year != "2024" || i.Art != "" {
		t.Fatal(i)
	}
	call(t, m, "art/id", "", 404)
	ctx := m.ctx
	call(t, m, "settings", `{"Embedded":true,"Refresh":true}`, 200)
	if ctx.Err() == nil || m.l.items["id"].Title != "Example (2024)" {
		t.Fatal("refresh did not reset index")
	}
	call(t, m, "settings", legacy, 409)
	data, err := os.ReadFile(filepath.Join(m.dir, "settings.json"))
	if err != nil {
		t.Fatal(err)
	}
	for _, raw := range []string{string(data), call(t, m, "settings", "", 200)} {
		var fields map[string]any
		if err := json.Unmarshal([]byte(raw), &fields); err != nil {
			t.Fatal(err)
		}
		for _, key := range []string{"Online", "Automatic", "Downloads", "TMDB"} {
			if _, ok := fields[key]; ok {
				t.Fatalf("unexpected setting %s", key)
			}
		}
		if fields["Embedded"] != true || fields["Revision"] != float64(1) {
			t.Fatal(raw)
		}
	}
	m.process("id")
	if m.l.items["id"].Title != "Example" {
		t.Fatal("refresh lost local sidecar")
	}
}

func TestLocalAlbum(t *testing.T) {
	t.Setenv("PATH", t.TempDir())
	m := fixture(t)
	path := filepath.Join(m.dir, "Track.flac")
	for name, content := range map[string]string{
		"Track.flac": "fixture",
		"Track.nfo":  "<song><title>Intro</title></song>",
		"album.nfo":  "<album><title>Routes</title><artist>Juniper</artist><year>2017</year></album>",
	} {
		if err := os.WriteFile(filepath.Join(m.dir, name), []byte(content), 0600); err != nil {
			t.Fatal(err)
		}
	}
	m.l.items["track"] = Item{ID: "track", path: path, FileTitle: "Track", Audio: true}
	m.process("track")
	if i := m.l.items["track"]; i.Title != "Intro" || i.Album != "Routes" || i.Artist != "Juniper" || i.Year != "2017" {
		t.Fatal(i)
	}
	call(t, m, "settings", "{}", 200)
	m.process("track")
	if i := m.l.items["track"]; i.Title != "Track" || i.Artist != "" || i.Album != "" {
		t.Fatal(i)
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
		if [ "$2" = "60" ] && [ "$HAUS_TEST_FAIL_60" = "1" ]; then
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
		{"at one minute", "0", "60\n"},
		{"fallback to start", "1", "60\n0\n"},
	} {
		t.Run(tt.name, func(t *testing.T) {
			m := fixture(t)
			m.opts = metadataOptions{Frames: true}
			seeks := filepath.Join(t.TempDir(), "seeks")
			t.Setenv("HAUS_TEST_SEEKS", seeks)
			t.Setenv("HAUS_TEST_FAIL_60", tt.fail)
			path := filepath.Join(m.dir, "video.mp4")
			if err := os.WriteFile(path, []byte("video"), 0600); err != nil {
				t.Fatal(err)
			}
			m.l.items["id"] = Item{ID: "id", path: path}
			m.process("id")
			got, err := os.ReadFile(seeks)
			if err != nil || string(got) != tt.want || m.l.items["id"].Art == "" {
				t.Fatalf("seeks %q, artwork %q, error %v", got, m.l.items["id"].Art, err)
			}
		})
	}
}

func TestPlaybackThumbnails(t *testing.T) {
	m := fixture(t)
	m.opts = metadataOptions{Frames: true}
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "clip.mp4")
	if err := os.WriteFile(path, []byte("clip"), 0600); err != nil {
		t.Fatal(err)
	}
	m.l.items["clip"] = Item{ID: "clip", path: path, FileTitle: "clip"}
	var seeks []string
	m.extract = func(_ context.Context, _ string, seek string) []byte {
		seeks = append(seeks, seek)
		if seek == "7" {
			return nil
		}
		return []byte("frame " + seek)
	}
	m.process("clip")
	check := func(want string, position int64) {
		t.Helper()
		var item Item
		if err := json.Unmarshal([]byte(call(t, m, "library/clip", "", 200)), &item); err != nil || item.FramePosition != position {
			t.Fatalf("item %+v, err %v", item, err)
		}
		var items []Item
		if err := json.Unmarshal([]byte(call(t, m, "library", "", 200)), &items); err != nil || len(items) != 1 || items[0].FramePosition != position {
			t.Fatal(items, err)
		}
		if got := call(t, m, "art/clip", "", 200); got != want {
			t.Fatalf("art %q, want %q", got, want)
		}
	}
	check("frame 60", 0)
	call(t, m, "progress/clip", `{"Position":91345,"Duration":120000}`, 200)
	if len(seeks) != 1 {
		t.Fatal("progress saves should not run FFmpeg")
	}
	check("frame 91.345", 91345)
	m.process("clip")
	check("frame 91.345", 91345)
	if len(seeks) != 2 {
		t.Fatal("missed cached frame", seeks)
	}
	call(t, m, "progress/clip", `{"Position":7000,"Duration":120000,"Version":1}`, 200)
	check("frame 60", 7000)
	call(t, m, "progress/clip", `{"Position":5010,"Duration":120000,"Version":2}`, 200)
	check("frame 5.010", 5010)
	call(t, m, "progress/clip", `{"Position":0,"Duration":120000,"Version":3,"LastFrame":1234}`, 200)
	if err := m.l.load(); err != nil || m.l.marks["clip"].Position != 0 {
		t.Fatal("completion", err)
	}
	check("frame 5.010", 5010)
	if len(seeks) != 4 {
		t.Fatal(seeks)
	}
	// A custom poster replaces the preview even with a saved position.
	if err := os.WriteFile(filepath.Join(dir, "clip.jpg"), []byte("poster"), 0600); err != nil {
		t.Fatal(err)
	}
	call(t, m, "settings", `{"Frames":true,"LocalArt":true,"Refresh":true}`, 200)
	m.process("clip")
	check("frame ", 0)
	// A short video falls back to the first frame, then uses its own bookmark.
	m.extract = func(_ context.Context, _ string, seek string) []byte {
		if seek == "60" {
			return nil
		}
		return []byte("short " + seek)
	}
	call(t, m, "settings", `{"Frames":true,"Revision":1}`, 200)
	m.process("clip")
	check("short 5.010", 5010)
	if m.l.items["clip"].Art != hash("short 0") {
		t.Fatal("missing fallback")
	}
	call(t, m, "settings", `{"Revision":2}`, 200)
	m.process("clip")
	call(t, m, "art/clip", "", 404)
}

// Encode two distinct scenes so an incorrect seek is visible in the decoded thumbnail.
func TestVideoPreviewWithFFmpeg(t *testing.T) {
	if _, err := exec.LookPath("ffmpeg"); err != nil {
		t.Skip("ffmpeg unavailable")
	}
	m := fixture(t)
	m.opts = metadataOptions{Frames: true}
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "clip.mp4")
	filter := "color=c=red:s=64x48:r=2:d=65,drawbox=color=blue:t=fill:enable='gte(t,55)'"
	if output, err := exec.Command("ffmpeg", "-v", "error", "-f", "lavfi", "-i", filter, "-c:v", "mpeg4", path).CombinedOutput(); err != nil {
		t.Fatalf("encode: %v %s", err, output)
	}
	m.l.items["clip"] = Item{ID: "clip", path: path}
	m.process("clip")
	check := func(red bool) {
		t.Helper()
		data := call(t, m, "art/clip", "", 200)
		img, err := jpeg.Decode(bytes.NewReader([]byte(data)))
		if err != nil {
			t.Fatal(err)
		}
		r, _, b, _ := img.At(10, 10).RGBA()
		if (red && r <= b) || (!red && b <= r) {
			t.Fatalf("expected red=%v, got r=%d b=%d", red, r, b)
		}
	}
	check(false)
	call(t, m, "progress/clip", `{"Position":12400,"Duration":65000}`, 200)
	check(true)
	call(t, m, "progress/clip", `{"Position":56200,"Duration":65000,"Version":1}`, 200)
	check(false)
}
