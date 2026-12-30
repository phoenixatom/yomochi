package remote

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"strings"
	"time"

	_ "golang.org/x/crypto/x509roots/fallback" // CA roots if the Kobo has none
)

// Mailbox is a Kobo's mailbox on a relay server.
type Mailbox struct {
	server string
	keys   keys
}

// NewMailbox returns the mailbox for a normalized link code.
func NewMailbox(server, code string) *Mailbox {
	return &Mailbox{strings.TrimSuffix(server, "/"), deriveKeys(code)}
}

// Long enough for a big book over slow Wi-Fi; a stalled one is tried again.
var client = &http.Client{Timeout: 15 * time.Minute}

// Item is a book waiting in the mailbox.
type Item struct {
	ID   string `json:"id"`
	Size int64  `json:"size"`
}

// Items lists the waiting books, oldest first.
func (m *Mailbox) Items(ctx context.Context) ([]Item, error) {
	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	resp, err := m.do(ctx, http.MethodGet, "")
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	var list struct {
		Items []Item `json:"items"`
	}
	err = json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&list)
	return list.Items, err
}

// Fetch downloads and decrypts a book into a new file in dir. The caller
// removes the file.
func (m *Mailbox) Fetch(ctx context.Context, item Item, dir string) (file, name string, err error) {
	resp, err := m.do(ctx, http.MethodGet, item.ID)
	if err != nil {
		return "", "", err
	}
	defer resp.Body.Close()
	f, err := os.CreateTemp(dir, ".yomochi-*.part")
	if err != nil {
		return "", "", err
	}
	name, err = decrypt(f, m.keys.key, resp.Body)
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		os.Remove(f.Name())
		return "", "", err
	}
	return f.Name(), name, nil
}

// Delete takes a book out of the mailbox.
func (m *Mailbox) Delete(ctx context.Context, item Item) error {
	resp, err := m.do(ctx, http.MethodDelete, item.ID)
	if err != nil {
		return err
	}
	return resp.Body.Close()
}

// IsDamaged reports whether a book can never be read, so trying it again is
// no use.
func IsDamaged(err error) bool { return errors.Is(err, errCorrupt) }

func (m *Mailbox) do(ctx context.Context, method, item string) (*http.Response, error) {
	u := m.server + "/v1/box/" + m.keys.box
	if item != "" {
		u += "/" + item
	}
	req, err := http.NewRequestWithContext(ctx, method, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+m.keys.token)
	req.Header.Set("User-Agent", "Yomochi")
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	if resp.StatusCode >= 300 {
		resp.Body.Close()
		return nil, fmt.Errorf("mailbox: %s", resp.Status)
	}
	return resp, nil
}
