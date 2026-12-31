package main

import (
	"encoding/json"
	"errors"
	"net"
	"os/exec"
	"strings"
	"testing"
)

func TestStartupDiagnostic(t *testing.T) {
	if _, err := exec.LookPath("xray"); err != nil {
		t.Skip("requires Xray")
	}
	cmd := exec.Command("xray", "run", "-test", "-format", "json", "-c", "stdin:")
	cmd.Stdin = strings.NewReader(`{"outbounds":[{"protocol":"invalid-for-test"}]}`)
	d := daemon{}
	if err := d.startCore(cmd, sample()); err != nil {
		t.Fatal(err)
	}
	d.coreExited(<-d.done)
	for i := 0; i < 2; i++ {
		c, server := net.Pipe()
		go d.serve(server)
		if err := json.NewEncoder(c).Encode(request{Action: "status"}); err != nil {
			t.Fatal(err)
		}
		var result status
		if err := json.NewDecoder(c).Decode(&result); err != nil {
			t.Fatal(err)
		}
		c.Close()
		if result.State != "Disconnected" || !strings.Contains(result.Error, "Failed to start") || !strings.Contains(result.Error, "invalid-for-test") {
			t.Fatal(result.Error)
		}
	}
	d.stop()
	if d.Error != "" {
		t.Fatal("disconnect retained error")
	}
}

func TestRuntimeDiagnostic(t *testing.T) {
	d := daemon{}
	cmd := exec.Command("sh", "-c", "echo 'panic: example runtime failure' >&2; echo 'goroutine 1' >&2; exit 2")
	if err := d.startCore(cmd, sample()); err != nil {
		t.Fatal(err)
	}
	d.coreExited(<-d.done)
	if d.Error != "Xray: panic: example runtime failure" {
		t.Fatal(d.Error)
	}
	if err := d.startCore(exec.Command("sleep", "10"), sample()); err != nil {
		t.Fatal(err)
	}
	if d.Error != "" {
		t.Fatal("reconnect retained error")
	}
	d.stop()
	if d.Error != "" {
		t.Fatal("intentional disconnect reported a crash")
	}
}

func TestDiagnosticPrivacy(t *testing.T) {
	p := sample()
	p.Outbounds[0]["settings"] = object{"password": "secret-value"}
	var output diagnostic
	output.Write([]byte("[Info] loading\nFailed to st"))
	output.Write([]byte("art: invalid password secret-value https://example.com/token 11111111-1111-4111-8111-111111111111"))
	msg := output.failure(errors.New("exit status 23"), p).Error()
	if !strings.Contains(msg, "invalid password") || strings.Contains(msg, "secret-value") || strings.Contains(msg, "example.com") || strings.Contains(msg, "11111111") {
		t.Fatal(msg)
	}
}

func TestDiagnosticLimitAndFallback(t *testing.T) {
	var output diagnostic
	output.Write([]byte("Xray 26.12.22\n[Info] starting\n"))
	if got := output.failure(errors.New("signal: killed"), Profile{}).Error(); got != "Xray exited: signal: killed" {
		t.Fatal(got)
	}
	output.Write([]byte(strings.Repeat("x", 100000) + "last detail"))
	if len(output.line) > lineLimit {
		t.Fatal("unbounded output")
	}
	if got := output.failure(nil, Profile{}).Error(); len(got) > 2100 || !strings.HasSuffix(got, "last detail") {
		t.Fatal("lost diagnostic tail")
	}
}
