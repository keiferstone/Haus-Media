package main

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
)

type suggestion struct{ Value, Confidence string }
type review struct {
	ID, File, Folder, Kind, Target, Revision, Problem string
	Exists                                            bool
	Fields                                            []string
	Values, Sources, Conflicts                        fields
	Suggested                                         map[string]suggestion
	alternatives                                      map[string]map[string]string
	confirmed                                         []string
	Issues, Locked                                    []string
	tags                                              metadataRecord
	fingerprint                                       string
	generation                                        uint64
}

var (
	episodeRE     = regexp.MustCompile(`(?i)\bS([0-9]{1,2})E([0-9]{1,3})\b`)
	yearRE        = regexp.MustCompile(`\b(19[0-9]{2}|20[0-9]{2})\b`)
	trackRE       = regexp.MustCompile(`^([0-9]{1,3})[ ._-]+(.+)$`)
	releaseRE     = regexp.MustCompile(`(?i)\b(480p|720p|1080p|2160p|4k|bluray|web-dl|webrip|x26[45]|h26[45])\b.*$`)
	discRE        = regexp.MustCompile(`(?i)^(disc|disk|cd)[ ._-]*[0-9]+$`)
	trackNumberRE = regexp.MustCompile(`^([0-9]+)(?:\s*/\s*[0-9]+)?$`)
	seasonRE      = regexp.MustCompile(`(?i)^(season[ ._-]*[0-9]+|specials)$`)
)

func cleanName(s string) string {
	return tidy(strings.Trim(strings.NewReplacer(".", " ", "_", " ").Replace(s), " -[]()"), 200)
}
func sidecarName(i Item) string {
	name := filepath.Base(i.path)
	return strings.TrimSuffix(name, filepath.Ext(name)) + ".nfo"
}
func kindOf(i Item) string {
	if i.Audio {
		return "song"
	}
	if episodeRE.MatchString(cleanName(i.FileTitle)) || seasonRE.MatchString(filepath.Base(filepath.Dir(i.path))) {
		return "episodedetails"
	}
	return "movie"
}
func keysFor(kind string) []string {
	switch kind {
	case "song":
		return []string{"title", "artist", "album", "track", "year", "genre", "plot"}
	case "episodedetails":
		return []string{"title", "showtitle", "season", "episode", "year", "genre", "director", "plot"}
	default:
		return []string{"title", "year", "genre", "director", "plot"}
	}
}
func (v *review) issue(s string) {
	if !slices.Contains(v.Issues, s) {
		v.Issues = append(v.Issues, s)
	}
}

// Compare track numbers independently of zero padding and optional track totals.
// Keep malformed values visible for manual review.
func normalizeTrack(value string) string {
	match := trackNumberRE.FindStringSubmatch(value)
	if match == nil {
		return value
	}
	n, err := strconv.Atoi(match[1])
	if err != nil {
		return value
	}
	return strconv.Itoa(n)
}

func (v *review) suggest(key, value, confidence string) {
	value = tidy(value, fieldLimit(key))
	if value == "" || !validNumber(key, value) || slices.Contains(v.Locked, key) || slices.Contains(v.confirmed, key) {
		return
	}
	if v.Values[key] != "" {
		if v.Sources[key] != "NFO" || strings.EqualFold(v.Values[key], value) {
			return
		}
		v.issue("NFO mismatch")
	}
	if current, ok := v.Suggested[key]; ok && confidenceRank(current.Confidence) >= confidenceRank(confidence) {
		return
	}
	v.Suggested[key] = suggestion{value, confidence}
}

func confidenceRank(confidence string) int {
	if confidence == "High" {
		return 2
	}
	return 1
}

