package main

import (
	"encoding/json"
	"net"
	"os"
	"os/exec"
	"slices"
	"strings"
	"testing"
)

func sample() Profile {
	return Profile{Name: "sample", Outbounds: []object{{"protocol": "socks", "settings": object{"address": "127.0.0.1", "port": 19876}}},
		Apps: []string{"/usr/bin/firefox"}, Mode: "PROXY_SELECTED"}
}

func TestRouting(t *testing.T) {
	for _, mode := range []string{"PROXY_SELECTED", "BYPASS_SELECTED"} {
		p := sample()
		p.Mode = mode
		data, err := config(p)
		if err != nil {
			t.Fatal(err)
		}
		var cfg struct{ Routing struct{ Rules []object } }
		if err = json.Unmarshal(data, &cfg); err != nil {
			t.Fatal(err)
		}
		rules := cfg.Routing.Rules
		if rules[0]["outboundTag"] != "xrayt-dns" || rules[1]["process"] == nil || rules[len(rules)-1]["outboundTag"] != "xrayt-direct" {
			t.Fatal(rules)
		}
		if mode == "PROXY_SELECTED" && rules[1]["outboundTag"] != "xrayt-selected" {
			t.Fatal(rules)
		}
		checkCoreConfig(t, data)
	}
}

func TestStartup(t *testing.T) {
	d := daemon{processLookup: true, file: t.TempDir() + "/startup.json"}
	p := sample()
	if err := d.handle(request{"enable", p}); err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(d.file)
	if err != nil || info.Mode().Perm() != 0600 {
		t.Fatal("insecure file")
	}
	data, _ := os.ReadFile(d.file)
	var restored Profile
	if json.Unmarshal(data, &restored) != nil {
		t.Fatal("invalid startup profile")
	}
	if _, err = config(restored); err != nil {
		t.Fatal(err)
	}
	if d.child != nil {
		t.Fatal("started without request")
	}
	if d.handle(request{Action: "disable"}) != nil {
		t.Fatal("disable")
	}
	if _, err := os.Stat(d.file); !os.IsNotExist(err) {
		t.Fatal("file remains")
	}
}

func TestIPC(t *testing.T) {
	d := daemon{status: status{State: "Disconnected"}}
	for _, action := range []string{"status", "invalid"} {
		client, server := net.Pipe()
		go d.serve(server)
		json.NewEncoder(client).Encode(request{Action: action})
		var response status
		if err := json.NewDecoder(client).Decode(&response); err != nil {
			t.Fatal(err)
		}
		client.Close()
		if response.State != "Disconnected" || (response.Error == "") != (action == "status") {
			t.Fatal(response)
		}
	}
}

func TestValidation(t *testing.T) {
	for _, bad := range []object{{"protocol": "injected"}, {"protocol": "socks", "tag": "xrayt-direct"},
		{"protocol": "socks", "settings": object{"CertificateFile": "/tmp/test"}}} {
		p := sample()
		p.Outbounds = []object{bad}
		if _, err := config(p); err == nil {
			t.Fatal(bad)
		}
	}
}

func TestRoutingRequiresProcessLookup(t *testing.T) {
	t.Setenv("XRAYT_PROCESS_LOOKUP", "1") // An old drop-in alone is insufficient.
	d := daemon{file: t.TempDir() + "/startup.json"}
	p := sample()
	p.Mode = "BYPASS_SELECTED"
	for _, action := range []string{"connect", "enable"} {
		if err := d.handle(request{action, p}); err == nil || !strings.Contains(err.Error(), "app routing permissions") {
			t.Fatalf("%s without process lookup: %v", action, err)
		}
	}
	p.Apps = nil
	if err := d.handle(request{"enable", p}); err != nil {
		t.Fatal(err)
	}
}

func TestRoutingDropInPermissions(t *testing.T) {
	for _, file := range []string{"xrayt.service", "app-routing.conf"} {
		data, err := os.ReadFile(file)
		if err != nil {
			t.Fatal(err)
		}
		for _, setting := range []string{"AmbientCapabilities=", "CapabilityBoundingSet="} {
			_, rest, found := strings.Cut(string(data), setting)
			if !found {
				t.Fatalf("%s missing %s", file, setting)
			}
			line, _, _ := strings.Cut(rest, "\n")
			for _, capability := range []string{"CAP_SYS_PTRACE", "CAP_DAC_READ_SEARCH"} {
				if slices.Contains(strings.Fields(line), capability) != (file == "app-routing.conf") {
					t.Errorf("unexpected %s in %s %s", capability, file, setting)
				}
			}
		}
	}
}

func TestProfileRules(t *testing.T) {
	p := sample()
	p.Apps = nil
	p.Routing = object{"rules": []any{object{"outboundTag": "original"}}}
	data, err := config(p)
	if err != nil {
		t.Fatal(err)
	}
	var result struct {
		Routing  struct{ Rules []object }
		Inbounds []object
	}
	if err = json.Unmarshal(data, &result); err != nil {
		t.Fatal(err)
	}
	if len(result.Inbounds) != 1 || result.Inbounds[0]["protocol"] != "tun" || len(result.Routing.Rules) != 2 || result.Routing.Rules[1]["outboundTag"] != "original" {
		t.Fatal(result)
	}
}

func TestActiveProfileStatus(t *testing.T) {
	d := daemon{}
	p := sample()
	p.SubscriptionID = "europe"
	if err := d.startCore(exec.Command("sleep", "10"), p); err != nil {
		t.Fatal(err)
	}
	defer d.stop()
	if d.Name != p.Name || d.SubscriptionID != p.SubscriptionID {
		t.Fatal("missing active profile metadata")
	}
	d.stop()
	if d.Name != "" || d.SubscriptionID != "" {
		t.Fatal("stale profile after disconnect")
	}
}

func TestStartupFollowsSuccessfulConnections(t *testing.T) {
	d := daemon{processLookup: true, file: t.TempDir() + "/startup.json"}
	d.pending = sample()
	d.connected()
	d.stop()
	if _, err := os.Stat(d.file); !os.IsNotExist(err) {
		t.Fatal("saved while disabled")
	}
	other := sample()
	other.Name = "other"
	other.Mode = "BYPASS_SELECTED"
	if err := d.handle(request{"enable", other}); err != nil {
		t.Fatal(err)
	}
	check := func(want Profile) {
		t.Helper()
		var got Profile
		data, err := os.ReadFile(d.file)
		if err != nil || json.Unmarshal(data, &got) != nil || got.Name != want.Name || got.Mode != want.Mode || d.Startup != want.Name || d.LastUsed != want.Name {
			t.Fatal("wrong startup profile or routing")
		}
	}
	check(sample())
	d.pending = other
	d.coreExited(os.ErrInvalid)
	check(sample())
	d.pending = other
	d.connected()
	d.stop()
	check(other)
	if err := d.handle(request{Action: "disable"}); err != nil {
		t.Fatal(err)
	}
	d.pending = sample()
	d.connected()
	if _, err := os.Stat(d.file); !os.IsNotExist(err) {
		t.Fatal("recreated disabled startup")
	}
}
