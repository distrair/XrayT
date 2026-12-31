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
		if _, err := exec.LookPath("xray"); err == nil {
			cmd := exec.Command("xray", "run", "-test", "-format", "json", "-c", "stdin:")
			cmd.Stdin = bytes.NewReader(data)
			if result, err := cmd.CombinedOutput(); err != nil {
				t.Fatal(string(result))
			}
		}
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
