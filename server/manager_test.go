package main

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestManagerActions(t *testing.T) {
	m := fixture(t)
	t.Setenv("PATH", t.TempDir())
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	write := func(name, data string) {
		t.Helper()
		if err := os.WriteFile(filepath.Join(root, name), []byte(data), 0600); err != nil {
			t.Fatal(err)
		}
	}
	write("Atlas.2022.1080p.mp4", "unchanged")
	write("Ridge.S02E04.Summit.mkv", "media")
	write("Broken.mkv", "media")
	write("Broken.nfo", "<movie>")
	write("Clash.mkv", "media")
	write("Clash.mp4", "media")
	m.opts = metadataOptions{Embedded: true}
	l := m.l
	if err := l.scan([]string{root}); err != nil {
		t.Fatal(err)
	}
	for id := range l.items {
		m.process(id)
	}
	if got := l.reviews(managerRequest{}); got.Total != 5 || got.Blocked != 3 || got.Fixable != 2 {
		t.Fatalf("%+v", got)
	}
	find := func(name string) *review {
		t.Helper()
		result := l.reviews(managerRequest{Search: name})
		if result.Matches != 1 {
			t.Fatalf("search %s: %d", name, result.Matches)
		}
		return result.Rows[0]
	}
	film, ep := find("atlas"), find("ridge")
	if film.Suggested["year"].Value != "2022" || film.Suggested["title"].Value != "Atlas" || ep.Kind != "episodedetails" || ep.Suggested["season"].Value != "2" || ep.Suggested["episode"].Value != "4" {
		t.Fatal(film, ep)
	}
	edits := managerRequest{Edits: []managerPatch{{film.ID, film.Revision, fields{"title": "Atlas", "year": "2022"}}, {ep.ID, ep.Revision, fields{"title": "Summit", "season": "2", "episode": "4"}}}}
	a, err := loadAccess(l.file)
	if err != nil {
		t.Fatal(err)
	}
	h := a.handler(l, "Demo")
	const base = "http://127.0.0.1:8098"
	var cookie *http.Cookie
	origin := base
	post := func(action string, body any, want int) *httptest.ResponseRecorder {
		t.Helper()
		raw, _ := json.Marshal(body)
		r := httptest.NewRequest("POST", base+"/admin/"+action, bytes.NewReader(raw))
		r.RemoteAddr = "127.0.0.1:4500"
		r = r.WithContext(context.WithValue(r.Context(), http.LocalAddrContextKey, &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 8098}))
		r.Header.Set("Origin", origin)
		r.Header.Set("X-Haus", "dashboard")
		r.Header.Set("Content-Type", "application/json")
		if cookie != nil {
			r.AddCookie(cookie)
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("%s: got %d want %d: %s", action, w.Code, want, w.Body.String())
		}
		return w
	}
	post("metadata/list", nil, 401)
	post("metadata/select", nil, 401)
	cookie = post("setup", map[string]string{"password": "sample-password-test"}, 204).Result().Cookies()[0]
	post("allow-all-lan-devices", nil, 200)
	session := cookie
	cookie = nil
	post("metadata/save", edits, 401)
	cookie = session
	origin = "https://example.invalid"
	post("metadata/save", edits, 403)
	origin = base
	post("metadata/list", map[string]string{"path": "../other"}, 400)
	post("metadata/save", edits, 403)
	post("metadata/preview", edits, 200)
	z := post("metadata/export", edits, 200).Body.Bytes()
	archive, err := zip.NewReader(bytes.NewReader(z), int64(len(z)))
	if err != nil || len(archive.File) != 2 {
		t.Fatal("zip", err)
	}
	if _, err := os.Stat(filepath.Join(root, film.Target)); !os.IsNotExist(err) {
		t.Fatal("preview wrote file")
	}
	l.writeNFO = true
	write(ep.Target, "<episodedetails><title>External</title></episodedetails>")
	var output []managerChangeResult
	if err := json.Unmarshal(post("metadata/save", edits, 200).Body.Bytes(), &output); err != nil || len(output) != 2 || output[0].Error != "" || output[1].Error == "" {
		t.Fatal(err, output)
	}
	if l.items[film.ID].Title != "Atlas" || l.items[film.ID].Year != "2022" || !find("Atlas").Exists {
		t.Fatal("index not updated")
	}
	if raw, _ := os.ReadFile(filepath.Join(root, ep.Target)); !bytes.Contains(raw, []byte("External")) {
		t.Fatal("external edit overwritten")
	}
	if raw, _ := os.ReadFile(filepath.Join(root, film.File)); string(raw) != "unchanged" {
		t.Fatal("media modified")
	}
	m.process(ep.ID)
	if l.items[ep.ID].Title != "External" {
		t.Fatal("did not see external edit")
	}
	current := find("Atlas")
	edits.Edits = []managerPatch{{film.ID, current.Revision, fields{"title": "New Atlas"}}}
	post("metadata/save", edits, 200)
	m.process(film.ID)
	if l.items[film.ID].Title != "New Atlas" || l.items[film.ID].Year != "2022" {
		t.Fatal("in-place update failed")
	}

	t.Run("filtered cross-page selection and export", func(t *testing.T) {
		const count = 2*managerPageSize + 1
		for n := 0; n < count; n++ {
			write(fmt.Sprintf("Batch-%03d.mp4", n), "media")
		}
		write("Batch-invalid.mp4", "media")
		write("Batch-invalid.nfo", "bad XML")
		write("Batch-audio.mp3", "audio")
		if err := l.scan([]string{root}); err != nil {
			t.Fatal(err)
		}
		for id := range l.items {
			m.process(id)
		}
		q := managerRequest{Search: "Batch", Kind: "movie", Page: 1}
		page := l.reviews(q)
		if page.Matches != count+1 || page.Eligible != count || len(page.Rows) != managerPageSize {
			t.Fatal("incorrect page counts", page.Matches, page.Eligible, len(page.Rows))
		}
		var files []managerSelection
		if err := json.Unmarshal(post("metadata/select", q, 200).Body.Bytes(), &files); err != nil || len(files) != count {
			t.Fatal("select", err, len(files))
		}
		var batch managerRequest
		for n, f := range files {
			if f.File != fmt.Sprintf("Batch-%03d.mp4", n) || f.Exists || f.Suggested["title"].Value == "" {
				t.Fatal(f)
			}
			batch.Edits = append(batch.Edits, managerPatch{f.ID, f.Revision, fields{"title": f.Suggested["title"].Value}})
		}
		post("metadata/save", batch, 400)
		post("metadata/preview", batch, 400)
		data := post("metadata/export", batch, 200).Body.Bytes()
		archive, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
		if err != nil || len(archive.File) != count {
			t.Fatal("incomplete ZIP", err)
		}
		for n, entry := range archive.File {
			if !strings.HasSuffix(entry.Name, "/"+files[n].Target) {
				t.Fatal(entry.Name)
			}
		}
		write(files[count-1].Target, "<movie><title>External</title></movie>")
		if w := post("metadata/export", batch, 409); w.Header().Get("Content-Type") == "application/zip" {
			t.Fatal("partial ZIP served")
		}
		q.Filter = "existing"
		if err := json.Unmarshal(post("metadata/select", q, 200).Body.Bytes(), &files); err != nil || len(files) != 0 {
			t.Fatal("blocked file selected", err, len(files))
		}
	})
	post("logout", nil, 204)
	post("metadata/export", edits, 401)
}

