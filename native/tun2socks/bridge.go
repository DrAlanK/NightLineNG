//go:build android

// NightLineNG cgo bridge over xjasonlyu/tun2socks, pinned in CI to
// a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1 (MIT).
//
// Why in-process and not the CLI: a VpnService TUN fd is not inherited by a
// ProcessBuilder child on Android, so `-d fd://<fd>` in a child process has
// no fd to open. This bridge is the same shape as native/amneziawg:
// c-shared + a JNI shim, no gomobile.
//
// Symbols read at the pinned SHA: engine.Key{MTU, Proxy, Device, LogLevel,
// UDPTimeout} (engine/key.go), engine.Insert(key), engine.Start() error and
// engine.Stop() error (engine/engine.go), the blank dns import (main.go),
// the fd:// driver (engine/parse.go -> core/device/fdbased, whose Close
// closes the fd it was given). Upstream has no Android target in its own
// CI/Makefile at this SHA, so GOOS=android compiling at all is proven only
// by our CI, and hev stays the default bridge.
//
// 1.0.0 called engine.StartOrFatal()/StopOrFatal(), which log.Fatalf --
// os.Exit -- on any start error: a refused bridge killed the whole app.
// That was never upstream's only contract: StartOrFatal is three lines
// around Start() error at this same SHA. This bridge calls Start()/Stop(),
// recovers panics, and reports the error to Kotlin instead. A native
// crash below Go (gVisor, libc) still cannot be caught here; the service
// logs a stage line before crossing in, which is what survives that.
package main

/*
#include <stdlib.h>
*/
import "C"

import (
	"fmt"
	"sync"
	"syscall"
	"time"

	_ "github.com/xjasonlyu/tun2socks/v2/dns"
	"github.com/xjasonlyu/tun2socks/v2/engine"
)

const upstreamCommit = "a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1"

var (
	mu      sync.Mutex
	running bool
	lastErr string
)

//export nightlineTun2SocksStart
func nightlineTun2SocksStart(tunFd C.int, mtu C.int, socksPort C.int) (rc C.int) {
	mu.Lock()
	defer mu.Unlock()
	defer func() {
		if r := recover(); r != nil {
			running = false
			lastErr = fmt.Sprintf("tun2socks panic: %v", r)
			rc = -1
		}
	}()
	if running {
		lastErr = "tun2socks is already running"
		return -1
	}
	if tunFd < 0 || mtu < 576 || mtu > 9000 || socksPort < 1024 || socksPort > 65535 {
		lastErr = fmt.Sprintf("invalid tun2socks input fd=%d mtu=%d port=%d", int(tunFd), int(mtu), int(socksPort))
		return -1
	}
	// Duplicate: the engine owns (and on stop closes, core/device/fdbased
	// FD.Close) its fd; the ParcelFileDescriptor in Kotlin stays the owner
	// of the original and is closed by the service after stop.
	dup, err := syscall.Dup(int(tunFd))
	if err != nil {
		lastErr = fmt.Sprintf("dup TUN fd: %v", err)
		return -1
	}
	engine.Insert(&engine.Key{
		MTU:        int(mtu),
		Device:     fmt.Sprintf("fd://%d", dup),
		Proxy:      fmt.Sprintf("socks5://127.0.0.1:%d", int(socksPort)),
		LogLevel:   "warn",
		UDPTimeout: 60 * time.Second,
	})
	if err := engine.Start(); err != nil {
		// Start may have opened the device before failing (netstack in
		// engine/engine.go); Stop closes device and stack when they exist
		// and is a no-op otherwise. The duplicated fd is not closed here:
		// when the device took it, Stop just closed it, and closing it
		// again could close an unrelated fd the number was reused for.
		_ = engine.Stop()
		lastErr = err.Error()
		return -1
	}
	running = true
	lastErr = ""
	return 0
}

//export nightlineTun2SocksStop
func nightlineTun2SocksStop() {
	mu.Lock()
	defer mu.Unlock()
	defer func() { _ = recover() }()
	if !running {
		return
	}
	running = false
	if err := engine.Stop(); err != nil {
		lastErr = err.Error()
	}
}

//export nightlineTun2SocksIsRunning
func nightlineTun2SocksIsRunning() C.int {
	mu.Lock()
	defer mu.Unlock()
	if running {
		return 1
	}
	return 0
}

//export nightlineTun2SocksLastError
func nightlineTun2SocksLastError() *C.char {
	mu.Lock()
	defer mu.Unlock()
	return C.CString(lastErr)
}

//export nightlineTun2SocksVersion
func nightlineTun2SocksVersion() *C.char {
	return C.CString("xjasonlyu/tun2socks " + upstreamCommit)
}

func main() {}
