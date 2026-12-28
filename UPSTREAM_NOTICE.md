# Third-party notices

## GoodbyeDPI Android

KJ6 NEXUS is derived from **GoodbyeDPI Android** by Said Sarukhanov (@srxnvseid), pinned to upstream tag v0.7.0:

https://github.com/srxnvseid/goodbyedpi-android

The upstream Android application and native engine are distributed under the MIT License. The complete upstream source tree, including its LICENSE and NOTICE.md files, is checked out during each CI build. The original engine is not represented as code written from scratch by the KJ6 NEXUS project.

The upstream project acknowledges, among others:
- ValdikSS/GoodbyeDPI — original desktop project.
- hufrea/byedpi — DPI desynchronisation techniques.
- heiher/hev-socks5-tunnel — TUN/SOCKS5 transport.
- Contributors listed in the upstream NOTICE.md.

## WireGuard Android Tunnel Library

The app includes the official embeddable WireGuard Android tunnel artifact:

- Maven coordinate: com.wireguard.android:tunnel:1.0.20260102
- Source: https://git.zx2c4.com/wireguard-android
- License: Apache License 2.0 — https://www.apache.org/licenses/LICENSE-2.0

The library supplies the WireGuard userspace backend (wireguard-go) and Android VPN integration. Its source is not represented as KJ6 NEXUS-authored code.

## sing-box

The multi-protocol engine is built from the upstream sing-box source in CI:

- Project: https://github.com/SagerNet/sing-box
- Engine version: v1.15.0-beta.6
- Build tool: `go tool sing-ffi build experimental/libbox/ffi.json --platform android-main --target android/arm64`
- Output: app-local `libbox.aar`, linked into the APK.
- License: GNU General Public License v3.0. A copy is supplied as [LICENSE-LIBBOX-GPL-3.0](LICENSE-LIBBOX-GPL-3.0).

The library supplies the sing-box protocol engine and VPN runtime. The project does not claim authorship of sing-box or libbox. Redistribution of builds containing this component must comply with GPL-3.0 and applicable source-code and license-notice obligations.

## KJ6 NEXUS-specific contributions

- Android application ID: ru.kj6.nativedpi.
- KJ6 NEXUS branding, interface theme, and launcher artwork.
- Repository, issue and release links.
- Build preparation scripts and GitHub Actions workflow.
- Subscription URI parsing, encrypted profile storage, Android VPN service and per-app routing integration.
- Ubuntu WireGuard server setup script and Russian documentation.

Preserve the upstream LICENSE and NOTICE.md files and applicable Apache 2.0/GPL-3.0 licenses when redistributing the APK or source.
