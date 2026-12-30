package main

import (
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestOnlyTheSiteAndOnlySending(t *testing.T) {
	const site = "https://yomochi.example"
	s := &server{cfg: config{site: site}}
	h := s.allowSite(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusTeapot) }))
	for _, c := range []struct {
		method, wants, path, origin string
		allowed                     bool
	}{
		{"GET", "", "/api/info", site, true},
		{"GET", "", "/api/kobos", site, true},
		{"PUT", "", "/api/books/Emma.epub", site, true},
		{"OPTIONS", "PUT", "/api/books/Emma.epub", site, true},
		{"GET", "", "/api/info", "https://evil.example", false},
		{"OPTIONS", "PUT", "/api/books/Emma.epub", "https://evil.example", false},
		{"OPTIONS", "PUT", "/api/books/Emma.epub", site + ".evil.example", false},
		{"GET", "", "/api/books", site, false},
		{"OPTIONS", "DELETE", "/api/books/Emma.epub", site, false},
		{"OPTIONS", "PUT", "/api/settings", site, false},
		{"OPTIONS", "PUT", "/api/pin", site, false},
		{"GET", "", "/api/remote", site, false},
	} {
		r := httptest.NewRequest(c.method, c.path, nil)
		r.Header.Set("Origin", c.origin)
		r.Header.Set("Access-Control-Request-Method", c.wants)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if got := w.Header().Get("Access-Control-Allow-Origin") == c.origin; got != c.allowed {
			t.Errorf("%s %s %s from %s: allowed = %v", c.method, c.wants, c.path, c.origin, got)
		}
		if answered := w.Code == http.StatusNoContent; answered != (c.allowed && c.method == "OPTIONS") {
			t.Errorf("%s %s %s from %s: %d", c.method, c.wants, c.path, c.origin, w.Code)
		}
	}
}
