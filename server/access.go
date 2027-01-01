package main

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"maps"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"golang.org/x/crypto/argon2"
)

type device struct {
	Name    string
	Address string
	Seen    time.Time
}
type policy struct {
	Salt, Verifier       []byte
	AllLANDevicesAllowed bool `json:"Open"` // Preserve the existing on-disk setting.
	Devices              map[string]device
}
type access struct {
	sync.Mutex
	file            string
	policy          policy
	pending, guests map[string]device
	denied          map[string]time.Time
	sessions        map[string]time.Time
	attempts        int
	reset           time.Time
	networks        []*net.IPNet
}

func loadAccess(file string) (*access, error) {
	a := &access{
		file:    file + ".access.json",
		pending: map[string]device{}, guests: map[string]device{},
		denied: map[string]time.Time{}, sessions: map[string]time.Time{},
	}
	addresses, err := net.InterfaceAddrs()
	if err != nil {
		return nil, err
	}
	for _, addr := range addresses {
		if network, ok := addr.(*net.IPNet); ok && network.IP.IsPrivate() {
			a.networks = append(a.networks, network)
		}
	}
	data, err := os.ReadFile(a.file)
	if os.IsNotExist(err) {
		a.policy.Devices = map[string]device{}
		return a, nil
	}
	if err != nil {
		return nil, err
	}
	if err = json.Unmarshal(data, &a.policy); err != nil || len(a.policy.Salt) != 16 || len(a.policy.Verifier) != 32 || a.policy.Devices == nil {
		return nil, errors.New("invalid dashboard access file")
	}
	return a, nil
}

