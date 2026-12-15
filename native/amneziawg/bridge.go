//go:build android

// NightLineNG cgo bridge over amneziawg-go, pinned in CI to
// 1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11 .
//
// Every upstream symbol below was read at that SHA:
//   tun.CreateUnmonitoredTUNFromFD(fd int) (Device, string, error)  tun/tun_linux.go:637
//   conn.NewStdNetBind() Bind                                        conn/bind_std.go:51
//   device.NewDevice(tun.Device, conn.Bind, *Logger) *Device        device/device.go:325
//   (*Device).DisableSomeRoamingForBrokenMobileSemantics()           device/mobilequirks.go:10
//   (*Device).IpcSet(string) error / IpcGet() (string, error)        device/uapi.go:756,748
//   (*Device).Up() error / Close() / Bind() conn.Bind                device/device.go:250,422,492
//   conn.PeekLookAtSocketFd{PeekLookAtSocketFd4,6() (int, error)}   conn/conn.go:69-72
//   device.Logger{Verbosef, Errorf func(string, ...any)}             device/logger.go:18-20
//   device.DiscardLogf                                               device/logger.go:31
//
// Deliberately NOT used: ipc.UAPIOpen/UAPIListen. The official Android app
// opens a unix UAPI socket; NightLineNG has no wg(8)-style consumer, the
// pinned ipc/uapi_unix.go default socketDirectory is /var/run/amneziawg
// (unwritable unrooted), and a socket that can read private_key back is
// attack surface with no user. IpcSet/IpcGet in-process are enough.
package main

/*
#cgo LDFLAGS: -llog
#include <android/log.h>
#include <stdlib.h>
*/
import "C"

import (
	"fmt"
	"strings"
	"sync"
	"unsafe"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
	"golang.org/x/sys/unix"
)

// The exact amneziawg-go commit CI checks out and verifies before building.
// debug.ReadBuildInfo cannot report it: the module is a local replace.
const upstreamCommit = "1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11"

var (
	mu       sync.Mutex
	devices  = make(map[int32]*device.Device)
	nextID   int32 = 1
	lastErr  string
)

func setLastError(err error) {
	mu.Lock()
	defer mu.Unlock()
	if err == nil {
		lastErr = ""
	} else {
		// Upstream UAPI errors name the key (and for endpoint, the value);
		// they do not echo key material for well-formed key=value lines.
		// Never put the settings string itself here or in a log.
		lastErr = err.Error()
	}
}

func androidErrorf(tag string) func(string, ...any) {
	return func(format string, args ...any) {
		ctag := C.CString(tag)
		cmsg := C.CString(fmt.Sprintf(format, args...))
		C.__android_log_write(C.ANDROID_LOG_ERROR, ctag, cmsg)
		C.free(unsafe.Pointer(ctag))
		C.free(unsafe.Pointer(cmsg))
	}
}

// nightlineAwgTurnOn takes ownership of tunFd in ALL outcomes: on success
// the Device owns it (Close closes it), on failure it is closed here.
// The caller must pass ParcelFileDescriptor.detachFd() and never close the
// descriptor itself. Returns a handle > 0, or -1 with nightlineAwgLastError set.
//
//export nightlineAwgTurnOn
func nightlineAwgTurnOn(interfaceName string, tunFd int32, settings string) (result int32) {
	// A panic below this bridge (upstream device/tun code) must be a
	// session error in Kotlin, not the death of the app. Cleanup depends on
	// how far ownership got: a created Device owns the fd and Close is the
	// only safe release; before that the raw fd is still this bridge's.
	var dev *device.Device
	fdOwned := true
	defer func() {
		if r := recover(); r != nil {
			if dev != nil {
				func() { defer func() { _ = recover() }(); dev.Close() }()
			} else if fdOwned && tunFd >= 0 {
				unix.Close(int(tunFd))
			}
			setLastError(fmt.Errorf("AmneziaWG panic: %v", r))
			result = -1
		}
	}()
	if tunFd < 0 {
		setLastError(fmt.Errorf("invalid TUN fd %d", tunFd))
		return -1
	}
	if strings.TrimSpace(settings) == "" {
		unix.Close(int(tunFd))
		setLastError(fmt.Errorf("empty AmneziaWG settings"))
		return -1
	}

	logger := &device.Logger{
		// Verbose would log peer public keys/endpoints per packet class;
		// errors only, matching a release VPN client.
		Verbosef: device.DiscardLogf,
		Errorf:   androidErrorf("NightLineNG/AmneziaWG/" + interfaceName),
	}

	tunDevice, _, err := tun.CreateUnmonitoredTUNFromFD(int(tunFd))
	if err != nil {
		// CreateUnmonitoredTUNFromFD may have wrapped the fd in an os.File
		// before failing (Name/initFromFlags); it does not close it.
		unix.Close(int(tunFd))
		setLastError(fmt.Errorf("CreateUnmonitoredTUNFromFD: %w", err))
		return -1
	}

	dev = device.NewDevice(tunDevice, conn.NewStdNetBind(), logger)
	fdOwned = false // the Device owns the TUN from here
	// mobilequirks.go: "should ideally be called before peers are created".
	// (The pinned amneziawg-android bridge calls it after IpcSet; the
	// upstream comment, not that bridge, is followed here.)
	dev.DisableSomeRoamingForBrokenMobileSemantics()

	if err := dev.IpcSet(settings); err != nil {
		// Device.Close closes the TUN and stops the workers NewDevice
		// started. Closing the raw fd instead (as the pinned Android
		// bridge does) would leak the device and its goroutines.
		dev.Close()
		setLastError(fmt.Errorf("IpcSet: %w", err))
		return -1
	}
	if err := dev.Up(); err != nil {
		dev.Close()
		setLastError(fmt.Errorf("Up: %w", err))
		return -1
	}

	mu.Lock()
	defer mu.Unlock()
	id := nextID
	nextID++
	if nextID < 1 { // int32 wraparound after 2^31 sessions; skip 0/negatives
		nextID = 1
	}
	devices[id] = dev
	lastErr = ""
	return id
}

