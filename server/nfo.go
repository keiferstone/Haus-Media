package main

import (
	"bytes"
	"crypto/rand"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"unicode/utf8"
)

const maxNFO = 1 << 20

var errChanged = errors.New("Files changed since analysis. Scan again before saving.")
var errUnsafe = errors.New("Unsafe or unreadable sidecar. Check file permissions and symbolic links.")
var errXML = errors.New("Invalid or unsupported NFO. Review the XML before editing.")
var nfoKeys = []string{"title", "year", "genre", "plot", "director", "artist", "album", "track", "showtitle", "season", "episode"}

type fields map[string]string
type slot struct {
	start, end int
	locked     bool
}
type document struct {
	raw     []byte
	root    string
	values  fields
	slots   map[string]slot
	closing int
}

// Keep original XML bytes. Only replace text inside selected simple children.
// Repeated, nested and mixed-content fields are never flattened.
func parseNFO(raw []byte) (*document, error) {
	if len(raw) > maxNFO {
		return nil, errXML
	}
	d := &document{raw: raw, values: fields{}, slots: map[string]slot{}}
	dec := xml.NewDecoder(bytes.NewReader(raw))
	depth := 0
	var key string
	var value strings.Builder
	for {
		start := int(dec.InputOffset())
		token, err := dec.Token()
		if err == io.EOF {
			break
		}
		if err != nil {
			return nil, errXML
		}
		switch t := token.(type) {
		case xml.StartElement:
			if depth == 0 {
				if d.root != "" || t.Name.Space != "" {
					return nil, errXML
				}
				d.root = t.Name.Local
			} else if depth == 1 {
				key = ""
				if t.Name.Space == "" && slices.Contains(nfoKeys, t.Name.Local) {
					key = t.Name.Local
					value.Reset()
					old, exists := d.slots[key]
					if exists {
						old.locked = true
						d.slots[key] = old
						key = ""
					} else {
						d.slots[key] = slot{start: int(dec.InputOffset())}
					}
				}
			} else if key != "" {
				p := d.slots[key]
				p.locked = true
				d.slots[key] = p
			}
			depth++
		case xml.EndElement:
			depth--
			if depth == 1 && key != "" {
				p := d.slots[key]
				p.end = start
				if p.end == p.start && bytes.HasSuffix(raw[:start], []byte("/>")) {
					p.locked = true
				}
				d.slots[key] = p
				if !p.locked {
					d.values[key] = strings.TrimSpace(value.String())
				}
				key = ""
			}
			if depth == 0 {
				if bytes.HasSuffix(raw[:start], []byte("/>")) {
					return nil, errXML
				}
				d.closing = start
			}
		case xml.CharData:
			if depth == 0 && strings.TrimSpace(strings.TrimPrefix(string(t), "\ufeff")) != "" {
				return nil, errXML
			}
			if depth == 2 && key != "" {
				value.Write(t)
			}
		case xml.Directive:
			return nil, errXML
		case xml.Comment, xml.ProcInst:
			if depth == 2 && key != "" {
				p := d.slots[key]
				p.locked = true
				d.slots[key] = p
			}
		}
	}
	if depth != 0 || d.root == "" {
		return nil, errXML
	}
	return d, nil
}

func fieldLimit(key string) int {
	if key == "plot" {
		return 600
	}
	return 200
}

func validNumber(key, value string) bool {
	switch key {
	case "year", "season", "episode", "track":
		num, err := strconv.Atoi(value)
		return err == nil && num >= 0 && num <= 9999 && (key != "year" || (num >= 1000 && len(value) == 4))
	}
	return true
}

