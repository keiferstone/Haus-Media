package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

func providerClient() *http.Client {
	return &http.Client{Timeout: 12 * time.Second, CheckRedirect: func(req *http.Request, via []*http.Request) error {
		host := req.URL.Hostname()
		if len(via) > 4 || req.URL.Scheme != "https" || !(host == "archive.org" || strings.HasSuffix(host, ".archive.org") || host == "covers.openlibrary.org") {
			return http.ErrUseLastResponse
		}
		req.Header.Del("Authorization")
		return nil
	}}
}

// Only the metadata worker performs lookups. Neither the client nor sidecars can supply URLs.
func (m *metadata) fetch(ctx context.Context, endpoint string, limit int64) []byte {
	if ctx.Err() != nil {
		return nil
	}
	path := filepath.Join(m.dir, "web-"+hash(endpoint))
	if b, e := os.ReadFile(path); e == nil {
		return b
	}
	if pause := time.Until(m.last.Add(1100 * time.Millisecond)); pause > 0 {
		select {
		case <-ctx.Done():
			return nil
		case <-time.After(pause):
		}
	}
	m.mu.Lock()
	allowed := m.opts.Online && m.ctx == ctx && ctx.Err() == nil
	m.mu.Unlock()
	if !allowed {
		return nil
	}
	req, err := http.NewRequestWithContext(ctx, "GET", endpoint, nil)
	if err != nil {
		return nil
	}
	req.Header.Set("User-Agent", "HausMedia/0.5 (https://github.com/keiferstone/Haus-Media)")
	if req.URL.Hostname() == "api.themoviedb.org" {
		req.Header.Set("Authorization", "Bearer "+os.Getenv("HAUS_TMDB_TOKEN"))
	}
	m.last = time.Now()
	resp, err := m.client.Do(req)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	if resp.StatusCode == 429 {
		m.last = time.Now().Add(time.Minute)
	}
	if resp.StatusCode != 200 {
		return nil
	}
	b, err := io.ReadAll(io.LimitReader(resp.Body, limit+1))
	if err != nil || int64(len(b)) > limit {
		return nil
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if ctx.Err() != nil {
		return nil
	}
	_ = atomicFile(path, b)
	return b
}
func isBook(i Item) bool {
	return i.Format == "m4b" || strings.Contains(strings.ToLower(i.Category), "book")
}

var (
	yearPattern    = regexp.MustCompile(`\b(19[0-9]{2}|20[0-9]{2})\b`)
	episodePattern = regexp.MustCompile(`(?i)\bS(\d{1,2})E(\d{1,3})\b`)
	cleanPattern   = regexp.MustCompile(`(?i)[ (\[]+(?:19\d{2}|20\d{2}|\d{3,4}p|bluray|web-dl|s\d+e\d+).*\z`)
	posterPattern  = regexp.MustCompile(`^/[a-zA-Z0-9_-]+\.(jpg|png)$`)
	uuidPattern    = regexp.MustCompile(`^[a-f0-9-]{36}$`)
)

func clean(s string) string {
	s = strings.ReplaceAll(strings.ReplaceAll(s, ".", " "), "_", " ")
	return strings.Trim(tidy(cleanPattern.ReplaceAllString(s, ""), 140), " -")
}
func same(a, b string) bool { return a != "" && strings.EqualFold(tidy(a, 200), tidy(b, 200)) }
func (m *metadata) lookup(ctx context.Context, o options, i Item, r *record, queryTitle string) {
	if !o.Online || ctx.Err() != nil {
		return
	}
	title := r.Name
	if title == "" {
		title = i.FileTitle
	}
	title = clean(title)
	if queryTitle != "" {
		title = queryTitle
	}
	if title == "" {
		return
	}
	art := ""
	switch {
	case isBook(i):
		if r.Album != "" && queryTitle == "" {
			title = r.Album
		}
		q := url.Values{"title": {title}, "fields": {"title,author_name,first_publish_year,cover_i"}, "limit": {"5"}}
		if r.Artist != "" {
			q.Set("author", r.Artist)
		}
		var b struct {
			Docs []struct {
				Title   string
				Authors []string `json:"author_name"`
				Year    int      `json:"first_publish_year"`
				Cover   int      `json:"cover_i"`
			}
		}
		if json.Unmarshal(m.fetch(ctx, "https://openlibrary.org/search.json?"+q.Encode(), 2<<20), &b) != nil {
			return
		}
		for _, d := range b.Docs {
			if !same(title, d.Title) {
				continue
			}
			fill(&r.Album, d.Title)
			fill(&r.Artist, strings.Join(d.Authors, ", "))
			if d.Year > 0 {
				fill(&r.Year, fmt.Sprint(d.Year))
			}
			if d.Cover > 0 {
				art = fmt.Sprintf("https://covers.openlibrary.org/b/id/%d-M.jpg?default=false", d.Cover)
			}
			r.Source = "Open Library"
			break
		}
	case i.Audio:
		artist, album := r.Artist, r.Album
		parts := strings.Split(i.Folder, "/")
		if len(parts) >= 3 {
			fill(&artist, parts[len(parts)-2])
			fill(&album, parts[len(parts)-1])
		}
		if queryTitle != "" {
			album = queryTitle
			if a, b, ok := strings.Cut(queryTitle, " | "); ok {
				artist = a
				album = b
			}
		}
		if artist == "" || album == "" {
			return
		}
		query := fmt.Sprintf("release:%q AND artist:%q", album, artist)
		var b struct {
			Releases []struct {
				ID, Title, Date string
				Artists         []struct{ Name string } `json:"artist-credit"`
				Covers          struct{ Front bool }    `json:"cover-art-archive"`
			}
		}
		if json.Unmarshal(m.fetch(ctx, "https://musicbrainz.org/ws/2/release/?fmt=json&limit=5&query="+url.QueryEscape(query), 2<<20), &b) != nil {
			return
		}
		for _, d := range b.Releases {
			if !same(album, d.Title) || len(d.Artists) == 0 || !same(artist, d.Artists[0].Name) {
				continue
			}
			fill(&r.Album, d.Title)
			fill(&r.Artist, d.Artists[0].Name)
			fill(&r.Year, tidy(d.Date, 4))
			r.Source = "MusicBrainz"
			if d.Covers.Front && uuidPattern.MatchString(d.ID) {
				art = "https://coverartarchive.org/release/" + d.ID + "/front-500"
				break
			}
		}
	default:
		if os.Getenv("HAUS_TMDB_TOKEN") == "" {
			return
		}
		kind := "movie"
		episode := episodePattern.FindStringSubmatch(i.FileTitle)
		if len(episode) > 0 || strings.Contains(strings.ToLower(i.Category), "show") || strings.EqualFold(i.Category, "TV") {
			kind = "tv"
			if parts := strings.Split(i.Folder, "/"); len(parts) > 1 && queryTitle == "" {
				title = clean(parts[1])
			}
		}
		if title == "" {
			return
		}
		q := url.Values{"query": {title}}
		if kind == "movie" {
			if y := yearPattern.FindString(i.FileTitle); y != "" && y != title {
				q.Set("year", y)
			}
		}
		var b struct {
			Results []struct {
				ID                    int
				Title, Name, Overview string
				Poster                string `json:"poster_path"`
				Release               string `json:"release_date"`
				Air                   string `json:"first_air_date"`
			}
		}
		if json.Unmarshal(m.fetch(ctx, "https://api.themoviedb.org/3/search/"+kind+"?"+q.Encode(), 2<<20), &b) != nil {
			return
		}
		for _, d := range b.Results {
			if kind == "tv" {
				d.Title = d.Name
				d.Release = d.Air
			}
			if !same(d.Title, title) {
				continue
			}
			if kind == "movie" {
				if queryTitle != "" {
					r.Name = d.Title
				} else {
					fill(&r.Name, d.Title)
				}
			} else {
				fill(&r.Album, d.Name)
				if len(episode) > 0 {
					var ep struct {
						Name, Overview string
						Still          string `json:"still_path"`
					}
					endpoint := fmt.Sprintf("https://api.themoviedb.org/3/tv/%d/season/%s/episode/%s", d.ID, episode[1], episode[2])
					if json.Unmarshal(m.fetch(ctx, endpoint, 2<<20), &ep) == nil && ep.Name != "" {
						fill(&r.Name, episode[0]+" · "+ep.Name)
						d.Overview = ep.Overview
						if posterPattern.MatchString(ep.Still) {
							d.Poster = ep.Still
						}
					}
				}
			}
			fill(&r.Year, tidy(d.Release, 4))
			if r.Overview == "" {
				r.Overview = tidy(d.Overview, 600)
			}
			if posterPattern.MatchString(d.Poster) {
				art = "https://image.tmdb.org/t/p/w500" + d.Poster
			}
			r.Source = "TMDB"
			break
		}
	}
	if o.Downloads && art != "" && r.Art == "" {
		if b := m.fetch(ctx, art, 8<<20); len(b) > 0 {
			r.Art = m.thumbnail(ctx, "pipe:0", "", bytes.NewReader(b))
		}
	}
}
