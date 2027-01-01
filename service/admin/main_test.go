package main

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestUpgradeOnly(t *testing.T) {
	for tag, want := range map[string]bool{"v4.10.0": true, "v5.0.0": true, "v4.9.9": false, "v4.8.9": false, "v4.09.10": false, "../v5.0.0": false, "v4.10.0-rc": false} {
		if newer(tag, "v4.9.9") != want {
			t.Error(tag)
		}
	}
}

func TestPackageSelection(t *testing.T) {
	for format, want := range map[string]string{
		"deb":       "xrayt_4.9.9-1_amd64.deb",
		"rpm":       "xrayt-4.9.9-1.x86_64.rpm",
		"archlinux": "xrayt-4.9.9-1-x86_64.pkg.tar.zst",
	} {
		name, cmd, err := packageCommand(format, "v4.9.9", "amd64")
		if err != nil || name != want || !filepath.IsAbs(cmd[0]) {
			t.Error(format, name, err)
		}
	}
	if _, _, err := packageCommand("other", "v4.9.9", "amd64"); err == nil {
		t.Error("accepted unknown format")
	}
}

func TestStage(t *testing.T) {
	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKIXPublicKey(pub)
	if err != nil {
		t.Fatal(err)
	}
	key := base64.StdEncoding.EncodeToString(der)
	const name = "xrayt_4.9.9-1_amd64.deb"
	const data = "signed test package"
	line := fmt.Sprintf("%x  %s\n", sha256.Sum256([]byte(data)), name)
	sig := base64.StdEncoding.EncodeToString(ed25519.Sign(priv, []byte(line)))
	for _, tc := range []struct {
		name, data, key, sig string
		ok                   bool
	}{
		{name, data, key, sig, true}, {name, data + "!", key, sig, false},
		{"xrayt_5.0.0-1_amd64.deb", data, key, sig, false},
		{name, data, key, "", false}, {name, data, "", sig, false},
	} {
		path := filepath.Join(t.TempDir(), tc.name)
		err := stage(strings.NewReader(tc.data), path, tc.key, tc.sig)
		if (err == nil) != tc.ok {
			t.Fatalf("unexpected verification result: %v", err)
		}
		if tc.ok {
			if err := stage(strings.NewReader(data), path, key, sig); err == nil {
				t.Fatal("overwriting existing file")
			}
		}
	}
}

// Optional end-to-end verification of all locally packaged artifacts.
func TestSignedPackages(t *testing.T) {
	dir := os.Getenv("XRAYT_TEST_PACKAGES")
	if dir == "" {
		t.Skip("no package fixtures")
	}
	files, err := filepath.Glob(filepath.Join(dir, "*.sig"))
	if err != nil || len(files) != 3 {
		t.Fatalf("expected three signatures, got %v", files)
	}
	for _, path := range files {
		sig, err := os.ReadFile(path)
		if err != nil {
			t.Fatal(err)
		}
		file, err := os.Open(strings.TrimSuffix(path, ".sig"))
		if err != nil {
			t.Fatal(err)
		}
		defer file.Close()
		err = stage(file, filepath.Join(t.TempDir(), filepath.Base(file.Name())), os.Getenv("LINUX_UPDATE_PUBLIC_KEY"), base64.StdEncoding.EncodeToString(sig))
		if err != nil {
			t.Fatal(err)
		}
	}
}