// Commit policy changes only once the replacement file is safely written.
func (a *access) save(next policy) error {
	f, err := os.CreateTemp(filepath.Dir(a.file), ".haus-access-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	err = json.NewEncoder(f).Encode(next)
	if err == nil {
		err = f.Sync()
	}
	closeErr := f.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	if err = os.Rename(f.Name(), a.file); err != nil {
		return err
	}
	a.policy = next
	return nil
}

func (a *access) local(remote string) bool {
	ip := net.ParseIP(remote)
	if ip.IsLoopback() {
		return true
	}
	if !ip.IsPrivate() {
		return false
	}
	for _, network := range a.networks {
		if network.Contains(ip) {
			return true
		}
	}
	return false
}

func (a *access) login(password string, create bool) (string, int) {
	if create != (a.policy.Verifier == nil) {
		return "", 409
	}
	if utf8.RuneCountInString(password) < 12 || len(password) > 256 {
		return "", 400
	}
	now := time.Now()
	if !now.Before(a.reset) {
		a.attempts = 0
		a.reset = now.Add(time.Minute)
	}
	if a.attempts >= 5 {
		return "", 429
	}
	a.attempts++
	next := a.policy
	if create {
		next.Salt = make([]byte, 16)
		if _, err := rand.Read(next.Salt); err != nil {
			return "", 500
		}
	}
	digest := argon2.IDKey([]byte(password), next.Salt, 2, 19*1024, 1, 32)
	var secret [32]byte
	if _, err := rand.Read(secret[:]); err != nil {
		return "", 500
	}
	if create {
		next.Verifier = digest
		if a.save(next) != nil {
			return "", 500
		}
	} else if subtle.ConstantTimeCompare(next.Verifier, digest) != 1 {
		return "", 401
	}
	a.attempts = 0
	if len(a.sessions) >= 32 {
		clear(a.sessions)
	}
	token := hex.EncodeToString(secret[:])
	a.sessions[hash(token)] = now.Add(30 * 24 * time.Hour)
	return token, 200
}

func (a *access) expire(now time.Time) {
	for id, d := range a.pending {
		if now.Sub(d.Seen) > 5*time.Minute {
			delete(a.pending, id)
		}
	}
	for id, t := range a.denied {
		if !now.Before(t) {
			delete(a.denied, id)
		}
	}
	for id, t := range a.sessions {
		if !now.Before(t) {
			delete(a.sessions, id)
		}
	}
	for id, d := range a.guests {
		if now.Sub(d.Seen) > 24*time.Hour {
			delete(a.guests, id)
		}
	}
}

func (a *access) change(action, id string) int {
	next := a.policy
	next.Devices = maps.Clone(next.Devices)
	switch action {
	case "allow-all-lan-devices":
		next.AllLANDevicesAllowed = true
	case "restrict":
		next.AllLANDevicesAllowed = false
	case "approve", "deny":
		d, ok := a.pending[id]
		if !ok {
			return 409
		}
		if action == "deny" {
			delete(a.pending, id)
			a.denied[id] = time.Now().Add(5 * time.Minute)
			return 200
		}
		next.Devices[id] = d
	case "revoke":
		if _, ok := next.Devices[id]; !ok {
			return 409
		}
		delete(next.Devices, id)
	default:
		return 404
	}
	if a.save(next) != nil {
		return 500
	}
	delete(a.pending, id)
	if action == "revoke" {
		a.denied[id] = time.Now().Add(5 * time.Minute)
	}
	if !next.AllLANDevicesAllowed {
		clear(a.guests)
	}
	return 200
}

func (a *access) connect(w http.ResponseWriter, r *http.Request, remote string) {
	var body struct {
		Name, Token string
		Cancel      bool
	}
	if r.Method != "POST" || r.Header.Get("Origin") != "" || r.Header.Get("Content-Type") != "application/json" ||
		json.NewDecoder(http.MaxBytesReader(w, r.Body, 1024)).Decode(&body) != nil || !validToken(body.Token) || len(body.Name) > 120 || strings.TrimSpace(body.Name) == "" {
		w.WriteHeader(400)
		return
	}
	a.requestAccess(w, remote, body.Name, body.Token, body.Cancel)
}

func (a *access) requestAccess(w http.ResponseWriter, remote, name, token string, cancel bool) {
	id := hash(token)
	a.Lock()
	defer a.Unlock()
	now := time.Now()
	a.expire(now)
	state := "pending"
	d := device{name, remote, now}
	switch {
	case cancel:
		delete(a.pending, id)
		state = "cancelled"
	case a.policy.Verifier == nil:
		state = "setup"
	case !a.denied[id].IsZero():
		state = "denied"
	case a.policy.Devices[id].Name != "":
		state = "allowed"
	case a.policy.AllLANDevicesAllowed:
		if len(a.guests) >= 256 && a.guests[id].Name == "" {
			w.WriteHeader(429)
			return
		}
		a.guests[id] = d
		delete(a.pending, id)
		state = "allowed"
	case a.pending[id].Name != "": // Polling never extends the approval window.
	case len(a.pending) >= 32:
		w.WriteHeader(429)
		return
	default:
		a.pending[id] = d
	}
	json.NewEncoder(w).Encode(map[string]string{"state": state})
}

func validToken(token string) bool {
	if len(token) != 64 {
		return false
	}
	_, err := hex.DecodeString(token)
	return err == nil
}

func (a *access) authorized(token, remote string) bool {
	if !validToken(token) {
		return false
	}
	id := hash(token)
	a.Lock()
	defer a.Unlock()
	devices := a.policy.Devices
	d, ok := devices[id]
	if !ok && a.policy.AllLANDevicesAllowed {
		devices = a.guests
		d, ok = devices[id]
		if time.Since(d.Seen) > 24*time.Hour {
			ok = false
		}
	}
	if !ok {
		return false
	}
	d.Seen = time.Now()
	d.Address = remote
	devices[id] = d
	return true
}

func (a *access) handler(l *Library, name string) http.Handler {
	media := l.routes()
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
		remote, _, err := net.SplitHostPort(r.RemoteAddr)
		if err != nil || !a.local(remote) {
			w.WriteHeader(403)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		switch {
		case r.URL.Path == "/connect":
			a.connect(w, r, remote)
		case strings.HasPrefix(r.URL.Path, "/device/"):
			token, _, ok := strings.Cut(strings.TrimPrefix(r.URL.Path, "/device/"), "/")
			if !ok || !a.authorized(token, remote) {
				w.WriteHeader(403)
				return
			}
			http.StripPrefix("/device/"+token, media).ServeHTTP(w, r)
		default:
			a.dashboard(w, r, l, name, remote, media)
		}
	})
}