func (v *review) infer(i Item) {
	for key, candidates := range v.alternatives {
		if len(candidates) == 1 {
			for _, value := range candidates {
				v.suggest(key, value, "Medium")
			}
		}
	}
	name := cleanName(releaseRE.ReplaceAllString(cleanName(i.FileTitle), ""))
	folders := folderParts(i)
	if v.Kind == "song" && len(folders) > 0 && discRE.MatchString(folders[len(folders)-1]) {
		folders = folders[:len(folders)-1]
	}
	parent := ""
	if len(folders) > 0 {
		parent = folders[len(folders)-1]
	}
	if v.Kind == "song" {
		if match := trackRE.FindStringSubmatch(name); match != nil {
			n, _ := strconv.Atoi(match[1])
			v.suggest("track", strconv.Itoa(n), "High")
			name = cleanName(match[2])
		}
		if len(folders) >= 1 {
			v.suggest("album", cleanName(parent), "Medium")
		}
		if len(folders) >= 2 {
			v.suggest("artist", cleanName(folders[len(folders)-2]), "Medium")
		}
	} else if v.Kind == "episodedetails" {
		if match := episodeRE.FindStringSubmatchIndex(name); match != nil {
			for idx, k := range []string{"season", "episode"} {
				n, _ := strconv.Atoi(name[match[2+idx*2]:match[3+idx*2]])
				v.suggest(k, strconv.Itoa(n), "High")
			}
			v.suggest("showtitle", cleanName(name[:match[0]]), "High")
			name = cleanName(name[match[1]:])
		}
		if seasonRE.MatchString(parent) {
			parent = ""
			if len(folders) > 1 {
				parent = folders[len(folders)-2]
			}
		}
		if parent != "" && (i.mediaRoot != "" || parent != i.Category) {
			v.suggest("showtitle", cleanName(parent), "Medium")
		}
	} else {
		if at := yearRE.FindAllStringIndex(name, -1); len(at) > 0 && at[len(at)-1][0] > 0 {
			pos := at[len(at)-1]
			v.suggest("year", name[pos[0]:pos[1]], "High")
			name = cleanName(name[:pos[0]] + " " + name[pos[1]:])
		} else {
			v.suggest("year", yearRE.FindString(parent), "Medium")
		}
	}
	v.suggest("title", name, "Medium")
	for _, k := range v.Fields {
		if v.Values[k] == "" && !slices.Contains(v.Locked, k) && k != "genre" && k != "plot" && k != "director" {
			v.issue("Missing " + k)
		}
	}
	if i.Art == "" {
		v.issue("Missing artwork")
	}
	if len(v.Conflicts) > 0 {
		v.issue("Conflicting tags")
	}
	if len(v.Locked) > 0 {
		v.issue("Complex fields")
	}
	if v.Problem != "" {
		v.issue("Check NFO")
		clear(v.Suggested)
	}
}

func folderParts(i Item) []string {
	folder := i.Folder
	if i.mediaRoot != "" {
		if relative, err := filepath.Rel(i.mediaRoot, filepath.Dir(i.path)); err == nil {
			folder = filepath.ToSlash(relative)
		}
	}
	if folder == "" || folder == "." {
		return nil
	}
	return strings.Split(folder, "/")
}

func sharedFiles(i Item, kind string) []string {
	dir := filepath.Dir(i.path)
	canReadParent := i.mediaRoot != "" && dir != i.mediaRoot
	switch kind {
	case "song":
		if canReadParent && discRE.MatchString(filepath.Base(dir)) {
			return []string{"album.nfo", "../album.nfo"}
		}
		return []string{"album.nfo"}
	case "episodedetails":
		if canReadParent && seasonRE.MatchString(filepath.Base(dir)) {
			return []string{"tvshow.nfo", "../tvshow.nfo"}
		}
		return []string{"tvshow.nfo"}
	default:
		return []string{"movie.nfo"}
	}
}

func fingerprint(i Item, kind string) string {
	dir := filepath.Dir(i.path)
	parts := []string{fileStamp(i.path), fileStamp(filepath.Join(dir, sidecarName(i))), fmt.Sprint(i.ambiguous)}
	for _, name := range sharedFiles(i, kind) {
		parts = append(parts, fileStamp(filepath.Join(dir, name)))
	}
	return strings.Join(parts, "|")
}

