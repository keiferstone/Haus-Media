package main

import (
	"fmt"
	"net"
	"os"
	"strings"

	"github.com/hashicorp/mdns"
	"github.com/miekg/dns"
)

func serverName(port int) string {
	host, _ := os.Hostname()
	host = strings.Split(host, ".")[0]
	host = strings.Map(func(c rune) rune {
		if c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' {
			return c
		}
		return '-'
	}, host)
	if host == "" {
		host = "server"
	}
	if len(host) > 40 {
		host = host[:40]
	}
	return fmt.Sprintf("Haus-%s-%d", host, port)
}

// Give Android a unique SRV target even on networks with multiple servers.
// The short dashboard alias is intended for a single-server home.
type serviceZone struct{ *mdns.MDNSService }

func (z serviceZone) Records(q dns.Question) []dns.RR {
	if strings.EqualFold(q.Name, "haus.local.") && (q.Qtype == dns.TypeA || q.Qtype == dns.TypeANY) {
		records := z.MDNSService.Records(dns.Question{Name: z.HostName, Qtype: dns.TypeA, Qclass: dns.ClassINET})
		for _, record := range records {
			record.Header().Name = q.Name
		}
		return records
	}
	return z.MDNSService.Records(q)
}

func advertise(addr *net.TCPAddr, name string) (*mdns.Server, error) {
	interfaces, err := net.Interfaces()
	if err != nil {
		return nil, err
	}
	var lans []net.Interface
	var ips []net.IP
	for _, i := range interfaces {
		if i.Flags&net.FlagUp == 0 || i.Flags&net.FlagMulticast == 0 || i.Flags&net.FlagLoopback != 0 {
			continue
		}
		addresses, _ := i.Addrs()
		for _, a := range addresses {
			ip, _, err := net.ParseCIDR(a.String())
			if err != nil || ip.To4() == nil || !ip.IsPrivate() || (!addr.IP.IsUnspecified() && !addr.IP.Equal(ip)) {
				continue
			}
			lans = append(lans, i)
			ips = append(ips, ip)
			break
		}
	}
	if len(lans) == 0 {
		return nil, fmt.Errorf("no matching private IPv4 multicast interface")
	}
	zone, err := mdns.NewMDNSService(name, "_hausmedia._tcp", "local.", strings.ToLower(name)+".local.", addr.Port, ips, []string{"v=2"})
	if err != nil {
		return nil, err
	}
	cfg := &mdns.Config{Zone: serviceZone{zone}}
	if len(lans) == 1 {
		cfg.Iface = &lans[0]
	}
	return mdns.NewServer(cfg)
}
