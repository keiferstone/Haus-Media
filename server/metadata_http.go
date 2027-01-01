package main

import (
	"context"
	"encoding/json"
	"log"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func (m *metadata) registerRoutes(mux *http.ServeMux) {
	mux.HandleFunc("GET /settings", func(w http.ResponseWriter, r *http.Request) {
		m.mu.Lock()
		defer m.mu.Unlock()
		_, probe := exec.LookPath("ffprobe")
		_, ff := exec.LookPath("ffmpeg")
		json.NewEncoder(w).Encode(struct {
			metadataOptions
			Busy, Probe, FFmpeg bool
			Processed           int
		}{m.opts, m.busy, probe == nil, ff == nil, m.done})
	})
	mux.HandleFunc("PUT /settings", func(w http.ResponseWriter, r *http.Request) {
		var req struct {
			metadataOptions
			Refresh bool
		}
		if json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048)).Decode(&req) != nil {
			http.Error(w, "Invalid settings", 400)
			return
		}
		m.nfoMu.Lock()
		defer m.nfoMu.Unlock()
		m.mu.Lock()
		defer m.mu.Unlock()
		if req.Revision != m.opts.Revision {
			http.Error(w, "Settings changed. Reopen settings.", 409)
			return
		}
		if req.metadataOptions != m.opts || req.Refresh {
			req.Revision++
			data, _ := json.Marshal(req.metadataOptions)
			if atomicFile(filepath.Join(m.dir, "settings.json"), data) != nil {
				http.Error(w, "Cannot save", 500)
				return
			}
			m.cancel()
			m.ctx, m.cancel = context.WithCancel(context.Background())
			m.opts = req.metadataOptions
			m.l.Lock()
			for id, i := range m.l.items {
				i.MetadataDetails = MetadataDetails{}
				i.report = nil
				i.frameSource = ""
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
	mux.HandleFunc("GET /art/{id}", func(w http.ResponseWriter, r *http.Request) {
		m.l.RLock()
		id := r.PathValue("id")
		item := m.l.items[id].withBookmark(m.l.marks[id])
		m.l.RUnlock()
		if item.Art == "" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "image/jpeg")
		if item.FramePosition > 0 && item.FramePosition != defaultFrameMillis {
			m.mu.Lock()
			ctx := m.ctx
			m.mu.Unlock()
			if data := m.frames.get(ctx, r.Context(), item, m.extract); len(data) > 0 {
				w.Write(data)
				return
			}
		}
		http.ServeFile(w, r, filepath.Join(m.dir, "art-"+item.Art+".jpg"))
	})
}
