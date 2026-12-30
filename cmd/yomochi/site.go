package main

import (
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/phoenixatom/yomochi/internal/mdns"
)

// The website's Send page can find Kobos on the visitor's Wi-Fi and send them
// books, once the visitor allows it in the browser. allowSite lets that one
// site see who a Kobo is and add books (with the PIN, if there is one).
// Browsers keep every other site, and everything else, out.
func (s *server) allowSite(h http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		method := r.Method
		if method == http.MethodOptions {
			method = r.Header.Get("Access-Control-Request-Method")
		}
		open := method == http.MethodGet && (r.URL.Path == "/api/info" || r.URL.Path == "/api/kobos") ||
			method == http.MethodPut && strings.HasPrefix(r.URL.Path, "/api/books/")
		if s.cfg.site == "" || !open {
			h.ServeHTTP(w, r)
			return
		}
		w.Header().Add("Vary", "Origin")
		if r.Header.Get("Origin") == s.cfg.site {
			w.Header().Set("Access-Control-Allow-Origin", s.cfg.site)
			if r.Method == http.MethodOptions {
				w.Header().Set("Access-Control-Allow-Methods", method)
				w.Header().Set("Access-Control-Allow-Headers", "Content-Type, X-Yomochi-PIN")
				w.Header().Set("Access-Control-Max-Age", "600")
				w.WriteHeader(http.StatusNoContent)
				return
			}
		}
		h.ServeHTTP(w, r)
	})
}

// kobos lists the Kobos on this network by host name, this one first.
func (s *server) kobos(w http.ResponseWriter, r *http.Request) {
	self := strings.ToLower(s.cfg.host) + ".local"
	hosts := []string{self}
	found, _ := mdns.Browse(r.Context(), 900*time.Millisecond)
	for _, h := range found {
		if !slices.Contains(hosts, h) {
			hosts = append(hosts, h)
		}
	}
	writeJSON(w, map[string]any{"hosts": hosts})
}
