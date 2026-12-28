# KJ6 NEXUS — установка собственного VPN-узла

Скрипт setup-nexus-vless-reality.sh подготавливает один Ubuntu/Debian VPS с sing-box и VLESS + Reality.

## Что делает установщик

- ставит sing-box из официального подписанного APT-репозитория SagerNet;
- генерирует UUID, Reality key pair и короткий идентификатор;
- формирует VLESS Reality inbound на TCP/443;
- проверяет конфигурацию командой sing-box check;
- включает systemd-сервис sing-box;
- добавляет правило TCP/443, только если UFW уже включён;
- создаёт клиентскую ссылку и JSON-пayload для регистрации узла в NEXUS backend.

Официальная документация sing-box:
- Пакетная установка: https://sing-box.sagernet.org/installation/package-manager/
- VLESS inbound: https://sing-box.sagernet.org/configuration/inbound/vless/
- TLS / Reality: https://sing-box.sagernet.org/configuration/shared/tls/

## Требования

- чистый Ubuntu или Debian VPS;
- root-доступ;
- свободный TCP-порт 443;
- публичный IPv4 или DNS-имя;
- исходящий доступ к официальному репозиторию пакетов;
- TCP/443 должен быть открыт также в панели firewall/security group хостера.

## Запуск

Скопируй скрипт на VPS и выполни:

sudo NEXUS_SERVER_ADDRESS=ПУБЛИЧНЫЙ_IP NEXUS_COUNTRY_CODE=DE bash setup-nexus-vless-reality.sh

Если NEXUS_SERVER_ADDRESS не задан, скрипт попробует определить IPv4 через api.ipify.org. Имя сервера рукопожатия по умолчанию www.microsoft.com; его можно заменить через NEXUS_SERVER_NAME.

Если /etc/sing-box/config.json уже существует, скрипт откажется его перезаписывать. Параметр --force создаст резервную копию перед заменой.

## Результаты

- /root/kj6-nexus/client-link.txt — клиентская VLESS Reality ссылка;
- /root/kj6-nexus/node-registration.json — JSON для POST /v1/admin/nodes;
- /etc/sing-box/config.json — серверная конфигурация с секретным Reality private key.

Файлы в /root/kj6-nexus доступны только root. Не публикуй ссылку или JSON. Private key должен оставаться только на VPN-узле и не переноситься в Android-приложение или control plane.

## Регистрация узла в backend

После развёртывания backend отправь содержимое node-registration.json в POST /v1/admin/nodes с заголовком X-Admin-Token по HTTPS. Админский токен нельзя помещать в Android APK. URI клиента хранится в базе backend в зашифрованном виде.

## Ограничения

Это установщик одного узла, а не кластерный provisioning. Скрипт не покупает VPS, не настраивает домен/TLS reverse proxy для API, не создаёт клиентские аккаунты, не принимает платежи и не включает учёт трафика. Перед добавлением узла в продаваемую подписку проверь подключение из реальной пользовательской сети и firewall хостера.
