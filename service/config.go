package main

import (
	"encoding/json"
	"errors"
	"maps"
	"path/filepath"
	"strings"
)

type object = map[string]any
type Profile struct {
	Name      string
	Outbounds []object
	Routing   object
	Apps      []string
	Mode      string
}

var invalid = errors.New("unsupported profile or routing settings")

// Only import proxy and routing data. The service owns all listeners, DNS,
// system routes, file locations, logging and process environment.
func safe(v any) bool {
	switch x := v.(type) {
	case object:
		for k, val := range x {
			key := strings.ToLower(k)
			switch key {
			case "interface", "keylog", "mark", "certificates", "masterkeylog", "finalmask", "downloadsettings":
				return false
			}
			// WebSocket and xHTTP paths are valid, filesystem path options are not.
			if strings.Contains(key, "file") || (strings.Contains(key, "path") && key != "path") || !safe(val) {
				return false
			}
		}
	case []any:
		for _, val := range x {
			if !safe(val) {
				return false
			}
		}
	case string:
		s := strings.ToLower(x)
		if strings.ContainsRune(s, 0) || strings.HasPrefix(s, "ext:") || strings.HasPrefix(s, "ext-") || strings.HasPrefix(s, "unix:") {
			return false
		}
	}
	return true
}

func config(p Profile) ([]byte, error) {
	if len(p.Outbounds) == 0 || p.Name == "" || len(p.Name) > 512 || !safe(p.Routing) {
		return nil, invalid
	}
	for i, out := range p.Outbounds {
		if !safe(out) {
			return nil, invalid
		}
		switch out["protocol"] {
		case "vless", "vmess", "shadowsocks", "trojan", "socks", "http", "hysteria", "hysteria2":
		case "freedom", "blackhole", "dns":
			if i == 0 {
				return nil, invalid
			}
		default:
			return nil, invalid
		}
		if tag, _ := out["tag"].(string); strings.HasPrefix(tag, "xrayt-") {
			return nil, invalid
		}
	}
	route := object{}
	for k, v := range p.Routing {
		route[k] = v
	}
	rules := []any{object{"inboundTag": []string{"tun-in"}, "port": 53, "outboundTag": "xrayt-dns"}}
	direct := object{"outboundTag": "xrayt-direct", "inboundTag": []string{"tun-in"}}
	if len(p.Apps) > 0 {
		for _, path := range p.Apps {
			if !filepath.IsAbs(path) || filepath.Clean(path) != path {
				return nil, invalid
			}
		}
		switch p.Mode {
		case "BYPASS_SELECTED":
			direct["process"] = p.Apps
		case "PROXY_SELECTED":
			first := maps.Clone(p.Outbounds[0])
			tag, _ := first["tag"].(string)
			if tag == "" {
				tag = "xrayt-selected"
				first["tag"] = tag
				p.Outbounds = append([]object{first}, p.Outbounds[1:]...)
			}
			rules = append(rules, object{"process": p.Apps, "inboundTag": []string{"tun-in"}, "outboundTag": tag})
		default:
			return nil, invalid
		}
		rules = append(rules, direct)
	}
	if old, ok := route["rules"].([]any); ok {
		rules = append(rules, old...)
	}
	route["rules"] = rules
	out := append(p.Outbounds, object{"protocol": "dns", "tag": "xrayt-dns"}, object{"protocol": "freedom", "tag": "xrayt-direct"})
	tun := object{"name": "xrayt0", "gateway": []string{"172.29.254.1/30", "fd75:7872::1/126"},
		"autoSystemRoutingTable": []string{"0.0.0.0/1", "128.0.0.0/1", "::/1", "8000::/1"},
		"autoOutboundsInterface": "auto", "autoSystemDnsToGateway": true}
	return json.Marshal(object{"inbounds": []object{{"tag": "tun-in", "protocol": "tun", "settings": tun,
		"sniffing": object{"enabled": true, "destOverride": []string{"http", "tls", "quic"}}}},
		"outbounds": out, "routing": route, "dns": object{"servers": []string{"1.1.1.1", "1.0.0.1"}},
		"log": object{"loglevel": "none"}})
}
