package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"golang.org/x/sys/unix"
)

const startup = "/var/lib/xrayt/startup.json"

type request struct {
	Action  string
	Profile Profile
}
type status struct {
	State, Name, SubscriptionID, Startup, LastUsed, Error string
	geoStatus
}
type daemon struct {
	status
	processLookup bool
	geo           geoStore
	file          string
	child         *exec.Cmd
	done          chan error
	deadline      time.Time
	pending, last Profile
}

func (d *daemon) stop() {
	if d.child != nil {
		d.child.Process.Signal(syscall.SIGTERM)
		select {
		case <-d.done:
		case <-time.After(4 * time.Second):
			d.child.Process.Kill()
			<-d.done
		}
	}
	d.geo.active = ""
	d.geo.cleanup()
	d.child = nil
	d.done = nil
	d.pending = Profile{}
	d.State = "Disconnected"
	d.Error = ""
	d.Name = ""
	d.SubscriptionID = ""
}

// The core is exec'd as the dynamic service user. Check the permissions
// it will inherit, including when an upgrade preserved an older drop-in.
func hasProcessLookup() bool {
	if os.Getenv("XRAYT_PROCESS_LOOKUP") != "1" {
		return false
	}
	for _, cap := range []uintptr{unix.CAP_SYS_PTRACE, unix.CAP_DAC_READ_SEARCH} {
		set, err := unix.PrctlRetInt(unix.PR_CAP_AMBIENT, unix.PR_CAP_AMBIENT_IS_SET, cap, 0, 0)
		if err != nil || set != 1 {
			return false
		}
	}
	return true
}

func (d *daemon) handle(r request) error {
	switch r.Action {
	case "geo-update":
		d.startGeo()
		return nil
	case "geo-auto", "geo-manual":
		return d.setGeoAuto(r.Action == "geo-auto")
	case "status":
		return nil
	case "disconnect":
		d.stop()
		return nil
	case "disable":
		if err := os.Remove(d.file); err != nil && !os.IsNotExist(err) {
			return err
		}
		d.Startup = ""
		return nil
	case "enable":
		if d.last.Name != "" {
			r.Profile = d.last
		}
	case "connect":
	default:
		return errors.New("unknown command")
	}
	if len(r.Profile.Apps) > 0 && !d.processLookup {
		return errors.New("Missing app routing permissions. Run VPN service setup again with app routing enabled or clear selected apps.")
	}
	data, err := config(r.Profile)
	if err != nil {
		return err
	}
	if r.Action == "enable" {
		return d.saveStartup(r.Profile)
	}
	if d.child != nil {
		return errors.New("already running")
	}
	if _, err := os.Stat("/dev/net/tun"); err != nil {
		return errors.New("TUN unavailable")
	}
	if _, err := net.InterfaceByName("xrayt0"); err == nil {
		return errors.New("xrayt0 already exists")
	}
	cmd := exec.Command("/proc/self/exe", "--core")
	cmd.Stdin = bytes.NewReader(data)
	if dir := d.geo.current.Dir; dir != "" {
		cmd.Env = append(os.Environ(), "XRAY_LOCATION_ASSET="+filepath.Join(d.geo.root, dir))
	}
	return d.startCore(cmd, r.Profile)
}

func (d *daemon) saveStartup(profile Profile) error {
	saved, err := json.Marshal(profile)
	if err != nil {
		return err
	}
	defer os.Remove(d.file + ".tmp")
	if err = os.WriteFile(d.file+".tmp", saved, 0600); err != nil {
		return err
	}
	if err = os.Rename(d.file+".tmp", d.file); err != nil {
		return err
	}
	d.Startup = profile.Name
	return nil
}

func (d *daemon) connected() {
	d.State = "Connected"
	d.last = d.pending
	d.pending = Profile{}
	d.LastUsed = d.last.Name
	if d.Startup != "" {
		if err := d.saveStartup(d.last); err != nil {
			d.Error = "Could not update the startup profile. The previous profile is still saved."
		}
	}
}

