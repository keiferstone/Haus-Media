package main

import (
	"archive/zip"
	"bytes"
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime"
	"net/http"
	"os"
	"slices"
	"strings"
	"sync/atomic"
)

//go:embed manager/*
var managerAssets embed.FS

func managerPage(w http.ResponseWriter, r *http.Request) {
	if r.Method != "GET" {
		w.WriteHeader(405)
		return
	}
	var name, kind string
	switch r.URL.Path {
	case "/metadata":
		http.Redirect(w, r, "/metadata/", 307)
		return
	case "/metadata/":
		name, kind = "index.html", "text/html; charset=utf-8"
	case "/metadata/manager.css":
		name, kind = "manager.css", "text/css"
	case "/metadata/manager.js":
		name, kind = "manager.js", "text/javascript"
	default:
		http.NotFound(w, r)
		return
	}
	data, err := managerAssets.ReadFile("manager/" + name)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Security-Policy", "default-src 'none'; style-src 'self'; script-src 'self'; img-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
	w.Header().Set("Content-Type", kind)
	if name == "index.html" {
		data = withNavigation(data, r.URL.Path)
	}
	w.Write(data)
}

type patch struct {
	ID, Revision string
	Changes      fields
}
type managerRequest struct {
	Search, Filter, Kind string
	Page                 int
	Edits                []patch
}
type results struct {
	Total, Ready, Flagged, Fixable, Blocked, Existing, Matches, Eligible, Page, Processed int
	Busy, Write, Enabled                                                                  bool
	ScanError                                                                             string
	Rows                                                                                  []*review
}
type scanState struct {
	running, failed atomic.Bool
	generation      atomic.Uint64
}

func (l *Library) reviews(req managerRequest) results {
	return l.matchReviews(req, nil)
}

// A selection freezes the matching IDs and revisions at click time. Keep full
// metadata paginated even when selecting the entire library.
type selectedFile struct {
	ID, Revision, File, Folder, Target string
	Exists                             bool
	Suggested                          map[string]suggestion
}

func (l *Library) matchReviews(req managerRequest, selection *[]selectedFile) results {
	m := l.meta
	m.mu.Lock()
	res := results{Write: l.writeNFO, Enabled: m.opts.Embedded, Busy: m.busy || len(m.pending) > 0 || m.scan.running.Load(), Processed: m.done}
	m.mu.Unlock()
	if m.scan.failed.Load() {
		res.ScanError = "Could not scan one or more media folders. Check server permissions."
	}
	l.RLock()
	res.Total = len(l.items)
	all := make([]*review, 0, res.Total)
	for _, i := range l.items {
		if i.report != nil {
			all = append(all, i.report)
		}
	}
	l.RUnlock()
	res.Ready = len(all)
	q := strings.ToLower(strings.TrimSpace(req.Search))
	filtered := all[:0]
	for _, v := range all {
		flagged, fixable, blocked := len(v.Issues) > 0, len(v.Suggested) > 0, v.Problem != ""
		if flagged {
			res.Flagged++
		}
		if fixable {
			res.Fixable++
		}
		if blocked {
			res.Blocked++
		}
		if v.Exists {
			res.Existing++
		}
		if req.Kind != "" && req.Kind != v.Kind {
			continue
		}
		switch req.Filter {
		case "issues":
			if !flagged {
				continue
			}
		case "fixable":
			if !fixable {
				continue
			}
		case "blocked":
			if !blocked {
				continue
			}
		case "existing":
			if !v.Exists {
				continue
			}
		case "":
		default:
			if !slices.Contains(v.Issues, req.Filter) {
				continue
			}
		}
		if q != "" && !strings.Contains(strings.ToLower(strings.Join([]string{v.File, v.Folder, v.Values["title"], v.Values["artist"], v.Values["album"], v.Values["showtitle"], v.Suggested["title"].Value}, " ")), q) {
			continue
		}
		if !blocked {
			res.Eligible++
		}
		filtered = append(filtered, v)
	}
	slices.SortFunc(filtered, func(a, b *review) int {
		if d := strings.Compare(a.Folder, b.Folder); d != 0 {
			return d
		}
		if d := strings.Compare(a.File, b.File); d != 0 {
			return d
		}
		return strings.Compare(a.ID, b.ID)
	})
	res.Matches = len(filtered)
	if selection != nil {
		for _, v := range filtered {
			if v.Problem == "" {
				*selection = append(*selection, selectedFile{v.ID, v.Revision, v.File, v.Folder, v.Target, v.Exists, v.Suggested})
			}
		}
	}
	res.Page = max(0, min(req.Page, (len(filtered)-1)/pageSize))
	start := res.Page * pageSize
	res.Rows = filtered[start:min(start+pageSize, len(filtered))]
	return res
}

const pageSize = 25

type changeResult struct {
	ID, Name, Error string
	Before, After   fields
	Created         bool
	data            []byte
}

