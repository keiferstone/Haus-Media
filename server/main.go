package main

import (
	"crypto/sha256"
	"encoding/json"
	"flag"
	"fmt"
	"io/fs"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

type Bookmark struct {
	LastFrame int64 `json:",omitempty"`
	Position  int64
	Duration  int64
	Version   int64
	Updated   int64
}

type Item struct {
	Details
	FileTitle                           string
	ID, Title, Folder, Category, Format string
	Audio                               bool
	path                                string
	Size                                int64
	Bookmark
	frameSource           string
	report                *review
	ambiguous             bool
	mediaRoot, localImage string
	artDirTime            int64
	FramePosition         int64 `json:",omitempty"`
}

// A completed title has no resume point, but can still have a preview.
func (i Item) withBookmark(b Bookmark) Item {
	i.Bookmark = b
	if i.frameSource != "" {
		i.FramePosition = b.Position
		if i.FramePosition == 0 {
			i.FramePosition = b.LastFrame
		}
	}
	return i
}

type Library struct {
	sync.RWMutex
	items    map[string]Item
	marks    map[string]Bookmark
	file     string
	meta     *metadata
	writeNFO bool
	roots    []string
	scanMu   sync.Mutex
}

var formats = map[string]string{
	"mp4": "video/mp4", "m4v": "video/mp4", "mkv": "video/x-matroska", "webm": "video/webm", "mov": "video/quicktime", "avi": "video/x-msvideo", "ts": "video/mp2t", "mpg": "video/mpeg", "mpeg": "video/mpeg",
	"mp3": "audio/mpeg", "m4a": "audio/mp4", "m4b": "audio/mp4", "aac": "audio/aac", "wav": "audio/wav", "flac": "audio/flac", "ogg": "audio/ogg", "opus": "audio/ogg", "oga": "audio/ogg",
}

func (l *Library) scan(roots []string) error {
	l.scanMu.Lock()
	defer l.scanMu.Unlock()
	next := map[string]Item{}
	for _, root := range roots {
		info, err := os.Stat(root)
		if err != nil {
			return err
		}
		if !info.IsDir() {
			return fmt.Errorf("%s is not a directory", root)
		}
		err = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
			if err != nil {
				return err
			}
			if path == root {
				return nil
			}
			if strings.HasPrefix(d.Name(), ".") {
				if d.IsDir() {
					return filepath.SkipDir
				}
				return nil
			}
			if !d.Type().IsRegular() {
				return nil
			}
			ext := filepath.Ext(path)
			format := strings.TrimPrefix(strings.ToLower(ext), ".")
			mime := formats[format]
			if mime == "" {
				return nil
			}
			rel, _ := filepath.Rel(root, path)
			folder := filepath.ToSlash(filepath.Dir(rel))
			category := filepath.Base(root)
			if folder == "." {
				folder = ""
			} else if len(roots) == 1 {
				category = strings.Split(folder, "/")[0]
			} else {
				folder = category + "/" + folder
			}
			id := fmt.Sprintf("%x", sha256.Sum256([]byte(path)))
			title := strings.ReplaceAll(strings.TrimSuffix(d.Name(), ext), "_", " ")
			info, err := d.Info()
			if err != nil {
				return err
			}
			next[id] = Item{ID: id, Title: title, FileTitle: title, Folder: folder, Category: category, Format: format, Audio: strings.HasPrefix(mime, "audio"), path: path, mediaRoot: root, Size: info.Size()}
			return nil
		})
		if err != nil {
			return err
		}
	}
	targets := map[string]int{}
	target := func(i Item) string { return filepath.Join(filepath.Dir(i.path), strings.ToLower(sidecarName(i))) }
	for _, i := range next {
		targets[target(i)]++
	}
	if l.meta != nil {
		l.meta.nfoMu.Lock()
		defer l.meta.nfoMu.Unlock()
	}
	l.Lock()
	for id := range next {
		if old, ok := l.items[id]; ok {
			old.Size = next[id].Size
			next[id] = old
		}
		i := next[id]
		i.ambiguous = targets[target(i)] > 1
		next[id] = i
	}
	l.items = next
	l.Unlock()
	if l.meta != nil {
		l.meta.schedule()
	}
	return nil
}

func (l *Library) load() error {
	l.marks = map[string]Bookmark{}
	data, err := os.ReadFile(l.file)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	return json.Unmarshal(data, &l.marks)
}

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
	w.Header().Set("Content-Type", formats[item.Format])
	// Android resumes interrupted downloads only when the server identifies the file version.
	w.Header().Set("ETag", fmt.Sprintf(`"%x-%x"`, info.ModTime().UnixNano(), info.Size()))
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}

func (l *Library) routes() http.Handler {
	mux := http.NewServeMux()

	if l.meta != nil {
		l.meta.routes(mux)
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

func main() {
	writeNFO := flag.Bool("write-nfo", false, "allow dashboard administrators to write NFO sidecars")
	discovery := flag.Bool("discovery", true, "advertise on private IPv4 LANs")
	addr := flag.String("listen", ":8098", "LAN address and port")
	file := flag.String("state", "progress.json", "bookmark file")
	flag.Parse()
	roots := flag.Args()
	if len(roots) == 0 {
		log.Fatal("Provide at least one media directory")
	}
	for i, root := range roots {
		abs, err := filepath.Abs(root)
		if err != nil {
			log.Fatal(err)
		}
		roots[i], err = filepath.EvalSymlinks(abs)
		if err != nil {
			log.Fatal(err)
		}
	}
	l := &Library{file: *file, writeNFO: *writeNFO, roots: roots}
	if err := l.startMetadata(); err != nil {
		log.Fatal(err)
	}
	if err := l.load(); err != nil {
		log.Fatal(err)
	}
	if err := l.scan(roots); err != nil {
		log.Fatal(err)
	}
	access, err := loadAccess(*file)
	if err != nil {
		log.Fatal(err)
	}
	listener, err := net.Listen("tcp", *addr)
	if err != nil {
		log.Fatal(err)
	}
	tcp := listener.Addr().(*net.TCPAddr)
	name := serverName(tcp.Port)
	if *discovery {
		if service, err := advertise(tcp, name); err != nil {
			log.Print("Discovery unavailable: ", err)
		} else {
			defer service.Shutdown()
		}
	}
	fmt.Printf("%s listening on %s with %d titles. Open the server address in a browser to manage devices.\n", name, tcp, len(l.items))
	go func() {
		for range time.Tick(2 * time.Minute) {
			if err := l.scan(roots); err != nil {
				log.Print(err)
			}
		}
	}()
	server := http.Server{Addr: *addr, Handler: access.handler(l, name), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 15 * time.Second, IdleTimeout: 60 * time.Second}
	if err := server.Serve(listener); err != nil {
		log.Print(err)
	}
}