func (d *daemon) startCore(cmd *exec.Cmd, profile Profile) error {
	output := new(diagnostic)
	runtimeDir := os.Getenv("RUNTIME_DIRECTORY")
	if runtimeDir != "" {
		output.resolverFile = filepath.Join(runtimeDir, "resolver-error")
		if err := os.Remove(output.resolverFile); err != nil && !os.IsNotExist(err) {
			return err
		}
	}
	cmd.Stdout, cmd.Stderr = output, output
	if err := cmd.Start(); err != nil {
		return err
	}
	d.pending = profile
	d.Name = profile.Name
	d.SubscriptionID = profile.SubscriptionID
	d.Error = ""
	d.State = "Connecting"
	d.deadline = time.Now().Add(30 * time.Second)
	d.geo.active = d.geo.current.Dir
	d.child = cmd
	done := make(chan error, 1)
	d.done = done
	go func() { done <- output.failure(cmd.Wait(), profile) }()
	return nil
}

func (d *daemon) coreExited(err error) {
	d.child = nil
	d.stop()
	d.Error = err.Error()
}

func (d *daemon) serve(c net.Conn) {
	defer c.Close()
	c.SetDeadline(time.Now().Add(10 * time.Second))
	var r request
	err := json.NewDecoder(io.LimitReader(c, 8<<20)).Decode(&r)
	if err == nil {
		err = d.handle(r)
	} else {
		err = errors.New("invalid or oversized service request")
	}
	if err != nil && r.Action == "connect" && d.child == nil {
		d.Error = err.Error()
	}
	result := d.status
	if err != nil {
		result.Error = err.Error()
	}
	json.NewEncoder(c).Encode(result)
}

func main() {
	if len(os.Args) == 2 && (os.Args[1] == "--core" || os.Args[1] == "--test-core") {
		if err := runCore(os.Args[1] == "--test-core"); err != nil {
			log.SetFlags(0)
			log.Fatal("Failed to start: " + err.Error())
		}
		return
	}
	f := os.NewFile(3, "systemd socket")
	listener, err := net.FileListener(f)
	if err != nil {
		log.Fatal(err)
	}
	f.Close()
	defer listener.Close()
	d := daemon{file: startup, processLookup: hasProcessLookup(), status: status{State: "Disconnected"}}
	defer d.stop()
	d.initGeo(filepath.Join(filepath.Dir(startup), "geo"))
	signals := make(chan os.Signal, 1)
	signal.Notify(signals, syscall.SIGINT, syscall.SIGTERM)
	clients := make(chan net.Conn)
	go func() {
		for {
			c, err := listener.Accept()
			if err != nil {
				close(clients)
				return
			}
			clients <- c
		}
	}()
	if data, err := os.ReadFile(startup); err == nil {
		var p Profile
		if json.Unmarshal(data, &p) != nil {
			d.Error = "Invalid startup profile"
		} else {
			d.Startup = p.Name
			if err := d.handle(request{"connect", p}); err != nil {
				d.Error = err.Error()
			}
		}
	}
	tick := time.NewTicker(time.Second)
	defer tick.Stop()
	for {
		select {
		case <-signals:
			return
		case c := <-clients:
			if c == nil {
				return
			}
			d.serve(c)
		case err := <-d.done:
			d.coreExited(err)
		case result := <-d.geo.done:
			d.finishGeo(result)
		case now := <-tick.C:
			if d.GeoAuto && !now.Before(d.geo.next) {
				d.startGeo()
			}
			if d.State == "Connecting" {
				if _, err := net.InterfaceByName("xrayt0"); err == nil {
					d.connected()
				} else if time.Now().After(d.deadline) {
					d.stop()
					d.Error = "Timed out waiting for xrayt0"
				}
			}
		}
	}
}
