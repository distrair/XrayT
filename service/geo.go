package main

import (
	"crypto/sha256"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

const geoSource = "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/"
const geoDay = 24 * time.Hour

var geoClient = &http.Client{
	Timeout: 90 * time.Second,
	CheckRedirect: func(req *http.Request, via []*http.Request) error {
		if len(via) > 5 || req.URL.Scheme != "https" {
			return errors.New("invalid release redirect")
		}
		return nil
	},
}

type geoStatus struct {
	GeoAuto, GeoUpdating bool
	GeoUpdated           int64
	GeoError             string
}

type geoVersion struct {
	Dir     string
	Updated int64
}

type geoResult struct {
	version geoVersion
	err     error
}

// All state transitions happen on the controller loop. Only the download runs
// in the background so disconnect and status requests stay responsive.
type geoStore struct {
	root    string
	current geoVersion
	active  string
	next    time.Time
	done    chan geoResult
}

func (d *daemon) initGeo(root string) {
	d.geo.root = root
	_, err := os.Stat(filepath.Join(root, "manual"))
	d.GeoAuto = os.IsNotExist(err)
	data, err := os.ReadFile(filepath.Join(root, "current.json"))
	var v geoVersion
	if err == nil && json.Unmarshal(data, &v) == nil && filepath.IsLocal(v.Dir) && filepath.Base(v.Dir) == v.Dir && strings.HasPrefix(v.Dir, "pair-") {
		dir := filepath.Join(root, v.Dir)
		if validSize(filepath.Join(dir, "geoip.dat")) && validSize(filepath.Join(dir, "geosite.dat")) {
			d.geo.current = v
			d.GeoUpdated = v.Updated
			d.geo.next = time.UnixMilli(v.Updated).Add(geoDay)
		}
	}
	d.geo.cleanup()
}

func validSize(path string) bool {
	info, err := os.Stat(path)
	return err == nil && info.Mode().IsRegular() && info.Size() >= 100000 && info.Size() <= 64<<20
}

func (g *geoStore) cleanup() {
	if g.root == "" || g.done != nil {
		return
	}
	entries, _ := os.ReadDir(g.root)
	for _, entry := range entries {
		name := entry.Name()
		if entry.IsDir() && strings.HasPrefix(name, "pair-") && name != g.current.Dir && name != g.active {
			os.RemoveAll(filepath.Join(g.root, name))
		}
	}
}

func (d *daemon) setGeoAuto(enabled bool) error {
	path := filepath.Join(d.geo.root, "manual")
	if enabled {
		if err := os.Remove(path); err != nil && !os.IsNotExist(err) {
			return err
		}
	} else {
		if err := os.MkdirAll(d.geo.root, 0700); err != nil {
			return err
		}
		if err := os.WriteFile(path, nil, 0600); err != nil {
			return err
		}
	}
	d.GeoAuto = enabled
	return nil
}

func (d *daemon) startGeo() {
	if d.GeoUpdating {
		return
	}
	d.GeoUpdating = true
	d.GeoError = ""
	done := make(chan geoResult, 1)
	d.geo.done = done
	root := d.geo.root
	go func() {
		v, err := downloadGeo(root, geoClient, geoSource)
		done <- geoResult{v, err}
	}()
}

func (d *daemon) finishGeo(result geoResult) {
	d.GeoUpdating = false
	d.geo.done = nil
	defer d.geo.cleanup()
	if result.err != nil {
		d.GeoError = result.err.Error()
		d.geo.next = time.Now().Add(time.Hour)
		return
	}
	d.geo.current = result.version
	d.GeoUpdated = result.version.Updated
	d.geo.next = time.UnixMilli(d.GeoUpdated).Add(geoDay)
}

var releaseTag = regexp.MustCompile("^[0-9]+$")

func downloadGeo(root string, client *http.Client, source string) (geoVersion, error) {
	var empty geoVersion
	// Resolve latest once. A new release during the transfer must not mix pairs.
	resp, err := client.Head(source + "latest")
	if err != nil {
		return empty, errors.New("Could not reach the Geo release server")
	}
	resp.Body.Close()
	tag, ok := strings.CutPrefix(resp.Request.URL.String(), source+"tag/")
	if resp.StatusCode != http.StatusOK || !ok || !releaseTag.MatchString(tag) {
		return empty, errors.New("Cannot identify the latest Geo release")
	}
	if err = os.MkdirAll(root, 0700); err != nil {
		return empty, err
	}
	dir, err := os.MkdirTemp(root, "pair-")
	if err != nil {
		return empty, err
	}
	for _, name := range []string{"geoip.dat", "geosite.dat"} {
		if err := downloadAsset(client, source+"download/"+tag+"/"+name, filepath.Join(dir, name)); err != nil {
			return empty, fmt.Errorf("%s: %w", name, err)
		}
	}
	// Publish both files with one atomic rename. Xray receives a fixed directory
	// per connection, so a later refresh cannot change either file under it.
	v := geoVersion{filepath.Base(dir), time.Now().UnixMilli()}
	data, err := json.Marshal(v)
	if err != nil {
		return empty, err
	}
	path := filepath.Join(root, "current.json")
	if err = os.WriteFile(path+".tmp", data, 0600); err != nil {
		return empty, err
	}
	if err = os.Rename(path+".tmp", path); err != nil {
		return empty, err
	}
	return v, nil
}

func downloadAsset(client *http.Client, url, path string) error {
	check, err := client.Get(url + ".sha256sum")
	if err != nil {
		return errors.New("checksum download failed")
	}
	data, err := io.ReadAll(io.LimitReader(check.Body, 1024))
	check.Body.Close()
	fields := strings.Fields(string(data))
	if err != nil || check.StatusCode != http.StatusOK || len(fields) == 0 || len(fields[0]) != 64 {
		return errors.New("missing or invalid checksum")
	}
	resp, err := client.Get(url)
	if err != nil {
		return errors.New("download failed")
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("download failed (HTTP %d)", resp.StatusCode)
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0600)
	if err != nil {
		return err
	}
	hash := sha256.New()
	_, err = io.Copy(io.MultiWriter(f, hash), io.LimitReader(resp.Body, (64<<20)+1))
	closeErr := f.Close()
	if err != nil || closeErr != nil || !validSize(path) {
		return errors.New("incomplete or invalid download")
	}
	if !strings.EqualFold(fields[0], fmt.Sprintf("%x", hash.Sum(nil))) {
		return errors.New("checksum mismatch")
	}
	return nil
}