func (l *Library) prepare(p patch, write bool) (changeResult, error) {
	result := changeResult{ID: p.ID}
	l.RLock()
	i, ok := l.items[p.ID]
	l.RUnlock()
	if !ok || i.report == nil || i.report.Revision != p.Revision {
		return result, errChanged
	}
	v, doc := inspect(i, i.report.tags)
	if v.Problem != "" {
		return result, errors.New(v.Problem)
	}
	if v.Revision != p.Revision {
		return result, errChanged
	}
	result.Name = v.Target
	result.Created = doc == nil
	var old []byte
	if doc == nil {
		doc, _ = parseNFO([]byte(fmt.Sprintf("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<%s>\n</%s>\n", v.Kind, v.Kind)))
	} else {
		old = doc.raw
	}
	changes := fields{}
	if result.Created {
		for k, val := range v.Values {
			// Do not duplicate fields inherited from shared album or series files.
			if v.Sources[k] == "Embedded" {
				if k == "track" {
					val, _, _ = strings.Cut(val, "/")
				}
				if !validNumber(k, val) {
					continue
				}
				changes[k] = val
			}
		}
		if v.Values["title"] == "" {
			changes["title"] = tidy(i.FileTitle, 200)
		} else {
			changes["title"] = v.Values["title"]
		}
	}
	for k, val := range p.Changes {
		if !slices.Contains(v.Fields, k) {
			return result, errors.New("Unexpected field for this media type.")
		}
		changes[k] = strings.TrimSpace(val)
	}
	result.Before = fields{}
	for k := range changes {
		result.Before[k] = v.Values[k]
	}
	result.After = changes
	data, err := doc.render(changes)
	if err != nil {
		return result, err
	}
	result.data = data
	if !write {
		return result, nil
	}
	if bytes.Equal(old, data) {
		return result, errors.New("No changes to write.")
	}
	root, err := openMediaDir(i)
	if err != nil {
		return result, err
	}
	defer root.Close()
	if err := saveNFO(root, v.Target, old, data); err != nil {
		return result, err
	}
	// Reuse cached tags and artwork. Only the affected title needs resolving.
	i.report, _ = inspect(i, v.tags)
	i.resolve(v.tags, true)
	l.Lock()
	if current, ok := l.items[i.ID]; ok && current.report != nil && current.report.Revision == p.Revision {
		l.items[i.ID] = i
	}
	l.Unlock()
	return result, nil
}

func (l *Library) manage(w http.ResponseWriter, r *http.Request, action string) {
	m := l.meta
	if m == nil {
		w.WriteHeader(503)
		return
	}
	var req managerRequest
	limit := int64(1 << 20)
	if action == "export" {
		limit = 32 << 20
	}
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, limit))
	dec.DisallowUnknownFields()
	if dec.Decode(&req) != nil || dec.Decode(new(any)) != io.EOF || len(req.Search) > 1024 {
		w.WriteHeader(400)
		return
	}
	switch action {
	case "scan":
		if m.scan.running.CompareAndSwap(false, true) {
			go func() {
				defer m.scan.running.Store(false)
				m.scan.generation.Add(1)
				if len(l.roots) > 0 {
					m.scan.failed.Store(l.scan(l.roots) != nil)
				} else {
					m.schedule()
				}
			}()
		}
		w.WriteHeader(202)
		return
	case "select":
		files := []selectedFile{}
		l.matchReviews(req, &files)
		json.NewEncoder(w).Encode(files)
		return
	case "list":
		json.NewEncoder(w).Encode(l.reviews(req))
		return
	case "preview", "export", "save":
	default:
		w.WriteHeader(404)
		return
	}
	if action == "save" && !l.writeNFO {
		w.WriteHeader(403)
		return
	}
	if len(req.Edits) == 0 || (action != "export" && len(req.Edits) > pageSize) {
		w.WriteHeader(400)
		return
	}
	seen := map[string]bool{}
	for _, p := range req.Edits {
		if !validToken(p.ID) || seen[p.ID] || !validToken(p.Revision) {
			w.WriteHeader(400)
			return
		}
		seen[p.ID] = true
	}
	if action == "export" && len(req.Edits) > 1 {
		l.exportZIP(w, r, req.Edits)
		return
	}
	m.nfoMu.Lock()
	m.mu.Lock()
	enabled := m.opts.Embedded
	m.mu.Unlock()
	if action == "save" && !enabled {
		m.nfoMu.Unlock()
		w.WriteHeader(409)
		return
	}
	out := make([]changeResult, 0, len(req.Edits))
	for _, p := range req.Edits {
		if r.Context().Err() != nil {
			break
		}
		res, err := l.prepare(p, action == "save")
		if err != nil {
			res.Error = err.Error()
		}
		out = append(out, res)
	}
	m.nfoMu.Unlock()
	if r.Context().Err() != nil {
		return
	}
	if action != "export" {
		json.NewEncoder(w).Encode(out)
		return
	}
	res := out[0]
	if res.Error != "" {
		http.Error(w, res.Error, 409)
		return
	}
	w.Header().Set("Content-Disposition", mime.FormatMediaType("attachment", map[string]string{"filename": res.Name}))
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Write(res.data)
}

// Stage one archive on disk so a stale file fails the export before any bytes
// are sent. Release the metadata lock between files and during compression.
func (l *Library) exportZIP(w http.ResponseWriter, r *http.Request, edits []patch) {
	file, err := os.CreateTemp("", "haus-nfo-*.zip")
	if err != nil {
		w.WriteHeader(500)
		return
	}
	defer os.Remove(file.Name())
	defer file.Close()
	z := zip.NewWriter(file)
	safeName := strings.NewReplacer("\\", "_", "/", "_", ":", "_")
	for idx, p := range edits {
		if r.Context().Err() != nil {
			return
		}
		l.meta.nfoMu.Lock()
		res, err := l.prepare(p, false)
		l.meta.nfoMu.Unlock()
		if err != nil {
			http.Error(w, err.Error(), 409)
			return
		}
		entry, err := z.Create(fmt.Sprintf("%02d/%s", idx+1, safeName.Replace(res.Name)))
		if err == nil {
			_, err = entry.Write(res.data)
		}
		if err != nil {
			w.WriteHeader(500)
			return
		}
	}
	if err = z.Close(); err != nil {
		w.WriteHeader(500)
		return
	}
	if _, err = file.Seek(0, io.SeekStart); err != nil {
		w.WriteHeader(500)
		return
	}
	w.Header().Set("Content-Disposition", "attachment; filename=haus-nfo.zip")
	w.Header().Set("Content-Type", "application/zip")
	io.Copy(w, file)
}