func lookup(handle int32) *device.Device {
	mu.Lock()
	defer mu.Unlock()
	return devices[handle]
}

//export nightlineAwgTurnOff
func nightlineAwgTurnOff(handle int32) {
	defer func() { _ = recover() }()
	mu.Lock()
	dev := devices[handle]
	delete(devices, handle)
	mu.Unlock()
	if dev != nil {
		dev.Close() // also closes the TUN fd; caller must not
	}
}

// Socket getters exist for VpnService.protect(). In NightLineNG's current
// per-app rules the app's own UID is never in the TUN (disallowed, or absent
// from the allowed list), so protect() is belt-and-braces, not the loop fix.
// -1 means "no socket for that family"; it is not an error by itself.
//
// recover() is load-bearing: conn/boundif.go dereferences s.ipv4/s.ipv6
// without a nil check, and StdNetBind.Open leaves a family nil on
// EAFNOSUPPORT, so the upstream getter can panic on a v4-only/v6-only device.
func socketFd(handle int32, v6 bool) (fd int32) {
	fd = -1
	defer func() { _ = recover() }()
	dev := lookup(handle)
	if dev == nil {
		return -1
	}
	bind, ok := dev.Bind().(conn.PeekLookAtSocketFd)
	if !ok {
		return -1
	}
	var raw int
	var err error
	if v6 {
		raw, err = bind.PeekLookAtSocketFd6()
	} else {
		raw, err = bind.PeekLookAtSocketFd4()
	}
	if err != nil {
		return -1
	}
	return int32(raw)
}

//export nightlineAwgGetSocketV4
func nightlineAwgGetSocketV4(handle int32) int32 { return socketFd(handle, false) }

//export nightlineAwgGetSocketV6
func nightlineAwgGetSocketV6(handle int32) int32 { return socketFd(handle, true) }

// nightlineAwgGetStats returns only non-secret IpcGet lines. Raw IpcGet
// (device/uapi.go:52) contains private_key=, preshared_key= and
// header_protection_key= in hex, so it must never cross into Kotlin, logs
// or UI. Keys kept are exactly the ones IpcGetOperation emits for state:
// listen_port, endpoint, last_handshake_time_sec/nsec, tx_bytes, rx_bytes.
// Caller (jni.c) frees the returned string. nil on unknown handle/error.
//
//export nightlineAwgGetStats
func nightlineAwgGetStats(handle int32) *C.char {
	dev := lookup(handle)
	if dev == nil {
		return nil
	}
	full, err := dev.IpcGet()
	if err != nil {
		setLastError(fmt.Errorf("IpcGet: %w", err))
		return nil
	}
	keep := map[string]bool{
		"listen_port": true, "endpoint": true,
		"last_handshake_time_sec": true, "last_handshake_time_nsec": true,
		"tx_bytes": true, "rx_bytes": true,
	}
	var out []string
	for _, line := range strings.Split(full, "\n") {
		if key, _, ok := strings.Cut(line, "="); ok && keep[key] {
			out = append(out, line)
		}
	}
	return C.CString(strings.Join(out, "\n"))
}

//export nightlineAwgLastError
func nightlineAwgLastError() *C.char {
	mu.Lock()
	defer mu.Unlock()
	return C.CString(lastErr)
}

//export nightlineAwgVersion
func nightlineAwgVersion() *C.char {
	return C.CString("amneziawg-go@" + upstreamCommit)
}

func main() {}
