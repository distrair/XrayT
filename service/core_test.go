package main

import (
	"bufio"
	"debug/buildinfo"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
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
	defer cmd.Process.Kill()
	// The supervised child must have replaced the Go service image before
	// loading the Go shared library.
	exe := fmt.Sprintf("/proc/%d/exe", cmd.Process.Pid)
	path, err := os.Readlink(exe)
	if err != nil || filepath.Base(path) != "xrayt-core" {
		t.Fatalf("unexpected launcher %q: %v", path, err)
	}
	if _, err := buildinfo.ReadFile(exe); err == nil {
		t.Fatal("core launcher embeds a second Go runtime")
	}
	if err := cmd.Process.Signal(syscall.SIGTERM); err != nil {
		t.Error(err)
	}
	if err := cmd.Wait(); err != nil {
		t.Fatalf("unclean shutdown: %v", err)
	}
}