func TestManagerChecksSameSizeChanges(t *testing.T) {
	m := fixture(t)
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(root, "Film.nfo")
	for name, content := range map[string]string{"Film.mp4": "fixture", "Film.nfo": "<movie><title>Old</title></movie>"} {
		if err = os.WriteFile(filepath.Join(root, name), []byte(content), 0600); err != nil {
			t.Fatal(err)
		}
	}
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	m.opts = metadataOptions{Embedded: true}
	t.Setenv("PATH", t.TempDir())
	if err = m.l.scan([]string{root}); err != nil {
		t.Fatal(err)
	}
	for id := range m.l.items {
		m.process(id)
	}
	v := m.l.reviews(managerRequest{}).Rows[0]
	if err = os.WriteFile(path, []byte("<movie><title>New</title></movie>"), 0600); err != nil {
		t.Fatal(err)
	}
	if err = os.Chtimes(path, info.ModTime(), info.ModTime()); err != nil {
		t.Fatal(err)
	}
	if _, err = m.l.prepare(managerPatch{v.ID, v.Revision, fields{"title": "Overwrite"}}, true); err != errChanged {
		t.Fatalf("expected stale edit rejection, got %v", err)
	}
	m.scan.generation.Add(1)
	m.process(v.ID)
	if got := m.l.items[v.ID].Title; got != "New" {
		t.Fatal(got)
	}
}
