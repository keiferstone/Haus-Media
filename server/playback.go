package main

import (
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

func (l *Library) list(w http.ResponseWriter, r *http.Request) {
	l.RLock()
	out := make([]Item, 0, len(l.items))
	for id, item := range l.items {
		out = append(out, item.withBookmark(l.marks[id]))
	}
	l.RUnlock()
	sort.Slice(out, func(i, j int) bool {
		return strings.ToLower(out[i].Folder+"/"+out[i].Title) < strings.ToLower(out[j].Folder+"/"+out[j].Title)
	})
	json.NewEncoder(w).Encode(out)
}

func (l *Library) save(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	var b Bookmark
	if json.NewDecoder(http.MaxBytesReader(w, r.Body, 1024)).Decode(&b) != nil || b.Position < 0 || b.Duration <= 0 || b.Position > b.Duration {
		http.Error(w, "Invalid bookmark", 400)
		return
	}
	l.Lock()
	defer l.Unlock()
	if _, ok := l.items[id]; !ok {
		http.NotFound(w, r)
		return
	}
	old := l.marks[id]
	if old.Version != b.Version {
		http.Error(w, "Playback changed on another device", 409)
		return
	}
	// Never trust a client-supplied preview offset. Preserve the previous
	// nonzero position when a player clears its bookmark on completion.
	b.LastFrame = 0
	if !l.items[id].Audio && b.Position == 0 {
		b.LastFrame = old.Position
		if b.LastFrame == 0 {
			b.LastFrame = old.LastFrame
		}
		if b.LastFrame > b.Duration {
			b.LastFrame = 0
		}
	}
	b.Version++
	b.Updated = time.Now().UnixMilli()
	l.marks[id] = b
	data, err := json.Marshal(l.marks)
	if err == nil {
		err = os.WriteFile(l.file+".tmp", data, 0600)
	}
	if err == nil {
		err = os.Rename(l.file+".tmp", l.file)
	}
	if err != nil {
		l.marks[id] = old
		log.Print(err)
		http.Error(w, "Cannot persist bookmark", 500)
		return
	}
	json.NewEncoder(w).Encode(b)
}

func (l *Library) stream(w http.ResponseWriter, r *http.Request) {
	l.RLock()
	item, ok := l.items[r.PathValue("id")]
	l.RUnlock()
	if !ok {
		http.NotFound(w, r)
		return
	}
	actual, err := filepath.EvalSymlinks(item.path)
	if err != nil || actual != item.path {
		http.NotFound(w, r)
		return
	}
	f, err := os.Open(actual)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || !info.Mode().IsRegular() {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", mediaTypes[item.Format])
	// Android resumes interrupted downloads only when the server identifies the file version.
	w.Header().Set("ETag", fmt.Sprintf(`"%x-%x"`, info.ModTime().UnixNano(), info.Size()))
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}
