package main

/*
#cgo LDFLAGS: -ldl
#include <dlfcn.h>
#include <stdlib.h>

// Loaded once, only in the short-lived core process. Keep the Go shared
// library resident until process exit so its runtime is never unloaded.
static char *(*invoke)(char *);
static void (*release)(char *);

static int loadCore(const char *path) {
    void *lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!lib) return 0;
    invoke = dlsym(lib, "CGoInvoke");
    release = dlsym(lib, "CGoFree");
    return invoke && release;
}
static char *callCore(char *request) { return invoke(request); }
static void freeResponse(char *response) { release(response); }
*/
import "C"

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"unsafe"
)

func invokeCore(method string, config []byte) error {
	req := object{"apiVersion": 3, "method": method}
	if config != nil {
		req["payload"] = object{"xrayJson": string(config)}
	}
	data, err := json.Marshal(req)
	if err != nil {
		return err
	}
	request := C.CString(string(data))
	defer C.free(unsafe.Pointer(request))
	result := C.callCore(request)
	if result == nil {
		return errors.New("no response from libXray")
	}
	defer C.freeResponse(result)
	var response struct {
		Success bool
		Error   string
	}
	if json.Unmarshal([]byte(C.GoString(result)), &response) != nil {
		return errors.New("invalid response from libXray")
	}
	if !response.Success {
		if response.Error == "" {
			return fmt.Errorf("libXray %s failed", method)
		}
		return errors.New(response.Error)
	}
	return nil
}

// Run in a separate process to isolate native crashes and per-connection
// Geo asset paths. The supervisor provides validated JSON on stdin.
func runCore(test bool) error {
	exe, err := os.Executable()
	if err != nil {
		return err
	}
	path := C.CString(filepath.Join(filepath.Dir(exe), "lib", "libXray.so"))
	defer C.free(unsafe.Pointer(path))
	if C.loadCore(path) == 0 {
		return errors.New("cannot load bundled libXray.so")
	}
	config, err := io.ReadAll(os.Stdin)
	if err != nil {
		return err
	}
	if test {
		return invokeCore("testXray", config)
	}
	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGTERM, syscall.SIGINT)
	defer signal.Stop(stop)
	if err := invokeCore("runXray", config); err != nil {
		return err
	}
	fmt.Println("Xray started")
	<-stop
	return invokeCore("stopXray", nil)
}
