package main

import (
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"path/filepath"
	"time"
)

func main() {
	writeNFO := flag.Bool("write-nfo", false, "allow dashboard administrators to write NFO sidecars")
	discovery := flag.Bool("discovery", true, "advertise on private IPv4 LANs")
	addr := flag.String("listen", ":8098", "LAN address and port")
	file := flag.String("state", "progress.json", "bookmark file")
	flag.Parse()
	roots := flag.Args()
	if len(roots) == 0 {
		log.Fatal("Provide at least one media directory")
	}
	for i, root := range roots {
		abs, err := filepath.Abs(root)
		if err != nil {
			log.Fatal(err)
		}
		roots[i], err = filepath.EvalSymlinks(abs)
		if err != nil {
			log.Fatal(err)
		}
	}
	l := &Library{file: *file, writeNFO: *writeNFO, roots: roots}
	if err := l.startMetadata(); err != nil {
		log.Fatal(err)
	}
	if err := l.load(); err != nil {
		log.Fatal(err)
	}
	if err := l.scan(roots); err != nil {
		log.Fatal(err)
	}
	access, err := loadAccess(*file)
	if err != nil {
		log.Fatal(err)
	}
	listener, err := net.Listen("tcp", *addr)
	if err != nil {
		log.Fatal(err)
	}
	tcp := listener.Addr().(*net.TCPAddr)
	name := serverName(tcp.Port)
	if *discovery {
		if service, err := advertise(tcp, name); err != nil {
			log.Print("Discovery unavailable: ", err)
		} else {
			defer service.Shutdown()
		}
	}
	fmt.Printf("%s listening on %s with %d titles. Open the server address in a browser to manage devices.\n", name, tcp, len(l.items))
	go func() {
		for range time.Tick(2 * time.Minute) {
			if err := l.scan(roots); err != nil {
				log.Print(err)
			}
		}
	}()
	server := http.Server{Addr: *addr, Handler: access.handler(l, name), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 15 * time.Second, IdleTimeout: 60 * time.Second}
	if err := server.Serve(listener); err != nil {
		log.Print(err)
	}
}
