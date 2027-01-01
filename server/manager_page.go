package main

import (
	"embed"
	"net/http"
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
