// The file chooser runs as the desktop user, independently of the VPN service.
package main

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"net/url"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"
	"unicode/utf8"

	"github.com/godbus/dbus/v5"
)

const (
	portal  = "org.freedesktop.portal.Desktop"
	desktop = "/org/freedesktop/portal/desktop"
	request = "org.freedesktop.portal.Request"
	chooser = "org.freedesktop.portal.FileChooser"
)

var unavailable = errors.New("file chooser portal unavailable")

func choose(ctx context.Context, parent, title, saveAs string) (string, error) {
	conn, err := dbus.ConnectSessionBus()
	if err != nil {
		return "", unavailable
	}
	defer conn.Close()
	// Subscribe before calling OpenFile/SaveFile: a fast response may arrive
	// before the method reply. Match the actual request path returned by the portal.
	signals := make(chan *dbus.Signal, 8)
	conn.Signal(signals)
	defer conn.RemoveSignal(signals)
	if err := conn.AddMatchSignal(dbus.WithMatchSender(portal), dbus.WithMatchInterface(request), dbus.WithMatchMember("Response")); err != nil {
		return "", unavailable
	}
	if err := conn.AddMatchSignal(dbus.WithMatchSender("org.freedesktop.DBus"), dbus.WithMatchMember("NameOwnerChanged"), dbus.WithMatchArg(0, portal)); err != nil {
		return "", unavailable
	}
	var token [16]byte
	if _, err := rand.Read(token[:]); err != nil {
		return "", err
	}
	options := map[string]dbus.Variant{"handle_token": dbus.MakeVariant(fmt.Sprintf("xrayt_%x", token))}
	method := "OpenFile"
	if saveAs != "" {
		method = "SaveFile"
		options["current_name"] = dbus.MakeVariant(saveAs)
	}
	// Only limit D-Bus activation, never the user's time in the dialog.
	start, cancel := context.WithTimeout(ctx, 15*time.Second)
	defer cancel()
	var path dbus.ObjectPath
	err = conn.Object(portal, desktop).CallWithContext(start, chooser+"."+method, 0, parent, title, options).Store(&path)
	if err != nil {
		if ctx.Err() != nil {
			return "", nil
		}
		return "", unavailable
	}
	var owner string
	if err := conn.BusObject().CallWithContext(start, "org.freedesktop.DBus.GetNameOwner", 0, portal).Store(&owner); err != nil {
		return "", err
	}
	for {
		select {
		case <-ctx.Done():
			conn.Object(owner, path).Call(request+".Close", dbus.FlagNoReplyExpected)
			return "", nil
		case s, ok := <-signals:
			if !ok {
				return "", errors.New("session bus closed")
			}
			if s.Name == "org.freedesktop.DBus.NameOwnerChanged" && len(s.Body) == 3 && s.Body[1] == owner {
				return "", errors.New("file chooser portal stopped")
			}
			if s.Sender != owner || s.Path != path || s.Name != request+".Response" {
				continue
			}
			var code uint32
			var result map[string]dbus.Variant
			if err := dbus.Store(s.Body, &code, &result); err != nil {
				return "", err
			}
			if code == 1 {
				return "", nil
			}
			uris, _ := result["uris"].Value().([]string)
			if code != 0 || len(uris) != 1 {
				return "", errors.New("file chooser failed")
			}
			return localPath(uris[0])
		}
	}
}

func localPath(uri string) (string, error) {
	u, err := url.Parse(uri)
	if err != nil || u.Scheme != "file" || (u.Host != "" && u.Host != "localhost") || u.User != nil || !strings.HasPrefix(u.Path, "/") ||
		len(u.Path) >= 4096 || !utf8.ValidString(u.Path) || strings.ContainsRune(u.Path, 0) || u.RawQuery != "" || u.Fragment != "" {
		return "", errors.New("expected a local file")
	}
	return u.Path, nil
}

func main() {
	if len(os.Args) != 4 {
		os.Exit(1)
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM)
	defer stop()
	path, err := choose(ctx, os.Args[1], os.Args[2], os.Args[3])
	if errors.Is(err, unavailable) {
		os.Exit(2)
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	// Empty output means cancellation. Do not trim whitespace in filenames.
	fmt.Print(path)
}
