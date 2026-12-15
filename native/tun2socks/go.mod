module com.nightline.ng/native/tun2socks

// go directive of xjasonlyu/tun2socks at the pinned SHA (blueprint).
go 1.27.1

// Placeholder, never fetched: CI checks out
// a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1, verifies it with rev-parse,
// and the replace points at that tree (same pattern as native/amneziawg).
require github.com/xjasonlyu/tun2socks/v2 v2.0.0

replace github.com/xjasonlyu/tun2socks/v2 => ./third_party/tun2socks
