package main

import (
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

type roundTrip func(*http.Request) (*http.Response, error)

func (fn roundTrip) RoundTrip(r *http.Request) (*http.Response, error) { return fn(r) }

func fakeRelease(t *testing.T, bad string) *http.Client {
	t.Helper()
	return &http.Client{Transport: roundTrip(func(r *http.Request) (*http.Response, error) {
		response := &http.Response{StatusCode: 200, Header: make(http.Header), Request: r}
		body := ""
		if r.URL.String() == geoSource+"latest" {
			response.StatusCode = 302
			response.Header.Set("Location", geoSource+"tag/123")
		} else if r.URL.String() != geoSource+"tag/123" {
			if !strings.HasPrefix(r.URL.String(), geoSource+"download/123/") {
				t.Fatal("release changed during download")
			}
			name := strings.TrimSuffix(filepath.Base(r.URL.Path), ".sha256sum")
			body = strings.Repeat(name, 12000)
			if strings.HasSuffix(r.URL.Path, ".sha256sum") {
				body = fmt.Sprintf("%x  %s", sha256.Sum256([]byte(body)), name)
			}
			if filepath.Base(r.URL.Path) == bad {
				body = "bad" + body
			}
		}
		response.Body = io.NopCloser(strings.NewReader(body))
		return response, nil
	})}
}

func TestGeoUpdate(t *testing.T) {
	root := t.TempDir()
	var d daemon
	d.initGeo(root)
	if !d.GeoAuto || !d.geo.next.IsZero() {
		t.Fatal("first run should update")
	}
	update := func(bad string) {
		v, err := downloadGeo(root, fakeRelease(t, bad), geoSource)
		d.finishGeo(geoResult{v, err})
	}
	update("")
	first := d.geo.current
	if first.Dir == "" || d.GeoError != "" || time.Until(d.geo.next) < 23*time.Hour {
		t.Fatal(d.geoStatus)
	}
	d.geo.active = first.Dir
	for _, bad := range []string{"geoip.dat.sha256sum", "geosite.dat"} {
		update(bad)
		if d.GeoError == "" || d.geo.current != first {
			t.Fatal("lost previous version")
		}
		var restored daemon
		restored.initGeo(root)
		if restored.geo.current != first {
			t.Fatal("failed update published")
		}
	}
	update("")
	if d.geo.current.Dir == first.Dir || !validSize(filepath.Join(root, first.Dir, "geoip.dat")) {
		t.Fatal("active pair removed or update failed")
	}
	d.stop()
	if _, err := os.Stat(filepath.Join(root, first.Dir)); !os.IsNotExist(err) {
		t.Fatal("old pair remains")
	}
	if err := d.handle(request{Action: "geo-manual"}); err != nil {
		t.Fatal(err)
	}
	var restored daemon
	restored.initGeo(root)
	if restored.GeoAuto || restored.geo.current != d.geo.current {
		t.Fatal("settings not restored")
	}
	if err := restored.handle(request{Action: "geo-auto"}); err != nil || !restored.GeoAuto {
		t.Fatal("auto update not restored")
	}
}

func TestManualGeoCommand(t *testing.T) {
	var d daemon
	d.initGeo(t.TempDir())
	if err := d.handle(request{Action: "geo-manual"}); err != nil {
		t.Fatal(err)
	}
	previous := geoClient
	geoClient = fakeRelease(t, "")
	defer func() { geoClient = previous }()
	if err := d.handle(request{Action: "geo-update"}); err != nil {
		t.Fatal(err)
	}
	done := d.geo.done
	if err := d.handle(request{Action: "geo-update"}); err != nil || d.geo.done != done {
		t.Fatal("overlapping refresh")
	}
	d.finishGeo(<-done)
	data, err := json.Marshal(d.status)
	var fields map[string]any
	if err != nil || json.Unmarshal(data, &fields) != nil || fields["GeoAuto"] != false || fields["GeoUpdating"] != false || fields["GeoError"] != "" || d.GeoUpdated == 0 || fields["GeoUpdated"] != float64(d.GeoUpdated) {
		t.Fatalf("unexpected status %s", data)
	}
}

func TestGeoLive(t *testing.T) {
	if os.Getenv("XRAYT_TEST_GEO") != "1" {
		t.Skip("requires GitHub and Xray")
	}
	root := t.TempDir()
	v, err := downloadGeo(root, geoClient, geoSource)
	if err != nil {
		t.Fatal(err)
	}
	cmd := exec.Command("xray", "run", "-test", "-format", "json", "-c", "stdin:")
	cmd.Env = append(os.Environ(), "XRAY_LOCATION_ASSET="+filepath.Join(root, v.Dir))
	cmd.Stdin = strings.NewReader(`{"outbounds":[{"protocol":"freedom","tag":"direct"}],"routing":{"rules":[{"domain":["geosite:google"],"outboundTag":"direct"},{"ip":["geoip:private"],"outboundTag":"direct"}]}}`)
	if output, err := cmd.CombinedOutput(); err != nil {
		t.Fatal(string(output))
	}
}
