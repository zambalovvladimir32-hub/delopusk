# KJ6 NEXUS — Android VPN-клиент и локальный DPI bypass

Android-приложение для **TECNO SPARK 20 Pro (KJ6), Android 13, ARM64**. ROOT не требуется. Android application ID `ru.kj6.nativedpi` сохранён, чтобы обновлять приложение поверх предыдущей KJ6-сборки.

## Три раздела приложения

- **Главная:** подключение, выбранный сервер, провайдер подписки, скорость и время соединения.
- **Серверы:** импорт отдельных ссылок и HTTPS-подписок, поиск, фильтры протоколов, избранное, удаление, обновление подписок и TCP-проверка.
- **Настройки:** маршрутизация по приложениям, локальный DPI и настройки WireGuard.

## Сетевые режимы

### Локальный DPI
Локальная обработка DPI-фильтрации через Android VpnService. Удалённый сервер не используется, внешний IP остаётся IP текущего подключения. Этот режим помогает при фильтрации DPI, но сам по себе не является VPN с заменой IP.

### sing-box VPN
Удалённый VPN-клиент на базе нативной библиотеки sing-box **v1.15.0-beta.6**, собранной из исходников в CI под ARM64.

Текущий импорт ссылок поддерживает:
- VLESS, включая параметры TLS / Reality и транспорт WS, gRPC, HTTPUpgrade;
- VMess;
- Trojan;
- Shadowsocks;
- Hysteria2;
- TUIC.

WireGuard остаётся доступным отдельным режимом через импорт стандартного файла `.conf`.

**Важно:** импортёр разбирает распространённые share URI и HTTPS-подписки в текстовом формате. Не все нестандартные варианты провайдерских ссылок или расширенные форматы конфигураций гарантированно поддерживаются. QR-импорт и AmneziaWG, SSTP, OpenConnect в 0.5.0 не заявлены.

## Маршрутизация приложений

Режим по умолчанию — **«Только выбранные»**. Через туннель идут KJ6 NEXUS и приложения, которые пользователь явно добавил на экране «Приложения через VPN». Все остальные приложения устройства подключаются напрямую. Дополнительно доступны режимы «Все приложения» и «Исключить выбранные».

Это управление системным Android VPN-маршрутом, а не обещание, что приложения, открытые внутри VPN-клиента, будут единственными сетевыми процессами в телефоне. Android применяет правила к UID/пакетам приложений.

## Подписки и хранение профилей

HTTPS-подписки загружаются непосредственно на телефоне. Внешний сервер KJ6 NEXUS для хранения подписок не используется. Сохранённые профили шифруются ключом Android Keystore. Приватные ключи и URL подписок не следует публиковать или пересылать посторонним.

Экран серверов поддерживает:
- добавление HTTPS URL подписки или отдельного share URI;
- импорт текстового файла и содержимого буфера обмена;
- обновление сохранённых HTTPS-подписок;
- поиск и фильтры по протоколам;
- избранное и удаление профилей;
- проверку TCP-порта для TCP-узлов.

Проверка TCP-порта — это не полноценный end-to-end тест соединения. Для Hysteria2 и TUIC TCP-проверка неприменима.

## Собственный сервер WireGuard

Установщик для Ubuntu 22.04/24.04:
- инструкция: [WIREGUARD_SERVER_RU.md](WIREGUARD_SERVER_RU.md);
- скрипт: [server/setup-wireguard.sh](server/setup-wireguard.sh).

Для sing-box/VLESS и других протоколов нужен сервер или провайдер, который выдаёт соответствующие ссылки/подписки. Само приложение не включает бесплатные предустановленные серверы.

## Скачать и установить

Последний релиз: [GitHub Releases](https://github.com/zambalovladimir32-hub/delopusk/releases/latest). Для TECNO KJ6 выбирай APK с окончанием **arm64-v8a.apk**.

Версия 0.5.0 собрана и проверена в GitHub Actions: unit tests, release APK, сертификат подписи и Android package ID прошли проверку. Полный журнал проверок: [GitHub Actions](https://github.com/zambalovladimir32-hub/delopusk/actions).

## Скорость и безопасность

Фактическая скорость зависит от выбранного сервера, маршрута до него, Wi-Fi/мобильной сети, нагрузки и ограничений оператора. Приложение не может гарантировать конкретную скорость.

sing-box VPN и локальный DPI используют один системный Android VpnService и не могут работать одновременно. При запуске удалённого туннеля локальный DPI/другой VPN-режим должен быть остановлен.

## Разработка и лицензии

Проект использует upstream [GoodbyeDPI Android](https://github.com/srxnvseid/goodbyedpi-android) v0.7.0, официальный WireGuard Android Tunnel и sing-box v1.15.0-beta.6. См. [UPSTREAM_NOTICE.md](UPSTREAM_NOTICE.md) и лицензию libbox [LICENSE-LIBBOX-GPL-3.0](LICENSE-LIBBOX-GPL-3.0).
## Commercial backend (MVP)

A separate subscription control plane is being developed in `backend/`. It provides encrypted storage for node share URIs, subscription-token issuing/revocation, node enable/disable, public locations and Base64 HTTPS subscriptions compatible with the current Android importer. Setup and API instructions: [backend/README_RU.md](backend/README_RU.md). The first Ubuntu/Debian VLESS Reality node installer is in [server/setup-nexus-vless-reality.sh](server/setup-nexus-vless-reality.sh), with instructions in [server/README_NEXUS_RU.md](server/README_NEXUS_RU.md).

This backend MVP does not provision VPS instances, process payments, meter data usage or enforce device limits yet. It is isolated on branch `feature/nexus-commercial-backend`; it has not been deployed to a live VPS and must not be treated as a production VPN service until the remaining security, billing, monitoring and real-device tests are completed.
