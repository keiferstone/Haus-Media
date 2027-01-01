package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"testing"
)

func TestBrowseKindAvailableWithoutMetadata(t *testing.T) {
	i := Item{FileTitle: "S02E03", path: filepath.Join("Shows", "S02E03.mkv")}
	i.resolve(metadataRecord{}, false)
	data, err := json.Marshal(i)
	if err != nil {
		t.Fatal(err)
	}
	var result struct{ Kind string }
	if err := json.Unmarshal(data, &result); err != nil || result.Kind != "episodedetails" {
		t.Fatalf("episode kind was not exposed: %s (%v)", data, err)
	}
}

func TestManagerLocalPriority(t *testing.T) {
	dir, _ := filepath.EvalSymlinks(t.TempDir())
	for name, data := range map[string]string{"01 - Lake.flac": "media", "01 - Lake.nfo": "<song><title>Lake</title></song>", "album.nfo": "<album><title>Earth</title><artist>Band</artist></album>"} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte(data), 0600); err != nil {
			t.Fatal(err)
		}
	}
	i := Item{path: filepath.Join(dir, "01 - Lake.flac"), FileTitle: "01 - Lake", Folder: "Music/Band/Earth", Audio: true}
	tags := metadataRecord{Name: "Wrong", MetadataDetails: MetadataDetails{Album: "Other", Genre: "Folk"}}
	i.report, _ = inspect(i, tags)
	i.resolve(tags, true)
	if i.Title != "Lake" || i.Artist != "Band" || i.Genre != "Folk" || i.Album != "Earth" || i.Track != "1" || len(i.report.Conflicts) != 2 {
		t.Fatal(i)
	}
}

func TestManagerSeasonFolder(t *testing.T) {
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	season := filepath.Join(root, "Season 02")
	if err = os.Mkdir(season, 0700); err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(season, "S02E03.Pilot.mp4")
	if err = os.WriteFile(path, []byte("fixture"), 0600); err != nil {
		t.Fatal(err)
	}
	if err = os.WriteFile(filepath.Join(root, "tvshow.nfo"), []byte("<tvshow><title>Ridge</title><year>2009</year><plot>Series description</plot></tvshow>"), 0600); err != nil {
		t.Fatal(err)
	}
	i := Item{mediaRoot: root, path: path, FileTitle: "S02E03.Pilot", Folder: "Season 02"}
	v, _ := inspect(i, metadataRecord{})
	if v.Values["showtitle"] != "Ridge" || v.Values["year"] != "" || v.Values["plot"] != "" || v.Suggested["title"].Value != "Pilot" {
		t.Fatalf("wrong episode metadata: %v %v", v.Values, v.Suggested)
	}
	i.mediaRoot = season
	v, _ = inspect(i, metadataRecord{})
	if v.Values["showtitle"] != "" {
		t.Fatal("read series metadata outside library root")
	}
}

func TestManagerSingleRootFolderSuggestions(t *testing.T) {
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	files := map[string]string{
		filepath.Join("Band", "Album", "01 - Dawn.flac"):        "audio",
		filepath.Join("Ridge", "Season 02", "S02E03.Pilot.mkv"): "video",
	}
	for name, content := range files {
		path := filepath.Join(root, name)
		if err := os.MkdirAll(filepath.Dir(path), 0700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte(content), 0600); err != nil {
			t.Fatal(err)
		}
	}
	l := &Library{}
	if err := l.scan([]string{root}); err != nil {
		t.Fatal(err)
	}
	for _, item := range l.items {
		review, _ := inspect(item, metadataRecord{})
		switch item.Format {
		case "flac":
			if review.Suggested["artist"].Value != "Band" || review.Suggested["album"].Value != "Album" {
				t.Fatalf("audio folder suggestions: %v", review.Suggested)
			}
		case "mkv":
			if review.Suggested["showtitle"].Value != "Ridge" {
				t.Fatalf("episode folder suggestions: %v", review.Suggested)
			}
		default:
			t.Fatalf("unexpected media format: %s", item.Format)
		}
	}
}

func TestExistingNFOCorrectionSuggestions(t *testing.T) {
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "Atlas.2022.1080p.mp4")
	if err := os.WriteFile(path, []byte("video"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "Atlas.2022.1080p.nfo"), []byte("<movie><title>Wrong Title</title><year>2018</year></movie>"), 0600); err != nil {
		t.Fatal(err)
	}
	i := Item{path: path, mediaRoot: dir, FileTitle: "Atlas.2022.1080p"}
	v, _ := inspect(i, metadataRecord{})
	if v.Values["title"] != "Wrong Title" || v.Values["year"] != "2018" {
		t.Fatalf("existing NFO values were not preserved: %v", v.Values)
	}
	if v.Suggested["title"].Value != "Atlas" || v.Suggested["year"].Value != "2022" || !slices.Contains(v.Issues, "NFO mismatch") {
		t.Fatalf("missing NFO correction suggestions: %v %v", v.Suggested, v.Issues)
	}
	i.report = v
	i.resolve(metadataRecord{}, true)
	if i.Title != "Wrong Title" {
		t.Fatalf("suggestion changed the active metadata before approval: %s", i.Title)
	}
}

func TestExistingNFOUsesUnambiguousMetadataAlternative(t *testing.T) {
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "Clip.mp4")
	if err := os.WriteFile(path, []byte("video"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "Clip.nfo"), []byte("<movie><title>Wrong</title></movie>"), 0600); err != nil {
		t.Fatal(err)
	}
	i := Item{path: path, mediaRoot: dir, FileTitle: "Clip"}
	tags := metadataRecord{Name: "Embedded title"}
	v, _ := inspect(i, tags)
	if got := v.Suggested["title"]; got.Value != "Embedded title" || got.Confidence != "Medium" {
		t.Fatalf("unexpected correction suggestion: %+v", got)
	}
}

func TestExistingNFOCorrectionCanBePreviewed(t *testing.T) {
	dir, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "Atlas.2022.1080p.mp4")
	nfoPath := filepath.Join(dir, "Atlas.2022.1080p.nfo")
	original := "<movie><title>Wrong Title</title><year>2018</year></movie>"
	if err := os.WriteFile(path, []byte("video"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(nfoPath, []byte(original), 0600); err != nil {
		t.Fatal(err)
	}
	item := Item{ID: "film", path: path, mediaRoot: dir, FileTitle: "Atlas.2022.1080p"}
	item.report, _ = inspect(item, metadataRecord{})
	l := &Library{items: map[string]Item{item.ID: item}}
	result, err := l.prepare(managerPatch{ID: item.ID, Revision: item.report.Revision, Changes: fields{"title": item.report.Suggested["title"].Value, "year": item.report.Suggested["year"].Value}}, false)
	if err != nil {
		t.Fatal(err)
	}
	if result.Created || result.Before["title"] != "Wrong Title" || result.After["title"] != "Atlas" || result.After["year"] != "2022" {
		t.Fatalf("unexpected correction preview: %+v", result)
	}
	if raw, err := os.ReadFile(nfoPath); err != nil || string(raw) != original {
		t.Fatalf("preview changed the NFO: %s (%v)", raw, err)
	}
}
