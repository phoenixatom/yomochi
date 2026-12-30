package mdns

import (
	"net"
	"slices"
	"testing"
)

func TestServiceHosts(t *testing.T) {
	svc := &Service{Host: "Kobo-1a2b.local", Instance: "Kobo 1A2B", Port: 80}
	_, qs, _ := parseQuery(query(1, svcType, tPTR))
	ans, extra := svc.answer(qs, net.IPv4(10, 0, 0, 7), false)
	msg := buildMessage(1, qs, ans, extra)
	if got := serviceHosts(msg); !slices.Equal(got, []string{"kobo-1a2b.local"}) {
		t.Fatalf("hosts = %v", got)
	}
	for n := range msg { // cut short anywhere: no panic
		serviceHosts(msg[:n])
	}
	if got := serviceHosts(query(1, svcType, tPTR)); got != nil {
		t.Fatalf("read hosts from a query: %v", got)
	}
}

func TestAnyHost(t *testing.T) {
	svc := &Service{Host: "kobo-1a2b.local", Instance: "Kobo 1A2B", Port: 80}
	_, qs, _ := parseQuery(query(1, "Yomochi.local", tA))
	ans, _ := svc.answer(qs, net.IPv4(10, 0, 0, 7), true)
	if len(ans) != 1 || ans[0].typ != tA || ans[0].flush {
		t.Fatalf("A answer = %+v, want one that leaves other Kobos' answers alone", ans)
	}
	_, qs, _ = parseQuery(query(1, "yomochi.local", tAAAA))
	if ans, _ := svc.answer(qs, net.IPv4(10, 0, 0, 7), true); len(ans) != 1 || ans[0].typ != tNSEC || ans[0].flush {
		t.Fatalf("AAAA answer = %+v", ans)
	}
}
