package main

import (
	"bytes"
	"errors"
	"fmt"
	"slices"
	"strings"
)

type managerPatch struct {
	ID, Revision string
	Changes      fields
}
type managerRequest struct {
	Search, Filter, Kind string
	Page                 int
	Edits                []managerPatch
}
type managerResults struct {
	Total, Ready, Flagged, Fixable, Blocked, Existing, Matches, Eligible, Page, Processed int
	Busy, Write, Enabled                                                                  bool
	ScanError                                                                             string
	Rows                                                                                  []*review
}

func (l *Library) reviews(req managerRequest) managerResults {
	return l.matchReviews(req, nil)
}

// A selection freezes the matching IDs and revisions at click time. Keep full
// metadata paginated even when selecting the entire library.
type managerSelection struct {
	ID, Revision, File, Folder, Target string
	Exists                             bool
	Suggested                          map[string]suggestion
}

func (l *Library) matchReviews(req managerRequest, selection *[]managerSelection) managerResults {
	m := l.meta
	m.mu.Lock()
	res := managerResults{Write: l.writeNFO, Enabled: m.opts.Embedded, Busy: m.busy || len(m.pending) > 0 || m.scan.running.Load(), Processed: m.done}
	m.mu.Unlock()
	if m.scan.failed.Load() {
		res.ScanError = "Could not scan one or more media folders. Check server permissions."
	}
	l.RLock()
	res.Total = len(l.items)
	all := make([]*review, 0, res.Total)
	for _, i := range l.items {
		if i.report != nil {
			all = append(all, i.report)
		}
	}
	l.RUnlock()
	res.Ready = len(all)
	q := strings.ToLower(strings.TrimSpace(req.Search))
	filtered := all[:0]
	for _, v := range all {
		flagged, fixable, blocked := len(v.Issues) > 0, len(v.Suggested) > 0, v.Problem != ""
		if flagged {
			res.Flagged++
		}
		if fixable {
			res.Fixable++
		}
		if blocked {
			res.Blocked++
		}
		if v.Exists {
			res.Existing++
		}
		if req.Kind != "" && req.Kind != v.Kind {
			continue
		}
		switch req.Filter {
		case "issues":
			if !flagged {
				continue
			}
		case "fixable":
			if !fixable {
				continue
			}
		case "blocked":
			if !blocked {
				continue
			}
		case "existing":
			if !v.Exists {
				continue
			}
		case "":
		default:
			if !slices.Contains(v.Issues, req.Filter) {
				continue
			}
		}
		if q != "" && !strings.Contains(strings.ToLower(strings.Join([]string{v.File, v.Folder, v.Values["title"], v.Values["artist"], v.Values["album"], v.Values["showtitle"], v.Suggested["title"].Value}, " ")), q) {
			continue
		}
		if !blocked {
			res.Eligible++
		}
		filtered = append(filtered, v)
	}
	slices.SortFunc(filtered, func(a, b *review) int {
		if d := strings.Compare(a.Folder, b.Folder); d != 0 {
			return d
		}
		if d := strings.Compare(a.File, b.File); d != 0 {
			return d
		}
		return strings.Compare(a.ID, b.ID)
	})
	res.Matches = len(filtered)
	if selection != nil {
		for _, v := range filtered {
			if v.Problem == "" {
				*selection = append(*selection, managerSelection{v.ID, v.Revision, v.File, v.Folder, v.Target, v.Exists, v.Suggested})
			}
		}
	}
	res.Page = max(0, min(req.Page, (len(filtered)-1)/managerPageSize))
	start := res.Page * managerPageSize
	res.Rows = filtered[start:min(start+managerPageSize, len(filtered))]
	return res
}

const managerPageSize = 25

type managerChangeResult struct {
	ID, Name, Error string
	Before, After   fields
	Created         bool
	data            []byte
}

func (l *Library) prepare(p managerPatch, write bool) (managerChangeResult, error) {
	result := managerChangeResult{ID: p.ID}
	l.RLock()
	i, ok := l.items[p.ID]
	l.RUnlock()
	if !ok || i.report == nil || i.report.Revision != p.Revision {
		return result, errChanged
	}
	v, doc := inspect(i, i.report.tags)
	if v.Problem != "" {
		return result, errors.New(v.Problem)
	}
	if v.Revision != p.Revision {
		return result, errChanged
	}
	result.Name = v.Target
	result.Created = doc == nil
	var old []byte
	if doc == nil {
		doc, _ = parseNFO([]byte(fmt.Sprintf("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<%s>\n</%s>\n", v.Kind, v.Kind)))
	} else {
		old = doc.raw
	}
	changes := fields{}
	if result.Created {
		for k, val := range v.Values {
			// Do not duplicate fields inherited from shared album or series files.
			if v.Sources[k] == "Embedded" {
				if k == "track" {
					val, _, _ = strings.Cut(val, "/")
				}
				if !validNumber(k, val) {
					continue
				}
				changes[k] = val
			}
		}
		if v.Values["title"] == "" {
			changes["title"] = tidy(i.FileTitle, 200)
		} else {
			changes["title"] = v.Values["title"]
		}
	}
	for k, val := range p.Changes {
		if !slices.Contains(v.Fields, k) {
			return result, errors.New("Unexpected field for this media type.")
		}
		changes[k] = strings.TrimSpace(val)
	}
	result.Before = fields{}
	for k := range changes {
		result.Before[k] = v.Values[k]
	}
	result.After = changes
	data, err := doc.render(changes)
	if err != nil {
		return result, err
	}
	result.data = data
	if !write {
		return result, nil
	}
	if bytes.Equal(old, data) {
		return result, errors.New("No changes to write.")
	}
	root, err := openMediaDir(i)
	if err != nil {
		return result, err
	}
	defer root.Close()
	if err := saveNFO(root, v.Target, old, data); err != nil {
		return result, err
	}
	// Reuse cached tags and artwork. Only the affected title needs resolving.
	i.report, _ = inspect(i, v.tags)
	i.resolve(v.tags, true)
	l.Lock()
	if current, ok := l.items[i.ID]; ok && current.report != nil && current.report.Revision == p.Revision {
		l.items[i.ID] = i
	}
	l.Unlock()
	return result, nil
}
