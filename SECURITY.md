# Security policy

Do not post subscription URLs, VLESS UUIDs, credentials or private server
configuration in public issues.

Xray Lite supports Android 4.1 for compatibility, but the operating system no
longer receives platform security updates. Use the device accordingly.

Release APKs must be built with `android:debuggable="false"` and signed with a
private release keystore that is never committed to the repository.