func (d *document) render(changes fields) ([]byte, error) {
	type edit struct {
		start, end int
		text       string
	}
	var edits []edit
	var extra strings.Builder
	for k := range changes {
		if !slices.Contains(nfoKeys, k) {
			return nil, errors.New("Unknown metadata field.")
		}
	}
	for _, k := range nfoKeys {
		v, ok := changes[k]
		if !ok {
			continue
		}
		v = strings.TrimSpace(v)
		limit := fieldLimit(k)
		if v == "" || utf8.RuneCountInString(v) > limit || strings.ContainsFunc(v, func(r rune) bool { return r < 32 && r != '\t' && r != '\n' && r != '\r' }) {
			return nil, fmt.Errorf("Check the %s value.", k)
		}
		if !validNumber(k, v) {
			return nil, fmt.Errorf("Invalid %s.", k)
		}
		var escaped bytes.Buffer
		if err := xml.EscapeText(&escaped, []byte(v)); err != nil {
			return nil, errXML
		}
		if p, found := d.slots[k]; found {
			if p.locked {
				return nil, fmt.Errorf("Review the repeated or complex %s field in the original NFO.", k)
			}
			edits = append(edits, edit{p.start, p.end, escaped.String()})
		} else {
			fmt.Fprintf(&extra, "  <%s>%s</%s>\n", k, escaped.String(), k)
		}
	}
	if extra.Len() > 0 {
		text := extra.String()
		if d.closing > 0 && d.raw[d.closing-1] != '\n' {
			text = "\n" + text
		}
		edits = append(edits, edit{d.closing, d.closing, text})
	}
	slices.SortFunc(edits, func(a, b edit) int { return a.start - b.start })
	var out bytes.Buffer
	offset := 0
	for _, e := range edits {
		out.Write(d.raw[offset:e.start])
		out.WriteString(e.text)
		offset = e.end
	}
	out.Write(d.raw[offset:])
	if _, err := parseNFO(out.Bytes()); err != nil {
		return nil, err
	}
	return out.Bytes(), nil
}

func readSidecar(root *os.Root, name string) ([]byte, error) {
	info, err := root.Lstat(name)
	if os.IsNotExist(err) {
		return nil, nil
	}
	if err != nil || !info.Mode().IsRegular() || info.Size() > maxNFO {
		return nil, errUnsafe
	}
	file, err := root.Open(name)
	if err != nil {
		return nil, errUnsafe
	}
	defer file.Close()
	actual, err := file.Stat()
	if err != nil || !os.SameFile(info, actual) {
		return nil, errUnsafe
	}
	b, err := io.ReadAll(io.LimitReader(file, maxNFO+1))
	if err != nil || len(b) > maxNFO {
		return nil, errUnsafe
	}
	return b, nil
}

func openMediaDir(i Item) (*os.Root, error) {
	actual, err := filepath.EvalSymlinks(i.path)
	if err != nil || actual != i.path || fileStamp(i.path) == "" {
		return nil, errUnsafe
	}
	dir, err := os.OpenRoot(filepath.Dir(i.path))
	if err != nil {
		return nil, errUnsafe
	}
	return dir, nil
}

// Use an exclusive temp file in the same directory. Link new sidecars without
// replacing a file that appeared since review. Rename edits atomically.
func saveNFO(root *os.Root, name string, old, data []byte) error {
	tmp := ".haus-" + rand.Text() + ".tmp"
	file, err := root.OpenFile(tmp, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0644)
	if err != nil {
		return errUnsafe
	}
	defer root.Remove(tmp)
	if old != nil {
		info, e := root.Lstat(name)
		if e != nil || !info.Mode().IsRegular() {
			file.Close()
			return errChanged
		}
		if info.Mode().Perm()&0222 == 0 {
			file.Close()
			return errUnsafe
		}
		err = file.Chmod(info.Mode().Perm())
	}
	if err == nil {
		_, err = file.Write(data)
	}
	if err == nil {
		err = file.Sync()
	}
	if e := file.Close(); err == nil {
		err = e
	}
	if err != nil {
		return errUnsafe
	}
	current, err := readSidecar(root, name)
	if err != nil || (old == nil) != (current == nil) || !bytes.Equal(old, current) {
		return errChanged
	}
	if old == nil {
		err = root.Link(tmp, name)
	} else {
		err = root.Rename(tmp, name)
	}
	if err != nil {
		return errors.New("Could not save NFO. Check directory permissions and filesystem support, or export instead.")
	}
	return nil
}
