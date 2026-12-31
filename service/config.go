package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"maps"
	"path/filepath"
	"strings"
)

type object = map[string]any
type Profile struct {
	Name             string
	SubscriptionID   string
	Outbounds        []object
	Routing          object
	Observatory      object
	BurstObservatory object
	Apps             []string
	Mode             string
}

// Allow only the standard assets in Xray's own data directory.
func standardGeoReference(value string) bool {
	parts := strings.Split(value, ":")
	if len(parts) != 3 || parts[2] == "" {
		return false
	}
	switch parts[1] {
	case "geoip.dat":
		return parts[0] == "ext" || parts[0] == "ext-ip"
	case "geosite.dat":
		return parts[0] == "ext" || parts[0] == "ext-domain"
	}
	return false
}

// Errors cross the socket. Never include provider-controlled keys or values.
func validateSettings(v any) error {
	switch x := v.(type) {
	case object:
		for k, val := range x {
			key := strings.ToLower(k)
			switch key {
			case "interface", "keylog", "masterkeylog", "certificates", "mark":
				// Some subscription generators serialize unused options explicitly.
				array, isArray := val.([]any)
				if val == nil || val == "" || (key == "mark" && val == float64(0)) ||
					(key == "certificates" && isArray && len(array) == 0) {
					delete(x, k)
					continue
				}
				return fmt.Errorf("the service does not allow %s", key)
			case "finalmask", "downloadsettings":
				if key == "finalmask" && val == "" {
					delete(x, k)
					continue
				}
				if _, ok := val.(object); !ok && val != nil {
					return fmt.Errorf("expected an object for %s", key)
				}
			case "script":
				// Xray's noise mask can load and execute a Lua script.
				return errors.New("subscription scripts are not allowed")
			case "bbrprofile", "disablepathmtudiscovery", "path":
				// QUIC tuning and transport paths are not filesystem options.
			default:
				if strings.Contains(key, "file") || strings.Contains(key, "path") {
					return errors.New("external file or path option is not allowed")
				}
			}
			if err := validateSettings(val); err != nil {
				return err
			}
		}
	case []any:
		for _, val := range x {
			if err := validateSettings(val); err != nil {
				return err
			}
		}
	case string:
		s := strings.ToLower(x)
		if strings.ContainsRune(s, 0) || strings.HasPrefix(s, "unix:") {
			return errors.New("invalid string or Unix socket reference")
		}
		if (strings.HasPrefix(s, "ext:") || strings.HasPrefix(s, "ext-")) && !standardGeoReference(x) {
			return errors.New("external data references must use geoip.dat or geosite.dat")
		}
	}
	return nil
}

func config(p Profile) ([]byte, error) {
	if len(p.Outbounds) == 0 {
		return nil, errors.New("profile has no outbounds")
	}
	if len(p.SubscriptionID) > 512 {
		return nil, errors.New("subscription ID too long")
	}
	if p.Name == "" || len(p.Name) > 512 {
		return nil, errors.New("profile name must be 1–512 bytes")
	}
	if err := validateSettings(p.Routing); err != nil {
		return nil, fmt.Errorf("routing rules: %w", err)
	}
	for i, out := range p.Outbounds {
		if err := validateSettings(out); err != nil {
			return nil, fmt.Errorf("outbound %d: %w", i+1, err)
		}
		switch out["protocol"] {
		case "vless", "vmess", "shadowsocks", "trojan", "socks", "http", "hysteria", "hysteria2":
		case "freedom", "blackhole", "dns":
			if i == 0 {
				return nil, errors.New("the first outbound must be a proxy")
			}
		default:
			return nil, fmt.Errorf("outbound %d: unsupported proxy protocol", i+1)
		}
		if tag, _ := out["tag"].(string); strings.HasPrefix(tag, "xrayt-") {
			return nil, fmt.Errorf("outbound %d: reserved xrayt- tag", i+1)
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
				return nil, errors.New("app routing requires absolute executable paths")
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
			return nil, errors.New("unknown app routing mode")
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
	cfg := object{"inbounds": []object{{"tag": "tun-in", "protocol": "tun", "settings": tun,
		"sniffing": object{"enabled": true, "destOverride": []string{"http", "tls", "quic"}}}},
		"outbounds": out, "routing": route, "dns": object{"servers": []string{"1.1.1.1", "1.0.0.1"}},
		"log": object{"loglevel": "error", "access": "none"}}
	// Balancers depend on these top-level sections even though they are declared in routing.
	for key, section := range map[string]object{"observatory": p.Observatory, "burstObservatory": p.BurstObservatory} {
		if section != nil {
			if err := validateSettings(section); err != nil {
				return nil, fmt.Errorf("%s: %w", key, err)
			}
			cfg[key] = section
		}
	}
	return json.Marshal(cfg)
}