func inspect(i Item, tags metadataRecord) (*review, *document) {
	kind := kindOf(i)
	v := &review{ID: i.ID, File: filepath.Base(i.path), Folder: i.Folder, Target: sidecarName(i), Kind: kind, Fields: keysFor(kind), tags: tags,
		Values: fields{}, Sources: fields{}, Conflicts: fields{}, Suggested: map[string]suggestion{}, alternatives: map[string]map[string]string{}, fingerprint: fingerprint(i, kind)}
	var doc *document
	dir, err := openMediaDir(i)
	if err != nil {
		v.Problem = err.Error()
		v.issue("Check NFO")
		return v, nil
	}
	defer dir.Close()
	raw, err := readSidecar(dir, v.Target)
	v.Exists = raw != nil
	digest := hash(string(raw))
	if err == nil && raw != nil {
		doc, err = parseNFO(raw)
		if err == nil {
			if i.Audio && doc.root == "song" || !i.Audio && (doc.root == "movie" || doc.root == "episodedetails") {
				v.Kind = doc.root
				v.Fields = keysFor(v.Kind)
			} else {
				err = errXML
				doc = nil
			}
		}
	}
	if err != nil {
		v.Problem = err.Error()
	}
	if i.ambiguous || slices.Contains([]string{"album.nfo", "artist.nfo", "tvshow.nfo", "season.nfo", "movie.nfo"}, strings.ToLower(v.Target)) {
		v.Problem = "Shared or ambiguous filename. Resolve it in the media folder first."
	}
	apply := func(f fields, source string) {
		for _, k := range v.Fields {
			val := strings.TrimSpace(f[k])
			if k == "track" {
				val = normalizeTrack(val)
			}
			if val == "" {
				continue
			}
			if limit := fieldLimit(k); len([]rune(val)) > limit {
				val = tidy(val, limit)
			}
			if v.Values[k] == "" {
				v.Values[k] = val
				v.Sources[k] = source
			} else if strings.EqualFold(val, v.Values[k]) {
				// An independent source confirms this field, even if another disagrees.
				if v.Sources[k] == "NFO" {
					v.confirmed = append(v.confirmed, k)
				}
			} else {
				conflict := source + " · " + val
				if v.Conflicts[k] != "" {
					v.Conflicts[k] += "; "
				}
				v.Conflicts[k] += conflict
				if v.Sources[k] == "NFO" {
					if v.alternatives[k] == nil {
						v.alternatives[k] = map[string]string{}
					}
					v.alternatives[k][strings.ToLower(val)] = val
				}
			}
		}
	}
	if doc != nil {
		for _, k := range v.Fields {
			limit := fieldLimit(k)
			if doc.slots[k].locked || len([]rune(doc.values[k])) > limit {
				v.Locked = append(v.Locked, k)
			}
		}
		apply(doc.values, "NFO")
	}
	for _, name := range sharedFiles(i, v.Kind) {
		if strings.EqualFold(name, v.Target) {
			continue
		}
		var b []byte
		var e error
		if strings.HasPrefix(name, "../") {
			parent, openErr := os.OpenRoot(filepath.Dir(filepath.Dir(i.path)))
			if openErr != nil {
				v.issue("Check shared NFO")
				continue
			}
			b, e = readSidecar(parent, filepath.Base(name))
			parent.Close()
		} else {
			b, e = readSidecar(dir, name)
		}
		name = filepath.Base(name)
		digest += hash(string(b))
		if b == nil && e == nil {
			continue
		}
		shared, e2 := parseNFO(b)
		if e != nil || e2 != nil || shared.root != strings.TrimSuffix(name, ".nfo") {
			v.issue("Check shared NFO")
			continue
		}
		values := shared.values
		if name == "album.nfo" {
			values = fields{"album": values["title"], "artist": values["artist"], "year": values["year"], "genre": values["genre"]}
		}
		if name == "tvshow.nfo" {
			values = fields{"showtitle": values["title"], "genre": values["genre"]}
		}
		apply(values, name)
	}
	apply(fields{"title": tags.Name, "year": tags.Year, "genre": tags.Genre, "album": tags.Album, "artist": tags.Artist, "track": tags.Track}, "Embedded")
	v.infer(i)
	payload, _ := json.Marshal(v)
	v.Revision = hash(string(payload) + digest + v.fingerprint + tags.Stamp)
	return v, doc
}

func (i *Item) resolve(tags metadataRecord, enabled bool) {
	i.MetadataDetails = tags.MetadataDetails
	i.Kind = kindOf(*i)
	i.Title = i.FileTitle
	if tags.Name != "" {
		i.Title = tags.Name
	}
	if !enabled || i.report == nil {
		return
	}
	v := i.report
	i.Kind = v.Kind
	val := func(k string) string {
		if v.Values[k] != "" {
			return v.Values[k]
		}
		return v.Suggested[k].Value
	}
	if val("title") != "" {
		i.Title = val("title")
	}
	i.Artist, i.Album, i.Track = val("artist"), val("album"), val("track")
	i.Year, i.Genre, i.Overview = val("year"), val("genre"), val("plot")
	i.ShowTitle, i.Season, i.Episode, i.Director = val("showtitle"), val("season"), val("episode"), val("director")
}
