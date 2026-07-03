# Xray Lite

Лёгкий VLESS/Xray-клиент для старых ARMv7-устройств, созданный и проверенный на
Sony Xperia C1605 с Android 4.1.1 (API 16).

## Возможности

- VLESS с конфигурациями Xray JSON, включая XHTTP, TLS и REALITY;
- TUN для всего телефона и локальный HTTP/SOCKS proxy;
- несколько независимых подписок Happ/Xray;
- отдельные лимиты трафика, сроки, обновление и ping для каждой подписки;
- TCP, ICMP и Hybrid ping, кеш результатов на 6 часов;
- закрепление, скрытие, фильтрация и сортировка серверов;
- DNS JSON/System/Cloudflare/Google, sniffing, MUX и IPv4 routing;
- интерфейс, рассчитанный на экран 320×480 и малый объём RAM.

Приложение **не содержит серверов, подписок, ключей или учётных данных**.

## Установка

Скачайте APK из GitHub Releases и разрешите установку из неизвестных источников.
Минимальная версия Android — 4.1 (API 16), ABI — `armeabi-v7a`.

SHA-256 сертификата официальной release-подписи:
`10BA53A08ABCBAC6699688495E5142AC55E88C25D1C85CA151C93D4AEBD4C7D4`.

## Сборка

Нужны JDK 8+, Android SDK с `build-tools` и PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

Для release-подписи задайте переменные окружения и добавьте `-Release`:

```powershell
$env:XRAYLITE_KEYSTORE='C:\secure\xray-lite.jks'
$env:XRAYLITE_STORE_PASS='...'
$env:XRAYLITE_KEY_ALIAS='xray-lite'
$env:XRAYLITE_KEY_PASS='...'
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Release
```

Keystore и пароли нельзя добавлять в репозиторий.

## Безопасность и приватность

Подписки и конфигурации сохраняются только в приватном каталоге приложения.
Xray Lite не отправляет телеметрию. Сетевые запросы выполняются к адресу
подписки, выбранному серверу и выбранному URL проверки соединения.

## Компоненты

В APK включены Xray-core и hev-socks5-tunnel. Лицензии и ссылки на исходники
указаны в [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Код Xray Lite распространяется по лицензии MIT.
