package main

import (
	"encoding/json"
	"net/http"
)

func (l *Library) apiRoutes() http.Handler {
	mux := http.NewServeMux()

	if l.meta != nil {
		l.meta.registerRoutes(mux)
	}
	mux.HandleFunc("GET /library", l.list)
	mux.HandleFunc("GET /library/{id}", func(w http.ResponseWriter, r *http.Request) {
		id := r.PathValue("id")
		l.RLock()
		item, ok := l.items[id]
		item = item.withBookmark(l.marks[id])
		l.RUnlock()
		if !ok {
			http.NotFound(w, r)
			return
		}
		json.NewEncoder(w).Encode(item)
	})
	mux.HandleFunc("GET /media/{id}", l.stream)
	mux.HandleFunc("PUT /progress/{id}", l.save)
	return mux
}
