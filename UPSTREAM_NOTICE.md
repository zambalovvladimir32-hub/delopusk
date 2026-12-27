# Third-party notices

## GoodbyeDPI Android

KJ6 NEXUS is a rebranded Android build derived from **GoodbyeDPI Android** by Said Sarukhanov (@srxnvseid), pinned to upstream tag v0.7.0:

https://github.com/srxnvseid/goodbyedpi-android

The upstream Android application and native engine are distributed under the MIT License. The complete upstream source tree, including its LICENSE and NOTICE.md files, is checked out during each CI build and retained in the build workspace. The original engine is not represented as code written from scratch by the KJ6 NEXUS project.

The upstream project acknowledges, among others:
- ValdikSS/GoodbyeDPI — original desktop project.
- hufrea/byedpi — DPI desynchronisation techniques.
- heiher/hev-socks5-tunnel — TUN/SOCKS5 transport.
- Contributors listed in the upstream NOTICE.md.

## WireGuard Android Tunnel Library

The app includes the official embeddable WireGuard Android tunnel artifact:

- Maven coordinate: com.wireguard.android:tunnel:1.0.20260102
- Source: https://git.zx2c4.com/wireguard-android
- Artifact metadata and license: https://central.sonatype.com/artifact/com.wireguard.android/tunnel/1.0.20260102
- License: Apache License 2.0 — https://www.apache.org/licenses/LICENSE-2.0

The library supplies the WireGuard userspace backend (wireguard-go) and Android VPN integration. Its source is not represented as KJ6 NEXUS-authored code.

## KJ6 NEXUS-specific contributions

- Android application ID: ru.kj6.nativedpi.
- KJ6 NEXUS branding, green interface theme, and launcher artwork.
- Repository, issue and release links.
- Build preparation script and GitHub Actions workflow.
- WireGuard configuration import, per-app routing, and app integration.
- Ubuntu WireGuard server setup script and Russian documentation.

Preserve the upstream LICENSE and NOTICE.md and the applicable Apache 2.0 license when redistributing the APK or source.
