package main

import (
	"bytes"
	"encoding/json"
	"os/exec"
	"strings"
	"testing"
)

func TestSubscriptionDefaults(t *testing.T) {
	for _, extra := range []string{
		`"streamSettings":{"security":"tls","tlsSettings":{"masterKeyLog":"","certificates":[]},"sockopt":{"interface":"","mark":0}}`,
		`"streamSettings":{"network":"xhttp","security":"tls","xhttpSettings":{"path":"/api","extra":{"downloadSettings":{"network":"xhttp","xhttpSettings":{"path":"/download"}}}}}`,
		`"streamSettings":{"security":"tls","tlsSettings":{"masterKeyLog":null}}`,
	} {
		var r request
		if err := json.Unmarshal([]byte(`{"Action":"connect","Profile":{"Name":"Example","Mode":"BYPASS_SELECTED","Apps":[],"Outbounds":[{"protocol":"vless","tag":"proxy","settings":{"address":"example.com","port":443,"id":"11111111-1111-4111-8111-111111111111","encryption":"none"},`+extra+`},{"protocol":"freedom","tag":"direct"}]}}`), &r); err != nil {
			t.Fatal(err)
		}
		data, err := config(r.Profile)
		if err != nil {
			t.Error(err)
			continue
		}
		checkCoreConfig(t, data)
	}
}

func TestGeoRules(t *testing.T) {
	for _, ref := range []string{"ext:geoip.dat:private", "ext:geosite.dat:google", "ext-ip:geoip.dat:private", "ext-domain:geosite.dat:google"} {
		p := sample()
		p.Routing = object{"rules": []any{object{"domain": []any{ref}}}}
		if _, err := config(p); err != nil {
			t.Error(ref, err)
		}
	}
}

func TestSensitiveFields(t *testing.T) {
	for _, settings := range []object{
		{"finalmask": object{"udp": []any{object{"type": "noise", "settings": object{"script": "/private/example"}}}}},
		{"finalmask": object{"quicParams": object{"keyLogFile": "/private/example"}}},
		{"masterKeyLog": "/private/example"}, {"interface": "example"}, {"mark": 1},
		{"downloadSettings": object{"sockopt": object{"interface": "example"}}},
		{"certificates": []any{object{"certificateFile": "/private/example"}}},
		{"path": "unix:/private/example"}, {"domain": []any{"ext:../example:private"}},
		{"ip": []any{"ext:geoip.dat.example:private"}},
	} {
		p := sample()
		p.Outbounds[0]["streamSettings"] = settings
		_, err := config(p)
		if err == nil || !strings.Contains(err.Error(), "outbound 1") || strings.Contains(err.Error(), "example") {
			t.Errorf("expected a safe, specific rejection, got %v", err)
		}
	}
}

func checkCoreConfig(t *testing.T, data []byte) {
	t.Helper()
	if _, err := exec.LookPath("xray"); err != nil {
		return
	}
	cmd := exec.Command("xray", "run", "-test", "-format", "json", "-c", "stdin:")
	cmd.Stdin = bytes.NewReader(data)
	if result, err := cmd.CombinedOutput(); err != nil {
		t.Fatal(string(result))
	}
}

func TestLeastLoadSubscription(t *testing.T) {
	for section, observation := range map[string]string{
		"observatory":      `{"subjectSelector":["node"],"probeURL":"https://example.com/","probeInterval":"1m"}`,
		"burstObservatory": `{"subjectSelector":["node"],"pingConfig":{"destination":"https://example.com/","sampling":2,"interval":"1m","timeout":"3s"}}`,
	} {
		t.Run(section, func(t *testing.T) {
			var p Profile
			if err := json.Unmarshal([]byte(`{
    "Name":"Pool",
    "Outbounds":[{"protocol":"socks","tag":"node1","settings":{"address":"127.0.0.1","port":19876}}],
    "Routing":{"balancers":[{"tag":"pool","selector":["node"],"strategy":{"type":"leastLoad"}}],
               "rules":[{"network":"tcp,udp","balancerTag":"pool"}]},
    "`+section+`":`+observation+`}`), &p); err != nil {
				t.Fatal(err)
			}
			data, err := config(p)
			if err != nil {
				t.Fatal(err)
			}
			var cfg map[string]json.RawMessage
			if err = json.Unmarshal(data, &cfg); err != nil {
				t.Fatal(err)
			}
			if !bytes.Contains(cfg[section], []byte("subjectSelector")) || !bytes.Contains(cfg["routing"], []byte("leastLoad")) {
				t.Fatal("missing balancer or health checks")
			}
			checkCoreConfig(t, data)
		})
	}
}

func TestHysteriaSubscription(t *testing.T) {
	var p Profile
	if err := json.Unmarshal([]byte(`{
  "Name":"Example",
  "Outbounds":[{"protocol":"hysteria","settings":{"version":2,"address":"example.com","port":443},
   "streamSettings":{"network":"hysteria","hysteriaSettings":{"version":2,"auth":"testpassword"},
    "security":"tls","tlsSettings":{"serverName":"example.com"},
    "finalmask":{"udp":[{"type":"salamander","settings":{"password":"testmask"}}],
     "quicParams":{"bbrProfile":"standard","disablePathMTUDiscovery":true}}}}]}`), &p); err != nil {
		t.Fatal(err)
	}
	data, err := config(p)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Contains(data, []byte("salamander")) || !bytes.Contains(data, []byte("bbrProfile")) {
		t.Fatal("lost mask or QUIC parameters")
	}
	checkCoreConfig(t, data)
}
