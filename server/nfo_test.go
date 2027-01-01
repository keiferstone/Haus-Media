package main

import (
	"bytes"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestEditNFOKeepsUnknownXML(t *testing.T) {
	original := `<?xml version="1.0"?><movie custom="keep"><title lang="en">Old</title><!-- note --><genre>A</genre><genre>B</genre><studio><name>Sample</name></studio><plot><![CDATA[A & B]]></plot></movie>`
	doc, err := parseNFO([]byte(original))
	if err != nil {
		t.Fatal(err)
	}
	if doc.values["plot"] != "A & B" {
		t.Fatal(doc.values)
	}
	if _, err := doc.render(fields{"genre": "C"}); err == nil {
		t.Fatal("flattened repeated genre")
	}
	data, err := doc.render(fields{"title": "New & <film>", "year": "2019"})
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Contains(data, []byte(strings.Replace(strings.TrimSuffix(original, "</movie>"), "Old", "New &amp; &lt;film&gt;", 1))) {
		t.Fatal(string(data))
	}
	updated, err := parseNFO(data)
	if err != nil || updated.values["title"] != "New & <film>" || updated.values["year"] != "2019" {
		t.Fatal(string(data))
	}
	for _, bad := range []string{"<movie>", "<song></movie>", "<movie></movie><song></song>", "<!DOCTYPE movie><movie></movie>", strings.Repeat("a", maxNFO+1)} {
		if _, err := parseNFO([]byte(bad)); err == nil {
			t.Fatal("accepted malformed input")
		}
	}
}

func TestSidecarSymlink(t *testing.T) {
	root := t.TempDir()
	target := filepath.Join(t.TempDir(), "outside.nfo")
	if err := os.WriteFile(target, []byte("<movie></movie>"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(target, filepath.Join(root, "clip.nfo")); err != nil {
		t.Skip(err)
	}
	dir, err := os.OpenRoot(root)
	if err != nil {
		t.Fatal(err)
	}
	defer dir.Close()
	if _, err := readSidecar(dir, "clip.nfo"); err == nil {
		t.Fatal("followed symlink")
	}
	if err := saveNFO(dir, "clip.nfo", nil, []byte("change")); err == nil {
		t.Fatal("replaced symlink")
	}
}
