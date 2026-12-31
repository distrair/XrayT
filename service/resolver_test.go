package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func TestResolverFailure(t *testing.T) {
	dir := t.TempDir()
	t.Setenv("RUNTIME_DIRECTORY", dir)
	script, err := os.ReadFile("resolvectl")
	if err != nil {
		t.Fatal(err)
	}
	// Never change the test machine's DNS. Run the wrapper against a fake client.
	fake := filepath.Join(dir, "client")
	if !strings.Contains(string(script), "/usr/bin/resolvectl") {
		t.Fatal("missing client")
	}
	wrapper := strings.ReplaceAll(string(script), "/usr/bin/resolvectl", fake)
	if err := os.WriteFile(filepath.Join(dir, "resolvectl"), []byte(wrapper), 0700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(fake, []byte(`#!/bin/sh
case "$*" in
"--no-ask-password dns xrayt0 172.29.254.2") echo "Access denied" >&2; exit 1;;
"--no-ask-password revert xrayt0") echo "Rollback failed" >&2; exit 2;;
*) exit 3;;
esac
`), 0700); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PATH", dir+":"+os.Getenv("PATH"))
	d := daemon{}
	cmd := exec.Command("sh", "-c", `
 resolvectl dns xrayt0 172.29.254.2 >/dev/null 2>&1
 test "$?" = 1 || exit 3
 resolvectl revert xrayt0 >/dev/null 2>&1
 test "$?" = 2 || exit 4
 echo "Failed to start: resolvectl dns failed > exit status 1"; exit 1`)
	if err := d.startCore(cmd, sample()); err != nil {
		t.Fatal(err)
	}
	d.coreExited(<-d.done)
	if !strings.Contains(d.Error, "Access denied") || !strings.Contains(d.Error, "xrayt0") {
		t.Fatal(d.Error)
	}
	cmd = exec.Command("sh", "-c", "echo 'Failed to start: resolvectl domain failed'; exit 1")
	if err := d.startCore(cmd, sample()); err != nil {
		t.Fatal(err)
	}
	d.coreExited(<-d.done)
	if !strings.Contains(d.Error, "domain failed") {
		t.Fatal("stale resolver failure", d.Error)
	}
}
