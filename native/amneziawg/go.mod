module com.nightline.ng/native/amneziawg

// Exactly the go directive of amneziawg-go at the pinned SHA. CI also sets
// GOTOOLCHAIN=go1.25.0: device/timers.go:16 linknames runtime.fastrandn,
// which is Go-version sensitive, and the rest of this job deliberately runs
// a newer 'stable' for Xray/sing-box.
go 1.25.0

// v3.0.0 is a placeholder that is never fetched: the replace below points at
// the CI checkout of commit 1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11, whose
// SHA the CI step verifies with rev-parse. A pseudo-version was NOT invented
// here, because deriving one needs the tag ancestry of a shallow checkout.
// If a proxy-fetched pin is ever wanted, run
//   go list -m github.com/amnezia-vpn/amneziawg-go/v3@1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11
// in CI, commit the pseudo-version it prints plus go.sum, and drop the replace.
require (
	github.com/amnezia-vpn/amneziawg-go/v3 v3.0.0
	golang.org/x/sys v0.36.0
)

// Versions copied from amneziawg-go's own go.mod at the pinned SHA (the only
// ones the imported packages need: conn, device, tun, ipc, ratelimiter,
// replay, tai64n, rwcancel). Its gvisor/outline/yaml/wintun requirements
// belong to tun/netstack, outline and Windows, none of which this bridge
// imports; `go mod tidy` in CI records whatever module-graph sums remain.
require (
	go.uber.org/atomic v1.11.0 // indirect
	golang.org/x/crypto v0.42.0 // indirect
	golang.org/x/net v0.44.0 // indirect
)

replace github.com/amnezia-vpn/amneziawg-go/v3 => ./third_party/amneziawg-go
