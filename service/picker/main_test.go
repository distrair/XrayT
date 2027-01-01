package main

import (
	"bufio"
	"context"
	"os/exec"
	"testing"
	"time"

	"github.com/godbus/dbus/v5"
)

func TestLocalPath(t *testing.T) {
	for uri, want := range map[string]string{
		"file:///tmp/one%20%23%25+two%0A": "/tmp/one #%+two\n",
		"file://localhost/tmp/%E2%9C%93":  "/tmp/✓",
		"smb://server/file":               "",
		"file://other/tmp/path":           "",
		"file:///tmp/%00":                 "",
		"file:///tmp/%FF":                 "",
		"file:relative":                   "",
	} {
		got, err := localPath(uri)
		if got != want || (err == nil) != (want != "") {
			t.Errorf("%q: got %q, %v", uri, got, err)
		}
	}
}

type fakeChooser struct{ conn *dbus.Conn }

func (f fakeChooser) OpenFile(parent, title string, opts map[string]dbus.Variant) (dbus.ObjectPath, *dbus.Error) {
	return f.respond(parent, title, opts, false)
}
func (f fakeChooser) SaveFile(parent, title string, opts map[string]dbus.Variant) (dbus.ObjectPath, *dbus.Error) {
	return f.respond(parent, title, opts, true)
}

func (f fakeChooser) respond(parent, title string, opts map[string]dbus.Variant, save bool) (dbus.ObjectPath, *dbus.Error) {
	if parent != "x11:abcd" || opts["handle_token"].Value() == nil || save != (title == "Export JSON") || (save && opts["current_name"].Value() != "my profile.json") {
		return "", dbus.NewError("org.freedesktop.portal.Error.InvalidArgument", nil)
	}
	path := dbus.ObjectPath(desktop + "/request/custom")
	code := uint32(0)
	result := map[string]dbus.Variant{"uris": dbus.MakeVariant([]string{"file:///tmp/a%20file"})}
	if title == "Cancel" {
		code = 1
		result = nil
	}
	if title == "Failure" {
		code = 2
		result = nil
	}
	// Deliberately emit an unrelated response and then the real response before returning.
	f.conn.Emit(path+"_other", request+".Response", uint32(1), map[string]dbus.Variant{})
	if err := f.conn.Emit(path, request+".Response", code, result); err != nil {
		return "", dbus.MakeFailedError(err)
	}
	return path, nil
}

func TestUnavailable(t *testing.T) {
	t.Setenv("DBUS_SESSION_BUS_ADDRESS", "unix:path="+t.TempDir()+"/missing")
	if _, err := choose(context.Background(), "", "Import", ""); err != unavailable {
		t.Fatalf("expected fallback, got %v", err)
	}
}

func TestPortal(t *testing.T) {
	if _, err := exec.LookPath("dbus-daemon"); err != nil {
		t.Skip("no dbus-daemon")
	}
	daemon := exec.Command("dbus-daemon", "--session", "--nofork", "--print-address=1")
	out, err := daemon.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	if err := daemon.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() { daemon.Process.Kill(); daemon.Wait() }()
	address, err := bufio.NewReader(out).ReadString('\n')
	if err != nil {
		t.Fatal(err)
	}
	t.Setenv("DBUS_SESSION_BUS_ADDRESS", address[:len(address)-1])
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	if err := conn.Export(fakeChooser{conn}, desktop, chooser); err != nil {
		t.Fatal(err)
	}
	if _, err := conn.RequestName(portal, dbus.NameFlagDoNotQueue); err != nil {
		t.Fatal(err)
	}
	for _, tc := range []struct{ title, save, want string }{
		{"Import JSON file", "", "/tmp/a file"}, {"Cancel", "", ""}, {"Export JSON", "my profile.json", "/tmp/a file"}, {"Select executable", "", "/tmp/a file"}, {"Failure", "", ""},
	} {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		got, err := choose(ctx, "x11:abcd", tc.title, tc.save)
		if ctx.Err() != nil || (err != nil) != (tc.title == "Failure") || got != tc.want {
			t.Errorf("%s: %q, %v, %v", tc.title, got, err, ctx.Err())
		}
		cancel()
	}
}
