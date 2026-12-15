package com.nightline.ng.engines.api

import kotlinx.serialization.Serializable

/**
 * AmneziaWG profile data, carried in ProfileConfig.amneziaWg beside the
 * WireGuard fields (kind AMNEZIAWG, engine AMNEZIAWG).
 *
 * [parameters] holds ONLY what the user's .conf actually contained, keyed by
 * the canonical UAPI device key (jc, jmin, jmax, s1..s4, h1..h4, i1..i5,
 * header_protection_key, content_padding_addition, rekey_after_time,
 * rekey_timeout, reject_after_time, keepalive_timeout,
 * max_handshake_attempts, random_trailers, disable_cookies -- the exact
 * device switch in amneziawg-go device/uapi.go at the pinned SHA), with the
 * .conf value verbatim: HeaderProtectionKey stays base64 and
 * RandomTrailers/DisableCookies stay on/off here; AmneziaWgUapi converts.
 * Nothing is defaulted or invented: a parameter that does not match the
 * server is a dead handshake, and an absent one must stay absent so the
 * core's own WireGuard-compatible default applies.
 *
 * [persistentKeepalive] is a string because the pinned core parses
 * persistent_keepalive_interval as a UintRange ("25" or "22-30";
 * device/uapi.go handlePeerLine, device/noise-types.go FromString) and the
 * official Android client stores it as a string with "off" meaning absent.
 * WireGuardParams.persistentKeepalive (Int) cannot represent that, so for
 * AmneziaWG this field wins when non-blank.
 *
 * [listenPort] is null when the .conf had no ListenPort.
 */
@Serializable
data class AmneziaWgParams(
    val parameters: Map<String, String> = emptyMap(),
    val listenPort: Int? = null,
    val persistentKeepalive: String = ""
)
