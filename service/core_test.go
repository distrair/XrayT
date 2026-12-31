package main

import (
	"bufio"
	"os"
	"os/exec"
	"strings"
	"syscall"
	"testing"
	"time"
)

func testCoreCommand(t *testing.T, mode string) *exec.Cmd {
	t.Helper()
	service := os.Getenv("XRAYT_TEST_SERVICE")
	if service == "" {
		t.Skip("run scripts/build-linux.sh to test the bundled core")
	}
	return exec.Command(service, mode)
}

// Exercise the real child lifecycle without opening a TUN or changing routes.
func TestBundledCoreLifecycle(t *testing.T) {
	cmd := testCoreCommand(t, "--core")
	cmd.Env = []string{"PATH=/nonexistent"}
	cmd.Stdin = strings.NewReader(`{"outbounds":[{"protocol":"freedom"}],"log":{"loglevel":"none"}}`)
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	if err := cmd.Start(); err != nil {
		t.Fatal(err)
	}
	timeout := time.AfterFunc(10*time.Second, func() { cmd.Process.Kill() })
	defer timeout.Stop()
	ready, err := bufio.NewReader(stdout).ReadString('\n')
	if err != nil || ready != "Xray started\n" {
		cmd.Process.Kill()
		t.Fatalf("core did not start: %q, %v, %v", ready, err, cmd.Wait())
	}
	if err := cmd.Process.Signal(syscall.SIGTERM); err != nil {
		t.Error(err)
	}
	if err := cmd.Wait(); err != nil {
		t.Fatalf("unclean shutdown: %v", err)
	}
}
