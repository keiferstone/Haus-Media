package main

import (
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
)

type Bookmark struct {
	LastFrame int64 `json:",omitempty"`
	Position  int64
	Duration  int64
	Version   int64
	Updated   int64
}

type Item struct {
	MetadataDetails
	FileTitle                           string
	ID, Title, Folder, Category, Format string
	Kind                                string `json:",omitempty"`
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

type libraryScanState struct {
	running, failed atomic.Bool
	generation      atomic.Uint64
}

var mediaTypes = map[string]string{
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
			mime := mediaTypes[format]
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
			item := Item{ID: id, Title: title, FileTitle: title, Folder: folder, Category: category, Format: format, Audio: strings.HasPrefix(mime, "audio"), path: path, mediaRoot: root, Size: info.Size()}
			item.Kind = kindOf(item)
			next[id] = item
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
