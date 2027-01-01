package main

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

type MetadataDetails struct {
	Director  string `json:",omitempty"`
	ShowTitle string `json:",omitempty"`
	Season    string `json:",omitempty"`
	Episode   string `json:",omitempty"`
	Artist    string `json:",omitempty"`
	Album     string `json:",omitempty"`
	Year      string `json:",omitempty"`
	Track     string `json:",omitempty"`
	Genre     string `json:",omitempty"`
	Overview  string `json:",omitempty"`
	Art       string `json:",omitempty"`
}
type metadataOptions struct {
	Embedded, LocalArt, Frames bool
	Revision                   int64
}
type metadataRecord struct {
	MetadataDetails
	Name, Stamp string
	Generated   bool `json:",omitempty"`
}
type metadata struct {
	scan libraryScanState
	l    *Library
	dir  string
	// Changes to settings cancel work and invalidate the previous generation.
	nfoMu   sync.Mutex
	mu      sync.Mutex
	opts    metadataOptions
	ctx     context.Context
	cancel  context.CancelFunc
	pending chan struct{}
	busy    bool
	done    int
	frames  frameCache
	extract func(context.Context, string, string) []byte
}

func (l *Library) startMetadata() error {
	m := &metadata{extract: extractImage, l: l, dir: l.file + ".metadata", opts: metadataOptions{Embedded: true, LocalArt: true, Frames: true}, pending: make(chan struct{}, 1)}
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
	for range m.pending {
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
			m.process(id)
			m.mu.Lock()
			m.done++
			m.mu.Unlock()
		}
		m.mu.Lock()
		m.busy = false
		m.mu.Unlock()
	}
}
func atomicFile(path string, data []byte) error {
	if err := os.WriteFile(path+".tmp", data, 0600); err != nil {
		return err
	}
	return os.Rename(path+".tmp", path)
}
func hash(s string) string { return fmt.Sprintf("%x", sha256.Sum256([]byte(s))) }
func fileStamp(path string) string {
	if path == "" {
		return ""
	}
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
func (m *metadata) process(id string) {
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
	// Cache expensive extraction independently from editable NFO files.
	generation := m.scan.generation.Load()
	var img string
	var dirTime int64
	if opts.LocalArt {
		if info, err := os.Stat(dir); err == nil {
			dirTime = info.ModTime().UnixNano()
		}
		if dirTime != 0 && dirTime == i.artDirTime && i.report != nil && i.report.generation == generation {
			img = i.localImage
		} else {
			var names []string
			for _, base := range []string{stem, stem + "-poster", stem + "-thumb", "poster", "cover", "Cover", "folder", "Folder", "front", "album"} {
				for _, ext := range []string{".jpg", ".png", ".jpeg", ".webp", ".JPG"} {
					names = append(names, base+ext)
				}
			}
			img = firstFile(dir, names...)
		}
	}
	stamp := hash(fmt.Sprint("tags-v2:", fileStamp(i.path), img, fileStamp(img), opts))
	if opts.Frames && !i.Audio {
		stamp = hash(fmt.Sprint(stamp, defaultFrameMillis))
	}
	path := filepath.Join(m.dir, "item-"+id+".json")
	var rec metadataRecord
	cached := i.report != nil && i.report.tags.Stamp == stamp
	if cached {
		rec = i.report.tags
	} else {
		data, _ := os.ReadFile(path)
		cached = json.Unmarshal(data, &rec) == nil && rec.Stamp == stamp
	}
	if !cached {
		if actual, e := filepath.EvalSymlinks(i.path); e != nil || actual != i.path {
			return
		}
		rec = metadataRecord{Stamp: stamp}
		var attached bool
		if opts.Embedded {
			attached = probe(ctx, i.path, &rec)
		}
		if opts.LocalArt {
			if img != "" {
				rec.Art = m.thumbnail(ctx, img, "")
			}
			if rec.Art == "" && (attached || (i.Audio && !opts.Embedded)) {
				rec.Art = m.thumbnail(ctx, i.path, "")
			}
		}
		if rec.Art == "" && opts.Frames && !i.Audio && ctx.Err() == nil {
			rec.Generated = true
			rec.Art = m.thumbnail(ctx, i.path, frameSeek(defaultFrameMillis))
			if rec.Art == "" {
				rec.Art = m.thumbnail(ctx, i.path, "0")
			}
		}
	}
	m.nfoMu.Lock()
	defer m.nfoMu.Unlock()
	m.l.RLock()
	i, ok = m.l.items[id]
	m.l.RUnlock()
	if !ok || ctx.Err() != nil {
		return
	}
	i.localImage, i.artDirTime = img, dirTime
	i.Art = rec.Art
	if !cached || i.report == nil || i.report.generation != generation || i.report.tags.Stamp != stamp || i.report.fingerprint != fingerprint(i, kindOf(i)) {
		i.report, _ = inspect(i, rec)
		i.report.generation = generation
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if ctx.Err() != nil {
		return
	}
	if !cached {
		data, _ := json.Marshal(rec)
		if err := atomicFile(path, data); err != nil {
			log.Print(err)
		}
	}
	m.l.Lock()
	defer m.l.Unlock()
	if _, ok := m.l.items[id]; !ok {
		return
	}
	i.resolve(rec, opts.Embedded)
	i.frameSource = ""
	if rec.Generated && rec.Art != "" {
		i.frameSource = rec.Stamp
	}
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
func probe(parent context.Context, path string, r *metadataRecord) bool {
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
func extractImage(parent context.Context, path, seek string) []byte {
	ctx, cancel := context.WithTimeout(parent, 20*time.Second)
	defer cancel()
	args := []string{"-nostdin", "-v", "error", "-threads", "1", "-filter_threads", "1", "-protocol_whitelist", "file"}
	if seek != "" {
		args = append(args, "-ss", seek)
	}
	args = append(args, "-i", path, "-map", "0:v:0", "-frames:v", "1", "-vf", "scale=480:480:force_original_aspect_ratio=decrease", "-threads", "1", "-q:v", "4", "-f", "image2pipe", "-c:v", "mjpeg", "pipe:1")
	cmd := exec.CommandContext(ctx, "ffmpeg", args...)
	data, err := cmd.Output()
	if err != nil || len(data) < 3 || data[0] != 255 || data[1] != 216 {
		return nil
	}
	return data
}

func (m *metadata) thumbnail(parent context.Context, path, seek string) string {
	data := m.extract(parent, path, seek)
	if len(data) == 0 {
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
