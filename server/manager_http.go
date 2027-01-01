package main

import (
	"archive/zip"
	"encoding/json"
	"fmt"
	"io"
	"mime"
	"net/http"
	"os"
	"strings"
)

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
		files := []managerSelection{}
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
	if len(req.Edits) == 0 || (action != "export" && len(req.Edits) > managerPageSize) {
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
	out := make([]managerChangeResult, 0, len(req.Edits))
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
func (l *Library) exportZIP(w http.ResponseWriter, r *http.Request, edits []managerPatch) {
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
