package main

import (
	"os"
	"path/filepath"
	"syscall"
)

// Replace the Go child before loading libXray, which embeds its own Go runtime.
// Exec preserves the supervised PID, stdin, Geo environment and capabilities.
func runCore(mode string) error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	launcher := filepath.Join(filepath.Dir(exe), "xrayt-core")
	return syscall.Exec(launcher, []string{launcher, mode}, os.Environ())
}
