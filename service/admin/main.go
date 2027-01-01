// Package admin is the native package's pkexec entry point. Never run the UI as root.
package main

import (
	"crypto/ed25519"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
)

const prefix = "/opt/xrayt/"

var versionPattern = regexp.MustCompile(`^v(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})$`)

func newer(tag, installed string) bool {
	a, b := versionPattern.FindStringSubmatch(tag), versionPattern.FindStringSubmatch(installed)
	if a == nil || b == nil {
		return false
	}
	for i := 1; i <= 3; i++ {
		x, _ := strconv.Atoi(a[i])
		y, _ := strconv.Atoi(b[i])
		if x != y {
			return x > y
		}
	}
	return false
}

func packageCommand(format, tag, arch string) (string, []string, error) {
	if !versionPattern.MatchString(tag) || (arch != "amd64" && arch != "arm64") {
		return "", nil, errors.New("unsupported version or CPU")
	}
	v := tag[1:]
	cpu := "x86_64"
	if arch == "arm64" {
		cpu = "aarch64"
	}
	switch format {
	case "deb":
		return "xrayt_" + v + "-1_" + arch + ".deb", []string{"/usr/bin/apt-get", "-y", "--no-remove", "install"}, nil
	case "rpm":
		return "xrayt-" + v + "-1." + cpu + ".rpm", []string{"/usr/bin/dnf", "-y", "upgrade"}, nil
	case "archlinux":
		return "xrayt-" + v + "-1-" + cpu + ".pkg.tar.zst", []string{"/usr/bin/pacman", "-U", "--noconfirm"}, nil
	}
	return "", nil, errors.New("unknown package format")
}

// Verify the exact bytes staged in a root-only directory. The caller supplies
// neither an installation path nor a command. Bind format, CPU and version too.
func stage(in io.Reader, path, key, signature string) error {
	der, err := base64.StdEncoding.DecodeString(key)
	if err != nil {
		return err
	}
	pub, err := x509.ParsePKIXPublicKey(der)
	if err != nil {
		return err
	}
	ed, ok := pub.(ed25519.PublicKey)
	sig, err := base64.StdEncoding.DecodeString(signature)
	if !ok || err != nil || len(sig) != ed25519.SignatureSize {
		return errors.New("invalid signing key or signature")
	}
	file, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return err
	}
	hash := sha256.New()
	const limit = 512 << 20
	n, err := io.Copy(io.MultiWriter(file, hash), io.LimitReader(in, limit+1))
	closeErr := file.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	line := fmt.Sprintf("%x  %s\n", hash.Sum(nil), filepath.Base(path))
	if n == 0 || n > limit || !ed25519.Verify(ed, []byte(line), sig) {
		return errors.New("package signature verification failed")
	}
	return nil
}

func run(args []string) error {
	uid := os.Getenv("PKEXEC_UID")
	if os.Geteuid() != 0 || !regexp.MustCompile(`^[1-9][0-9]{0,9}$`).MatchString(uid) {
		return errors.New("requires administrator authorization")
	}
	if err := os.Chdir("/"); err != nil {
		return err
	}
	os.Clearenv()
	os.Setenv("PATH", "/usr/sbin:/usr/bin:/sbin:/bin")
	os.Setenv("HOME", "/root")
	os.Setenv("LANG", "C")
	os.Setenv("DEBIAN_FRONTEND", "noninteractive")
	if len(args) == 1 && (args[0] == "setup" || args[0] == "setup-no-app-routing") {
		os.Setenv("SUDO_UID", uid)
		cmd := exec.Command(prefix + "install.sh")
		if args[0] == "setup-no-app-routing" {
			cmd.Args = append(cmd.Args, "--no-app-routing")
		}
		cmd.Stderr = os.Stderr
		return cmd.Run()
	}
	if len(args) != 3 || args[0] != "upgrade" {
		return errors.New("invalid action")
	}
	data, err := os.ReadFile(prefix + "package-info")
	if err != nil {
		return err
	}
	info := strings.Fields(string(data))
	if len(info) != 3 || !newer(args[1], info[1]) {
		return errors.New("unsigned installation or version is not newer")
	}
	name, command, err := packageCommand(info[0], args[1], runtime.GOARCH)
	if err != nil {
		return err
	}
	dir, err := os.MkdirTemp("/var/tmp", "xrayt-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(dir)
	path := filepath.Join(dir, name)
	if err := stage(os.Stdin, path, info[2], args[2]); err != nil {
		return err
	}
	cmd := exec.Command(command[0], append(command[1:], path)...)
	cmd.Stderr = os.Stderr
	if err := cmd.Run(); err != nil {
		return fmt.Errorf("package manager failed: %w", err)
	}
	updated, err := os.ReadFile(prefix + "package-info")
	fields := strings.Fields(string(updated))
	if err != nil || len(fields) != 3 || fields[0] != info[0] || fields[1] != args[1] {
		return errors.New("package update was not applied")
	}
	return nil
}
func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "XrayT:", err)
		os.Exit(1)
	}
}
