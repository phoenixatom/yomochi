package mdns

import (
	"context"
	"encoding/binary"
	"net"
	"slices"
	"strings"
	"time"
)

// Browse returns the host names ("kobo-1a2b.local") of the Kobos that answer
// on this network within wait, this one included.
func Browse(ctx context.Context, wait time.Duration) ([]string, error) {
	conn, err := net.ListenUDP("udp4", nil) // not port 5353, so the answers come straight back
	if err != nil {
		return nil, err
	}
	defer conn.Close()
	query := buildMessage(1, []question{{svcType, tPTR}}, nil, nil)
	query[2], query[3] = 0, 0 // a query, not a response
	if _, err := conn.WriteToUDP(query, mdnsGroup); err != nil {
		return nil, err
	}
	again := time.AfterFunc(wait/3, func() { conn.WriteToUDP(query, mdnsGroup) }) // Wi-Fi drops multicast
	defer again.Stop()
	defer context.AfterFunc(ctx, func() { conn.Close() })()

	var hosts []string
	buf := make([]byte, 9000)
	conn.SetReadDeadline(time.Now().Add(wait))
	for {
		n, _, err := conn.ReadFromUDP(buf)
		if err != nil {
			slices.Sort(hosts)
			return hosts, nil // out of time
		}
		for _, h := range serviceHosts(buf[:n]) {
			if !slices.Contains(hosts, h) {
				hosts = append(hosts, h)
			}
		}
	}
}

// serviceHosts returns the hosts in a response's SRV records for our service.
func serviceHosts(msg []byte) (hosts []string) {
	if len(msg) < 12 || msg[2]&0x80 == 0 {
		return nil
	}
	count := func(at int) int { return int(binary.BigEndian.Uint16(msg[at:])) }
	off := 12
	for range count(4) {
		_, next, err := readName(msg, off)
		if err != nil {
			return hosts
		}
		off = next + 4
	}
	for range count(6) + count(8) + count(10) {
		name, next, err := readName(msg, off)
		if err != nil || next+10 > len(msg) {
			return hosts
		}
		typ, data := binary.BigEndian.Uint16(msg[next:]), next+10
		off = data + count(next+8)
		if off > len(msg) {
			return hosts
		}
		if typ == tSRV && off-data > 6 && strings.HasSuffix(strings.ToLower(name), "."+svcType) {
			if h, _, err := readName(msg, data+6); err == nil && strings.HasSuffix(h, ".local") {
				hosts = append(hosts, strings.ToLower(h))
			}
		}
	}
	return hosts
}
