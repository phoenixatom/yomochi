package main

import (
	"context"
	"errors"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/phoenixatom/yomochi/internal/mdns"
	"github.com/phoenixatom/yomochi/internal/remote"
)

// How often to look in the mailbox while the Kobo is awake and online.
const mailboxInterval = 2 * time.Minute

// remoteState is what's known about sending from anywhere (docs/remote.md).
type remoteState struct {
	check chan struct{} // look in the mailbox now

	mu     sync.Mutex
	last   time.Time // last successful look
	err    string    // why the last look failed, or ""
	failed map[string]int
}

func linkPath(stateDir string) string { return filepath.Join(stateDir, "link") }

// readLink returns the link code, or "" when remote sending is off.
func readLink(stateDir string) string {
	b, err := os.ReadFile(linkPath(stateDir))
	if err != nil {
		return ""
	}
	code, _ := remote.NormalizeCode(string(b))
	return code
}

// turnOnRemote returns the link code, making one if there isn't any.
func turnOnRemote(stateDir string) (string, error) {
	if code := readLink(stateDir); code != "" {
		return code, nil
	}
	code := remote.NewCode()
	os.MkdirAll(stateDir, 0o755)
	return code, os.WriteFile(linkPath(stateDir), []byte(remote.FormatCode(code)+"\n"), 0o600)
}

func (s *server) checkMailboxSoon() {
	select {
	case s.remote.check <- struct{}{}:
	default: // already going to
	}
}

// collect looks in the mailbox when the Kobo gets online or wakes up, every
// couple of minutes after that, and when asked.
func (s *server) collect(ctx context.Context) {
	asked := make(chan os.Signal, 1)
	signal.Notify(asked, syscall.SIGUSR1) // "yomochi collect"
	tick := time.NewTicker(2 * time.Second)
	defer tick.Stop()

	online := false
	due := time.Time{}
	seen := time.Now().Round(0) // wall clock: it goes on while the Kobo sleeps
	for {
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		case <-asked:
			due = time.Time{}
		case <-s.remote.check:
			due = time.Time{}
		}
		now := time.Now().Round(0)
		slept := now.Sub(seen) > 30*time.Second
		seen = now
		wasOnline := online
		online = len(mdns.LocalIPv4s()) > 0
		if slept || (online && !wasOnline) {
			due = time.Time{}
		}
		if !online || now.Before(due) {
			continue
		}
		due = now.Add(mailboxInterval)
		// Read every time: it's off by default, and gone in USB mode.
		if code := readLink(s.cfg.stateDir); code != "" {
			if err := s.emptyMailbox(ctx, code); err != nil {
				due = now.Add(15 * time.Second) // Wi-Fi may still be coming up
			}
			seen = time.Now().Round(0)
		}
	}
}

// emptyMailbox receives every waiting book, then imports them.
func (s *server) emptyMailbox(ctx context.Context, code string) error {
	box := remote.NewMailbox(s.cfg.relay, code)
	items, err := box.Items(ctx)
	s.remote.mu.Lock()
	if err != nil {
		if s.remote.err == "" {
			log.Printf("yomochi: looking for sent books: %v", err)
		}
		s.remote.err = "couldn't reach the mailbox"
	} else {
		s.remote.err, s.remote.last = "", time.Now()
	}
	s.remote.mu.Unlock()
	if err != nil {
		return err
	}

	received := 0
	for _, item := range items {
		if s.remote.failed[item.ID] >= 3 {
			continue // expires from the mailbox by itself
		}
		if err := s.collectItem(ctx, box, item); err != nil {
			s.remote.failed[item.ID]++
			log.Printf("yomochi: collecting a sent book: %v", err)
			continue
		}
		received++
	}
	if received > 0 {
		s.importBooks()
	}
	return nil
}

func (s *server) collectItem(ctx context.Context, box *remote.Mailbox, item remote.Item) error {
	os.MkdirAll(s.cfg.dir, 0o755)
	tmp, name, err := box.Fetch(ctx, item, s.cfg.dir)
	if err != nil {
		if remote.IsDamaged(err) {
			box.Delete(ctx, item) // it will never work
		}
		return err
	}
	defer os.Remove(tmp)
	if _, err := s.receive(ctx, tmp, name); err != nil {
		return err
	}
	return box.Delete(ctx, item)
}

func (s *server) remoteStatus() map[string]any {
	code := readLink(s.cfg.stateDir)
	s.remote.mu.Lock()
	defer s.remote.mu.Unlock()
	st := map[string]any{"on": code != ""}
	if code != "" {
		st["code"], st["relay"], st["error"] = remote.FormatCode(code), s.cfg.relay, s.remote.err
		if !s.remote.last.IsZero() {
			st["lastCheck"] = s.remote.last.Unix()
		}
	}
	return st
}

func (s *server) getRemote(w http.ResponseWriter, r *http.Request) { writeJSON(w, s.remoteStatus()) }

func (s *server) putRemote(w http.ResponseWriter, r *http.Request) {
	if _, err := turnOnRemote(s.cfg.stateDir); err != nil {
		httpError(w, err, http.StatusInternalServerError)
		return
	}
	s.checkMailboxSoon()
	writeJSON(w, s.remoteStatus())
}

// deleteRemote turns remote sending off. Turning it on again makes a new code.
func (s *server) deleteRemote(w http.ResponseWriter, r *http.Request) {
	if err := os.Remove(linkPath(s.cfg.stateDir)); err != nil && !errors.Is(err, os.ErrNotExist) {
		httpError(w, err, http.StatusInternalServerError)
		return
	}
	writeJSON(w, s.remoteStatus())
}

// remoteCommand shows the link code in the Kobo's menu, or with "off" turns
// remote sending off.
func remoteCommand(cfg config, args []string) (string, error) {
	if len(args) > 0 && args[0] == "off" {
		if err := os.Remove(linkPath(cfg.stateDir)); err != nil && !errors.Is(err, os.ErrNotExist) {
			return "", err
		}
		return "Sending from anywhere is off.", nil
	}
	code, err := turnOnRemote(cfg.stateDir)
	if err != nil {
		return "", err
	}
	return strings.Join([]string{"Link code:", "", "  " + remote.FormatCode(code), "",
		"Enter it in the Yomochi app under Add Kobo", "to send books from anywhere. Keep it private:",
		"anyone who has it can send books here."}, "\n"), nil
}
