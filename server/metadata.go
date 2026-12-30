package main

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"encoding/xml"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

type Details struct {
	Artist   string `json:",omitempty"`
	Album    string `json:",omitempty"`
	Year     string `json:",omitempty"`
	Track    string `json:",omitempty"`
	Genre    string `json:",omitempty"`
	Overview string `json:",omitempty"`
	Art      string `json:",omitempty"`
	Source   string `json:",omitempty"`
}
type options struct {
	Embedded, LocalArt, Frames, Online, Downloads, Automatic bool
	Revision                                                 int64
}
type correction struct {
	Query     string
	LocalOnly bool
}
type record struct {
	Details
	Name, Stamp string
}
type metadata struct {
	l   *Library
	dir string
	// Changes to consent cancel work and invalidate the previous generation.
	mu      sync.Mutex
	opts    options
	ctx     context.Context
	cancel  context.CancelFunc
	pending chan struct{}
	jobs    chan string
	busy    bool
	done    int
	client  *http.Client
	last    time.Time
}

func (l *Library) startMetadata() error {
	m := &metadata{l: l, dir: l.file + ".metadata", opts: options{Embedded: true, LocalArt: true, Frames: true}, pending: make(chan struct{}, 1), jobs: make(chan string, 32), client: providerClient()}
	if err := os.MkdirAll(m.dir, 0700); err != nil {
		return err
	}
	data, err := os.ReadFile(filepath.Join(m.dir, "settings.json"))
	if err == nil {
		if err = json.Unmarshal(data, &m.opts); err != nil {
			return err
		}
	} else if !os.IsNotExist(err) {
		return err
	}
	m.ctx, m.cancel = context.WithCancel(context.Background())
	l.meta = m
	go m.run()
	return nil
}
func (m *metadata) schedule() {
	select {
	case m.pending <- struct{}{}:
	default:
	}
}
func (m *metadata) run() {
	for {
		select {
		case id := <-m.jobs:
			m.process(id, true)
		case <-m.pending:
			m.mu.Lock()
			ctx := m.ctx
			m.busy = true
			m.done = 0
			m.mu.Unlock()
			m.l.RLock()
			ids := make([]string, 0, len(m.l.items))
			for id := range m.l.items {
				ids = append(ids, id)
			}
			sort.Slice(ids, func(i, j int) bool {
				a, b := m.l.items[ids[i]], m.l.items[ids[j]]
				return a.Folder+"/"+a.FileTitle < b.Folder+"/"+b.FileTitle
			})
			m.l.RUnlock()
			// Populate the first screen in every category before working through large albums.
			m.l.RLock()
			counts := make(map[string]int)
			var first, rest []string
			for _, id := range ids {
				category := m.l.items[id].Category
				counts[category]++
				if counts[category] <= 16 {
					first = append(first, id)
				} else {
					rest = append(rest, id)
				}
			}
			m.l.RUnlock()
			ids = append(first, rest...)
			for _, id := range ids {
				if ctx.Err() != nil {
					break
				}
				select {
				case job := <-m.jobs:
					m.process(job, true)
				default:
				}
				m.process(id, false)
				m.mu.Lock()
				m.done++
				m.mu.Unlock()
			}
			m.mu.Lock()
			m.busy = false
			m.mu.Unlock()
		}
	}
}
func atomicFile(path string, data []byte) error {
	if err := os.WriteFile(path+".tmp", data, 0600); err != nil {
		return err
	}
	return os.Rename(path+".tmp", path)
}
func (m *metadata) routes(mux *http.ServeMux, prefix string) {
	mux.HandleFunc("GET "+prefix+"settings", func(w http.ResponseWriter, r *http.Request) {
		m.mu.Lock()
		defer m.mu.Unlock()
		_, probe := exec.LookPath("ffprobe")
		_, ff := exec.LookPath("ffmpeg")
		json.NewEncoder(w).Encode(struct {
			options
			Busy, Probe, FFmpeg, TMDB bool
			Processed                 int
		}{m.opts, m.busy, probe == nil, ff == nil, os.Getenv("HAUS_TMDB_TOKEN") != "", m.done})
	})
	mux.HandleFunc("PUT "+prefix+"settings", func(w http.ResponseWriter, r *http.Request) {
		var req struct {
			options
			Refresh, Clear bool
		}
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048)).Decode(&req) != nil {
			http.Error(w, "Invalid settings", 400)
			return
		}
		m.mu.Lock()
		defer m.mu.Unlock()
		if req.Revision != m.opts.Revision {
			http.Error(w, "Settings changed. Reopen settings.", 409)
			return
		}
		if !req.Online {
			req.Downloads = false
			req.Automatic = false
		}
		if req.Clear {
			req.Online = false
			req.Downloads = false
			req.Automatic = false
		}
		if req.options != m.opts || req.Clear || req.Refresh {
			req.Revision++
			data, _ := json.Marshal(req.options)
			if atomicFile(filepath.Join(m.dir, "settings.json"), data) != nil {
				http.Error(w, "Cannot save", 500)
				return
			}
			m.cancel()
			m.ctx, m.cancel = context.WithCancel(context.Background())
			m.opts = req.options
			for len(m.jobs) > 0 {
				select {
				case <-m.jobs:
				default:
				}
			}
			m.l.Lock()
			for id, i := range m.l.items {
				i.Details = Details{}
				i.Title = i.FileTitle
				m.l.items[id] = i
			}
			m.l.Unlock()
			// Only remove our own generated cache files, never the source media.
			entries, _ := os.ReadDir(m.dir)
			for _, entry := range entries {
				name := entry.Name()
				if !entry.IsDir() && (strings.HasPrefix(name, "item-") || strings.HasPrefix(name, "art-") || strings.HasPrefix(name, "web-")) {
					if err := os.Remove(filepath.Join(m.dir, name)); err != nil {
						log.Print(err)
					}
				}
			}
			m.schedule()
		}
		json.NewEncoder(w).Encode(m.opts)
	})
	mux.HandleFunc("PUT "+prefix+"lookup/{id}", func(w http.ResponseWriter, r *http.Request) {
		var fix correction
		if r.ContentLength != 0 && json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048)).Decode(&fix) != nil {
			http.Error(w, "Invalid query", 400)
			return
		}
		fix.Query = tidy(fix.Query, 140)
		m.mu.Lock()
		defer m.mu.Unlock()
		if !m.opts.Online && !fix.LocalOnly {
			http.Error(w, "Online metadata disabled", 403)
			return
		}
		id := r.PathValue("id")
		m.l.RLock()
		_, ok := m.l.items[id]
		m.l.RUnlock()
		if !ok {
			http.NotFound(w, r)
			return
		}
		if len(m.jobs) == cap(m.jobs) {
			http.Error(w, "Busy", 429)
			return
		}
		data, _ := json.Marshal(fix)
		if atomicFile(filepath.Join(m.dir, "fix-"+id+".json"), data) != nil {
			http.Error(w, "Save failed", 500)
			return
		}
		select {
		case m.jobs <- id:
			json.NewEncoder(w).Encode(struct{ Queued bool }{true})
		default:
			http.Error(w, "Busy", 429)
		}
	})
	mux.HandleFunc("GET "+prefix+"art/{id}", func(w http.ResponseWriter, r *http.Request) {
		m.l.RLock()
		art := m.l.items[r.PathValue("id")].Art
		m.l.RUnlock()
		if art == "" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "image/jpeg")
		http.ServeFile(w, r, filepath.Join(m.dir, "art-"+art+".jpg"))
	})
}
func hash(s string) string { return fmt.Sprintf("%x", sha256.Sum256([]byte(s))) }
func fileStamp(path string) string {
	f, err := os.Lstat(path)
	if err != nil || !f.Mode().IsRegular() {
		return ""
	}
	return fmt.Sprintf("%d:%d", f.Size(), f.ModTime().UnixNano())
}
func firstFile(dir string, names ...string) string {
	for _, n := range names {
		p := filepath.Join(dir, n)
		if fileStamp(p) != "" {
			return p
		}
	}
	return ""
}
func (m *metadata) process(id string, manual bool) {
	m.mu.Lock()
	opts, ctx := m.opts, m.ctx
	m.mu.Unlock()
	m.l.RLock()
	i, ok := m.l.items[id]
	m.l.RUnlock()
	if !ok || ctx.Err() != nil {
		return
	}
	dir := filepath.Dir(i.path)
	stem := strings.TrimSuffix(filepath.Base(i.path), filepath.Ext(i.path))
	// Directory mtime detects newly added sidecars. Explicit refresh handles in-place edits.
	info, err := os.Stat(dir)
	if err != nil {
		return
	}
	var fix correction
	if data, err := os.ReadFile(filepath.Join(m.dir, "fix-"+id+".json")); err == nil {
		_ = json.Unmarshal(data, &fix)
	}
	stamp := hash(fmt.Sprint(fileStamp(i.path), info.ModTime().UnixNano(), opts, fix, os.Getenv("HAUS_TMDB_TOKEN") != ""))
	path := filepath.Join(m.dir, "item-"+id+".json")
	var rec record
	data, _ := os.ReadFile(path)
	cached := json.Unmarshal(data, &rec) == nil && rec.Stamp == stamp
	if !cached || manual {
		if actual, e := filepath.EvalSymlinks(i.path); e != nil || actual != i.path {
			return
		}
		rec = record{Stamp: stamp}
		var attached bool
		if opts.Embedded {
			attached = probe(ctx, i.path, &rec)
			rec.readNFO(firstFile(dir, stem+".nfo", "movie.nfo"))
			if i.Audio {
				var album record
				album.readNFO(firstFile(dir, "album.nfo"))
				fill(&rec.Album, album.Name)
				fill(&rec.Artist, album.Artist)
				fill(&rec.Year, album.Year)
				fill(&rec.Genre, album.Genre)
			}
		}
		if opts.LocalArt {
			var names []string
			for _, base := range []string{stem, stem + "-poster", stem + "-thumb", "poster", "cover", "Cover", "folder", "Folder", "front", "album"} {
				for _, ext := range []string{".jpg", ".png", ".jpeg", ".webp", ".JPG"} {
					names = append(names, base+ext)
				}
			}
			if img := firstFile(dir, names...); img != "" {
				rec.Art = m.thumbnail(ctx, img, "", nil)
			}
			if rec.Art == "" && (attached || (i.Audio && !opts.Embedded)) {
				rec.Art = m.thumbnail(ctx, i.path, "", nil)
			}
		}
		if opts.Online && !fix.LocalOnly && (manual || (opts.Automatic && !isBook(i))) {
			m.lookup(ctx, opts, i, &rec, fix.Query)
		}
		if rec.Art == "" && opts.Frames && !i.Audio && ctx.Err() == nil {
			rec.Art = m.thumbnail(ctx, i.path, "10", nil)
			if rec.Art == "" {
				rec.Art = m.thumbnail(ctx, i.path, "0", nil)
			}
		}
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if ctx.Err() != nil {
		return
	}
	if !cached || manual {
		data, _ = json.Marshal(rec)
		if err := atomicFile(path, data); err != nil {
			log.Print(err)
		}
	}
	m.l.Lock()
	defer m.l.Unlock()
	if _, ok := m.l.items[id]; !ok {
		return
	}
	i.Title = i.FileTitle
	if rec.Name != "" {
		i.Title = rec.Name
	}
	i.Details = rec.Details
	m.l.items[id] = i
}
func tidy(s string, n int) string {
	s = strings.Join(strings.Fields(s), " ")
	if r := []rune(s); len(r) > n {
		return string(r[:n])
	}
	return s
}
func fill(dst *string, s string) {
	if *dst == "" {
		*dst = tidy(s, 200)
	}
}
func (r *record) readNFO(path string) {
	if path == "" {
		return
	}
	file, err := os.Open(path)
	if err != nil {
		return
	}
	defer file.Close()
	var n struct {
		Title  string `xml:"title"`
		Artist string `xml:"artist"`
		Album  string `xml:"album"`
		Year   string `xml:"year"`
		Genre  string `xml:"genre"`
		Plot   string `xml:"plot"`
	}
	if xml.NewDecoder(io.LimitReader(file, 1<<20)).Decode(&n) != nil {
		return
	}
	fill(&r.Name, n.Title)
	fill(&r.Artist, n.Artist)
	fill(&r.Album, n.Album)
	fill(&r.Genre, n.Genre)
	fill(&r.Year, n.Year)
	r.Overview = tidy(n.Plot, 600)
}
func probe(parent context.Context, path string, r *record) bool {
	ctx, cancel := context.WithTimeout(parent, 12*time.Second)
	defer cancel()
	b, err := exec.CommandContext(ctx, "ffprobe", "-v", "error", "-protocol_whitelist", "file", "-show_entries", "format_tags=title,artist,album,album_artist,date,year,genre,track,author:stream_disposition=attached_pic", "-of", "json", path).Output()
	if err != nil {
		return false
	}
	var p struct {
		Format  struct{ Tags map[string]string }
		Streams []struct {
			Disposition struct {
				Attached int `json:"attached_pic"`
			}
		}
	}
	if json.Unmarshal(b, &p) != nil {
		return false
	}
	tags := map[string]string{}
	for k, v := range p.Format.Tags {
		tags[strings.ToLower(k)] = v
	}
	fill(&r.Name, tags["title"])
	fill(&r.Artist, tags["artist"])
	fill(&r.Artist, tags["author"])
	fill(&r.Artist, tags["album_artist"])
	fill(&r.Album, tags["album"])
	fill(&r.Track, tags["track"])
	fill(&r.Genre, tags["genre"])
	fill(&r.Year, tidy(tags["date"], 4))
	fill(&r.Year, tags["year"])
	for _, s := range p.Streams {
		if s.Disposition.Attached == 1 {
			return true
		}
	}
	return false
}
func (m *metadata) thumbnail(parent context.Context, path, seek string, stdin io.Reader) string {
	ctx, cancel := context.WithTimeout(parent, 20*time.Second)
	defer cancel()
	protocol := "file"
	if stdin != nil {
		protocol = "pipe"
	}
	args := []string{"-nostdin", "-v", "error", "-threads", "1", "-filter_threads", "1", "-protocol_whitelist", protocol}
	if stdin != nil {
		args = append(args, "-f", "image2pipe")
	}
	if seek != "" {
		args = append(args, "-ss", seek)
	}
	args = append(args, "-i", path, "-map", "0:v:0", "-frames:v", "1", "-vf", "scale=480:480:force_original_aspect_ratio=decrease", "-threads", "1", "-q:v", "4", "-f", "image2pipe", "-c:v", "mjpeg", "pipe:1")
	cmd := exec.CommandContext(ctx, "ffmpeg", args...)
	cmd.Stdin = stdin
	data, err := cmd.Output()
	if err != nil || len(data) < 3 || data[0] != 255 || data[1] != 216 {
		return ""
	}
	key := hash(string(data))
	m.mu.Lock()
	defer m.mu.Unlock()
	if parent.Err() != nil {
		return ""
	}
	dest := filepath.Join(m.dir, "art-"+key+".jpg")
	if fileStamp(dest) == "" && atomicFile(dest, data) != nil {
		return ""
	}
	return key
}
